package willow.train.hexie.compat.aeronautics.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import willow.train.hexie.compat.aeronautics.HexieAeronauticsMod;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.Frame;

/**
 * Dist-safe common Sable compatibility bootstrap (ZERO client-only class references).
 * Client-side plot rendering and interpolated render poses are installed separately by
 * {@link SableClientCompatBootstrap}.
 */
public final class SableCompatBootstrap {
    private SableCompatBootstrap() {}

    public static void init(IEventBus modBus, boolean isClient) {
        if (isClient) {
            SableClientCompatBootstrap.init(modBus);
            return;
        }
        modBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> {
            SableCompatHooks.setCoordinateProvider(new ServerProvider());
            HexieAeronauticsMod.LOGGER.info("Installed Sable server coordinate compatibility bridge.");
        }));
    }

    static Frame frameOf(Pose3dc current) {
        final Pose3d pose = new Pose3d(current);
        return new Frame() {
            @Override public Vec3 toStorage(Vec3 world) { return pose.transformPositionInverse(world); }
            @Override public Vec3 toWorld(Vec3 storage) { return pose.transformPosition(storage); }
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

        @Override
        public void collectIntersectingPlots(Level level, Vec3 worldFrom, Vec3 worldTo, double halo,
                                             float partialTick, BiConsumer<Frame, BlockPos[]> visitor) {
            // Client-only ray picking; no-op on dedicated server.
        }
    }
}
