package willow.train.hexie.mc.neoforge1211.consist;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.space.*;
import willow.train.hexie.base.space.payload.*;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceOccupancyPolicy.SeatSlotState;
import willow.train.hexie.interaction.CarriageInteractionEngine;
import willow.train.hexie.interaction.CarriageInteractionEngine.*;
import willow.train.hexie.mc.neoforge1211.base.*;
import willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchItem;
import willow.train.hexie.mc.neoforge1211.running.RescueCouplerItem;
import willow.train.hexie.mc.neoforge1211.signage.*;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.bogey.*;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.signage.*;

/** Thin MC 1.21.1 adapter delegating all moving-carriage interactions to {@link CarriageInteractionEngine}. */
public final class NeoForgeCarriageInteractionAdapter {
    /** Optional external hook (e.g. Create compat) intercepting carriage block right-clicks cleanly. */
    @FunctionalInterface
    public interface ExternalInteractionHandler {
        boolean handle(ServerPlayer player, TrainSimulationWorld sim, CarriageBlockSpace space,
                       InteractMsg msg, BlockStateData blockState);
    }

    private static final List<ExternalInteractionHandler> EXTERNAL_HANDLERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile TrainSimulationWorld boundWorld;
    private static volatile CarriageInteractionEngine engine;
    private NeoForgeCarriageInteractionAdapter() {}

    public static void addExternalHandler(ExternalInteractionHandler handler) {
        if (handler != null && !EXTERNAL_HANDLERS.contains(handler)) {
            EXTERNAL_HANDLERS.add(handler);
        }
    }

    /** Invalidate any live fallback menu before a backend takes ownership of its inventory. */
    public static void onStorageMounted(CarriageBlockSpace space, Cell cell) {
        MovingContainer.retire(space, cell);
    }

    public static void handle(ServerPlayer player, InteractMsg msg) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || player == null || msg == null) return;
        CarriageBlockSpace space = sim.consists().blockSpace(msg.carriageId()).orElse(null);
        long baseRev = space != null ? space.revision() : 0L;
        BlockStateData st = space != null ? space.getBlock(msg.localCell()) : BlockStateData.AIR;
        var mounted = willow.train.hexie.running.coupler.CouplerCatalog.instance().adapter(st);
        CouplerCellData.AdapterRecord preAdapter = mounted != null ? mounted.outer() : null;
        ItemStack main = player.getMainHandItem(), off = player.getOffhandItem(), active = msg.offhand() ? off : main;
        ItemStack wrench = active.getItem() instanceof HarmonyWrenchItem ? active
                : (!msg.offhand() && main.isEmpty() && off.getItem() instanceof HarmonyWrenchItem ? off : ItemStack.EMPTY);
        // A repeated use packet can arrive before the client sees the server's active hand.
        if (!wrench.isEmpty() && player.isUsingItem()) return;
        Vec3 eye = player.getEyePosition(), look = player.getLookAngle();
        boolean isYz = "seat_yz".equals(st.blockId().path()) || "yz_seat22".equals(st.blockId().path());
        boolean isFp = "free_place".equals(st.blockId().path()) || st.payloadAs(FreePlaceCellData.class).isPresent();
        List<HexieSeatEntity> seats = (space != null && (isYz || isFp)) ? findCellSeats(player.serverLevel(), space, msg.localCell()) : List.of();
        InteractRequest req = new InteractRequest(
                player.getUUID(), player.serverLevel().dimension().location().toString(), new Vec(eye.x, eye.y, eye.z), new Vec(look.x, look.y, look.z),
                player.isSpectator(), player.getAbilities().instabuild, player.mayBuild(), msg, itemId(main), itemId(off), player.getInventory().selected,
                wrench.isEmpty() ? WrenchSessionController.NO_TOOL_IDENTITY : WrenchSessionController.toolIdentity(wrench),
                wrench.isEmpty() ? WrenchSessionController.Mode.HEIGHT : HarmonyWrenchItem.mode(wrench),
                wrench.isEmpty() ? BogeyTuning.DEFAULT_HEIGHT : HarmonyWrenchItem.currentValue(wrench),
                isYz ? buildYzOccupied(player, seats) : null, -1, isFp ? buildFreePlaceSlots(st, msg.localCell(), seats) : List.of(),
                player.serverLevel().getGameTime(), (dim, from, to) -> isObstructed(player, dim, from, to));
        InteractOutcome outcome = engineFor(sim).interact(req, (target, block) -> {
            for (ExternalInteractionHandler handler : EXTERNAL_HANDLERS) {
                if (handler.handle(player, sim, target, msg, block)) return true;
            }
            return !block.blockId().isHexie() && MovingBlockInteractions.use(player, target, msg, block);
        });
        applyOutcome(player, sim, space, msg, baseRev, preAdapter, outcome);
    }
    public static void onPlayerLoggedOut(UUID playerId) { if (engine != null) engine.clearPlayerState(playerId); }
    public static void clearState() { MovingBlockInteractions.clear(); if (engine != null) engine.clearAll(); engine = null; boundWorld = null; }
    private static CarriageInteractionEngine engineFor(TrainSimulationWorld sim) {
        if (boundWorld == sim && engine != null) return engine;
        boundWorld = sim;
        return engine = new CarriageInteractionEngine(sim.consists(), sim, HexieCore.couplers(), HexieCore.bogeys(),
                HarmonyWrenchItem.sessionController(), NeoForgeHexieServerState.customAssetLifecycle().orElse(null));
    }
    private static void applyOutcome(ServerPlayer p, TrainSimulationWorld sim, CarriageBlockSpace space, InteractMsg msg,
                                     long baseRev, CouplerCellData.AdapterRecord preAdapter, InteractOutcome out) {
        switch (out) {
            case InteractOutcome.NoOp ignored -> {}
            case InteractOutcome.Handled ignored -> {}
            case InteractOutcome.MountSeat m -> mountSeat(p, sim, space, m);
            case InteractOutcome.DismountSeat d -> { if (p.getVehicle() instanceof HexieSeatEntity s && s.attachedCarriageId().map(d.carriageId()::equals).orElse(false)) p.stopRiding(); }
            case InteractOutcome.BlockStateUpdated u -> {
                NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev, u.changedCells());
                playSound(p.serverLevel(), space, msg.localHitPoint(), u.soundEventId(), u.soundVolume(), u.soundPitch());
                if (u.actionBarMessage() != null) p.displayClientMessage(toComponent(u.actionBarMessage()), true);
                if (u.consumeBrushDurability() && !p.getAbilities().instabuild) {
                    InteractionHand h = u.brushHandOffhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                    p.setItemInHand(h, ColoredBrushItem.onEffectiveUse(p.getItemInHand(h)));
                }
                NeoForgeHexieServerState.markSavedDirty();
            }
            case InteractOutcome.CouplerAction c -> {
                NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev, c.changedCells());
                if (c.consumeHeldAdapter() && !p.getAbilities().instabuild) p.getItemInHand(msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND).shrink(1);
                ResourceLocation rl = c.refundAdapterItemId().isBlank() ? null : ResourceLocation.tryParse(c.refundAdapterItemId());
                if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)) {
                    Item refundItem = BuiltInRegistries.ITEM.get(rl);
                    ItemStack s;
                    if (refundItem instanceof RescueCouplerItem rescueItem) {
                        CouplerCellData.AdapterRecord record = (preAdapter != null && c.refundAdapterItemId().equals(preAdapter.itemId()))
                                ? preAdapter
                                : rescueItem.adapter();
                        s = RescueCouplerItem.stack(record);
                    } else {
                        s = new ItemStack(refundItem);
                    }
                    if (!s.isEmpty() && !p.getInventory().add(s)) p.drop(s, false);
                }
                if (c.actionBarMessage() != null) p.displayClientMessage(toComponent(c.actionBarMessage()), true);
                if (c.kind() == InteractOutcome.CouplerAction.Kind.COUPLED || c.kind() == InteractOutcome.CouplerAction.Kind.UNCOUPLED)
                    NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
                if (c.kind() != InteractOutcome.CouplerAction.Kind.REJECTED && c.kind() != InteractOutcome.CouplerAction.Kind.SELECTED
                        && c.kind() != InteractOutcome.CouplerAction.Kind.DESELECTED) NeoForgeHexieServerState.markSavedDirty();
            }
            case InteractOutcome.OpenEditor e -> { if (space != null) openMovingEditor(p, space, e); }
            case InteractOutcome.SwitchWrenchMode s -> HarmonyWrenchItem.switchMode(p, s.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
            case InteractOutcome.BeginWrenchUse b -> {
                if (b.pendingTarget().slider().mode() == WrenchSessionController.Mode.HEIGHT) {
                    HarmonyWrenchItem.startCarriageHeightUse(p, b.pendingTarget());
                } else {
                    HexieCore.network().sendToPlayer(p.getUUID(), WrenchProtocol.OPEN_SLIDER_S2C,
                            WrenchProtocol.OPEN_SLIDER_CODEC.encode(b.openSliderMsg()));
                }
            }
            case InteractOutcome.BogeyWrenchResult r -> applyBogeyResult(p, space, baseRev, r);
            case InteractOutcome.StickerRemoved s -> {
                NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
                playSound(p.serverLevel(), space, msg.localHitPoint(), s.soundEventId(), 1.0f, 1.0f);
                NeoForgeHexieServerState.markSavedDirty();
            }
        }
    }
    public static void applyCarriageHeight(ServerPlayer player, TrainSimulationWorld sim, UUID trainId,
                                           CarriageBlockSpace space, int height) {
        long baseRev = space.revision();
        var result = engineFor(sim).applyCarriageFloorHeight(trainId, space.spaceId(), height);
        applyBogeyResult(player, space, baseRev, result);
    }

    private static void applyBogeyResult(ServerPlayer player, CarriageBlockSpace space, long baseRev,
                                         InteractOutcome.BogeyWrenchResult result) {
        if (result.success()) {
            if (space.revision() > baseRev) {
                NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev, result.changedCells());
                NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
            }
            NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
            NeoForgeHexieServerState.markSavedDirty();
        }
        if (result.actionBarMessage() != null) player.displayClientMessage(toComponent(result.actionBarMessage()), true);
    }

    private static void mountSeat(ServerPlayer player, TrainSimulationWorld sim, CarriageBlockSpace space, InteractOutcome.MountSeat m) {
        if (space == null) return;
        var anchor = BlockEntityEditMenu.toBlockPos(m.localCell());
        if (player.getVehicle() instanceof HexieSeatEntity cur && cur.seatSlot() == m.seatSlot()
                && cur.attachedCarriageId().map(m.carriageId()::equals).orElse(false) && cur.seatAnchor().equals(anchor)) { player.stopRiding(); return; }
        HexieSeatEntity seat = findCellSeats(player.serverLevel(), space, m.localCell()).stream().filter(s -> s.seatSlot() == m.seatSlot()).findFirst().orElse(null);
        if (seat != null && !seat.getPassengers().isEmpty()) {
            if (seat.getFirstPassenger() instanceof Player other && !other.getUUID().equals(player.getUUID())) return;
            seat.ejectPassengers();
        }
        boolean fresh = seat == null;
        if (fresh) seat = new HexieSeatEntity(NeoForgeBaseRegistries.SEAT_ENTITY.get(), player.serverLevel());
        Vec wp = space.worldPose().transform(m.localSeatPos());
        seat.setPos(wp.x(), wp.y(), wp.z());
        seat.setSeatAnchor(anchor, m.eyeHeight(), m.seatSlot());
        var con = SeatDismountSolver.findAdjacentConsole(space, m.localCell());
        seat.bindToCarriage(sim.consists().consistOfCarriage(m.carriageId()).map(t -> t.trainId()).orElse(null), m.carriageId(), m.localSeatPos(),
                con.isPresent(), con.map(c -> BlockEntityEditMenu.toBlockPos(c.consoleCell())).orElse(null), con.map(SeatDismountSolver.AdjacentConsole::simpleMode).orElse(false));
        if (fresh) player.serverLevel().addFreshEntity(seat);
        if (m.detachStandingFirst()) ServerCarriagePlayerManager.onPlayerMountedSeat(player, seat.toSeatedAttachment(player.serverLevel().dimension().location().toString()).orElse(null));
        if (!player.startRiding(seat, true) && !seat.isVehicle() && !seat.isRemoved()) seat.discard();
    }
    private static void openMovingEditor(ServerPlayer p, CarriageBlockSpace space, InteractOutcome.OpenEditor e) {
        BlockStateData st = space.getBlock(e.rootCell());
        SignageProtocol.MovingTarget t = new SignageProtocol.MovingTarget(e.carriageId(), e.rootCell());
        switch (e.editorKind()) {
            case CARRIAGE_TYPE_SIGN -> CarriageTypeSignEditMenu.openMoving(p, t, st.payloadAs(SignageCellData.CarriageTypeSign.class).map(d -> SignageToolService.fromCellData(d, st.booleanProperty("mirror", false))).orElse(SignDataModels.CarriageTypeSign.DEFAULT));
            case CARRIAGE_NO_SIGN -> CarriageNoSignEditMenu.openMoving(p, t, st.payloadAs(SignageCellData.CarriageNoSign.class).map(SignageToolService::fromCellData).orElse(SignDataModels.CarriageNoSign.DEFAULT));
            case LACQUERED_BOARD -> LacqueredBoardEditMenu.openMoving(p, t, st.payloadAs(SignageCellData.LacqueredBoard.class).map(SignageToolService::fromCellData).orElse(SignDataModels.LacqueredBoard.DEFAULT));
            case TRAIN_SPEED_SIGN -> TrainSpeedSignEditMenu.openMoving(p, t, st.payloadAs(SignageCellData.TrainSpeedSign.class).map(SignageToolService::fromCellData).orElse(SignDataModels.TrainSpeedSign.DEFAULT));
            case ELECTRONIC_CARRIAGE_NUMBER -> CarriageNumberMenu.openMoving(p, t, st.payloadAs(SignageCellData.VehicleMarkingPanel.class).map(SignageCellData.VehicleMarkingPanel::carriageNumber).orElseGet(() -> st.payloadAs(SignageCellData.PassengerPanel.class).map(SignageCellData.PassengerPanel::carriageNumber).orElse("")));
            case PANEL_TEXT -> PanelTextMenu.openMoving(p, t, e.slot(), st.payloadAs(SignageCellData.VehicleMarkingPanel.class).map(v -> SignageToolService.fromPanelTextRecord(v.label(e.slot()))).orElse(PanelTextData.EMPTY), BlockEntityEditMenu.resolveBlockState(st));
            case VEHICLE_MARKINGS -> CarriageMarkingMenu.openMoving(p, t, st.payloadAs(SignageCellData.VehicleMarkingPanel.class).map(SignageToolService::fromCellData).orElseGet(() -> SignDataModels.VehicleMarkingData.defaultFor(PanelMarkingProfile.inferFromModelName(st.blockId().path()))));
            case CRH2A_HEAD_NUMBER -> HeadNumberMenu.openMoving(p, t, st.payloadAs(HeadCellData.Crh2Head.class).map(HeadCellData.Crh2Head::number).orElse(""));
            case SS7D_NUMBER -> SS7DNumberMenu.openMoving(p, t, st.payloadAs(HeadCellData.Ss7dHead.class).map(SignageToolService::fromHeadCellData).orElse(SignDataModels.Ss7dNumberPlate.DEFAULT));
            case END_FACE_25G -> Carriage25EndFaceMenu.openMoving(p, t, st.payloadAs(CouplerCellData.class).flatMap(CouplerCellData::endFace25g).map(SignageToolService::fromEndFaceCellData).orElse(SignDataModels.EndFace25gMarkings.DEFAULT));
        }
    }
    private static List<HexieSeatEntity> findCellSeats(ServerLevel lvl, CarriageBlockSpace space, Cell cell) {
        Vec c = space.worldPose().transform(new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));
        var anchor = BlockEntityEditMenu.toBlockPos(cell);
        return lvl.getEntitiesOfClass(HexieSeatEntity.class, new AABB(c.x() - 6, c.y() - 6, c.z() - 6, c.x() + 6, c.y() + 6, c.z() + 6),
                s -> !s.isRemoved() && s.attachedCarriageId().map(space.spaceId()::equals).orElse(false) && s.seatAnchor().equals(anchor));
    }
    private static boolean[] buildYzOccupied(ServerPlayer self, List<HexieSeatEntity> seats) {
        boolean[] occ = new boolean[4];
        for (HexieSeatEntity s : seats) if (s.seatSlot() >= 0 && s.seatSlot() < 4 && !s.getPassengers().isEmpty() && s.getFirstPassenger() instanceof Player p && !p.getUUID().equals(self.getUUID())) occ[s.seatSlot()] = true;
        return occ;
    }
    private static List<SeatSlotState> buildFreePlaceSlots(BlockStateData st, Cell cell, List<HexieSeatEntity> seats) {
        List<Vec> pos = FreePlaceConfig.fromCellData(st.payloadAs(FreePlaceCellData.class).orElse(null)).seatWorldPositions(cell);
        List<SeatSlotState> out = new ArrayList<>(pos.size());
        for (int i = 0; i < pos.size(); i++) {
            final int idx = i;
            Entity r = seats.stream().filter(s -> s.seatSlot() == idx && !s.getPassengers().isEmpty()).map(Entity::getFirstPassenger).findFirst().orElse(null);
            out.add(r instanceof Player p ? SeatSlotState.player(i, pos.get(i), p.getUUID()) : r != null ? SeatSlotState.nonPlayer(i, pos.get(i)) : SeatSlotState.empty(i, pos.get(i)));
        }
        return out;
    }
    public static boolean isObstructed(ServerPlayer p, String dim, Vec f, Vec t) {
        ServerLevel lvl = NeoForgeHexieServerState.levelByDimension(dim);
        return lvl != null && lvl.clip(new ClipContext(new Vec3(f.x(), f.y(), f.z()), new Vec3(t.x(), t.y(), t.z()), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() != HitResult.Type.MISS;
    }
    private static void playSound(ServerLevel lvl, CarriageBlockSpace sp, Vec hit, String id, float v, float p) {
        ResourceLocation rl = (id == null || id.isBlank() || sp == null) ? null : ResourceLocation.tryParse(id);
        if (rl != null) BuiltInRegistries.SOUND_EVENT.getOptional(rl).ifPresent(ev -> { Vec w = sp.worldPose().transform(hit); lvl.playSound(null, w.x(), w.y(), w.z(), ev, SoundSource.BLOCKS, v, p); });
    }
    private static BlockId itemId(ItemStack s) {
        ResourceLocation rl = (s == null || s.isEmpty()) ? null : BuiltInRegistries.ITEM.getKey(s.getItem());
        return rl == null ? BlockId.AIR : new BlockId(rl.getNamespace(), rl.getPath());
    }
    private static Component toComponent(TextSpec s) {
        return switch (s) {
            case TextSpec.Literal l -> Component.literal(l.text());
            case TextSpec.Translatable t -> t.args().isEmpty() ? Component.translatable(t.key()) : Component.translatable(t.key(), t.args().stream().map(a -> a instanceof TextSpec n ? toComponent(n) : a).toArray());
            case TextSpec.Compound c -> { var o = Component.empty(); c.parts().forEach(p -> o.append(toComponent(p))); yield o; }
            case null -> Component.empty();
        };
    }
}
