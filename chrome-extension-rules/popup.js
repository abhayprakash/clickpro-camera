const openStudioBtn = document.getElementById("openStudioBtn");
const localFileInput = document.getElementById("localFileInput");
const pageImagesGrid = document.getElementById("pageImagesGrid");
const pageCount = document.getElementById("pageCount");

openStudioBtn.addEventListener("click", () => {
  chrome.runtime.sendMessage({ type: "OPEN_STUDIO" }, () => window.close());
});

localFileInput.addEventListener("change", (event) => {
  const file = event.target.files?.[0];
  if (!file) return;
  const reader = new FileReader();
  reader.onload = () => {
    chrome.runtime.sendMessage(
      {
        type: "OPEN_STUDIO",
        payload: { kind: "dataUrl", dataUrl: reader.result, name: file.name },
      },
      () => window.close()
    );
  };
  reader.readAsDataURL(file);
});

async function scanActiveTabImages() {
  try {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (!tab?.id || !tab.url || /^(chrome|edge|about|chrome-extension):/.test(tab.url)) {
      pageCount.textContent = "0 found";
      pageImagesGrid.innerHTML = `<div class="empty-msg">Open any photo page (or Google Photos) to grab images from the current tab.</div>`;
      return;
    }

    const results = await chrome.scripting.executeScript({
      target: { tabId: tab.id },
      func: () => {
        const seen = new Set();
        const items = [];
        for (const img of document.querySelectorAll("img")) {
          const src = img.currentSrc || img.src;
          if (!src || seen.has(src)) continue;
          const w = img.naturalWidth || img.clientWidth;
          const h = img.naturalHeight || img.clientHeight;
          if (w < 120 || h < 120) continue;
          seen.add(src);
          items.push({ src, w, h, alt: (img.alt || "").slice(0, 48) });
          if (items.length >= 18) break;
        }
        return items;
      },
    });

    const items = results?.[0]?.result || [];
    pageCount.textContent = `${items.length} found`;

    if (items.length === 0) {
      pageImagesGrid.innerHTML = `<div class="empty-msg">No large photos found on this tab yet. Open Studio to drag-and-drop local files or test built-in samples!</div>`;
      return;
    }

    pageImagesGrid.innerHTML = "";
    for (const item of items) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "thumb-btn";
      btn.title = item.alt || item.src;

      const img = document.createElement("img");
      img.src = item.src;
      img.alt = item.alt || "Page photo";

      const dims = document.createElement("span");
      dims.className = "thumb-dims";
      dims.textContent = `${item.w}×${item.h}`;

      btn.appendChild(img);
      btn.appendChild(dims);
      btn.addEventListener("click", () => {
        chrome.runtime.sendMessage(
          {
            type: "OPEN_STUDIO",
            payload: {
              kind: item.src.startsWith("data:") ? "dataUrl" : "url",
              srcUrl: item.src,
              dataUrl: item.src.startsWith("data:") ? item.src : null,
              name: item.alt || "page-photo.jpg",
              sourceTabId: tab.id,
            },
          },
          () => window.close()
        );
      });
      pageImagesGrid.appendChild(btn);
    }
  } catch (_) {
    pageCount.textContent = "Unavailable";
    pageImagesGrid.innerHTML = `<div class="empty-msg">Cannot scan restricted browser pages. Click <strong>Open ClickPro Studio</strong> above to load local photos or built-in samples.</div>`;
  }
}

scanActiveTabImages();
