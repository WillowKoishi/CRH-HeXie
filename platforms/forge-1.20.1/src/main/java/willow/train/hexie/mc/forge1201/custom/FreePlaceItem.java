package willow.train.hexie.mc.forge1201.custom;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceSurfaceMath;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * Free Place BlockItem using `:core` {@link FreePlaceSurfaceMath} stepped-box patch solver
 * to align sub-block placement offsets cleanly against any target block surface.
 */
public class FreePlaceItem extends BlockItem {
    private final String fixedModelId;

    public FreePlaceItem(Block block, FreePlaceModel model, Properties properties) {
        super(block, properties);
        this.fixedModelId = model == null ? FreePlaceModel.HARD_SEAT.id() : model.id();
    }

    public String fixedModelId() {
        return fixedModelId;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos clicked = ctx.getClickedPos();
        Player player = ctx.getPlayer();
        if (level.getBlockEntity(clicked) instanceof FreePlaceBlockEntity && (player == null || !player.isShiftKeyDown())) {
            if (level.isClientSide) CustomClientHooks.openFreePlaceEditor(clicked);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        BlockPlaceContext placeCtx = new BlockPlaceContext(ctx);
        BlockPos targetPos = placeCtx.getClickedPos();
        InteractionResult res = super.useOn(ctx);
        if (res.consumesAction() && !level.isClientSide
                && level.getBlockEntity(targetPos) instanceof FreePlaceBlockEntity be) {
            Direction face = ctx.getClickedFace();
            float yaw = FreePlaceConfig.initialYawForPlacement(
                    ForgeLevelBlockSpace.toFace(face),
                    player == null ? willow.train.hexie.base.spatial.model.Face.SOUTH
                            : ForgeLevelBlockSpace.toFace(player.getDirection()));
            Vec3 off = computeSurfaceOffset(level, clicked, targetPos, face, ctx.getClickLocation(),
                    player != null && player.isShiftKeyDown());
            be.setConfig(new FreePlaceConfig(fixedModelId, yaw, 0f, 0f,
                    (float) off.x, (float) off.y, (float) off.z));
        }
        return res;
    }

    private static Vec3 computeSurfaceOffset(Level level, BlockPos clicked, BlockPos owner,
                                             Direction face, Vec3 hitLoc, boolean gridSnap) {
        BlockState state = level.getBlockState(clicked);
        VoxelShape shape = state.getShape(level, clicked);
        if (shape.isEmpty()) return Vec3.ZERO;
        List<willow.train.hexie.base.spatial.model.AABB> boxes = new ArrayList<>();
        for (AABB b : shape.toAabbs()) {
            boxes.add(new willow.train.hexie.base.spatial.model.AABB(
                    b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
        }
        AABB overall = shape.bounds();
        var overallCore = new willow.train.hexie.base.spatial.model.AABB(
                overall.minX, overall.minY, overall.minZ, overall.maxX, overall.maxY, overall.maxZ);
        FreePlaceSurfaceMath surf = FreePlaceSurfaceMath.find(
                boxes, overallCore,
                ForgeLevelBlockSpace.toCell(clicked),
                ForgeLevelBlockSpace.toFace(face),
                new Vec(hitLoc.x, hitLoc.y, hitLoc.z));
        if (surf == null) return Vec3.ZERO;
        Vec off = surf.offset(ForgeLevelBlockSpace.toCell(owner), gridSnap);
        return new Vec3(off.x(), off.y(), off.z());
    }
}
