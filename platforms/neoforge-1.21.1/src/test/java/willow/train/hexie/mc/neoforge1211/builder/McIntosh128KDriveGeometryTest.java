package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class McIntosh128KDriveGeometryTest {

    @Test
    void floppyAndMoDiscNeverClipSlotWidthThicknessOrDepth() {
        double maxWidth = McIntosh128KDriveGeometry.renderedMaxWidth();
        double maxLength = McIntosh128KDriveGeometry.renderedMaxLength();
        double maxThickness = McIntosh128KDriveGeometry.renderedMaxThickness();

        assertTrue(maxWidth <= McIntosh128KDriveGeometry.SLOT_INNER_WIDTH * 0.90,
                "Rendered disc width " + maxWidth + " must stay <= 90% of slot width "
                        + McIntosh128KDriveGeometry.SLOT_INNER_WIDTH);
        assertTrue(maxThickness <= McIntosh128KDriveGeometry.SLOT_INNER_THICKNESS * 0.80,
                "Rendered disc thickness " + maxThickness + " must stay <= 80% of slot thickness "
                        + McIntosh128KDriveGeometry.SLOT_INNER_THICKNESS);
        assertTrue(maxLength < McIntosh128KDriveGeometry.SLOT_INNER_DEPTH,
                "Rendered disc length " + maxLength + " must fit strictly inside slot depth "
                        + McIntosh128KDriveGeometry.SLOT_INNER_DEPTH);

        // When seated inside the slot, both front and rear edges must remain strictly inside [0, SLOT_INNER_DEPTH].
        double halfLength = maxLength * 0.5;
        double frontEdge = McIntosh128KDriveGeometry.SLIDE_SEATED_OFFSET - halfLength;
        double rearEdge = McIntosh128KDriveGeometry.SLIDE_SEATED_OFFSET + halfLength;
        assertTrue(frontEdge > 0.0, "Seated trailing edge should be strictly inside mouth: " + frontEdge);
        assertTrue(rearEdge < McIntosh128KDriveGeometry.SLOT_INNER_DEPTH,
                "Seated leading edge should not pierce inner back wall: " + rearEdge);
    }

    @Test
    void insertAndEjectAnimationRespectBoundsAndHideAtCompletion() {
        assertFalse(McIntosh128KDriveGeometry.sampleMediaSlide(
                McIntosh128KBlockEntity.MediaAnimState.IDLE, 0.5f).visible());
        assertFalse(McIntosh128KDriveGeometry.sampleMediaSlide(
                McIntosh128KBlockEntity.MediaAnimState.INSERTING, 1.0f).visible());
        assertFalse(McIntosh128KDriveGeometry.sampleMediaSlide(
                McIntosh128KBlockEntity.MediaAnimState.EJECTING, 1.0f).visible());

        double prevInsertSlide = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 100; i++) {
            float p = i / 100.0f;
            var s = McIntosh128KDriveGeometry.sampleMediaSlide(
                    McIntosh128KBlockEntity.MediaAnimState.INSERTING, p);
            assertTrue(s.visible());
            assertTrue(s.scaleMultiplier() > 0.0f && s.scaleMultiplier() <= 1.0f,
                    "Insert scale multiplier must never exceed 1.0 at p=" + p);
            assertTrue(s.slideAlongChannel() >= prevInsertSlide - 1e-6,
                    "Insert slide must advance monotonically into the slot at p=" + p);
            prevInsertSlide = s.slideAlongChannel();
        }
        assertEquals(McIntosh128KDriveGeometry.SLIDE_SEATED_OFFSET, prevInsertSlide, 0.01);

        double prevEjectSlide = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 95; i++) {
            float p = i / 100.0f;
            var s = McIntosh128KDriveGeometry.sampleMediaSlide(
                    McIntosh128KBlockEntity.MediaAnimState.EJECTING, p);
            assertTrue(s.visible());
            assertTrue(s.scaleMultiplier() > 0.0f && s.scaleMultiplier() <= 1.0f,
                    "Eject scale multiplier must never exceed 1.0 at p=" + p);
            assertTrue(s.slideAlongChannel() <= prevEjectSlide + 1e-6,
                    "Eject slide must move monotonically outward at p=" + p);
            prevEjectSlide = s.slideAlongChannel();
        }
    }

    @Test
    void screenNormalAndFacingRotationsMatchBlockstateConvention() {
        // North normal points toward -Z; rotating CW by 90 deg each step yields E=+X, S=+Z, W=-X.
        assertEquals(-0.9958397, McIntosh128KDriveGeometry.rotateVectorZ(0.0, -0.9958397, Direction.NORTH), 1e-6);
        assertEquals(+0.9958397, McIntosh128KDriveGeometry.rotateVectorX(0.0, -0.9958397, Direction.EAST), 1e-6);
        assertEquals(+0.9958397, McIntosh128KDriveGeometry.rotateVectorZ(0.0, -0.9958397, Direction.SOUTH), 1e-6);
        assertEquals(-0.9958397, McIntosh128KDriveGeometry.rotateVectorX(0.0, -0.9958397, Direction.WEST), 1e-6);

        // Screen center & light point stay within expected [0, 1] block space for all 4 facings.
        for (Direction dir : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            double rx = McIntosh128KDriveGeometry.rotatePointX(
                    McIntosh128KDriveGeometry.SCREEN_CENTER_X,
                    McIntosh128KDriveGeometry.SCREEN_CENTER_Z, dir);
            double rz = McIntosh128KDriveGeometry.rotatePointZ(
                    McIntosh128KDriveGeometry.SCREEN_CENTER_X,
                    McIntosh128KDriveGeometry.SCREEN_CENTER_Z, dir);
            assertTrue(rx > 0.0 && rx < 1.0 && rz > 0.0 && rz < 1.0,
                    "Screen center out of block bounds for " + dir + ": (" + rx + ", " + rz + ")");
        }
    }
}
