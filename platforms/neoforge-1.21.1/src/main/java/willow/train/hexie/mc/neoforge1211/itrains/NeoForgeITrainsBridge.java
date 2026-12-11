package willow.train.hexie.mc.neoforge1211.itrains;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.panel.ITrainsCouplerEnd;
import willow.train.hexie.base.panel.ITrainsPresets;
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
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsConsistController;
import willow.train.hexie.itrains.ITrainsConsistOp;
import willow.train.hexie.itrains.ITrainsDragOp;
import willow.train.hexie.itrains.ITrainsService;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.itrains.ITrainsTemplateModel;
import willow.train.hexie.itrains.TypedCellSnapshot;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.network.NeoForgeNetworkChannel;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel.PassengerDisplayHost;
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
    private static final int MAX_EXTRA_FACETS = 32;
    private static final int MAX_EXTRA_FACET_ENTRIES = 64;
    private static final int MAX_CONSIST_MSG_ARGS = 8;

    public static final PacketId OPEN_RUNNING_C2S = PacketId.hexie("itrains/open_running");
    public static final PacketId OPEN_SESSION_S2C = PacketId.hexie("itrains/open_session");
    public static final PacketId APPLY_C2S = PacketId.hexie("itrains/apply");
    public static final PacketId APPLY_RESULT_S2C = PacketId.hexie("itrains/apply_result");
    public static final PacketId CONSIST_OP_C2S = PacketId.hexie("itrains/consist_op");
    public static final PacketId CONSIST_RESULT_S2C = PacketId.hexie("itrains/consist_result");
    public static final PacketId DRAG_C2S = PacketId.hexie("itrains/drag");
    public static final PacketId CLOSE_SESSION_C2S = PacketId.hexie("itrains/close_session");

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
    private static volatile ClientSessionReceiver clientSessionReceiver = (id, bundle) -> {};
    private static volatile ClientApplyResultReceiver clientApplyResultReceiver = (id, idx, act, mask, res) -> {};
    private static volatile ClientConsistResultReceiver clientConsistResultReceiver = (id, res) -> {};

    private NeoForgeITrainsBridge() {}

    // =========================================================================
    // Registration & Client Callback Hooks
    // =========================================================================

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        registerC2S(OPEN_RUNNING_C2S, NeoForgeITrainsBridge::handleOpenRunning);
        registerC2S(APPLY_C2S, NeoForgeITrainsBridge::handleApply);
        registerC2S(CONSIST_OP_C2S, NeoForgeITrainsBridge::handleConsistOp);
        registerC2S(DRAG_C2S, NeoForgeITrainsBridge::handleDrag);
        registerC2S(CLOSE_SESSION_C2S, NeoForgeITrainsBridge::handleCloseSession);

        HexieCore.network().register(PacketDirection.S2C, OPEN_SESSION_S2C,
                (ctx, payload) -> handleOpenSessionClient(payload));
        HexieCore.network().register(PacketDirection.S2C, APPLY_RESULT_S2C,
                (ctx, payload) -> handleApplyResultClient(payload));
        HexieCore.network().register(PacketDirection.S2C, CONSIST_RESULT_S2C,
                (ctx, payload) -> handleConsistResultClient(payload));

        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, NeoForgeITrainsBridge::onRightClickBlockOffhand);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent ev) -> {
            if (ev.getEntity() instanceof ServerPlayer sp) {
                ACTIVE_SESSIONS.remove(sp.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent ev) -> clearServerState());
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

    public static int activeClientSessionId() {
        return activeClientSessionId;
    }

    public static void clearClientState() {
        activeClientSessionId = 0;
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

        StaticCarriageDiscovery.Result discovered = StaticCarriageDiscovery.discover(level, clickedPos);
        if (discovered.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable(ITrainsService.STATUS_NOT_A_CARRIAGE)
                            .withStyle(ChatFormatting.YELLOW),
                    true);
            return false;
        }

        NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
        List<TypedCellSnapshot> cells = captureStaticCells(level, space, discovered.blocks());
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
                discovered.blocks());
        ACTIVE_SESSIONS.put(player.getUUID(), session);
        sendOpenSession(player, sessionId, bundle);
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
                "",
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
        sendOpenSession(player, sessionId, bundle);
        return true;
    }

    /**
     * Prevents interactive static blocks (doors, windows, seats, signs) from consuming an empty
     * main-hand click before an off-hand {@link ITrainsItem} can open the carriage board.
     */
    private static void onRightClickBlockOffhand(PlayerInteractEvent.RightClickBlock event) {
        var player = event.getEntity();
        if (player == null || player.isSpectator() || !player.mayBuild()) return;
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!player.getMainHandItem().isEmpty()
                || !(player.getOffhandItem().getItem() instanceof ITrainsItem)) {
            return;
        }
        var level = event.getLevel();
        if (level != player.level()) return;
        event.setCanceled(true);
        if (level.isClientSide) {
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            return;
        }
        if (player instanceof ServerPlayer serverPlayer && level instanceof ServerLevel sl) {
            boolean opened = openStatic(serverPlayer, sl, event.getPos(), InteractionHand.OFF_HAND);
            event.setCancellationResult(opened
                    ? net.minecraft.world.InteractionResult.CONSUME
                    : net.minecraft.world.InteractionResult.FAIL);
        } else {
            event.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);
        }
    }

    // =========================================================================
    // Client -> Server Senders (Consumed by Z9A-C13 ITrainsScreen & ConsistBar)
    // =========================================================================

    public static void sendOpenRunning(
            @Nullable UUID trainId,
            UUID carriageId,
            @Nullable Cell clickedCell,
            InteractionHand hand) {
        if (carriageId == null) return;
        byte[] payload = encode(buf -> {
            writeOptionalUuidBuf(buf, trainId);
            buf.writeUUID(carriageId);
            buf.writeBoolean(clickedCell != null);
            if (clickedCell != null) {
                writeCellBuf(buf, clickedCell);
            }
            buf.writeBoolean(hand == InteractionHand.OFF_HAND);
        });
        HexieCore.network().sendToServer(OPEN_RUNNING_C2S, payload);
    }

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
        ITrainsService.Action safeAction = action == null ? ITrainsService.Action.APPLY_SINGLE : action;
        ITrainsTemplateModel cleanData = (data == null ? ITrainsTemplateModel.DEFAULT : data).sanitized();
        int cleanMask = categoryMask & ITrainsCategory.ALL_MASK;
        byte[] payload = encode(buf -> {
            buf.writeVarInt(sessionId);
            buf.writeVarInt(Math.max(0, carriageIndex));
            buf.writeEnum(safeAction);
            ITrainsTemplateNbtCodec.writeBuf(buf, cleanData);
            buf.writeVarInt(cleanMask);
            writeExtraFacetMapBuf(buf, extraFacets);
        });
        HexieCore.network().sendToServer(APPLY_C2S, payload);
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
        byte[] payload = encode(buf -> {
            buf.writeVarInt(sessionId);
            writeConsistRequestBuf(buf, request);
        });
        HexieCore.network().sendToServer(CONSIST_OP_C2S, payload);
    }

    public static void sendDrag(int sessionId, ITrainsDragOp op) {
        if (op == null || !op.isValid()) return;
        byte[] payload = encode(buf -> {
            buf.writeVarInt(sessionId);
            writeDragOpBuf(buf, op);
        });
        HexieCore.network().sendToServer(DRAG_C2S, payload);
    }

    public static void sendCloseSession(int sessionId) {
        if (sessionId <= 0) return;
        if (activeClientSessionId == sessionId) {
            activeClientSessionId = 0;
        }
        byte[] payload = encode(buf -> buf.writeVarInt(sessionId));
        HexieCore.network().sendToServer(CLOSE_SESSION_C2S, payload);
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

    private static void handleOpenRunning(ServerPlayer player, byte[] payload) {
        UUID trainId;
        UUID carriageId;
        Cell clickedCell;
        InteractionHand hand;
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            trainId = readOptionalUuidBuf(buf);
            carriageId = buf.readUUID();
            clickedCell = buf.readBoolean() ? readCellBuf(buf) : null;
            hand = buf.readBoolean() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains open_running packet from {}", player.getGameProfile().getName(), ex);
            return;
        }
        openRunning(player, trainId, carriageId, clickedCell, hand);
    }

    private static void handleApply(ServerPlayer player, byte[] payload) {
        int sessionId;
        int carriageIndex;
        ITrainsService.Action action;
        ITrainsTemplateModel data;
        int categoryMask;
        Map<String, Map<String, String>> extraFacets;
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            sessionId = buf.readVarInt();
            carriageIndex = Math.max(0, buf.readVarInt());
            action = buf.readEnum(ITrainsService.Action.class);
            data = ITrainsTemplateNbtCodec.readBuf(buf);
            categoryMask = buf.readVarInt() & ITrainsCategory.ALL_MASK;
            extraFacets = readExtraFacetMapBuf(buf);
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains apply packet from {}", player.getGameProfile().getName(), ex);
            return;
        }

        ActiveSession session = ACTIVE_SESSIONS.get(player.getUUID());
        if (session == null || session.sessionId != sessionId || !isSessionValid(player, session)) {
            return;
        }

        ITrainsTemplateModel cleanData = data.sanitized();
        if (action == ITrainsService.Action.SAVE_TEMPLATE) {
            ItemStack held = player.getItemInHand(session.hand);
            if (!(held.getItem() instanceof ITrainsItem)) return;
            ITrainsTemplateNbtCodec.writeItemTemplate(held, cleanData);
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
            NeoForgeNetworkChannel.syncHeldItemAfterInteraction(player, session.hand);
            player.displayClientMessage(
                    Component.translatable(ITrainsService.STATUS_TEMPLATE_SAVED).withStyle(ChatFormatting.GREEN),
                    true);
            sendApplyResult(player, sessionId, carriageIndex, action, 0,
                    ITrainsService.ApplyResult.applied(0, 0, false, false, ITrainsService.STATUS_TEMPLATE_SAVED, ""));
            return;
        }

        if (!session.running) {
            if (carriageIndex != 0) return;
            ServerLevel level = player.serverLevel();
            NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
            List<TypedCellSnapshot> liveCells = captureStaticCells(level, space, session.discoveredBlocks);
            ITrainsService.ApplyResult result = ITrainsService.applyToBlockSpace(
                    space,
                    liveCells,
                    NeoForgeLevelBlockSpace.toCell(session.anchorPos),
                    cleanData,
                    categoryMask,
                    extraFacets,
                    HexieCore.bogeys(),
                    HexieCore.panelFramework(),
                    null);
            displayApplyFeedback(player, result, 0, 1);
            sendApplyResult(player, sessionId, 0, ITrainsService.Action.APPLY_SINGLE, categoryMask, result);
            return;
        }

        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        ConsistTopology topo = sim.consists().consist(session.trainId).orElse(null);
        if (topo == null) return;

        if (action == ITrainsService.Action.APPLY_CONSIST) {
            handleRunningConsistApply(player, sim, topo, session, cleanData, categoryMask, extraFacets);
        } else {
            handleRunningSingleApply(player, sim, topo, session, carriageIndex, cleanData, categoryMask, extraFacets);
        }
    }

    private static void handleRunningSingleApply(
            ServerPlayer player,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            ActiveSession session,
            int carriageIndex,
            ITrainsTemplateModel cleanData,
            int categoryMask,
            Map<String, Map<String, String>> extraFacets) {
        UUID targetId = session.visibleCarriageAt(carriageIndex);
        if (targetId == null || !topo.containsCarriage(targetId)) return;

        CarriageBlockSpace space = sim.consists().blockSpace(targetId).orElse(null);
        if (space == null) return;
        Cell anchor = targetId.equals(session.initialClickedCarriageId) && session.initialClickedCell != null
                ? session.initialClickedCell
                : representativeLocalCell(space);
        if (!canInteractCarriageWorld(player, space, anchor)) return;

        long baseRev = space.revision();
        Cell clickedCell = targetId.equals(session.initialClickedCarriageId) ? session.initialClickedCell : null;
        ITrainsService.ApplyResult result = ITrainsService.applyToRunningCarriage(
                targetId,
                clickedCell,
                Face.NORTH,
                cleanData,
                categoryMask,
                extraFacets,
                sim,
                cid -> extractRunningCells(sim, cid),
                null,
                HexieCore.bogeys(),
                HexieCore.panelFramework());

        broadcastSpaceMutations(space, baseRev, result.attachmentsMutated());
        if (result.bogeysMutated()) {
            NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
        }
        if (result.success() || result.bogeysMutated() || result.attachmentsMutated()) {
            NeoForgeHexieServerState.markSavedDirty();
        }

        displayApplyFeedback(player, result, carriageIndex, session.visibleCount);
        sendApplyResult(player, session.sessionId, carriageIndex, ITrainsService.Action.APPLY_SINGLE, categoryMask, result);
    }

    private static void handleRunningConsistApply(
            ServerPlayer player,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            ActiveSession session,
            ITrainsTemplateModel cleanData,
            int categoryMask,
            Map<String, Map<String, String>> extraFacets) {
        List<UUID> visible = session.visibleCarriageIds();
        List<UUID> targets = new ArrayList<>(visible.size());
        Map<UUID, Long> baseRevs = new LinkedHashMap<>(visible.size());
        Map<UUID, List<BodyCells.AnchoredAttachment>> prevAttachments = new LinkedHashMap<>(visible.size());

        for (UUID cid : visible) {
            if (!topo.containsCarriage(cid)) continue;
            CarriageBlockSpace space = sim.consists().blockSpace(cid).orElse(null);
            if (space == null) continue;
            if (!canInteractCarriageWorld(player, space, representativeLocalCell(space))) continue;
            targets.add(cid);
            baseRevs.put(cid, space.revision());
            prevAttachments.put(cid, space.anchoredAttachments());
        }
        if (targets.isEmpty()) {
            ITrainsService.ApplyResult empty = ITrainsService.ApplyResult.noTargets();
            displayApplyFeedback(player, empty, -1, 1);
            sendApplyResult(player, session.sessionId, 0, ITrainsService.Action.APPLY_CONSIST, categoryMask, empty);
            return;
        }

        ITrainsService.ApplyResult result = ITrainsService.applyToConsist(
                session.trainId,
                targets,
                cid -> Face.NORTH,
                session.windowStart,
                cleanData,
                categoryMask,
                extraFacets,
                sim,
                cid -> extractRunningCells(sim, cid),
                null,
                HexieCore.bogeys(),
                HexieCore.panelFramework());

        for (UUID cid : targets) {
            CarriageBlockSpace space = sim.consists().blockSpace(cid).orElse(null);
            if (space == null) continue;
            long baseRev = baseRevs.getOrDefault(cid, space.revision());
            boolean carAttachmentsChanged = result.attachmentsMutated()
                    && !prevAttachments.getOrDefault(cid, List.of()).equals(space.anchoredAttachments());
            broadcastSpaceMutations(space, baseRev, carAttachmentsChanged);
        }
        if (result.bogeysMutated()) {
            NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
        }
        if (result.success() || result.bogeysMutated() || result.attachmentsMutated()) {
            NeoForgeHexieServerState.markSavedDirty();
        }

        displayApplyFeedback(player, result, -1, 1);
        sendApplyResult(player, session.sessionId, 0, ITrainsService.Action.APPLY_CONSIST, categoryMask, result);
    }

    private static void handleConsistOp(ServerPlayer player, byte[] payload) {
        int sessionId;
        ITrainsConsistOp.Request req;
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            sessionId = buf.readVarInt();
            req = readConsistRequestBuf(buf);
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains consist packet from {}", player.getGameProfile().getName(), ex);
            return;
        }

        ActiveSession session = ACTIVE_SESSIONS.get(player.getUUID());
        if (session == null || session.sessionId != sessionId || !isSessionValid(player, session)) {
            return;
        }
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

    private static void handleDrag(ServerPlayer player, byte[] payload) {
        int sessionId;
        ITrainsDragOp op;
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            sessionId = buf.readVarInt();
            op = readDragOpBuf(buf);
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains drag packet from {}", player.getGameProfile().getName(), ex);
            return;
        }

        if (op == null || !op.isValid()) return;
        ActiveSession session = ACTIVE_SESSIONS.get(player.getUUID());
        if (session == null || session.sessionId != sessionId || !isSessionValid(player, session)) {
            return;
        }
        if (op.running() != session.running) return;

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
            broadcastSpaceMutations(space, baseRev, result.attachmentsMutated());
            if (result.success() || result.attachmentsMutated()) {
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
            if (!session.discoveredBlocks.contains(targetPos)
                    || !level.isLoaded(targetPos)
                    || !level.mayInteract(player, targetPos)) {
                return;
            }
            ITrainsService.applyDrag(moveFp, space, null);
            return;
        }

        if (op instanceof ITrainsDragOp.MoveSticker moveSticker) {
            // Seed NeoForgeLevelBlockSpace's transient sticker index strictly from this carriage's cells
            // and outside coplanar touching stickers so arbitrary world stickers cannot be dragged.
            for (Cell c : session.discoveredCells) {
                space.attachmentsAt(c);
            }
            space.touchingAttachmentsOutside(session.discoveredCells);
            Optional<AttachmentData> attOpt = space.attachment(moveSticker.stickerId());
            if (attOpt.isEmpty() || !(attOpt.get().payload() instanceof StickerAttachmentPayload sp)) {
                return;
            }
            BlockPos anchorPos = NeoForgeLevelBlockSpace.toBlockPos(sp.anchorCell());
            if (!level.isLoaded(anchorPos) || !level.mayInteract(player, anchorPos)) {
                return;
            }
            ITrainsService.applyDrag(moveSticker, space, null);
        }
    }

    private static void handleCloseSession(ServerPlayer player, byte[] payload) {
        int sessionId;
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            sessionId = buf.readVarInt();
        } catch (RuntimeException ex) {
            return;
        }
        ActiveSession current = ACTIVE_SESSIONS.get(player.getUUID());
        if (current != null && current.sessionId == sessionId) {
            ACTIVE_SESSIONS.remove(player.getUUID(), current);
        }
    }

    // =========================================================================
    // Client S2C Packet Handlers
    // =========================================================================

    private static void handleOpenSessionClient(byte[] payload) {
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            int sessionId = buf.readVarInt();
            ITrainsSnapshot.SessionBundle bundle = readSessionBundleBuf(buf);
            activeClientSessionId = sessionId;
            clientSessionReceiver.onOpenSession(sessionId, bundle);
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains open_session packet", ex);
        }
    }

    private static void handleApplyResultClient(byte[] payload) {
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            int sessionId = buf.readVarInt();
            int carriageIndex = Math.max(0, buf.readVarInt());
            ITrainsService.Action action = buf.readEnum(ITrainsService.Action.class);
            int appliedMask = buf.readVarInt() & ITrainsCategory.ALL_MASK;
            ITrainsService.ApplyResult result = readApplyResultBuf(buf);
            clientApplyResultReceiver.onApplyResult(sessionId, carriageIndex, action, appliedMask, result);
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains apply_result packet", ex);
        }
    }

    private static void handleConsistResultClient(byte[] payload) {
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
            int sessionId = buf.readVarInt();
            ITrainsConsistOp.Result result = readConsistResultBuf(buf);
            clientConsistResultReceiver.onConsistResult(sessionId, result);
        } catch (RuntimeException ex) {
            LOGGER.warn("Malformed iTrains consist_result packet", ex);
        }
    }

    // =========================================================================
    // Server -> Client Senders
    // =========================================================================

    private static void sendOpenSession(ServerPlayer player, int sessionId, ITrainsSnapshot.SessionBundle bundle) {
        byte[] payload = encode(buf -> {
            buf.writeVarInt(sessionId);
            writeSessionBundleBuf(buf, bundle);
        });
        HexieCore.network().sendToPlayer(player.getUUID(), OPEN_SESSION_S2C, payload);
    }

    private static void sendApplyResult(
            ServerPlayer player,
            int sessionId,
            int carriageIndex,
            ITrainsService.Action action,
            int appliedMask,
            ITrainsService.ApplyResult result) {
        byte[] payload = encode(buf -> {
            buf.writeVarInt(sessionId);
            buf.writeVarInt(Math.max(0, carriageIndex));
            buf.writeEnum(action == null ? ITrainsService.Action.APPLY_SINGLE : action);
            buf.writeVarInt(appliedMask & ITrainsCategory.ALL_MASK);
            writeApplyResultBuf(buf, result);
        });
        HexieCore.network().sendToPlayer(player.getUUID(), APPLY_RESULT_S2C, payload);
    }

    private static void sendConsistResult(ServerPlayer player, int sessionId, ITrainsConsistOp.Result result) {
        byte[] payload = encode(buf -> {
            buf.writeVarInt(sessionId);
            writeConsistResultBuf(buf, result);
        });
        HexieCore.network().sendToPlayer(player.getUUID(), CONSIST_RESULT_S2C, payload);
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
            ServerLevel level, NeoForgeLevelBlockSpace space, Collection<BlockPos> positions) {
        if (positions == null || positions.isEmpty()) return List.of();
        List<TypedCellSnapshot> out = new ArrayList<>(positions.size());
        for (BlockPos pos : positions) {
            if (pos == null || !level.isLoaded(pos)) continue;
            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            BlockStateData stateData = space.getBlock(cell);
            if (stateData == null || stateData.isAir()) continue;
            BlockState mcState = level.getBlockState(pos);
            boolean markingSurface = mcState.getBlock() instanceof VehicleMarkingSurface;
            BlockEntity be = level.getBlockEntity(pos);
            boolean passengerDisplay = be instanceof PassengerDisplayHost;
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
            boolean passengerDisplay = markingSurface || "passenger_panel".equals(snap.blockId().path());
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
        List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
        if (!changes.isEmpty() && space.revision() > baseRev) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                    space.spaceId(), baseRev, space.revision(), changes);
        }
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

    // =========================================================================
    // Pure Binary Wire Codecs for :core iTrains DTOs (ZERO SNBT)
    // =========================================================================

    public static void writeSessionBundleBuf(FriendlyByteBuf buf, ITrainsSnapshot.SessionBundle bundle) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(bundle, "bundle");
        writeConsistSummaryBuf(buf, bundle.consist());
        List<ITrainsSnapshot.CarriageSnapshot> carriages = bundle.carriages();
        buf.writeVarInt(carriages.size());
        for (ITrainsSnapshot.CarriageSnapshot car : carriages) {
            writeCarriageSnapshotBuf(buf, car);
        }
        ITrainsTemplateModel tpl = bundle.itemTemplate();
        buf.writeBoolean(tpl != null);
        if (tpl != null) {
            ITrainsTemplateNbtCodec.writeBuf(buf, tpl);
        }
    }

    public static ITrainsSnapshot.SessionBundle readSessionBundleBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        ITrainsSnapshot.ConsistSummary consist = readConsistSummaryBuf(buf);
        int count = Math.max(1, Math.min(ITrainsSnapshot.MAX_CARRIAGES, buf.readVarInt()));
        List<ITrainsSnapshot.CarriageSnapshot> carriages = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            carriages.add(readCarriageSnapshotBuf(buf));
        }
        ITrainsTemplateModel tpl = buf.readBoolean() ? ITrainsTemplateNbtCodec.readBuf(buf) : null;
        return new ITrainsSnapshot.SessionBundle(consist, carriages, tpl);
    }

    public static void writeConsistResultBuf(FriendlyByteBuf buf, ITrainsConsistOp.Result result) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(result, "result");
        buf.writeBoolean(result.success());
        buf.writeEnum(result.action());
        buf.writeEnum(result.errorCode());
        buf.writeVarInt(result.fromIndex());
        buf.writeVarInt(result.toIndex());
        buf.writeVarInt(result.activeIndex());
        buf.writeBoolean(result.trainStopped());
        buf.writeUtf(result.messageKey(), 128);
        List<String> args = result.messageArgs();
        int argCount = Math.min(MAX_CONSIST_MSG_ARGS, args.size());
        buf.writeVarInt(argCount);
        for (int i = 0; i < argCount; i++) {
            buf.writeUtf(args.get(i), 128);
        }
        List<ITrainsConsistOp.CarriageEnds> ends = result.updatedEnds();
        int endCount = Math.min(ITrainsSnapshot.MAX_CARRIAGES, ends.size());
        buf.writeVarInt(endCount);
        for (int i = 0; i < endCount; i++) {
            writeCouplerEndBuf(buf, ends.get(i).leftEnd());
            writeCouplerEndBuf(buf, ends.get(i).rightEnd());
        }
    }

    public static ITrainsConsistOp.Result readConsistResultBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        boolean success = buf.readBoolean();
        ITrainsConsistOp.Action action = buf.readEnum(ITrainsConsistOp.Action.class);
        ITrainsConsistOp.ErrorCode errorCode = buf.readEnum(ITrainsConsistOp.ErrorCode.class);
        int fromIndex = buf.readVarInt();
        int toIndex = buf.readVarInt();
        int activeIndex = buf.readVarInt();
        boolean trainStopped = buf.readBoolean();
        String messageKey = buf.readUtf(128);
        int argCount = Math.max(0, Math.min(MAX_CONSIST_MSG_ARGS, buf.readVarInt()));
        List<String> args = new ArrayList<>(argCount);
        for (int i = 0; i < argCount; i++) {
            args.add(buf.readUtf(128));
        }
        int endCount = Math.max(0, Math.min(ITrainsSnapshot.MAX_CARRIAGES, buf.readVarInt()));
        List<ITrainsConsistOp.CarriageEnds> ends = new ArrayList<>(endCount);
        for (int i = 0; i < endCount; i++) {
            ITrainsCouplerEnd left = readCouplerEndBuf(buf);
            ITrainsCouplerEnd right = readCouplerEndBuf(buf);
            ends.add(new ITrainsConsistOp.CarriageEnds(left, right));
        }
        return new ITrainsConsistOp.Result(
                success, action, errorCode, fromIndex, toIndex, activeIndex, trainStopped, messageKey, args, ends);
    }

    public static void writeDragOpBuf(FriendlyByteBuf buf, ITrainsDragOp op) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(op, "op");
        boolean isSticker = op instanceof ITrainsDragOp.MoveSticker;
        buf.writeBoolean(isSticker);
        buf.writeBoolean(op.running());
        if (op.running()) {
            buf.writeUUID(op.carriageId());
        } else {
            writeCellBuf(buf, op.staticOrigin());
        }
        if (op instanceof ITrainsDragOp.MoveSticker ms) {
            buf.writeUUID(ms.stickerId());
            buf.writeFloat(ms.offsetU());
            buf.writeFloat(ms.offsetV());
        } else if (op instanceof ITrainsDragOp.MoveFreePlace fp) {
            writeCellBuf(buf, fp.targetCell());
            buf.writeFloat(fp.offsetX());
            buf.writeFloat(fp.offsetY());
            buf.writeFloat(fp.offsetZ());
        }
    }

    public static ITrainsDragOp readDragOpBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        boolean isSticker = buf.readBoolean();
        boolean running = buf.readBoolean();
        UUID carriageId = running ? buf.readUUID() : null;
        Cell staticOrigin = running ? null : readCellBuf(buf);
        if (isSticker) {
            UUID stickerId = buf.readUUID();
            float offsetU = buf.readFloat();
            float offsetV = buf.readFloat();
            return new ITrainsDragOp.MoveSticker(running, carriageId, staticOrigin, stickerId, offsetU, offsetV);
        }
        Cell targetCell = readCellBuf(buf);
        float offsetX = buf.readFloat();
        float offsetY = buf.readFloat();
        float offsetZ = buf.readFloat();
        return new ITrainsDragOp.MoveFreePlace(
                running, carriageId, staticOrigin, targetCell, offsetX, offsetY, offsetZ);
    }

    private static void writeConsistSummaryBuf(FriendlyByteBuf buf, ITrainsSnapshot.ConsistSummary s) {
        writeOptionalUuidBuf(buf, s.trainId());
        buf.writeUtf(s.trainName(), ITrainsSnapshot.MAX_TRAIN_NAME_LEN);
        buf.writeVarInt(s.windowStart());
        buf.writeVarInt(s.totalConsistSize());
        buf.writeVarInt(s.activeIndex());
        buf.writeVarInt(s.clickedIndex());
        buf.writeBoolean(s.supportsConsistEdit());
        buf.writeBoolean(s.trainStopped());
        buf.writeBoolean(s.openedWithOffhand());
        buf.writeBoolean(s.hasBoundaryBeforeFirst());
        if (s.hasBoundaryBeforeFirst()) {
            writeCouplerEndBuf(buf, s.boundaryBeforeFirst());
        }
        buf.writeBoolean(s.hasBoundaryAfterLast());
        if (s.hasBoundaryAfterLast()) {
            writeCouplerEndBuf(buf, s.boundaryAfterLast());
        }
    }

    private static ITrainsSnapshot.ConsistSummary readConsistSummaryBuf(FriendlyByteBuf buf) {
        UUID trainId = readOptionalUuidBuf(buf);
        String trainName = buf.readUtf(ITrainsSnapshot.MAX_TRAIN_NAME_LEN);
        int windowStart = buf.readVarInt();
        int totalConsistSize = buf.readVarInt();
        int activeIndex = buf.readVarInt();
        int clickedIndex = buf.readVarInt();
        boolean supportsConsistEdit = buf.readBoolean();
        boolean trainStopped = buf.readBoolean();
        boolean openedWithOffhand = buf.readBoolean();
        boolean hasLeft = buf.readBoolean();
        ITrainsCouplerEnd left = hasLeft ? readCouplerEndBuf(buf) : ITrainsCouplerEnd.NONE;
        boolean hasRight = buf.readBoolean();
        ITrainsCouplerEnd right = hasRight ? readCouplerEndBuf(buf) : ITrainsCouplerEnd.NONE;
        return new ITrainsSnapshot.ConsistSummary(
                trainId, trainName, windowStart, totalConsistSize, activeIndex, clickedIndex,
                supportsConsistEdit, trainStopped, openedWithOffhand, hasLeft, left, hasRight, right);
    }

    private static void writeCarriageSnapshotBuf(FriendlyByteBuf buf, ITrainsSnapshot.CarriageSnapshot c) {
        buf.writeBoolean(c.running());
        writeOptionalUuidBuf(buf, c.trainId());
        writeOptionalUuidBuf(buf, c.carriageId());
        buf.writeBoolean(c.staticOrigin() != null);
        if (c.staticOrigin() != null) {
            writeCellBuf(buf, c.staticOrigin());
        }
        buf.writeVarInt(c.consistIndex());
        buf.writeEnum(c.role());
        writeStructureBuf(buf, c.structure());
        writeCouplerEndBuf(buf, c.leftEnd());
        writeCouplerEndBuf(buf, c.rightEnd());
        writeTargetCountsBuf(buf, c.counts());
        ITrainsTemplateNbtCodec.writeBuf(buf, c.data());
        List<ITrainsSnapshot.ExtraFacetSnapshot> extras = c.extraFacets();
        int count = Math.min(MAX_EXTRA_FACETS, extras.size());
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            writeExtraFacetSnapshotBuf(buf, extras.get(i));
        }
    }

    private static ITrainsSnapshot.CarriageSnapshot readCarriageSnapshotBuf(FriendlyByteBuf buf) {
        boolean running = buf.readBoolean();
        UUID trainId = readOptionalUuidBuf(buf);
        UUID carriageId = readOptionalUuidBuf(buf);
        Cell staticOrigin = buf.readBoolean() ? readCellBuf(buf) : null;
        int consistIndex = buf.readVarInt();
        ITrainsSnapshot.CarriageRole role = buf.readEnum(ITrainsSnapshot.CarriageRole.class);
        ITrainsSnapshot.CarriageStructure structure = readStructureBuf(buf);
        ITrainsCouplerEnd leftEnd = readCouplerEndBuf(buf);
        ITrainsCouplerEnd rightEnd = readCouplerEndBuf(buf);
        ITrainsSnapshot.TargetCounts counts = readTargetCountsBuf(buf);
        ITrainsTemplateModel data = ITrainsTemplateNbtCodec.readBuf(buf);
        int extraCount = Math.max(0, Math.min(MAX_EXTRA_FACETS, buf.readVarInt()));
        List<ITrainsSnapshot.ExtraFacetSnapshot> extras = new ArrayList<>(extraCount);
        for (int i = 0; i < extraCount; i++) {
            extras.add(readExtraFacetSnapshotBuf(buf));
        }
        return new ITrainsSnapshot.CarriageSnapshot(
                running, trainId, carriageId, staticOrigin, consistIndex, role,
                structure, leftEnd, rightEnd, counts, data, extras);
    }

    private static void writeStructureBuf(FriendlyByteBuf buf, ITrainsSnapshot.CarriageStructure st) {
        buf.writeBoolean(st.running());
        buf.writeBoolean(st.usedSuperGlue());
        buf.writeVarInt(st.scannedBlocks());
        buf.writeVarInt(st.lengthBlocks());
        buf.writeVarInt(st.widthBlocks());
        buf.writeVarInt(st.heightBlocks());
        buf.writeBoolean(st.alongX());
    }

    private static ITrainsSnapshot.CarriageStructure readStructureBuf(FriendlyByteBuf buf) {
        return new ITrainsSnapshot.CarriageStructure(
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readBoolean());
    }

    private static void writeTargetCountsBuf(FriendlyByteBuf buf, ITrainsSnapshot.TargetCounts t) {
        buf.writeVarInt(t.carriageType());
        buf.writeVarInt(t.lacqueredBoard());
        buf.writeVarInt(t.carriageNo());
        buf.writeVarInt(t.trainSpeed());
        buf.writeVarInt(t.modernMarking());
        buf.writeVarInt(t.panelText());
        buf.writeVarInt(t.electronicNumber());
        buf.writeVarInt(t.crh2Head());
        buf.writeVarInt(t.ss7dHead());
        buf.writeVarInt(t.endFace25g());
        buf.writeVarInt(t.mid25z());
        buf.writeVarInt(t.window25z());
        buf.writeVarInt(t.ss7dCarport());
        buf.writeVarInt(t.bogey());
        buf.writeVarInt(t.extraFacets());
    }

    private static ITrainsSnapshot.TargetCounts readTargetCountsBuf(FriendlyByteBuf buf) {
        return new ITrainsSnapshot.TargetCounts(
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt());
    }

    private static void writeCouplerEndBuf(FriendlyByteBuf buf, @Nullable ITrainsCouplerEnd end) {
        ITrainsCouplerEnd safe = end == null ? ITrainsCouplerEnd.NONE : end;
        buf.writeBoolean(safe.present());
        if (safe.present()) {
            buf.writeBoolean(safe.rigid());
            buf.writeBoolean(safe.available());
            buf.writeBoolean(safe.directOnly());
            buf.writeBoolean(safe.hasAdapter());
            buf.writeUtf(safe.model(), ITrainsCouplerEnd.MAX_MODEL_LEN);
            buf.writeUtf(safe.effectiveModel(), ITrainsCouplerEnd.MAX_MODEL_LEN);
        }
    }

    private static ITrainsCouplerEnd readCouplerEndBuf(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return ITrainsCouplerEnd.NONE;
        return new ITrainsCouplerEnd(
                true,
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readUtf(ITrainsCouplerEnd.MAX_MODEL_LEN),
                buf.readUtf(ITrainsCouplerEnd.MAX_MODEL_LEN));
    }

    private static void writeExtraFacetSnapshotBuf(FriendlyByteBuf buf, ITrainsSnapshot.ExtraFacetSnapshot facet) {
        buf.writeUtf(facet.facetId(), 128);
        buf.writeUtf(facet.displayKey(), 128);
        buf.writeVarInt(facet.hitCount());
        writeStringMapBuf(buf, facet.values());
    }

    private static ITrainsSnapshot.ExtraFacetSnapshot readExtraFacetSnapshotBuf(FriendlyByteBuf buf) {
        String facetId = buf.readUtf(128);
        String displayKey = buf.readUtf(128);
        int hitCount = buf.readVarInt();
        Map<String, String> values = readStringMapBuf(buf);
        return new ITrainsSnapshot.ExtraFacetSnapshot(facetId, displayKey, hitCount, values);
    }

    private static void writeExtraFacetMapBuf(
            FriendlyByteBuf buf, @Nullable Map<String, Map<String, String>> facets) {
        if (facets == null || facets.isEmpty()) {
            buf.writeVarInt(0);
            return;
        }
        int count = Math.min(MAX_EXTRA_FACETS, facets.size());
        buf.writeVarInt(count);
        int written = 0;
        for (Map.Entry<String, Map<String, String>> e : facets.entrySet()) {
            if (written++ >= count) break;
            buf.writeUtf(e.getKey() == null ? "" : ITrainsPresets.clean(e.getKey(), 128), 128);
            writeStringMapBuf(buf, e.getValue());
        }
    }

    private static Map<String, Map<String, String>> readExtraFacetMapBuf(FriendlyByteBuf buf) {
        int count = Math.max(0, Math.min(MAX_EXTRA_FACETS, buf.readVarInt()));
        if (count == 0) return Map.of();
        Map<String, Map<String, String>> out = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String facetId = ITrainsPresets.clean(buf.readUtf(128), 128).trim();
            Map<String, String> values = readStringMapBuf(buf);
            if (!facetId.isEmpty()) {
                out.put(facetId, values);
            }
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    private static void writeStringMapBuf(FriendlyByteBuf buf, @Nullable Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            buf.writeVarInt(0);
            return;
        }
        int count = Math.min(MAX_EXTRA_FACET_ENTRIES, values.size());
        buf.writeVarInt(count);
        int written = 0;
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (written++ >= count) break;
            buf.writeUtf(e.getKey() == null ? "" : ITrainsPresets.clean(e.getKey(), 128), 128);
            buf.writeUtf(
                    e.getValue() == null ? "" : ITrainsPresets.clean(e.getValue(), ITrainsPresets.MAX_SIGN_TEXT),
                    ITrainsPresets.MAX_SIGN_TEXT);
        }
    }

    private static Map<String, String> readStringMapBuf(FriendlyByteBuf buf) {
        int count = Math.max(0, Math.min(MAX_EXTRA_FACET_ENTRIES, buf.readVarInt()));
        if (count == 0) return Map.of();
        Map<String, String> out = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String k = ITrainsPresets.clean(buf.readUtf(128), 128).trim();
            String v = ITrainsPresets.clean(buf.readUtf(ITrainsPresets.MAX_SIGN_TEXT), ITrainsPresets.MAX_SIGN_TEXT);
            if (!k.isEmpty()) {
                out.put(k, v);
            }
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    private static void writeApplyResultBuf(FriendlyByteBuf buf, ITrainsService.ApplyResult r) {
        ITrainsService.ApplyResult safe = r == null ? ITrainsService.ApplyResult.noTargets() : r;
        buf.writeBoolean(safe.success());
        buf.writeVarInt(safe.affectedCells());
        buf.writeVarInt(safe.appliedCategories());
        buf.writeBoolean(safe.attachmentsMutated());
        buf.writeBoolean(safe.bogeysMutated());
        buf.writeUtf(safe.statusKey(), 128);
        buf.writeUtf(safe.statusArg(), 128);
    }

    private static ITrainsService.ApplyResult readApplyResultBuf(FriendlyByteBuf buf) {
        return new ITrainsService.ApplyResult(
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readUtf(128),
                buf.readUtf(128));
    }

    private static void writeConsistRequestBuf(FriendlyByteBuf buf, ITrainsConsistOp.Request req) {
        writeOptionalUuidBuf(buf, req.trainId());
        writeOptionalUuidBuf(buf, req.carriageId());
        buf.writeEnum(req.action());
        buf.writeVarInt(req.targetIndex());
    }

    private static ITrainsConsistOp.Request readConsistRequestBuf(FriendlyByteBuf buf) {
        UUID trainId = readOptionalUuidBuf(buf);
        UUID carriageId = readOptionalUuidBuf(buf);
        ITrainsConsistOp.Action action = buf.readEnum(ITrainsConsistOp.Action.class);
        int targetIndex = buf.readVarInt();
        return new ITrainsConsistOp.Request(trainId, carriageId, action, targetIndex);
    }

    private static void writeOptionalUuidBuf(FriendlyByteBuf buf, @Nullable UUID id) {
        buf.writeBoolean(id != null);
        if (id != null) buf.writeUUID(id);
    }

    private static @Nullable UUID readOptionalUuidBuf(FriendlyByteBuf buf) {
        return buf.readBoolean() ? buf.readUUID() : null;
    }

    private static void writeCellBuf(FriendlyByteBuf buf, Cell cell) {
        buf.writeInt(cell.x());
        buf.writeInt(cell.y());
        buf.writeInt(cell.z());
    }

    private static Cell readCellBuf(FriendlyByteBuf buf) {
        return new Cell(buf.readInt(), buf.readInt(), buf.readInt());
    }

    // =========================================================================
    // Low-Level Network & Session Utilities
    // =========================================================================

    @FunctionalInterface
    private interface PlayerPacketHandler {
        void handle(ServerPlayer player, byte[] payload);
    }

    private static void registerC2S(PacketId id, PlayerPacketHandler handler) {
        HexieCore.network().register(PacketDirection.C2S, id, (ctx, payload) -> {
            UUID senderId = ctx.senderPlayerId().orElse(null);
            if (senderId == null) return;
            ServerPlayer player = resolvePlayer(senderId);
            if (player != null) {
                handler.handle(player, payload);
            }
        });
    }

    private static @Nullable ServerPlayer resolvePlayer(UUID playerId) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server == null ? null : server.getPlayerList().getPlayer(playerId);
    }

    private static byte[] encode(Consumer<FriendlyByteBuf> writer) {
        ByteBuf raw = Unpooled.buffer();
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(raw);
            writer.accept(buf);
            byte[] bytes = new byte[raw.readableBytes()];
            raw.getBytes(raw.readerIndex(), bytes);
            return bytes;
        } finally {
            raw.release();
        }
    }

    private static final class ActiveSession {
        final int sessionId;
        final UUID ownerId;
        final InteractionHand hand;
        final boolean running;

        // Static session fields
        final @Nullable String dimensionId;
        final @Nullable BlockPos anchorPos;
        final Set<BlockPos> discoveredBlocks;
        final List<Cell> discoveredCells;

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
                Set<BlockPos> discoveredBlocks,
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
            this.discoveredBlocks = discoveredBlocks;
            if (discoveredBlocks.isEmpty()) {
                this.discoveredCells = List.of();
            } else {
                List<Cell> cells = new ArrayList<>(discoveredBlocks.size());
                for (BlockPos p : discoveredBlocks) {
                    cells.add(NeoForgeLevelBlockSpace.toCell(p));
                }
                this.discoveredCells = List.copyOf(cells);
            }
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
                Set<BlockPos> discoveredBlocks) {
            return new ActiveSession(
                    sessionId, ownerId, hand, false, dimensionId, anchorPos, Set.copyOf(discoveredBlocks),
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
                    sessionId, ownerId, hand, true, null, null, Set.of(),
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
