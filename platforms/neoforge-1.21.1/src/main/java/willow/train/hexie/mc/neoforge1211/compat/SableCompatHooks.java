package willow.train.hexie.mc.neoforge1211.compat;

import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.render.RenderPose;

/**
 * Zero-dependency compatibility ports for Sable sublevels (physics plots / ships) and SimuRail.
 *
 * <p>Registered at runtime by the bundled {@code hexie_aeronautics} Jar-in-Jar compat mod when
 * Sable / Simulated / SimuRail are installed. Defaults to pure world-space no-ops so the main mod
 * remains strictly free of Sable, Simulated, SimuRail, and Create compile-time dependencies.
 */
public final class SableCompatHooks {
    private SableCompatHooks() {}

    /** A coordinate transform borrowed for one interaction or render pass between Sable storage space and world space. */
    public interface Frame {
        Vec3 toStorage(Vec3 world);
        Vec3 toWorld(Vec3 storage);
        default boolean contains(BlockPos pos) { return true; }
        /** Maps offsets from a block origin to world positions, including roll and scale. */
        default RenderPose poseAt(BlockPos origin) {
            return RenderPose.translated(origin.getX(), origin.getY(), origin.getZ());
        }
    }

    public static final Frame WORLD_FRAME = new Frame() {
        @Override public Vec3 toStorage(Vec3 world) { return world; }
        @Override public Vec3 toWorld(Vec3 storage) { return storage; }
    };

    /** Coordinate transform bridge implemented by {@code hexie_aeronautics} when Sable is installed. */
    public interface CoordinateProvider {
        boolean contains(Level level, BlockPos owner);
        boolean contains(Level level, Vec3 position);
        Frame logical(Level level, BlockPos owner);
        Frame render(Level level, BlockPos owner, float partialTick);
        Vec3 logicalWorld(Level level, Vec3 position);
        Vec3 renderEye(Entity viewer, float partialTick);
    }

    /** Stable storage origin and live pose of a loaded structure. */
    public interface ClientPlot {
        BlockPos origin();
        RenderPose worldPose(float partialTick);
        boolean removed();
    }

    public interface ClientPlotProvider {
        ClientPlot plotAt(Level level, int chunkX, int chunkZ);
        void forEachLoadedChunk(Level level, LongConsumer visitor);
        void collectIntersectingPlots(Level level, Vec3 worldFrom, Vec3 worldTo, double halo,
                                      float partialTick, Consumer<Frame> visitor);
    }

    private static final CoordinateProvider NOOP_COORDS = new CoordinateProvider() {
        @Override public boolean contains(Level level, BlockPos owner) { return false; }
        @Override public boolean contains(Level level, Vec3 position) { return false; }
        @Override public Frame logical(Level level, BlockPos owner) { return WORLD_FRAME; }
        @Override public Frame render(Level level, BlockPos owner, float partialTick) { return WORLD_FRAME; }
        @Override public Vec3 logicalWorld(Level level, Vec3 position) { return position; }
        @Override public Vec3 renderEye(Entity viewer, float partialTick) { return viewer.getEyePosition(partialTick); }
    };

    private static volatile CoordinateProvider coordinateProvider = NOOP_COORDS;
    private static volatile ClientPlotProvider clientPlotProvider = null;

    public static void setCoordinateProvider(CoordinateProvider provider) {
        coordinateProvider = provider != null ? provider : NOOP_COORDS;
    }

    public static void setClientPlotProvider(ClientPlotProvider provider) {
        clientPlotProvider = provider;
    }

    public static boolean hasClientPlotProvider() {
        return clientPlotProvider != null;
    }

    public static boolean contains(Level level, BlockPos owner) {
        return level != null && owner != null && coordinateProvider.contains(level, owner);
    }

    public static boolean contains(Level level, Vec3 position) {
        return level != null && position != null && coordinateProvider.contains(level, position);
    }

    public static Frame logical(Level level, BlockPos owner) {
        return level != null && owner != null ? coordinateProvider.logical(level, owner) : WORLD_FRAME;
    }

    public static Frame render(Level level, BlockPos owner, float partialTick) {
        return level != null && owner != null ? coordinateProvider.render(level, owner, partialTick) : WORLD_FRAME;
    }

    public static Vec3 logicalWorld(Level level, Vec3 position) {
        return level != null && position != null ? coordinateProvider.logicalWorld(level, position) : position;
    }

    public static Vec3 renderEye(Entity viewer, float partialTick) {
        return viewer != null ? coordinateProvider.renderEye(viewer, partialTick) : Vec3.ZERO;
    }

    /** Use the block's frame for local shape tests. Keep packet positions in storage space. */
    public static Vec3 logicalEye(Entity viewer, BlockPos owner) {
        return logical(viewer.level(), owner).toStorage(viewer.getEyePosition());
    }

    public static Direction horizontalFacing(Vec3 localView) {
        return Direction.fromYRot(Math.toDegrees(Math.atan2(-localView.x, localView.z)));
    }

    public static Direction logicalFacing(Entity placer, BlockPos owner) {
        Frame frame = logical(placer.level(), owner);
        if (frame == WORLD_FRAME) return placer.getDirection();
        Vec3 eye = placer.getEyePosition();
        return horizontalFacing(frame.toStorage(eye.add(placer.getLookAngle())).subtract(frame.toStorage(eye)));
    }

    /** Only block hits are returned in plot space. Entity hits are already world positions. */
    public static Vec3 renderHit(Level level, HitResult hit, float partialTick) {
        return hit instanceof BlockHitResult block
                ? render(level, block.getBlockPos(), partialTick).toWorld(hit.getLocation())
                : hit.getLocation();
    }

    public static double logicalDistanceSquared(Level level, Vec3 eye, BlockPos owner, Vec3 storageHit) {
        return logicalWorld(level, eye).distanceToSqr(logical(level, owner).toWorld(storageHit));
    }

    public static void collectIntersectingPlots(Level level, Vec3 worldFrom, Vec3 worldTo, double halo,
                                                float partialTick, Consumer<Frame> visitor) {
        var provider = clientPlotProvider;
        if (provider != null && level != null) {
            provider.collectIntersectingPlots(level, worldFrom, worldTo, halo, partialTick, visitor);
        }
    }

    public static ClientPlot clientPlotAt(Level level, int chunkX, int chunkZ) {
        ClientPlotProvider provider = clientPlotProvider;
        return provider == null || level == null ? null : provider.plotAt(level, chunkX, chunkZ);
    }

    /** Seed existing plots on join/resource reload. Subsequent changes come from chunk events. */
    public static void forEachLoadedPlotChunk(Level level, LongConsumer visitor) {
        ClientPlotProvider provider = clientPlotProvider;
        if (provider != null && level != null) provider.forEachLoadedChunk(level, visitor);
    }
}
