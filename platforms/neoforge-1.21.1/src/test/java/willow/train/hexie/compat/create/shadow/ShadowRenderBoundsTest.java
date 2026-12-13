package willow.train.hexie.compat.create.shadow;

import static org.junit.jupiter.api.Assertions.*;

import com.simibubi.create.foundation.virtualWorld.VirtualRenderWorld;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

class ShadowRenderBoundsTest {
    // Create 6.0.10 ClientContraption constructs the virtual world with a one-block light margin.
    private static int bottom(AABB box) {
        return VirtualRenderWorld.nextMultipleOf16(Mth.floor(box.minY - 1));
    }

    private static int top(AABB box) {
        return VirtualRenderWorld.nextMultipleOf16(Mth.ceil(box.maxY + 1));
    }

    private static SimpleBitStorage heightmap(AABB box) {
        return new SimpleBitStorage(Mth.ceillog2(top(box) - bottom(box) + 1), 256);
    }

    @Test void elevatedCopycatCanRequestChunkLightingOnFirstFrame() {
        var local = new AABB(-2, 3, -6, 4, 4, 8);
        assertEquals(0, top(local) - bottom(local));
        var failure = assertThrows(IllegalArgumentException.class, () -> heightmap(local));
        assertTrue(failure.getMessage().contains("0 is not in the specified inclusive range of 1 to 32"));
        var fixed = ShadowRenderBounds.forCreate(local);
        assertEquals(0, bottom(fixed));
        assertEquals(16, top(fixed));
        assertEquals(5, heightmap(fixed).getBits());
    }

    @Test void bothMarginsSurviveAcrossPositiveAndNegativeSectionBoundaries() {
        for (int y = -64; y <= 64; y++) {
            for (int height : new int[] {1, 2, 15, 16, 17, 33}) {
                var local = new AABB(-2, y, -6, 4, y + height, 8);
                var fixed = ShadowRenderBounds.forCreate(local);
                assertEquals(Math.floorDiv(y - 1, 16) * 16, bottom(fixed));
                assertEquals(Math.ceilDiv(y + height + 1, 16) * 16, top(fixed));
                assertEquals(fixed, ShadowRenderBounds.forCreate(fixed));
                assertEquals(local.minX, fixed.minX);
                assertEquals(local.minZ, fixed.minZ);
                assertEquals(local.maxX, fixed.maxX);
                assertEquals(local.maxZ, fixed.maxZ);
                assertTrue(fixed.minY <= local.minY && fixed.maxY >= local.maxY);
            }
        }
    }

    @Test void normalCarriageKeepsOriginalBounds() {
        var car = new AABB(-1, -2, -8, 2, 5, 9);
        assertSame(car, ShadowRenderBounds.forCreate(car));
    }
}
