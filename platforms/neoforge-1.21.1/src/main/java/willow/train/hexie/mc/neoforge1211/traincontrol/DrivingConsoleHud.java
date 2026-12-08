package willow.train.hexie.mc.neoforge1211.traincontrol;

import com.mojang.math.Axis;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController.ActiveCab;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel.CabSession;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel.HintFrame;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel.Readings;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel.RibbonContent;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel.RibbonLayout;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel.RibbonMeasurements;
import willow.train.hexie.traincontrol.cab.DrivingConsoleHudModel.SimpleInstrumentsFrame;

/**
 * Thin NeoForge 1.21.1 client HUD shell delegating all driving telemetry resolution, 20 Hz gauge
 * smoothing, console-facing 22.5-degree compass math, top-ribbon layout/overspeed logic, {@code TAB}
 * toggle/player-list suppression state, and 3.0s macOS Dock bounce hint animation to {@code :core}
 * {@link DrivingConsoleHudModel}.
 *
 * <p>Uses 4x supersampled {@link GuiGraphics#fill} scanlines for smooth rounded gradients and
 * borders with zero direct buffer manipulation or renderer internals.
 */
public final class DrivingConsoleHud {
    private static final DrivingConsoleHudModel MODEL = new DrivingConsoleHudModel();
    private static volatile boolean installed = false;

    private DrivingConsoleHud() {}

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(DrivingConsoleHud::onClientTick);
        NeoForge.EVENT_BUS.addListener(DrivingConsoleHud::beforeGui);
        NeoForge.EVENT_BUS.addListener(DrivingConsoleHud::afterLayer);
        NeoForge.EVENT_BUS.addListener(DrivingConsoleHud::toggle);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, DrivingConsoleHud::suppressPlayerList);
        NeoForge.EVENT_BUS.addListener(DrivingConsoleHud::render);
        NeoForge.EVENT_BUS.addListener(DrivingConsoleHud::onLoggingOut);
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        MODEL.resetOnLogout();
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ActiveCab cab = NeoForgeCabClientController.activeCabContext();
        if (cab == null || mc.player == null) {
            MODEL.tick(null, null, 0.0, 0);
            return;
        }
        Readings readings = resolveReadings(cab);
        Component prompt = DrivingConsoleHudModel.approachPromptSpec(readings.routeTarget())
                .map(DrivingConsoleHud::toComponent)
                .orElse(null);
        int promptTextWidth = prompt == null ? 0 : mc.font.width(prompt);
        MODEL.tick(toSession(mc, cab), readings, 0.0, promptTextWidth);
    }

    private static void beforeGui(RenderGuiEvent.Pre event) {
        MODEL.onBeforeRenderGui();
    }

    private static void afterLayer(RenderGuiLayerEvent.Post event) {
        if (event.getName().equals(VanillaGuiLayers.HOTBAR)) {
            MODEL.onHotbarLayerRendered();
        }
    }

    private static void toggle(InputEvent.Key event) {
        if (event.getKey() != GLFW.GLFW_KEY_TAB || event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        boolean screenOpen = mc.screen != null;
        boolean driving = !screenOpen && NeoForgeCabClientController.activeCabContext() != null;
        MODEL.onTabPressed(driving, screenOpen);
    }

    /** Tab is reserved for the driving HUD while driving so the scoreboard does not cover the readouts. */
    private static void suppressPlayerList(RenderGuiLayerEvent.Pre event) {
        if (!event.getName().equals(VanillaGuiLayers.TAB_LIST)) return;
        Minecraft mc = Minecraft.getInstance();
        boolean screenOpen = mc.screen != null;
        boolean driving = !screenOpen && NeoForgeCabClientController.activeCabContext() != null;
        if (MODEL.shouldSuppressTabList(driving, screenOpen)) {
            event.setCanceled(true);
        }
    }

    private static void render(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ActiveCab cab = NeoForgeCabClientController.activeCabContext();
        if (cab == null) {
            MODEL.ensureSession(null, 0L);
            return;
        }
        if (!gameplay(mc) || mc.options.hideGui) return;

        MODEL.ensureSession(toSession(mc, cab), Util.getMillis());

        GuiGraphics graphics = event.getGuiGraphics();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Readings readings = resolveReadings(cab);
        if (MODEL.isHudRibbonVisible()) {
            renderRibbon(graphics, mc.font, readings, mc.level.getDayTime());
        }
        // Approach prompt renders across BOTH simple & detailed modes; instruments render in simple/shunting mode.
        boolean hasApproachPrompt = renderSimpleCabInstruments(graphics, mc, readings, cab, partial);
        renderHint(graphics, mc, cab, hasApproachPrompt);
    }

    private static boolean gameplay(Minecraft mc) {
        return mc.player != null
                && mc.level != null
                && mc.player.isAlive()
                && mc.screen == null
                && mc.getOverlay() == null;
    }

    private static CabSession toSession(Minecraft mc, ActiveCab cab) {
        UUID vehicleId = cab.carriageId() != null
                ? cab.carriageId()
                : (cab.trainId() != null ? cab.trainId() : CabCaptureController.NO_CARRIAGE);
        Cell consoleCell = cab.consolePos() != null
                ? NeoForgeLevelBlockSpace.toCell(cab.consolePos())
                : new Cell(0, 0, 0);
        return new CabSession(mc.player.getId(), vehicleId, consoleCell);
    }

    private static Readings resolveReadings(ActiveCab cab) {
        if (cab.displayState() != null) {
            return DrivingConsoleHudModel.resolveReadings(cab.displayState(), cab.fallbackSpeedKmh());
        }
        return DrivingConsoleHudModel.resolveReadings(cab.trainId(), cab.fallbackSpeedKmh());
    }

    private static Face resolveConsoleFace(Minecraft mc, ActiveCab cab) {
        if (cab.consolePos() == null) {
            return Face.NORTH;
        }
        if (cab.inCarriage()) {
            if (cab.carriageId() != null) {
                var bodyOpt = NeoForgeConsistClientBridge.clientBody(cab.carriageId());
                if (bodyOpt.isPresent()) {
                    BlockStateData cellState = bodyOpt.get().cells().get(NeoForgeLevelBlockSpace.toCell(cab.consolePos()));
                    if (cellState != null) {
                        Face parsed = parseHorizontalFace(cellState.properties().get("facing"));
                        if (parsed != null) {
                            return parsed;
                        }
                    }
                }
            }
            return Face.NORTH;
        }
        if (mc.level != null && mc.level.hasChunkAt(cab.consolePos())) {
            BlockState state = mc.level.getBlockState(cab.consolePos());
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                return NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
            }
        }
        return Face.NORTH;
    }

    private static Face parseHorizontalFace(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "north" -> Face.NORTH;
            case "south" -> Face.SOUTH;
            case "east" -> Face.EAST;
            case "west" -> Face.WEST;
            default -> null;
        };
    }

    private static boolean renderSimpleCabInstruments(
            GuiGraphics graphics,
            Minecraft mc,
            Readings readings,
            ActiveCab cab,
            float partial
    ) {
        Component prompt = DrivingConsoleHudModel.approachPromptSpec(readings.routeTarget())
                .map(DrivingConsoleHud::toComponent)
                .orElse(null);
        int promptTextWidth = prompt == null ? -1 : mc.font.width(prompt);
        Face consoleFace = resolveConsoleFace(mc, cab);
        RenderPose carriagePose = cab.inCarriage()
                ? NeoForgeConsistClientBridge.interpolatedRenderPose(cab.carriageId(), partial).orElse(null)
                : null;
        float cameraYaw = mc.getCameraEntity() != null
                ? mc.getCameraEntity().getYRot()
                : mc.player.getYRot();
        int keyboardMask = NeoForgeCabClientController.cabKeyboardMask();

        SimpleInstrumentsFrame frame = MODEL.evaluateSimpleInstruments(
                readings,
                cab.simple(),
                consoleFace,
                carriagePose,
                keyboardMask,
                cameraYaw,
                promptTextWidth,
                partial);

        if (!frame.showApproachPrompt() && !frame.showInstruments()) {
            return false;
        }

        int left = graphics.guiWidth() / 2 - 91;
        int top = graphics.guiHeight() - 29;
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(left, top, 0.0F);

        // Dual-mode smooth expanding station approach banner (1:1 SimpleCabTrainHud.renderPrompt)
        if (frame.showApproachPrompt()) {
            int promptW = frame.promptWidthPx();
            int px = 91 - promptW / 2;
            fillRoundedGradient(graphics, px, -36.0F, promptW, 14.0F, 4.0F, 0xDC1C2733, 0xE60D151D);
            drawRoundedOutline(graphics, px, -36.0F, promptW, 14.0F, 4.0F, 1.0F, 0xFFFFD94A, 0xFF8C7222);
            if (frame.promptTextFits() && prompt != null) {
                graphics.drawCenteredString(mc.font, prompt, 91, -33, 0xFFFFF3C4);
            }
        }

        if (frame.showInstruments()) {
            // Frame + smoothed 18-segment speed bar + throttle limit pointer
            fillRoundedGradient(graphics, -2.0F, -2.0F, 186.0F, 14.0F, 3.0F, 0xD8151E27, 0xE00A1018);
            drawRoundedOutline(graphics, -2.0F, -2.0F, 186.0F, 14.0F, 3.0F, 1.0F,
                    DrivingConsoleHudModel.COLOR_RIBBON_BORDER_TOP,
                    DrivingConsoleHudModel.COLOR_RIBBON_BORDER_BOT);
            int segs = frame.litSpeedSegments();
            int speedCol = frame.speedColorArgb();
            for (int i = 0; i < DrivingConsoleHudModel.SPEED_SEGMENTS; i++) {
                int sx = 2 + i * 10;
                int col = i < segs ? speedCol : 0x44364B58;
                graphics.fill(sx, 1, sx + 8, 6, col);
            }
            int barW = 178;
            graphics.fill(2, 8, 2 + barW, 10, 0x66243642);
            int pointerX = 2 + Math.round(barW * frame.throttleFraction());
            int fillW = (int) Math.round(barW * frame.activeLoadFraction());
            int loadCol = frame.loadColorArgb();
            if (fillW > 0) {
                graphics.fill(2, 8, 2 + fillW, 10, loadCol);
            }
            // Throttle limit pointer marker
            graphics.fill(pointerX - 2, 6, pointerX + 3, 12, 0xFFF2D27A);
            graphics.fill(pointerX - 1, 7, pointerX + 2, 11, 0xFF1A222C);

            // 22.5-degree quantized rotating 16-direction heading/steering compass (console-facing P2-4.8)
            int badgeX = 77;
            int badgeY = -20;
            fillRoundedGradient(graphics, badgeX, badgeY, 28.0F, 16.0F, 4.0F, 0xD8151E27, 0xE00A1018);
            drawRoundedOutline(graphics, badgeX, badgeY, 28.0F, 16.0F, 4.0F, 1.0F,
                    DrivingConsoleHudModel.COLOR_RIBBON_BORDER_TOP,
                    DrivingConsoleHudModel.COLOR_RIBBON_BORDER_BOT);
            pose.pushPose();
            pose.translate(91.0F, -12.0F, 0.0F);
            pose.mulPose(Axis.ZP.rotationDegrees(frame.compassAngleDeg()));
            graphics.fill(-1, -5, 1, 5, loadCol);
            graphics.fill(-3, -3, 3, -1, loadCol);
            graphics.fill(-2, -4, 2, -2, loadCol);
            pose.popPose();
        }
        pose.popPose();
        return frame.showApproachPrompt();
    }

    private static void renderRibbon(GuiGraphics graphics, Font font, Readings data, long dayTime) {
        RibbonContent content = DrivingConsoleHudModel.buildRibbonContent(data, dayTime);

        HudFonts.Text clock = HudFonts.layout(font, content.clockText());
        HudFonts.Text day = HudFonts.layout(font, resolveText(content.daySpec()));
        HudFonts.Text targetLabel = fit(font, resolveText(content.routeLabelSpec()),
                DrivingConsoleHudModel.MAX_ROUTE_TEXT_WIDTH);
        HudFonts.Text routeName = fit(font, resolveText(content.routeNameSpec()),
                DrivingConsoleHudModel.MAX_ROUTE_TEXT_WIDTH);
        HudFonts.Text routeDistance = content.hasRouteTarget()
                ? fit(font, resolveText(content.routeDistanceSpec()), DrivingConsoleHudModel.MAX_ROUTE_TEXT_WIDTH)
                : HudFonts.layout(font, "");
        HudFonts.Text currentLabel = HudFonts.layout(font, resolveText(content.currentSpeedLabelSpec()));
        HudFonts.Text currentText = HudFonts.layout(font, content.currentSpeedText());
        HudFonts.Text targetSpeedLabel = HudFonts.layout(font, resolveText(content.targetSpeedLabelSpec()));
        HudFonts.Text targetText = HudFonts.layout(font, content.targetSpeedText());
        HudFonts.Text speedUnit = HudFonts.layout(font, resolveText(content.speedUnitSpec()));
        HudFonts.Text loadLabel = HudFonts.layout(font, resolveText(content.loadLabelSpec()));
        HudFonts.Text loadText = HudFonts.layout(font, content.loadPercentText());

        int reservedSpeedValueWidth = HudFonts.layout(font, "000").width();
        int reservedLoadValueWidth = HudFonts.layout(font, "100%").width();
        RibbonMeasurements measurements = new RibbonMeasurements(
                clock.width(),
                day.width(),
                targetLabel.width(),
                routeName.width(),
                routeDistance.width(),
                currentLabel.width(),
                currentText.exactWidth(),
                speedUnit.exactWidth(),
                speedUnit.width(),
                reservedSpeedValueWidth,
                targetSpeedLabel.width(),
                loadLabel.width(),
                loadText.width(),
                reservedLoadValueWidth);
        RibbonLayout layout = DrivingConsoleHudModel.computeRibbonLayout(graphics.guiWidth(), measurements);
        if (!layout.drawable()) {
            return;
        }

        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(layout.originX(), layout.originY(), 0.0F);
        pose.scale(layout.scale(), layout.scale(), 1.0F);

        int width = layout.totalWidth();
        int height = layout.height();
        fillRoundedGradient(graphics, 0.0F, 1.5F, width, height,
                DrivingConsoleHudModel.RIBBON_RADIUS,
                DrivingConsoleHudModel.COLOR_RIBBON_SHADOW_TOP,
                DrivingConsoleHudModel.COLOR_RIBBON_SHADOW_BOT);
        fillRoundedGradient(graphics, 0.0F, 0.0F, width, height,
                DrivingConsoleHudModel.RIBBON_RADIUS,
                DrivingConsoleHudModel.COLOR_RIBBON_BG_TOP,
                DrivingConsoleHudModel.COLOR_RIBBON_BG_BOT);
        drawRoundedOutline(graphics, 0.0F, 0.0F, width, height,
                DrivingConsoleHudModel.RIBBON_RADIUS, 1.35F,
                DrivingConsoleHudModel.COLOR_RIBBON_BORDER_TOP,
                DrivingConsoleHudModel.COLOR_RIBBON_BORDER_BOT);
        int highlightInset = Mth.ceil(DrivingConsoleHudModel.RIBBON_RADIUS);
        graphics.fill(highlightInset, 1, width - highlightInset, 2,
                DrivingConsoleHudModel.COLOR_RIBBON_HIGHLIGHT);
        for (int divX : new int[]{layout.routeLeft(), layout.currentLeft(), layout.targetLeft(), layout.loadLeft()}) {
            graphics.fill(divX, 7, divX + 1, height - 7, DrivingConsoleHudModel.COLOR_RIBBON_DIVIDER);
        }

        drawClock(graphics, layout.clockX(), 5,
                DrivingConsoleHudModel.COLOR_CLOCK_ICON,
                DrivingConsoleHudModel.COLOR_RIBBON_BG_TOP);
        clock.draw(graphics,
                layout.clockX() + DrivingConsoleHudModel.CLOCK_ICON_WIDTH + DrivingConsoleHudModel.ICON_GAP,
                8, DrivingConsoleHudModel.COLOR_CLOCK_TEXT);
        drawCentered(graphics, day, layout.clockCenterX(), 24, DrivingConsoleHudModel.COLOR_DAY_TEXT);

        drawTargetMarker(graphics, layout.routeX(), 12, content.hasRouteTarget());
        drawCentered(graphics, targetLabel, layout.routeTextCenterX(),
                content.hasRouteTarget() ? 3 : 7, DrivingConsoleHudModel.COLOR_ROUTE_LABEL);
        drawCentered(graphics, routeName, layout.routeTextCenterX(),
                content.hasRouteTarget() ? 15 : 22, DrivingConsoleHudModel.COLOR_ROUTE_NAME);
        if (content.hasRouteTarget()) {
            drawCentered(graphics, routeDistance, layout.routeTextCenterX(), 27,
                    DrivingConsoleHudModel.COLOR_ROUTE_DISTANCE);
        }

        drawCentered(graphics, currentLabel, layout.currentCenterX(), 6,
                DrivingConsoleHudModel.COLOR_SECTION_LABEL);
        currentText.draw(graphics, layout.currentValueX(), 23, content.currentSpeedColorArgb());
        speedUnit.draw(graphics,
                layout.currentValueX() + currentText.exactWidth() + DrivingConsoleHudModel.ICON_GAP,
                23, DrivingConsoleHudModel.COLOR_SPEED_UNIT);

        drawCentered(graphics, targetSpeedLabel, layout.targetCenterX(), 3,
                DrivingConsoleHudModel.COLOR_SECTION_LABEL);
        drawCircle(graphics, layout.targetCircleX(), 25, 12, DrivingConsoleHudModel.COLOR_TARGET_RING);
        drawCircle(graphics, layout.targetCircleX(), 25, 10, DrivingConsoleHudModel.COLOR_TARGET_FILL);
        drawCentered(graphics, targetText, layout.targetCircleX(), 21, DrivingConsoleHudModel.COLOR_TARGET_TEXT);
        speedUnit.draw(graphics, layout.targetCircleX() + 13 + DrivingConsoleHudModel.ICON_GAP, 21,
                DrivingConsoleHudModel.COLOR_SPEED_UNIT);

        drawLoadIcon(graphics, layout.loadX(), 14, content.braking(), content.loadColorArgb());
        drawCentered(graphics, loadLabel, layout.loadTextCenterX(), 7,
                DrivingConsoleHudModel.COLOR_SECTION_LABEL);
        drawCentered(graphics, loadText, layout.loadTextCenterX(), 23, content.loadColorArgb());

        pose.popPose();
    }

    private static void renderHint(GuiGraphics graphics, Minecraft mc, ActiveCab cab, boolean hasApproachPrompt) {
        long startMs = MODEL.hintStartMs();
        if (startMs < 0L) {
            return;
        }
        long nowMs = Util.getMillis();
        if ((nowMs - startMs) / 1000.0 >= DrivingConsoleHudModel.HINT_TOTAL_SECONDS) {
            return;
        }
        HudFonts.Text text = HudFonts.layout(mc.font, resolveText(DrivingConsoleHudModel.localized("tab_hint")));
        boolean survivalBars = mc.gameMode != null && mc.gameMode.canHurtPlayer();
        HintFrame frame = MODEL.evaluateHint(
                nowMs,
                graphics.guiWidth(),
                graphics.guiHeight(),
                text.width(),
                cab.simple(),
                survivalBars,
                hasApproachPrompt);
        if (!frame.visible()) {
            return;
        }

        // Grounded Dock shadow shrinks and softens as the pill bounces upward.
        float shadowW = Math.max(4.0F, frame.widthPx() - 6.0F - frame.shadowShrinkPx() * 2.0F);
        fillRoundedGradient(
                graphics,
                frame.baseX() + 3.0F + frame.shadowShrinkPx(),
                frame.baseY() + frame.heightPx() - 2.0F,
                shadowW,
                3.5F,
                1.75F,
                frame.shadowTopArgb(),
                frame.shadowBotArgb());

        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(frame.pivotX(), frame.pivotY() - frame.bounceHeightPx(), 0.0F);
        pose.scale(frame.scaleX(), frame.scaleY(), 1.0F);
        pose.translate(-frame.widthPx() * 0.5F, -frame.heightPx(), 0.0F);

        if (frame.drawHalo()) {
            drawRoundedOutline(
                    graphics,
                    -1.6F,
                    -1.6F,
                    frame.widthPx() + 3.2F,
                    frame.heightPx() + 3.2F,
                    DrivingConsoleHudModel.HINT_RADIUS + 1.6F,
                    1.6F,
                    frame.haloTopArgb(),
                    frame.haloBotArgb());
        }

        fillRoundedGradient(
                graphics,
                0.0F,
                0.0F,
                frame.widthPx(),
                frame.heightPx(),
                DrivingConsoleHudModel.HINT_RADIUS,
                frame.bgTopArgb(),
                frame.bgBotArgb());

        drawRoundedOutline(
                graphics,
                0.0F,
                0.0F,
                frame.widthPx(),
                frame.heightPx(),
                DrivingConsoleHudModel.HINT_RADIUS,
                1.15F,
                frame.borderTopArgb(),
                frame.borderBotArgb());

        if (frame.drawText()) {
            text.draw(
                    graphics,
                    DrivingConsoleHudModel.HINT_TEXT_OFFSET_X,
                    DrivingConsoleHudModel.HINT_TEXT_OFFSET_Y,
                    frame.textArgb());
        }
        pose.popPose();
    }

    private static Component toComponent(TextSpec spec) {
        if (spec == null) {
            return Component.empty();
        }
        if (spec instanceof TextSpec.Literal lit) {
            return Component.literal(lit.text());
        }
        if (spec instanceof TextSpec.Translatable tr) {
            List<Object> rawArgs = tr.args();
            if (rawArgs.isEmpty()) {
                return Component.translatable(tr.key());
            }
            Object[] args = new Object[rawArgs.size()];
            for (int i = 0; i < args.length; i++) {
                Object arg = rawArgs.get(i);
                args[i] = arg instanceof TextSpec nested ? toComponent(nested) : arg;
            }
            return Component.translatable(tr.key(), args);
        }
        if (spec instanceof TextSpec.Compound compound) {
            MutableComponent combined = Component.empty();
            for (TextSpec part : compound.parts()) {
                combined.append(toComponent(part));
            }
            return combined;
        }
        return Component.empty();
    }

    private static String resolveText(TextSpec spec) {
        return toComponent(spec).getString();
    }

    private static void drawCentered(GuiGraphics graphics, HudFonts.Text text, int centerX, int y, int color) {
        text.draw(graphics, centerX - text.exactWidth() / 2.0F, y, color);
    }

    private static HudFonts.Text fit(Font font, String value, int maxWidth) {
        HudFonts.Text layout = HudFonts.layout(font, value);
        if (layout.width() <= maxWidth) return layout;
        String cur = value;
        while (!cur.isEmpty()) {
            cur = cur.substring(0, cur.offsetByCodePoints(cur.length(), -1));
            layout = HudFonts.layout(font, cur + "\u2026");
            if (layout.width() <= maxWidth) return layout;
        }
        return HudFonts.layout(font, "\u2026");
    }

    private static void drawClock(GuiGraphics graphics, int x, int y, int color, int background) {
        drawCircle(graphics, x + 7, y + 7, 7, color);
        drawCircle(graphics, x + 7, y + 7, 5, background);
        graphics.fill(x + 6, y + 3, x + 8, y + 8, color);
        graphics.fill(x + 7, y + 7, x + 11, y + 9, color);
    }

    private static void drawTargetMarker(GuiGraphics graphics, int x, int y, boolean active) {
        int color = active ? DrivingConsoleHudModel.COLOR_TARGET_MARKER_ACTIVE
                : DrivingConsoleHudModel.COLOR_TARGET_MARKER_IDLE;
        drawCircle(graphics, x + 8, y + 8, 8, color);
        drawCircle(graphics, x + 8, y + 8, 5, DrivingConsoleHudModel.COLOR_RIBBON_BG_TOP);
        graphics.fill(x + 6, y + 4, x + 10, y + 10, color);
        graphics.fill(x + 4, y + 9, x + 12, y + 11, color);
        graphics.fill(x + 5, y + 11, x + 7, y + 15, color);
        graphics.fill(x + 9, y + 11, x + 11, y + 15, color);
    }

    private static void drawLoadIcon(GuiGraphics graphics, int x, int y, boolean braking, int color) {
        graphics.fill(x + 2, y, x + 12, y + 3, color);
        graphics.fill(x, y + 3, x + 14, y + 7, color);
        graphics.fill(x + 2, y + 7, x + 12, y + 11, color);
        if (braking) {
            graphics.fill(x + 5, y + 3, x + 9, y + 11, DrivingConsoleHudModel.COLOR_LOAD_CUTOUT);
        } else {
            graphics.fill(x + 5, y + 3, x + 7, y + 10, DrivingConsoleHudModel.COLOR_LOAD_CUTOUT);
            graphics.fill(x + 8, y + 5, x + 10, y + 10, DrivingConsoleHudModel.COLOR_LOAD_CUTOUT);
        }
    }

    private static void drawCircle(GuiGraphics graphics, int cx, int cy, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int dx = (int) Math.floor(Math.sqrt(radius * radius - dy * dy));
            graphics.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
        }
    }

    /** 4x supersampled smooth rounded vertical gradient using pure {@link GuiGraphics#fill} scanlines. */
    private static void fillRoundedGradient(GuiGraphics graphics, float x, float y, float width, float height,
                                            float radius, int topColor, int bottomColor) {
        if (width <= 0.0F || height <= 0.0F) return;
        final int scale = 4;
        int sw = Math.round(width * scale);
        int sh = Math.round(height * scale);
        if (sw <= 0 || sh <= 0) return;
        float sr = Mth.clamp(radius * scale, 0.0F, Math.min(sw, sh) * 0.5F);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0.0F);
        pose.scale(1.0F / scale, 1.0F / scale, 1.0F);
        for (int row = 0; row < sh; row++) {
            int inset = DrivingConsoleHudModel.roundedCornerInset(row + 0.5F, sh, sr);
            if (inset * 2 >= sw) continue;
            float t = sh <= 1 ? 0.0F : (float) row / (sh - 1);
            int col = DrivingConsoleHudModel.lerpArgb(topColor, bottomColor, t);
            graphics.fill(inset, row, sw - inset, row + 1, col);
        }
        pose.popPose();
    }

    /** 4x supersampled smooth rounded border outline using pure {@link GuiGraphics#fill} scanlines. */
    private static void drawRoundedOutline(GuiGraphics graphics, float x, float y, float width, float height,
                                           float radius, float thickness, int topColor, int bottomColor) {
        if (width <= 0.0F || height <= 0.0F || thickness <= 0.0F) return;
        final int scale = 4;
        int sw = Math.round(width * scale);
        int sh = Math.round(height * scale);
        if (sw <= 0 || sh <= 0) return;
        int st = Math.max(1, Math.min(Math.round(thickness * scale), Math.min(sw, sh) / 2));
        float rOut = Mth.clamp(radius * scale, 0.0F, Math.min(sw, sh) * 0.5F);
        float rIn = Math.max(0.0F, rOut - st);
        int innerH = Math.max(0, sh - st * 2);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0.0F);
        pose.scale(1.0F / scale, 1.0F / scale, 1.0F);
        for (int row = 0; row < sh; row++) {
            int outInset = DrivingConsoleHudModel.roundedCornerInset(row + 0.5F, sh, rOut);
            if (outInset * 2 >= sw) continue;
            float frac = sh <= 1 ? 0.0F : (float) row / (sh - 1);
            int col = DrivingConsoleHudModel.lerpArgb(topColor, bottomColor, frac);
            if (row < st || row >= sh - st) {
                graphics.fill(outInset, row, sw - outInset, row + 1, col);
            } else {
                int inInset = st + DrivingConsoleHudModel.roundedCornerInset((row - st) + 0.5F, innerH, rIn);
                int leftEnd = Math.min(sw - outInset, Math.max(outInset + st, inInset));
                int rightStart = Math.max(outInset, sw - Math.max(outInset + st, inInset));
                graphics.fill(outInset, row, leftEnd, row + 1, col);
                graphics.fill(rightStart, row, sw - outInset, row + 1, col);
            }
        }
        pose.popPose();
    }
}
