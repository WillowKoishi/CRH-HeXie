package willow.train.hexie.traincontrol.ctcs2;

import java.util.List;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.traincontrol.cab.CabTrainRequest;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.spi.CabTerminalModule;

/** The controls and 800x600 terminal descriptor of the CTCS2-200H panel, in the shell's local coordinates. */
public enum Ctcs2Panel implements CabTerminalModule {
    INSTANCE;

    public static final String TERMINAL_ID = "hexie:ctcs2_200h_dmi";
    public static final int SCREEN_WIDTH_PX = 800;
    public static final int SCREEN_HEIGHT_PX = 600;

    /** LCD soft keys, top to bottom. */
    public static final List<String> SOFT_KEY_LABELS = List.of("数据", "模式", "载频", "等级", "其它", "启动", "缓解", "警惕");
    public static final String AUTOMATIC_KEY = "hexie:ctcs2_automatic";
    private static final String AUTOMATIC = AUTOMATIC_KEY;
    private static final List<ControlSurface.Part> PARTS = List.of(
            ControlSurface.button(Button.DISPLAY_SWITCH, -.141, -.125, .099, .115, .006));

    public enum Button implements BlockControl.Button {
        DISPLAY_SWITCH;

        @Override public String id() { return "ctcs2_display_switch"; }
        @Override public boolean showTooltip() { return true; }
        @Override public TextSpec nameText() { return TextSpec.translatable("gui.hexie.cab.mode"); }
        @Override public TextSpec valueText(ControlState state) {
            return TextSpec.translatable(state.getOrDefault(AUTOMATIC, 0) == 1
                    ? "gui.hexie.cab.automatic" : "gui.hexie.cab.manual");
        }
    }

    @Override public String terminalId() { return TERMINAL_ID; }
    @Override public int screenWidthPx() { return SCREEN_WIDTH_PX; }
    @Override public int screenHeightPx() { return SCREEN_HEIGHT_PX; }
    @Override public List<String> softKeyLabels() { return SOFT_KEY_LABELS; }
    @Override public List<ControlSurface.Part> parts() { return PARTS; }

    @Override
    public ControlState restore(ControlState saved, CabTrainRequest current) {
        return saved.with(AUTOMATIC, current.automatic() ? 1 : 0);
    }

    @Override
    public Result operate(BlockControl control, int value, ControlState before, ControlState after,
                          CabTrainRequest current) {
        if (control != Button.DISPLAY_SWITCH) throw new IllegalArgumentException("Unknown CTCS2 panel control");
        var next = current.withAutomatic(!current.automatic());
        return new Result(restore(after, next), next);
    }
}
