package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.CarriageRuntimeEntity;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;

/** Keeps occupied carriage entities and boarding-history windows tracked across queued terrain chunks. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class MixinCarriagePassengerTracking {
    @Shadow @Final private Entity entity;

    @WrapOperation(method = "updatePlayer", at = @At(value = "INVOKE",
            target = "Ljava/util/Set;remove(Ljava/lang/Object;)Z"))
    private boolean hexie$retainVisibleBoardingHistory(Set<?> observers, Object connection,
            Operation<Boolean> original, @Local(argsOnly = true) ServerPlayer player,
            @Local(ordinal = 0) double range) {
        // A delayed client can still board a pose inside the retained history. Do not
        // queue an untrack between that visible contact and its authoritative acceptance.
        // This only retains an existing pairing; real entity removal uses its own path.
        if (entity instanceof CarriageRuntimeEntity car && observers.contains(connection) && entity.broadcastToPlayer(player)) {
            Optional<UUID> cidOpt = car.carriageId();
            if (cidOpt.isPresent() && ServerCarriagePlayerManager.retainTrackingForBoarding(
                    player, cidOpt.get(), car.level().dimension().location().toString(), range)) {
                return false;
            }
        }
        if (entity instanceof HexieSeatEntity seat && observers.contains(connection) && entity.broadcastToPlayer(player)) {
            Optional<UUID> cidOpt = seat.attachedCarriageId();
            if (cidOpt.isPresent() && (seat.hasPassenger(player)
                    || ServerCarriagePlayerManager.attachedCarriageId(player.getUUID()).filter(cidOpt.get()::equals).isPresent())) {
                return false;
            }
        }
        return original.call(observers, connection);
    }

    @WrapOperation(method = "updatePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ChunkMap;isChunkTracked(Lnet/minecraft/server/level/ServerPlayer;II)Z"))
    private boolean hexie$trackOccupiedCarriage(ChunkMap map, ServerPlayer player, int x, int z,
            Operation<Boolean> original) {
        if (original.call(map, player, x, z)) return true;
        // The player still needs the carriage floor/seat while its terrain chunk is queued for delivery.
        if (entity instanceof CarriageRuntimeEntity car) {
            Optional<UUID> cidOpt = car.carriageId();
            return cidOpt.isPresent()
                    && ServerCarriagePlayerManager.attachedCarriageId(player.getUUID()).filter(cidOpt.get()::equals).isPresent();
        }
        if (entity instanceof HexieSeatEntity seat) {
            if (seat.hasPassenger(player)) return true;
            Optional<UUID> cidOpt = seat.attachedCarriageId();
            return cidOpt.isPresent()
                    && ServerCarriagePlayerManager.attachedCarriageId(player.getUUID()).filter(cidOpt.get()::equals).isPresent();
        }
        return false;
    }
}
