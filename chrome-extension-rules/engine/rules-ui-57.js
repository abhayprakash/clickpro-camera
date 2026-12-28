/**
 * Shared Pure-DOM 57-Rule Photography Explorer UI Component (Zero AI)
 * Renders all 57 photography rules across 7 disciplines with search, discipline filters,
 * master discipline toggles, individual rule toggles, Gasp Score, and live per-photo telemetry.
 */
import { PHOTOGRAPHY_RULES_57, RULE_CATEGORIES_7 } from "./rules-catalog-57.js";

function esc(str) {
  return String(str || "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

export function createRules57Explorer({ hostEl, rule57Map, onChange }) {
  let activeCat = "ALL";
  let searchQuery = "";
  let latestRules57 = null;
  let latestSummary57 = null;
  const openGroups = new Set(["Composition", "Light"]);

  // Build static outer shell once so search input focus & scroll stay rock-steady
  hostEl.innerHTML = `
    <div class="r57-summary-card" id="r57SummaryCard">
      <div class="r57-summary-top">
        <span class="r57-count-title" id="r57CountTitle">57 / 57 Rules Active</span>
        <span class="r57-gasp-badge" id="r57GaspBadge">Gasp —</span>
      </div>
      <div class="r57-stat-pills" id="r57StatPills"></div>
    </div>
    <div class="r57-controls-bar">
      <input type="search" class="r57-search" id="r57SearchInput" placeholder="Search all 57 rules (e.g. Looking Room, T6, sky, skin…)" />
      <div class="r57-cat-chips" id="r57CatChips"></div>
    </div>
    <div id="r57ListHost"></div>
  `;

  const countTitleEl = hostEl.querySelector("#r57CountTitle");
  const gaspBadgeEl = hostEl.querySelector("#r57GaspBadge");
  const statPillsEl = hostEl.querySelector("#r57StatPills");
  const searchInput = hostEl.querySelector("#r57SearchInput");
  const catChipsEl = hostEl.querySelector("#r57CatChips");
  const listHostEl = hostEl.querySelector("#r57ListHost");

  function renderChips() {
    const chips = [
      { id: "ALL", label: "All 57" },
      ...RULE_CATEGORIES_7.map((c) => ({ id: c.id, label: `${c.short} ${c.count}` })),
    ];
    catChipsEl.innerHTML = chips
      .map(
        (ch) =>
          `<button type="button" class="r57-chip${activeCat === ch.id ? " active" : ""}" data-cat="${esc(ch.id)}">${esc(ch.label)}</button>`
      )
      .join("");
    catChipsEl.querySelectorAll(".r57-chip").forEach((btn) => {
      btn.addEventListener("click", () => {
        activeCat = btn.dataset.cat;
        if (activeCat !== "ALL") openGroups.add(activeCat);
        renderChips();
        renderList();
      });
    });
  }

  function renderSummary() {
    const enabledCount = PHOTOGRAPHY_RULES_57.filter((r) => rule57Map[r.id] !== false).length;
    countTitleEl.textContent = `${enabledCount} / ${PHOTOGRAPHY_RULES_57.length} Photography Rules Active`;
    if (latestSummary57) {
      gaspBadgeEl.textContent = `Gasp ${latestSummary57.gaspScore}/100`;
      statPillsEl.innerHTML = `
        <span class="r57-stat-pill r57-stat-applied">${latestSummary57.appliedCount} Applied</span>
        <span class="r57-stat-pill r57-stat-verified">${latestSummary57.verifiedCount} Guardrails Verified</span>
        <span class="r57-stat-pill r57-stat-standby">${latestSummary57.standbyCount} Scene Standby</span>
      `;
    } else {
      gaspBadgeEl.textContent = "57 Rules";
      statPillsEl.innerHTML = `<span class="r57-stat-pill r57-stat-standby">Analyzing photo…</span>`;
    }
  }

  function renderList() {
    const evalById = new Map();
    if (Array.isArray(latestRules57)) {
      for (const item of latestRules57) evalById.set(item.id, item);
    }

    const q = searchQuery.trim().toLowerCase();
    const catsToShow =
      activeCat === "ALL" ? RULE_CATEGORIES_7 : RULE_CATEGORIES_7.filter((c) => c.id === activeCat);

    const htmlParts = [];
    for (const cat of catsToShow) {
      const catRules = PHOTOGRAPHY_RULES_57.filter((r) => r.category === cat.id);
      const filtered = q
        ? catRules.filter((r) => {
            const ev = evalById.get(r.id);
            const hay = `${r.id} ${r.name} ${r.why} ${r.category} ${ev?.detail || ""}`.toLowerCase();
            return hay.includes(q);
          })
        : catRules;

      if (filtered.length === 0) continue;

      const enabledInCat = catRules.filter((r) => rule57Map[r.id] !== false).length;
      const appliedInCat = catRules.filter((r) => evalById.get(r.id)?.status === "APPLIED").length;
      const isOpen = Boolean(q) || activeCat !== "ALL" || openGroups.has(cat.id);

      const rowsHtml = filtered
        .map((r) => {
          const ev = evalById.get(r.id);
          const checked = rule57Map[r.id] !== false;
          const status = ev?.status || (checked ? "VERIFIED" : "OFF");
          const detail = ev?.detail || r.why;
          return `
            <label class="r57-row" title="${esc(r.why)}">
              <input type="checkbox" data-rule57-id="${esc(r.id)}" ${checked ? "checked" : ""} />
              <span class="r57-row-body">
                <span class="r57-row-head">
                  <span class="r57-row-title"><span class="r57-id-tag">${esc(r.id)}</span>${esc(r.name)}</span>
                  <span class="r57-status r57-status-${esc(status)}">${esc(status)}</span>
                </span>
                <div class="r57-row-detail">${esc(detail)}</div>
              </span>
            </label>
          `;
        })
        .join("");

      htmlParts.push(`
        <details class="r57-accordion" data-cat-group="${esc(cat.id)}" ${isOpen ? "open" : ""}>
          <summary class="r57-acc-summary">
            <span class="r57-acc-left">
              <input type="checkbox" class="r57-cat-master" data-cat-master="${esc(cat.id)}" ${enabledInCat > 0 ? "checked" : ""} title="Toggle all ${cat.count} ${esc(cat.title)} rules" />
              <span class="r57-acc-title">${esc(cat.title)}</span>
            </span>
            <span class="r57-acc-meta">${enabledInCat}/${cat.count}${appliedInCat > 0 ? ` · ${appliedInCat} fired` : ""}</span>
          </summary>
          <div class="r57-rule-list">${rowsHtml}</div>
        </details>
      `);
    }

    listHostEl.innerHTML =
      htmlParts.length > 0
        ? htmlParts.join("")
        : `<div class="panel-note">No rules match "${esc(searchQuery)}".</div>`;

    // Track accordion open/close state
    listHostEl.querySelectorAll("details.r57-accordion").forEach((det) => {
      det.addEventListener("toggle", () => {
        const cid = det.dataset.catGroup;
        if (det.open) openGroups.add(cid);
        else openGroups.delete(cid);
      });
    });

    // Discipline master toggles
    listHostEl.querySelectorAll("input.r57-cat-master").forEach((cb) => {
      cb.addEventListener("click", (e) => e.stopPropagation());
      cb.addEventListener("change", () => {
        const cid = cb.dataset.catMaster;
        for (const r of PHOTOGRAPHY_RULES_57) {
          if (r.category === cid) rule57Map[r.id] = cb.checked;
        }
        renderSummary();
        renderList();
        onChange();
      });
    });

    // Individual rule toggles (all 57)
    listHostEl.querySelectorAll("input[data-rule57-id]").forEach((cb) => {
      cb.addEventListener("change", () => {
        rule57Map[cb.dataset.rule57Id] = cb.checked;
        renderSummary();
        onChange();
      });
    });
  }

  searchInput.addEventListener("input", () => {
    searchQuery = searchInput.value;
    renderList();
  });

  renderChips();
  renderSummary();
  renderList();

  return {
    updateReport(rules57, summary57) {
      latestRules57 = rules57 || null;
      latestSummary57 = summary57 || null;
      renderSummary();
      renderList();
    },
    setAll(enabled) {
      for (const r of PHOTOGRAPHY_RULES_57) rule57Map[r.id] = Boolean(enabled);
      renderSummary();
      renderList();
    },
    refresh() {
      renderSummary();
      renderList();
    },
  };
}
