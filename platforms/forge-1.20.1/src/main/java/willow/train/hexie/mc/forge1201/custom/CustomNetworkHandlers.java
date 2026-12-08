package willow.train.hexie.mc.forge1201.custom;

import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Pure-V3 Z9 Custom networking over {@link HexieCore#network()}:
 * handles FreePaint panel/roof updates, FreeSticker chunk sync/upsert/remove, FreePlace updates,
 * ModelWorkbench scene applies, and chunked content-addressed asset upload/fetch.
 */
public final class CustomNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Custom-Net");
    private static final int CHUNK_SLICE_BYTES = 512 * 1024;

    public static final PacketId PAINT_PANEL_APPLY = new PacketId(HexieCore.MOD_ID, "custom/paint_panel_apply");
    public static final PacketId PAINT_ROOF_APPLY = new PacketId(HexieCore.MOD_ID, "custom/paint_roof_apply");
    public static final PacketId ASSET_UPLOAD = new PacketId(HexieCore.MOD_ID, "custom/asset_upload");
    public static final PacketId ASSET_REQUEST = new PacketId(HexieCore.MOD_ID, "custom/asset_request");
    public static final PacketId ASSET_RESPONSE = new PacketId(HexieCore.MOD_ID, "custom/asset_response");
    public static final PacketId STICKER_UPSERT = new PacketId(HexieCore.MOD_ID, "custom/sticker_upsert");
    public static final PacketId STICKER_REMOVE = new PacketId(HexieCore.MOD_ID, "custom/sticker_remove");
    public static final PacketId STICKER_CHUNK_SYNC = new PacketId(HexieCore.MOD_ID, "custom/sticker_chunk_sync");
    public static final PacketId FREEPLACE_UPDATE = new PacketId(HexieCore.MOD_ID, "custom/freeplace_update");
    public static final PacketId WORKBENCH_APPLY = new PacketId(HexieCore.MOD_ID, "custom/workbench_apply");

    private static volatile boolean registered;
    private static final Map<String, byte[][]> SERVER_UPLOAD_STAGING = new ConcurrentHashMap<>();
    private static final Map<String, byte[][]> CLIENT_DOWNLOAD_STAGING = new ConcurrentHashMap<>();

    // Decoupled client S2C receivers installed by CustomClientInit
    private static volatile BiConsumer<String, byte[]> clientAssetReceiver = (h, b) -> {};
    private static volatile BiConsumer<ChunkPos, List<StickerEntry>> clientStickerChunkReceiver = (cp, l) -> {};
    private static volatile BiPredicate<BlockPos, Direction> clientStickerTouchQuery = (p, f) -> false;

    private CustomNetworkHandlers() {}

    public static void setClientReceivers(BiConsumer<String, byte[]> assetReceiver,
                                          BiConsumer<ChunkPos, List<StickerEntry>> stickerChunkReceiver,
                                          BiPredicate<BlockPos, Direction> touchQuery) {
        clientAssetReceiver = assetReceiver != null ? assetReceiver : (h, b) -> {};
        clientStickerChunkReceiver = stickerChunkReceiver != null ? stickerChunkReceiver : (cp, l) -> {};
        clientStickerTouchQuery = touchQuery != null ? touchQuery : (p, f) -> false;
    }

    public static boolean clientHasStickerTouching(BlockPos pos, Direction face) {
        return clientStickerTouchQuery.test(pos, face);
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        registerC2S(PAINT_PANEL_APPLY, CustomNetworkHandlers::handlePaintPanelApply);
        registerC2S(PAINT_ROOF_APPLY, CustomNetworkHandlers::handlePaintRoofApply);
        registerC2S(ASSET_UPLOAD, CustomNetworkHandlers::handleAssetUpload);
        registerC2S(ASSET_REQUEST, CustomNetworkHandlers::handleAssetRequest);
        registerC2S(STICKER_UPSERT, CustomNetworkHandlers::handleStickerUpsert);
        registerC2S(STICKER_REMOVE, CustomNetworkHandlers::handleStickerRemove);
        registerC2S(FREEPLACE_UPDATE, CustomNetworkHandlers::handleFreePlaceUpdate);
        registerC2S(WORKBENCH_APPLY, CustomNetworkHandlers::handleWorkbenchApply);

        HexieCore.network().register(PacketDirection.S2C, ASSET_RESPONSE, (ctx, payload) -> handleAssetResponseClient(payload));
        HexieCore.network().register(PacketDirection.S2C, STICKER_CHUNK_SYNC, (ctx, payload) -> handleStickerChunkSyncClient(payload));
    }

    // ---- Client -> Server Senders ----

    public static void sendPaintPanelApply(BlockPos pos, PanelConfig config) {
        sendC2S(PAINT_PANEL_APPLY, buf -> {
            buf.writeBlockPos(pos);
            FreePaintNbtCodec.writePanelBuf(buf, config);
        });
    }

    public static void sendPaintRoofApply(BlockPos pos, RoofConfig config) {
        sendC2S(PAINT_ROOF_APPLY, buf -> {
            buf.writeBlockPos(pos);
            FreePaintNbtCodec.writeRoofBuf(buf, config);
        });
    }

    public static void sendAssetUpload(AssetKind kind, String hash, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > kind.maxBytes()) return;
        int totalChunks = Math.max(1, (bytes.length + CHUNK_SLICE_BYTES - 1) / CHUNK_SLICE_BYTES);
        for (int i = 0; i < totalChunks; i++) {
            int off = i * CHUNK_SLICE_BYTES;
            int len = Math.min(CHUNK_SLICE_BYTES, bytes.length - off);
            byte[] slice = new byte[len];
            System.arraycopy(bytes, off, slice, 0, len);
            final int idx = i;
            sendC2S(ASSET_UPLOAD, buf -> {
                buf.writeEnum(kind);
                buf.writeUtf(hash, 80);
                buf.writeVarInt(idx);
                buf.writeVarInt(totalChunks);
                buf.writeByteArray(slice);
            });
        }
    }

    public static void sendAssetRequest(String hash) {
        sendC2S(ASSET_REQUEST, buf -> buf.writeUtf(hash, 80));
    }

    public static void sendStickerUpsert(StickerEntry entry) {
        sendC2S(STICKER_UPSERT, buf -> StickerNbtCodec.writeBuf(buf, entry));
    }

    public static void sendStickerRemove(BlockPos pos, Direction face) {
        sendC2S(STICKER_REMOVE, buf -> {
            buf.writeBlockPos(pos);
            buf.writeEnum(face);
        });
    }

    public static void sendFreePlaceUpdate(BlockPos pos, FreePlaceConfig cfg) {
        sendC2S(FREEPLACE_UPDATE, buf -> {
            buf.writeBlockPos(pos);
            FreePlaceNbtCodec.writeBuf(buf, cfg);
        });
    }

    public static void sendWorkbenchApply(BlockPos pos, SceneConfig cfg) {
        sendC2S(WORKBENCH_APPLY, buf -> {
            buf.writeBlockPos(pos);
            WorkbenchNbtCodec.writeSceneBuf(buf, cfg);
        });
    }

    // ---- Server -> Client Senders ----

    public static void sendStickerChunkSync(ServerPlayer player, ChunkPos cpos, List<StickerEntry> entries) {
        byte[] payload = encode(buf -> {
            buf.writeInt(cpos.x);
            buf.writeInt(cpos.z);
            buf.writeVarInt(entries.size());
            for (StickerEntry e : entries) StickerNbtCodec.writeBuf(buf, e);
        });
        HexieCore.network().sendToPlayer(player.getUUID(), STICKER_CHUNK_SYNC, payload);
    }

    public static void sendAssetResponse(ServerPlayer player, String hash, byte[] bytes) {
        if (bytes == null || bytes.length == 0) return;
        int totalChunks = Math.max(1, (bytes.length + CHUNK_SLICE_BYTES - 1) / CHUNK_SLICE_BYTES);
        for (int i = 0; i < totalChunks; i++) {
            int off = i * CHUNK_SLICE_BYTES;
            int len = Math.min(CHUNK_SLICE_BYTES, bytes.length - off);
            byte[] slice = new byte[len];
            System.arraycopy(bytes, off, slice, 0, len);
            final int idx = i;
            byte[] payload = encode(buf -> {
                buf.writeUtf(hash, 80);
                buf.writeVarInt(idx);
                buf.writeVarInt(totalChunks);
                buf.writeByteArray(slice);
            });
            HexieCore.network().sendToPlayer(player.getUUID(), ASSET_RESPONSE, payload);
        }
    }

    // ---- Server Handlers ----

    private static void handlePaintPanelApply(ServerPlayer player, byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        BlockPos pos = buf.readBlockPos();
        PanelConfig cfg = FreePaintNbtCodec.readPanelBuf(buf);
        if (!canEdit(player, pos)) return;
        if (player.serverLevel().getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
            be.setConfig(cfg);
            player.serverLevel().sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
        }
    }

    private static void handlePaintRoofApply(ServerPlayer player, byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        BlockPos pos = buf.readBlockPos();
        RoofConfig cfg = FreePaintNbtCodec.readRoofBuf(buf);
        if (!canEdit(player, pos)) return;
        if (player.serverLevel().getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be) {
            be.setConfig(cfg);
            player.serverLevel().sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
        }
    }

    private static void handleAssetUpload(ServerPlayer player, byte[] payload) {
        if (!player.mayBuild()) return;
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        AssetKind kind = buf.readEnum(AssetKind.class);
        String hash = buf.readUtf(80);
        int idx = buf.readVarInt();
        int total = Math.max(1, Math.min(32, buf.readVarInt()));
        byte[] slice = buf.readByteArray(CHUNK_SLICE_BYTES + 64);
        if (idx < 0 || idx >= total) return;

        byte[] full = assembleChunk(SERVER_UPLOAD_STAGING, player.getUUID() + ":" + hash, idx, total, slice);
        if (full != null) {
            Optional<String> stored = FreePaintServerStore.putAsset(kind, full);
            if (stored.isEmpty()) {
                LOGGER.warn("Rejected invalid {} upload from {}", kind, player.getScoreboardName());
            }
        }
    }

    private static void handleAssetRequest(ServerPlayer player, byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        String hash = buf.readUtf(80);
        FreePaintServerStore.getAsset(hash).ifPresent(bytes -> sendAssetResponse(player, hash, bytes));
    }

    private static void handleStickerUpsert(ServerPlayer player, byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        StickerEntry entry = StickerNbtCodec.readBuf(buf);
        BlockPos anchor = new BlockPos(entry.anchorCell().x(), entry.anchorCell().y(), entry.anchorCell().z());
        if (!canEdit(player, anchor)) return;
        StickerServerStore.upsert(player.serverLevel(), entry);
    }

    private static void handleStickerRemove(ServerPlayer player, byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        BlockPos pos = buf.readBlockPos();
        Direction face = buf.readEnum(Direction.class);
        if (!canEdit(player, pos)) return;
        StickerServerStore.removeTouching(player.serverLevel(), pos, face);
    }

    private static void handleFreePlaceUpdate(ServerPlayer player, byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        BlockPos pos = buf.readBlockPos();
        FreePlaceConfig cfg = FreePlaceNbtCodec.readBuf(buf);
        if (!canEdit(player, pos)) return;
        if (player.serverLevel().getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            be.setConfig(cfg);
            player.serverLevel().sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
        }
    }

    private static void handleWorkbenchApply(ServerPlayer player, byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        BlockPos pos = buf.readBlockPos();
        SceneConfig cfg = WorkbenchNbtCodec.readSceneBuf(buf);
        if (!canEdit(player, pos)) return;
        ServerLevel sl = player.serverLevel();
        if (sl.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be) {
            be.setConfig(cfg);
            sl.sendBlockUpdated(pos, be.getBlockState(), be.getBlockState(), Block.UPDATE_ALL);
        }
    }

    // ---- Client Handlers ----

    private static void handleAssetResponseClient(byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        String hash = buf.readUtf(80);
        int idx = buf.readVarInt();
        int total = Math.max(1, Math.min(32, buf.readVarInt()));
        byte[] slice = buf.readByteArray(CHUNK_SLICE_BYTES + 64);
        if (idx < 0 || idx >= total) return;
        byte[] full = assembleChunk(CLIENT_DOWNLOAD_STAGING, hash, idx, total, slice);
        if (full != null) {
            clientAssetReceiver.accept(hash, full);
        }
    }

    private static void handleStickerChunkSyncClient(byte[] payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        int cx = buf.readInt();
        int cz = buf.readInt();
        int count = Math.max(0, Math.min(2048, buf.readVarInt()));
        List<StickerEntry> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) list.add(StickerNbtCodec.readBuf(buf));
        clientStickerChunkReceiver.accept(new ChunkPos(cx, cz), list);
    }

    // ---- Helpers ----

    private static byte[] assembleChunk(Map<String, byte[][]> staging, String key, int idx, int total, byte[] slice) {
        if (total == 1) return slice;
        byte[][] slots = staging.computeIfAbsent(key, k -> new byte[total][]);
        if (slots.length != total) {
            slots = new byte[total][];
            staging.put(key, slots);
        }
        slots[idx] = slice;
        for (byte[] s : slots) {
            if (s == null) return null;
        }
        staging.remove(key);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] s : slots) out.writeBytes(s);
        return out.toByteArray();
    }

    private static boolean canEdit(ServerPlayer player, BlockPos pos) {
        if (player == null || player.isSpectator() || !player.mayBuild()) return false;
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(pos)) return false;
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0 * 64.0;
    }

    @FunctionalInterface
    private interface PlayerHandler {
        void handle(ServerPlayer player, byte[] payload);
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

    private static void sendC2S(PacketId id, Consumer<FriendlyByteBuf> writer) {
        HexieCore.network().sendToServer(id, encode(writer));
    }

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
