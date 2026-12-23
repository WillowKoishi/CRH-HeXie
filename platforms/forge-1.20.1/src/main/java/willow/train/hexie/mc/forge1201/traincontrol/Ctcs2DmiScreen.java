package willow.train.hexie.mc.forge1201.traincontrol;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.DmiSnapshotMsg;
import willow.train.hexie.traincontrol.cab.CabInteractionProtocol.ToggleModeMsg;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2DmiSurface;

/**
 * MC 1.20.1 Forge interactive 800x600 CTCS2-200H DMI screen shell (mirror-symmetric with NeoForge 1.21.1).
 * Renders strictly via API-6 Channel B+D ({@link Ctcs2DmiSurface#buildHudViewport}).
 */
public final class Ctcs2DmiScreen extends Screen {
    private static volatile CabDisplayState latestState = CabDisplayState.speedOnly(0.0);
    private static volatile UUID latestTrainId = new UUID(0L, 0L);
    private static final AtomicLong REVISION = new AtomicLong(1L);

    private int planningRangeM = Ctcs2DmiSurface.RANGE_16KM;
    private boolean lastSignalLit;

    public Ctcs2DmiScreen() {
        super(Component.translatable("traincontrol.hexie.ctcs2_200h"));
    }

    public static void installClientHandler() {
        HexieCore.network().register(PacketDirection.S2C, CabInteractionProtocol.DMI_STATE_S2C, (ctx, payload) -> {
            DmiSnapshotMsg snap = CabInteractionProtocol.DMI_SNAPSHOT_CODEC.decode(payload);
            latestTrainId = snap.trainId();
            latestState = snap.toDisplayState();
            REVISION.incrementAndGet();
        });
    }

    public static CabDisplayState latestDisplayState() { return latestState; }

    @Override
    protected void init() {
        int panelW = Math.min(360, width - 24);
        int panelH = (panelW * 3) / 4;
        int x = (width - panelW) / 2;
        int y = (height - panelH) / 2;

        addRenderableWidget(Button.builder(Component.literal("8km / 16km"), b -> {
            planningRangeM = (planningRangeM == Ctcs2DmiSurface.RANGE_16KM)
                    ? Ctcs2DmiSurface.RANGE_8KM : Ctcs2DmiSurface.RANGE_16KM;
            REVISION.incrementAndGet();
        }).bounds(x, y + panelH + 6, 86, 18).build());

        addRenderableWidget(Button.builder(Component.literal("模式 (Man/Auto)"), b -> {
            HexieCore.network().sendToServer(CabInteractionProtocol.TOGGLE_MODE_C2S,
                    CabInteractionProtocol.TOGGLE_MODE_CODEC.encode(
                            new ToggleModeMsg(latestTrainId, planningRangeM, true)));
        }).bounds(x + 92, y + panelH + 6, 112, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(x + panelW - 56, y + panelH + 6, 56, 18).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        int panelW = Math.min(360, width - 24);
        int panelH = (panelW * 3) / 4;
        int x = (width - panelW) / 2;
        int y = (height - panelH) / 2;

        g.fill(x - 2, y - 2, x + panelW + 2, y + panelH + 2, 0xFF10141A);
        g.renderOutline(x - 2, y - 2, panelW + 4, panelH + 4, 0xFF4F6482);

        CabDisplayState display = latestState;
        long gameTick = minecraft == null || minecraft.level == null ? 0L : minecraft.level.getGameTime();
        boolean signalLit = Ctcs2DmiSurface.signalLit(display.dmi().ctcs().code(), gameTick);
        if (lastSignalLit != signalLit) {
            lastSignalLit = signalLit;
            REVISION.incrementAndGet();
        }
        Viewport3DRequest vp = Ctcs2DmiSurface.buildHudViewport(
                "ctcs2_dmi_screen", display, planningRangeM, REVISION.get(), panelW, panelH, gameTick);
        HexieCore.renderer().renderGuiViewport(vp, x, y, panelW, panelH);

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
