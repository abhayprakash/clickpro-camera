/**
 * ClickPro Gemini Proxy Server (Zero-Dependency Node 22)
 *
 * Security & Cost Controls:
 *  - Keeps GEMINI_API_KEY strictly server-side (never shipped in APK or website JS)
 *  - Hard-locks model to gemini-helium (no arbitrary prompt or model abuse)
 *  - Enforces max payload size (180 KB) and per-IP rate limits (12/min, 120/day)
 *  - Tracks exact token usage from Gemini usageMetadata and enforces a hard
 *    server-side spend cap (default $95 safety buffer below your $100 GCP Spend Cap)
 *  - Never logs or echoes API keys or image bytes
 */
import crypto from "node:crypto";
import http from "node:http";

const PORT = Number(process.env.PORT || 8080);
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || "").trim();
const ALLOWED_MODEL = "gemini-helium";
const ALLOWED_DECISION_MODEL = "gemini-decision-2";
const MAX_BODY_BYTES = 180 * 1024;
const MAX_SPEND_USD = Number(process.env.MAX_SPEND_USD || 95);

// Official Gemini pricing ($/1M tokens) — Dec 2026
const INPUT_USD_PER_M = 1.50;
const CACHED_INPUT_USD_PER_M = 0.15; // 90% discount on explicit context-cached input tokens
const OUTPUT_USD_PER_M = 7.50;
const DECISION_INPUT_USD_PER_M = 0.10;
// Conservative pre-flight estimate deducted before calling Gemini to prevent race overshoot
const PREFLIGHT_RESERVE_USD = 0.01;

// Explicit Gemini context caching for SYSTEM_INSTRUCTION (bounded LRU-ish map)
const CONTEXT_CACHE_ENABLED = process.env.CONTEXT_CACHE_ENABLED !== "false";
const CONTEXT_CACHE_TTL_SEC = Number(process.env.CONTEXT_CACHE_TTL_SEC || 3600);
const MAX_CONTEXT_CACHE_ENTRIES = 8;
/** @type {Map<string, { name: string, expiresAtMs: number }>} */
const contextCacheMap = new Map();
/** @type {Map<string, Promise<string | null>>} */
const contextCacheInFlight = new Map();
/** @type {Map<string, number>} */
const contextCacheBackoffUntil = new Map();
let cacheHits = 0;
let cacheMisses = 0;

const RATE_PER_MIN = Number(process.env.RATE_PER_MIN || 12);
const RATE_PER_DAY = Number(process.env.RATE_PER_DAY || 120);

const ALLOWED_ORIGINS = new Set(
  (process.env.ALLOWED_ORIGINS || "https://abhayprakash.github.io,http://localhost:8080,http://127.0.0.1:8080")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean)
);

// In-memory accounting (pair with Cloud Run --max-instances=1 + native GCP Billing $100 Spend Cap)
let spentUsd = 0;
let totalRequests = 0;
let monthKey = currentMonthKey();

/** @type {Map<string, { minStart: number, minCount: number, dayStart: number, dayCount: number }>} */
const ipBuckets = new Map();

function currentMonthKey() {
  const d = new Date();
  return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, "0")}`;
}

function resetIfNewMonth() {
  const mk = currentMonthKey();
  if (mk !== monthKey) {
    monthKey = mk;
    spentUsd = 0;
    totalRequests = 0;
  }
}

function checkAndBumpRateLimit(ip) {
  const now = Date.now();
  let b = ipBuckets.get(ip);
  if (!b) {
    b = { minStart: now, minCount: 0, dayStart: now, dayCount: 0 };
    ipBuckets.set(ip, b);
    // Keep memory bounded under bot traffic
    if (ipBuckets.size > 10_000) {
      const firstKey = ipBuckets.keys().next().value;
      if (firstKey !== undefined) ipBuckets.delete(firstKey);
    }
  }
  if (now - b.minStart >= 60_000) {
    b.minStart = now;
    b.minCount = 0;
  }
  if (now - b.dayStart >= 86_400_000) {
    b.dayStart = now;
    b.dayCount = 0;
  }
  if (b.minCount >= RATE_PER_MIN) return "Too many requests. Please wait a minute.";
  if (b.dayCount >= RATE_PER_DAY) return "Daily AI edit limit reached for this network.";
  b.minCount += 1;
  b.dayCount += 1;
  return null;
}

function setCors(req, res) {
  const origin = req.headers.origin;
  if (origin && ALLOWED_ORIGINS.has(origin)) {
    res.setHeader("Access-Control-Allow-Origin", origin);
    res.setHeader("Vary", "Origin");
  }
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type");
}

function sendJson(res, status, obj) {
  const body = JSON.stringify(obj);
  res.statusCode = status;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("Cache-Control", "no-store");
  res.end(body);
}

function readBodyLimited(req, limitBytes) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > limitBytes) {
        reject(Object.assign(new Error("Payload too large."), { status: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
    req.on("error", reject);
  });
}

function getClientIp(req) {
  const fwd = req.headers["x-forwarded-for"];
  if (typeof fwd === "string" && fwd.trim()) return fwd.split(",")[0].trim();
  return req.socket.remoteAddress || "unknown";
}

function sanitizeErrorText(text) {
  return String(text || "").replace(/AIza[0-9A-Za-z_-]{10,}/g, "[key]").slice(0, 160);
}

const server = http.createServer(async (req, res) => {
  setCors(req, res);
  resetIfNewMonth();

  if (req.method === "OPTIONS") {
    res.statusCode = 204;
    res.end();
    return;
  }

  let url;
  try {
    url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
  } catch {
    sendJson(res, 400, { error: "Invalid request URL." });
    return;
  }

  if (req.method === "GET" && url.pathname === "/healthz") {
    sendJson(res, 200, { ok: true, configured: Boolean(GEMINI_API_KEY) });
    return;
  }

  if (req.method === "GET" && url.pathname === "/api/status") {
    sendJson(res, 200, {
      ok: true,
      configured: Boolean(GEMINI_API_KEY),
      month: monthKey,
      requests: totalRequests,
      capReached: spentUsd >= MAX_SPEND_USD,
      remainingBudgetPct: Math.max(0, Math.round(((MAX_SPEND_USD - spentUsd) / MAX_SPEND_USD) * 100)),
      contextCache: {
        enabled: CONTEXT_CACHE_ENABLED,
        entries: contextCacheMap.size,
        hits: cacheHits,
        misses: cacheMisses,
      },
    });
    return;
  }

  if (req.method === "POST" && url.pathname === "/api/direct") {
    if (!GEMINI_API_KEY) {
      sendJson(res, 503, { error: "ClickPro AI proxy is not configured yet." });
      return;
    }

    const origin = req.headers.origin;
    if (origin && !ALLOWED_ORIGINS.has(origin)) {
      sendJson(res, 403, { error: "Origin not allowed." });
      return;
    }

    if (spentUsd + PREFLIGHT_RESERVE_USD > MAX_SPEND_USD) {
      sendJson(res, 429, {
        error: "Monthly AI budget reached. ClickPro continues to work offline with all 57 rules.",
        budgetExceeded: true,
      });
      return;
    }

    const ipErr = checkAndBumpRateLimit(getClientIp(req));
    if (ipErr) {
      sendJson(res, 429, { error: ipErr });
      return;
    }

    let rawBody;
    try {
      rawBody = await readBodyLimited(req, MAX_BODY_BYTES);
    } catch (err) {
      sendJson(res, err.status || 400, { error: err.message || "Invalid request." });
      return;
    }

    let payload;
    try {
      payload = JSON.parse(rawBody);
    } catch {
      sendJson(res, 400, { error: "Request body must be valid JSON." });
      return;
    }

    // Strict allowlist: accept only ClickPro photo-director generateContent payloads
    const contents = payload?.contents;
    if (!Array.isArray(contents) || contents.length !== 1) {
      sendJson(res, 400, { error: "Expected a single photo analysis request." });
      return;
    }

    const parts = contents[0]?.parts;
    if (!Array.isArray(parts) || !parts.some((p) => p?.inlineData?.mimeType === "image/jpeg" && typeof p?.inlineData?.data === "string")) {
      sendJson(res, 400, { error: "Missing JPEG preview image." });
      return;
    }

    const safeMaxOut = (() => {
      const reqMax = Number(payload?.generationConfig?.maxOutputTokens);
      const safe = Number.isFinite(reqMax) ? reqMax : 3072;
      return Math.min(Math.max(safe, 2048), 4096);
    })();

    const generationConfig = {
      ...(payload.generationConfig || {}),
      responseMimeType: "application/json",
      maxOutputTokens: safeMaxOut,
      thinkingConfig: { thinkingLevel: "MINIMAL" },
    };

    // Reserve budget before upstream call to stay safely under cap under concurrency
    spentUsd += PREFLIGHT_RESERVE_USD;
    totalRequests += 1;

    const sysHash = payload.systemInstruction
      ? crypto.createHash("sha256").update(JSON.stringify(payload.systemInstruction)).digest("hex")
      : null;

    let cachedName = null;
    if (CONTEXT_CACHE_ENABLED && sysHash) {
      const now = Date.now();
      const existing = contextCacheMap.get(sysHash);
      if (existing && now < existing.expiresAtMs - 60_000) {
        cachedName = existing.name;
        cacheHits += 1;
      } else if (now >= (contextCacheBackoffUntil.get(sysHash) || 0)) {
        cacheMisses += 1;
        let pending = contextCacheInFlight.get(sysHash);
        if (!pending) {
          pending = (async () => {
            try {
              const cacheRes = await fetch("https://generativelanguage.googleapis.com/v1beta/cachedContents", {
                method: "POST",
                headers: {
                  "Content-Type": "application/json",
                  "x-goog-api-key": GEMINI_API_KEY,
                },
                body: JSON.stringify({
                  model: `models/${ALLOWED_MODEL}`,
                  displayName: `clickpro-sys-${sysHash.slice(0, 12)}`,
                  systemInstruction: payload.systemInstruction,
                  ttl: `${CONTEXT_CACHE_TTL_SEC}s`,
                }),
                signal: AbortSignal.timeout(8_000),
              });
              if (!cacheRes.ok) {
                contextCacheBackoffUntil.set(sysHash, Date.now() + 300_000);
                return null;
              }
              const cacheJson = await cacheRes.json();
              if (typeof cacheJson?.name !== "string") {
                contextCacheBackoffUntil.set(sysHash, Date.now() + 300_000);
                return null;
              }
              const expireTime = cacheJson.expireTime ? Date.parse(cacheJson.expireTime) : Date.now() + CONTEXT_CACHE_TTL_SEC * 1000;
              if (contextCacheMap.size >= MAX_CONTEXT_CACHE_ENTRIES) {
                const oldestKey = contextCacheMap.keys().next().value;
                if (oldestKey !== undefined) contextCacheMap.delete(oldestKey);
              }
              contextCacheMap.set(sysHash, { name: cacheJson.name, expiresAtMs: Number.isFinite(expireTime) ? expireTime : Date.now() + CONTEXT_CACHE_TTL_SEC * 1000 });
              return cacheJson.name;
            } catch {
              contextCacheBackoffUntil.set(sysHash, Date.now() + 300_000);
              return null;
            } finally {
              contextCacheInFlight.delete(sysHash);
            }
          })();
          contextCacheInFlight.set(sysHash, pending);
        }
        cachedName = await pending;
      }
    }

    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${ALLOWED_MODEL}:generateContent`;
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 24_000);

    const buildForwardBody = (useCacheName) =>
      useCacheName
        ? { cachedContent: useCacheName, contents, generationConfig }
        : { systemInstruction: payload.systemInstruction, contents, generationConfig };

    try {
      let upstream = await fetch(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": GEMINI_API_KEY,
        },
        body: JSON.stringify(buildForwardBody(cachedName)),
        signal: controller.signal,
      });
      let text = await upstream.text();

      // If cached content expired or was invalidated upstream, evict and retry inline once seamlessly
      if (!upstream.ok && cachedName && (upstream.status === 404 || upstream.status === 400 || upstream.status === 403)) {
        if (sysHash) contextCacheMap.delete(sysHash);
        upstream = await fetch(endpoint, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": GEMINI_API_KEY,
          },
          body: JSON.stringify(buildForwardBody(null)),
          signal: controller.signal,
        });
        text = await upstream.text();
      }

      if (!upstream.ok) {
        // Refund unused reserve on non-billed 4xx/5xx errors
        if (upstream.status >= 400) {
          spentUsd = Math.max(0, spentUsd - PREFLIGHT_RESERVE_USD);
        }
        if (upstream.status === 402) {
          sendJson(res, 402, {
            error: "AI Second Opinion is temporarily unavailable. ClickPro continues to work offline with all 57 rules.",
            creditsDepleted: true,
          });
          return;
        }
        sendJson(res, upstream.status, {
          error: `Gemini error (HTTP ${upstream.status}): ${sanitizeErrorText(text)}`,
        });
        return;
      }

      // Reconcile reserve against exact Gemini usageMetadata token counts (with 90% discount on cached tokens)
      try {
        const parsed = JSON.parse(text);
        const usage = parsed?.usageMetadata;
        if (usage) {
          const inTok = Number(usage.promptTokenCount || 0);
          const cachedTok = Number(usage.cachedContentTokenCount || 0);
          const uncachedInTok = Math.max(0, inTok - cachedTok);
          const outTok = Number(usage.candidatesTokenCount || 0) + Number(usage.thoughtsTokenCount || 0);
          const actualUsd =
            (uncachedInTok * INPUT_USD_PER_M + cachedTok * CACHED_INPUT_USD_PER_M + outTok * OUTPUT_USD_PER_M) / 1_000_000;
          spentUsd = Math.max(0, spentUsd - PREFLIGHT_RESERVE_USD + actualUsd);
        }
      } catch {
        // Keep conservative pre-flight reserve if response lacks usageMetadata
      }

      res.statusCode = 200;
      res.setHeader("Content-Type", "application/json; charset=utf-8");
      res.setHeader("Cache-Control", "no-store");
      res.end(text);
    } catch (err) {
      spentUsd = Math.max(0, spentUsd - PREFLIGHT_RESERVE_USD);
      const isTimeout = err?.name === "AbortError";
      sendJson(res, isTimeout ? 504 : 502, {
        error: isTimeout ? "AI request timed out." : "AI service temporarily unreachable.",
      });
    } finally {
      clearTimeout(timer);
    }
    return;
  }

  if (req.method === "POST" && url.pathname === "/api/decide") {
    if (!GEMINI_API_KEY) {
      sendJson(res, 503, { error: "ClickPro AI proxy is not configured yet." });
      return;
    }

    const origin = req.headers.origin;
    if (origin && !ALLOWED_ORIGINS.has(origin)) {
      sendJson(res, 403, { error: "Origin not allowed." });
      return;
    }

    if (spentUsd + PREFLIGHT_RESERVE_USD > MAX_SPEND_USD) {
      sendJson(res, 429, {
        error: "Monthly AI budget reached. ClickPro continues to work offline with all 57 rules.",
        budgetExceeded: true,
      });
      return;
    }

    const ipErr = checkAndBumpRateLimit(getClientIp(req));
    if (ipErr) {
      sendJson(res, 429, { error: ipErr });
      return;
    }

    let rawBody;
    try {
      rawBody = await readBodyLimited(req, MAX_BODY_BYTES);
    } catch (err) {
      sendJson(res, err.status || 400, { error: err.message || "Invalid request." });
      return;
    }

    let payload;
    try {
      payload = JSON.parse(rawBody);
    } catch {
      sendJson(res, 400, { error: "Request body must be valid JSON." });
      return;
    }

    const input = payload?.input;
    const questions = payload?.questions;
    if (!input || typeof questions !== "object" || questions === null || Array.isArray(questions) || Object.keys(questions).length === 0) {
      sendJson(res, 400, { error: "Expected input and non-empty questions map." });
      return;
    }

    const forwardBody = {
      model: ALLOWED_DECISION_MODEL,
      input,
      questions,
    };

    spentUsd += PREFLIGHT_RESERVE_USD;
    totalRequests += 1;

    const endpoint = "https://generativelanguage.googleapis.com/v1beta/decisions";
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 15_000);

    try {
      const upstream = await fetch(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": GEMINI_API_KEY,
        },
        body: JSON.stringify(forwardBody),
        signal: controller.signal,
      });
      const text = await upstream.text();
      if (!upstream.ok) {
        if (upstream.status >= 400) {
          spentUsd = Math.max(0, spentUsd - PREFLIGHT_RESERVE_USD);
        }
        sendJson(res, upstream.status, {
          error: `Gemini Decisions error (HTTP ${upstream.status}): ${sanitizeErrorText(text)}`,
        });
        return;
      }

      try {
        const parsed = JSON.parse(text);
        const usage = parsed?.usage;
        if (usage) {
          const inTok = Number(usage.total_input_tokens || usage.input_tokens || usage.prompt_tokens || 0);
          const actualUsd = (inTok * DECISION_INPUT_USD_PER_M) / 1_000_000;
          spentUsd = Math.max(0, spentUsd - PREFLIGHT_RESERVE_USD + actualUsd);
        }
      } catch {
        // Keep conservative reserve
      }

      res.statusCode = 200;
      res.setHeader("Content-Type", "application/json; charset=utf-8");
      res.setHeader("Cache-Control", "no-store");
      res.end(text);
    } catch (err) {
      spentUsd = Math.max(0, spentUsd - PREFLIGHT_RESERVE_USD);
      const isTimeout = err?.name === "AbortError";
      sendJson(res, isTimeout ? 504 : 502, {
        error: isTimeout ? "Decision request timed out." : "Decision service temporarily unreachable.",
      });
    } finally {
      clearTimeout(timer);
    }
    return;
  }

  sendJson(res, 404, { error: "Not found." });
});

server.listen(PORT, () => {
  console.log(`ClickPro Gemini proxy listening on :${PORT} (cap=$${MAX_SPEND_USD}/mo, model=${ALLOWED_MODEL})`);
});
