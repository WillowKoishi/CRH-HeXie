package willow.train.hexie.mc.neoforge1211.itrains;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.BodyCells;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.itrains.ITrainsConsistController;
import willow.train.hexie.itrains.ITrainsConsistOp;
import willow.train.hexie.itrains.ITrainsDragOp;
import willow.train.hexie.itrains.ITrainsService;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.itrains.ITrainsTemplateModel;
import willow.train.hexie.itrains.TypedCellSnapshot;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsPacket.Apply;
import willow.train.hexie.mc.neoforge1211.network.NeoForgeNetworkChannel;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Thin MC 1.21.1 NeoForge packet-opened session and networking bridge for {@code iTrains}
 * (Carriage Management Board), delegating all scanning, facet planning, bogey physics sync,
 * consist reordering/flipping, and server-locked 3D drag validation strictly to {@code :core}
 * {@link ITrainsService} and {@link ITrainsConsistController}.
 *
 * <p>Operates uniformly over static world carriages ({@link NeoForgeLevelBlockSpace}) and running
 * consists ({@link CarriageBlockSpace}) using strong-typed {@code :core} DTOs over
 * {@link HexieCore#network()} with ZERO SNBT, ZERO client-class imports, and authoritative
 * {@link NeoForgeConsistRuntimeBridge#broadcastCarriageAttachments} sync whenever
 * {@link ITrainsService.ApplyResult#attachmentsMutated()} is {@code true}.
 */
public final class NeoForgeITrainsBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-iTrains-Net");

    private static final double MAX_STATIC_SESSION_DIST_SQR = 144.0;
    private static final double REANCHOR_MAX_DIST_SQR = 256.0;

    public static final PacketId OPEN_SESSION_S2C = PacketId.hexie("itrains/open_session");
    public static final PacketId APPLY_C2S = PacketId.hexie("itrains/apply");
    public static final PacketId APPLY_RESULT_S2C = PacketId.hexie("itrains/apply_result");
    public static final PacketId CONSIST_OP_C2S = PacketId.hexie("itrains/consist_op");
    public static final PacketId CONSIST_RESULT_S2C = PacketId.hexie("itrains/consist_result");
    public static final PacketId DRAG_C2S = PacketId.hexie("itrains/drag");
    private static final PacketId LAYOUT_C2S = PacketId.hexie("itrains/layout");
    private static final PacketId LAYOUT_RESULT_S2C = PacketId.hexie("itrains/layout_result");
    public static final PacketId CLOSE_SESSION_C2S = PacketId.hexie("itrains/close_session");
    public static final PacketId SESSION_INVALID_S2C = PacketId.hexie("itrains/session_invalid");

    @FunctionalInterface
    public interface ClientSessionReceiver {
        void onOpenSession(int sessionId, ITrainsSnapshot.SessionBundle bundle);
    }

    @FunctionalInterface
    public interface ClientApplyResultReceiver {
        void onApplyResult(
                int sessionId,
                int carriageIndex,
                ITrainsService.Action action,
                int appliedMask,
                ITrainsService.ApplyResult result);
    }

    @FunctionalInterface
    public interface ClientConsistResultReceiver {
        void onConsistResult(int sessionId, ITrainsConsistOp.Result result);
    }

    private static final AtomicInteger NEXT_SESSION_ID = new AtomicInteger(1);
    private static final Map<UUID, ActiveSession> ACTIVE_SESSIONS = new ConcurrentHashMap<>();

    private static volatile boolean registered;
    private static volatile int activeClientSessionId;
    private static volatile @Nullable StaticCarriageDiscovery clientBenchArea;
    private static volatile Function<UUID, String> trainNameResolver = id -> "";
    private static volatile ClientSessionReceiver clientSessionReceiver = (id, bundle) -> {};
    private static volatile ClientApplyResultReceiver clientApplyResultReceiver = (id, idx, act, mask, res) -> {};
    private static volatile ClientConsistResultReceiver clientConsistResultReceiver = (id, res) -> {};
    private static volatile BiConsumer<Integer, ITrainsLayout.Result> clientLayoutReceiver = (id, res) -> {};

    private NeoForgeITrainsBridge() {}

    // =========================================================================
    // Registration & Client Callback Hooks
    // =========================================================================

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        registerC2S(APPLY_C2S, Apply::read, NeoForgeITrainsBridge::handleApply);
        registerC2S(CONSIST_OP_C2S, ITrainsPacket::readConsistRequestBuf, NeoForgeITrainsBridge::handleConsistOp);
        registerC2S(DRAG_C2S, ITrainsPacket::readDragOpBuf, NeoForgeITrainsBridge::handleDrag);
        // Wait for any preceding image upload before decoding the edit and rechecking the session.
        HexieCore.network().register(PacketDirection.C2S, LAYOUT_C2S, (ctx, bytes) -> {
            ServerPlayer player = ctx.senderPlayerId().map(NeoForgeITrainsBridge::resolvePlayer).orElse(null);
            if (player == null || !ACTIVE_SESSIONS.containsKey(player.getUUID())) return;
            CustomNetworkHandlers.afterPlayerUploads(player, bytes.length, () -> {
                ActiveSession session = ACTIVE_SESSIONS.get(player.getUUID());
                if (session == null) return;
                var packet = decode(LAYOUT_C2S, bytes, ITrainsLayout.Request::read);
                if (packet != null && packet.sessionId() == session.sessionId) {
                    handleLayout(player, session, packet.body());
                }
            });
        });
        registerC2S(CLOSE_SESSION_C2S, buf -> null,
                (player, session, ignored) -> ACTIVE_SESSIONS.remove(player.getUUID(), session));

        registerS2C(OPEN_SESSION_S2C, ITrainsPacket.Open::read, (sessionId, open) -> {
            clientBenchArea = open.benchArea();
            activeClientSessionId = sessionId;
            clientSessionReceiver.onOpenSession(sessionId, open.bundle());
        });
        registerS2C(APPLY_RESULT_S2C, ITrainsPacket.Applied::read,
                (id, applied) -> clientApplyResultReceiver.onApplyResult(
                        id, applied.carriageIndex(), applied.action(), applied.mask(), applied.result()));
        registerS2C(CONSIST_RESULT_S2C, ITrainsPacket::readConsistResultBuf,
                (id, result) -> clientConsistResultReceiver.onConsistResult(id, result));
        registerS2C(LAYOUT_RESULT_S2C, ITrainsLayout.Result::read, (id, result) -> {
            if (id == activeClientSessionId) clientLayoutReceiver.accept(id, result);
        });
        registerS2C(SESSION_INVALID_S2C, buf -> null, (id, ignored) -> {
            if (id == activeClientSessionId) clearClientState();
        });

        // The packet-opened screen has no container menu to run stillValid each tick.
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post ev) -> {
            if (!(ev.getEntity() instanceof ServerPlayer player)) return;
            UUID owner = player.getUUID();
            ActiveSession session = ACTIVE_SESSIONS.get(owner);
            if (session != null && !isSessionValid(player, session) && ACTIVE_SESSIONS.remove(owner, session)) {
                HexieCore.network().sendToPlayer(owner, SESSION_INVALID_S2C,
                        ITrainsPacket.idOnly(session.sessionId));
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent ev) -> {
            if (ev.getEntity() instanceof ServerPlayer sp) {
                ACTIVE_SESSIONS.remove(sp.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent ev) -> clearServerState());
    }

    public static void setTrainNameResolver(Function<UUID, String> resolver) {
        trainNameResolver = Objects.requireNonNull(resolver);
    }

    public static void setClientReceivers(
            @Nullable ClientSessionReceiver onOpen,
            @Nullable ClientApplyResultReceiver onApplyResult,
            @Nullable ClientConsistResultReceiver onConsistResult) {
        setClientSessionReceiver(onOpen);
        setClientApplyResultReceiver(onApplyResult);
        setClientConsistResultReceiver(onConsistResult);
    }

    public static void setClientSessionReceiver(@Nullable ClientSessionReceiver receiver) {
        clientSessionReceiver = receiver != null ? receiver : (id, bundle) -> {};
    }

    public static void setClientApplyResultReceiver(@Nullable ClientApplyResultReceiver receiver) {
        clientApplyResultReceiver = receiver != null ? receiver : (id, idx, act, mask, res) -> {};
    }

    public static void setClientConsistResultReceiver(@Nullable ClientConsistResultReceiver receiver) {
        clientConsistResultReceiver = receiver != null ? receiver : (id, res) -> {};
    }

    public static void setClientLayoutReceiver(BiConsumer<Integer, ITrainsLayout.Result> receiver) {
        clientLayoutReceiver = Objects.requireNonNull(receiver);
    }

    public static int activeClientSessionId() {
        return activeClientSessionId;
    }

    /** All static previews use the capture box selected by the server when the editor opened. */
    public static @Nullable StaticCarriageDiscovery benchArea(int sessionId) {
        return sessionId != 0 && sessionId == activeClientSessionId ? clientBenchArea : null;
    }

    public static void clearClientState() {
        activeClientSessionId = 0;
        clientBenchArea = null;
    }

    public static void clearServerState() {
        ACTIVE_SESSIONS.clear();
    }

    // =========================================================================
    // Server Session Entrypoints (called by ITrainsItem)
    // =========================================================================

    public static boolean openStatic(
            ServerPlayer player, ServerLevel level, BlockPos clickedPos, InteractionHand hand) {
        if (player == null || level == null || clickedPos == null || hand == null) return false;
        if (player.isSpectator() || !player.mayBuild() || player.level() != level) return false;
        if (!level.isLoaded(clickedPos) || !level.mayInteract(player, clickedPos)) return false;
        ItemStack held = player.getItemInHand(hand);
        if (!(held.getItem() instanceof ITrainsItem)) return false;
        if (!player.canInteractWithBlock(clickedPos, 2.0)) return false;

        StaticCarriageDiscovery area = StaticCarriageDiscovery.discover(level, clickedPos);
        if (area == null) {
            player.displayClientMessage(
                    Component.translatable(ITrainsService.STATUS_NOT_A_CARRIAGE)
                            .withStyle(ChatFormatting.YELLOW),
                    true);
            return false;
        }

        NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
        List<TypedCellSnapshot> cells = captureStaticCells(level, space, area);
        if (cells.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable(ITrainsService.STATUS_NOT_A_CARRIAGE)
                            .withStyle(ChatFormatting.YELLOW),
                    true);
            return false;
        }

        ITrainsTemplateModel itemTemplate = ITrainsTemplateNbtCodec.readItemTemplate(held);
        Cell originCell = NeoForgeLevelBlockSpace.toCell(clickedPos);
        ITrainsSnapshot.SessionBundle bundle = ITrainsService.scanStaticSession(
                originCell,
                cells,
                hand == InteractionHand.OFF_HAND,
                itemTemplate,
                HexieCore.bogeys(),
                HexieCore.panelFramework());

        int sessionId = NEXT_SESSION_ID.getAndIncrement();
        ActiveSession session = ActiveSession.forStatic(
                sessionId,
                player.getUUID(),
                hand,
                level.dimension().location().toString(),
                clickedPos.immutable(),
                area);
        ACTIVE_SESSIONS.put(player.getUUID(), session);
        sendOpenSession(player, session, bundle);
        return true;
    }

    public static boolean openRunning(ServerPlayer player, UUID carriageId, InteractionHand hand) {
        return openRunning(player, null, carriageId, null, hand);
    }

    public static boolean openRunning(
            ServerPlayer player,
            @Nullable UUID trainId,
            UUID carriageId,
            @Nullable Cell clickedCell,
            InteractionHand hand) {
        if (player == null || carriageId == null || hand == null) return false;
        if (player.isSpectator() || !player.mayBuild()) return false;
        ItemStack held = player.getItemInHand(hand);
        if (!(held.getItem() instanceof ITrainsItem)) return false;

        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return false;
        ConsistTopology topo = resolveTopology(sim, trainId, carriageId);
        if (topo == null || !topo.containsCarriage(carriageId)) return false;
        if (!topo.isInDimension(player.serverLevel().dimension().location().toString())) return false;

        CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
        if (space == null) return false;

        Cell validClicked = (clickedCell != null && !space.getBlock(clickedCell).isAir()) ? clickedCell : null;
        Cell anchorCell = validClicked != null ? validClicked : representativeLocalCell(space);
        if (!canInteractCarriage(player, space, anchorCell, REANCHOR_MAX_DIST_SQR)) {
            return false;
        }

        ITrainsTemplateModel itemTemplate = ITrainsTemplateNbtCodec.readItemTemplate(held);
        ITrainsService.RunningSessionContext ctx = ITrainsService.scanRunningSessionWithContext(
                topo.trainId(),
                carriageId,
                validClicked,
                hand == InteractionHand.OFF_HAND,
                itemTemplate,
                topo.trainName().isEmpty() ? trainNameResolver.apply(topo.trainId()) : topo.trainName(),
                sim,
                cid -> extractRunningCells(sim, cid),
                cid -> resolveRunningRenderPose(sim, cid),
                HexieCore.couplers(),
                HexieCore.bogeys(),
                HexieCore.panelFramework(),
                player.serverLevel().getGameTime());

        ITrainsSnapshot.SessionBundle bundle = ctx.bundle();
        int sessionId = NEXT_SESSION_ID.getAndIncrement();
        ActiveSession session = ActiveSession.forRunning(
                sessionId,
                player.getUUID(),
                hand,
                topo.trainId(),
                carriageId,
                anchorCell,
                validClicked,
                ctx.fullUiOrder(),
                bundle.windowStart(),
                bundle.carriages().size(),
                ctx.uiOrderReversed());
        ACTIVE_SESSIONS.put(player.getUUID(), session);
        sendOpenSession(player, session, bundle);
        return true;
    }

    // =========================================================================
    // Client -> Server Senders (Consumed by Z9A-C13 ITrainsScreen & ConsistBar)
    // =========================================================================

    public static void sendApplySingle(
            int sessionId,
            int carriageIndex,
            ITrainsTemplateModel data,
            int categoryMask,
            @Nullable Map<String, Map<String, String>> extraFacets) {
        sendApply(sessionId, carriageIndex, ITrainsService.Action.APPLY_SINGLE, data, categoryMask, extraFacets);
    }

    public static void sendApplyConsist(
            int sessionId,
            ITrainsTemplateModel data,
            int categoryMask,
            @Nullable Map<String, Map<String, String>> extraFacets) {
        sendApply(sessionId, 0, ITrainsService.Action.APPLY_CONSIST, data, categoryMask, extraFacets);
    }

    public static void sendSaveTemplate(int sessionId, ITrainsTemplateModel data) {
        sendApply(sessionId, 0, ITrainsService.Action.SAVE_TEMPLATE, data, 0, Map.of());
    }

    public static void sendApply(
            int sessionId,
            int carriageIndex,
            ITrainsService.Action action,
            ITrainsTemplateModel data,
            int categoryMask,
            @Nullable Map<String, Map<String, String>> extraFacets) {
        Apply request = new Apply(carriageIndex, action, data, categoryMask, extraFacets);
        HexieCore.network().sendToServer(APPLY_C2S, ITrainsPacket.encode(sessionId, request::write));
    }

    public static void sendConsistOp(
            int sessionId,
            @Nullable UUID trainId,
            UUID carriageId,
            ITrainsConsistOp.Action action,
            int targetIndex) {
        sendConsistOp(sessionId, new ITrainsConsistOp.Request(trainId, carriageId, action, targetIndex));
    }

    public static void sendConsistOp(int sessionId, ITrainsConsistOp.Request request) {
        Objects.requireNonNull(request, "request");
        HexieCore.network().sendToServer(CONSIST_OP_C2S,
                ITrainsPacket.encode(sessionId, buf -> ITrainsPacket.writeConsistRequestBuf(buf, request)));
    }

    public static void sendDrag(int sessionId, ITrainsDragOp op) {
        if (op == null || !op.isValid()) return;
        HexieCore.network().sendToServer(DRAG_C2S, ITrainsPacket.encode(sessionId, buf -> writeDragOpBuf(buf, op)));
    }

    public static boolean sendLayout(int sessionId, ITrainsLayout.Request request) {
        if (sessionId <= 0 || sessionId != activeClientSessionId) return false;
        try {
            return CustomNetworkHandlers.sendAfterStickerUploads(
                    LAYOUT_C2S, ITrainsPacket.encode(sessionId, request::write));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public static void sendCloseSession(int sessionId) {
        if (sessionId <= 0) return;
        if (activeClientSessionId == sessionId) {
            clearClientState();
        }
        HexieCore.network().sendToServer(CLOSE_SESSION_C2S, ITrainsPacket.idOnly(sessionId));
    }

    // =========================================================================
    // Localization Formatting Helpers (Shared by Server & Z9A-C13 Client UI)
    // =========================================================================

    public static Component formatApplyResultMessage(
            ITrainsService.ApplyResult result, int carriageIndex, int totalCarriages) {
        if (result == null) {
            return Component.translatable(ITrainsService.STATUS_NO_TARGETS);
        }
        if (result.isBogeyOffsetFailed()) {
            return Component.translatable(ITrainsService.STATUS_BOGEY_OFFSET_FAILED);
        }
        if (ITrainsService.STATUS_TEMPLATE_SAVED.equals(result.statusKey())) {
            return Component.translatable(ITrainsService.STATUS_TEMPLATE_SAVED);
        }
        if (!result.success()) return Component.translatable(ITrainsService.STATUS_NO_TARGETS);
        int updated = result.affectedCells();
        if (totalCarriages > 1 && carriageIndex >= 0) {
            return Component.translatable(ITrainsService.STATUS_APPLIED_CAR, carriageIndex + 1, updated);
        }
        return Component.translatable(ITrainsService.STATUS_APPLIED, updated);
    }

    public static Component formatConsistResultMessage(ITrainsConsistOp.Result result) {
        if (result == null || result.messageKey().isEmpty()) {
            return Component.empty();
        }
        List<String> args = result.messageArgs();
        return args.isEmpty()
                ? Component.translatable(result.messageKey())
                : Component.translatable(result.messageKey(), args.toArray());
    }

    public static Component formatValidationError(ITrainsConsistOp.ValidationError error) {
        if (error == null || error.messageKey().isEmpty()) {
            return Component.empty();
        }
        List<String> args = error.messageArgs();
        return args.isEmpty()
                ? Component.translatable(error.messageKey())
                : Component.translatable(error.messageKey(), args.toArray());
    }

    // =========================================================================
    // Server C2S Packet Handlers
    // =========================================================================

    private static void handleApply(ServerPlayer player, ActiveSession session, Apply request) {
        if (request.action() == ITrainsService.Action.SAVE_TEMPLATE) {
            ItemStack held = player.getItemInHand(session.hand);
            if (!(held.getItem() instanceof ITrainsItem)) return;
            ITrainsTemplateNbtCodec.writeItemTemplate(held, request.data());
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
            NeoForgeNetworkChannel.syncHeldItemAfterInteraction(player, session.hand);
            player.displayClientMessage(
                    Component.translatable(ITrainsService.STATUS_TEMPLATE_SAVED).withStyle(ChatFormatting.GREEN),
                    true);
            sendApplyResult(player, session.sessionId, request.carriageIndex(), request.action(), 0,
                    ITrainsService.ApplyResult.applied(0, 0, false, false, ITrainsService.STATUS_TEMPLATE_SAVED, ""));
            return;
        }

        if (!session.running) {
            if (request.carriageIndex() != 0) return;
            ServerLevel level = player.serverLevel();
            NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
            List<TypedCellSnapshot> liveCells = captureStaticCells(level, space, session.benchArea);
            ITrainsService.ApplyResult result = ITrainsService.applyToBlockSpace(
                    space,
                    liveCells,
                    NeoForgeLevelBlockSpace.toCell(session.anchorPos),
                    request.data(),
                    request.categoryMask(),
                    request.extraFacets(),
                    HexieCore.bogeys(),
                    HexieCore.panelFramework(),
                    null);
            displayApplyFeedback(player, result, 0, 1);
            sendApplyResult(player, session.sessionId, 0, ITrainsService.Action.APPLY_SINGLE, request.categoryMask(), result);
            return;
        }

        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        ConsistTopology topo = sim == null ? null : sim.consists().consist(session.trainId).orElse(null);
        if (topo == null) {
            sendApplyResult(player, session.sessionId, request.carriageIndex(), request.action(),
                    request.categoryMask(), ITrainsService.ApplyResult.noTargets());
            return;
        }

        if (request.action() == ITrainsService.Action.APPLY_CONSIST) {
            handleRunningConsistApply(player, sim, topo, session, request);
        } else {
            handleRunningSingleApply(player, sim, topo, session, request);
        }
    }

    private static void handleRunningSingleApply(
            ServerPlayer player,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            ActiveSession session,
            Apply request) {
        int carriageIndex = request.carriageIndex();
        UUID targetId = session.visibleCarriageAt(carriageIndex);
        CarriageBlockSpace space = targetId == null || !topo.containsCarriage(targetId)
                ? null : sim.consists().blockSpace(targetId).orElse(null);
        if (space == null || !canInteractCarriageWorld(player, space,
                targetId.equals(session.initialClickedCarriageId) && session.initialClickedCell != null
                        ? session.initialClickedCell : representativeLocalCell(space))) {
            finishRunningApply(player, session, ITrainsService.ApplyResult.noTargets(), carriageIndex, request.categoryMask());
            return;
        }

        long baseRev = space.revision();
        Cell clickedCell = targetId.equals(session.initialClickedCarriageId) ? session.initialClickedCell : null;
        ITrainsService.ApplyResult result = ITrainsService.applyToRunningCarriage(
                targetId,
                clickedCell,
                Face.NORTH,
                request.data(),
                request.categoryMask(),
                request.extraFacets(),
                sim,
                cid -> extractRunningCells(sim, cid),
                null,
                HexieCore.bogeys(),
                HexieCore.panelFramework());

        broadcastSpaceMutations(space, baseRev, result.attachmentsMutated());
        finishRunningApply(player, session, result, carriageIndex, request.categoryMask());
    }

    private record CarriageBefore(long revision, List<BodyCells.AnchoredAttachment> attachments) {}

    private static void handleRunningConsistApply(
            ServerPlayer player,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            ActiveSession session,
            Apply request) {
        Map<UUID, CarriageBefore> before = new LinkedHashMap<>();
        for (UUID cid : session.visibleCarriageIds()) {
            if (!topo.containsCarriage(cid)) continue;
            CarriageBlockSpace space = sim.consists().blockSpace(cid).orElse(null);
            if (space == null) continue;
            if (!canInteractCarriageWorld(player, space, representativeLocalCell(space))) continue;
            before.put(cid, new CarriageBefore(space.revision(), space.anchoredAttachments()));
        }
        if (before.isEmpty()) {
            finishRunningApply(player, session, ITrainsService.ApplyResult.noTargets(), -1, request.categoryMask());
            return;
        }

        ITrainsService.ApplyResult result = ITrainsService.applyToConsist(
                session.trainId,
                List.copyOf(before.keySet()),
                cid -> Face.NORTH,
                session.windowStart,
                request.data(),
                request.categoryMask(),
                request.extraFacets(),
                sim,
                cid -> extractRunningCells(sim, cid),
                null,
                HexieCore.bogeys(),
                HexieCore.panelFramework());

        before.forEach((cid, previous) -> sim.consists().blockSpace(cid).ifPresent(space -> {
            boolean changed = result.attachmentsMutated() && !previous.attachments().equals(space.anchoredAttachments());
            broadcastSpaceMutations(space, previous.revision(), changed);
        }));
        finishRunningApply(player, session, result, -1, request.categoryMask());
    }

    private static void finishRunningApply(
            ServerPlayer player, ActiveSession session, ITrainsService.ApplyResult result, int index, int mask) {
        if (result.bogeysMutated()) {
            NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
        }
        if (result.success() || result.bogeysMutated() || result.attachmentsMutated()) {
            NeoForgeHexieServerState.markSavedDirty();
        }
        boolean entireConsist = index < 0;
        displayApplyFeedback(player, result, index, entireConsist ? 1 : session.visibleCount);
        sendApplyResult(player, session.sessionId, Math.max(index, 0), entireConsist
                ? ITrainsService.Action.APPLY_CONSIST : ITrainsService.Action.APPLY_SINGLE, mask, result);
    }

    private static void handleConsistOp(ServerPlayer player, ActiveSession session, ITrainsConsistOp.Request req) {
        int sessionId = session.sessionId;
        if (!session.running || req.carriageId() == null) {
            ITrainsConsistOp.Result denied = ITrainsConsistOp.Result.failure(
                    req.action(), ITrainsConsistOp.ErrorCode.UNSUPPORTED, 0, 0, 0, true);
            sendConsistResult(player, sessionId, denied);
            return;
        }
        if (req.trainId() != null && !session.trainId.equals(req.trainId())) {
            ITrainsConsistOp.Result denied = ITrainsConsistOp.Result.failure(
                    req.action(), ITrainsConsistOp.ErrorCode.CONSIST_CHANGED, 0, 0, 0, true);
            sendConsistResult(player, sessionId, denied);
            return;
        }

        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) {
            ITrainsConsistOp.Result unloaded = ITrainsConsistOp.Result.failure(
                    req.action(), ITrainsConsistOp.ErrorCode.CARRIAGE_UNLOADED, 0, 0, 0, true);
            sendConsistResult(player, sessionId, unloaded);
            return;
        }

        ITrainsConsistOp.Request scoped = new ITrainsConsistOp.Request(
                session.trainId, req.carriageId(), req.action(), req.targetIndex());
        ITrainsConsistOp.Result result = ITrainsConsistController.execute(
                scoped,
                sim,
                HexieCore.couplers(),
                session.fullUiOrder,
                session.windowStart,
                session.uiOrderReversed,
                player.serverLevel().getGameTime());

        if (result.success()) {
            sim.consists().consist(session.trainId).ifPresent(updatedTopo -> {
                session.fullUiOrder = ITrainsConsistController.buildFullUiOrder(updatedTopo, session.uiOrderReversed);
                session.visibleCount = Math.min(
                        ITrainsSnapshot.MAX_CARRIAGES,
                        Math.max(0, session.fullUiOrder.size() - session.windowStart));
            });
            NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
            NeoForgeHexieServerState.markSavedDirty();
        }

        sendConsistResult(player, sessionId, result);
        Component msg = formatConsistResultMessage(result);
        if (!msg.getString().isEmpty()) {
            player.displayClientMessage(
                    msg.copy().withStyle(result.success() ? ChatFormatting.GREEN : ChatFormatting.RED),
                    true);
        }
    }

    private static void handleLayout(ServerPlayer player, ActiveSession session, ITrainsLayout.Request request) {
        ITrainsLayout.Result result;
        try {
            result = applyLayout(player, session, request);
        } catch (RuntimeException failure) {
            LOGGER.error("iTrains layout failed in session {}", session.sessionId, failure);
            result = session.layout.failure(request, "failed");
        }
        HexieCore.network().sendToPlayer(player.getUUID(), LAYOUT_RESULT_S2C,
                ITrainsPacket.encode(session.sessionId, result::write));
    }

    private static ITrainsLayout.Result applyLayout(
            ServerPlayer player, ActiveSession session, ITrainsLayout.Request request) {
        UUID carriage = request.carriageId();
        if (!isSessionValid(player, session) || session.running != (carriage != null)) {
            return session.layout.failure(request, "denied");
        }
        if (!session.running) {
            return session.layout.execute(player, new NeoForgeLevelBlockSpace(player.serverLevel()),
                    session.benchArea, request, cell -> {
                        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
                        return session.benchArea.contains(pos) && player.serverLevel().mayInteract(player, pos);
                    });
        }
        var sim = NeoForgeHexieServerState.simulationWorld();
        var topo = sim == null ? null : sim.consists().consist(session.trainId).orElse(null);
        if (topo == null || !session.containsVisibleCarriage(carriage) || !topo.containsCarriage(carriage)) {
            return session.layout.failure(request, "denied");
        }
        if (!ITrainsConsistController.isConsistStopped(sim, session.trainId)) {
            return session.layout.failure(request, "moving");
        }
        var space = sim.consists().blockSpace(carriage).orElse(null);
        if (space == null) return session.layout.failure(request, "denied");
        long before = space.revision();
        var attachments = space.anchoredAttachments();
        var result = session.layout.execute(player, space, null, request,
                cell -> canInteractCarriageWorld(player, space, cell));
        if (space.revision() != before) {
            broadcastSpaceMutations(space, before, !attachments.equals(space.anchoredAttachments()));
            NeoForgeHexieServerState.markSavedDirty();
        }
        return result;
    }

    private static void handleDrag(ServerPlayer player, ActiveSession session, ITrainsDragOp op) {
        if (!op.isValid() || op.running() != session.running) return;

        if (session.running) {
            UUID carriageId = op.carriageId();
            if (carriageId == null || !session.containsVisibleCarriage(carriageId)) return;
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            if (sim == null) return;
            ConsistTopology topo = sim.consists().consist(session.trainId).orElse(null);
            if (topo == null || !topo.containsCarriage(carriageId)) return;
            CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
            if (space == null) return;
            Cell checkCell = op instanceof ITrainsDragOp.MoveFreePlace fp
                    ? fp.targetCell()
                    : representativeLocalCell(space);
            if (!canInteractCarriageWorld(player, space, checkCell)) return;

            long baseRev = space.revision();
            ITrainsService.ApplyResult result = ITrainsService.applyDrag(op, sim, null);
            if (result.success() || result.attachmentsMutated()) {
                broadcastSpaceMutations(space, baseRev, result.attachmentsMutated());
                NeoForgeHexieServerState.markSavedDirty();
            }
            return;
        }

        // Static world drag (MoveSticker or MoveFreePlace), strictly scoped to discovered carriage
        Cell expectedOrigin = NeoForgeLevelBlockSpace.toCell(session.anchorPos);
        if (!expectedOrigin.equals(op.staticOrigin())) return;
        ServerLevel level = player.serverLevel();
        NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);

        if (op instanceof ITrainsDragOp.MoveFreePlace moveFp) {
            BlockPos targetPos = NeoForgeLevelBlockSpace.toBlockPos(moveFp.targetCell());
            if (!session.benchArea.contains(targetPos)
                    || !level.isLoaded(targetPos)
                    || !level.mayInteract(player, targetPos)) {
                return;
            }
            ITrainsService.applyDrag(moveFp, space, null);
            return;
        }

        if (op instanceof ITrainsDragOp.MoveSticker moveSticker) {
            // Index only sticker anchors in this assembly bench's capture box, including air anchors.
            for (BlockPos pos : session.benchArea.positions()) {
                space.attachmentsAt(NeoForgeLevelBlockSpace.toCell(pos));
            }
            Optional<AttachmentData> attOpt = space.attachment(moveSticker.stickerId());
            if (attOpt.isEmpty() || !(attOpt.get().payload() instanceof StickerAttachmentPayload sp)) {
                return;
            }
            BlockPos anchorPos = NeoForgeLevelBlockSpace.toBlockPos(sp.anchorCell());
            if (!session.benchArea.contains(anchorPos) || !level.isLoaded(anchorPos)
                    || !level.mayInteract(player, anchorPos)) {
                return;
            }
            ITrainsService.applyDrag(moveSticker, space, null);
        }
    }


    // =========================================================================
    // Server -> Client Senders
    // =========================================================================

    private static void sendOpenSession(ServerPlayer player, ActiveSession session, ITrainsSnapshot.SessionBundle bundle) {
        var open = new ITrainsPacket.Open(bundle, session.benchArea);
        HexieCore.network().sendToPlayer(player.getUUID(), OPEN_SESSION_S2C, ITrainsPacket.encode(session.sessionId, open::write));
    }

    private static void sendApplyResult(
            ServerPlayer player,
            int sessionId,
            int carriageIndex,
            ITrainsService.Action action,
            int appliedMask,
            ITrainsService.ApplyResult result) {
        var applied = new ITrainsPacket.Applied(carriageIndex, action, appliedMask, result);
        HexieCore.network().sendToPlayer(player.getUUID(), APPLY_RESULT_S2C, ITrainsPacket.encode(sessionId, applied::write));
    }

    private static void sendConsistResult(ServerPlayer player, int sessionId, ITrainsConsistOp.Result result) {
        HexieCore.network().sendToPlayer(player.getUUID(), CONSIST_RESULT_S2C,
                ITrainsPacket.encode(sessionId, buf -> writeConsistResultBuf(buf, result)));
    }

    // =========================================================================
    // Session Validation, Cell Extraction & Consist Sync Helpers
    // =========================================================================

    private static boolean isSessionValid(ServerPlayer player, ActiveSession session) {
        if (player == null || player.isRemoved() || !player.isAlive()) return false;
        if (!player.getUUID().equals(session.ownerId)) return false;
        if (player.isSpectator() || !player.mayBuild()) return false;
        if (!(player.getItemInHand(session.hand).getItem() instanceof ITrainsItem)) return false;

        ServerLevel level = player.serverLevel();
        String playerDim = level.dimension().location().toString();
        if (!session.running) {
            return playerDim.equals(session.dimensionId)
                    && session.benchArea != null && session.benchArea.isCurrent(level)
                    && level.isLoaded(session.anchorPos)
                    && level.mayInteract(player, session.anchorPos)
                    && player.distanceToSqr(Vec3.atCenterOf(session.anchorPos)) <= MAX_STATIC_SESSION_DIST_SQR;
        }

        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return false;
        ConsistTopology topo = sim.consists().consist(session.trainId).orElse(null);
        if (topo == null || !topo.isInDimension(playerDim)) return false;

        if (topo.containsCarriage(session.anchorCarriageId)) {
            CarriageBlockSpace anchorSpace = sim.consists().blockSpace(session.anchorCarriageId).orElse(null);
            if (anchorSpace != null
                    && canInteractCarriage(player, anchorSpace, session.anchorLocalCell, REANCHOR_MAX_DIST_SQR)) {
                return true;
            }
        }
        // Re-anchor across visible carriages in the same consist (1:1 CreateiTrainsTarget.stillValid)
        for (UUID cid : session.visibleCarriageIds()) {
            if (!topo.containsCarriage(cid)) continue;
            CarriageBlockSpace space = sim.consists().blockSpace(cid).orElse(null);
            if (space == null) continue;
            Cell rep = representativeLocalCell(space);
            if (canInteractCarriage(player, space, rep, REANCHOR_MAX_DIST_SQR)) {
                session.anchorCarriageId = cid;
                session.anchorLocalCell = rep;
                return true;
            }
        }
        return false;
    }

    private static boolean canInteractCarriage(
            ServerPlayer player, CarriageBlockSpace space, @Nullable Cell localCell, double maxDistSqr) {
        if (!canInteractCarriageWorld(player, space, localCell)) return false;
        Vec anchorWorld = worldPointOf(space, localCell);
        double anchorDistSq = distanceSqr(player.position(), anchorWorld);
        if (anchorDistSq <= maxDistSqr) return true;
        Vec bodyWorld = space.worldPose().position();
        return distanceSqr(player.position(), bodyWorld) <= maxDistSqr;
    }

    private static boolean canInteractCarriageWorld(
            ServerPlayer player, CarriageBlockSpace space, @Nullable Cell localCell) {
        Vec worldPoint = worldPointOf(space, localCell);
        return player.serverLevel().mayInteract(
                player, BlockPos.containing(worldPoint.x(), worldPoint.y(), worldPoint.z()));
    }

    private static Vec worldPointOf(CarriageBlockSpace space, @Nullable Cell localCell) {
        Vec local = localCell != null
                ? new Vec(localCell.x() + 0.5, localCell.y() + 0.5, localCell.z() + 0.5)
                : Vec.ZERO;
        return space.worldPose().transform(local);
    }

    private static double distanceSqr(Vec3 a, Vec b) {
        double dx = a.x - b.x();
        double dy = a.y - b.y();
        double dz = a.z - b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static Cell representativeLocalCell(CarriageBlockSpace space) {
        for (Cell c : space.cells().keySet()) {
            if (c != null) return c;
        }
        return new Cell(0, 0, 0);
    }

    private static @Nullable ConsistTopology resolveTopology(
            TrainSimulationWorld sim, @Nullable UUID trainId, UUID carriageId) {
        if (trainId != null) {
            Optional<ConsistTopology> byTrain = sim.consists().consist(trainId);
            if (byTrain.isPresent()) return byTrain.get();
        }
        return sim.consists().consistOfCarriage(carriageId).orElse(null);
    }

    private static List<TypedCellSnapshot> captureStaticCells(
            ServerLevel level, NeoForgeLevelBlockSpace space, StaticCarriageDiscovery area) {
        List<TypedCellSnapshot> out = new ArrayList<>();
        for (BlockPos pos : area.positions()) {
            if (!level.isLoaded(pos) || level.isEmptyBlock(pos)) continue;
            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            BlockStateData stateData = space.getBlock(cell);
            if (stateData == null || stateData.isAir()) continue;
            BlockState mcState = level.getBlockState(pos);
            boolean markingSurface = mcState.getBlock() instanceof VehicleMarkingSurface;
            boolean passengerDisplay = PassengerDisplayPanel.supports(mcState.getBlock());
            out.add(TypedCellSnapshot.fromBlockState(
                    cell, stateData, space.attachmentsAt(cell), markingSurface, passengerDisplay, List.of()));
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static List<TypedCellSnapshot> extractRunningCells(TrainSimulationWorld sim, UUID carriageId) {
        CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
        if (space == null) return List.of();
        List<TypedCellSnapshot> raw = TypedCellSnapshot.captureSpace(space);
        if (raw.isEmpty()) return raw;
        List<TypedCellSnapshot> enriched = new ArrayList<>(raw.size());
        for (TypedCellSnapshot snap : raw) {
            ResourceLocation rl = ResourceLocation.tryBuild(snap.blockId().namespace(), snap.blockId().path());
            Block block = rl != null ? BuiltInRegistries.BLOCK.getOptional(rl).orElse(null) : null;
            boolean markingSurface = block instanceof VehicleMarkingSurface;
            boolean passengerDisplay = PassengerDisplayPanel.supports(block);
            enriched.add(snap.withFlags(markingSurface, passengerDisplay));
        }
        return List.copyOf(enriched);
    }

    private static RenderPose resolveRunningRenderPose(TrainSimulationWorld sim, UUID carriageId) {
        CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
        if (space == null) return RenderPose.IDENTITY;
        Pose pose = space.worldPose();
        if (pose == null) return RenderPose.IDENTITY;
        return RenderPose.rigid(
                pose.position(),
                new Quat(pose.rotation().x(), pose.rotation().y(), pose.rotation().z(), pose.rotation().w()));
    }

    private static void broadcastSpaceMutations(
            CarriageBlockSpace space, long baseRev, boolean attachmentsMutated) {
        if (space == null) return;
        // Attachment-only writes still advance the revision, even with no changed cells.
        NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev);
        if (attachmentsMutated) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
        }
    }

    private static void displayApplyFeedback(
            ServerPlayer player, ITrainsService.ApplyResult result, int carriageIndex, int totalCarriages) {
        Component msg = formatApplyResultMessage(result, carriageIndex, totalCarriages);
        ChatFormatting style;
        if (result.isBogeyOffsetFailed()) {
            style = ChatFormatting.RED;
        } else if (result.affectedCells() > 0 || result.bogeysMutated() || result.attachmentsMutated()) {
            style = ChatFormatting.GREEN;
        } else {
            style = ChatFormatting.YELLOW;
        }
        player.displayClientMessage(msg.copy().withStyle(style), true);
    }

    // Kept for clients and add-ons that embed these fields in larger messages.
    public static void writeSessionBundleBuf(FriendlyByteBuf buf, ITrainsSnapshot.SessionBundle bundle) {
        ITrainsPacket.writeSessionBundleBuf(buf, bundle);
    }

    public static ITrainsSnapshot.SessionBundle readSessionBundleBuf(FriendlyByteBuf buf) {
        return ITrainsPacket.readSessionBundleBuf(buf);
    }

    public static void writeConsistResultBuf(FriendlyByteBuf buf, ITrainsConsistOp.Result result) {
        ITrainsPacket.writeConsistResultBuf(buf, result);
    }

    public static ITrainsConsistOp.Result readConsistResultBuf(FriendlyByteBuf buf) {
        return ITrainsPacket.readConsistResultBuf(buf);
    }

    public static void writeDragOpBuf(FriendlyByteBuf buf, ITrainsDragOp op) {
        ITrainsPacket.writeDragOpBuf(buf, op);
    }

    public static ITrainsDragOp readDragOpBuf(FriendlyByteBuf buf) {
        return ITrainsPacket.readDragOpBuf(buf);
    }

    @FunctionalInterface
    private interface SessionHandler<T> {
        void handle(ServerPlayer player, ActiveSession session, T message);
    }

    private static <T> void registerC2S(
            PacketId id, Function<FriendlyByteBuf, T> reader, SessionHandler<T> handler) {
        HexieCore.network().register(PacketDirection.C2S, id, (ctx, payload) -> {
            UUID senderId = ctx.senderPlayerId().orElse(null);
            if (senderId == null) return;
            ActiveSession session = ACTIVE_SESSIONS.get(senderId);
            if (session == null) return;
            ServerPlayer player = resolvePlayer(senderId);
            if (player == null) return;
            ITrainsPacket<T> packet = decode(id, payload, reader);
            if (packet == null || packet.sessionId() != session.sessionId) return;
            // A player must still be able to close a session after moving out of range.
            if (!id.equals(CLOSE_SESSION_C2S) && !isSessionValid(player, session)) return;
            handler.handle(player, session, packet.body());
        });
    }

    private static <T> void registerS2C(
            PacketId id, Function<FriendlyByteBuf, T> reader, BiConsumer<Integer, T> receiver) {
        HexieCore.network().register(PacketDirection.S2C, id, (ctx, payload) -> {
            ITrainsPacket<T> packet = decode(id, payload, reader);
            if (packet != null) receiver.accept(packet.sessionId(), packet.body());
        });
    }

    private static <T> @Nullable ITrainsPacket<T> decode(
            PacketId id, byte[] payload, Function<FriendlyByteBuf, T> reader) {
        try {
            return ITrainsPacket.decode(payload, reader);
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains packet {}", id.path(), ex);
            return null;
        }
    }

    private static @Nullable ServerPlayer resolvePlayer(UUID playerId) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(playerId);
    }

    private static final class ActiveSession {
        final ITrainsLayoutEditor layout = new ITrainsLayoutEditor();
        final int sessionId;
        final UUID ownerId;
        final InteractionHand hand;
        final boolean running;

        // Static session fields
        final @Nullable String dimensionId;
        final @Nullable BlockPos anchorPos;
        final @Nullable StaticCarriageDiscovery benchArea;

        // Running session fields
        final @Nullable UUID trainId;
        final @Nullable UUID initialClickedCarriageId;
        final @Nullable Cell initialClickedCell;
        final int windowStart;
        final boolean uiOrderReversed;
        UUID anchorCarriageId;
        Cell anchorLocalCell;
        List<UUID> fullUiOrder;
        int visibleCount;

        private ActiveSession(
                int sessionId,
                UUID ownerId,
                InteractionHand hand,
                boolean running,
                @Nullable String dimensionId,
                @Nullable BlockPos anchorPos,
                @Nullable StaticCarriageDiscovery benchArea,
                @Nullable UUID trainId,
                @Nullable UUID anchorCarriageId,
                @Nullable Cell anchorLocalCell,
                @Nullable Cell initialClickedCell,
                List<UUID> fullUiOrder,
                int windowStart,
                int visibleCount,
                boolean uiOrderReversed) {
            this.sessionId = sessionId;
            this.ownerId = ownerId;
            this.hand = hand;
            this.running = running;
            this.dimensionId = dimensionId;
            this.anchorPos = anchorPos;
            this.benchArea = benchArea;
            this.trainId = trainId;
            this.initialClickedCarriageId = anchorCarriageId;
            this.initialClickedCell = initialClickedCell;
            this.anchorCarriageId = anchorCarriageId;
            this.anchorLocalCell = anchorLocalCell;
            this.fullUiOrder = fullUiOrder;
            this.windowStart = windowStart;
            this.visibleCount = visibleCount;
            this.uiOrderReversed = uiOrderReversed;
        }

        static ActiveSession forStatic(
                int sessionId,
                UUID ownerId,
                InteractionHand hand,
                String dimensionId,
                BlockPos anchorPos,
                StaticCarriageDiscovery benchArea) {
            return new ActiveSession(
                    sessionId, ownerId, hand, false, dimensionId, anchorPos, benchArea,
                    null, null, null, null, List.of(), 0, 1, false);
        }

        static ActiveSession forRunning(
                int sessionId,
                UUID ownerId,
                InteractionHand hand,
                UUID trainId,
                UUID clickedCarriageId,
                Cell anchorLocalCell,
                @Nullable Cell initialClickedCell,
                List<UUID> fullUiOrder,
                int windowStart,
                int visibleCount,
                boolean uiOrderReversed) {
            return new ActiveSession(
                    sessionId, ownerId, hand, true, null, null, null,
                    trainId, clickedCarriageId, anchorLocalCell, initialClickedCell,
                    List.copyOf(fullUiOrder), windowStart, visibleCount, uiOrderReversed);
        }

        List<UUID> visibleCarriageIds() {
            if (!running || fullUiOrder.isEmpty() || visibleCount <= 0) return List.of();
            int start = Math.max(0, Math.min(windowStart, fullUiOrder.size()));
            int end = Math.min(fullUiOrder.size(), start + visibleCount);
            return start < end ? fullUiOrder.subList(start, end) : List.of();
        }

        @Nullable UUID visibleCarriageAt(int localIndex) {
            List<UUID> vis = visibleCarriageIds();
            return (localIndex >= 0 && localIndex < vis.size()) ? vis.get(localIndex) : null;
        }

        boolean containsVisibleCarriage(UUID carriageId) {
            return carriageId != null && visibleCarriageIds().contains(carriageId);
        }
    }
}
