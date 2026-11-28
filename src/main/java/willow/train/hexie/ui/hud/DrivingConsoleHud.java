package willow.train.hexie.ui.hud;

// split from willow/train/hexie/client/events/DrivingConsoleHud.java

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.GameType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.cab.DmiState;
import willow.train.hexie.core.api.cab.DrivingConsoleContext;
import willow.train.hexie.ui.events.input.DrivingConsoleClient;

/** Compact driving HUD using the occupied console's live train and DMI readings. */
@EventBusSubscriber(modid = HexieConstants.MOD_ID, value = Dist.CLIENT)
public final class DrivingConsoleHud {
    private static final int SCALE_REFERENCE_WIDTH = 600;
    private static final int HEIGHT = 40;
    private static final int COLUMN_PADDING = 7;
    private static final int ICON_GAP = 4;
    private static final int MAX_ROUTE_TEXT_WIDTH = 140;
    private static final float RIBBON_RADIUS = 7.5F;
    private static final int HINT_HEIGHT = 16;
    private static final float HINT_RADIUS = 8.0F;
    private static final int ROUNDED_ARC_SEGMENTS = 10;

    // Hint animation timeline: 3.0s macOS Dock bounce + flash -> 2.0s calm hold -> smooth fade-out.
    private static final double HINT_ANIM_SECONDS = 3.0;
    private static final double HINT_HOLD_SECONDS = 2.0;
    private static final double HINT_FADE_SECONDS = 0.35;
    private static final double HINT_HIDE_START_SECONDS = HINT_ANIM_SECONDS + HINT_HOLD_SECONDS;
    private static final double HINT_TOTAL_SECONDS = HINT_HIDE_START_SECONDS + HINT_FADE_SECONDS;

    private record CabSession(int playerId, UUID vehicleId, BlockPos consolePos) {}

    private static boolean visible = true;
    private static boolean hotbarRendered = false;
    private static CabSession activeSession;
    private static long hintStartMs = -1L;

    private DrivingConsoleHud() {}

    @SubscribeEvent
    public static void beforeGui(RenderGuiEvent.Pre event) {
        hotbarRendered = false;
    }

    @SubscribeEvent
    public static void afterLayer(RenderGuiLayerEvent.Post event) {
        if (event.getName().equals(VanillaGuiLayers.HOTBAR)) {
            hotbarRendered = true;
        }
    }

    @SubscribeEvent
    public static void toggle(InputEvent.Key event) {
        if (event.getKey() != GLFW.GLFW_KEY_TAB || event.getAction() != GLFW.GLFW_PRESS) return;
        var mc = Minecraft.getInstance();
        if (mc.screen == null && occupiedCab(mc) != null) visible = !visible;
    }

    /** Tab is reserved for the driving HUD while seated, so the scoreboard does not cover the readouts. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void suppressPlayerList(RenderGuiLayerEvent.Pre event) {
        var mc = Minecraft.getInstance();
        if (event.getName().equals(VanillaGuiLayers.TAB_LIST) && mc.screen == null
                && occupiedCab(mc) != null) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var cab = occupiedCab(mc);
        if (cab == null) {
            activeSession = null;
            hintStartMs = -1L;
            return;
        }
        if (!gameplay(mc) || mc.options.hideGui) return;

        CabSession session = new CabSession(
                mc.player.getId(),
                cab.seatAccess().vehicle().getUUID(),
                cab.console().immutable());
        if (!session.equals(activeSession)) {
            activeSession = session;
            hintStartMs = Util.getMillis();
        }

        var graphics = event.getGuiGraphics();
        if (visible) renderRibbon(graphics, DrivingConsoleTelemetry.readings(cab), mc.level.getDayTime());
        renderHint(graphics, mc, cab);
    }

    private static DrivingConsoleContext occupiedCab(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gameMode == null
                || mc.gameMode.getPlayerMode() == GameType.SPECTATOR) return null;
        return DrivingConsoleClient.occupiedCab();
    }

    private static boolean gameplay(Minecraft mc) {
        return mc.player != null && mc.player.isAlive() && mc.screen == null && mc.getOverlay() == null;
    }

    private static void renderRibbon(GuiGraphics graphics, DrivingConsoleTelemetry.Readings data, long dayTime) {
        var font = Minecraft.getInstance().font;
        var clock = HudFonts.layout(font, gameClock(dayTime));
        var day = HudFonts.layout(font, localized("day", Math.floorDiv(dayTime, 24000L) + 1));
        var targetLabel = fit(font, data.routeTarget() == null ? localized("status")
                : data.routeTarget().kind() == DmiState.TargetKind.STATION
                ? localized("stop_position") : localized("ahead_target"), MAX_ROUTE_TEXT_WIDTH);
        var routeName = fit(font, data.routeTarget() == null || data.routeTarget().name().isBlank()
                ? data.routeTarget() == null ? localized("train_running") : targetKindName(data.routeTarget().kind())
                : data.routeTarget().name(), MAX_ROUTE_TEXT_WIDTH);
        var routeDistance = data.routeTarget() == null ? HudFonts.layout(font, "")
                : fit(font, localized("distance", distance(data.routeTarget().distanceM())), MAX_ROUTE_TEXT_WIDTH);
        var currentLabel = HudFonts.layout(font, localized("current_speed"));
        var currentText = HudFonts.layout(font, Integer.toString((int) Math.round(data.speedKmh())));
        var targetSpeedLabel = HudFonts.layout(font, localized("target_speed"));
        var targetText = HudFonts.layout(font,
                data.targetKmh() < 0 ? "--" : Integer.toString((int) Math.round(data.targetKmh())));
        var speedUnit = HudFonts.layout(font, localized("unit_kmh"));
        boolean braking = data.brake() > .01;
        var loadLabel = HudFonts.layout(font, localized(braking ? "brake" : "traction"));
        var loadText = HudFonts.layout(font,
                String.format(java.util.Locale.ROOT, "%.0f%%", (braking ? data.brake() : data.traction()) * 100));

        int clockGroupWidth = 14 + ICON_GAP + clock.width();
        int clockWidth = Math.max(clockGroupWidth, day.width()) + COLUMN_PADDING * 2;
        int routeTextWidth = Math.max(targetLabel.width(), Math.max(routeName.width(), routeDistance.width()));
        int routeWidth = 16 + ICON_GAP + routeTextWidth + COLUMN_PADDING * 2;
        float currentGroupWidth = currentText.exactWidth() + ICON_GAP + speedUnit.exactWidth();
        int reservedSpeedWidth = HudFonts.layout(font, "000").width() + ICON_GAP + speedUnit.width();
        int currentWidth = Math.max(currentLabel.width(), Math.max(Mth.ceil(currentGroupWidth), reservedSpeedWidth))
                + COLUMN_PADDING * 2;
        int targetGroupWidth = 25 + ICON_GAP + speedUnit.width();
        int targetWidth = Math.max(targetSpeedLabel.width(), targetGroupWidth) + COLUMN_PADDING * 2;
        int loadTextWidth = Math.max(loadLabel.width(), Math.max(loadText.width(), HudFonts.layout(font, "100%").width()));
        int loadWidth = 14 + ICON_GAP + loadTextWidth + COLUMN_PADDING * 2;

        int routeLeft = clockWidth;
        int currentLeft = routeLeft + routeWidth;
        int targetLeft = currentLeft + currentWidth;
        int loadLeft = targetLeft + targetWidth;
        int width = loadLeft + loadWidth;
        float scale = Math.min(graphics.guiWidth() * .6f / SCALE_REFERENCE_WIDTH,
                (graphics.guiWidth() - 16f) / width);
        if (scale <= 0) return;
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate((graphics.guiWidth() - width * scale) / 2, 8, 0);
        pose.scale(scale, scale, 1);

        fillRoundedGradient(graphics, 0.0F, 1.5F, width, HEIGHT, RIBBON_RADIUS, 0x38000000, 0x52000000);
        fillRoundedGradient(graphics, 0.0F, 0.0F, width, HEIGHT, RIBBON_RADIUS, 0xE7162029, 0xEA091018);
        drawRoundedOutline(graphics, 0.0F, 0.0F, width, HEIGHT, RIBBON_RADIUS, 1.35F, 0xFF4AA7B6, 0xFF263B48);
        graphics.flush();
        graphics.fill(Mth.ceil(RIBBON_RADIUS), 1, width - Mth.ceil(RIBBON_RADIUS), 2, 0x448CE8F5);
        for (int x : new int[]{routeLeft, currentLeft, targetLeft, loadLeft})
            graphics.fill(x, 7, x + 1, HEIGHT - 7, 0x664d7c88);

        int clockX = (clockWidth - clockGroupWidth) / 2;
        drawClock(graphics, clockX, 5, 0xffb9e4e8, 0xe7162029);
        clock.draw(graphics, clockX + 14 + ICON_GAP, 8, 0xffeef4f5);
        drawCentered(graphics, day, clockWidth / 2, 24, 0xffaab9c0);

        int routeX = routeLeft + (routeWidth - (16 + ICON_GAP + routeTextWidth)) / 2;
        int routeTextCenter = routeX + 16 + ICON_GAP + routeTextWidth / 2;
        drawTargetMarker(graphics, routeX, 12, data.routeTarget() != null);
        drawCentered(graphics, targetLabel, routeTextCenter, data.routeTarget() == null ? 7 : 3, 0xffffd94a);
        drawCentered(graphics, routeName, routeTextCenter, data.routeTarget() == null ? 22 : 15, 0xffd8e0e3);
        if (data.routeTarget() != null)
            drawCentered(graphics, routeDistance, routeTextCenter, 27, 0xff9eabb1);

        drawCentered(graphics, currentLabel, currentLeft + currentWidth / 2, 6, 0xffaebcc3);
        float currentX = currentLeft + (currentWidth - currentGroupWidth) / 2;
        currentText.draw(graphics, currentX, 23, speedColor(data.speedKmh(), data.targetKmh()));
        speedUnit.draw(graphics, currentX + currentText.exactWidth() + ICON_GAP, 23, 0xffd8e0e3);

        drawCentered(graphics, targetSpeedLabel, targetLeft + targetWidth / 2, 3, 0xffaebcc3);
        int circleX = targetLeft + (targetWidth - targetGroupWidth) / 2 + 12;
        drawCircle(graphics, circleX, 25, 12, 0xff8da7af);
        drawCircle(graphics, circleX, 25, 10, 0xff17232b);
        drawCentered(graphics, targetText, circleX, 21, 0xfff4f7f7);
        speedUnit.draw(graphics, circleX + 13 + ICON_GAP, 21, 0xffd8e0e3);

        int loadColor = braking ? 0xffffc55c : 0xffb9e4e8;
        int loadX = loadLeft + (loadWidth - (14 + ICON_GAP + loadTextWidth)) / 2;
        int loadTextCenter = loadX + 14 + ICON_GAP + loadTextWidth / 2;
        drawLoadIcon(graphics, loadX, 14, braking, loadColor);
        drawCentered(graphics, loadLabel, loadTextCenter, 7, 0xffaebcc3);
        drawCentered(graphics, loadText, loadTextCenter, 23, loadColor);
        pose.popPose();
    }

    private static void drawCentered(GuiGraphics graphics, HudFonts.Text text, int centerX, int y, int color) {
        text.draw(graphics, centerX - text.exactWidth() / 2, y, color);
    }

    private static void renderHint(GuiGraphics graphics, Minecraft mc, DrivingConsoleContext cab) {
        if (hintStartMs < 0L) return;
        double elapsed = (Util.getMillis() - hintStartMs) / 1000.0;
        if (elapsed < 0.0 || elapsed >= HINT_TOTAL_SECONDS) return;

        float fadeAlpha = 1.0F;
        float fadeSinkY = 0.0F;
        if (elapsed >= HINT_HIDE_START_SECONDS) {
            float tFade = (float) Mth.clamp((elapsed - HINT_HIDE_START_SECONDS) / HINT_FADE_SECONDS, 0.0, 1.0);
            float easeOut = 1.0F - (1.0F - tFade) * (1.0F - tFade);
            fadeAlpha = 1.0F - easeOut;
            fadeSinkY = 3.5F * easeOut;
        }
        if (fadeAlpha <= 0.02F) return;

        // 0.0s .. 3.0s: macOS Dock-style multi-hop bounce + smooth luminous flash.
        float bounceHeight = 0.0F;
        float scaleX = 1.0F;
        float scaleY = 1.0F;
        float flash = 0.0F;
        if (elapsed < HINT_ANIM_SECONDS) {
            double cycle = elapsed % 1.0;
            if (cycle < 0.56) {
                float p = (float) (cycle / 0.56);
                float arc = 4.0F * p * (1.0F - p);
                bounceHeight = 11.5F * arc;
                if (p < 0.12F) {
                    float sq = (float) Math.sin((p / 0.12F) * Math.PI);
                    scaleX = 1.0F + 0.04F * sq;
                    scaleY = 1.0F - 0.06F * sq;
                } else {
                    float st = (float) Math.sin(p * Math.PI);
                    scaleX = 1.0F - 0.02F * st;
                    scaleY = 1.0F + 0.03F * st;
                }
            } else if (cycle < 0.80) {
                float p = (float) ((cycle - 0.56) / 0.24);
                float arc = 4.0F * p * (1.0F - p);
                bounceHeight = 3.4F * arc;
                if (p < 0.22F) {
                    float sq = (float) Math.sin((p / 0.22F) * Math.PI);
                    scaleX = 1.0F + 0.03F * sq;
                    scaleY = 1.0F - 0.04F * sq;
                }
            }
            float rawFlash = (float) (0.5 - 0.5 * Math.cos(elapsed * Math.PI * 4.0));
            float flashEnvelope = elapsed < (HINT_ANIM_SECONDS - 0.25)
                    ? 1.0F
                    : (float) Mth.clamp((HINT_ANIM_SECONDS - elapsed) / 0.25, 0.0, 1.0);
            flash = rawFlash * flashEnvelope;
        }

        var font = Minecraft.getInstance().font;
        var text = HudFonts.layout(font, localized("tab_hint"));
        int width = text.width() + 20;
        float baseX = (graphics.guiWidth() - width) * 0.5F;
        boolean survivalBars = mc.gameMode != null && mc.gameMode.canHurtPlayer();
        float bottomOffset;
        if (cab.simple() || (hotbarRendered && survivalBars)) {
            // Clear survival status bars and shunting instruments (up to ~49px from bottom).
            bottomOffset = 66.0F;
        } else if (hotbarRendered) {
            // Clear creative hotbar (22px from bottom) with comfortable breathing room.
            bottomOffset = 44.0F;
        } else {
            bottomOffset = 22.0F;
        }
        float baseY = graphics.guiHeight() - bottomOffset + fadeSinkY;

        // Grounded Dock shadow shrinks and softens as the pill bounces upward.
        float heightFactor = Mth.clamp(bounceHeight / 11.5F, 0.0F, 1.0F);
        float shadowShrink = width * 0.07F * heightFactor;
        int shadowColor = withAlphaScale(0x66000000, fadeAlpha * (1.0F - 0.55F * heightFactor));
        fillRoundedGradient(
                graphics,
                baseX + 3.0F + shadowShrink,
                baseY + HINT_HEIGHT - 2.0F,
                width - 6.0F - shadowShrink * 2.0F,
                3.5F,
                1.75F,
                shadowColor,
                withAlphaScale(0x28000000, fadeAlpha * (1.0F - 0.55F * heightFactor)));

        var pose = graphics.pose();
        pose.pushPose();
        float pivotX = baseX + width * 0.5F;
        float pivotY = baseY + HINT_HEIGHT;
        pose.translate(pivotX, pivotY - bounceHeight, 0.0F);
        pose.scale(scaleX, scaleY, 1.0F);
        pose.translate(-width * 0.5F, -HINT_HEIGHT, 0.0F);

        // Luminous outer flash halo during the 3-second attention animation.
        if (flash > 0.01F) {
            int haloTop = withAlphaScale(0xB862E2FF, fadeAlpha * flash);
            int haloBot = withAlphaScale(0x9040C4F0, fadeAlpha * flash);
            drawRoundedOutline(graphics, -1.6F, -1.6F, width + 3.2F, HINT_HEIGHT + 3.2F,
                    HINT_RADIUS + 1.6F, 1.6F, haloTop, haloBot);
        }

        int bgTop = withAlphaScale(lerpArgb(0xCC13202B, 0xE6224B60, flash), fadeAlpha);
        int bgBot = withAlphaScale(lerpArgb(0xD40A111A, 0xE6143040, flash), fadeAlpha);
        fillRoundedGradient(graphics, 0.0F, 0.0F, width, HINT_HEIGHT, HINT_RADIUS, bgTop, bgBot);

        int borderTop = withAlphaScale(lerpArgb(0xB85B8790, 0xFFBDF7FF, flash), fadeAlpha);
        int borderBot = withAlphaScale(lerpArgb(0x90304B56, 0xEE5AD4F5, flash), fadeAlpha);
        drawRoundedOutline(graphics, 0.0F, 0.0F, width, HINT_HEIGHT, HINT_RADIUS, 1.15F, borderTop, borderBot);
        graphics.flush();

        int textColor = withAlphaScale(lerpArgb(0xFFE1E7E9, 0xFFFFFFFF, flash), fadeAlpha);
        if (((textColor >>> 24) & 0xFF) > 4) {
            text.draw(graphics, 10.0F, 3.5F, textColor);
        }
        pose.popPose();
    }

    private static int speedColor(double current, double target) {
        if (target < 0 || current <= target) return 0xfff4f7f7;
        double overspeed = current - target;
        return overspeed <= 5 ? 0xffffd94a : 0xffff4949;
    }

    private static String gameClock(long dayTime) {
        long ticks = Math.floorMod(dayTime, 24000L);
        long seconds = Math.floorMod(ticks + 6000L, 24000L) * 86400L / 24000L;
        long hour = seconds / 3600;
        long minute = seconds / 60 % 60;
        long second = seconds % 60;
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", hour, minute, second);
    }

    private static String distance(double metres) {
        return metres >= 1000
                ? localized("distance_km", String.format(java.util.Locale.ROOT, "%.1f", metres / 1000))
                : localized("distance_m", String.format(java.util.Locale.ROOT, "%.0f", metres));
    }

    private static String targetKindName(DmiState.TargetKind kind) {
        return switch (kind) {
            case STATION -> localized("station");
            case SIGNAL -> localized("signal");
            case SPEED_RESTRICTION -> localized("speed_restriction");
        };
    }

    private static String localized(String key, Object... args) {
        return Component.translatable("gui.hexie.driving_hud." + key, args).getString();
    }

    private static HudFonts.Text fit(Font font, String value, int maxWidth) {
        var layout = HudFonts.layout(font, value);
        if (layout.width() <= maxWidth) return layout;
        while (!value.isEmpty()) {
            value = value.substring(0, value.offsetByCodePoints(value.length(), -1));
            layout = HudFonts.layout(font, value + "…");
            if (layout.width() <= maxWidth) return layout;
        }
        return HudFonts.layout(font, "…");
    }

    private static void drawClock(GuiGraphics graphics, int x, int y, int color, int background) {
        drawCircle(graphics, x + 7, y + 7, 7, color);
        drawCircle(graphics, x + 7, y + 7, 5, background);
        graphics.fill(x + 6, y + 3, x + 8, y + 8, color);
        graphics.fill(x + 7, y + 7, x + 11, y + 9, color);
    }

    private static void drawTargetMarker(GuiGraphics graphics, int x, int y, boolean active) {
        int color = active ? 0xffffd94a : 0xff8da7af;
        drawCircle(graphics, x + 8, y + 8, 8, color);
        drawCircle(graphics, x + 8, y + 8, 5, 0xe7162029);
        graphics.fill(x + 6, y + 4, x + 10, y + 10, color);
        graphics.fill(x + 4, y + 9, x + 12, y + 11, color);
        graphics.fill(x + 5, y + 11, x + 7, y + 15, color);
        graphics.fill(x + 9, y + 11, x + 11, y + 15, color);
    }

    private static void drawLoadIcon(GuiGraphics graphics, int x, int y, boolean braking, int color) {
        graphics.fill(x + 2, y, x + 12, y + 3, color);
        graphics.fill(x, y + 3, x + 14, y + 7, color);
        graphics.fill(x + 2, y + 7, x + 12, y + 11, color);
        if (braking) graphics.fill(x + 5, y + 3, x + 9, y + 11, 0xff26313a);
        else {
            graphics.fill(x + 5, y + 3, x + 7, y + 10, 0xff26313a);
            graphics.fill(x + 8, y + 5, x + 10, y + 10, 0xff26313a);
        }
    }

    private static void drawCircle(GuiGraphics graphics, int cx, int cy, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int dx = (int) Math.floor(Math.sqrt(radius * radius - dy * dy));
            graphics.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
        }
    }

    private static void fillRoundedGradient(
            GuiGraphics graphics,
            float x,
            float y,
            float width,
            float height,
            float radius,
            int topColor,
            int bottomColor
    ) {
        if (width <= 0.0F || height <= 0.0F) return;
        float r = Mth.clamp(radius, 0.0F, Math.min(width, height) * 0.5F);
        VertexConsumer vc = graphics.bufferSource().getBuffer(RenderType.gui());
        Matrix4f mat = graphics.pose().last().pose();

        for (int i = 0; i < ROUNDED_ARC_SEGMENTS; i++) {
            double a0 = (Math.PI * 0.5 * i) / ROUNDED_ARC_SEGMENTS;
            double a1 = (Math.PI * 0.5 * (i + 1)) / ROUNDED_ARC_SEGMENTS;
            float y0 = y + r * (1.0F - (float) Math.cos(a0));
            float y1 = y + r * (1.0F - (float) Math.cos(a1));
            float in0 = r * (1.0F - (float) Math.sin(a0));
            float in1 = r * (1.0F - (float) Math.sin(a1));
            int c0 = lerpArgb(topColor, bottomColor, (y0 - y) / height);
            int c1 = lerpArgb(topColor, bottomColor, (y1 - y) / height);
            emitQuad(vc, mat, x + in0, y0, c0, x + in1, y1, c1, x + width - in1, y1, c1, x + width - in0, y0, c0);
        }

        if (height > r * 2.0F + 1.0E-4F) {
            float yTop = y + r;
            float yBot = y + height - r;
            int cTop = lerpArgb(topColor, bottomColor, r / height);
            int cBot = lerpArgb(topColor, bottomColor, (height - r) / height);
            emitQuad(vc, mat, x, yTop, cTop, x, yBot, cBot, x + width, yBot, cBot, x + width, yTop, cTop);
        }

        for (int i = 0; i < ROUNDED_ARC_SEGMENTS; i++) {
            double a0 = (Math.PI * 0.5 * i) / ROUNDED_ARC_SEGMENTS;
            double a1 = (Math.PI * 0.5 * (i + 1)) / ROUNDED_ARC_SEGMENTS;
            float y0 = y + height - r + r * (float) Math.sin(a0);
            float y1 = y + height - r + r * (float) Math.sin(a1);
            float in0 = r * (1.0F - (float) Math.cos(a0));
            float in1 = r * (1.0F - (float) Math.cos(a1));
            int c0 = lerpArgb(topColor, bottomColor, (y0 - y) / height);
            int c1 = lerpArgb(topColor, bottomColor, (y1 - y) / height);
            emitQuad(vc, mat, x + in0, y0, c0, x + in1, y1, c1, x + width - in1, y1, c1, x + width - in0, y0, c0);
        }
    }

    private static void drawRoundedOutline(
            GuiGraphics graphics,
            float x,
            float y,
            float width,
            float height,
            float radius,
            float thickness,
            int topColor,
            int bottomColor
    ) {
        if (width <= 0.0F || height <= 0.0F || thickness <= 0.0F) return;
        float rOut = Mth.clamp(radius, 0.0F, Math.min(width, height) * 0.5F);
        float t = Math.min(thickness, Math.min(width, height) * 0.5F);
        float rIn = Math.max(0.0F, rOut - t);

        int perCorner = ROUNDED_ARC_SEGMENTS + 1;
        int total = perCorner * 4;
        float[] ox = new float[total];
        float[] oy = new float[total];
        float[] ix = new float[total];
        float[] iy = new float[total];
        int[] col = new int[total];

        float[] cx = {x + rOut, x + width - rOut, x + width - rOut, x + rOut};
        float[] cy = {y + rOut, y + rOut, y + height - rOut, y + height - rOut};
        double[] startAngles = {Math.PI, Math.PI * 1.5, 0.0, Math.PI * 0.5};

        int idx = 0;
        for (int c = 0; c < 4; c++) {
            for (int s = 0; s < perCorner; s++) {
                double a = startAngles[c] + (Math.PI * 0.5 * s) / ROUNDED_ARC_SEGMENTS;
                float cos = (float) Math.cos(a);
                float sin = (float) Math.sin(a);
                ox[idx] = cx[c] + rOut * cos;
                oy[idx] = cy[c] + rOut * sin;
                ix[idx] = cx[c] + rIn * cos;
                iy[idx] = cy[c] + rIn * sin;
                col[idx] = lerpArgb(topColor, bottomColor, Mth.clamp((oy[idx] - y) / height, 0.0F, 1.0F));
                idx++;
            }
        }

        VertexConsumer vc = graphics.bufferSource().getBuffer(RenderType.gui());
        Matrix4f mat = graphics.pose().last().pose();
        for (int i = 0; i < total; i++) {
            int next = (i + 1) % total;
            emitQuad(vc, mat,
                    ox[i], oy[i], col[i],
                    ix[i], iy[i], col[i],
                    ix[next], iy[next], col[next],
                    ox[next], oy[next], col[next]);
        }
    }

    private static void emitQuad(
            VertexConsumer vc,
            Matrix4f mat,
            float x0, float y0, int c0,
            float x1, float y1, int c1,
            float x2, float y2, int c2,
            float x3, float y3, int c3
    ) {
        vc.addVertex(mat, x0, y0, 0.0F).setColor(c0);
        vc.addVertex(mat, x1, y1, 0.0F).setColor(c1);
        vc.addVertex(mat, x2, y2, 0.0F).setColor(c2);
        vc.addVertex(mat, x3, y3, 0.0F).setColor(c3);
    }

    private static int lerpArgb(int from, int to, float t) {
        float k = Mth.clamp(t, 0.0F, 1.0F);
        int a = Mth.clamp(Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * k), 0, 255);
        int r = Mth.clamp(Math.round(((from >>> 16) & 0xFF) + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * k), 0, 255);
        int g = Mth.clamp(Math.round(((from >>> 8) & 0xFF) + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * k), 0, 255);
        int b = Mth.clamp(Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * k), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int withAlphaScale(int argb, float scale) {
        int a = Mth.clamp(Math.round(((argb >>> 24) & 0xFF) * scale), 0, 255);
        return (a << 24) | (argb & 0x00FFFFFF);
    }
}
