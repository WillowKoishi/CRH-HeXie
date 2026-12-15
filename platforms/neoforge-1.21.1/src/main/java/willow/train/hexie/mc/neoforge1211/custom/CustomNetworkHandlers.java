package willow.train.hexie.mc.neoforge1211.custom;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.asset.AssetTransferQueue.Frame;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.CustomArchiveParticipant;
import willow.train.hexie.custom.asset.ContentAddressedBlobStore;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.ManifestSnapshot;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.PreparedPaintBlobs;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.SaveBlobResult;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.UploadStagingPolicy;
import willow.train.hexie.custom.asset.CustomAssetSyncPolicy;
import willow.train.hexie.custom.asset.ImageRecoveryQueue;
import willow.train.hexie.custom.asset.ImageRecoveryQueue.Image;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.protocol.CustomBinaryCodec.CarriageCellHeader;
import willow.train.hexie.custom.protocol.CustomBinaryCodec.CarriageStickerHeader;
import willow.train.hexie.custom.protocol.CustomBinaryCodec.StickerHeader;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkDownloadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkUploadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageStickerRemoveMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageStickerUpsertMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageWorkbenchApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.FreePlacePlaceMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.FreePlaceUpdateMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.HandSlot;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintBatchDataMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintBatchRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintManifestDeltaMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintManifestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintMissingMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetDeleteMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSaveOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSavePanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSaveRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintRestoreMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintSyncAckMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerChunkSyncMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageMissingMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageRestoreMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageSyncMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageUploadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerRemoveMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerUpsertMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.WorkbenchApplyMsg;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerImageRecovery;
import willow.train.hexie.custom.sticker.StickerImageValidation;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Thin MC 1.21.1 NeoForge networking adapter for all 4 HeXie Custom Authoring Systems
 * (FreePaint Panel+Roof, FreeSticker Window+Decal, FreePlace, ModelWorkbench) across both
 * static worlds and moving carriages.
 *
 * <p>Delegates 100% of binary wire codecs, upload/download chunk staging, manifest/delta sync
 * planning, and owner-keyed asset lease lifecycles to {@code :core} {@link CustomNetOps},
 * {@link CustomBinaryCodec}, {@link CustomAssetLifecyclePolicy}, and {@link CustomAssetSyncPolicy}.
 * Enforces exact original {@code H:\hexie} per-packet pre-auth (permissions, reach 100/144/4096/16384,
 * sticker held-item check, and {@code FreePlaceUpdatePacket} {@code modelId} lock) strictly BEFORE
 * depth-guarded binary decode, with zero SNBT parsing or invented per-player upload quotas.
 */
public final class CustomNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Custom-Net");
    private static final UUID CLIENT_STAGING_KEY = new UUID(0L, 0L);

    // ---- Canonical PacketIds (SSOT from :core CustomNetOps) ----
    public static final PacketId PAINT_PANEL_APPLY = CustomNetOps.PAINT_APPLY_PANEL_C2S;
    public static final PacketId PAINT_ROOF_APPLY = CustomNetOps.PAINT_APPLY_ROOF_C2S;
    public static final PacketId PAINT_OMNI_APPLY = CustomNetOps.PAINT_APPLY_OMNI_C2S;
    public static final PacketId ASSET_UPLOAD = CustomNetOps.ASSET_CHUNK_UP_C2S;
    public static final PacketId ASSET_REQUEST = CustomNetOps.ASSET_REQUEST_C2S;
    public static final PacketId ASSET_RESPONSE = CustomNetOps.ASSET_CHUNK_DN_S2C;
    public static final PacketId STICKER_UPSERT = CustomNetOps.STICKER_UPSERT_C2S;
    public static final PacketId STICKER_REMOVE = CustomNetOps.STICKER_REMOVE_C2S;
    public static final PacketId STICKER_CHUNK_SYNC = CustomNetOps.STICKER_CHUNK_SYNC_S2C;
    public static final String MSG_MISSING_IMAGE = "message.hexie.paint.missing_image";
    public static final String MSG_TRANSFER_BUSY = "message.hexie.asset.transfer_failed";

    public static final PacketId STICKER_IMAGE_UP = CustomNetOps.STICKER_IMAGE_UP_C2S;
    public static final PacketId STICKER_IMAGE_REQ = CustomNetOps.STICKER_IMAGE_REQ_C2S;
    public static final PacketId STICKER_IMAGE_SYNC = CustomNetOps.STICKER_IMAGE_SYNC_S2C;
    public static final PacketId STICKER_IMAGE_MISSING_S2C = CustomNetOps.STICKER_IMAGE_MISSING_S2C;
    public static final PacketId STICKER_IMAGE_RESTORE_C2S = CustomNetOps.STICKER_IMAGE_RESTORE_C2S;
    public static final PacketId FREEPLACE_PLACE = CustomNetOps.FREE_PLACE_PLACE_C2S;
    public static final PacketId FREEPLACE_UPDATE = CustomNetOps.FREE_PLACE_UPDATE_C2S;
    public static final PacketId WORKBENCH_APPLY = CustomNetOps.WORKBENCH_APPLY_C2S;
    public static final PacketId PAINT_MANIFEST_S2C = CustomNetOps.PAINT_MANIFEST_S2C;
    public static final PacketId PAINT_SYNC_ACK_C2S = CustomNetOps.PAINT_SYNC_ACK_C2S;
    public static final PacketId PAINT_MANIFEST_DELTA_S2C = CustomNetOps.PAINT_MANIFEST_DELTA_S2C;
    public static final PacketId PAINT_BATCH_REQUEST_C2S = CustomNetOps.PAINT_BATCH_REQUEST_C2S;
    public static final PacketId PAINT_BATCH_DATA_S2C = CustomNetOps.PAINT_BATCH_DATA_S2C;
    public static final PacketId PAINT_MISSING_S2C = CustomNetOps.PAINT_MISSING_S2C;
    public static final PacketId PAINT_RESTORE_C2S = CustomNetOps.PAINT_RESTORE_C2S;
    public static final PacketId PAINT_PRESET_SAVE_PANEL_C2S = CustomNetOps.PAINT_PRESET_SAVE_PANEL_C2S;
    public static final PacketId PAINT_PRESET_SAVE_ROOF_C2S = CustomNetOps.PAINT_PRESET_SAVE_ROOF_C2S;
    public static final PacketId PAINT_PRESET_SAVE_OMNI_C2S = CustomNetOps.PAINT_PRESET_SAVE_OMNI_C2S;
    public static final PacketId PAINT_PRESET_DELETE_C2S = CustomNetOps.PAINT_PRESET_DELETE_C2S;
    public static final PacketId CARRIAGE_PAINT_APPLY_C2S = CustomNetOps.CARRIAGE_PAINT_APPLY_C2S;
    public static final PacketId CARRIAGE_PAINT_APPLY_PANEL_C2S = CustomNetOps.CARRIAGE_PAINT_APPLY_PANEL_C2S;
    public static final PacketId CARRIAGE_PAINT_APPLY_ROOF_C2S = CustomNetOps.CARRIAGE_PAINT_APPLY_ROOF_C2S;
    public static final PacketId CARRIAGE_PAINT_APPLY_OMNI_C2S = CustomNetOps.CARRIAGE_PAINT_APPLY_OMNI_C2S;
    public static final PacketId CARRIAGE_PAINT_SYNC_PANEL_S2C = CustomNetOps.CARRIAGE_PAINT_SYNC_PANEL_S2C;
    public static final PacketId CARRIAGE_PAINT_SYNC_ROOF_S2C = CustomNetOps.CARRIAGE_PAINT_SYNC_ROOF_S2C;
    public static final PacketId CARRIAGE_PAINT_SYNC_OMNI_S2C = CustomNetOps.CARRIAGE_PAINT_SYNC_OMNI_S2C;
    public static final PacketId CARRIAGE_STICKER_UPSERT_C2S = CustomNetOps.CARRIAGE_STICKER_UPSERT_C2S;
    public static final PacketId CARRIAGE_STICKER_REMOVE_C2S = CustomNetOps.CARRIAGE_STICKER_REMOVE_C2S;
    public static final PacketId CARRIAGE_WORKBENCH_APPLY_C2S = CustomNetOps.CARRIAGE_WORKBENCH_APPLY_C2S;

    private static volatile boolean registered;
    private static volatile Consumer<String> clientChunkProgress = hash -> {};
    private static volatile Consumer<String> clientChunkInterrupted = hash -> {};
    private static volatile BiConsumer<AssetKind, String> clientStored = (kind, hash) -> {};
    private static final Map<Byte, PlayerHandler> PAINT_EDITS = new LinkedHashMap<>();
    private static final StickerImageRecovery STICKER_RECOVERY = new StickerImageRecovery();
    private static final Map<UUID, PaintLogin> PAINT_LOGINS = new LinkedHashMap<>();
    private static final ImageRecoveryQueue IMAGE_RECOVERY = new ImageRecoveryQueue();

    @FunctionalInterface
    public interface PaintManifestReceiver {
        void onManifest(long version, Set<String> activeHashes, List<PaintPresetEntry> presets);
    }

    @FunctionalInterface
    public interface PaintDeltaReceiver {
        void onDelta(long version, List<String> addedHashes, List<String> removedHashes,
                     List<PaintPresetEntry> upsertedPresets, List<String> removedPresetIds);
    }

    @FunctionalInterface
    public interface PaintMissingReceiver {
        void onPaintMissing(List<String> missingHashes, boolean requestRecovery);
    }

    @FunctionalInterface
    public interface StickerChunkSyncReceiver {
        void onStickerChunkSync(String dimensionId, ChunkPos chunkPos, long revision, List<StickerEntry> entries);
    }

    @FunctionalInterface
    public interface CarriagePaintPanelSyncReceiver {
        void onCarriagePanelSync(UUID carriageId, Cell localCell, PanelConfig config);
    }

    @FunctionalInterface
    public interface CarriagePaintRoofSyncReceiver {
        void onCarriageRoofSync(UUID carriageId, Cell localCell, RoofConfig config);
    }

    @FunctionalInterface
    public interface CarriagePaintOmniSyncReceiver {
        void onCarriageOmniSync(UUID carriageId, Cell localCell, OmniConfig config);
    }

    // Decoupled client S2C receivers installed by CustomClientInit / client controllers
    private static volatile BiConsumer<String, byte[]> clientAssetReceiver = (h, b) -> {};
    private static volatile BiConsumer<String, byte[]> clientStickerImageReceiver;
    private static volatile BiConsumer<ChunkPos, List<StickerEntry>> clientStickerChunkReceiver = (cp, l) -> {};
    private static volatile StickerChunkSyncReceiver clientStickerChunkSyncReceiver;
    private static volatile BiPredicate<BlockPos, Direction> clientStickerTouchQuery = (p, f) -> false;
    private static volatile PaintManifestReceiver clientPaintManifestReceiver = (v, h, p) -> {};
    private static volatile PaintDeltaReceiver clientPaintDeltaReceiver = (v, a, r, u, d) -> {};
    private static volatile Consumer<Map<String, byte[]>> clientPaintBatchReceiver = m -> {};
    private static volatile PaintMissingReceiver clientPaintMissingReceiver = (h, r) -> {};
    private static volatile Consumer<String> clientStickerImageMissingReceiver = h -> {};
    private static volatile Function<String, byte[]> clientPaintBlobLookup = h -> null;
    private static volatile CarriagePaintPanelSyncReceiver clientCarriagePanelSyncReceiver = (id, c, cfg) -> {};
    private static volatile CarriagePaintRoofSyncReceiver clientCarriageRoofSyncReceiver = (id, c, cfg) -> {};
    private static volatile CarriagePaintOmniSyncReceiver clientCarriageOmniSyncReceiver = (id, c, cfg) -> {};

    private CustomNetworkHandlers() {}

    public static void setClientReceivers(BiConsumer<String, byte[]> assetReceiver,
                                          BiConsumer<ChunkPos, List<StickerEntry>> stickerChunkReceiver,
                                          BiPredicate<BlockPos, Direction> touchQuery) {
        clientAssetReceiver = assetReceiver != null ? assetReceiver : (h, b) -> {};
        clientStickerChunkReceiver = stickerChunkReceiver != null ? stickerChunkReceiver : (cp, l) -> {};
        clientStickerTouchQuery = touchQuery != null ? touchQuery : (p, f) -> false;
    }

    public static void setClientStickerChunkSyncReceiver(StickerChunkSyncReceiver receiver) {
        clientStickerChunkSyncReceiver = receiver;
    }

    public static void setClientRecoveryReceivers(PaintMissingReceiver paintMissingReceiver,
                                                  Consumer<String> stickerMissingReceiver,
                                                  BiConsumer<String, byte[]> stickerImageReceiver,
                                                  Function<String, byte[]> paintBlobLookup) {
        clientPaintMissingReceiver = paintMissingReceiver != null ? paintMissingReceiver : (h, r) -> {};
        clientStickerImageMissingReceiver = stickerMissingReceiver != null ? stickerMissingReceiver : h -> {};
        clientStickerImageReceiver = stickerImageReceiver;
        clientPaintBlobLookup = paintBlobLookup != null ? paintBlobLookup : h -> null;
    }

    public static void setClientPaintSyncReceivers(PaintManifestReceiver manifestReceiver,
                                                   PaintDeltaReceiver deltaReceiver,
                                                   Consumer<Map<String, byte[]>> batchReceiver) {
        clientPaintManifestReceiver = manifestReceiver != null ? manifestReceiver : (v, h, p) -> {};
        clientPaintDeltaReceiver = deltaReceiver != null ? deltaReceiver : (v, a, r, u, d) -> {};
        clientPaintBatchReceiver = batchReceiver != null ? batchReceiver : m -> {};
    }

    public static void setClientCarriagePaintSyncReceivers(CarriagePaintPanelSyncReceiver panelReceiver,
                                                           CarriagePaintRoofSyncReceiver roofReceiver) {
        clientCarriagePanelSyncReceiver = panelReceiver != null ? panelReceiver : (id, c, cfg) -> {};
        clientCarriageRoofSyncReceiver = roofReceiver != null ? roofReceiver : (id, c, cfg) -> {};
    }

    public static void setClientCarriagePaintOmniSyncReceiver(CarriagePaintOmniSyncReceiver omniReceiver) {
        clientCarriageOmniSyncReceiver = omniReceiver != null ? omniReceiver : (id, c, cfg) -> {};
    }

    public static void setClientTransferHooks(Supplier<Object> connection, Consumer<String> progress,
                                              Consumer<String> interrupted, BiConsumer<AssetKind, String> stored,
                                              Runnable failed) {
        ImageTransfers.connection = connection;
        clientChunkProgress = progress;
        clientChunkInterrupted = interrupted;
        clientStored = stored;
        ImageTransfers.clientFailure = failed;
    }

    public static void queueStickerRecovery(String hash, Function<String, byte[]> lookup) {
        var session = ImageTransfers.client();
        if (session == null) return;
        session.accept(session.incoming.submit("repair:" + hash, 0, () -> {
            byte[] png = lookup.apply(hash);
            return png == null ? Stream.empty() : Stream.of(Frame.action(() -> sendStickerImageRestore(hash, png)));
        }, session::reject));
    }

    public static void tickClientTransfers() {
        var session = ImageTransfers.client();
        if (session != null) {
            session.tick();
            if (session.takeRejection()) ImageTransfers.clientFailure.run();
        }
    }

    public static void clearClientDownloadStaging() {
        clearClientDownloadStaging(null);
    }

    public static void clearClientDownloadStaging(Object connection) {
        ImageTransfers.closeClient(connection);
    }

    public static void afterAssetUploads(Runnable action) {
        ImageTransfers.afterUploads(action);
    }

    public static void afterPlayerUploads(ServerPlayer player, int bytes, Runnable action) {
        var session = ImageTransfers.server(player);
        session.accept(session.incoming.afterPending(bytes, action, session::reject));
    }

    public static boolean clientHasStickerTouching(BlockPos pos, Direction face) {
        return clientStickerTouchQuery.test(pos, face);
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        // Group 1: FreePaint world & preset sync
        registerPaintEdit(CustomNetOps.PAINT_APPLY_PANEL_C2S, CustomNetworkHandlers::handlePaintPanelApply);
        registerPaintEdit(CustomNetOps.PAINT_APPLY_ROOF_C2S, CustomNetworkHandlers::handlePaintRoofApply);
        registerPaintEdit(CustomNetOps.PAINT_APPLY_OMNI_C2S, CustomNetworkHandlers::handlePaintOmniApply);
        registerPaintEdit(CustomNetOps.PAINT_PRESET_SAVE_PANEL_C2S, CustomNetworkHandlers::handlePaintPresetSavePanel);
        registerPaintEdit(CustomNetOps.PAINT_PRESET_SAVE_ROOF_C2S, CustomNetworkHandlers::handlePaintPresetSaveRoof);
        registerPaintEdit(CustomNetOps.PAINT_PRESET_SAVE_OMNI_C2S, CustomNetworkHandlers::handlePaintPresetSaveOmni);
        registerAfterUploads(CustomNetOps.PAINT_PRESET_DELETE_C2S, CustomNetworkHandlers::handlePaintPresetDelete);
        registerC2S(CustomNetOps.PAINT_EDIT_CHUNK_C2S, CustomNetworkHandlers::handlePaintEditChunk);
        registerC2S(CustomNetOps.PAINT_MANIFEST_REQUEST_C2S, (player, payload) -> {
            if (payload.length == 0) sendPaintManifestToPlayer(player);
        });
        registerC2S(CustomNetOps.PAINT_SYNC_ACK_C2S, CustomNetworkHandlers::handlePaintSyncAck);
        registerC2S(CustomNetOps.PAINT_BATCH_REQUEST_C2S, CustomNetworkHandlers::handlePaintBatchRequest);
        registerC2S(CustomNetOps.PAINT_RESTORE_C2S, CustomNetworkHandlers::handlePaintRestore);

        // Group 2: FreeSticker world & image sync
        registerAfterUploads(CustomNetOps.STICKER_UPSERT_C2S, CustomNetworkHandlers::handleStickerUpsert);
        registerAfterUploads(CustomNetOps.STICKER_REMOVE_C2S, CustomNetworkHandlers::handleStickerRemove);
        registerC2S(CustomNetOps.STICKER_IMAGE_UP_C2S, CustomNetworkHandlers::handleStickerImageUpload);
        registerC2S(CustomNetOps.STICKER_IMAGE_REQ_C2S, CustomNetworkHandlers::handleStickerImageRequest);
        registerC2S(CustomNetOps.STICKER_IMAGE_RESTORE_C2S, CustomNetworkHandlers::handleStickerImageRestore);

        // Group 3: FreePlace
        registerC2S(CustomNetOps.FREE_PLACE_PLACE_C2S, CustomNetworkHandlers::handleFreePlacePlace);
        registerC2S(CustomNetOps.FREE_PLACE_UPDATE_C2S, CustomNetworkHandlers::handleFreePlaceUpdate);

        // Group 4: ModelWorkbench & chunked asset transfer
        registerAfterUploads(CustomNetOps.WORKBENCH_APPLY_C2S, CustomNetworkHandlers::handleWorkbenchApply);
        registerC2S(CustomNetOps.ASSET_CHUNK_UP_C2S, CustomNetworkHandlers::handleAssetUpload);
        registerC2S(CustomNetOps.ASSET_REQUEST_C2S, CustomNetworkHandlers::handleAssetRequest);

        // Group 5: Moving-carriage custom authoring operations (Dir #6)
        registerPaintEdit(CustomNetOps.CARRIAGE_PAINT_APPLY_C2S, CustomNetworkHandlers::handleCarriagePaintApply);
        registerPaintEdit(CustomNetOps.CARRIAGE_PAINT_APPLY_PANEL_C2S, CustomNetworkHandlers::handleCarriagePaintApplyPanel);
        registerPaintEdit(CustomNetOps.CARRIAGE_PAINT_APPLY_ROOF_C2S, CustomNetworkHandlers::handleCarriagePaintApplyRoof);
        registerPaintEdit(CustomNetOps.CARRIAGE_PAINT_APPLY_OMNI_C2S, CustomNetworkHandlers::handleCarriagePaintApplyOmni);
        registerAfterUploads(CustomNetOps.CARRIAGE_STICKER_UPSERT_C2S, CustomNetworkHandlers::handleCarriageStickerUpsert);
        registerAfterUploads(CustomNetOps.CARRIAGE_STICKER_REMOVE_C2S, CustomNetworkHandlers::handleCarriageStickerRemove);
        registerAfterUploads(CustomNetOps.CARRIAGE_WORKBENCH_APPLY_C2S, CustomNetworkHandlers::handleCarriageWorkbenchApply);

        // S2C client receivers
        registerS2C(CustomNetOps.PAINT_MANIFEST_S2C, CustomNetworkHandlers::handlePaintManifestClient);
        registerS2C(CustomNetOps.PAINT_MANIFEST_DELTA_S2C, CustomNetworkHandlers::handlePaintDeltaClient);
        registerS2C(CustomNetOps.PAINT_BATCH_DATA_S2C, CustomNetworkHandlers::handlePaintBatchDataClient);
        registerS2C(CustomNetOps.PAINT_MISSING_S2C, CustomNetworkHandlers::handlePaintMissingClient);
        registerS2C(CustomNetOps.STICKER_CHUNK_SYNC_S2C, CustomNetworkHandlers::handleStickerChunkSyncClient);
        registerS2C(CustomNetOps.STICKER_IMAGE_SYNC_S2C, CustomNetworkHandlers::handleStickerImageSyncClient);
        registerS2C(CustomNetOps.STICKER_IMAGE_MISSING_S2C, CustomNetworkHandlers::handleStickerImageMissingClient);
        registerS2C(CustomNetOps.ASSET_CHUNK_DN_S2C, CustomNetworkHandlers::handleAssetChunkDownloadClient);
        registerS2C(CustomNetOps.ASSET_STORED_S2C, payload -> {
            var msg = decodeClientSafe("ASSET_STORED_S2C", payload, CustomBinaryCodec::decodeAssetStored);
            if (msg == null || normalizeHash(msg.hash()) == null) return;
            var session = ImageTransfers.client();
            if (session == null) return;
            if (msg.kind() == AssetKind.WORKBENCH_PNG || msg.kind() == AssetKind.WORKBENCH_MESH) {
                session.storedWorkbench.add(msg.hash());
            }
            clientStored.accept(msg.kind(), msg.hash());
        });
        registerS2C(CustomNetOps.CARRIAGE_PAINT_SYNC_PANEL_S2C, CustomNetworkHandlers::handleCarriagePaintPanelSyncClient);
        registerS2C(CustomNetOps.CARRIAGE_PAINT_SYNC_ROOF_S2C, CustomNetworkHandlers::handleCarriagePaintRoofSyncClient);
        registerS2C(CustomNetOps.CARRIAGE_PAINT_SYNC_OMNI_S2C, CustomNetworkHandlers::handleCarriagePaintOmniSyncClient);

        // The client requests the manifest only after its play connection is ready.
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent ev) -> {
            if (ev.getEntity() instanceof ServerPlayer sp) {
                PAINT_LOGINS.remove(sp.getUUID());
                FreePaintServerStore.syncPolicy().onPlayerJoin(sp.getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post ev) -> {
            tickPaintLogins(ev.getServer());
            tickImageRecovery(ev.getServer());
            ImageTransfers.tickServer(ev.getServer());
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent ev) -> {
            UUID playerId = ev.getEntity().getUUID();
            if (ev.getEntity() instanceof ServerPlayer player) {
                ImageTransfers.logout(player);
                var server = player.getServer();
                var current = server == null ? null : server.getPlayerList().getPlayer(playerId);
                if (current != null && current.connection != player.connection) return;
            }
            PAINT_LOGINS.remove(playerId);
            IMAGE_RECOVERY.onDisconnect(playerId);
            FreePaintServerStore.lifecycle().ifPresent(l -> l.onPlayerDisconnect(playerId));
            FreePaintServerStore.syncPolicy().onPlayerLogout(playerId);
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent ev) -> {
            PAINT_LOGINS.clear();
            ImageTransfers.stopServer();
            IMAGE_RECOVERY.clear();
            FreePaintServerStore.lifecycle().ifPresent(CustomAssetLifecyclePolicy::onServerStopping);
            FreePaintServerStore.syncPolicy().onServerStopping();
            STICKER_RECOVERY.clear();
        });
    }

    // =========================================================================
    // Client -> Server Senders
    // =========================================================================

    public static void sendPaintPanelApply(BlockPos pos, PanelConfig config) {
        sendPaintPanelApply(pos, config, Map.of());
    }

    public static void sendPaintPanelApply(BlockPos pos, PanelConfig config, Map<String, byte[]> newBlobs) {
        if (pos == null) return;
        PanelConfig safeCfg = config != null ? config : PanelConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), newBlobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.PAINT_APPLY_PANEL_C2S, CustomBinaryCodec.encodePaintApplyPanel(
                new PaintApplyPanelMsg(NeoForgeLevelBlockSpace.toCell(pos), safeCfg, clean)));
    }

    public static void sendPaintRoofApply(BlockPos pos, RoofConfig config) {
        sendPaintRoofApply(pos, config, Map.of());
    }

    public static void sendPaintRoofApply(BlockPos pos, RoofConfig config, Map<String, byte[]> newBlobs) {
        if (pos == null) return;
        RoofConfig safeCfg = config != null ? config : RoofConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), newBlobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.PAINT_APPLY_ROOF_C2S, CustomBinaryCodec.encodePaintApplyRoof(
                new PaintApplyRoofMsg(NeoForgeLevelBlockSpace.toCell(pos), safeCfg, clean)));
    }

    public static void sendPaintOmniApply(BlockPos pos, OmniConfig config) {
        sendPaintOmniApply(pos, config, Map.of());
    }

    public static void sendPaintOmniApply(BlockPos pos, OmniConfig config, Map<String, byte[]> newBlobs) {
        if (pos == null) return;
        OmniConfig safeCfg = config != null ? config : OmniConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), newBlobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.PAINT_APPLY_OMNI_C2S, CustomBinaryCodec.encodePaintApplyOmni(
                new PaintApplyOmniMsg(NeoForgeLevelBlockSpace.toCell(pos), safeCfg, clean)));
    }

    public static boolean sendAssetUpload(AssetKind kind, String hash, byte[] bytes) {
        if (kind == null || bytes == null || bytes.length == 0 || bytes.length > kind.maxBytes()) return false;
        if (kind != AssetKind.CRH_ARCHIVE) return ImageTransfers.upload(kind, normalizeHash(hash), bytes);
        String resolvedHash = normalizeOrComputeHash(hash, bytes);
        List<CustomAssetSyncPolicy.BlobChunkSlice> slices = CustomAssetSyncPolicy.sliceForUpload(resolvedHash, bytes);
        for (CustomAssetSyncPolicy.BlobChunkSlice slice : slices) {
            sendC2S(CustomNetOps.ASSET_CHUNK_UP_C2S, CustomBinaryCodec.encodeAssetChunkUpload(
                    new AssetChunkUploadMsg(kind, slice.hash(), slice.chunkIndex(), slice.totalChunks(), slice.data())));
        }
        return true;
    }

    private static void confirmStored(UUID id, AssetKind kind, String hash) {
        HexieCore.network().sendToPlayer(id, CustomNetOps.ASSET_STORED_S2C,
                CustomBinaryCodec.encodeAssetStored(new CustomNetOps.AssetStoredMsg(kind, hash)));
    }

    public static void sendAssetRequest(String hash) {
        String norm = normalizeHash(hash);
        if (norm == null) return;
        sendC2S(CustomNetOps.ASSET_REQUEST_C2S, CustomBinaryCodec.encodeAssetRequest(new AssetRequestMsg(norm)));
    }

    public static boolean sendStickerUpsert(StickerEntry entry) {
        if (entry == null) return false;
        return sendAfterUploads(CustomNetOps.STICKER_UPSERT_C2S, CustomBinaryCodec.encodeStickerUpsert(new StickerUpsertMsg(entry)));
    }

    public static void sendStickerRemove(BlockPos pos, Direction face) {
        if (pos == null || face == null) return;
        sendAfterUploads(CustomNetOps.STICKER_REMOVE_C2S, CustomBinaryCodec.encodeStickerRemove(
                new StickerRemoveMsg(NeoForgeLevelBlockSpace.toCell(pos), NeoForgeLevelBlockSpace.toFace(face))));
    }

    public static void sendStickerImageUpload(byte[] pngBytes) {
        if (pngBytes == null || !CustomNetOps.isValidStickerWireSize(pngBytes.length)) return;
        ImageTransfers.upload(AssetKind.STICKER_PNG, null, pngBytes);
    }

    public static void sendStickerImageRequest(String hash) {
        String norm = normalizeHash(hash);
        if (norm == null) return;
        sendC2S(CustomNetOps.STICKER_IMAGE_REQ_C2S,
                CustomBinaryCodec.encodeStickerImageRequest(new StickerImageRequestMsg(norm)));
    }

    public static void sendStickerImageRestore(String hash, byte[] pngBytes) {
        String norm = normalizeHash(hash);
        if (norm == null || pngBytes == null || !CustomNetOps.isValidStickerWireSize(pngBytes.length)) return;
        ImageTransfers.upload(AssetKind.STICKER_PNG, norm, pngBytes, true);
    }

    public static void sendFreePlacePlace(BlockPos placePos, InteractionHand hand, FreePlaceConfig cfg) {
        if (placePos == null || hand == null) return;
        HandSlot slot = hand == InteractionHand.OFF_HAND ? HandSlot.OFF_HAND : HandSlot.MAIN_HAND;
        sendC2S(CustomNetOps.FREE_PLACE_PLACE_C2S, CustomBinaryCodec.encodeFreePlacePlace(
                new FreePlacePlaceMsg(NeoForgeLevelBlockSpace.toCell(placePos), slot, cfg)));
    }

    public static void sendFreePlaceUpdate(BlockPos pos, FreePlaceConfig cfg) {
        if (pos == null) return;
        sendC2S(CustomNetOps.FREE_PLACE_UPDATE_C2S, CustomBinaryCodec.encodeFreePlaceUpdate(
                new FreePlaceUpdateMsg(NeoForgeLevelBlockSpace.toCell(pos), cfg)));
    }

    public static boolean sendWorkbenchApply(BlockPos pos, SceneConfig cfg) {
        if (pos == null) return false;
        return sendAfterUploads(CustomNetOps.WORKBENCH_APPLY_C2S, CustomBinaryCodec.encodeWorkbenchApply(
                new WorkbenchApplyMsg(NeoForgeLevelBlockSpace.toCell(pos), cfg)));
    }

    public static void requestPaintManifest() {
        sendC2S(CustomNetOps.PAINT_MANIFEST_REQUEST_C2S, new byte[0]);
    }

    public static void sendPaintSyncAck(long manifestVersion, List<String> missingHashes) {
        List<String> clean = missingHashes == null ? List.of() : missingHashes;
        sendC2S(CustomNetOps.PAINT_SYNC_ACK_C2S, CustomBinaryCodec.encodePaintSyncAck(
                new PaintSyncAckMsg(manifestVersion, clean)));
    }

    public static void sendPaintBatchRequest(List<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return;
        sendC2S(CustomNetOps.PAINT_BATCH_REQUEST_C2S, CustomBinaryCodec.encodePaintBatchRequest(
                new PaintBatchRequestMsg(hashes)));
    }

    public static void sendPaintRestore(String hash, byte[] pngBytes) {
        String norm = normalizeHash(hash);
        if (norm == null || pngBytes == null || !CustomNetOps.isValidPaintBlobSize(pngBytes.length)) return;
        var session = ImageTransfers.client();
        if (session == null) return;
        session.accept(session.repairs.submit("repair:" + norm, pngBytes.length, () -> Stream.of(
                ImageTransfers.toServer(CustomNetOps.PAINT_RESTORE_C2S, CustomBinaryCodec.encodePaintRestore(
                        new PaintRestoreMsg(norm, pngBytes)))), session::reject));
    }

    public static void sendPaintPresetSavePanel(String presetId, String name, PanelConfig cfg, Map<String, byte[]> blobs) {
        PanelConfig safeCfg = cfg != null ? cfg : PanelConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), blobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.PAINT_PRESET_SAVE_PANEL_C2S, CustomBinaryCodec.encodePaintPresetSavePanel(
                new PaintPresetSavePanelMsg(presetId, name, safeCfg, clean)));
    }

    public static void sendPaintPresetSaveRoof(String presetId, String name, RoofConfig cfg, Map<String, byte[]> blobs) {
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), blobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.PAINT_PRESET_SAVE_ROOF_C2S, CustomBinaryCodec.encodePaintPresetSaveRoof(
                new PaintPresetSaveRoofMsg(presetId, name, safeCfg, clean)));
    }

    public static void sendPaintPresetSaveOmni(String presetId, String name, OmniConfig cfg, Map<String, byte[]> blobs) {
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), blobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.PAINT_PRESET_SAVE_OMNI_C2S, CustomBinaryCodec.encodePaintPresetSaveOmni(
                new PaintPresetSaveOmniMsg(presetId, name, safeCfg, clean)));
    }

    public static void sendPaintPresetDelete(String presetId) {
        if (presetId == null || presetId.isBlank()) return;
        ImageTransfers.paintEdit(CustomNetOps.PAINT_PRESET_DELETE_C2S, CustomBinaryCodec.encodePaintPresetDelete(
                new PaintPresetDeleteMsg(presetId)));
    }

    public static void sendCarriagePaintPanelApply(UUID carriageId, Cell cell, PanelConfig cfg, Map<String, byte[]> blobs) {
        if (carriageId == null || cell == null) return;
        PanelConfig safeCfg = cfg != null ? cfg : PanelConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), blobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.CARRIAGE_PAINT_APPLY_PANEL_C2S, CustomBinaryCodec.encodeCarriagePaintApplyPanel(
                new CarriagePaintApplyPanelMsg(carriageId, cell, safeCfg, clean)));
    }

    public static void sendCarriagePaintRoofApply(UUID carriageId, Cell cell, RoofConfig cfg, Map<String, byte[]> blobs) {
        if (carriageId == null || cell == null) return;
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), blobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.CARRIAGE_PAINT_APPLY_ROOF_C2S, CustomBinaryCodec.encodeCarriagePaintApplyRoof(
                new CarriagePaintApplyRoofMsg(carriageId, cell, safeCfg, clean)));
    }

    public static void sendCarriagePaintOmniApply(UUID carriageId, Cell cell, OmniConfig cfg, Map<String, byte[]> blobs) {
        if (carriageId == null || cell == null) return;
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        Map<String, byte[]> clean = enrichOutgoingPaintBlobs(
                safeCfg.allReferencedHashes(), blobs, CustomNetOps.MAX_INLINE_BLOBS);
        ImageTransfers.paintEdit(CustomNetOps.CARRIAGE_PAINT_APPLY_OMNI_C2S, CustomBinaryCodec.encodeCarriagePaintApplyOmni(
                new CarriagePaintApplyOmniMsg(carriageId, cell, safeCfg, clean)));
    }

    public static void sendCarriageStickerUpsert(UUID carriageId, StickerEntry entry, byte[] optionalDecalPng) {
        if (carriageId == null || entry == null) return;
        if (optionalDecalPng != null && optionalDecalPng.length > 0) {
            if (!CustomNetOps.isValidStickerWireSize(optionalDecalPng.length)) {
                LOGGER.warn("Dropped oversized carriage sticker decal PNG ({} bytes)", optionalDecalPng.length);
                return;
            }
            String hash = AssetHash.ofBytes(optionalDecalPng).hex();
            if (!sendAssetUpload(AssetKind.STICKER_PNG, hash, optionalDecalPng)) return;
            StickerEntry resolved = entry.withDecal(new DecalParams(
                    hash, entry.decal().width(), entry.decal().height(),
                    entry.decal().rotationDegrees(), entry.decal().offsetU(), entry.decal().offsetV()));
            sendAfterUploads(CustomNetOps.CARRIAGE_STICKER_UPSERT_C2S, CustomBinaryCodec.encodeCarriageStickerUpsert(
                    new CarriageStickerUpsertMsg(carriageId, resolved, null)));
            return;
        }
        sendAfterUploads(CustomNetOps.CARRIAGE_STICKER_UPSERT_C2S, CustomBinaryCodec.encodeCarriageStickerUpsert(
                new CarriageStickerUpsertMsg(carriageId, entry, null)));
    }

    public static void sendCarriageStickerRemove(UUID carriageId, Cell localCell, Face facing) {
        if (carriageId == null || localCell == null || facing == null) return;
        sendAfterUploads(CustomNetOps.CARRIAGE_STICKER_REMOVE_C2S, CustomBinaryCodec.encodeCarriageStickerRemove(
                new CarriageStickerRemoveMsg(carriageId, localCell, facing)));
    }

    public static void sendCarriageWorkbenchApply(UUID carriageId, Cell localCell, SceneConfig config) {
        if (carriageId == null || localCell == null) return;
        sendAfterUploads(CustomNetOps.CARRIAGE_WORKBENCH_APPLY_C2S, CustomBinaryCodec.encodeCarriageWorkbenchApply(
                new CarriageWorkbenchApplyMsg(carriageId, localCell, config)));
    }

    // =========================================================================
    // Server -> Client Senders
    // =========================================================================

    public static void sendStickerChunkSync(ServerPlayer player, ChunkPos cpos, List<StickerEntry> entries) {
        if (player == null || cpos == null) return;
        sendStickerChunkSync(player, FreePaintServerStore.dimensionId(player.serverLevel()), cpos, 0L, entries);
    }

    public static void sendStickerChunkSync(ServerPlayer player, String dimensionId, ChunkPos cpos,
                                            long revision, List<StickerEntry> entries) {
        if (player == null || cpos == null) return;
        byte[] payload = CustomBinaryCodec.encodeStickerChunkSync(
                new StickerChunkSyncMsg(dimensionId, cpos.x, cpos.z, revision, entries == null ? List.of() : entries));
        HexieCore.network().sendToPlayer(player.getUUID(), CustomNetOps.STICKER_CHUNK_SYNC_S2C, payload);
    }

    public static void sendStickerImageMissing(ServerPlayer player, String hash) {
        String norm = normalizeHash(hash);
        if (player == null || norm == null) return;
        byte[] payload = CustomBinaryCodec.encodeStickerImageMissing(new StickerImageMissingMsg(norm));
        HexieCore.network().sendToPlayer(player.getUUID(), CustomNetOps.STICKER_IMAGE_MISSING_S2C, payload);
    }

    private static void requestStickerImageRecovery(ServerLevel level, String hash, UUID requester) {
        String dim = FreePaintServerStore.dimensionId(level);
        if (!STICKER_RECOVERY.isExpected(dim, hash) && !STICKER_RECOVERY.beginRequest(dim, hash)) return;
        IMAGE_RECOVERY.request(new Image(hash, dim), requester, System.currentTimeMillis());
    }

    public static void sendPaintMissing(ServerPlayer player, List<String> missingHashes, boolean requestRecovery) {
        if (player == null || missingHashes == null || missingHashes.isEmpty()) return;
        byte[] payload = CustomBinaryCodec.encodePaintMissing(new PaintMissingMsg(missingHashes, requestRecovery));
        HexieCore.network().sendToPlayer(player.getUUID(), CustomNetOps.PAINT_MISSING_S2C, payload);
    }

    private static void requestPaintRecovery(ServerPlayer player, List<String> missing) {
        requestPaintRecovery(player, missing, false);
    }

    private static void requestPaintRecovery(ServerPlayer player, List<String> missing, boolean editing) {
        // An editor can own the only surviving copy. A download request already signals a cache miss.
        if (!editing) sendPaintMissing(player, missing, false);
        var lifecycle = FreePaintServerStore.lifecycle().orElse(null);
        if (lifecycle == null) return;
        long now = System.currentTimeMillis();
        List<String> editorChecks = new ArrayList<>();
        for (String hash : missing) {
            if (lifecycle.isPaintRecoveryCandidate(hash)) {
                IMAGE_RECOVERY.request(new Image(hash, null), editing ? null : player.getUUID(), now);
                if (editing && IMAGE_RECOVERY.queryPaintDirectly(player.getUUID(), hash, now)) {
                    editorChecks.add(hash);
                }
            }
        }
        if (editing) sendPaintMissing(player, editorChecks, true);
    }

    private static void tickImageRecovery(MinecraftServer server) {
        long now = System.currentTimeMillis();
        IMAGE_RECOVERY.deliver((id, image) -> {
            var target = server.getPlayerList().getPlayer(id);
            if (target == null || !target.connection.isAcceptingMessages()) return true;
            var session = ImageTransfers.server(target);
            return (image.dimension() == null ? session.paints : session.stickers).offer(image.hash(), now);
        });
        if (server.getTickCount() % 2 != 0 || !IMAGE_RECOVERY.shouldPoll(now)) return;
        Map<UUID, String> online = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.connection.isAcceptingMessages()) {
                online.put(player.getUUID(), FreePaintServerStore.dimensionId(player.serverLevel()));
            }
        }
        Map<UUID, List<String>> paints = new LinkedHashMap<>();
        for (var q : IMAGE_RECOVERY.poll(now, online,
                FreePaintServerStore.syncPolicy()::playerKnowsHash)) {
            Image image = q.image();
            if (image.dimension() == null) {
                paints.computeIfAbsent(q.player(), ignored -> new ArrayList<>()).add(image.hash());
            } else {
                sendStickerImageMissing(server.getPlayerList().getPlayer(q.player()), image.hash());
            }
        }
        paints.forEach((id, hashes) -> sendPaintMissing(server.getPlayerList().getPlayer(id), hashes, true));
    }

    private static void stickerAvailable(ServerPlayer source, String hash) {
        FreePaintServerStore.syncPolicy().markPlayerKnown(source.getUUID(), hash);
        confirmStored(source.getUUID(), AssetKind.STICKER_PNG, hash);
        stickerStored(hash, source.getUUID());
    }

    // Placed templates send the chunk entries. Only clients missing the image need the PNG.
    static void templateStickerStored(String hash) {
        stickerStored(hash, null);
    }

    private static void stickerStored(String hash, UUID source) {
        STICKER_RECOVERY.markCompletedEverywhere(hash);
        ImageTransfers.published(hash, true);
        IMAGE_RECOVERY.restored(hash, true, source);
    }

    private static void paintStored(String hash, UUID source) {
        ImageTransfers.published(hash, false);
        // A completed repair supersedes a stale negative from an in-flight login check.
        for (PaintLogin login : PAINT_LOGINS.values()) login.probing.remove(hash);
        IMAGE_RECOVERY.restored(hash, false, source);
    }

    private static final class PaintLogin {
        final net.minecraft.server.network.ServerGamePacketListenerImpl connection;
        final int startTick;
        final List<String> hashes;
        int checked;
        final Set<String> probing = new LinkedHashSet<>();
        CompletableFuture<List<String>> probe;

        PaintLogin(ServerPlayer player, int tick, Set<String> hashes) {
            this.connection = player.connection;
            this.startTick = tick;
            this.hashes = List.copyOf(hashes);
        }
    }

    public static void sendPaintManifestToPlayer(ServerPlayer sp) {
        if (sp == null || !sp.connection.isAcceptingMessages()) return;
        MinecraftServer server = sp.getServer();
        if (server == null || FreePaintServerStore.lifecycle().isEmpty()) return;
        PaintLogin previous = PAINT_LOGINS.get(sp.getUUID());
        if (previous != null && previous.connection == sp.connection
                && server.getTickCount() - previous.startTick < 60) return;
        ManifestSnapshot snap = FreePaintServerStore.manifestSnapshot(server);
        PaintLogin login = new PaintLogin(sp, server.getTickCount(), snap.activePaintHashes());
        PAINT_LOGINS.put(sp.getUUID(), login);
        CustomBinaryCodec.encodePaintManifestPages(snap.manifestVersion(), login.hashes, snap.presets(),
                (id, bytes) -> HexieCore.network().sendToPlayer(sp.getUUID(), id, bytes));
    }

    // A joining player with a good local copy never requests that image. Proactively
    // ask this connection for registered files missing on the server, even on a quick rejoin.
    private static void tickPaintLogins(MinecraftServer server) {
        if (PAINT_LOGINS.isEmpty()) return;
        var lifecycle = FreePaintServerStore.lifecycle().orElse(null);
        if (lifecycle == null) return;
        var it = PAINT_LOGINS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            PaintLogin login = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null || player.connection != login.connection || !login.connection.isAcceptingMessages()) {
                it.remove();
                continue;
            }
            if (login.probe != null) {
                if (!login.probe.isDone()) continue;
                List<String> missing = login.probe.getNow(List.of());
                login.probe = null;
                if (!missing.isEmpty()) {
                    long now = System.currentTimeMillis();
                    List<String> checks = missing.stream()
                            .filter(login.probing::contains)
                            .filter(hash -> IMAGE_RECOVERY.queryPaintDirectly(player.getUUID(), hash, now))
                            .toList();
                    sendPaintMissing(player, checks, true);
                }
                login.probing.clear();
            }
            if (login.checked >= login.hashes.size()) {
                if (server.getTickCount() - login.startTick >= 60) it.remove();
                continue;
            }
            int end = Math.min(login.checked + CustomNetOps.MAX_BATCH_REQUEST, login.hashes.size());
            List<String> batch = login.hashes.subList(login.checked, end);
            login.checked = end;
            login.probing.addAll(batch);
            login.probe = CompletableFuture.supplyAsync(() -> lifecycle.missingRegisteredPaints(batch))
                    .exceptionally(error -> {
                        LOGGER.warn("Failed to verify paint files for login", error);
                        return List.of();
                    });
        }
    }

    public static void broadcastPaintEvictions(MinecraftServer server, List<String> evictedHexes) {
        if (server == null || evictedHexes == null || evictedHexes.isEmpty()) return;
        PaintRegistrySavedData reg = PaintRegistrySavedData.get(server);
        long ver = reg != null
                ? reg.removeHashes(evictedHexes)
                : FreePaintServerStore.manifestSnapshot(server).manifestVersion();
        FreePaintServerStore.syncPolicy().onHashesEvicted(evictedHexes);
        broadcastPaintDelta(server, ver, List.of(), evictedHexes, List.of(), List.of(), Map.of());
    }

    private static void broadcastPaintDelta(MinecraftServer server, long manifestVersion,
                                            List<String> addedHashes, List<String> removedHashes,
                                            List<PaintPresetEntry> upsertedPresets, List<String> removedPresetIds,
                                            Map<String, byte[]> pushedBlobs) {
        if (server == null) return;
        for (String hash : pushedBlobs.keySet()) {
            paintStored(hash, null);
        }
        for (String hash : removedHashes) IMAGE_RECOVERY.forget(new Image(hash, null));
        var sync = FreePaintServerStore.syncPolicy();
        sync.onHashesEvicted(removedHashes);
        var d = new CustomAssetSyncPolicy.ManifestDelta(manifestVersion, addedHashes, removedHashes,
                upsertedPresets, removedPresetIds);
        byte[] deltaPayload = CustomBinaryCodec.encodePaintManifestDelta(new PaintManifestDeltaMsg(
                d.manifestVersion(), d.addedHashes(), d.removedHashes(),
                d.upsertedPresets(), d.removedPresetIds()));
        long now = System.currentTimeMillis();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            HexieCore.network().sendToPlayer(id, CustomNetOps.PAINT_MANIFEST_DELTA_S2C, deltaPayload);
            for (String hash : pushedBlobs.keySet()) {
                if (!sync.playerKnowsHash(id, hash)) {
                    var session = ImageTransfers.server(player);
                    session.accept(session.paints.offer(hash, now));
                }
            }
        }
    }

    private static void broadcastCarriagePaintPanelSync(ServerLevel level, UUID carriageId, Cell cell, PanelConfig config) {
        if (level == null || carriageId == null || cell == null) return;
        byte[] payload = CustomBinaryCodec.encodeCarriagePaintSyncPanel(
                new CarriagePaintSyncPanelMsg(carriageId, cell, config));
        for (ServerPlayer sp : level.players()) {
            HexieCore.network().sendToPlayer(sp.getUUID(), CustomNetOps.CARRIAGE_PAINT_SYNC_PANEL_S2C, payload);
        }
    }

    private static void broadcastCarriagePaintRoofSync(ServerLevel level, UUID carriageId, Cell cell, RoofConfig config) {
        if (level == null || carriageId == null || cell == null) return;
        byte[] payload = CustomBinaryCodec.encodeCarriagePaintSyncRoof(
                new CarriagePaintSyncRoofMsg(carriageId, cell, config));
        for (ServerPlayer sp : level.players()) {
            HexieCore.network().sendToPlayer(sp.getUUID(), CustomNetOps.CARRIAGE_PAINT_SYNC_ROOF_S2C, payload);
        }
    }

    private static void broadcastCarriagePaintOmniSync(ServerLevel level, UUID carriageId, Cell cell, OmniConfig config) {
        if (level == null || carriageId == null || cell == null) return;
        byte[] payload = CustomBinaryCodec.encodeCarriagePaintSyncOmni(
                new CarriagePaintSyncOmniMsg(carriageId, cell, config));
        for (ServerPlayer sp : level.players()) {
            HexieCore.network().sendToPlayer(sp.getUUID(), CustomNetOps.CARRIAGE_PAINT_SYNC_OMNI_S2C, payload);
        }
    }

    // =========================================================================
    // Server C2S Handlers (Pre-Auth BEFORE Depth-Guarded Binary Decode)
    // =========================================================================

    private static void handlePaintPanelApply(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        Cell cell = peekSafe(player, "PAINT_APPLY_PANEL_C2S", payload, CustomBinaryCodec::peekCell);
        if (cell == null || !canEditCell(player, cell, CustomNetOps.REACH_FREE_PAINT_APPLY_SQ)) return;
        ServerLevel level = player.serverLevel();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!(level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        PaintApplyPanelMsg msg = decodeSafe(player, "PAINT_APPLY_PANEL_C2S", payload, CustomBinaryCodec::decodePaintApplyPanel);
        if (msg == null) return;

        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, msg.config().allReferencedHashes(), msg.newBlobs());
        if (prepared == null) return;

        be.setConfig(msg.config());
        level.sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), msg.config().allReferencedHashes());

        if (!prepared.pushedBlobs().isEmpty()) {
            broadcastPreparedPaintBlobs(server, player, prepared);
        }
    }

    private static void handlePaintRoofApply(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        Cell cell = peekSafe(player, "PAINT_APPLY_ROOF_C2S", payload, CustomBinaryCodec::peekCell);
        if (cell == null || !canEditCell(player, cell, CustomNetOps.REACH_FREE_PAINT_APPLY_SQ)) return;
        ServerLevel level = player.serverLevel();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!(level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        PaintApplyRoofMsg msg = decodeSafe(player, "PAINT_APPLY_ROOF_C2S", payload, CustomBinaryCodec::decodePaintApplyRoof);
        if (msg == null) return;

        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, msg.config().allReferencedHashes(), msg.newBlobs());
        if (prepared == null) return;

        be.setConfig(msg.config());
        level.sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), msg.config().allReferencedHashes());

        if (!prepared.pushedBlobs().isEmpty()) {
            broadcastPreparedPaintBlobs(server, player, prepared);
        }
    }

    private static void handlePaintOmniApply(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        Cell cell = peekSafe(player, "PAINT_APPLY_OMNI_C2S", payload, CustomBinaryCodec::peekCell);
        if (cell == null || !canEditCell(player, cell, CustomNetOps.REACH_FREE_PAINT_APPLY_SQ)) return;
        ServerLevel level = player.serverLevel();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!(level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        PaintApplyOmniMsg msg = decodeSafe(player, "PAINT_APPLY_OMNI_C2S", payload, CustomBinaryCodec::decodePaintApplyOmni);
        if (msg == null) return;

        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, msg.config().allReferencedHashes(), msg.newBlobs());
        if (prepared == null) return;

        be.setConfig(msg.config());
        level.sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), msg.config().allReferencedHashes());

        if (!prepared.pushedBlobs().isEmpty()) {
            broadcastPreparedPaintBlobs(server, player, prepared);
        }
    }

    private static void handlePaintPresetSavePanel(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        PaintPresetSavePanelMsg msg = decodeSafe(
                player, "PAINT_PRESET_SAVE_PANEL_C2S", payload, CustomBinaryCodec::decodePaintPresetSavePanel);
        if (msg == null) return;

        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, msg.config().allReferencedHashes(), msg.newBlobs());
        if (prepared == null) return;

        String id = msg.presetId().isBlank() ? UUID.randomUUID().toString() : msg.presetId().trim();
        String name = PaintLimits.sanitizePresetName(msg.presetName());
        if (name.isEmpty()) name = CustomNetOps.DEFAULT_PANEL_PRESET_NAME;
        PanelConfig resolved = msg.config().withPreset(id, name);
        PaintPresetEntry entry = PaintPresetEntry.ofPanel(
                id, name, resolved, player.getGameProfile().getName(), System.currentTimeMillis());

        long beforeVer = FreePaintServerStore.manifestSnapshot(server).manifestVersion();
        long ver = FreePaintServerStore.upsertPreset(server, entry);
        if (ver <= beforeVer) {
            if (!prepared.pushedBlobs().isEmpty()) {
                broadcastPreparedPaintBlobs(server, player, prepared);
            }
            return;
        }
        resetAndBroadcastPresetSave(server, player, ver, entry, resolved.allReferencedHashes(), prepared);
    }

    private static void handlePaintPresetSaveRoof(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        PaintPresetSaveRoofMsg msg = decodeSafe(
                player, "PAINT_PRESET_SAVE_ROOF_C2S", payload, CustomBinaryCodec::decodePaintPresetSaveRoof);
        if (msg == null) return;

        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, msg.config().allReferencedHashes(), msg.newBlobs());
        if (prepared == null) return;

        String id = msg.presetId().isBlank() ? UUID.randomUUID().toString() : msg.presetId().trim();
        String name = PaintLimits.sanitizePresetName(msg.presetName());
        if (name.isEmpty()) name = CustomNetOps.DEFAULT_ROOF_PRESET_NAME;
        RoofConfig resolved = msg.config().withPreset(id, name);
        PaintPresetEntry entry = PaintPresetEntry.ofRoof(
                id, name, resolved, player.getGameProfile().getName(), System.currentTimeMillis());

        long beforeVer = FreePaintServerStore.manifestSnapshot(server).manifestVersion();
        long ver = FreePaintServerStore.upsertPreset(server, entry);
        if (ver <= beforeVer) {
            if (!prepared.pushedBlobs().isEmpty()) {
                broadcastPreparedPaintBlobs(server, player, prepared);
            }
            return;
        }
        resetAndBroadcastPresetSave(server, player, ver, entry, resolved.allReferencedHashes(), prepared);
    }

    private static void handlePaintPresetSaveOmni(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        PaintPresetSaveOmniMsg msg = decodeSafe(
                player, "PAINT_PRESET_SAVE_OMNI_C2S", payload, CustomBinaryCodec::decodePaintPresetSaveOmni);
        if (msg == null) return;

        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, msg.config().allReferencedHashes(), msg.newBlobs());
        if (prepared == null) return;

        String id = msg.presetId().isBlank() ? UUID.randomUUID().toString() : msg.presetId().trim();
        String name = PaintLimits.sanitizePresetName(msg.presetName());
        if (name.isEmpty()) name = CustomNetOps.DEFAULT_OMNI_PRESET_NAME;
        OmniConfig resolved = msg.config().withPreset(id, name);
        PaintPresetEntry entry = PaintPresetEntry.ofOmni(
                id, name, resolved, player.getGameProfile().getName(), System.currentTimeMillis());

        long beforeVer = FreePaintServerStore.manifestSnapshot(server).manifestVersion();
        long ver = FreePaintServerStore.upsertPreset(server, entry);
        if (ver <= beforeVer) {
            if (!prepared.pushedBlobs().isEmpty()) {
                broadcastPreparedPaintBlobs(server, player, prepared);
            }
            return;
        }
        resetAndBroadcastPresetSave(server, player, ver, entry, resolved.allReferencedHashes(), prepared);
    }

    private static void handlePaintPresetDelete(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        PaintPresetDeleteMsg msg = decodeSafe(
                player, "PAINT_PRESET_DELETE_C2S", payload, CustomBinaryCodec::decodePaintPresetDelete);
        if (msg == null || msg.presetId().isBlank()) return;

        long ver = FreePaintServerStore.deletePreset(server, msg.presetId());
        if (ver >= 0L) {
            broadcastPaintDelta(server, ver, List.of(), List.of(), List.of(), List.of(msg.presetId()), Map.of());
        }
    }

    private static void handlePaintSyncAck(ServerPlayer player, byte[] payload) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        PaintSyncAckMsg msg = decodeSafe(player, "PAINT_SYNC_ACK_C2S", payload, CustomBinaryCodec::decodePaintSyncAck);
        if (msg == null) return;

        ManifestSnapshot snap = FreePaintServerStore.manifestSnapshot(server);
        List<String> toServe = FreePaintServerStore.syncPolicy().onClientAck(
                player.getUUID(), msg.manifestVersion(), msg.missingHashes(), snap.activePaintHashes());
        if (!toServe.isEmpty()) {
            servePaintBatch(player, toServe);
        }
    }

    private static void handlePaintBatchRequest(ServerPlayer player, byte[] payload) {
        PaintBatchRequestMsg msg = decodeSafe(
                player, "PAINT_BATCH_REQUEST_C2S", payload, CustomBinaryCodec::decodePaintBatchRequest);
        if (msg == null || msg.hashes().isEmpty()) return;
        servePaintBatch(player, msg.hashes());
    }

    private static void servePaintBatch(ServerPlayer player, List<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return;
        var session = ImageTransfers.server(player);
        long now = System.currentTimeMillis();
        for (String raw : hashes) {
            String hash = normalizeHash(raw);
            if (hash != null) session.accept(session.paints.offer(hash, now));
        }
    }

    /** Hashes stay on the game thread, with one bounded worker read per lane. */
    static void pumpDownloads(ServerPlayer player, ImageTransfers.Session session) {
        var lifecycle = FreePaintServerStore.lifecycle().orElse(null);
        if (lifecycle == null) return;
        UUID id = player.getUUID();
        var paints = session.paints;
        var requested = paints.begin(CustomNetOps.MAX_BATCH_REQUEST);
        if (!requested.isEmpty() && !session.outgoing.submit(null, 0, () -> {
            Map<String, byte[]> batch = new LinkedHashMap<>();
            for (String hash : requested) {
                lifecycle.getVerifiedPaintPng(hash).ifPresent(bytes -> batch.put(hash, bytes));
            }
            return Stream.concat(ImageTransfers.paints(id, batch), Stream.of(Frame.action(() -> {
                long now = System.currentTimeMillis();
                List<String> missing = new ArrayList<>();
                for (String hash : requested) {
                    boolean sent = batch.containsKey(hash);
                    if (paints.finish(hash, sent, now) && !sent) missing.add(hash);
                }
                FreePaintServerStore.syncPolicy().markPlayerKnown(id, batch.keySet());
                if (!missing.isEmpty()) requestPaintRecovery(player, missing);
            })));
        }, paints::retry)) paints.retry();
        pumpAsset(player, session, lifecycle, true);
        pumpAsset(player, session, lifecycle, false);
    }

    private static void pumpAsset(ServerPlayer player, ImageTransfers.Session session,
                                  CustomAssetLifecyclePolicy lifecycle, boolean sticker) {
        var downloads = sticker ? session.stickers : session.assets;
        var other = sticker ? session.assets : session.stickers;
        var requested = downloads.begin(1, other);
        if (requested.isEmpty()) return;
        String hash = requested.get(0);
        UUID id = player.getUUID();
        var lane = sticker ? session.decals : session.bulk;
        if (!lane.submit(null, 0, () -> {
            var data = sticker ? lifecycle.getVerifiedStickerPng(hash) : lifecycle.getAsset(hash);
            var frames = data.isPresent() ? ImageTransfers.download(id, hash, data.get()) : Stream.<Frame>empty();
            return Stream.concat(frames, Stream.of(Frame.action(() -> {
                long now = System.currentTimeMillis();
                if (!downloads.finish(hash, data.isPresent(), now)) return;
                if (data.isPresent()) {
                    other.delivered(hash, now);
                    if (sticker) FreePaintServerStore.syncPolicy().markPlayerKnown(id, hash);
                } else if (sticker) {
                    sendStickerImageMissing(player, hash);
                    requestStickerImageRecovery(player.serverLevel(), hash, id);
                } else if (lifecycle.isRegisteredPaintHash(hash)) {
                    requestPaintRecovery(player, List.of(hash));
                }
            })));
        }, downloads::retry)) downloads.retry();
    }

    private static void handlePaintRestore(ServerPlayer player, byte[] payload) {
        if (player == null || player.getServer() == null) return;
        MinecraftServer server = player.getServer();
        PaintRestoreMsg msg = decodeSafe(player, "PAINT_RESTORE_C2S", payload, CustomBinaryCodec::decodePaintRestore);
        if (msg == null) return;
        String hash = normalizeHash(msg.hash());
        byte[] png = msg.pngBytes();
        if (hash == null || png == null || !CustomNetOps.isValidPaintBlobSize(png.length)) return;
        if (!hash.equals(ContentAddressedBlobStore.sha256(png))) return;

        Optional<SaveBlobResult> restoredOpt = FreePaintServerStore.restorePaintBlob(server, hash, png);
        if (restoredOpt.isEmpty()) return;
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), hash);
        confirmStored(player.getUUID(), AssetKind.PAINT_PNG, hash);
        paintStored(hash, player.getUUID());
    }

    private static void handleStickerUpsert(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        StickerHeader hdr = peekSafe(player, "STICKER_UPSERT_C2S", payload, CustomBinaryCodec::peekStickerHeader);
        if (hdr == null || !isHoldingStickerMode(player, hdr.mode())) return;
        if (!canEditCell(player, hdr.anchorCell(), CustomNetOps.REACH_STICKER_EDIT_SQ)) return;

        StickerUpsertMsg msg = decodeSafe(player, "STICKER_UPSERT_C2S", payload, CustomBinaryCodec::decodeStickerUpsert);
        if (msg == null) return;
        StickerEntry entry = msg.entry();
        if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()
                && !StickerServerStore.hasImage(entry.decal().imageHash())) {
            requestStickerImageRecovery(player.serverLevel(), entry.decal().imageHash(), null);
            player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
            return;
        }
        StickerServerStore.upsert(player.serverLevel(), entry);
    }

    private static void handleStickerRemove(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        Cell cell = peekSafe(player, "STICKER_REMOVE_C2S", payload, CustomBinaryCodec::peekCell);
        if (cell == null || !canEditCell(player, cell, CustomNetOps.REACH_STICKER_EDIT_SQ)) return;

        StickerRemoveMsg msg = decodeSafe(player, "STICKER_REMOVE_C2S", payload, CustomBinaryCodec::decodeStickerRemove);
        if (msg == null) return;
        StickerServerStore.removeTouching(
                player.serverLevel(),
                NeoForgeLevelBlockSpace.toBlockPos(msg.pos()),
                NeoForgeLevelBlockSpace.toDirection(msg.facing()));
    }

    private static void handleStickerImageUpload(ServerPlayer player, byte[] payload) {
        if (!canBuild(player) || !isHoldingStickerMode(player, StickerMode.DECAL)) return;

        StickerImageUploadMsg msg = decodeSafe(
                player, "STICKER_IMAGE_UP_C2S", payload, CustomBinaryCodec::decodeStickerImageUpload);
        if (msg == null) return;
        byte[] pngBytes = msg.pngBytes();
        if (!CustomNetOps.isValidStickerWireSize(pngBytes.length)) return;

        Optional<String> saved = StickerServerStore.saveImage(pngBytes);
        if (saved.isEmpty()) {
            LOGGER.warn("Rejected invalid sticker decal PNG upload from {}", player.getScoreboardName());
            player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
            return;
        }
        stickerAvailable(player, saved.get());
    }

    private static void handleStickerImageRequest(ServerPlayer player, byte[] payload) {
        StickerImageRequestMsg msg = decodeSafe(
                player, "STICKER_IMAGE_REQ_C2S", payload, CustomBinaryCodec::decodeStickerImageRequest);
        if (msg == null) return;
        String hash = normalizeHash(msg.hash());
        if (hash == null) return;
        var session = ImageTransfers.server(player);
        session.accept(session.stickers.offer(hash, System.currentTimeMillis()));
    }

    private static void handleStickerImageRestore(ServerPlayer player, byte[] payload) {
        if (player == null) return;
        StickerImageRestoreMsg msg = decodeSafe(
                player, "STICKER_IMAGE_RESTORE_C2S", payload, CustomBinaryCodec::decodeStickerImageRestore);
        if (msg == null) return;
        String hash = normalizeHash(msg.hash());
        byte[] png = msg.pngBytes();
        if (hash == null || png == null || !CustomNetOps.isValidStickerWireSize(png.length)) return;

        ServerLevel level = player.serverLevel();
        String dim = FreePaintServerStore.dimensionId(level);
        if (!STICKER_RECOVERY.isExpected(dim, hash)
                || !hash.equals(ContentAddressedBlobStore.sha256(png))
                || !StickerImageValidation.isValid(png)) {
            return;
        }
        if (!StickerServerStore.hasImage(hash)
                && StickerServerStore.saveImage(hash, png).filter(hash::equals).isPresent()) {
            stickerAvailable(player, hash);
        }
    }

    private static void handleFreePlacePlace(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        Cell cell = peekSafe(player, "FREE_PLACE_PLACE_C2S", payload, CustomBinaryCodec::peekCell);
        if (cell == null || !canEditCell(player, cell, CustomNetOps.REACH_FREE_PLACE_PLACE_SQ)) return;
        ServerLevel level = player.serverLevel();
        BlockPos placePos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!level.getBlockState(placePos).canBeReplaced()) return;

        FreePlacePlaceMsg msg = decodeSafe(
                player, "FREE_PLACE_PLACE_C2S", payload, CustomBinaryCodec::decodeFreePlacePlace);
        if (msg == null) return;

        InteractionHand hand = msg.hand() == HandSlot.OFF_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) return;
        FreePlaceBlockType type = FreePlaceBlockType.fromItem(stack);
        if (type == null || !(stack.getItem() instanceof BlockItem item)) return;
        Block block = item.getBlock();
        if (block == Blocks.AIR) return;

        FreePlaceConfig placedConfig = type.normalizeConfig(msg.config());
        BlockState placedState = block.defaultBlockState();
        if (!level.setBlock(placePos, placedState, Block.UPDATE_ALL)) return;
        if (level.getBlockEntity(placePos) instanceof FreePlaceBlockEntity be) {
            be.setConfig(placedConfig);
            level.sendBlockUpdated(placePos, placedState, placedState, Block.UPDATE_ALL);
        }
        SoundType sound = placedState.getSoundType(level, placePos, player);
        level.playSound(null, placePos, sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1.0f) / 2.0f, sound.getPitch() * 0.8f);
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
    }

    private static void handleFreePlaceUpdate(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        Cell cell = peekSafe(player, "FREE_PLACE_UPDATE_C2S", payload, CustomBinaryCodec::peekCell);
        if (cell == null || !canEditCell(player, cell, CustomNetOps.REACH_FREE_PLACE_UPDATE_SQ)) return;
        ServerLevel level = player.serverLevel();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!(level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)) return;

        FreePlaceUpdateMsg msg = decodeSafe(
                player, "FREE_PLACE_UPDATE_C2S", payload, CustomBinaryCodec::decodeFreePlaceUpdate);
        if (msg == null) return;

        // Lock modelId server-side verbatim to FreePlaceUpdatePacket
        be.setConfig(msg.config().withModel(be.config().modelId()));
        level.sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
    }

    private static void handleWorkbenchApply(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        Cell cell = peekSafe(player, "WORKBENCH_APPLY_C2S", payload, CustomBinaryCodec::peekCell);
        if (cell == null || !canEditCell(player, cell, CustomNetOps.REACH_WORKBENCH_APPLY_SQ)) return;
        ServerLevel level = player.serverLevel();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be)) return;

        // Depth-guarded recursive WorkbenchNode decode ([P1-33])
        WorkbenchApplyMsg msg = decodeSafe(
                player, "WORKBENCH_APPLY_C2S", payload, CustomBinaryCodec::decodeWorkbenchApply);
        if (msg == null) return;

        SceneConfig incoming = msg.config();
        if (!incoming.hasAnchorTaggedRoots()) {
            be.setConfig(incoming);
            level.sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
            return;
        }

        // Partition roots: untagged stay at original pos; anchor-tagged roots spawn new ModelWorkbenchBlocks
        // at origPos + (offsetX, offsetY, offsetZ) with the configured FACING & HALF.
        List<WorkbenchModels.Node> stayingRoots = new ArrayList<>();
        record PendingSplit(Direction facing, net.minecraft.world.level.block.state.properties.Half half,
                            List<WorkbenchModels.Node> roots) {}
        java.util.Map<BlockPos, PendingSplit> splitMap = new java.util.LinkedHashMap<>();
        Direction updatedOrigFacing = null;
        net.minecraft.world.level.block.state.properties.Half updatedOrigHalf = null;

        for (WorkbenchModels.Node root : incoming.roots()) {
            if (root.group() && root.anchorTag().enabled()) {
                WorkbenchModels.AnchorTag tag = root.anchorTag();
                Direction dir = faceToHorizontalDirection(tag.facing());
                net.minecraft.world.level.block.state.properties.Half half = tag.topHalf()
                        ? net.minecraft.world.level.block.state.properties.Half.TOP
                        : net.minecraft.world.level.block.state.properties.Half.BOTTOM;
                if (tag.offsetX() == 0 && tag.offsetY() == 0 && tag.offsetZ() == 0) {
                    stayingRoots.add(root.withAnchorTag(WorkbenchModels.AnchorTag.NONE));
                    updatedOrigFacing = dir;
                    updatedOrigHalf = half;
                } else {
                    BlockPos targetPos = pos.offset(tag.offsetX(), tag.offsetY(), tag.offsetZ()).immutable();
                    WorkbenchModels.Node shifted = willow.train.hexie.custom.workbench.WorkbenchTransform
                            .translateNodeRoot(root, -tag.offsetX(), -tag.offsetY(), -tag.offsetZ());
                    splitMap.computeIfAbsent(targetPos, k -> new PendingSplit(dir, half, new ArrayList<>()))
                            .roots().add(shifted);
                }
            } else {
                stayingRoots.add(root);
            }
        }

        // Update original block FIRST so stale cross-block colliders occupying targetPos are freed.
        if (updatedOrigFacing != null) {
            BlockState origState = be.getBlockState();
            if (origState.hasProperty(ModelWorkbenchBlock.FACING) && origState.hasProperty(ModelWorkbenchBlock.HALF)) {
                BlockState nextOrig = origState
                        .setValue(ModelWorkbenchBlock.FACING, updatedOrigFacing)
                        .setValue(ModelWorkbenchBlock.HALF, updatedOrigHalf);
                if (!nextOrig.equals(origState)) {
                    level.setBlock(pos, nextOrig, Block.UPDATE_ALL);
                }
            }
        }
        be.setConfig(new SceneConfig(stayingRoots, incoming.version()));

        Block wbBlock = NeoForgeCustomRegistries.MODEL_WORKBENCH.get();
        Block colliderBlock = NeoForgeCustomRegistries.MODEL_WORKBENCH_COLLIDER.get();
        boolean keptAnyBlocked = false;
        for (var entry : splitMap.entrySet()) {
            BlockPos targetPos = entry.getKey();
            PendingSplit split = entry.getValue();
            Cell targetCell = new Cell(targetPos.getX(), targetPos.getY(), targetPos.getZ());
            if (!level.isLoaded(targetPos) || !canEditCell(player, targetCell, CustomNetOps.REACH_WORKBENCH_APPLY_SQ)) {
                int ox = targetPos.getX() - pos.getX();
                int oy = targetPos.getY() - pos.getY();
                int oz = targetPos.getZ() - pos.getZ();
                for (WorkbenchModels.Node r : split.roots()) {
                    stayingRoots.add(willow.train.hexie.custom.workbench.WorkbenchTransform.translateNodeRoot(r, ox, oy, oz));
                }
                keptAnyBlocked = true;
                continue;
            }
            BlockState existing = level.getBlockState(targetPos);
            if (existing.is(wbBlock) && level.getBlockEntity(targetPos) instanceof ModelWorkbenchBlockEntity targetBe) {
                BlockState nextState = existing
                        .setValue(ModelWorkbenchBlock.FACING, split.facing())
                        .setValue(ModelWorkbenchBlock.HALF, split.half());
                if (!nextState.equals(existing)) {
                    level.setBlock(targetPos, nextState, Block.UPDATE_ALL);
                }
                List<WorkbenchModels.Node> merged = new ArrayList<>(targetBe.config().roots());
                merged.addAll(split.roots());
                targetBe.setConfig(new SceneConfig(merged, SceneConfig.CURRENT_VERSION));
                level.sendBlockUpdated(targetPos, targetBe.getBlockState(), targetBe.getBlockState(), Block.UPDATE_ALL);
            } else if (existing.isAir() || existing.canBeReplaced() || existing.is(colliderBlock)) {
                BlockState placedState = wbBlock.defaultBlockState()
                        .setValue(ModelWorkbenchBlock.FACING, split.facing())
                        .setValue(ModelWorkbenchBlock.HALF, split.half());
                level.setBlock(targetPos, placedState, Block.UPDATE_ALL);
                if (level.getBlockEntity(targetPos) instanceof ModelWorkbenchBlockEntity targetBe) {
                    targetBe.setConfig(new SceneConfig(split.roots(), SceneConfig.CURRENT_VERSION));
                    level.sendBlockUpdated(targetPos, targetBe.getBlockState(), targetBe.getBlockState(), Block.UPDATE_ALL);
                }
            } else {
                // Target occupied by solid non-replaceable block: keep safely under original workbench!
                int ox = targetPos.getX() - pos.getX();
                int oy = targetPos.getY() - pos.getY();
                int oz = targetPos.getZ() - pos.getZ();
                for (WorkbenchModels.Node r : split.roots()) {
                    stayingRoots.add(willow.train.hexie.custom.workbench.WorkbenchTransform.translateNodeRoot(r, ox, oy, oz));
                }
                keptAnyBlocked = true;
            }
        }
        if (keptAnyBlocked) {
            be.setConfig(new SceneConfig(stayingRoots, incoming.version()));
        }
        level.sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
    }

    private static Direction faceToHorizontalDirection(Face face) {
        if (face == null) return Direction.NORTH;
        return switch (face) {
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            default -> Direction.NORTH;
        };
    }

    private static void handleAssetUpload(ServerPlayer player, byte[] payload) {
        if (player == null) return;
        Optional<CustomAssetLifecyclePolicy> lifecycleOpt = FreePaintServerStore.lifecycle();
        if (lifecycleOpt.isEmpty()) return;

        AssetChunkUploadMsg msg = decodeSafe(
                player, "ASSET_CHUNK_UP_C2S", payload, CustomBinaryCodec::decodeAssetChunkUpload);
        if (msg == null) return;
        String dim = FreePaintServerStore.dimensionId(player.serverLevel());
        String normHash = normalizeHash(msg.hash());
        boolean stickerRecoveryUpload = msg.kind() == AssetKind.STICKER_PNG
                && normHash != null && STICKER_RECOVERY.isExpected(dim, normHash);
        if (!stickerRecoveryUpload) {
            if (!canBuild(player)) return;
            if (msg.kind() == AssetKind.STICKER_PNG && !isHoldingStickerMode(player, StickerMode.DECAL)) return;
        }

        if (msg.kind() == AssetKind.STICKER_PNG || msg.kind() == AssetKind.WORKBENCH_PNG
                || msg.kind() == AssetKind.WORKBENCH_MESH) {
            var session = ImageTransfers.server(player);
            var lifecycle = lifecycleOpt.get();
            UUID id = player.getUUID();
            boolean accepted = session.incoming.submit(null, payload.length, () -> {
                var result = session.staging.acceptChunk(id, msg.kind(), msg.hash(),
                        msg.chunkIndex(), msg.totalChunks(), msg.data());
                if (!result.accepted()) return Stream.of(Frame.action(session::reject));
                if (!result.completed() || session.closed) return Stream.empty();
                String hash = result.verifiedHash();
                byte[] png = result.assembled();
                boolean sticker = msg.kind() == AssetKind.STICKER_PNG;
                boolean stored = sticker ? lifecycle.saveStickerPng(hash, png).isPresent()
                        : lifecycle.saveWorkbenchAsset(msg.kind(), hash, png).isPresent();
                return Stream.of(Frame.action(() -> {
                    if (!stored) {
                        LOGGER.warn("Rejected invalid {} upload from {}", msg.kind(), player.getScoreboardName());
                        if (!stickerRecoveryUpload) player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
                        return;
                    }
                    PaintRegistrySavedData.markDirty(player.serverLevel().getServer());
                    if (sticker) stickerAvailable(player, hash);
                    else confirmStored(id, msg.kind(), hash);
                }));
            }, session::reject);
            if (!session.accept(accepted)) return;
            if (stickerRecoveryUpload) {
                IMAGE_RECOVERY.progress(new Image(normHash, dim), id, msg.chunkIndex(), System.currentTimeMillis());
            }
            return;
        }
        UploadStagingPolicy.ChunkIngestResult ingest = lifecycleOpt.get().uploadStaging().acceptChunk(
                player.getUUID(), msg.kind(), msg.hash(), msg.chunkIndex(), msg.totalChunks(), msg.data());
        if (!ingest.accepted()) {
            ImageTransfers.server(player).reject();
            LOGGER.warn("Rejected {} chunk {}/{} from {}: {}",
                    msg.kind(), msg.chunkIndex(), msg.totalChunks(),
                    player.getScoreboardName(), ingest.rejectReason());
            return;
        }
        if (!ingest.completed()) return;

        byte[] full = ingest.assembled();
        String verifiedHash = ingest.verifiedHash();
        switch (msg.kind()) {
            case PAINT_PNG -> {
                MinecraftServer server = player.getServer();
                boolean wasMissing = !FreePaintServerStore.hasVerifiedPaintBlob(verifiedHash);
                Optional<SaveBlobResult> saved = FreePaintServerStore.savePaintBlob(server, verifiedHash, full);
                if (saved.isEmpty()) {
                    player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
                    LOGGER.warn("Rejected invalid PAINT_PNG upload from {}", player.getScoreboardName());
                    return;
                }
                SaveBlobResult res = saved.get();
                confirmStored(player.getUUID(), AssetKind.PAINT_PNG, res.hash());
                if (wasMissing) {
                    FreePaintServerStore.syncPolicy().onHashesEvicted(List.of(res.hash()));
                }
                FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), res.hash());
                if ((res.newlyRegistered() || wasMissing) && server != null) {
                    broadcastPaintDelta(server, res.manifestVersion(), List.of(res.hash()), List.of(),
                            List.of(), List.of(), Map.of(res.hash(), full));
                }
            }
            case CRH_ARCHIVE -> {
                if (FreePaintServerStore.putAsset(AssetKind.CRH_ARCHIVE, verifiedHash, full).isEmpty()) {
                    LOGGER.warn("Rejected invalid CRH_ARCHIVE upload from {}", player.getScoreboardName());
                }
            }
        }
    }

    private static void handleAssetRequest(ServerPlayer player, byte[] payload) {
        AssetRequestMsg msg = decodeSafe(player, "ASSET_REQUEST_C2S", payload, CustomBinaryCodec::decodeAssetRequest);
        if (msg == null) return;
        String hash = normalizeHash(msg.hash());
        if (hash == null) return;
        var lifecycle = FreePaintServerStore.lifecycle().orElse(null);
        if (lifecycle == null) return;
        var session = ImageTransfers.server(player);
        var queue = lifecycle.isRegisteredPaintHash(hash) ? session.paints : session.assets;
        session.accept(queue.offer(hash, System.currentTimeMillis()));
    }

    // ---- Group 5: Moving-Carriage Custom Authoring Handlers (Strong-Typed Z0 Payloads, Zero SNBT) ----

    private static void handleCarriagePaintApply(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        CarriageCellHeader hdr = peekSafe(player, "CARRIAGE_PAINT_APPLY_C2S", payload, CustomBinaryCodec::peekCarriageCell);
        if (hdr == null) return;
        CarriageBlockSpace space = resolveEditableCarriage(
                player, hdr.carriageId(), hdr.localCell(), CustomNetOps.REACH_CARRIAGE_APPLY_SQ);
        if (space == null) return;
        BlockStateData prev = space.getBlock(hdr.localCell());
        if (prev == null || prev.isAir()) return;
        String path = prev.blockId().path();
        if (!"free_paint_panel".equals(path) && !"free_paint_roof".equals(path)) return;

        CarriagePaintApplyMsg msg = decodeSafe(
                player, "CARRIAGE_PAINT_APPLY_C2S", payload, CustomBinaryCodec::decodeCarriagePaintApply);
        if (msg == null) return;

        if (msg.roof()) {
            if (!"free_paint_roof".equals(path)) return;
            applyCarriagePaintRoof(player, space, prev, msg.carriageId(), msg.localCell(), msg.roofConfig(), msg.newBlobs());
        } else {
            if (!"free_paint_panel".equals(path)) return;
            applyCarriagePaintPanel(player, space, prev, msg.carriageId(), msg.localCell(), msg.panelConfig(), msg.newBlobs());
        }
    }

    private static void handleCarriagePaintApplyPanel(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        CarriageCellHeader hdr = peekSafe(
                player, "CARRIAGE_PAINT_APPLY_PANEL_C2S", payload, CustomBinaryCodec::peekCarriageCell);
        if (hdr == null) return;
        CarriageBlockSpace space = resolveEditableCarriage(
                player, hdr.carriageId(), hdr.localCell(), CustomNetOps.REACH_CARRIAGE_APPLY_SQ);
        if (space == null) return;
        BlockStateData prev = space.getBlock(hdr.localCell());
        if (prev == null || prev.isAir() || !"free_paint_panel".equals(prev.blockId().path())) return;

        CarriagePaintApplyPanelMsg msg = decodeSafe(
                player, "CARRIAGE_PAINT_APPLY_PANEL_C2S", payload, CustomBinaryCodec::decodeCarriagePaintApplyPanel);
        if (msg == null) return;
        applyCarriagePaintPanel(player, space, prev, msg.carriageId(), msg.localCell(), msg.config(), msg.newBlobs());
    }

    private static void handleCarriagePaintApplyRoof(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        CarriageCellHeader hdr = peekSafe(
                player, "CARRIAGE_PAINT_APPLY_ROOF_C2S", payload, CustomBinaryCodec::peekCarriageCell);
        if (hdr == null) return;
        CarriageBlockSpace space = resolveEditableCarriage(
                player, hdr.carriageId(), hdr.localCell(), CustomNetOps.REACH_CARRIAGE_APPLY_SQ);
        if (space == null) return;
        BlockStateData prev = space.getBlock(hdr.localCell());
        if (prev == null || prev.isAir() || !"free_paint_roof".equals(prev.blockId().path())) return;

        CarriagePaintApplyRoofMsg msg = decodeSafe(
                player, "CARRIAGE_PAINT_APPLY_ROOF_C2S", payload, CustomBinaryCodec::decodeCarriagePaintApplyRoof);
        if (msg == null) return;
        applyCarriagePaintRoof(player, space, prev, msg.carriageId(), msg.localCell(), msg.config(), msg.newBlobs());
    }

    private static void handleCarriagePaintApplyOmni(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        CarriageCellHeader hdr = peekSafe(
                player, "CARRIAGE_PAINT_APPLY_OMNI_C2S", payload, CustomBinaryCodec::peekCarriageCell);
        if (hdr == null) return;
        CarriageBlockSpace space = resolveEditableCarriage(
                player, hdr.carriageId(), hdr.localCell(), CustomNetOps.REACH_CARRIAGE_APPLY_SQ);
        if (space == null) return;
        BlockStateData prev = space.getBlock(hdr.localCell());
        if (prev == null || prev.isAir() || !"free_paint_omni".equals(prev.blockId().path())) return;

        CarriagePaintApplyOmniMsg msg = decodeSafe(
                player, "CARRIAGE_PAINT_APPLY_OMNI_C2S", payload, CustomBinaryCodec::decodeCarriagePaintApplyOmni);
        if (msg == null) return;
        applyCarriagePaintOmni(player, space, prev, msg.carriageId(), msg.localCell(), msg.config(), msg.newBlobs());
    }

    private static void applyCarriagePaintOmni(ServerPlayer player, CarriageBlockSpace space, BlockStateData prev,
                                               UUID carriageId, Cell localCell, OmniConfig config,
                                               Map<String, byte[]> newBlobs) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, config.allReferencedHashes(), newBlobs);
        if (prepared == null) return;

        FreePaintServerStore.upsertCarriageCellHashes(carriageId, localCell, config.allReferencedHashes());
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), config.allReferencedHashes());

        long baseRev = space.revision();
        space.setBlock(localCell, prev.withPayload(CustomBinaryCodec.toOmniCellData(config)));
        var changes = space.drainPendingCellChanges();
        if (!changes.isEmpty()) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(space.spaceId(), baseRev, space.revision(), changes);
            broadcastCarriagePaintOmniSync(player.serverLevel(), carriageId, localCell, config);
            NeoForgeHexieServerState.markSavedDirty();
        }
        if (!prepared.pushedBlobs().isEmpty()) {
            broadcastPreparedPaintBlobs(server, player, prepared);
        }
    }

    private static void applyCarriagePaintPanel(ServerPlayer player, CarriageBlockSpace space, BlockStateData prev,
                                                UUID carriageId, Cell localCell, PanelConfig config,
                                                Map<String, byte[]> newBlobs) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, config.allReferencedHashes(), newBlobs);
        if (prepared == null) return;

        FreePaintServerStore.upsertCarriageCellHashes(carriageId, localCell, config.allReferencedHashes());
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), config.allReferencedHashes());

        long baseRev = space.revision();
        space.setBlock(localCell, prev.withPayload(CustomBinaryCodec.toPanelCellData(config)));
        var changes = space.drainPendingCellChanges();
        if (!changes.isEmpty()) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(space.spaceId(), baseRev, space.revision(), changes);
            broadcastCarriagePaintPanelSync(player.serverLevel(), carriageId, localCell, config);
            NeoForgeHexieServerState.markSavedDirty();
        }
        if (!prepared.pushedBlobs().isEmpty()) {
            broadcastPreparedPaintBlobs(server, player, prepared);
        }
    }

    private static void applyCarriagePaintRoof(ServerPlayer player, CarriageBlockSpace space, BlockStateData prev,
                                               UUID carriageId, Cell localCell, RoofConfig config,
                                               Map<String, byte[]> newBlobs) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        PreparedPaintBlobs prepared = preparePaintBlobs(server, player, config.allReferencedHashes(), newBlobs);
        if (prepared == null) return;

        FreePaintServerStore.upsertCarriageCellHashes(carriageId, localCell, config.allReferencedHashes());
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), config.allReferencedHashes());

        long baseRev = space.revision();
        space.setBlock(localCell, prev.withPayload(CustomBinaryCodec.toRoofCellData(config)));
        var changes = space.drainPendingCellChanges();
        if (!changes.isEmpty()) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(space.spaceId(), baseRev, space.revision(), changes);
            broadcastCarriagePaintRoofSync(player.serverLevel(), carriageId, localCell, config);
            NeoForgeHexieServerState.markSavedDirty();
        }
        if (!prepared.pushedBlobs().isEmpty()) {
            broadcastPreparedPaintBlobs(server, player, prepared);
        }
    }

    private static void handleCarriageStickerUpsert(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        CarriageStickerHeader hdr = peekSafe(
                player, "CARRIAGE_STICKER_UPSERT_C2S", payload, CustomBinaryCodec::peekCarriageStickerHeader);
        if (hdr == null || !isHoldingStickerMode(player, hdr.mode())) return;
        CarriageBlockSpace space = resolveEditableCarriage(
                player, hdr.carriageId(), hdr.anchorCell(), CustomNetOps.REACH_CARRIAGE_APPLY_SQ);
        if (space == null) return;
        BlockStateData host = space.getBlock(hdr.anchorCell());
        if (host == null || host.isAir()) return;

        CarriageStickerUpsertMsg msg = decodeSafe(
                player, "CARRIAGE_STICKER_UPSERT_C2S", payload, CustomBinaryCodec::decodeCarriageStickerUpsert);
        if (msg == null) return;

        StickerEntry entry = msg.entry();
        if (entry.mode() == StickerMode.DECAL) {
            byte[] pngBytes = msg.optionalDecalPng();
            if (pngBytes != null && pngBytes.length > 0) {
                Optional<String> stored = StickerServerStore.saveImage(pngBytes);
                if (stored.isEmpty()) {
                    player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
                    return;
                }
                String hash = stored.get();
                entry = entry.withDecal(new DecalParams(
                        hash, entry.decal().width(), entry.decal().height(),
                        entry.decal().rotationDegrees(), entry.decal().offsetU(), entry.decal().offsetV()));
                stickerAvailable(player, hash);
            } else if (entry.decal().hasImage()) {
                String norm = normalizeHash(entry.decal().imageHash());
                if (norm == null || !StickerServerStore.hasImage(norm)) {
                    if (norm != null) {
                        requestStickerImageRecovery(player.serverLevel(), norm, null);
                    }
                    player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
                    return;
                }
                if (!norm.equals(entry.decal().imageHash())) {
                    entry = entry.withDecal(new DecalParams(
                            norm, entry.decal().width(), entry.decal().height(),
                            entry.decal().rotationDegrees(), entry.decal().offsetU(), entry.decal().offsetV()));
                }
            } else {
                player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
                return;
            }
        }

        // Replace any existing sticker on the same (anchorCell, facing) and release its owner-keyed lease
        for (AttachmentData att : new ArrayList<>(space.attachmentsAt(entry.anchorCell()))) {
            Optional<StickerAttachmentPayload> existing = att.payloadAs(StickerAttachmentPayload.class);
            if (existing.isPresent() && existing.get().faceDir() == entry.facing()) {
                space.removeAttachment(att.attachmentId());
                FreePaintServerStore.releaseCarriageSticker(msg.carriageId(), att.attachmentId());
            }
        }

        StickerAttachmentPayload typed = CustomBinaryCodec.toStickerAttachment(entry);
        space.putAttachment(entry.anchorCell(), AttachmentData.sticker(typed));
        if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()) {
            FreePaintServerStore.upsertCarriageStickerHashes(
                    msg.carriageId(), entry.id(), Set.of(entry.decal().imageHash()));
        } else {
            FreePaintServerStore.releaseCarriageSticker(msg.carriageId(), entry.id());
        }
        NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
        NeoForgeHexieServerState.markSavedDirty();
    }

    private static void handleCarriageStickerRemove(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        CarriageCellHeader hdr = peekSafe(
                player, "CARRIAGE_STICKER_REMOVE_C2S", payload, CustomBinaryCodec::peekCarriageCell);
        if (hdr == null) return;
        CarriageBlockSpace space = resolveEditableCarriage(
                player, hdr.carriageId(), hdr.localCell(), CustomNetOps.REACH_CARRIAGE_APPLY_SQ);
        if (space == null) return;

        CarriageStickerRemoveMsg msg = decodeSafe(
                player, "CARRIAGE_STICKER_REMOVE_C2S", payload, CustomBinaryCodec::decodeCarriageStickerRemove);
        if (msg == null) return;

        boolean removedAny = false;
        for (AttachmentData att : new ArrayList<>(space.allAttachments())) {
            StickerAttachmentPayload sticker = att.payloadAs(StickerAttachmentPayload.class).orElse(null);
            if (sticker != null && sticker.faceDir() == msg.facing()
                    && (msg.localCell().equals(sticker.anchorCell())
                    || sticker.affectedCells().contains(msg.localCell()))) {
                space.removeAttachment(att.attachmentId());
                FreePaintServerStore.releaseCarriageSticker(msg.carriageId(), att.attachmentId());
                removedAny = true;
            }
        }
        if (removedAny) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
            NeoForgeHexieServerState.markSavedDirty();
        }
    }

    private static void handleCarriageWorkbenchApply(ServerPlayer player, byte[] payload) {
        if (!canBuild(player)) return;
        CarriageCellHeader hdr = peekSafe(
                player, "CARRIAGE_WORKBENCH_APPLY_C2S", payload, CustomBinaryCodec::peekCarriageCell);
        if (hdr == null) return;
        CarriageBlockSpace space = resolveEditableCarriage(
                player, hdr.carriageId(), hdr.localCell(), CustomNetOps.REACH_WORKBENCH_APPLY_SQ);
        if (space == null) return;
        BlockStateData prev = space.getBlock(hdr.localCell());
        if (prev == null || prev.isAir() || !"model_workbench".equals(prev.blockId().path())) return;

        CarriageWorkbenchApplyMsg msg = decodeSafe(
                player, "CARRIAGE_WORKBENCH_APPLY_C2S", payload, CustomBinaryCodec::decodeCarriageWorkbenchApply);
        if (msg == null) return;

        boolean doorOpen = prev.payloadAs(ModelWorkbenchCellData.class)
                .map(ModelWorkbenchCellData::doorOpen)
                .orElse("true".equalsIgnoreCase(prev.properties().get("open")));
        List<Cell> colliderOffsets = new ArrayList<>(msg.config().spannedExternalCells());
        ModelWorkbenchCellData nextCell = CustomBinaryCodec.toWorkbenchCellData(msg.config(), doorOpen, colliderOffsets);

        Set<String> allHashes = new LinkedHashSet<>(msg.config().referencedAssetHashes());
        for (AssetHash h : CustomArchiveParticipant.collectTransitiveWorkbenchTextures(
                nextCell, ah -> FreePaintServerStore.getAsset(ah.hex()))) {
            allHashes.add(h.hex());
        }
        FreePaintServerStore.upsertCarriageCellHashes(msg.carriageId(), msg.localCell(), allHashes);

        long baseRev = space.revision();
        space.setBlock(msg.localCell(), prev.withPayload(nextCell));
        var changes = space.drainPendingCellChanges();
        if (!changes.isEmpty()) {
            NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(space.spaceId(), baseRev, space.revision(), changes);
            NeoForgeHexieServerState.markSavedDirty();
        }
    }

    // =========================================================================
    // Client S2C Handlers
    // =========================================================================

    private static void handleAssetChunkDownloadClient(byte[] payload) {
        AssetChunkDownloadMsg msg = decodeClientSafe(
                "ASSET_CHUNK_DN_S2C", payload, CustomBinaryCodec::decodeAssetChunkDownload);
        if (msg == null) return;
        var session = ImageTransfers.client();
        if (session == null) return;
        Runnable retry = () -> clientChunkInterrupted.accept(msg.hash());
        boolean accepted = session.incoming.submit(null, payload.length, () -> {
            var result = session.staging.acceptChunk(CLIENT_STAGING_KEY, AssetKind.WORKBENCH_MESH,
                    msg.hash(), msg.chunkIndex(), msg.totalChunks(), msg.data());
            if (!result.accepted()) return Stream.of(Frame.action(retry));
            if (!result.completed()) return Stream.empty();
            byte[] bytes = result.assembled();
            return Stream.of(Frame.action(() -> clientAssetReceiver.accept(result.verifiedHash(), bytes)));
        }, retry);
        if (accepted) clientChunkProgress.accept(msg.hash());
        else retry.run();
    }

    private static void handleStickerChunkSyncClient(byte[] payload) {
        StickerChunkSyncMsg msg = decodeClientSafe(
                "STICKER_CHUNK_SYNC_S2C", payload, CustomBinaryCodec::decodeStickerChunkSync);
        if (msg == null) return;
        ChunkPos cpos = new ChunkPos(msg.chunkX(), msg.chunkZ());
        StickerChunkSyncReceiver modern = clientStickerChunkSyncReceiver;
        if (modern != null) {
            modern.onStickerChunkSync(msg.dimensionId(), cpos, msg.revision(), msg.entries());
        } else {
            clientStickerChunkReceiver.accept(cpos, msg.entries());
        }
    }

    private static void handleStickerImageSyncClient(byte[] payload) {
        StickerImageSyncMsg msg = decodeClientSafe(
                "STICKER_IMAGE_SYNC_S2C", payload, CustomBinaryCodec::decodeStickerImageSync);
        if (msg == null) return;
        BiConsumer<String, byte[]> stickerReceiver = clientStickerImageReceiver;
        if (stickerReceiver != null) {
            stickerReceiver.accept(msg.hash(), msg.pngBytes());
        } else {
            clientAssetReceiver.accept(msg.hash(), msg.pngBytes());
        }
    }

    private static void handleStickerImageMissingClient(byte[] payload) {
        StickerImageMissingMsg msg = decodeClientSafe(
                "STICKER_IMAGE_MISSING_S2C", payload, CustomBinaryCodec::decodeStickerImageMissing);
        if (msg == null || msg.hash().isEmpty()) return;
        clientStickerImageMissingReceiver.accept(msg.hash());
    }

    private static void handlePaintManifestClient(byte[] payload) {
        PaintManifestMsg msg = decodeClientSafe(
                "PAINT_MANIFEST_S2C", payload, CustomBinaryCodec::decodePaintManifest);
        if (msg == null) return;
        clientPaintManifestReceiver.onManifest(msg.manifestVersion(), msg.activeHashes(), msg.presets());
    }

    private static void handlePaintDeltaClient(byte[] payload) {
        PaintManifestDeltaMsg msg = decodeClientSafe(
                "PAINT_MANIFEST_DELTA_S2C", payload, CustomBinaryCodec::decodePaintManifestDelta);
        if (msg == null) return;
        clientPaintDeltaReceiver.onDelta(
                msg.manifestVersion(), msg.addedHashes(), msg.removedHashes(),
                msg.upsertedPresets(), msg.removedPresetIds());
    }

    private static void handlePaintBatchDataClient(byte[] payload) {
        PaintBatchDataMsg msg = decodeClientSafe(
                "PAINT_BATCH_DATA_S2C", payload, CustomBinaryCodec::decodePaintBatchData);
        if (msg == null || msg.blobs().isEmpty()) return;
        clientPaintBatchReceiver.accept(msg.blobs());
    }

    private static void handlePaintMissingClient(byte[] payload) {
        PaintMissingMsg msg = decodeClientSafe(
                "PAINT_MISSING_S2C", payload, CustomBinaryCodec::decodePaintMissing);
        if (msg == null || msg.missingHashes().isEmpty()) return;
        clientPaintMissingReceiver.onPaintMissing(msg.missingHashes(), msg.requestRecovery());
    }

    private static void handleCarriagePaintPanelSyncClient(byte[] payload) {
        CarriagePaintSyncPanelMsg msg = decodeClientSafe(
                "CARRIAGE_PAINT_SYNC_PANEL_S2C", payload, CustomBinaryCodec::decodeCarriagePaintSyncPanel);
        if (msg == null) return;
        clientCarriagePanelSyncReceiver.onCarriagePanelSync(msg.carriageId(), msg.localCell(), msg.config());
    }

    private static void handleCarriagePaintRoofSyncClient(byte[] payload) {
        CarriagePaintSyncRoofMsg msg = decodeClientSafe(
                "CARRIAGE_PAINT_SYNC_ROOF_S2C", payload, CustomBinaryCodec::decodeCarriagePaintSyncRoof);
        if (msg == null) return;
        clientCarriageRoofSyncReceiver.onCarriageRoofSync(msg.carriageId(), msg.localCell(), msg.config());
    }

    private static void handleCarriagePaintOmniSyncClient(byte[] payload) {
        CarriagePaintSyncOmniMsg msg = decodeClientSafe(
                "CARRIAGE_PAINT_SYNC_OMNI_S2C", payload, CustomBinaryCodec::decodeCarriagePaintSyncOmni);
        if (msg == null) return;
        clientCarriageOmniSyncReceiver.onCarriageOmniSync(msg.carriageId(), msg.localCell(), msg.config());
    }

    // =========================================================================
    // Pre-Auth, Inline Blob Storage & Codec Harness Helpers
    // =========================================================================

    private static PreparedPaintBlobs preparePaintBlobs(
            MinecraftServer server, ServerPlayer player, Collection<String> referencedHashes,
            Map<String, byte[]> newBlobs) {
        Optional<PreparedPaintBlobs> preparedOpt = FreePaintServerStore.preparePaintBlobs(
                server, referencedHashes, newBlobs);
        if (preparedOpt.isEmpty()) {
            List<String> missing = new ArrayList<>();
            if (referencedHashes != null) {
                for (String raw : referencedHashes) {
                    String h = normalizeHash(raw);
                    if (h != null && !FreePaintServerStore.hasVerifiedPaintBlob(h) && !missing.contains(h)) {
                        missing.add(h);
                    }
                }
            }
            if (!missing.isEmpty()) {
                requestPaintRecovery(player, missing, true);
            }
            player.displayClientMessage(Component.translatable(MSG_MISSING_IMAGE), true);
            return null;
        }
        PreparedPaintBlobs prepared = preparedOpt.get();
        FreePaintServerStore.syncPolicy().markPlayerKnown(player.getUUID(), prepared.pushedBlobs().keySet());
        return prepared;
    }

    private static void broadcastPreparedPaintBlobs(
            MinecraftServer server, ServerPlayer sender, PreparedPaintBlobs prepared) {
        if (server == null || prepared == null || prepared.pushedBlobs().isEmpty()) return;
        // Clear pushed hashes from other players' known sets so repaired existing hashes reach waiting clients.
        FreePaintServerStore.syncPolicy().onHashesEvicted(prepared.pushedBlobs().keySet());
        if (sender != null) {
            FreePaintServerStore.syncPolicy().markPlayerKnown(sender.getUUID(), prepared.pushedBlobs().keySet());
        }
        broadcastPaintDelta(server, prepared.manifestVersion(), prepared.addedHashes(), List.of(),
                List.of(), List.of(), prepared.pushedBlobs());
    }

    private static void resetAndBroadcastPresetSave(
            MinecraftServer server, ServerPlayer sender, long ver, PaintPresetEntry entry,
            Collection<String> referencedHashes, PreparedPaintBlobs prepared) {
        if (!prepared.pushedBlobs().isEmpty()) {
            FreePaintServerStore.syncPolicy().onHashesEvicted(prepared.pushedBlobs().keySet());
        }
        FreePaintServerStore.syncPolicy().markPlayerKnown(sender.getUUID(), referencedHashes);
        broadcastPaintDelta(server, ver, prepared.addedHashes(), List.of(),
                List.of(entry), List.of(), prepared.pushedBlobs());
    }

    private static boolean canBuild(ServerPlayer player) {
        return player != null && player.mayBuild() && !player.isSpectator();
    }

    private static boolean canEditCell(ServerPlayer player, Cell cell, double maxReachSq) {
        if (!canBuild(player) || cell == null) return false;
        ServerLevel level = player.serverLevel();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!level.isLoaded(pos)) return false;
        double distSq = player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        return CustomNetOps.isWithinReachSq(distSq, maxReachSq);
    }

    private static CarriageBlockSpace resolveEditableCarriage(ServerPlayer player, UUID carriageId,
                                                              Cell localCell, double maxReachSq) {
        if (!canBuild(player) || carriageId == null || localCell == null) return null;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return null;
        Optional<CarriageBlockSpace> spaceOpt = sim.consists().blockSpace(carriageId);
        if (spaceOpt.isEmpty()) return null;

        String playerDim = player.serverLevel().dimension().location().toString();
        Optional<String> consistDim = sim.consists().consistOfCarriage(carriageId)
                .flatMap(topo -> sim.runtimeState(topo.trainId())
                        .map(TrainSimulationWorld.ConsistState::dimensionId)
                        .or(() -> Optional.ofNullable(topo.dimensionId())));
        if (consistDim.isPresent() && !consistDim.get().isBlank() && !consistDim.get().equals(playerDim)) {
            return null;
        }

        CarriageBlockSpace space = spaceOpt.get();
        Vec cellWorld = space.worldPose().transform(
                new Vec(localCell.x() + 0.5, localCell.y() + 0.5, localCell.z() + 0.5));
        Vec originWorld = space.worldPose().position();
        double cellDistSq = player.distanceToSqr(cellWorld.x(), cellWorld.y(), cellWorld.z());
        double originDistSq = player.distanceToSqr(originWorld.x(), originWorld.y(), originWorld.z());
        if (!CustomNetOps.isWithinReachSq(Math.min(cellDistSq, originDistSq), maxReachSq)) {
            return null;
        }
        return space;
    }

    private static boolean isHoldingStickerMode(ServerPlayer player, StickerMode mode) {
        if (player == null || mode == null) return false;
        if (player.getMainHandItem().getItem() instanceof CustomStickerItem main && main.mode() == mode) return true;
        return player.getOffhandItem().getItem() instanceof CustomStickerItem off && off.mode() == mode;
    }

    private static Map<String, byte[]> enrichOutgoingPaintBlobs(
            Collection<String> referencedHashes, Map<String, byte[]> explicitBlobs, int maxBlobs) {
        if (maxBlobs <= 0) return Map.of();
        Map<String, byte[]> out = new LinkedHashMap<>(sanitizeOutgoingPaintBlobs(explicitBlobs, maxBlobs));
        if (referencedHashes != null && out.size() < maxBlobs) {
            Function<String, byte[]> lookup = clientPaintBlobLookup;
            for (String raw : referencedHashes) {
                if (out.size() >= maxBlobs) break;
                String hash = normalizeHash(raw);
                if (hash == null || out.containsKey(hash)) continue;
                byte[] cached = lookup.apply(hash);
                if (cached != null && CustomNetOps.isValidPaintBlobSize(cached.length)
                        && hash.equals(ContentAddressedBlobStore.sha256(cached))) {
                    out.put(hash, cached);
                }
            }
        }
        // The editor may have queued freshly exported pixels before sending the edit.
        var session = ImageTransfers.client();
        if (session != null) out.keySet().removeIf(hash -> session.outgoing.contains(AssetKind.PAINT_PNG + ":" + hash));
        return out;
    }

    private static Map<String, byte[]> sanitizeOutgoingPaintBlobs(Map<String, byte[]> blobs, int maxBlobs) {
        if (blobs == null || blobs.isEmpty() || maxBlobs <= 0) return Map.of();
        Map<String, byte[]> out = new LinkedHashMap<>(Math.min(blobs.size(), maxBlobs));
        for (var e : blobs.entrySet()) {
            if (out.size() >= maxBlobs) break;
            byte[] png = e.getValue();
            if (png == null || !CustomNetOps.isValidPaintBlobSize(png.length)) continue;
            String hash = normalizeOrComputeHash(e.getKey(), png);
            out.put(hash, png);
        }
        return out;
    }

    private static String normalizeHash(String hash) {
        if (hash == null) return null;
        String norm = hash.trim().toLowerCase(Locale.ROOT);
        return CustomNetOps.isValidSha256Hex(norm) ? norm : null;
    }

    private static String normalizeOrComputeHash(String hash, byte[] bytes) {
        String norm = normalizeHash(hash);
        return norm != null ? norm : AssetHash.ofBytes(bytes).hex();
    }

    private static <T> T peekSafe(ServerPlayer player, String label, byte[] payload, Function<byte[], T> peeker) {
        try {
            return peeker.apply(payload);
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Rejected malformed {} header from {}: {}", label, player.getScoreboardName(), ex.getMessage());
            return null;
        }
    }

    private static <T> T decodeSafe(ServerPlayer player, String label, byte[] payload, Function<byte[], T> decoder) {
        try {
            return decoder.apply(payload);
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Rejected malformed/over-depth {} from {}: {}", label, player.getScoreboardName(), ex.getMessage());
            return null;
        }
    }

    private static <T> T decodeClientSafe(String label, byte[] payload, Function<byte[], T> decoder) {
        try {
            return decoder.apply(payload);
        } catch (IllegalArgumentException ex) {
            LOGGER.warn("Dropped malformed S2C {}: {}", label, ex.getMessage());
            return null;
        }
    }

    @FunctionalInterface
    private interface PlayerHandler {
        void handle(ServerPlayer player, byte[] payload);
    }

    private static void registerPaintEdit(PacketId id, PlayerHandler handler) {
        PAINT_EDITS.put(CustomNetOps.spec(id).opcode(), handler);
        registerAfterUploads(id, handler);
    }

    private static void handlePaintEditChunk(ServerPlayer player, byte[] payload) {
        if (!canBuild(player) || payload.length > ImageTransfers.FRAME_BYTES) return;
        var part = decodeSafe(player, "PAINT_EDIT_CHUNK_C2S", payload, CustomBinaryCodec::decodeAssetChunkDownload);
        if (part == null || part.totalChunks() > 16) return;
        var session = ImageTransfers.server(player);
        UUID id = player.getUUID();
        session.accept(session.incoming.submit(null, payload.length, () -> {
            var result = session.edits.acceptChunk(id, part.hash(), part.chunkIndex(), part.totalChunks(),
                    part.data(), System.currentTimeMillis());
            if (!result.accepted()) return Stream.of(Frame.action(session::reject));
            if (!result.completed()) return Stream.empty();
            byte[] edit = result.assembled();
            if (edit.length <= ImageTransfers.FRAME_BYTES) return Stream.empty();
            byte[] body = Arrays.copyOfRange(edit, 1, edit.length);
            return Stream.of(Frame.action(() -> {
                PlayerHandler handler = PAINT_EDITS.get(edit[0]);
                if (handler != null) handler.handle(player, body);
            }));
        }, session::reject));
    }

    private static void registerAfterUploads(PacketId id, PlayerHandler handler) {
        registerC2S(id, (player, bytes) -> afterPlayerUploads(player, bytes.length, () -> handler.handle(player, bytes)));
    }

    private static boolean sendAfterUploads(PacketId id, byte[] bytes) {
        var session = ImageTransfers.client();
        if (session == null) return false;
        Runnable send = () -> sendC2S(id, bytes);
        if (id.equals(CustomNetOps.WORKBENCH_APPLY_C2S) || id.equals(CustomNetOps.CARRIAGE_WORKBENCH_APPLY_C2S)) {
            return session.accept(session.bulk.afterPending(bytes.length, send, session::reject));
        }
        if (session.awaitStickerRepair) {
            return session.accept(session.decals.afterPending(bytes.length,
                    () -> session.accept(session.repairs.afterPending(bytes.length, send, session::reject)),
                    session::reject));
        }
        return session.accept(session.decals.afterPending(bytes.length, send, session::reject));
    }

    private static void registerC2S(PacketId id, PlayerHandler handler) {
        HexieCore.network().register(PacketDirection.C2S, id, (ctx, payload) -> {
            UUID sender = ctx.senderPlayerId().orElse(null);
            if (sender == null) return;
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            ServerPlayer player = server.getPlayerList().getPlayer(sender);
            if (player != null) handler.handle(player, payload);
        });
    }

    private static void registerS2C(PacketId id, Consumer<byte[]> handler) {
        HexieCore.network().register(PacketDirection.S2C, id, (ctx, payload) -> handler.accept(payload));
    }

    private static void sendC2S(PacketId id, byte[] payload) {
        HexieCore.network().sendToServer(id, payload);
    }

    /** Shared Netty buffer encoding helper used by platform pack UI handlers. */
    public static byte[] encode(Consumer<FriendlyByteBuf> writer) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            writer.accept(buf);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            return out;
        } finally {
            buf.release();
        }
    }
}
