package willow.train.hexie.traincontrol.cab;

import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.text.TextSpec;

/** Verbatim pure-Java port of original {@code H:\hexie} {@code Crh1CabHandle}: CRH1A's single spring-return controller. */
public enum Crh1CabHandle implements BlockControl.Handle {
    INSTANCE;

    public static final int EMERGENCY = -9, FULL_SERVICE = -8, ZERO = 0, DRIVE = 4;

    @Override public String id() { return "crh1a_master_controller"; }
    @Override public String positionKey() { return "hexie:crh1a_master_controller"; }
    @Override public int minNotch() { return EMERGENCY; }
    @Override public int maxNotch() { return 7; }

    @Override
    public int notch(ControlState state) {
        int value = state.getOrDefault(positionKey(), ZERO);
        return accepts(value) ? value : ZERO;
    }

    @Override public boolean hasSpringReturn() { return true; }

    @Override
    public int releasedNotch(int notch) {
        return notch > ZERO && notch != DRIVE ? DRIVE : notch;
    }

    @Override
    public double sliderPosition(int notch) {
        return 1.0 - BlockControl.Handle.super.sliderPosition(notch);
    }

    @Override public DragSpec dragSpec() { return new DragSpec(DragAxis.VERTICAL, 180); }
    @Override public boolean showTooltip() { return true; }
    @Override public TextSpec nameText() { return TextSpec.translatable("gui.hexie.cab.crh1_controller"); }

    @Override
    public TextSpec detentText(int notch) {
        if (notch == EMERGENCY) return TextSpec.translatable("gui.hexie.cab.crh1_detent_emergency");
        if (notch == FULL_SERVICE) return TextSpec.translatable("gui.hexie.cab.crh1_detent_full_service");
        if (notch < ZERO) return TextSpec.translatable("gui.hexie.cab.crh1_detent_brake_notch", -notch);
        if (notch == ZERO) return TextSpec.translatable("gui.hexie.cab.crh1_detent_zero");
        if (notch < DRIVE) return TextSpec.translatable("gui.hexie.cab.crh1_detent_decrease", DRIVE - notch);
        if (notch == DRIVE) return TextSpec.translatable("gui.hexie.cab.crh1_detent_drive");
        return TextSpec.translatable("gui.hexie.cab.crh1_detent_increase", notch - DRIVE);
    }

    @Override
    public TextSpec notchText(int notch) {
        if (notch == EMERGENCY) return TextSpec.translatable("gui.hexie.cab.crh1_emergency");
        if (notch == FULL_SERVICE) return TextSpec.translatable("gui.hexie.cab.crh1_full_service");
        if (notch < ZERO) return TextSpec.translatable("gui.hexie.cab.crh1_brake_notch", -notch);
        if (notch == ZERO) return TextSpec.translatable("gui.hexie.cab.crh1_zero");
        if (notch < DRIVE) return TextSpec.translatable("gui.hexie.cab.crh1_decrease", DRIVE - notch);
        if (notch == DRIVE) return TextSpec.translatable("gui.hexie.cab.crh1_drive");
        return TextSpec.translatable("gui.hexie.cab.crh1_increase", notch - DRIVE);
    }
}
