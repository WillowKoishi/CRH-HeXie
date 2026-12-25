package willow.train.hexie.base.picking;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.text.TextSpec;

/** A control declared by a block surface, identified by a stable ID within that surface. */
public interface BlockControl {
    String id();
    TextSpec nameText();
    TextSpec valueText(ControlState state);
    boolean accepts(int value);

    /** Whether this control displays its name and value while hovered or dragged. */
    default boolean showTooltip() { return false; }

    interface Handle extends BlockControl {
        int minNotch();
        int maxNotch();
        enum DragAxis { HORIZONTAL, VERTICAL }

        /** Screen travel in scaled GUI pixels. sliderPosition defines its direction and detent spacing. */
        record DragSpec(DragAxis axis, int travel) {
            public static final DragSpec DEFAULT = new DragSpec(DragAxis.VERTICAL, 90);
            public DragSpec {
                Objects.requireNonNull(axis, "axis");
                if (travel < 1) throw new IllegalArgumentException("Handle drag travel must be positive");
            }
        }

        default DragSpec dragSpec() { return DragSpec.DEFAULT; }

        /** Whether the mouse drag renders text beside each physical detent. */
        default boolean showDetentLabels() { return true; }

        /** A spring-loaded handle may return to another detent when the gesture ends. */
        default boolean hasSpringReturn() { return false; }
        default int releasedNotch(int notch) { return notch; }

        /**
         * Legal detents in numeric order, shared by keyboard stepping and mouse dragging.
         * Invalid or excessively large declared ranges have no interactive detents.
         */
        default List<Integer> validNotches() {
            int minimum = minNotch(), maximum = maxNotch();
            long count = (long) maximum - minimum + 1;
            if (count <= 0 || count > 4096) return List.of();
            var result = new ArrayList<Integer>();
            for (int index = 0; index < count; index++) {
                int value = minimum + index;
                if (accepts(value)) result.add(value);
            }
            return List.copyOf(result);
        }

        /** Physical positions are local to the module. Existing surfaces may retain their storage keys. */
        default String positionKey() { return id(); }
        TextSpec notchText(int notch);
        /** Short text for the label beside this detent on a slider. */
        default TextSpec detentText(int notch) { return notchText(notch); }

        default int notch(ControlState state) {
            int value = state.getOrDefault(positionKey(), minNotch());
            if (value >= minNotch() && value <= maxNotch() && accepts(value)) return value;
            var notches = validNotches();
            return notches.isEmpty() ? minNotch() : notches.get(0);
        }

        default void checkNotch(int notch) {
            if (!accepts(notch)) throw new IllegalArgumentException("Invalid " + id() + " notch: " + notch);
        }

        /** Fraction in [0, 1] measured from the top or left; it may increase or decrease across detents. */
        default double sliderPosition(int notch) {
            return maxNotch() == minNotch() ? 0 : ((double) notch - minNotch()) / ((double) maxNotch() - minNotch());
        }

        @Override default boolean accepts(int value) { return value >= minNotch() && value <= maxNotch(); }
        @Override default TextSpec valueText(ControlState state) { return notchText(notch(state)); }
    }

    interface Button extends BlockControl {
        @Override default boolean accepts(int value) { return value == 0; }
        /** True for momentary push-buttons held active while pressed and released on mouse/key up. */
        default boolean isMomentary() { return false; }
    }
}
