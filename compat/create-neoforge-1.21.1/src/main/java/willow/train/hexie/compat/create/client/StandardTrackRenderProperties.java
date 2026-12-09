package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.trains.track.TrackBlock;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;

/** Uses Create's full-width destruction effects and elevates hit particles to HeXie's rail height. */
public final class StandardTrackRenderProperties extends TrackBlock.RenderProperties {
    @Override
    public boolean addHitEffects(BlockState state, Level level, HitResult target, ParticleEngine particles) {
        if (level instanceof ClientLevel client && target instanceof BlockHitResult hit
                && state.getRenderShape() != RenderShape.INVISIBLE
                && state.shouldSpawnTerrainParticles()) {
            BlockPos pos = hit.getBlockPos();
            double verticalOffset = state.getBlock() instanceof TrackBlock track
                    && CreateTrackRegistries.supports(track.getMaterial())
                    ? CreateTrackRegistries.surfaceHeight(track.getMaterial())
                            - CreateTrackRegistries.STANDARD_SURFACE_HEIGHT
                    : 0;
            spawnHitParticle(state.getShape(client, pos), hit, verticalOffset, (x, y, z) ->
                    particles.add(new TerrainParticle(client, x, y, z, 0, 0, 0, state, pos)
                            .updateSprite(state, pos).setPower(0.2F).scale(0.6F)));
        }
        return true;
    }

    private static void spawnHitParticle(VoxelShape outline, BlockHitResult hit, double verticalOffset,
                                         PointConsumer output) {
        VoxelShape shape = Shapes.join(outline, Shapes.block().move(0, verticalOffset, 0), BooleanOp.AND);
        if (shape.isEmpty()) {
            return;
        }
        AABB box = shape.bounds();
        BlockPos pos = hit.getBlockPos();
        double x = inside(hit.getLocation().x - pos.getX(), box.minX, box.maxX);
        double y = inside(hit.getLocation().y - pos.getY(), box.minY, box.maxY);
        double z = inside(hit.getLocation().z - pos.getZ(), box.minZ, box.maxZ);
        Direction face = hit.getDirection();
        switch (face) {
            case DOWN -> y = box.minY - 0.1;
            case UP -> y = box.maxY + 0.1;
            case NORTH -> z = box.minZ - 0.1;
            case SOUTH -> z = box.maxZ + 0.1;
            case WEST -> x = box.minX - 0.1;
            case EAST -> x = box.maxX + 0.1;
        }
        output.accept(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
    }

    private static double inside(double value, double min, double max) {
        double margin = Math.min(0.1, (max - min) / 2);
        return Mth.clamp(value, min + margin, max - margin);
    }

    @FunctionalInterface
    private interface PointConsumer {
        void accept(double x, double y, double z);
    }
}
