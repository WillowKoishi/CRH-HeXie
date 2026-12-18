package willow.train.hexie.mc.neoforge1211.compat;

import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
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

    /** A snapshot coordinate transform between Sable storage space and world space. */
    public interface Frame {
        Vec3 toStorage(Vec3 world);
        Vec3 toWorld(Vec3 storage);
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
        /** Visits every client plot whose global bounds intersect the inflated world-space ray. */
        void collectIntersectingPlots(Level level, Vec3 worldFrom, Vec3 worldTo, double halo, float partialTick,
                                      BiConsumer<Frame, BlockPos[]> visitor);
    }

    /** Snapshot of one active client-side Sable storage plot and its interpolated world pose. */
    public record ClientPlotSnapshot(
            long stableId,
            int originX, int originY, int originZ,
            int minChunkX, int maxChunkX,
            int minChunkZ, int maxChunkZ,
            int minX, int maxX,
            int minY, int maxY,
            int minZ, int maxZ,
            RenderPose worldPoseAtOrigin
    ) {
        public boolean contains(BlockPos pos) {
            return pos.getX() >= minX && pos.getX() <= maxX
                    && pos.getY() >= minY && pos.getY() <= maxY
                    && pos.getZ() >= minZ && pos.getZ() <= maxZ;
        }
    }

    /** Client plot enumeration bridge so {@code NeoForgeWorldRenderBridge} renders HeXie blocks on Sable ships. */
    @FunctionalInterface
    public interface ClientPlotProvider {
        void collectActivePlots(Level level, float partialTick, List<ClientPlotSnapshot> out);
    }

    private static final CoordinateProvider NOOP_COORDS = new CoordinateProvider() {
        @Override public boolean contains(Level level, BlockPos owner) { return false; }
        @Override public boolean contains(Level level, Vec3 position) { return false; }
        @Override public Frame logical(Level level, BlockPos owner) { return WORLD_FRAME; }
        @Override public Frame render(Level level, BlockPos owner, float partialTick) { return WORLD_FRAME; }
        @Override public Vec3 logicalWorld(Level level, Vec3 position) { return position; }
        @Override public Vec3 renderEye(Entity viewer, float partialTick) { return viewer.getEyePosition(partialTick); }
        @Override public void collectIntersectingPlots(Level level, Vec3 worldFrom, Vec3 worldTo, double halo,
                                                       float partialTick, BiConsumer<Frame, BlockPos[]> visitor) {}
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

    public static double logicalDistanceSquared(Level level, Vec3 eye, BlockPos owner, Vec3 storageHit) {
        return logicalWorld(level, eye).distanceToSqr(logical(level, owner).toWorld(storageHit));
    }

    public static void collectIntersectingPlots(Level level, Vec3 worldFrom, Vec3 worldTo, double halo,
                                                float partialTick, BiConsumer<Frame, BlockPos[]> visitor) {
        if (level != null && visitor != null) {
            coordinateProvider.collectIntersectingPlots(level, worldFrom, worldTo, halo, partialTick, visitor);
        }
    }

    public static void collectActiveClientPlots(Level level, float partialTick, List<ClientPlotSnapshot> out) {
        ClientPlotProvider provider = clientPlotProvider;
        if (provider != null && level != null && out != null) {
            provider.collectActivePlots(level, partialTick, out);
        }
    }
}
