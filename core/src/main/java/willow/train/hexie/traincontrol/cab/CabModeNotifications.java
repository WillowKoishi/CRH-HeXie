package willow.train.hexie.traincontrol.cab;

import java.util.Optional;
import willow.train.hexie.base.text.TextSpec;

/** Pure-Java status notifications for cab driving/shunting mode switches. */
public final class CabModeNotifications {
    private CabModeNotifications() {}

    public static Optional<TextSpec> modeChangeNotice(boolean wasSimple, boolean simple) {
        if (wasSimple == simple) return Optional.empty();
        return Optional.of(TextSpec.translatable(
                simple ? "gui.hexie.cab.switched_to_shunting" : "gui.hexie.cab.switched_to_driving"));
    }

    public static TextSpec shuntingBlockedNotice(SimpleCabControls.ShuntingReadiness readiness) {
        if (!readiness.powerAtZero() && !readiness.reverserCutOut()) {
            return TextSpec.translatable("gui.hexie.cab.shunting_reset_both");
        }
        if (!readiness.powerAtZero()) {
            return TextSpec.translatable("gui.hexie.cab.shunting_reset_power");
        }
        return TextSpec.translatable("gui.hexie.cab.shunting_cut_out_reverser");
    }
}
