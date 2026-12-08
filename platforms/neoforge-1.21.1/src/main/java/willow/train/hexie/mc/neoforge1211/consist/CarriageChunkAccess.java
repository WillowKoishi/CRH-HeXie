package willow.train.hexie.mc.neoforge1211.consist;

import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;

/** Terrain reads made while following a carriage may inspect loaded chunks, but never wait for one. */
public final class CarriageChunkAccess {
    private static final ThreadLocal<Level> READING = new ThreadLocal<>();
    private static volatile Consumer<Vec> clientDisplacementHook;

    private CarriageChunkAccess() {}

    public static void setClientDisplacementHook(Consumer<Vec> hook) {
        clientDisplacementHook = hook;
    }

    public static boolean independent(Entity entity) {
        if (entity == null) return false;
        if (entity instanceof CarriageRuntimeEntity) return true;
        if (entity instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent()) return true;
        if (entity instanceof ServerPlayer player) {
            return ServerCarriagePlayerManager.isAttached(player.getUUID())
                    || (player.getVehicle() instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent());
        }
        if (entity instanceof Player player && player.level() != null && !player.level().isClientSide) {
            return ServerCarriagePlayerManager.isAttached(player.getUUID())
                    || (player.getVehicle() instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent());
        }
        return false;
    }

    public static Level enter(Entity entity) {
        Level previous = READING.get();
        if (entity != null && entity.level() != null && !entity.level().isClientSide && independent(entity)) {
            READING.set(entity.level());
        }
        return previous;
    }

    public static void exit(Level previous) {
        if (previous == null) READING.remove();
        else READING.set(previous);
    }

    public static boolean reading(Level level) {
        return level != null && READING.get() == level;
    }

    /**
     * Dedicated-server-safe client local-player displacement relay: avoids loading any client-only
     * class from common {@code MixinCarriagePlayerPosition} while still routing client displacements
     * to {@code ClientCarriageCarryEngine#onLocalWorldDisplacement}.
     */
    public static void recordClientLocalDisplacement(Player player, Vec3 delta) {
        if (player == null || delta == null || player.level() == null
                || !player.level().isClientSide || !player.isLocalPlayer()) {
            return;
        }
        if (delta.x == 0.0 && delta.y == 0.0 && delta.z == 0.0) return;
        Consumer<Vec> hook = clientDisplacementHook;
        Vec vec = new Vec(delta.x, delta.y, delta.z);
        if (hook != null) {
            hook.accept(vec);
        } else if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientBridge.onLocalDisplacement(vec);
        }
    }

    private static final class ClientBridge {
        private static void onLocalDisplacement(Vec delta) {
            ClientCarriagePhysicsController.engine().onLocalWorldDisplacement(delta);
        }
    }
}
