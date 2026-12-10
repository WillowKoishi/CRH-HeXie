package willow.train.hexie.compat.aeronautics.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.ClientPlotSnapshot;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.Frame;
import willow.train.hexie.render.RenderPose;

/**
 * Installs Sable sublevel coordinate transforms and client plot enumeration into {@link SableCompatHooks}.
 * Loaded strictly after {@code ModList.get().isLoaded("sable")} succeeds.
 */
public final class SableCompatBootstrap {
    private SableCompatBootstrap() {}

    public static void init(IEventBus modBus, boolean isClient) {
        modBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> {
            SableCompatHooks.setCoordinateProvider(new Provider());
            HexieAeronauticsMod.LOGGER.info("Installed Sable coordinate compatibility bridge.");
        }));
        if (isClient) {
            modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
                SableCompatHooks.setClientPlotProvider(SableCompatBootstrap::collectClientPlots);
                HexieAeronauticsMod.LOGGER.info("Installed Sable sublevel plot rendering bridge for HeXie blocks.");
            }));
        }
    }

    private static void collectClientPlots(ClientLevel level, float partialTick, List<ClientPlotSnapshot> out) {
        var container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        for (SubLevel sub : container.getAllSubLevels()) {
            if (sub == null || sub.isRemoved()) continue;
            var plot = sub.getPlot();
            if (plot == null) continue;
            var bb = plot.getBoundingBox();
            if (bb == null) continue;
            int minX = bb.minX(), maxX = bb.maxX();
            int minY = bb.minY(), maxY = bb.maxY();
            int minZ = bb.minZ(), maxZ = bb.maxZ();
            if (minX > maxX || minY > maxY || minZ > maxZ) continue;

            Pose3dc pose = sub instanceof ClientSubLevel clientSub ? clientSub.renderPose(partialTick) : sub.logicalPose();
            Vector3d worldOrigin = pose.transformPosition(new Vector3d(minX, minY, minZ));
            Quaterniondc q = pose.orientation();
            Vector3dc sc = pose.scale();
            RenderPose rp = RenderPose.scaled(
                    new Vec(worldOrigin.x, worldOrigin.y, worldOrigin.z),
                    new Quat(q.x(), q.y(), q.z(), q.w()),
                    new Vec(sc.x(), sc.y(), sc.z()));
            UUID uid = sub.getUniqueId();
            long stableId = uid != null
                    ? (uid.getMostSignificantBits() ^ Long.rotateLeft(uid.getLeastSignificantBits(), 17))
                    : System.identityHashCode(sub);
            out.add(new ClientPlotSnapshot(
                    stableId, minX, minY, minZ,
                    minX >> 4, maxX >> 4,
                    minZ >> 4, maxZ >> 4,
                    minX, maxX, minY, maxY, minZ, maxZ,
                    rp));
        }
    }

    private static Frame frameOf(Pose3dc current) {
        final Pose3d pose = new Pose3d(current);
        return new Frame() {
            @Override public Vec3 toStorage(Vec3 world) { return pose.transformPositionInverse(world); }
            @Override public Vec3 toWorld(Vec3 storage) { return pose.transformPosition(storage); }
        };
    }

    private static final class Provider implements SableCompatHooks.CoordinateProvider {
        @Override
        public boolean contains(Level level, BlockPos owner) {
            return Sable.HELPER.getContaining(level, owner) != null;
        }

        @Override
        public boolean contains(Level level, Vec3 position) {
            return Sable.HELPER.getContaining(level, position) != null;
        }

        @Override
        public Frame logical(Level level, BlockPos owner) {
            SubLevel sub = Sable.HELPER.getContaining(level, owner);
            return sub == null ? SableCompatHooks.WORLD_FRAME : frameOf(sub.logicalPose());
        }

        @Override
        public Frame render(Level level, BlockPos owner, float partialTick) {
            SubLevel sub = Sable.HELPER.getContaining(level, owner);
            if (sub == null) return SableCompatHooks.WORLD_FRAME;
            Pose3dc pose = sub instanceof ClientSubLevelAccess clientSub
                    ? clientSub.renderPose(partialTick)
                    : sub.logicalPose();
            return frameOf(pose);
        }

        @Override
        public Vec3 logicalWorld(Level level, Vec3 position) {
            SubLevel sub = Sable.HELPER.getContaining(level, position);
            return sub == null ? position : sub.logicalPose().transformPosition(position);
        }

        @Override
        public Vec3 renderEye(Entity viewer, float partialTick) {
            return Sable.HELPER.getEyePositionInterpolated(viewer, partialTick);
        }

        @Override
        public void collectIntersectingPlots(ClientLevel level, Vec3 worldFrom, Vec3 worldTo, double halo,
                                             float partialTick, BiConsumer<Frame, BlockPos[]> visitor) {
            var bounds = new BoundingBox3d(new AABB(worldFrom, worldTo).inflate(halo));
            for (SubLevel plot : Sable.HELPER.getAllIntersecting(level, bounds)) {
                if (!(plot instanceof ClientSubLevel clientPlot) || clientPlot.isRemoved()) continue;
                var bb = clientPlot.getPlot() != null ? clientPlot.getPlot().getBoundingBox() : null;
                BlockPos[] plotBounds = bb == null ? null : new BlockPos[] {
                        new BlockPos(bb.minX(), bb.minY(), bb.minZ()),
                        new BlockPos(bb.maxX(), bb.maxY(), bb.maxZ())
                };
                visitor.accept(frameOf(clientPlot.renderPose(partialTick)), plotBounds);
            }
        }
    }
}
