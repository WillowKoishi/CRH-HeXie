package willow.train.hexie.compat.create.blocks;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.trains.track.BezierTrackPointLocation;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackMaterial;
import com.simibubi.create.content.trains.track.TrackTargetingBehaviour;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import dev.engine_room.flywheel.lib.transform.Affine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.compat.create.client.TrackOverlay;
import willow.train.hexie.compat.create.track.TrackRailSurface;

/** HeXie standard-gauge Create track block with elevated rail surface and paintable ballast support. */
public class StandardTrackBlock extends TrackBlock {
    public StandardTrackBlock(BlockBehaviour.Properties properties, TrackMaterial material) {
        super(properties, material);
    }

    @Override
    public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                           Player player, InteractionHand hand, BlockHitResult hit) {
        return TrackBallast.apply(stack, state, level, pos, player)
                ? ItemInteractionResult.sidedSuccess(level.isClientSide)
                : super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override
    public <Self extends Affine<Self>> PartialModel prepareTrackOverlay(
            Affine<Self> transform, BlockGetter world, BlockPos pos, BlockState state,
            BezierTrackPointLocation curvePoint, Direction.AxisDirection direction,
            TrackTargetingBehaviour.RenderedTrackOverlayType type) {
        var track = world.getBlockEntity(pos) instanceof TrackBlockEntity entity ? entity : null;
        if (curvePoint != null) {
            var curve = track == null ? null : track.getConnections().get(curvePoint.curveTarget());
            if (curve != null && CreateTrackRegistries.supports(curve.getMaterial())) {
                return TrackOverlay.curve(transform, pos, curve, curvePoint.segment(), direction, type);
            }
            return super.prepareTrackOverlay(transform, world, pos, state, curvePoint, direction, type);
        }
        Vec3 axis = state.getValue(SHAPE).getAxes().getFirst();
        double height = TrackRailSurface.surfaceHeight(getMaterial());
        if (track != null && track.isTilted()) {
            TrackOverlay.tilt(transform, axis, track.tilt.smoothingAngle.orElseThrow());
            return TrackOverlay.marker(transform, new Vec3(0.5, height, 0.5), axis,
                    getUpNormal(world, pos, state), direction, type);
        }
        if (axis.y != 0) {
            // Ascending models rise one block and use vertical cuts at both ends.
            return TrackOverlay.marker(transform, new Vec3(0.5, 0.5 + height, 0.5), axis,
                    getUpNormal(world, pos, state), direction, type);
        }
        transform.translate(0, height - TrackOverlay.MARKER_TOP, 0);
        return super.prepareTrackOverlay(transform, world, pos, state, null, direction, type);
    }

    @Override
    public PartialModel prepareAssemblyOverlay(BlockGetter world, BlockPos pos, BlockState state,
                                               Direction direction, PoseStack pose) {
        pose.translate(0, TrackOverlay.lift(getMaterial(), TrackOverlay.ASSEMBLY_TOP), 0);
        return super.prepareAssemblyOverlay(world, pos, state, direction, pose);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return super.getShape(state, world, pos, context).move(0, heightIncrease(getMaterial()), 0);
    }

    @Override
    public VoxelShape getInteractionShape(BlockState state, BlockGetter world, BlockPos pos) {
        return super.getInteractionShape(state, world, pos).move(0, heightIncrease(getMaterial()), 0);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return super.getCollisionShape(state, world, pos, context).move(0, heightIncrease(getMaterial()), 0);
    }

    public static double heightIncrease(TrackMaterial material) {
        return CreateTrackRegistries.supports(material)
                ? CreateTrackRegistries.heightIncrease(material)
                : CreateTrackRegistries.RAIL_HEIGHT_INCREASE;
    }
}
