package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.codec.SignageNbtCodec;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeCarriageInteractionAdapter;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.PanelTextData;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/**
 * Pure-V3 Z8 container-validated C2S network boundary ({@code D3-16}) over {@link HexieCore#network()}
 * and {@link SignageProtocol} covering ALL 10 carriage signage editors (both {@link SignageProtocol.StaticTarget}
 * and {@link SignageProtocol.MovingTarget}) plus {@link SignageProtocol#OPEN_MOVING_EDITOR}.
 *
 * <p>Every C2S edit strictly enforces {@code containerMenu instanceof BlockEntityEditMenu},
 * {@code menu.validateSession(player, submit.containerId(), submit.target())} (containerId,
 * live {@code stillValid}, and exact target match), and zero unauthenticated {@code BlockPos}-only writes.
 */
public final class SignageNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Signage-Net");
    private static final SignageToolService TOOL_SERVICE = new SignageToolService();

    // Authoritative PacketIds delegated 1:1 from :core SignageProtocol
    public static final PacketId CARRIAGE_TYPE_SIGN_UPDATE = SignageProtocol.CARRIAGE_TYPE_SIGN_UPDATE;
    public static final PacketId CARRIAGE_NO_SIGN_UPDATE   = SignageProtocol.CARRIAGE_NO_SIGN_UPDATE;
    public static final PacketId LACQUERED_BOARD_UPDATE    = SignageProtocol.LACQUERED_BOARD_UPDATE;
    public static final PacketId TRAIN_SPEED_SIGN_UPDATE   = SignageProtocol.TRAIN_SPEED_SIGN_UPDATE;
    public static final PacketId CARRIAGE_NUMBER_UPDATE    = SignageProtocol.CARRIAGE_NUMBER_UPDATE;
    public static final PacketId PANEL_TEXT_UPDATE         = SignageProtocol.PANEL_TEXT_UPDATE;
    public static final PacketId CARRIAGE_MARKING_UPDATE   = SignageProtocol.CARRIAGE_MARKING_UPDATE;
    public static final PacketId HEAD_NUMBER_UPDATE        = SignageProtocol.HEAD_NUMBER_UPDATE;
    public static final PacketId SS7D_NUMBER_UPDATE        = SignageProtocol.SS7D_NUMBER_UPDATE;
    public static final PacketId END_FACE_25G_UPDATE       = SignageProtocol.END_FACE_25G_UPDATE;
    public static final PacketId OPEN_MOVING_EDITOR        = SignageProtocol.OPEN_MOVING_EDITOR;

    private static volatile boolean registered;

    private SignageNetworkHandlers() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        SignageNbtCodec.registerWithPayloadCodec();

        registerC2S(CARRIAGE_TYPE_SIGN_UPDATE, SignageProtocol.CARRIAGE_TYPE_SIGN_CODEC, SignageNetworkHandlers::handleCarriageTypeSign);
        registerC2S(CARRIAGE_NO_SIGN_UPDATE, SignageProtocol.CARRIAGE_NO_SIGN_CODEC, SignageNetworkHandlers::handleCarriageNoSign);
        registerC2S(LACQUERED_BOARD_UPDATE, SignageProtocol.LACQUERED_BOARD_CODEC, SignageNetworkHandlers::handleLacqueredBoard);
        registerC2S(TRAIN_SPEED_SIGN_UPDATE, SignageProtocol.TRAIN_SPEED_SIGN_CODEC, SignageNetworkHandlers::handleTrainSpeedSign);
        registerC2S(CARRIAGE_NUMBER_UPDATE, SignageProtocol.CARRIAGE_NUMBER_CODEC, SignageNetworkHandlers::handleCarriageNumber);
        registerC2S(PANEL_TEXT_UPDATE, SignageProtocol.PANEL_TEXT_CODEC, SignageNetworkHandlers::handlePanelText);
        registerC2S(CARRIAGE_MARKING_UPDATE, SignageProtocol.CARRIAGE_MARKING_CODEC, SignageNetworkHandlers::handleCarriageMarking);
        registerC2S(HEAD_NUMBER_UPDATE, SignageProtocol.HEAD_NUMBER_CODEC, SignageNetworkHandlers::handleHeadNumber);
        registerC2S(SS7D_NUMBER_UPDATE, SignageProtocol.SS7D_NUMBER_CODEC, SignageNetworkHandlers::handleSs7dNumber);
        registerC2S(END_FACE_25G_UPDATE, SignageProtocol.END_FACE_25G_CODEC, SignageNetworkHandlers::handleEndFace25g);
        registerC2S(OPEN_MOVING_EDITOR, SignageProtocol.OPEN_MOVING_EDITOR_CODEC, SignageNetworkHandlers::handleOpenMovingEditor);
    }

    private static <T> void registerC2S(PacketId id, PacketCodec<T> codec, BiConsumer<ServerPlayer, T> handler) {
        HexieCore.network().register(PacketDirection.C2S, id, (ctx, payload) -> {
            UUID senderId = ctx.senderPlayerId().orElse(null);
            if (senderId == null) return;
            ServerPlayer player = resolvePlayer(senderId);
            if (player == null) return;
            T decoded;
            try {
                decoded = codec.decode(payload);
            } catch (IllegalArgumentException ex) {
                LOGGER.warn("Malformed signage packet {} from {}: {}",
                        id, player.getGameProfile().getName(), ex.getMessage());
                return;
            }
            handler.accept(player, decoded);
        });
    }

    // =========================================================================
    // Client-Side C2S Senders (Canonical SignageProtocol API + Ergonomic Overloads)
    // =========================================================================

    public static void sendCarriageTypeSign(SignageProtocol.CarriageTypeSignSubmit submit) {
        SignageProtocol.sendCarriageTypeSign(HexieCore.network(), submit);
    }

    public static void sendCarriageTypeSignUpdate(int containerId, SignageProtocol.EditTarget target,
                                                  String[] fields, int color) {
        String[] normalized = normalizeFixed(fields, SignageProtocol.CarriageTypeSignSubmit.FIELD_COUNT);
        sendCarriageTypeSign(new SignageProtocol.CarriageTypeSignSubmit(containerId, target, normalized, color));
    }

    public static void sendCarriageTypeSignUpdate(int containerId, BlockPos pos, String[] fields, int color) {
        sendCarriageTypeSignUpdate(containerId, BlockEntityEditMenu.staticTarget(pos), fields, color);
    }

    public static void sendCarriageNoSign(SignageProtocol.CarriageNoSignSubmit submit) {
        SignageProtocol.sendCarriageNoSign(HexieCore.network(), submit);
    }

    public static void sendCarriageNoSignUpdate(int containerId, SignageProtocol.EditTarget target,
                                                String message, int color, boolean left) {
        sendCarriageNoSign(new SignageProtocol.CarriageNoSignSubmit(containerId, target, message, color, left));
    }

    public static void sendCarriageNoSignUpdate(int containerId, BlockPos pos, String message, int color, boolean left) {
        sendCarriageNoSignUpdate(containerId, BlockEntityEditMenu.staticTarget(pos), message, color, left);
    }

    public static void sendLacqueredBoard(SignageProtocol.LacqueredBoardSubmit submit) {
        SignageProtocol.sendLacqueredBoard(HexieCore.network(), submit);
    }

    public static void sendLacqueredBoardUpdate(int containerId, SignageProtocol.EditTarget target,
                                                SignDataModels.LacqueredBoard board) {
        sendLacqueredBoard(new SignageProtocol.LacqueredBoardSubmit(containerId, target, board));
    }

    public static void sendLacqueredBoardUpdate(int containerId, SignageProtocol.EditTarget target, String[] messages,
                                                double xOffset, int beltColor, int textColor, int pinyinColor) {
        SignDataModels.LacqueredBoard board = SignDataModels.LacqueredBoard.ofMessages(
                messages, beltColor, textColor, pinyinColor, xOffset);
        sendLacqueredBoardUpdate(containerId, target, board);
    }

    public static void sendLacqueredBoardUpdate(int containerId, BlockPos pos, String[] messages,
                                                double xOffset, int beltColor, int textColor, int pinyinColor) {
        sendLacqueredBoardUpdate(containerId, BlockEntityEditMenu.staticTarget(pos),
                messages, xOffset, beltColor, textColor, pinyinColor);
    }

    public static void sendTrainSpeedSign(SignageProtocol.TrainSpeedSignSubmit submit) {
        SignageProtocol.sendTrainSpeedSign(HexieCore.network(), submit);
    }

    public static void sendTrainSpeedSignUpdate(int containerId, SignageProtocol.EditTarget target,
                                                String content, int color, float xOffset, float yOffset,
                                                boolean xRevert, boolean yRevert) {
        float safeX = Float.isFinite(xOffset) ? xOffset : 0.0f;
        float safeY = Float.isFinite(yOffset) ? yOffset : 0.0f;
        sendTrainSpeedSign(new SignageProtocol.TrainSpeedSignSubmit(
                containerId, target, content, color, safeX, safeY, xRevert, yRevert));
    }

    public static void sendTrainSpeedSignUpdate(int containerId, BlockPos pos, String content, int color,
                                                float xOffset, float yOffset, boolean xRevert, boolean yRevert) {
        sendTrainSpeedSignUpdate(containerId, BlockEntityEditMenu.staticTarget(pos),
                content, color, xOffset, yOffset, xRevert, yRevert);
    }

    public static void sendCarriageNumber(SignageProtocol.CarriageNumberSubmit submit) {
        SignageProtocol.sendCarriageNumber(HexieCore.network(), submit);
    }

    public static void sendCarriageNumberUpdate(int containerId, SignageProtocol.EditTarget target, String number) {
        sendCarriageNumber(new SignageProtocol.CarriageNumberSubmit(
                containerId, target, PassengerCarriageNumber.sanitize(number)));
    }

    @Deprecated
    public static void sendCarriageNumberUpdate(int containerId, String number) {
        sendCarriageNumberUpdate(containerId, new SignageProtocol.StaticTarget(0, 0, 0), number);
    }

    public static void sendPanelText(SignageProtocol.PanelTextSubmit submit) {
        SignageProtocol.sendPanelText(HexieCore.network(), submit);
    }

    public static void sendPanelTextUpdate(int containerId, SignageProtocol.EditTarget target,
                                           int slot, PanelTextData label) {
        sendPanelText(new SignageProtocol.PanelTextSubmit(
                containerId, target, Math.clamp(slot, 0, 1), label == null ? PanelTextData.EMPTY : label));
    }

    public static void sendPanelTextUpdate(int containerId, SignageProtocol.EditTarget target,
                                           int slot, PanelText label) {
        sendPanelTextUpdate(containerId, target, slot, PanelTextMenu.toCore(label));
    }

    @Deprecated
    public static void sendPanelTextUpdate(int containerId, PanelText label) {
        sendPanelTextUpdate(containerId, new SignageProtocol.StaticTarget(0, 0, 0), 0, label);
    }

    public static void sendCarriageMarking(SignageProtocol.CarriageMarkingSubmit submit) {
        SignageProtocol.sendCarriageMarking(HexieCore.network(), submit);
    }

    public static void sendCarriageMarkingUpdate(int containerId, SignageProtocol.EditTarget target,
                                                 PanelMarkingStyle style, String[] fields, int color, boolean left) {
        PanelMarkingStyle safeStyle = style == null ? PanelMarkingStyle.EMU_3 : style;
        String[] normalized = normalizeFixed(fields, safeStyle.fieldCount());
        sendCarriageMarking(new SignageProtocol.CarriageMarkingSubmit(
                containerId, target, safeStyle, normalized, color, left));
    }

    public static void sendCarriageMarkingUpdate(int containerId, BlockPos pos, PanelMarkingStyle style,
                                                 String[] fields, int color, boolean left) {
        sendCarriageMarkingUpdate(containerId, BlockEntityEditMenu.staticTarget(pos), style, fields, color, left);
    }

    public static void sendHeadNumber(SignageProtocol.HeadNumberSubmit submit) {
        SignageProtocol.sendHeadNumber(HexieCore.network(), submit);
    }

    public static void sendHeadNumberUpdate(int containerId, SignageProtocol.EditTarget target, String headNumber) {
        sendHeadNumber(new SignageProtocol.HeadNumberSubmit(containerId, target, headNumber));
    }

    public static void sendSs7dNumber(SignageProtocol.Ss7dNumberSubmit submit) {
        SignageProtocol.sendSs7dNumber(HexieCore.network(), submit);
    }

    public static void sendSs7dNumberUpdate(int containerId, SignageProtocol.EditTarget target,
                                            SignDataModels.Ss7dNumberPlate plate) {
        sendSs7dNumber(new SignageProtocol.Ss7dNumberSubmit(containerId, target, plate));
    }

    public static void sendSs7dNumberUpdate(int containerId, SignageProtocol.EditTarget target,
                                            String digits, String bureau, String depot,
                                            boolean depotVisible, boolean secondEnd) {
        sendSs7dNumberUpdate(containerId, target,
                new SignDataModels.Ss7dNumberPlate(digits, bureau, depot, depotVisible, secondEnd));
    }

    public static void sendEndFace25g(SignageProtocol.EndFace25gSubmit submit) {
        SignageProtocol.sendEndFace25g(HexieCore.network(), submit);
    }

    public static void sendEndFace25gUpdate(int containerId, SignageProtocol.EditTarget target,
                                            SignDataModels.EndFace25gMarkings markings) {
        sendEndFace25g(new SignageProtocol.EndFace25gSubmit(containerId, target, markings));
    }

    public static void sendOpenMovingEditor(SignageProtocol.OpenMovingEditorRequest request) {
        SignageProtocol.sendOpenMovingEditor(HexieCore.network(), request);
    }

    // =========================================================================
    // Server-Side Container-Validated C2S Handlers (All 10 Editors + Moving Open)
    // =========================================================================

    private static void handleCarriageTypeSign(ServerPlayer player, SignageProtocol.CarriageTypeSignSubmit submit) {
        if (!(player.containerMenu instanceof CarriageTypeSignEditMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (submit.target() instanceof SignageProtocol.MovingTarget moving) {
            applyMoving(player, moving, (space, cell) -> TOOL_SERVICE.applyCarriageTypeSign(space, cell, submit));
            return;
        }
        if (!(menu.editTarget() instanceof CarriageTypeSignEntity sign)) return;
        sign.setMessages(submit.fields());
        sign.setColor(submit.colorRgb());
        commitOrSyncStatic(player, menu, sign);
    }

    private static void handleCarriageNoSign(ServerPlayer player, SignageProtocol.CarriageNoSignSubmit submit) {
        if (!(player.containerMenu instanceof CarriageNoSignEditMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (submit.target() instanceof SignageProtocol.MovingTarget moving) {
            applyMoving(player, moving, (space, cell) -> TOOL_SERVICE.applyCarriageNoSign(space, cell, submit));
            return;
        }
        if (!(menu.editTarget() instanceof CarriageNoSignEntity sign)) return;
        sign.setMessage(Component.literal(submit.message()));
        sign.setColor(submit.colorRgb());
        if (!menu.contentOnly()) {
            sign.setLeftSide(submit.left());
        }
        commitOrSyncStatic(player, menu, sign);
    }

    private static void handleLacqueredBoard(ServerPlayer player, SignageProtocol.LacqueredBoardSubmit submit) {
        if (!(player.containerMenu instanceof LacqueredBoardEditMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (submit.target() instanceof SignageProtocol.MovingTarget moving) {
            applyMoving(player, moving, (space, cell) -> TOOL_SERVICE.applyLacqueredBoard(space, cell, submit));
            return;
        }
        if (!(menu.editTarget() instanceof LacqueredBoardEntity board)) return;
        SignDataModels.LacqueredBoard b = submit.board();
        board.setMessages(b.toMessages16());
        board.setColors(b.beltColorRgb(), b.textColorRgb(), b.pinyinColorRgb());
        if (!menu.contentOnly()) {
            board.setXOffset(b.xOffset());
        }
        commitOrSyncStatic(player, menu, board);
    }

    private static void handleTrainSpeedSign(ServerPlayer player, SignageProtocol.TrainSpeedSignSubmit submit) {
        if (!(player.containerMenu instanceof TrainSpeedSignEditMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (submit.target() instanceof SignageProtocol.MovingTarget moving) {
            applyMoving(player, moving, (space, cell) -> TOOL_SERVICE.applyTrainSpeedSign(space, cell, submit));
            return;
        }
        if (!(menu.editTarget() instanceof TrainSpeedSignEntity sign)) return;
        sign.setContent(Component.literal(submit.speedText()));
        sign.setColor(submit.colorRgb());
        if (!menu.contentOnly()) {
            sign.setXOffset(submit.xOffset());
            sign.setYOffset(submit.yOffset());
            sign.setXRevert(submit.xRevert());
            sign.setYRevert(submit.yRevert());
        }
        commitOrSyncStatic(player, menu, sign);
    }

    private static void handleCarriageNumber(ServerPlayer player, SignageProtocol.CarriageNumberSubmit submit) {
        if (!(player.containerMenu instanceof CarriageNumberMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        boolean changed = menu.submit(player, submit.carriageNumber());
        if (changed && submit.target().isMoving()) {
            NeoForgeHexieServerState.markSavedDirty();
        }
    }

    private static void handlePanelText(ServerPlayer player, SignageProtocol.PanelTextSubmit submit) {
        if (!(player.containerMenu instanceof PanelTextMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())
                || menu.slot != submit.slot()) {
            return;
        }
        boolean changed = menu.commit(player, submit.text());
        if (changed && submit.target().isMoving()) {
            NeoForgeHexieServerState.markSavedDirty();
        }
    }

    private static void handleCarriageMarking(ServerPlayer player, SignageProtocol.CarriageMarkingSubmit submit) {
        if (!(player.containerMenu instanceof CarriageMarkingMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (submit.target() instanceof SignageProtocol.MovingTarget moving) {
            applyMoving(player, moving, (space, cell) -> TOOL_SERVICE.applyCarriageMarking(space, cell, submit));
            return;
        }
        BlockEntity target = menu.editTarget();
        if (!(target instanceof VehicleMarkingSurface.VehicleMarkings part)) return;
        part.updateFull(submit.style(), submit.fields(), submit.colorRgb(), submit.descLeft());
        commitOrSyncStatic(player, menu, target);
    }

    private static void handleHeadNumber(ServerPlayer player, SignageProtocol.HeadNumberSubmit submit) {
        if (!(player.containerMenu instanceof HeadNumberMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (submit.target() instanceof SignageProtocol.MovingTarget moving) {
            applyMoving(player, moving, (space, cell) -> TOOL_SERVICE.applyHeadNumber(space, cell, submit));
            return;
        }
        BlockEntity be = menu.editTarget();
        if (be == null || be.isRemoved() || !(be.getLevel() instanceof ServerLevel level)) return;
        Optional<CellPayload> existing = BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess());
        HeadCellData.Crh2Head current = (existing.isPresent() && existing.get() instanceof HeadCellData.Crh2Head crh2)
                ? crh2
                : HeadCellData.Crh2Head.DEFAULT;
        BlockEntityPayloadCodec.applyToBlockEntity(be, current.withNumber(submit.headNumber()), level.registryAccess());
        commitOrSyncStatic(player, menu, be);
    }

    private static void handleSs7dNumber(ServerPlayer player, SignageProtocol.Ss7dNumberSubmit submit) {
        if (!(player.containerMenu instanceof SS7DNumberMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (submit.target() instanceof SignageProtocol.MovingTarget moving) {
            applyMoving(player, moving, (space, cell) -> TOOL_SERVICE.applySs7dNumber(space, cell, submit));
            return;
        }
        BlockEntity be = menu.editTarget();
        if (be == null || be.isRemoved() || !(be.getLevel() instanceof ServerLevel level)) return;
        BlockEntityPayloadCodec.applyToBlockEntity(
                be, SignageToolService.toHeadCellData(submit.plate()), level.registryAccess());
        commitOrSyncStatic(player, menu, be);
    }

    private static void handleEndFace25g(ServerPlayer player, SignageProtocol.EndFace25gSubmit submit) {
        if (!(player.containerMenu instanceof Carriage25EndFaceMenu menu)
                || !menu.validateSession(player, submit.containerId(), submit.target())) {
            return;
        }
        if (menu.applyMarkings(player, submit.markings())) {
            if (submit.target().isMoving()) {
                NeoForgeHexieServerState.markSavedDirty();
            }
            return;
        }
        if (submit.target().isMoving()) {
            return;
        }
        BlockEntity be = menu.editTarget();
        if (be == null || be.isRemoved() || !(be.getLevel() instanceof ServerLevel level)) return;
        if (be instanceof UniversalCouplerBlockEntity coupler) {
            coupler.setEndFaceMarkings(SignageNbtCodec.writeEndFace25g(submit.markings()));
        } else {
            Optional<CellPayload> existing = BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess());
            CouplerCellData current = (existing.isPresent() && existing.get() instanceof CouplerCellData couplerData)
                    ? couplerData
                    : CouplerCellData.EMPTY;
            BlockEntityPayloadCodec.applyToBlockEntity(
                    be, current.withEndFace25g(SignageToolService.toEndFaceCellData(submit.markings())),
                    level.registryAccess());
        }
        commitOrSyncStatic(player, menu, be);
    }

    private static void handleOpenMovingEditor(ServerPlayer player, SignageProtocol.OpenMovingEditorRequest req) {
        if (player.isSpectator() || !player.mayBuild()) return;
        SignageTool mainTool = toolOf(player.getMainHandItem());
        SignageTool offTool = toolOf(player.getOffhandItem());
        if (mainTool == SignageTool.WHITE_BRUSH || (mainTool == SignageTool.EMPTY_HAND && offTool == SignageTool.WHITE_BRUSH)) {
            return;
        }
        boolean hasMovingEditorTool =
                SignageToolService.resolveMovingEditorTool(mainTool, offTool, req.offhand(), req.sneaking()).isPresent();
        boolean hasWrench = (req.offhand() ? offTool : mainTool) == SignageTool.HARMONY_WRENCH
                || (!req.offhand() && mainTool == SignageTool.EMPTY_HAND && offTool == SignageTool.HARMONY_WRENCH);
        if (!hasMovingEditorTool && !hasWrench) {
            return;
        }
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        UUID carriageId = req.target().carriageId();
        ConsistTopology topo = sim.consists().consistOfCarriage(carriageId).orElse(null);
        if (topo == null || !topo.dimensionId().equals(player.serverLevel().dimension().location().toString())) {
            return;
        }
        NeoForgeCarriageInteractionAdapter.handle(player, new CarriageInteractionProtocol.InteractMsg(
                topo.trainId(), carriageId, req.clickedCell(), req.hitFace(),
                req.localHitPoint(), req.offhand(), req.sneaking()));
    }

    // =========================================================================
    // Shared Commit & Sync Helpers
    // =========================================================================

    private static boolean applyMoving(
            ServerPlayer player,
            SignageProtocol.MovingTarget moving,
            BiFunction<CarriageBlockSpace, Cell, Boolean> mutator) {
        Optional<CarriageBlockSpace> spaceOpt = BlockEntityEditMenu.resolveMovingSpace(player, moving);
        if (spaceOpt.isEmpty()) return false;
        CarriageBlockSpace space = spaceOpt.get();
        long baseRev = space.revision();
        if (!Boolean.TRUE.equals(mutator.apply(space, moving.cell()))) return false;
        List<SyncMessage.CellChange> changes = space.drainPendingCellChanges();
        if (!changes.isEmpty()) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                    moving.carriageId(), baseRev, space.revision(), changes);
        }
        NeoForgeHexieServerState.markSavedDirty();
        return true;
    }

    private static void commitOrSyncStatic(ServerPlayer player, BlockEntityEditMenu<?> menu, BlockEntity target) {
        if (menu.contentOnly()) {
            menu.commitEdit(player);
            return;
        }
        syncStaticBlockEntity(target);
    }

    private static void syncStaticBlockEntity(BlockEntity target) {
        target.setChanged();
        if (target.getLevel() instanceof ServerLevel level) {
            BlockPos pos = target.getBlockPos();
            BlockState state = target.getBlockState();
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_ALL);
            level.getChunkSource().blockChanged(pos);
        }
    }

    private static SignageTool toolOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return SignageTool.EMPTY_HAND;
        ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (rl == null) return SignageTool.OTHER;
        return SignageTool.fromItemId(new BlockId(rl.getNamespace(), rl.getPath()));
    }

    private static String[] normalizeFixed(String[] fields, int count) {
        String[] out = new String[count];
        for (int i = 0; i < count; i++) {
            out[i] = fields != null && i < fields.length && fields[i] != null ? fields[i] : "";
        }
        return out;
    }

    private static ServerPlayer resolvePlayer(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server != null ? server.getPlayerList().getPlayer(uuid) : null;
    }
}
