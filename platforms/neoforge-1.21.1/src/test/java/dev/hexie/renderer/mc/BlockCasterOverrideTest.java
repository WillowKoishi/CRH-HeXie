package dev.hexie.renderer.mc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockCasterOverrideTest {
    @Test void updatesAreVisibleOnTheNextBlock() {
        String one = "test:caster1", two = "test:caster2";
        Object state = new Object();
        try {
            ClientRenderState.registerBlockCasterOverride(one, (l, x, y, z, s) -> s == state && x == 1);
            ClientRenderState.registerBlockCasterOverride(two, (l, x, y, z, s) -> s == state && x == 2);
            assertTrue(ClientRenderState.skipVoxelBox(null, 1, 0, 0, state));
            assertTrue(ClientRenderState.skipVoxelBox(null, 2, 0, 0, state));
            ClientRenderState.registerBlockCasterOverride(one, (l, x, y, z, s) -> false);
            assertFalse(ClientRenderState.skipVoxelBox(null, 1, 0, 0, state));
            assertTrue(ClientRenderState.skipVoxelBox(null, 2, 0, 0, state));
            ClientRenderState.registerBlockCasterOverride(two, null);
            assertFalse(ClientRenderState.skipVoxelBox(null, 2, 0, 0, state));
        } finally {
            ClientRenderState.registerBlockCasterOverride(one, null);
            ClientRenderState.registerBlockCasterOverride(two, null);
        }
    }
}
