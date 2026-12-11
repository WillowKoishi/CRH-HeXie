package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongAVLTreeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Direct accessor/invoker onto MTR 4.1 {@link Rail} endpoints and color-block reservation tables,
 * enabling zero-reflection bidirectional occupancy and signal state inspection on the TSC thread.
 */
@Mixin(value = Rail.class, remap = false)
public interface RailSignalAccessor {
    @Invoker("getPosition1")
    Position hexie$getPosition1();

    @Invoker("getPosition2")
    Position hexie$getPosition2();

    @Accessor("preBlockedVehicleIds")
    Long2LongAVLTreeMap hexie$getPreBlockedVehicleIds();

    @Accessor("currentlyBlockedVehicleIds")
    Long2LongAVLTreeMap hexie$getCurrentlyBlockedVehicleIds();

    @Accessor("preBlockedVehicleIdsOld")
    Long2LongAVLTreeMap hexie$getPreBlockedVehicleIdsOld();

    @Accessor("currentlyBlockedVehicleIdsOld")
    Long2LongAVLTreeMap hexie$getCurrentlyBlockedVehicleIdsOld();

    @Invoker("isBlocked")
    boolean hexie$isBlocked(long vehicleId, Rail.BlockReservation blockReservation);
}
