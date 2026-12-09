package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.CarriageRuntimeEntity;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;

/** Supplement occupied carriers, carriage seats, and their players when terrain excludes them from the ordinary pass. */
@Mixin(ServerLevel.class)
public abstract class MixinOccupiedCarriageServerTick {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/entity/EntityTickList;forEach(Ljava/util/function/Consumer;)V"))
    private void hexie$tickOccupied(EntityTickList entities, Consumer<Entity> tick, Operation<Void> original) {
        ServerLevel level = (ServerLevel) (Object) this;
        Set<UUID> occupiedCarIds = null;
        Map<HexieSeatEntity, Integer> seats = null;
        Map<ServerPlayer, Integer> players = null;
        for (ServerPlayer player : level.players()) {
            Optional<UUID> attachedId = ServerCarriagePlayerManager.attachedCarriageId(player.getUUID());
            HexieSeatEntity mountedSeat = (player.getVehicle() instanceof HexieSeatEntity seat
                    && seat.attachedCarriageId().isPresent()) ? seat : null;
            if (attachedId.isEmpty() && mountedSeat == null) continue;
            if (occupiedCarIds == null) {
                occupiedCarIds = new HashSet<>();
                players = new LinkedHashMap<>();
            }
            if (attachedId.isPresent()) {
                occupiedCarIds.add(attachedId.get());
            }
            if (mountedSeat != null) {
                Optional<UUID> seatCarId = mountedSeat.attachedCarriageId();
                if (seatCarId.isPresent()) {
                    occupiedCarIds.add(seatCarId.get());
                }
                if (seats == null) seats = new LinkedHashMap<>();
                seats.put(mountedSeat, mountedSeat.tickCount);
            }
            players.put(player, player.tickCount);
        }
        if (occupiedCarIds == null) {
            original.call(entities, tick);
            return;
        }
        Map<CarriageRuntimeEntity, Integer> cars = new LinkedHashMap<>(occupiedCarIds.size() * 2);
        for (UUID cid : occupiedCarIds) {
            CarriageRuntimeEntity car = NeoForgeConsistRuntimeBridge.runtimeEntityForCarriage(cid);
            if (car != null && !car.isRemoved() && car.level() == level) {
                cars.put(car, car.tickCount);
            }
        }
        original.call(entities, tick);
        for (Map.Entry<CarriageRuntimeEntity, Integer> entry : cars.entrySet()) {
            CarriageRuntimeEntity car = entry.getKey();
            int age = entry.getValue();
            Optional<UUID> cidOpt = car.carriageId();
            if (!car.isRemoved() && !car.isPassenger() && car.tickCount == age
                    && cidOpt.isPresent() && ServerCarriagePlayerManager.hasSupportedPlayers(cidOpt.get())
                    && !level.tickRateManager().isEntityFrozen(car)) {
                level.guardEntityTick(level::tickNonPassenger, car);
            }
        }
        if (seats != null) {
            for (Map.Entry<HexieSeatEntity, Integer> entry : seats.entrySet()) {
                HexieSeatEntity seat = entry.getKey();
                int age = entry.getValue();
                if (!seat.isRemoved() && !seat.isPassenger() && seat.tickCount == age
                        && seat.isVehicle() && seat.attachedCarriageId().isPresent()
                        && !level.tickRateManager().isEntityFrozen(seat)) {
                    level.guardEntityTick(level::tickNonPassenger, seat);
                }
            }
        }
        for (Map.Entry<ServerPlayer, Integer> entry : players.entrySet()) {
            ServerPlayer player = entry.getKey();
            int age = entry.getValue();
            if (!player.isRemoved() && !player.isPassenger() && player.tickCount == age
                    && ServerCarriagePlayerManager.isAttached(player.getUUID())
                    && !level.tickRateManager().isEntityFrozen(player)) {
                level.guardEntityTick(level::tickNonPassenger, player);
            }
        }
    }
}
