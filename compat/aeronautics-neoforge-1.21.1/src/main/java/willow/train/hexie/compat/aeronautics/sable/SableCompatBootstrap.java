package willow.train.hexie.compat.aeronautics.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import org.joml.Vector3d;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.Frame;
import willow.train.hexie.render.RenderPose;

/**
 * Dist-safe common Sable compatibility bootstrap (ZERO client-only class references).
 * Client-side plot rendering and interpolated render poses are installed separately by
 * {@link SableClientCompatBootstrap}.
 */
public final class SableCompatBootstrap {
    private SableCompatBootstrap() {}

    public static void init(IEventBus modBus, boolean isClient) {
        if (ModList.get().isLoaded("drivebywire")) {
            modBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(SableWireConsoleBridge::register));
        }
        if (isClient) {
            SableClientCompatBootstrap.init(modBus);
            return;
        }
        modBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> {
            SableCompatHooks.setCoordinateProvider(new ServerProvider());
            HexieAeronauticsMod.LOGGER.info("Installed Sable server coordinate compatibility bridge.");
        }));
    }

    static RenderPose poseAt(Pose3dc pose, BlockPos origin) {
        Vector3d p = pose.transformPosition(new Vector3d(origin.getX(), origin.getY(), origin.getZ()));
        var q = pose.orientation();
        var scale = pose.scale();
        return RenderPose.scaled(new Vec(p.x, p.y, p.z), new Quat(q.x(), q.y(), q.z(), q.w()),
                new Vec(scale.x(), scale.y(), scale.z()));
    }

    // Frames are borrowed for one interaction or render pass, never retained by the host.
    static Frame frameOf(Pose3dc pose) {
        return frameOf(pose, null);
    }

    static Frame frameOf(Pose3dc pose, BoundingBox3ic bounds) {
        return new Frame() {
            @Override public boolean contains(BlockPos pos) {
                return bounds == null || bounds.contains(pos.getX(), pos.getY(), pos.getZ());
            }
            @Override public Vec3 toStorage(Vec3 world) { return pose.transformPositionInverse(world); }
            @Override public Vec3 toWorld(Vec3 storage) { return pose.transformPosition(storage); }
            @Override public RenderPose poseAt(BlockPos origin) { return SableCompatBootstrap.poseAt(pose, origin); }
        };
    }

    static class ServerProvider implements SableCompatHooks.CoordinateProvider {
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
            return logical(level, owner);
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
    }
}
