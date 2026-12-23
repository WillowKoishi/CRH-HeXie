package willow.train.hexie.compat.aeronautics.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.ClientPlot;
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
            var provider = new ClientProvider();
            SableCompatHooks.setCoordinateProvider(provider);
            SableCompatHooks.setClientPlotProvider(provider);
            HexieAeronauticsMod.LOGGER.info("Installed Sable client coordinate & sublevel plot rendering bridge.");
        }));
    }

    private record Plot(ClientSubLevel sub, BlockPos origin) implements ClientPlot {
        @Override public boolean removed() { return sub.isRemoved(); }

        @Override
        public RenderPose worldPose(float partialTick) {
            return SableCompatBootstrap.poseAt(sub.renderPose(partialTick), origin);
        }
    }

    private static final class ClientProvider extends SableCompatBootstrap.ServerProvider
            implements SableCompatHooks.ClientPlotProvider {
        @Override
        public ClientPlot plotAt(Level level, int chunkX, int chunkZ) {
            var container = SubLevelContainer.getContainer(level);
            var plot = container == null ? null : container.getPlot(chunkX, chunkZ);
            if (plot == null || !(plot.getSubLevel() instanceof ClientSubLevel sub) || sub.isRemoved()) return null;
            // A plot's centre stays fixed in storage even if its bounding box grows or shrinks.
            return new Plot(sub, plot.getCenterBlock());
        }

        @Override
        public void forEachLoadedChunk(Level level, LongConsumer visitor) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null) return;
            for (var sub : container.getAllSubLevels()) {
                if (sub.isRemoved()) continue;
                for (var holder : sub.getPlot().getLoadedChunks()) {
                    visitor.accept(holder.getChunk().getPos().toLong());
                }
            }
        }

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
                                             float partialTick, Consumer<Frame> visitor) {
            var bounds = new BoundingBox3d(new AABB(worldFrom, worldTo).inflate(halo));
            for (SubLevel plot : Sable.HELPER.getAllIntersecting(level, bounds)) {
                if (!(plot instanceof ClientSubLevel clientPlot) || clientPlot.isRemoved()) continue;
                visitor.accept(SableCompatBootstrap.frameOf(clientPlot.renderPose(partialTick),
                        clientPlot.getPlot().getBoundingBox()));
            }
        }
    }
}
