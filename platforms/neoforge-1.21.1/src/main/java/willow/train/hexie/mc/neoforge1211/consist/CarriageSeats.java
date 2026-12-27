package willow.train.hexie.mc.neoforge1211.consist;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.collision.SeatDismountSolver.SeatMountSpec;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker.RestorePlan;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractOutcome.MountSeat;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCabHost;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime;

/** Resolves the same carriage, block and slot for interaction and reconnection. */
public final class CarriageSeats {
    private CarriageSeats() {}

    static List<HexieSeatEntity> at(ServerLevel level, CarriageBlockSpace space, Cell cell) {
        Vec center = space.worldPose().transform(new Vec(cell.x() + .5, cell.y() + .5, cell.z() + .5));
        BlockPos anchor = NeoForgeLevelBlockSpace.toBlockPos(cell);
        AABB range = new AABB(center.x() - 6, center.y() - 6, center.z() - 6,
                center.x() + 6, center.y() + 6, center.z() + 6);
        return level.getEntitiesOfClass(HexieSeatEntity.class, range,
                seat -> !seat.isRemoved() && seat.attachedCarriageId().filter(space.spaceId()::equals).isPresent()
                        && seat.seatAnchor().equals(anchor));
    }

    static void interact(ServerPlayer player, UUID trainId, CarriageBlockSpace space, MountSeat request) {
        Cell cell = request.localCell();
        if (player.getVehicle() instanceof HexieSeatEntity current && current.seatSlot() == request.seatSlot()
                && current.attachedCarriageId().filter(space.spaceId()::equals).isPresent()
                && current.seatAnchor().equals(NeoForgeLevelBlockSpace.toBlockPos(cell))) {
            player.stopRiding();
            return;
        }
        var spec = placement(space, cell, request.localSeatPos(), request.eyeHeight(), request.seatSlot());
        mount(player, trainId, space, cell, spec, space.worldPose().transform(request.localSeatPos()), 0, false);
    }

    /** Mounts {@code player} onto a placed driver seat belonging to a moving carriage's custom driving console. */
    public static void interactCustomConsoleSeat(
            ServerPlayer player, UUID trainId, CarriageBlockSpace space, Cell consoleCell,
            Face consoleFacing, CustomConsoleConfig.PlacedSeat seat, int slot) {
        if (player == null || space == null || consoleCell == null || seat == null || slot < 0) return;
        if (player.getVehicle() instanceof HexieSeatEntity current && current.seatSlot() == slot
                && current.attachedCarriageId().filter(space.spaceId()::equals).isPresent()
                && current.seatAnchor().equals(NeoForgeLevelBlockSpace.toBlockPos(consoleCell))) {
            player.stopRiding();
            return;
        }
        Vec localSeatPos = CustomConsoleRuntime.seatWorldPosition(consoleFacing, consoleCell, seat);
        var spec = new SeatMountSpec(localSeatPos, seat.eyeHeight(), true, false, consoleCell, null, null, slot);
        mount(player, trainId, space, consoleCell, spec, space.worldPose().transform(localSeatPos), 0, false);
    }

    static boolean isFreePlace(BlockStateData state) {
        return SeatDismountSolver.BLOCK_FREE_PLACE.equals(state.blockId())
                || SeatDismountSolver.BLOCK_FREE_PLACE_SOFT_SEAT.equals(state.blockId())
                || state.payloadAs(FreePlaceCellData.class).isPresent();
    }

    private static SeatMountSpec placement(CarriageBlockSpace space, Cell cell, Vec local, double eyeHeight, int slot) {
        var console = SeatDismountSolver.findAdjacentConsole(space, cell).orElse(null);
        return new SeatMountSpec(local, eyeHeight, console != null, console != null && console.simpleMode(),
                console == null ? null : console.consoleCell(), null, null, slot);
    }

    static boolean restore(ServerPlayer player, CarriageBlockSpace space, RestorePlan.RestoreSeated plan) {
        if (space == null || !space.spaceId().equals(plan.carriageId())) return false;
        Cell cell = plan.seatCell();
        var current = cell == null ? null : matchingSeat(space, cell, plan);
        if (current == null) {
            cell = legacySeatCell(space, plan);
            if (cell != null) current = matchingSeat(space, cell, plan);
        }
        if (current == null) return false;
        boolean cab = plan.cabMode() && current.isCab()
                && (plan.consoleCell().isEmpty() || plan.consoleCell().equals(current.consoleCellOptional()));
        var spec = new SeatMountSpec(plan.localPos(), plan.eyeHeightOffset(), cab, cab && plan.simpleMode(),
                cab ? current.consoleCell() : null, current.seatKind(), current.seatFacing(), current.slotIndex());
        return mount(player, plan.trainId(), space, cell, spec, plan.worldPos(), plan.worldYaw(), true);
    }

    private static SeatMountSpec matchingSeat(CarriageBlockSpace space, Cell cell, RestorePlan.RestoreSeated plan) {
        BlockStateData block = space.getBlock(cell);
        if ("custom_driving_console".equals(block.blockId().path())) {
            CustomConsoleConfig cfg = CustomConsoleCabHost.extractConfig(block);
            Face facing = CustomConsoleCabHost.INSTANCE.cabFacing(block);
            for (int slot = 0; slot < cfg.seats().size(); slot++) {
                if (plan.seatSlot() >= 0 && plan.seatSlot() != slot) continue;
                CustomConsoleConfig.PlacedSeat s = cfg.seats().get(slot);
                Vec localPos = CustomConsoleRuntime.seatWorldPosition(facing, cell, s);
                if (samePosition(localPos, plan.localPos())) {
                    return new SeatMountSpec(localPos, s.eyeHeight(), true, false, cell, null, null, slot);
                }
            }
            return null;
        }
        if (isFreePlace(block)) {
            var positions = FreePlaceConfig.seatPositions(block, cell);
            for (int slot = 0; slot < positions.size(); slot++) {
                if (plan.seatSlot() >= 0 && plan.seatSlot() != slot) continue;
                if (samePosition(positions.get(slot), plan.localPos())) {
                    return placement(space, cell, plan.localPos(), plan.eyeHeightOffset(), slot);
                }
            }
            return null;
        }
        var spec = plan.seatSlot() < 0
                ? SeatDismountSolver.tryResolveMount(space, cell, block, plan.localPos()).orElse(null)
                : SeatDismountSolver.resolveMountForSlot(space, cell, block, plan.seatSlot());
        if (spec == null || (plan.seatSlot() >= 0 && spec.slotIndex() != plan.seatSlot())) return null;
        return samePosition(spec.localEntityFeet(), plan.localPos()) ? spec : null;
    }

    private static boolean samePosition(Vec a, Vec b) {
        return a.subtract(b).lengthSquared() <= SeatDismountSolver.FREE_PLACE_SEAT_MATCH_DIST_SQ;
    }

    private static Cell legacySeatCell(CarriageBlockSpace space, RestorePlan.RestoreSeated plan) {
        // Older saves sometimes stored the cell containing an offset seat instead of its block.
        Vec local = plan.localPos();
        Cell feet = new Cell((int) Math.floor(local.x()), (int) Math.floor(local.y() + 1e-4), (int) Math.floor(local.z()));
        if (plan.seatCell() != null && !feet.equals(plan.seatCell())) return null;
        Cell found = null;
        for (var entry : space.cells().entrySet()) {
            Cell cell = entry.getKey();
            if (Math.abs(cell.x() - local.x()) > 4 || Math.abs(cell.y() - local.y()) > 4
                    || Math.abs(cell.z() - local.z()) > 4) continue;
            if (matchingSeat(space, cell, plan) == null) continue;
            if (found != null) return null;
            found = cell;
        }
        return found;
    }

    private static boolean mount(ServerPlayer player, UUID trainId, CarriageBlockSpace space, Cell cell,
                                 SeatMountSpec spec, Vec position, float yaw, boolean restoring) {
        ServerLevel level = player.serverLevel();
        HexieSeatEntity seat = null;
        for (var candidate : at(level, space, cell)) {
            if (candidate.seatSlot() != spec.slotIndex()) continue;
            if (candidate.isVehicle() && (restoring || candidate.getFirstPassenger() instanceof Player)) return false;
            if (seat == null || candidate.isVehicle()) seat = candidate;
        }
        boolean fresh = seat == null;
        if (fresh) seat = new HexieSeatEntity(level);
        else if (seat.isVehicle()) seat.ejectPassengers();

        seat.setPos(position.x(), position.y(), position.z());
        if (restoring) seat.setYRot(yaw);
        seat.applyMountSpec(trainId, space.spaceId(), NeoForgeLevelBlockSpace.toBlockPos(cell), spec);
        // HexieSeatEntity.addPassenger commits the player state only once the ride actually starts.
        if ((!fresh || level.addFreshEntity(seat)) && player.startRiding(seat, true)) return true;
        if (!seat.isVehicle() && !seat.isRemoved()) seat.discard();
        return false;
    }
}
