import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Headless JDK 21 visual layout renderer driven strictly by DaylightLayoutSpec constants
 * passed from UiPreviewRenderTest. Produces pixel-accurate 1080x2340 (3x density) PNGs of:
 * 1. Viewfinder (with ultra-minimal top-right Auto/Photos workflow pill)
 * 2. Last-Photo Review (Before/After wipe + Rules applied + Adjust + Edit in Photos)
 * 3. Google Photos Adjust Drawer (Lighting/Color/Detail sliders pre-populated with Daylight's auto recipe)
 */
public class UiPreviewRenderer {

    private static final float DENSITY = 3f;
    private static final int SCREEN_W = 1080;
    private static final int SCREEN_H = 2340;

    public static void main(String[] args) throws Exception {
        Map<String, String> params = new HashMap<>();
        for (String arg : args) {
            int eq = arg.indexOf('=');
            if (eq > 0) {
                params.put(arg.substring(0, eq), arg.substring(eq + 1));
            }
        }

        BufferedImage after01 = loadOrSynthetic(params.get("after01"));
        BufferedImage after02 = loadOrSynthetic(params.get("after02"));
        BufferedImage orig02 = loadOrSynthetic(params.get("orig02"));

        File viewfinderOut = new File(params.get("viewfinderOut"));
        File reviewOut = new File(params.get("reviewOut"));
        viewfinderOut.getParentFile().mkdirs();
        reviewOut.getParentFile().mkdirs();

        renderViewfinder(params, after01, after02, viewfinderOut);
        renderReview(params, orig02, after02, reviewOut);

        String adjustOutPath = params.get("adjustOut");
        if (adjustOutPath != null && !adjustOutPath.isEmpty()) {
            File adjustOut = new File(adjustOutPath);
            adjustOut.getParentFile().mkdirs();
            renderAdjustSheet(params, after02, adjustOut);
        }
    }

    private static void renderViewfinder(
        Map<String, String> p,
        BufferedImage backdrop,
        BufferedImage thumbPhoto,
        File outputFile
    ) throws Exception {
        BufferedImage canvas = new BufferedImage(SCREEN_W, SCREEN_H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        configureHints(g);

        int cBlack = intVal(p, "cBlack", 0xFF000000);
        int cGold = intVal(p, "cGold", 0xFFE9C46A);
        int cWhite = intVal(p, "cWhite", 0xFFFFFFFF);
        int cSoftWhite = intVal(p, "cSoftWhite", 0xD9FFFFFF);
        int cLookUnselected = intVal(p, "cLookUnselected", 0xC7FFFFFF);
        int cHairline = intVal(p, "cHairline", 0x33FFFFFF);
        int cScrim = intVal(p, "cScrim", 0x99000000);
        int cRichGlass = intVal(p, "cRichGlass", 0xB8000000);

        g.setColor(argb(cBlack));
        g.fillRect(0, 0, SCREEN_W, SCREEN_H);
        drawCenterCrop(g, backdrop, 0, 0, SCREEN_W, SCREEN_H);

        // Top-left minimal Flash bolt button (balanced symmetrically opposite top-right Auto pill)
        float statusInset = dp(44f);
        float flashD = dp(36f);
        float flashX = dp(18f);
        float flashY = statusInset + dp(14f);
        Ellipse2D flashCircle = new Ellipse2D.Float(flashX, flashY, flashD, flashD);
        g.setColor(argb(cRichGlass));
        g.fill(flashCircle);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(flashCircle);
        drawFlashAutoBolt(g, flashX + flashD / 2f, flashY + flashD / 2f, dp(18f), cWhite, cGold);

        // Top-right ultra-minimal Auto / Photos smoked-glass workflow pill
        String wfLabel = "Auto";
        g.setFont(new Font("SansSerif", Font.BOLD, (int) dp(11.5f)));
        FontMetrics wfm = g.getFontMetrics();
        float wfW = wfm.stringWidth(wfLabel) + dp(24f);
        float wfH = dp(26f);
        float wfX = SCREEN_W - dp(18f) - wfW;
        float wfY = statusInset + dp(16f);
        RoundRectangle2D wfPill = new RoundRectangle2D.Float(wfX, wfY, wfW, wfH, wfH, wfH);
        g.setColor(argb(cRichGlass));
        g.fill(wfPill);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(wfPill);
        g.setColor(argb(cSoftWhite));
        g.drawString(wfLabel, wfX + dp(12f), wfY + (wfH + wfm.getAscent() - wfm.getDescent()) / 2f);

        // Subtle warm-gold Tap-to-Focus reticle resting near the subject's eye-line
        float focusCx = SCREEN_W * 0.54f;
        float focusCy = SCREEN_H * 0.365f;
        float focusR = dp(28f);
        float focusTick = dp(5f);
        g.setColor(withAlpha(cGold, 0.84f));
        g.setStroke(new BasicStroke(dp(1.5f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Ellipse2D.Float(focusCx - focusR, focusCy - focusR, focusR * 2f, focusR * 2f));
        g.draw(new Line2D.Float(focusCx - focusR, focusCy, focusCx - focusR + focusTick, focusCy));
        g.draw(new Line2D.Float(focusCx + focusR - focusTick, focusCy, focusCx + focusR, focusCy));
        g.draw(new Line2D.Float(focusCx, focusCy - focusR, focusCx, focusCy - focusR + focusTick));
        g.draw(new Line2D.Float(focusCx, focusCy + focusR - focusTick, focusCx, focusCy + focusR));

        // Whisper-quiet warm-gold magnetic horizon hairline at 0.0° lock
        float cx = SCREEN_W / 2f;
        float cy = SCREEN_H / 2f;
        float halfLen = SCREEN_W * 0.22f;
        float gap = dp(10f);
        g.setColor(withAlpha(cGold, 0.88f));
        g.setStroke(new BasicStroke(dp(1.75f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Float(cx - halfLen, cy, cx - gap, cy));
        g.draw(new Line2D.Float(cx + gap, cy, cx + halfLen, cy));
        g.fill(new Ellipse2D.Float(cx - dp(2.4f), cy - dp(2.4f), dp(4.8f), dp(4.8f)));

        // Silent unitless Brilliance hairline on right edge (zero numbers, zero units)
        float trackH = dp(floatVal(p, "brillianceTrackDp", 176f));
        float trackX = SCREEN_W - dp(floatVal(p, "brillianceEndPadDp", 10f) + 24f);
        float trackTop = cy - trackH / 2f;
        float trackBottom = cy + trackH / 2f;
        g.setColor(withAlpha(cHairline, 0.42f));
        g.setStroke(new BasicStroke(dp(1.5f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Float(trackX, trackTop, trackX, trackBottom));
        g.setColor(withAlpha(cSoftWhite, 0.65f));
        g.draw(new Line2D.Float(trackX - dp(4f), cy, trackX + dp(4f), cy));

        g.setColor(withAlpha(cBlack, 0.55f));
        g.fill(new Ellipse2D.Float(trackX - dp(9.5f), cy - dp(9.5f), dp(19f), dp(19f)));
        g.setColor(withAlpha(cWhite, 0.88f));
        g.fill(new Ellipse2D.Float(trackX - dp(3.2f), cy - dp(3.2f), dp(6.4f), dp(6.4f)));
        g.setStroke(new BasicStroke(dp(1.2f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 8; i++) {
            double rad = Math.toRadians(i * 45.0);
            float ca = (float) Math.cos(rad);
            float sa = (float) Math.sin(rad);
            g.draw(new Line2D.Float(
                trackX + ca * dp(5.4f), cy + sa * dp(5.4f),
                trackX + ca * dp(7.4f), cy + sa * dp(7.4f)
            ));
        }

        // Bottom dock geometry
        float navInset = dp(40f);
        float dockBottom = SCREEN_H - navInset - dp(floatVal(p, "dockBottomPadDp", 28f));
        float shutterTouch = dp(floatVal(p, "shutterTouchDp", 80f));
        float dockCenterY = dockBottom - shutterTouch / 2f;

        // Ultra-slim 3-Look natural strip above bottom dock
        float lookStripH = dp(floatVal(p, "lookBarHeightDp", 40f));
        float lookStripBottom = dockCenterY - shutterTouch / 2f - dp(floatVal(p, "lookBarGapDp", 18f));
        float lookStripTop = lookStripBottom - lookStripH;
        String[] labels = new String[] { "True Bright", "Golden", "Crisp" };
        Font boldFont = new Font("SansSerif", Font.BOLD, (int) dp(14f));
        Font regularFont = new Font("SansSerif", Font.PLAIN, (int) dp(14f));
        g.setFont(boldFont);
        FontMetrics fm = g.getFontMetrics();
        float chipPadX = dp(floatVal(p, "lookChipPadDp", 13f));
        float[] chipW = new float[labels.length];
        float totalW = dp(12f) + dp(4f);
        for (int i = 0; i < labels.length; i++) {
            chipW[i] = fm.stringWidth(labels[i]) + chipPadX * 2f;
            totalW += chipW[i];
        }
        float stripX = cx - totalW / 2f;
        RoundRectangle2D stripShape = new RoundRectangle2D.Float(stripX, lookStripTop, totalW, lookStripH, lookStripH, lookStripH);
        g.setColor(argb(cRichGlass));
        g.fill(stripShape);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(stripShape);

        float cursorX = stripX + dp(6f);
        for (int i = 0; i < labels.length; i++) {
            boolean selected = (i == 0);
            float w = chipW[i];
            if (selected) {
                RoundRectangle2D activePill = new RoundRectangle2D.Float(
                    cursorX, lookStripTop + dp(4f), w, lookStripH - dp(8f), lookStripH, lookStripH
                );
                g.setColor(withAlpha(cWhite, 0.14f));
                g.fill(activePill);
            }
            g.setFont(selected ? boldFont : regularFont);
            g.setColor(argb(selected ? cWhite : cLookUnselected));
            FontMetrics lfm = g.getFontMetrics();
            float tx = cursorX + (w - lfm.stringWidth(labels[i])) / 2f;
            float ty = lookStripTop + (lookStripH + lfm.getAscent() - lfm.getDescent()) / 2f - dp(1.5f);
            g.drawString(labels[i], tx, ty);
            if (selected) {
                g.setColor(argb(cGold));
                g.fill(new Ellipse2D.Float(cursorX + w / 2f - dp(1.5f), lookStripBottom - dp(7.5f), dp(3f), dp(3f)));
            }
            cursorX += w + dp(2f);
        }

        // Left: Last-Photo thumbnail
        float dockPadX = dp(floatVal(p, "dockHorizPadDp", 32f));
        float thumbD = dp(floatVal(p, "thumbDp", 52f));
        float thumbR = dp(floatVal(p, "thumbRadiusDp", 14f));
        float thumbY = dockCenterY - thumbD / 2f;
        RoundRectangle2D thumbShape = new RoundRectangle2D.Float(dockPadX, thumbY, thumbD, thumbD, thumbR * 2f, thumbR * 2f);
        Shape oldClip = g.getClip();
        g.setClip(thumbShape);
        drawCenterCrop(g, thumbPhoto, (int) dockPadX, (int) thumbY, (int) thumbD, (int) thumbD);
        g.setClip(oldClip);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(thumbShape);

        // Center: Tactile Shutter button
        float ringD = dp(floatVal(p, "shutterRingDp", 76f));
        float discD = dp(floatVal(p, "shutterDiscDp", 62f));
        g.setColor(argb(cWhite));
        g.setStroke(new BasicStroke(dp(floatVal(p, "shutterStrokeDp", 3f))));
        g.draw(new Ellipse2D.Float(cx - ringD / 2f, dockCenterY - ringD / 2f, ringD, ringD));
        g.fill(new Ellipse2D.Float(cx - discD / 2f, dockCenterY - discD / 2f, discD, discD));

        // Right: Camera Flip glyph — two curved arrows with crisp arrowheads
        float flipD = dp(floatVal(p, "flipDp", 48f));
        float flipCx = SCREEN_W - dockPadX - flipD / 2f;
        Ellipse2D flipCircle = new Ellipse2D.Float(flipCx - flipD / 2f, dockCenterY - flipD / 2f, flipD, flipD);
        g.setColor(argb(cScrim));
        g.fill(flipCircle);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(flipCircle);

        g.setColor(argb(cWhite));
        g.setStroke(new BasicStroke(dp(2f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        float iconR = dp(8.5f);
        g.draw(new Arc2D.Float(flipCx - iconR, dockCenterY - iconR, iconR * 2f, iconR * 2f, 25f, 125f, Arc2D.OPEN));
        double topTipRad = Math.toRadians(25.0);
        float ttx = flipCx + (float) Math.cos(topTipRad) * iconR;
        float tty = dockCenterY - (float) Math.sin(topTipRad) * iconR;
        float al = dp(3.8f);
        g.draw(new Line2D.Float(ttx, tty, ttx - al * 1.15f, tty - al * 0.25f));
        g.draw(new Line2D.Float(ttx, tty, ttx + al * 0.15f, tty - al * 1.15f));

        g.draw(new Arc2D.Float(flipCx - iconR, dockCenterY - iconR, iconR * 2f, iconR * 2f, 205f, 125f, Arc2D.OPEN));
        double botTipRad = Math.toRadians(205.0);
        float btx = flipCx + (float) Math.cos(botTipRad) * iconR;
        float bty = dockCenterY - (float) Math.sin(botTipRad) * iconR;
        g.draw(new Line2D.Float(btx, bty, btx + al * 1.15f, bty + al * 0.25f));
        g.draw(new Line2D.Float(btx, bty, btx - al * 0.15f, bty + al * 1.15f));

        g.dispose();
        ImageIO.write(canvas, "png", outputFile);
    }

    private static void renderReview(
        Map<String, String> p,
        BufferedImage originalPhoto,
        BufferedImage daylightPhoto,
        File outputFile
    ) throws Exception {
        BufferedImage canvas = new BufferedImage(SCREEN_W, SCREEN_H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        configureHints(g);

        int cBlack = intVal(p, "cBlack", 0xFF000000);
        int cGold = intVal(p, "cGold", 0xFFE9C46A);
        int cWhite = intVal(p, "cWhite", 0xFFFFFFFF);
        int cSoftWhite = intVal(p, "cSoftWhite", 0xD9FFFFFF);
        int cHairline = intVal(p, "cHairline", 0x33FFFFFF);
        int cScrim = intVal(p, "cScrim", 0x99000000);

        g.setColor(argb(cBlack));
        g.fillRect(0, 0, SCREEN_W, SCREEN_H);

        int splitX = SCREEN_W / 2;
        float fitScale = Math.min((float) SCREEN_W / daylightPhoto.getWidth(), (float) SCREEN_H / daylightPhoto.getHeight());
        int photoH = (int) (daylightPhoto.getHeight() * fitScale);
        int photoTop = (SCREEN_H - photoH) / 2;
        int photoBottom = photoTop + photoH;

        Shape oldClip = g.getClip();
        g.setClip(0, 0, splitX, SCREEN_H);
        drawFitCenter(g, originalPhoto, SCREEN_W, SCREEN_H);
        g.setClip(splitX, 0, SCREEN_W - splitX, SCREEN_H);
        drawFitCenter(g, daylightPhoto, SCREEN_W, SCREEN_H);
        g.setClip(oldClip);

        // Vertical wipe hairline bounded cleanly to the photo bounds + center drag handle
        g.setColor(withAlpha(cWhite, 0.80f));
        g.setStroke(new BasicStroke(dp(1.5f)));
        g.draw(new Line2D.Float(splitX, photoTop, splitX, photoBottom));

        float handleD = dp(floatVal(p, "wipeHandleDp", 36f));
        float cy = SCREEN_H / 2f;
        Ellipse2D handle = new Ellipse2D.Float(splitX - handleD / 2f, cy - handleD / 2f, handleD, handleD);
        g.setColor(argb(cScrim));
        g.fill(handle);
        g.setColor(argb(cGold));
        g.setStroke(new BasicStroke(dp(1.5f)));
        g.draw(handle);
        g.setStroke(new BasicStroke(dp(1.8f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Float(splitX - dp(4f), cy - dp(4f), splitX - dp(8f), cy));
        g.draw(new Line2D.Float(splitX - dp(8f), cy, splitX - dp(4f), cy + dp(4f)));
        g.draw(new Line2D.Float(splitX + dp(4f), cy - dp(4f), splitX + dp(8f), cy));
        g.draw(new Line2D.Float(splitX + dp(8f), cy, splitX + dp(4f), cy + dp(4f)));

        // Floating top controls: Back (left) | Open in Photos + Share + Delete (right)
        float topY = dp(44f + floatVal(p, "reviewTopVertDp", 16f));
        float iconD = dp(floatVal(p, "reviewIconDp", 44f));
        float padX = dp(floatVal(p, "reviewTopHorizDp", 20f));

        drawCircleButton(g, padX, topY, iconD, cScrim, cHairline, cWhite);
        float bcx = padX + iconD / 2f;
        float bcy = topY + iconD / 2f;
        g.draw(new Line2D.Float(bcx + dp(6f), bcy, bcx - dp(6f), bcy));
        g.draw(new Line2D.Float(bcx - dp(6f), bcy, bcx - dp(1f), bcy - dp(5f)));
        g.draw(new Line2D.Float(bcx - dp(6f), bcy, bcx - dp(1f), bcy + dp(5f)));

        float deleteX = SCREEN_W - padX - iconD;
        float shareX = deleteX - dp(10f) - iconD;
        float photosX = shareX - dp(10f) - iconD;

        // Open in Photos gallery frame glyph
        drawCircleButton(g, photosX, topY, iconD, cScrim, cHairline, cWhite);
        float pcx = photosX + iconD / 2f;
        g.draw(new RoundRectangle2D.Float(pcx - dp(7f), bcy - dp(6f), dp(14f), dp(12f), dp(2.5f), dp(2.5f)));
        g.draw(new Line2D.Float(pcx - dp(5f), bcy + dp(3f), pcx - dp(1f), bcy - dp(1f)));
        g.draw(new Line2D.Float(pcx - dp(1f), bcy - dp(1f), pcx + dp(2f), bcy + dp(2f)));
        g.draw(new Line2D.Float(pcx + dp(1f), bcy + dp(1f), pcx + dp(5f), bcy - dp(3f)));

        // Share glyph
        drawCircleButton(g, shareX, topY, iconD, cScrim, cHairline, cWhite);
        float scx = shareX + iconD / 2f;
        g.draw(new Line2D.Float(scx - dp(5f), bcy, scx + dp(5f), bcy - dp(5f)));
        g.draw(new Line2D.Float(scx - dp(5f), bcy, scx + dp(5f), bcy + dp(5f)));
        g.fill(new Ellipse2D.Float(scx - dp(7f), bcy - dp(2f), dp(4f), dp(4f)));
        g.fill(new Ellipse2D.Float(scx + dp(3f), bcy - dp(7f), dp(4f), dp(4f)));
        g.fill(new Ellipse2D.Float(scx + dp(3f), bcy + dp(3f), dp(4f), dp(4f)));

        // Crisp vector Trash Can glyph
        drawCircleButton(g, deleteX, topY, iconD, cScrim, cHairline, cWhite);
        drawTrashCanGlyph(g, deleteX + iconD / 2f, bcy, dp(20f), cWhite);

        // Calm corner labels anchored gracefully right above the photograph frame edge
        float minSafeTagY = topY + iconD + dp(18f);
        float tagY = Math.max(minSafeTagY, photoTop - dp(38f));
        drawSmallTag(g, "Original", padX, tagY, false, cScrim, cHairline, cGold, cWhite, cSoftWhite);
        g.setFont(new Font("SansSerif", Font.BOLD, (int) dp(11.5f)));
        float cpTagW = g.getFontMetrics().stringWidth("ClickPro") + dp(22f);
        drawSmallTag(g, "ClickPro", SCREEN_W - padX - cpTagW, tagY, true, cScrim, cHairline, cGold, cWhite, cSoftWhite);

        // Bottom actions row: "Adjust" (darkroom pill) + "Edit in Photos" (warm-gold pill)
        float actionRowH = dp(42f);
        float actionRowY = SCREEN_H - dp(40f + floatVal(p, "reviewPillBottomDp", 28f)) - actionRowH;
        Font btnFont = new Font("SansSerif", Font.BOLD, (int) dp(14f));
        g.setFont(btnFont);
        FontMetrics bfm = g.getFontMetrics();
        float adjustW = bfm.stringWidth("Adjust") + dp(44f);
        float editPhotosW = bfm.stringWidth("Edit in Photos") + dp(48f);
        float gapBtns = dp(12f);
        float rowTotalW = adjustW + gapBtns + editPhotosW;
        float rowStartX = (SCREEN_W - rowTotalW) / 2f;

        RoundRectangle2D adjustPill = new RoundRectangle2D.Float(rowStartX, actionRowY, adjustW, actionRowH, actionRowH, actionRowH);
        g.setColor(withAlpha(0xFF101012, 0.92f));
        g.fill(adjustPill);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(adjustPill);
        g.setColor(argb(cWhite));
        g.drawString("Adjust", rowStartX + dp(22f), actionRowY + (actionRowH + bfm.getAscent() - bfm.getDescent()) / 2f);

        float editX = rowStartX + adjustW + gapBtns;
        RoundRectangle2D editPill = new RoundRectangle2D.Float(editX, actionRowY, editPhotosW, actionRowH, actionRowH, actionRowH);
        g.setColor(argb(cGold));
        g.fill(editPill);
        g.setColor(argb(cBlack));
        g.drawString("Edit in Photos", editX + dp(24f), actionRowY + (actionRowH + bfm.getAscent() - bfm.getDescent()) / 2f);

        // Collapsed whisper-quiet "Rules applied" pill sitting right above the bottom actions
        float rulesW = dp(156f);
        float rulesH = dp(36f);
        float rulesX = (SCREEN_W - rulesW) / 2f;
        float rulesY = actionRowY - dp(12f) - rulesH;
        RoundRectangle2D rulesPill = new RoundRectangle2D.Float(rulesX, rulesY, rulesW, rulesH, rulesH, rulesH);
        g.setColor(withAlpha(0xFF101012, 0.92f));
        g.fill(rulesPill);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(rulesPill);
        g.setColor(argb(cGold));
        g.fill(new Ellipse2D.Float(rulesX + dp(16f), rulesY + dp(14f), dp(7f), dp(7f)));
        g.setFont(new Font("SansSerif", Font.BOLD, (int) dp(13.5f)));
        FontMetrics rfm = g.getFontMetrics();
        g.setColor(argb(cSoftWhite));
        g.drawString("Rules applied", rulesX + dp(32f), rulesY + (rulesH + rfm.getAscent() - rfm.getDescent()) / 2f);

        g.dispose();
        ImageIO.write(canvas, "png", outputFile);
    }

    private static void renderAdjustSheet(
        Map<String, String> p,
        BufferedImage daylightPhoto,
        File outputFile
    ) throws Exception {
        BufferedImage canvas = new BufferedImage(SCREEN_W, SCREEN_H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        configureHints(g);

        int cBlack = intVal(p, "cBlack", 0xFF000000);
        int cGold = intVal(p, "cGold", 0xFFE9C46A);
        int cWhite = intVal(p, "cWhite", 0xFFFFFFFF);
        int cSoftWhite = intVal(p, "cSoftWhite", 0xD9FFFFFF);
        int cLookUnselected = intVal(p, "cLookUnselected", 0xC7FFFFFF);
        int cHairline = intVal(p, "cHairline", 0x33FFFFFF);
        int cScrim = intVal(p, "cScrim", 0x99000000);

        g.setColor(argb(cBlack));
        g.fillRect(0, 0, SCREEN_W, SCREEN_H);

        // Photo framed cleanly in the upper canvas above the Adjust bottom sheet
        float sheetH = dp(350f);
        float sheetTop = SCREEN_H - sheetH;
        drawFitCenterInRect(g, daylightPhoto, 0, (int) dp(92f), SCREEN_W, (int) (sheetTop - dp(104f)));

        // Top Back button
        float topY = dp(44f + floatVal(p, "reviewTopVertDp", 16f));
        float iconD = dp(floatVal(p, "reviewIconDp", 44f));
        float padX = dp(floatVal(p, "reviewTopHorizDp", 20f));
        drawCircleButton(g, padX, topY, iconD, cScrim, cHairline, cWhite);
        float bcx = padX + iconD / 2f;
        float bcy = topY + iconD / 2f;
        g.draw(new Line2D.Float(bcx + dp(6f), bcy, bcx - dp(6f), bcy));
        g.draw(new Line2D.Float(bcx - dp(6f), bcy, bcx - dp(1f), bcy - dp(5f)));
        g.draw(new Line2D.Float(bcx - dp(6f), bcy, bcx - dp(1f), bcy + dp(5f)));

        // Darkroom Google Photos Adjust bottom sheet
        RoundRectangle2D sheet = new RoundRectangle2D.Float(0, sheetTop, SCREEN_W, sheetH + dp(26f), dp(52f), dp(52f));
        g.setColor(withAlpha(0xFF101012, 0.96f));
        g.fill(sheet);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(sheet);

        // Grab handle
        g.setColor(argb(cHairline));
        g.fill(new RoundRectangle2D.Float(SCREEN_W / 2f - dp(18f), sheetTop + dp(12f), dp(36f), dp(4f), dp(4f), dp(4f)));

        // Header: Reset | Lighting · Color · Detail | Save
        float headerY = sheetTop + dp(40f);
        Font bold14 = new Font("SansSerif", Font.BOLD, (int) dp(13.5f));
        Font reg14 = new Font("SansSerif", Font.PLAIN, (int) dp(13.5f));
        g.setFont(bold14);
        FontMetrics hfm = g.getFontMetrics();

        g.setColor(argb(cGold));
        g.drawString("Reset", dp(24f), headerY + dp(6f));

        String[] tabs = new String[] { "Lighting", "Color", "Detail" };
        float tabCursor = SCREEN_W / 2f - dp(104f);
        for (int i = 0; i < tabs.length; i++) {
            boolean active = (i == 0);
            g.setFont(active ? bold14 : reg14);
            FontMetrics tfm = g.getFontMetrics();
            float tw = tfm.stringWidth(tabs[i]) + dp(20f);
            if (active) {
                g.setColor(withAlpha(cWhite, 0.14f));
                g.fill(new RoundRectangle2D.Float(tabCursor, headerY - dp(14f), tw, dp(28f), dp(28f), dp(28f)));
            }
            g.setColor(argb(active ? cWhite : cLookUnselected));
            g.drawString(tabs[i], tabCursor + dp(10f), headerY + dp(5f));
            tabCursor += tw + dp(4f);
        }

        // Save button (warm gold)
        float saveW = dp(60f);
        float saveH = dp(28f);
        float saveX = SCREEN_W - dp(24f) - saveW;
        g.setColor(argb(cGold));
        g.fill(new RoundRectangle2D.Float(saveX, headerY - dp(14f), saveW, saveH, saveH, saveH));
        g.setFont(bold14);
        g.setColor(argb(cBlack));
        g.drawString("Save", saveX + dp(14f), headerY + dp(5f));

        // Pre-populated Lighting sliders matching Daylight's true autoControls recipe for 02_coastal_sunset
        String[] sliderNames = new String[] { "Brightness", "Contrast", "Black point", "White point", "Highlights", "Shadows" };
        int[] sliderValues = new int[] {
            intVal(p, "recBrightness", 11),
            intVal(p, "recContrast", 11),
            intVal(p, "recBlackPoint", 18),
            intVal(p, "recWhitePoint", 0),
            intVal(p, "recHighlights", 0),
            intVal(p, "recShadows", 0),
        };
        float startY = headerY + dp(34f);
        float rowStep = dp(42f);
        float railLeft = dp(24f);
        float railRight = SCREEN_W - dp(24f);
        float railW = railRight - railLeft;

        for (int i = 0; i < sliderNames.length; i++) {
            float ry = startY + i * rowStep;
            g.setFont(reg14);
            g.setColor(argb(cSoftWhite));
            g.drawString(sliderNames[i], railLeft, ry);

            // Warm-gold dot showing Daylight auto preset active (only when non-zero)
            if (sliderValues[i] != 0) {
                float nameW = g.getFontMetrics().stringWidth(sliderNames[i]);
                g.setColor(argb(cGold));
                g.fill(new Ellipse2D.Float(railLeft + nameW + dp(7f), ry - dp(6f), dp(5f), dp(5f)));
            }

            String valStr = sliderValues[i] > 0 ? ("+" + sliderValues[i]) : String.valueOf(sliderValues[i]);
            g.setFont(new Font("SansSerif", Font.BOLD, (int) dp(12f)));
            FontMetrics vfm = g.getFontMetrics();
            g.setColor(argb(sliderValues[i] != 0 ? cGold : cLookUnselected));
            g.drawString(valStr, railRight - vfm.stringWidth(valStr), ry);

            // Rail + active gold bar from center zero to preset thumb
            float railY = ry + dp(14f);
            float centerX = railLeft + railW * 0.5f;
            float norm = (sliderValues[i] + 100f) / 200f;
            float thumbX = railLeft + railW * norm;

            g.setColor(argb(cHairline));
            g.setStroke(new BasicStroke(dp(2.5f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Line2D.Float(railLeft, railY, railRight, railY));

            g.setColor(argb(cGold));
            g.draw(new Line2D.Float(centerX, railY, thumbX, railY));

            g.setColor(argb(cWhite));
            g.fill(new Ellipse2D.Float(thumbX - dp(6f), railY - dp(6f), dp(12f), dp(12f)));
        }

        g.dispose();
        ImageIO.write(canvas, "png", outputFile);
    }

    private static void drawFlashAutoBolt(Graphics2D g, float cx, float cy, float sizePx, int cWhite, int cGold) {
        float x0 = cx - sizePx / 2f;
        float y0 = cy - sizePx / 2f;
        float w = sizePx;
        float h = sizePx;
        java.awt.geom.Path2D.Float bolt = new java.awt.geom.Path2D.Float();
        bolt.moveTo(x0 + w * 0.56f, y0 + h * 0.12f);
        bolt.lineTo(x0 + w * 0.26f, y0 + h * 0.54f);
        bolt.lineTo(x0 + w * 0.50f, y0 + h * 0.54f);
        bolt.lineTo(x0 + w * 0.42f, y0 + h * 0.88f);
        bolt.lineTo(x0 + w * 0.74f, y0 + h * 0.44f);
        bolt.lineTo(x0 + w * 0.50f, y0 + h * 0.44f);
        bolt.closePath();

        g.setColor(argb(cWhite));
        g.setStroke(new BasicStroke(dp(1.75f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(bolt);
        g.setColor(argb(cGold));
        g.fill(new Ellipse2D.Float(x0 + w * 0.82f - dp(2.1f), y0 + h * 0.78f - dp(2.1f), dp(4.2f), dp(4.2f)));
    }

    private static void drawTrashCanGlyph(Graphics2D g, float cx, float cy, float sizePx, int cWhite) {
        float x0 = cx - sizePx / 2f;
        float y0 = cy - sizePx / 2f;
        float w = sizePx;
        float h = sizePx;
        g.setColor(argb(cWhite));
        g.setStroke(new BasicStroke(dp(1.8f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

        g.draw(new Line2D.Float(x0 + w * 0.36f, y0 + h * 0.14f, x0 + w * 0.64f, y0 + h * 0.14f));
        g.draw(new Line2D.Float(x0 + w * 0.36f, y0 + h * 0.14f, x0 + w * 0.34f, y0 + h * 0.26f));
        g.draw(new Line2D.Float(x0 + w * 0.64f, y0 + h * 0.14f, x0 + w * 0.66f, y0 + h * 0.26f));
        g.draw(new Line2D.Float(x0 + w * 0.16f, y0 + h * 0.26f, x0 + w * 0.84f, y0 + h * 0.26f));
        g.draw(new Line2D.Float(x0 + w * 0.24f, y0 + h * 0.28f, x0 + w * 0.29f, y0 + h * 0.86f));
        g.draw(new Line2D.Float(x0 + w * 0.29f, y0 + h * 0.86f, x0 + w * 0.71f, y0 + h * 0.86f));
        g.draw(new Line2D.Float(x0 + w * 0.76f, y0 + h * 0.28f, x0 + w * 0.71f, y0 + h * 0.86f));

        g.setStroke(new BasicStroke(dp(1.5f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Float(x0 + w * 0.42f, y0 + h * 0.42f, x0 + w * 0.44f, y0 + h * 0.74f));
        g.draw(new Line2D.Float(x0 + w * 0.58f, y0 + h * 0.42f, x0 + w * 0.56f, y0 + h * 0.74f));
    }

    private static void drawCircleButton(
        Graphics2D g, float x, float y, float d, int cScrim, int cHairline, int cWhite
    ) {
        Ellipse2D circle = new Ellipse2D.Float(x, y, d, d);
        g.setColor(argb(cScrim));
        g.fill(circle);
        g.setColor(argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(circle);
        g.setColor(argb(cWhite));
        g.setStroke(new BasicStroke(dp(2f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    }

    private static void drawSmallTag(
        Graphics2D g, String text, float x, float y, boolean highlighted,
        int cScrim, int cHairline, int cGold, int cWhite, int cSoftWhite
    ) {
        g.setFont(new Font("SansSerif", Font.BOLD, (int) dp(11.5f)));
        FontMetrics fm = g.getFontMetrics();
        float w = fm.stringWidth(text) + dp(22f);
        float h = dp(24f);
        RoundRectangle2D pill = new RoundRectangle2D.Float(x, y, w, h, h, h);
        g.setColor(argb(cScrim));
        g.fill(pill);
        g.setColor(highlighted ? withAlpha(cGold, 0.55f) : argb(cHairline));
        g.setStroke(new BasicStroke(dp(1f)));
        g.draw(pill);
        g.setColor(argb(highlighted ? cWhite : cSoftWhite));
        float ty = y + (h + fm.getAscent() - fm.getDescent()) / 2f;
        g.drawString(text, x + dp(11f), ty);
    }

    private static void drawCenterCrop(Graphics2D g, BufferedImage img, int x, int y, int w, int h) {
        float scale = Math.max((float) w / img.getWidth(), (float) h / img.getHeight());
        int dw = (int) (img.getWidth() * scale);
        int dh = (int) (img.getHeight() * scale);
        g.drawImage(img, x + (w - dw) / 2, y + (h - dh) / 2, dw, dh, null);
    }

    private static void drawFitCenter(Graphics2D g, BufferedImage img, int w, int h) {
        drawFitCenterInRect(g, img, 0, 0, w, h);
    }

    private static void drawFitCenterInRect(Graphics2D g, BufferedImage img, int rx, int ry, int rw, int rh) {
        float scale = Math.min((float) rw / img.getWidth(), (float) rh / img.getHeight());
        int dw = (int) (img.getWidth() * scale);
        int dh = (int) (img.getHeight() * scale);
        g.drawImage(img, rx + (rw - dw) / 2, ry + (rh - dh) / 2, dw, dh, null);
    }

    private static BufferedImage loadOrSynthetic(String path) {
        if (path != null && !path.isEmpty()) {
            File f = new File(path);
            if (f.exists()) {
                try {
                    BufferedImage img = ImageIO.read(f);
                    if (img != null) return img;
                } catch (Exception ignored) {
                }
            }
        }
        BufferedImage fallback = new BufferedImage(864, 1152, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = fallback.createGraphics();
        g.setColor(new Color(0x28, 0x32, 0x42));
        g.fillRect(0, 0, fallback.getWidth(), fallback.getHeight());
        g.dispose();
        return fallback;
    }

    private static void configureHints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    }

    private static float dp(float v) { return v * DENSITY; }

    private static float floatVal(Map<String, String> p, String key, float def) {
        String s = p.get(key);
        return s != null ? Float.parseFloat(s) : def;
    }

    private static int intVal(Map<String, String> p, String key, int def) {
        String s = p.get(key);
        return s != null ? Integer.parseInt(s) : def;
    }

    private static Color argb(int argb) {
        return new Color((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF);
    }

    private static Color withAlpha(int argb, float alpha) {
        int a = Math.max(0, Math.min(255, (int) (alpha * 255f)));
        return new Color((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF, a);
    }
}
