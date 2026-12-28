const MENU_ID = "clickpro-test-image";

function registerContextMenu() {
  chrome.contextMenus.removeAll(() => {
    chrome.contextMenus.create({
      id: MENU_ID,
      title: "Test with ClickPro",
      contexts: ["image"],
    });
  });
}

chrome.runtime.onInstalled.addListener(registerContextMenu);
chrome.runtime.onStartup.addListener(registerContextMenu);

async function openOrFocusStudio(payload) {
  if (payload) {
    await chrome.storage.local.set({ clickproPendingImage: payload });
  }
  const studioUrl = chrome.runtime.getURL("studio.html");
  const tabs = await chrome.tabs.query({ url: `${studioUrl}*` });
  if (tabs.length > 0 && tabs[0].id != null) {
    const tab = tabs[0];
    await chrome.tabs.update(tab.id, { active: true });
    if (tab.windowId != null) {
      await chrome.windows.update(tab.windowId, { focused: true });
    }
    if (payload) {
      chrome.tabs.sendMessage(tab.id, { type: "CLICKPRO_LOAD_PENDING" }).catch(() => {});
    }
  } else {
    await chrome.tabs.create({ url: payload ? `${studioUrl}?source=pending` : studioUrl });
  }
}

async function extractImageDataUrlFromTab(tabId, srcUrl) {
  try {
    const results = await chrome.scripting.executeScript({
      target: { tabId },
      args: [srcUrl],
      func: async (targetUrl) => {
        const imgs = Array.from(document.querySelectorAll("img"));
        const match = imgs.find((img) => img.currentSrc === targetUrl || img.src === targetUrl);
        if (match && match.complete && match.naturalWidth > 0) {
          try {
            const canvas = document.createElement("canvas");
            const maxDim = 2400;
            const scale = Math.min(1, maxDim / Math.max(match.naturalWidth, match.naturalHeight));
            canvas.width = Math.max(1, Math.round(match.naturalWidth * scale));
            canvas.height = Math.max(1, Math.round(match.naturalHeight * scale));
            const ctx = canvas.getContext("2d");
            ctx.drawImage(match, 0, 0, canvas.width, canvas.height);
            return canvas.toDataURL("image/jpeg", 0.95);
          } catch (_) {
            // Tainted canvas; fall through to credentialed fetch
          }
        }
        try {
          const resp = await fetch(targetUrl, { credentials: "include" });
          const blob = await resp.blob();
          return await new Promise((resolve, reject) => {
            const reader = new FileReader();
            reader.onload = () => resolve(reader.result);
            reader.onerror = () => reject(new Error("read failed"));
            reader.readAsDataURL(blob);
          });
        } catch (_) {
          return null;
        }
      },
    });
    return results?.[0]?.result || null;
  } catch (_) {
    return null;
  }
}

function guessFilename(urlStr) {
  try {
    const u = new URL(urlStr);
    const last = u.pathname.split("/").filter(Boolean).pop() || "web-photo.jpg";
    return decodeURIComponent(last).slice(0, 64);
  } catch (_) {
    return "web-photo.jpg";
  }
}

chrome.contextMenus.onClicked.addListener(async (info, tab) => {
  if (info.menuItemId !== MENU_ID || !info.srcUrl) return;
  const srcUrl = info.srcUrl;
  const name = guessFilename(srcUrl);

  // For blob: URLs (e.g. local previews or canvas blobs), extract inside the owning tab
  if (srcUrl.startsWith("blob:") && tab?.id != null) {
    const dataUrl = await extractImageDataUrlFromTab(tab.id, srcUrl);
    if (dataUrl) {
      await openOrFocusStudio({ kind: "dataUrl", dataUrl, name, pageUrl: info.pageUrl || "" });
      return;
    }
  }

  // For http(s) or data: URLs, pass directly so studio.html (which has extension host_permissions)
  // fetches full resolution without hitting storage.local size limits.
  await openOrFocusStudio({
    kind: srcUrl.startsWith("data:") ? "dataUrl" : "url",
    srcUrl,
    dataUrl: srcUrl.startsWith("data:") ? srcUrl : null,
    name,
    pageUrl: info.pageUrl || "",
    sourceTabId: tab?.id ?? null,
  });
});

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  if (!msg || typeof msg !== "object") return;

  if (msg.type === "OPEN_STUDIO") {
    openOrFocusStudio(msg.payload || null)
      .then(() => sendResponse({ ok: true }))
      .catch((err) => sendResponse({ ok: false, error: String(err) }));
    return true;
  }

  if (msg.type === "EXTRACT_TAB_IMAGE" && msg.tabId != null && msg.srcUrl) {
    extractImageDataUrlFromTab(msg.tabId, msg.srcUrl)
      .then((dataUrl) => sendResponse({ ok: Boolean(dataUrl), dataUrl }))
      .catch((err) => sendResponse({ ok: false, error: String(err) }));
    return true;
  }
});
