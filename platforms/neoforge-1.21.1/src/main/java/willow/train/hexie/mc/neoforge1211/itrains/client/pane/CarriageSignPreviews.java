package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/**
 * Live Chinese Railway sign graphic previews (Carriage Type lettering &amp; Lacquered Route Board / 水牌),
 * shared across editing panes and the Carriage Overview dashboard.
 *
 * <p>Pure 2D {@link GuiGraphics} + {@link AquaTheme} Heiti rendering verbatim from original {@code H:\hexie}.
 */
public final class CarriageSignPreviews {
    private static final ResourceLocation LACQUERED_LOGO_TEXTURE =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/laquered_board/laquered_board_logo.png");

    private CarriageSignPreviews() {}

    public static void renderCarriageTypePreview(
            GuiGraphics gui, Font font, int x, int y, int w, int h,
            String chs, String py, String abbr, String sub, String num,
            int rgb, boolean mirrored) {
        chs = chs == null ? "" : chs.trim();
        py = py == null ? "" : py.trim();
        abbr = abbr == null ? "" : abbr.trim();
        sub = sub == null ? "" : sub.trim();
        num = num == null ? "" : num.trim();

        boolean allEmpty = chs.isEmpty() && py.isEmpty() && abbr.isEmpty() && sub.isEmpty() && num.isEmpty();
        if (allEmpty) {
            chs = "硬座";
            py = "YING ZUO";
            abbr = "YZ";
            sub = "25G";
            num = "345678";
        }

        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int luma = (r * 299 + g * 587 + b * 114) / 1000;
        boolean darkInk = !allEmpty && luma < 72;
        int bgTop = darkInk ? 0xFFF3F6FA : 0xFF21362D;
        int bgBot = darkInk ? 0xFFE3E8F0 : 0xFF172720;
        gui.fillGradient(x, y, x + w, y + h, bgTop, bgBot);
        gui.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 3), darkInk ? 0x44FFFFFF : 0x16FFFFFF);
        gui.renderOutline(x, y, w, h, 0xFF8C96A4);
        gui.hLine(x + 1, x + w - 2, y + h, 0xAAFFFFFF);

        int ink = allEmpty ? 0x88B8C8BE : (0xFF000000 | (rgb & 0xFFFFFF));

        float chsScale = h >= 28 ? 1.00f : 0.88f;
        float pyScale = h >= 28 ? 0.56f : 0.48f;
        float codeScale = h >= 28 ? 1.50f : 1.28f;
        float subScale = h >= 28 ? 0.78f : 0.68f;

        float wChs = chs.isEmpty() ? 0f : AquaTheme.textWidth(font, chs) * chsScale;
        float wPy = py.isEmpty() ? 0f : AquaTheme.textWidth(font, py) * pyScale;
        float wName = Math.max(wChs, wPy);
        float wAbbr = abbr.isEmpty() ? 0f : AquaTheme.textWidth(font, abbr) * codeScale;
        float wSub = sub.isEmpty() ? 0f : AquaTheme.textWidth(font, sub) * subScale;
        float wNum = num.isEmpty() ? 0f : AquaTheme.textWidth(font, num) * codeScale;

        float seriesGap = (wAbbr > 0 && wSub > 0) ? 1.5f : 0f;
        float typeW = wAbbr + seriesGap + wSub;
        float numGap = (typeW > 0 && wNum > 0) ? 7.0f : 0f;
        float codeW = typeW + numGap + wNum;
        float nameGap = (wName > 0 && codeW > 0) ? 8.0f : 0f;
        float totalW = wName + nameGap + codeW;

        float fit = totalW > (w - 14) ? (w - 14) / totalW : 1.0f;
        float drawW = totalW * fit;
        float baseX = x + (w - drawW) / 2f;
        float codeH = 8.0f * codeScale * fit;
        float baseY = y + (h - codeH) / 2f;

        float nameX = mirrored ? baseX + (codeW + nameGap) * fit : baseX;
        float codeX = mirrored ? baseX : baseX + (wName + nameGap) * fit;

        gui.enableScissor(x + 2, y + 1, x + w - 2, y + h - 1);
        if (wName > 0) {
            float chsH = chs.isEmpty() ? 0f : 8.0f * chsScale * fit;
            float pyH = py.isEmpty() ? 0f : 8.0f * pyScale * fit;
            float stackGap = (!chs.isEmpty() && !py.isEmpty()) ? 1.5f * fit : 0f;
            float stackH = chsH + stackGap + pyH;
            float ny = y + (h - stackH) / 2f;
            if (!chs.isEmpty()) {
                drawScaledText(gui, font, chs, nameX + (wName - wChs) * fit / 2f, ny, chsScale * fit, ink);
            }
            if (!py.isEmpty()) {
                drawScaledText(gui, font, py, nameX + (wName - wPy) * fit / 2f, ny + chsH + stackGap, pyScale * fit, ink);
            }
        }
        if (!abbr.isEmpty()) {
            drawScaledText(gui, font, abbr, codeX, baseY, codeScale * fit, ink);
        }
        if (!sub.isEmpty()) {
            float subH = 8.0f * subScale * fit;
            drawScaledText(gui, font, sub, codeX + (wAbbr + seriesGap) * fit, baseY + codeH - subH, subScale * fit, ink);
        }
        if (!num.isEmpty()) {
            drawScaledText(gui, font, num, codeX + (typeW + numGap) * fit, baseY, codeScale * fit, ink);
        }
        gui.disableScissor();
    }

    public static void renderLacqueredBoardPreview(
            GuiGraphics gui, Font font, int x, int y, int w, int h,
            String leftChs, String rightChs, String leftPy, String rightPy,
            String typeStr, String noStr,
            int beltRgb, int inkRgb, int pyRgb) {
        leftChs = leftChs == null ? "" : leftChs.trim();
        rightChs = rightChs == null ? "" : rightChs.trim();
        leftPy = leftPy == null ? "" : leftPy.trim();
        rightPy = rightPy == null ? "" : rightPy.trim();
        typeStr = typeStr == null ? "" : typeStr.trim();
        noStr = noStr == null ? "" : noStr.trim();

        boolean allEmpty = leftChs.isEmpty() && rightChs.isEmpty() && leftPy.isEmpty()
                && rightPy.isEmpty() && typeStr.isEmpty() && noStr.isEmpty();
        if (allEmpty) {
            leftChs = "北京";
            rightChs = "上海";
            leftPy = "BEIJING";
            rightPy = "SHANGHAI";
            typeStr = "特快";
            noStr = "T109/110";
        }

        gui.fillGradient(x, y, x + w, y + h, 0xFFD0D8E3, 0xFFC2CCD9);
        gui.renderOutline(x, y, w, h, 0xFF8C96A4);
        gui.hLine(x + 1, x + w - 2, y + h, 0xAAFFFFFF);

        int bh = Math.max(18, h - 4);
        int bw = Math.min(w - 8, Math.max(120, Math.round(bh * (1.0f / 0.17955f))));
        int bx = x + (w - bw) / 2;
        int by = y + (h - bh) / 2;

        gui.fill(bx + 1, by + 1, bx + bw + 1, by + bh + 1, 0x33000000);
        gui.fill(bx, by, bx + bw, by + bh, 0xFFFFFFFF);
        gui.renderOutline(bx, by, bw, bh, 0xFF7B8594);

        int beltCol = 0xFF000000 | (beltRgb & 0xFFFFFF);
        int inkCol = allEmpty ? 0x99687588 : (0xFF000000 | (inkRgb & 0xFFFFFF));
        int pyCol = allEmpty ? 0xCCFFFFFF : (0xFF000000 | (pyRgb & 0xFFFFFF));

        int beltY = by + Math.round(bh * 0.66f);
        int beltH = Math.max(4, Math.round(bh * 0.24f));
        int colW = Math.round(bw * 0.385f);
        int leftColX = bx + Math.round(bw * (0.2075f - 0.1925f));
        int rightColX = bx + Math.round(bw * (0.7925f - 0.1925f));
        float leftCenter = bx + bw * 0.2075f;
        float rightCenter = bx + bw * 0.7925f;
        float midCenter = bx + bw * 0.50f;

        gui.enableScissor(bx + 1, by + 1, bx + bw - 1, by + bh - 1);

        gui.fill(leftColX, beltY, leftColX + colW, beltY + beltH, beltCol);
        gui.fill(rightColX, beltY, rightColX + colW, beltY + beltH, beltCol);

        float stationY = by + bh * 0.13f;
        float stationTargetH = Math.max(6.0f, bh * 0.44f);
        drawBoardStation(gui, font, leftChs, leftCenter, stationY, bw * 0.34f, stationTargetH, inkCol);
        drawBoardStation(gui, font, rightChs, rightCenter, stationY, bw * 0.34f, stationTargetH, inkCol);

        float pyScale = Math.min(0.68f, (bh * 0.19f) / 8.0f);
        float pyY = beltY + (beltH - 8f * pyScale) / 2f;
        drawFittedCenteredText(gui, font, leftPy, leftCenter, pyY, bw * 0.355f, pyScale, pyCol);
        drawFittedCenteredText(gui, font, rightPy, rightCenter, pyY, bw * 0.355f, pyScale, pyCol);

        int logoSize = Math.max(10, Math.round(bh * 0.63f));
        int logoX = Math.round(midCenter - logoSize / 2f);
        int logoY = by + Math.max(1, Math.round(bh * 0.08f));
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        gui.blit(LACQUERED_LOGO_TEXTURE, logoX, logoY, 0f, 0f, logoSize, logoSize, logoSize, logoSize);
        RenderSystem.disableBlend();

        if (!typeStr.isEmpty()) {
            int[] cps = typeStr.codePoints().filter(c -> !Character.isWhitespace(c)).toArray();
            float svcScale = Math.min(0.68f, Math.max(0.45f, (bh * 0.21f) / 8.0f));
            float svcY = by + Math.max(1.0f, bh * 0.05f);
            float sideW = Math.max(7f, bw * 0.07f);
            if (cps.length == 1) {
                drawFittedCenteredText(gui, font, typeStr, bx + bw * 0.415f, svcY, sideW, svcScale, inkCol);
            } else if (cps.length > 1) {
                int split = (cps.length + 1) / 2;
                String sL = new String(cps, 0, split);
                String sR = new String(cps, split, cps.length - split);
                drawFittedCenteredText(gui, font, sL, bx + bw * 0.415f, svcY, sideW, svcScale, inkCol);
                drawFittedCenteredText(gui, font, sR, bx + bw * 0.585f, svcY, sideW, svcScale, inkCol);
            }
        }

        if (!noStr.isEmpty()) {
            float noScale = Math.min(0.64f, Math.max(0.42f, (bh * 0.18f) / 8.0f));
            float noY = by + bh - 8f * noScale - Math.max(0.5f, bh * 0.04f);
            drawFittedCenteredText(gui, font, noStr, midCenter, noY, bw * 0.19f, noScale, inkCol);
        }

        gui.disableScissor();
    }

    private static void drawBoardStation(GuiGraphics gui, Font font, String name, float centerX, float y,
            float maxW, float targetH, int color) {
        if (name == null || name.isEmpty()) return;
        float baseScale = Math.min(1.18f, targetH / 8.0f);
        int[] cps = name.codePoints().toArray();
        boolean allHan = cps.length >= 2 && cps.length <= 4;
        if (allHan) {
            for (int cp : cps) {
                if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.HAN) {
                    allHan = false;
                    break;
                }
            }
        }
        if (allHan) {
            float cell = maxW / cps.length;
            for (int i = 0; i < cps.length; i++) {
                String ch = new String(cps, i, 1);
                float cx = centerX - maxW / 2f + cell * (i + 0.5f);
                drawFittedCenteredText(gui, font, ch, cx, y, cell * 0.92f, baseScale, color);
            }
        } else {
            drawFittedCenteredText(gui, font, name, centerX, y, maxW, baseScale, color);
        }
    }

    private static void drawFittedCenteredText(GuiGraphics gui, Font font, String text, float centerX, float y,
            float maxW, float scale, int color) {
        if (text == null || text.isEmpty() || maxW <= 2f) return;
        float naturalW = AquaTheme.textWidth(font, text) * scale;
        float s = naturalW > maxW ? scale * (maxW / naturalW) : scale;
        float drawW = AquaTheme.textWidth(font, text) * s;
        float yAdj = y + (8f * scale - 8f * s) / 2f;
        drawScaledText(gui, font, text, centerX - drawW / 2f, yAdj, s, color);
    }

    private static void drawScaledText(GuiGraphics gui, Font font, String text, float x, float y, float scale, int color) {
        if (text == null || text.isEmpty()) return;
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0.0f);
        gui.pose().scale(scale, scale, 1.0f);
        AquaTheme.drawText(gui, font, text, 0, 0, color);
        gui.pose().popPose();
    }
}
