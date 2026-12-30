/**
 * ClickPro Live Photography Rule Guides Overlay (Canvas 2D)
 *
 * Visually proves non-color photography rules directly on Before/After previews:
 *  - Golden Composition Crop frame & dimmed outer trim
 *  - Rule-of-Thirds lines & 4 power points
 *  - Subject focal target & elliptical Spotlight / Shallow Depth-of-Field ring
 *  - Looking Room / Lead Room directional gaze arrow
 *  - Detected Horizon guide line
 *
 * Never baked into full-res JPEG exports.
 */

function drawPill(ctx, x, y, text, bg, fg, fontSize) {
  ctx.save();
  ctx.font = `600 ${fontSize}px -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif`;
  const padX = Math.round(fontSize * 0.65);
  const padY = Math.round(fontSize * 0.35);
  const tw = ctx.measureText(text).width;
  const bw = tw + padX * 2;
  const bh = fontSize + padY * 2;
  const bx = Math.max(6, Math.min(ctx.canvas.width - bw - 6, x));
  const by = Math.max(6, Math.min(ctx.canvas.height - bh - 6, y));
  const r = Math.round(bh / 2);

  ctx.fillStyle = bg;
  ctx.beginPath();
  ctx.roundRect(bx, by, bw, bh, r);
  ctx.fill();

  ctx.fillStyle = fg;
  ctx.textBaseline = "middle";
  ctx.fillText(text, bx + padX, by + bh * 0.52);
  ctx.restore();
}

function drawThirdsGrid(ctx, rx, ry, rw, rh, strokeColor, dotColor, lineW) {
  ctx.save();
  ctx.strokeStyle = strokeColor;
  ctx.lineWidth = lineW;
  for (let i = 1; i <= 2; i++) {
    const gx = rx + (rw * i) / 3;
    const gy = ry + (rh * i) / 3;
    ctx.beginPath();
    ctx.moveTo(gx, ry);
    ctx.lineTo(gx, ry + rh);
    ctx.moveTo(rx, gy);
    ctx.lineTo(rx + rw, gy);
    ctx.stroke();
  }
  // Four golden power-point intersections
  const dotR = Math.max(2.5, lineW * 2.2);
  ctx.fillStyle = dotColor;
  for (let ix = 1; ix <= 2; ix++) {
    for (let iy = 1; iy <= 2; iy++) {
      ctx.beginPath();
      ctx.arc(rx + (rw * ix) / 3, ry + (rh * iy) / 3, dotR, 0, Math.PI * 2);
      ctx.fill();
    }
  }
  ctx.restore();
}

/**
 * Draws active non-color photography guides onto the Original (Before) canvas.
 */
export function drawOriginalGuides(ctx, w, h, guides, showGuides = true) {
  if (!showGuides || !guides || w < 32 || h < 32) return;
  const lineW = Math.max(1.2, w / 620);
  const fontSize = Math.max(11, Math.min(15, Math.round(w / 56)));

  const crop = guides.cropRect && guides.cropRect.enabled ? guides.cropRect : null;
  const rx = crop ? Math.round(crop.x * w) : 0;
  const ry = crop ? Math.round(crop.y * h) : 0;
  const rw = crop ? Math.round(crop.width * w) : w;
  const rh = crop ? Math.round(crop.height * h) : h;

  ctx.save();

  // 1. Dim trimmed outer border & draw golden Composition Crop Frame
  if (crop) {
    ctx.fillStyle = "rgba(8, 10, 15, 0.54)";
    ctx.fillRect(0, 0, w, ry);
    ctx.fillRect(0, ry + rh, w, h - (ry + rh));
    ctx.fillRect(0, ry, rx, rh);
    ctx.fillRect(rx + rw, ry, w - (rx + rw), rh);

    drawThirdsGrid(ctx, rx, ry, rw, rh, "rgba(233, 196, 106, 0.42)", "rgba(233, 196, 106, 0.85)", lineW);

    // Crisp warm-gold crop frame + corner brackets
    ctx.strokeStyle = "#e9c46a";
    ctx.lineWidth = Math.max(2, w / 340);
    ctx.strokeRect(rx + 1, ry + 1, rw - 2, rh - 2);
  } else {
    drawThirdsGrid(ctx, 0, 0, w, h, "rgba(255, 255, 255, 0.22)", "rgba(233, 196, 106, 0.55)", lineW);
  }

  // 2. Detected horizon line (if confident)
  if (typeof guides.horizonNormY === "number" && guides.horizonNormY >= 0.08 && guides.horizonNormY <= 0.92) {
    const hy = guides.horizonNormY * h;
    ctx.save();
    ctx.strokeStyle = "rgba(110, 212, 255, 0.70)";
    ctx.setLineDash([6, 5]);
    ctx.lineWidth = Math.max(1.4, lineW * 1.1);
    ctx.beginPath();
    ctx.moveTo(0, hy);
    ctx.lineTo(w, hy);
    ctx.stroke();
    ctx.restore();
  }

  // 3. Human Darkroom Local Masks (Graduated ND Linear Filters + Radial Dodge/Burn Brushes)
  const dr = guides.darkroom;
  if (dr) {
    if (Array.isArray(dr.linearMasks)) {
      for (const m of dr.linearMasks) {
        const x0 = m.sx * w;
        const y0 = m.sy * h;
        const x1 = m.ex * w;
        const y1 = m.ey * h;
        const isBurn = (m.exp || 0) < 0;
        const col = isBurn ? "rgba(125, 211, 252, 0.85)" : "rgba(251, 191, 36, 0.85)";
        ctx.save();
        ctx.strokeStyle = col;
        ctx.lineWidth = Math.max(1.5, lineW * 1.2);
        ctx.setLineDash([5, 4]);
        ctx.beginPath();
        ctx.moveTo(x0, y0);
        ctx.lineTo(x1, y1);
        ctx.stroke();
        // Perpendicular feather end-bar (Lightroom graduated filter visual cue)
        const ang = Math.atan2(y1 - y0, x1 - x0) + Math.PI / 2;
        const barHalf = Math.max(20, w * 0.08);
        ctx.setLineDash([]);
        ctx.beginPath();
        ctx.moveTo(x1 - Math.cos(ang) * barHalf, y1 - Math.sin(ang) * barHalf);
        ctx.lineTo(x1 + Math.cos(ang) * barHalf, y1 + Math.sin(ang) * barHalf);
        ctx.stroke();
        ctx.fillStyle = col;
        ctx.beginPath();
        ctx.arc(x0, y0, Math.max(3.5, lineW * 2.4), 0, Math.PI * 2);
        ctx.fill();
        ctx.restore();
        drawPill(
          ctx,
          (x0 + x1) * 0.5 + 8,
          (y0 + y1) * 0.5 - fontSize * 0.8,
          m.label || "Grad ND",
          "rgba(11, 16, 26, 0.84)",
          isBurn ? "#7dd3fc" : "#fbbf24",
          Math.max(10, fontSize - 2)
        );
      }
    }
    if (Array.isArray(dr.radialMasks)) {
      for (const m of dr.radialMasks) {
        const cx = m.cx * w;
        const cy = m.cy * h;
        const rx = (1.0 / m.invRx) * w;
        const ry = (1.0 / m.invRy) * h;
        const isDodge = (m.exp || 0) + (m.sh || 0) * 0.5 >= 0;
        const stroke = isDodge ? "rgba(251, 191, 36, 0.78)" : "rgba(196, 181, 253, 0.78)";
        ctx.save();
        ctx.strokeStyle = stroke;
        ctx.setLineDash([6, 4]);
        ctx.lineWidth = Math.max(1.4, lineW * 1.15);
        ctx.beginPath();
        ctx.ellipse(cx, cy, rx, ry, 0, 0, Math.PI * 2);
        ctx.stroke();
        ctx.restore();
        drawPill(
          ctx,
          cx - rx * 0.4,
          cy - ry - fontSize * 1.5,
          m.label || (isDodge ? "Bounce Light" : "Burn"),
          "rgba(11, 16, 26, 0.84)",
          isDodge ? "#fbbf24" : "#c4b5fd",
          Math.max(10, fontSize - 2)
        );
      }
    }
  }

  // 3B. Deterministic 57-Rule Live Guides (T6 Sky ND, C5 Symmetry Axis, C6 Leading Lines, C4 Eye Line)
  const s57 = guides.signals57;
  if (s57) {
    // T6 Auto Sky Density ND bar (only when AI darkroom didn't already draw its own sky ND)
    if (s57.skyDensityApplied && !dr) {
      const syEnd = Math.round(Math.min(0.7, Math.max(0.2, s57.skyHorizonY || 0.44)) * h);
      ctx.save();
      ctx.strokeStyle = "rgba(125, 211, 252, 0.80)";
      ctx.lineWidth = Math.max(1.4, lineW * 1.15);
      ctx.setLineDash([5, 4]);
      ctx.beginPath();
      ctx.moveTo(w * 0.5, 4);
      ctx.lineTo(w * 0.5, syEnd);
      ctx.stroke();
      ctx.setLineDash([]);
      const barHalf = Math.max(20, w * 0.08);
      ctx.beginPath();
      ctx.moveTo(w * 0.5 - barHalf, syEnd);
      ctx.lineTo(w * 0.5 + barHalf, syEnd);
      ctx.stroke();
      ctx.restore();
      drawPill(
        ctx,
        w * 0.5 + 8,
        Math.max(10, syEnd * 0.42),
        "T6 Sky ND −0.22 EV",
        "rgba(11, 16, 26, 0.84)",
        "#7dd3fc",
        Math.max(10, fontSize - 2)
      );
    }

    // C6 Leading Lines converging toward vanishing point
    if (Array.isArray(s57.leadingLines) && s57.leadingLines.length >= 2) {
      ctx.save();
      ctx.strokeStyle = "rgba(125, 211, 252, 0.52)";
      ctx.setLineDash([5, 4]);
      ctx.lineWidth = Math.max(1.2, lineW);
      for (const seg of s57.leadingLines) {
        ctx.beginPath();
        ctx.moveTo(seg.x1 * w, seg.y1 * h);
        ctx.lineTo(seg.x2 * w, seg.y2 * h);
        ctx.stroke();
      }
      if (s57.vanishingPoint) {
        ctx.setLineDash([]);
        ctx.fillStyle = "rgba(125, 211, 252, 0.90)";
        ctx.beginPath();
        ctx.arc(s57.vanishingPoint.x * w, s57.vanishingPoint.y * h, Math.max(3.5, lineW * 2.5), 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.restore();
    }

    // C5 Symmetry Axis override indicator
    if (s57.hasSymmetryOverride && !crop) {
      ctx.save();
      ctx.strokeStyle = "rgba(233, 196, 106, 0.62)";
      ctx.setLineDash([4, 4]);
      ctx.lineWidth = Math.max(1.3, lineW * 1.1);
      ctx.beginPath();
      ctx.moveTo(w * 0.5, 0);
      ctx.lineTo(w * 0.5, h);
      ctx.stroke();
      ctx.restore();
      drawPill(
        ctx,
        w * 0.5 + 8,
        h - fontSize * 2.2,
        "C5 Symmetry / 1-Pt Kept",
        "rgba(11, 16, 26, 0.86)",
        "#e9c46a",
        Math.max(10, fontSize - 1)
      );
    }

    // C4 Upper-third eye-line subtle marker on portraits
    if (typeof s57.eyeLineY === "number" && s57.eyeLineY > 0.10 && s57.eyeLineY < 0.70) {
      const ey = s57.eyeLineY * h;
      ctx.save();
      ctx.strokeStyle = "rgba(167, 243, 208, 0.65)";
      ctx.setLineDash([3, 4]);
      ctx.lineWidth = Math.max(1.1, lineW);
      ctx.beginPath();
      ctx.moveTo(w * 0.16, ey);
      ctx.lineTo(w * 0.84, ey);
      ctx.stroke();
      ctx.restore();
    }
  }

  // 4. Elliptical Subject Spotlight / Depth-of-Field focal zone
  const zone = guides.dof || guides.spotlight;
  if (zone) {
    const zx = (zone.focusX ?? zone.x ?? guides.subjectX ?? 0.5) * w;
    const zy = (zone.focusY ?? zone.y ?? guides.subjectY ?? 0.45) * h;
    const zrx = (zone.radiusX ?? 0.26) * w;
    const zry = (zone.radiusY ?? 0.34) * h;
    ctx.save();
    ctx.strokeStyle = guides.dof ? "rgba(110, 231, 183, 0.82)" : "rgba(233, 196, 106, 0.72)";
    ctx.setLineDash([7, 5]);
    ctx.lineWidth = Math.max(1.5, lineW * 1.25);
    ctx.beginPath();
    ctx.ellipse(zx, zy, zrx, zry, 0, 0, Math.PI * 2);
    ctx.stroke();
    ctx.restore();
  }

  // 5. Subject focal reticle & Looking Room gaze arrow
  const sx = (guides.subjectX ?? 0.5) * w;
  const sy = (guides.subjectY ?? 0.45) * h;
  const hasSubject = (guides.subjectConfidence ?? 0) >= 0.34 || Boolean(guides.spotlight || guides.dof);
  if (hasSubject) {
    const rad = Math.max(8, Math.min(18, w * 0.018));
    ctx.save();
    ctx.strokeStyle = "#e9c46a";
    ctx.lineWidth = Math.max(1.6, lineW * 1.3);
    ctx.beginPath();
    ctx.arc(sx, sy, rad, 0, Math.PI * 2);
    ctx.stroke();
    ctx.fillStyle = "#e9c46a";
    ctx.beginPath();
    ctx.arc(sx, sy, Math.max(2.5, rad * 0.22), 0, Math.PI * 2);
    ctx.fill();

    // Looking Room arrow (either AI gazeDirection or deterministic gazeBiasX)
    const dir =
      guides.gazeDirection === "right"
        ? 1
        : guides.gazeDirection === "left"
          ? -1
          : Math.abs(guides.gazeBiasX || 0) >= 0.16
            ? guides.gazeBiasX > 0
              ? 1
              : -1
            : 0;
    if (dir !== 0) {
      const arrowLen = Math.max(36, Math.min(120, w * 0.14));
      const x1 = sx + dir * (rad + 6);
      const x2 = Math.max(12, Math.min(w - 12, x1 + dir * arrowLen));
      ctx.strokeStyle = "#7dd3fc";
      ctx.fillStyle = "#7dd3fc";
      ctx.lineWidth = Math.max(2, lineW * 1.5);
      ctx.beginPath();
      ctx.moveTo(x1, sy);
      ctx.lineTo(x2, sy);
      ctx.stroke();
      const head = Math.max(7, lineW * 5);
      ctx.beginPath();
      ctx.moveTo(x2, sy);
      ctx.lineTo(x2 - dir * head, sy - head * 0.65);
      ctx.lineTo(x2 - dir * head, sy + head * 0.65);
      ctx.closePath();
      ctx.fill();
      drawPill(
        ctx,
        dir > 0 ? x1 + 4 : x2,
        sy - fontSize * 1.9,
        "Looking Room",
        "rgba(11, 16, 26, 0.86)",
        "#7dd3fc",
        Math.max(10, fontSize - 1)
      );
    }
    ctx.restore();
  }

  // 5. Crop frame pill label
  if (crop) {
    const pctW = Math.round(crop.width * 100);
    const pctH = Math.round(crop.height * 100);
    drawPill(
      ctx,
      rx + 8,
      ry + rh - fontSize * 2.1,
      `${crop.ruleApplied || "Composition Crop"} · ${pctW}%×${pctH}%`,
      "rgba(12, 14, 20, 0.88)",
      "#e9c46a",
      fontSize
    );
  }

  ctx.restore();
}

/**
 * Draws Rule-of-Thirds verification lines onto the Processed (After) preview canvas
 * so the viewer can directly verify power-point alignment & active non-color rules.
 */
export function drawProcessedGuides(ctx, w, h, guides, showGuides = true) {
  if (!showGuides || !guides || w < 32 || h < 32) return;
  const lineW = Math.max(1.0, w / 680);
  drawThirdsGrid(ctx, 0, 0, w, h, "rgba(233, 196, 106, 0.28)", "rgba(233, 196, 106, 0.72)", lineW);
}
