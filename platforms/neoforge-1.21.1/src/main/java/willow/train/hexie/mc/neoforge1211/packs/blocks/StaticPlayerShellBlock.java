package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import willow.train.hexie.base.collision.ConvexShape;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog.HeadShellKind;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Pure-V3 contract for the exact 6 static world head/end-face blocks exposing oversized player
 * collision shells (verbatim to {@code PlayerCollisionShell} in {@code H:\hexie}):
 * {@link HeadShellKind#CRH2A_HEAD}, {@link HeadShellKind#CRH2A_ENDFACE},
 * {@link HeadShellKind#CRH1A_HEAD}, {@link HeadShellKind#CRH1A_ENDFACE},
 * {@link HeadShellKind#SS7D_HEAD}, and {@link HeadShellKind#CARRIAGE25G_ENDFACE}.
 *
 * <p>Consumed strictly by pure-client SAT collision ({@code StaticHeadShellCollisionHook}) and
 * bounding queries with ZERO server collision hooks and ZERO Minecraft collision mixins.
 */
public interface StaticPlayerShellBlock {
    /** Identifies the authored {@link HeadShellKind} backing this block's static player shell. */
    HeadShellKind headShellKind();

    /** Horizontal facing of the shell block, defaulting to {@code HORIZONTAL_FACING} or {@link Direction#NORTH}. */
    default Direction shellFacing(BlockState state) {
        if (state != null && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            if (facing.getAxis().isHorizontal()) {
                return facing;
            }
        }
        return Direction.NORTH;
    }

    /** Whether an end-face door leaf is open (relevant only for {@link HeadShellKind#CARRIAGE25G_ENDFACE}). */
    default boolean isShellDoorOpen(BlockState state) {
        return false;
    }

    /** Whether the AC roof unit is mounted (relevant only for {@link HeadShellKind#CARRIAGE25G_ENDFACE}). */
    default boolean isShellAirConditioned(BlockState state) {
        return true;
    }

    /** Block-local Minecraft {@link AABB} shell boxes (1:1 to {@code PlayerCollisionShell.playerCollisionBoxes}). */
    default List<AABB> playerCollisionBoxes(BlockState state) {
        return PackHeadCollisionGeometry.playerShellBoxes(
                headShellKind(),
                shellFacing(state),
                isShellDoorOpen(state),
                isShellAirConditioned(state));
    }

    /**
     * Pre-baked immutable pure-Java {@link ConvexShape} list in block-local coordinates
     * (zero per-tick allocation) for pure-client SAT collision ({@code StaticHeadShellCollisionHook}).
     */
    default List<ConvexShape> playerCollisionConvexShapes(BlockState state) {
        Face face = NeoForgeLevelBlockSpace.toFace(shellFacing(state));
        return PackHeadGeometryCatalog.playerShellConvexShapes(
                headShellKind(),
                face,
                isShellDoorOpen(state),
                isShellAirConditioned(state));
    }

    /** Block-local Minecraft render bounding box for this head or end-face shell. */
    default AABB modelRenderBounds(BlockState state) {
        return PackHeadCollisionGeometry.headRenderBounds(headShellKind(), shellFacing(state));
    }
}
