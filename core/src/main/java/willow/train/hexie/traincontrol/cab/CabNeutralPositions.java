package willow.train.hexie.traincontrol.cab;

import java.util.Objects;
import java.util.function.Predicate;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;

/** Optional physical detents for the power handle at zero and the reverser at cut-out. */
public record CabNeutralPositions(Detent powerZero, Detent reverserCutOut) {
    public static final CabNeutralPositions FROM_REQUEST = new CabNeutralPositions(null, null);

    public static final class Detent {
        private static final Detent ANY = new Detent(surface -> true);
        private final Predicate<ControlState> atPosition;

        private Detent(Predicate<ControlState> atPosition) { this.atPosition = atPosition; }

        public static Detent any() { return ANY; }

        public Detent(String positionKey, int notch) {
            Objects.requireNonNull(positionKey);
            atPosition = surface -> Integer.valueOf(notch).equals(surface.positions().get(positionKey));
        }

        public Detent(BlockControl.Handle handle, int notch) {
            handle.checkNotch(notch);
            atPosition = surface -> handle.notch(surface) == notch;
        }

        public boolean matches(ControlState surface) { return atPosition.test(surface); }
    }
}
