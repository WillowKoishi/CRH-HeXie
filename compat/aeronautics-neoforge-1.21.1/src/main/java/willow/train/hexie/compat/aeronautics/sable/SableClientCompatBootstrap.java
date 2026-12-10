package willow.train.hexie.compat.aeronautics.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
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
 * Client-only Sable bootstrap (never loaded on {@code DEDICATED_SERVER}).
 * Installs interpolated render-pose coordinate transforms, plot ray picking, and HeXie plot rendering.
 */
final class SableClientCompatBootstrap {
    private SableClientCompatBootstrap() {}

    static void init(IEventBus modBus) {
        modBus.addListener((FMLClientSetupEvent event) -> event.enqueueWork(() -> {
            SableCompatHooks.setCoordinateProvider(new ClientProvider());
            SableCompatHooks.setClientPlotProvider(SableClientCompatBootstrap::collectClientPlots);
            HexieAeronauticsMod.LOGGER.info("Installed Sable client coordinate & sublevel plot rendering bridge.");
        }));
    }

    private static void collectClientPlots(Level level, float partialTick, List<ClientPlotSnapshot> out) {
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

    private static final class ClientProvider extends SableCompatBootstrap.ServerProvider {
        @Override
        public Frame render(Level level, BlockPos owner, float partialTick) {
            SubLevel sub = Sable.HELPER.getContaining(level, owner);
            if (sub == null) return SableCompatHooks.WORLD_FRAME;
            Pose3dc pose = sub instanceof ClientSubLevelAccess clientSub
                    ? clientSub.renderPose(partialTick)
                    : sub.logicalPose();
            return SableCompatBootstrap.frameOf(pose);
        }

        @Override
        public void collectIntersectingPlots(Level level, Vec3 worldFrom, Vec3 worldTo, double halo,
                                             float partialTick, BiConsumer<Frame, BlockPos[]> visitor) {
            var bounds = new BoundingBox3d(new AABB(worldFrom, worldTo).inflate(halo));
            for (SubLevel plot : Sable.HELPER.getAllIntersecting(level, bounds)) {
                if (!(plot instanceof ClientSubLevel clientPlot) || clientPlot.isRemoved()) continue;
                var bb = clientPlot.getPlot() != null ? clientPlot.getPlot().getBoundingBox() : null;
                BlockPos[] plotBounds = bb == null ? null : new BlockPos[] {
                        new BlockPos(bb.minX(), bb.minY(), bb.minZ()),
                        new BlockPos(bb.maxX(), bb.maxY(), bb.maxZ())
                };
                visitor.accept(SableCompatBootstrap.frameOf(clientPlot.renderPose(partialTick)), plotBounds);
            }
        }
    }
}
