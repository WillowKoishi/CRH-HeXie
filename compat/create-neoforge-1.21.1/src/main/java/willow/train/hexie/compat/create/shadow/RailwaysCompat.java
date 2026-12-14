package willow.train.hexie.compat.create.shadow;

import com.railwayteam.railways.config.CRConfigs;
import com.railwayteam.railways.content.animated_flywheel.FlywheelMovementBehaviour;
import com.railwayteam.railways.content.buffer.TrackBuffer;
import com.railwayteam.railways.content.conductor.IConductorHoldingFakePlayer;
import com.railwayteam.railways.content.fuel.tank.FuelTankMovementBehavior;
import com.railwayteam.railways.content.smokestack.SmokeStackMovementBehaviour;
import com.railwayteam.railways.content.switches.TrackSwitchBlock.SwitchState;
import com.railwayteam.railways.mixin_interfaces.IGenerallySearchableNavigation;
import com.railwayteam.railways.mixin_interfaces.ISwitchDisabledEdge;
import com.railwayteam.railways.registry.CRBlocks;
import com.railwayteam.railways.registry.CRPackets;
import com.railwayteam.railways.registry.CRTrackMaterials.CRTrackType;
import com.railwayteam.railways.util.MixinVariables;
import com.railwayteam.railways.util.packet.SwitchDataUpdatePacket;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;
import willow.train.hexie.traincontrol.cab.SimpleCabControls;

/** References to the optional add-on are isolated in Native. Do not initialise it without Railways. */
public final class RailwaysCompat {
    private RailwaysCompat() {}

    private static boolean installed() {
        return ModList.get() != null && ModList.get().isLoaded("railways");
    }

    public static boolean buffer(TrackEdgePoint point) {
        return installed() && Native.buffer(point);
    }

    static boolean isTrainEquipment(MovementBehaviour movement) {
        return installed() && Native.isTrainEquipment(movement);
    }

    static AbstractBogeyBlock<?> bogey(TravellingPoint point) {
        return installed() && point != null && point.edge != null
                ? Native.bogey(point.edge) : AllBlocks.SMALL_BOGEY.get();
    }

    public static boolean canTravel(TrackEdge from, TrackEdge to) {
        return installed() ? Native.canTravel(from, to) : from.canTravelTo(to);
    }

    static void sweep(Runnable action) {
        if (installed()) Native.sweep(action);
        else action.run();
    }

    record Remote(UUID id, BlockPos controls, int strength) {}

    static Remote remote(Player player, ShadowCarriageEntity entity, BlockPos requested) {
        return installed() ? Native.remote(player, entity, requested) : null;
    }

    static boolean updateSwitch(ServerPlayer player, Train train, int mask, int direction, boolean visible) {
        return installed() && Native.updateSwitch(player, train, mask, direction, visible);
    }

    private static final class Native {
        static boolean isTrainEquipment(MovementBehaviour movement) {
            return movement instanceof SmokeStackMovementBehaviour
                    || movement instanceof FlywheelMovementBehaviour
                    || movement instanceof FuelTankMovementBehavior;
        }

        static boolean buffer(TrackEdgePoint point) { return point instanceof TrackBuffer; }

        static AbstractBogeyBlock<?> bogey(TrackEdge edge) {
            var type = edge.getTrackMaterial().trackType;
            if (type == CRTrackType.WIDE_GAUGE) return CRBlocks.WIDE_DOUBLEAXLE_BOGEY.get();
            if (type == CRTrackType.NARROW_GAUGE) return CRBlocks.NARROW_SMALL_BOGEY.get();
            if (type == CRTrackType.MONORAIL) return CRBlocks.MONO_BOGEY.get();
            if (type == CRTrackType.UNIVERSAL) return CRBlocks.INVISIBLE_BOGEY.get();
            return AllBlocks.SMALL_BOGEY.get();
        }

        static boolean canTravel(TrackEdge from, TrackEdge to) {
            if (!ISwitchDisabledEdge.isAutomatic(to)) return from.canTravelTo(to);
            // A path query must not actually throw the switch. Railways excludes locked exits here.
            MixinVariables.navigationCallDepth++;
            try {
                return from.canTravelTo(to);
            } finally {
                MixinVariables.navigationCallDepth--;
            }
        }

        static void sweep(Runnable action) {
            boolean previous = MixinVariables.trackEdgeCarriageTravelling;
            boolean flipped = MixinVariables.trackEdgeTemporarilyFlipped;
            try {
                MixinVariables.trackEdgeCarriageTravelling = true;
                action.run();
            } finally {
                MixinVariables.trackEdgeCarriageTravelling = previous;
                MixinVariables.trackEdgeTemporarilyFlipped = flipped;
            }
        }

        static Remote remote(Player player, ShadowCarriageEntity entity, BlockPos requested) {
            if (!(player instanceof IConductorHoldingFakePlayer holder)) return null;
            var conductor = holder.getConductor();
            if (conductor == null || !conductor.isAlive() || conductor.getRootVehicle() != entity
                    || !(entity.getContraption() instanceof ShadowCarriageContraption cc)) return null;
            var seat = cc.getSeatOf(conductor.getUUID());
            if (seat == null || !cc.conductorSeats.containsKey(seat)) return null;
            // The goal addresses the opposite end of the seat from CarriageContraption.inControl().
            var front = cc.getAssemblyDirection();
            var side = requested.equals(seat.relative(front.getOpposite())) ? front : front.getOpposite();
            if (!requested.equals(seat.relative(side.getOpposite())) || !cc.inControl(seat, side)) return null;
            return new Remote(conductor.getUUID(), seat.relative(side), conductor.getForwardSignalStrength());
        }

        static boolean updateSwitch(ServerPlayer player, Train train, int mask, int direction, boolean visible) {
            if (train != null && train.graph != null && train.navigation instanceof IGenerallySearchableNavigation nav) {
                int target = SimpleCabControls.direction(mask) * direction;
                boolean forward = target != 0 ? target > 0 : train.speed != 0 ? train.speed > 0 : direction > 0;
                int steer = SimpleCabControls.steering(mask) * direction;
                var desired = steer < 0 ? TravellingPoint.SteerDirection.LEFT
                        : steer > 0 ? TravellingPoint.SteerDirection.RIGHT : TravellingPoint.SteerDirection.NONE;
                boolean previous = MixinVariables.temporarilySkipSwitches;
                var result = search(nav, forward, previous);
                if (result != null && result.getFirst() != null) {
                    var sw = result.getFirst();
                    var state = result.getSecond().getFirst() ? SwitchState.fromSteerDirection(desired, forward)
                            : result.getSecond().getSecond().orElse(null);
                    if (state != null && (mask & SimpleCabControls.APPROACH) != 0
                            && CRConfigs.server().flipDistantSwitches.get() && sw.isAutomatic()
                            && !sw.isLocked() && !train.navigation.isActive()) sw.trySetSwitchState(state);
                    CRPackets.PACKETS.sendTo(player, new SwitchDataUpdatePacket(sw.getSwitchState(),
                            sw.isAutomatic(), state != null && state != sw.getSwitchState(), sw.isLocked()));
                    return true;
                }
            }
            if (visible) CRPackets.PACKETS.sendTo(player, SwitchDataUpdatePacket.clear());
            return false;
        }

        private static net.createmod.catnip.data.Pair<com.railwayteam.railways.content.switches.TrackSwitch,
                net.createmod.catnip.data.Pair<Boolean, java.util.Optional<SwitchState>>> search(
                        IGenerallySearchableNavigation nav, boolean forward, boolean previous) {
            try {
                MixinVariables.temporarilySkipSwitches = true;
                return nav.railways$findNearestApproachableSwitch(forward);
            } finally {
                MixinVariables.temporarilySkipSwitches = previous;
            }
        }
    }
}
