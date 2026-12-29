package willow.train.hexie.mc.neoforge1211.custom;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.custom.asset.ImageDeliveryQueue;
import willow.train.hexie.custom.asset.AssetTransferQueue;
import willow.train.hexie.custom.asset.AssetTransferQueue.Frame;
import willow.train.hexie.custom.asset.CustomAssetLifecyclePolicy.UploadStagingPolicy;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkDownloadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkUploadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintBatchDataMsg;

/** Connection identities and tick dispatch are owned by their respective game threads. */
final class ImageTransfers {
    // A late repair may finish after another player already restored the same PNG.
    static final PacketId STICKER_REPAIR_CHUNK = PacketId.hexie("custom/sticker_repair_chunk");
    static final int FRAME_BYTES = 24 * 1024;
    static final int TICK_BYTES = 4 * FRAME_BYTES;
    private static final int DATA_BYTES = FRAME_BYTES - 128;
    // Larger projection edits use the network channel's ordinary fragmented upload.
    static final int SLICED_PROJECTION_BYTES = DATA_BYTES * CustomNetOps.MAX_CHUNKS;
    private static final Executor WORKERS = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "hexie-image-transfer");
        t.setDaemon(true);
        return t;
    });
    private static final Map<UUID, Session> SERVER = new HashMap<>();
    static Supplier<Object> connection = () -> null;
    static Runnable clientFailure = () -> {};
    private static Session client;

    static final class Session {
        final Object identity;
        private final AssetTransferQueue.Budget budget = new AssetTransferQueue.Budget();
        // Keep order inside each dependency chain. A mesh must not hold up a paint or a repair.
        final AssetTransferQueue outgoing = new AssetTransferQueue(WORKERS, budget);
        final AssetTransferQueue decals = new AssetTransferQueue(WORKERS, budget);
        final AssetTransferQueue bulk = new AssetTransferQueue(WORKERS, budget);
        final AssetTransferQueue repairs = new AssetTransferQueue(WORKERS, budget);
        private final AssetTransferQueue[] lanes = {outgoing, decals, repairs, bulk};
        final AssetTransferQueue incoming = new AssetTransferQueue(WORKERS);
        final ImageDeliveryQueue paints = new ImageDeliveryQueue();
        final ImageDeliveryQueue stickers = new ImageDeliveryQueue();
        final ImageDeliveryQueue assets = new ImageDeliveryQueue();
        final java.util.Set<String> storedWorkbench = new java.util.HashSet<>();
        // Client-only view of this connection's own uploads. Downloads and repairs never add entries.
        java.util.List<String> uploadedStickers = java.util.List.of();
        final java.util.Set<String> importedStickers = new java.util.HashSet<>();
        boolean awaitStickerRepair;
        private int cursor;
        private boolean rejected;

        boolean accept(boolean accepted) {
            if (!accepted) rejected = true;
            return accepted;
        }

        void reject() { rejected = true; }

        boolean takeRejection() {
            boolean result = rejected;
            rejected = false;
            return result;
        }
        final UploadStagingPolicy staging = new UploadStagingPolicy(System::currentTimeMillis, 4);
        final UploadStagingPolicy edits = new UploadStagingPolicy(System::currentTimeMillis, 4);
        private long nextCleanup;
        volatile boolean closed;

        Session(Object identity) { this.identity = identity; }

        void tick() {
            incoming.drain(0, 8);
            int remaining = TICK_BYTES;
            // Rotate the first chance at a full budget, even if small frames fill this tick.
            int next = cursor;
            cursor = (cursor + 1) % lanes.length;
            for (int frames = 0; frames < 4; frames++) {
                int tried = 0;
                int bytes;
                do {
                    bytes = lanes[next].drainOne(remaining);
                    next = (next + 1) % lanes.length;
                } while (bytes < 0 && ++tried < lanes.length);
                if (bytes < 0) break;
                remaining -= bytes;
            }
            if (awaitStickerRepair && repairs.isIdle()) awaitStickerRepair = false;
            long now = System.currentTimeMillis();
            if (now >= nextCleanup) {
                nextCleanup = now + 30_000;
                if (!incoming.submit(null, 0, () -> {
                    staging.purgeExpired(now);
                    edits.purgeExpired(now);
                    return Stream.empty();
                })) nextCleanup = now + 1000;
            }
        }

        void close() {
            closed = true;
            incoming.close();
            for (var lane : lanes) lane.close();
            // The session owns its staging area. An old worker can never populate a new session.
        }
    }

    static Session server(ServerPlayer player) {
        UUID id = player.getUUID();
        Session existing = SERVER.get(id);
        if (existing != null && existing.identity == player.connection) return existing;
        if (existing != null) existing.close();
        Session next = new Session(player.connection);
        SERVER.put(id, next);
        return next;
    }

    static void tickServer(MinecraftServer server) {
        for (var player : server.getPlayerList().getPlayers()) {
            Session session = SERVER.get(player.getUUID());
            if (session != null && session.identity == player.connection && player.connection.isAcceptingMessages()) {
                session.tick();
                if (session.paints.canBegin() || session.stickers.canBegin() || session.assets.canBegin()) {
                    CustomNetworkHandlers.pumpDownloads(player, session);
                }
                if (session.takeRejection()) player.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable(CustomNetworkHandlers.MSG_TRANSFER_BUSY), true);
            }
        }
    }

    static void published(String hash, boolean sticker) {
        for (Session session : SERVER.values()) {
            (sticker ? session.stickers : session.paints).published(hash);
            session.assets.published(hash);
        }
    }

    static void logout(ServerPlayer player) {
        Session session = SERVER.get(player.getUUID());
        if (session != null && session.identity == player.connection) {
            SERVER.remove(player.getUUID());
            session.close();
        }
    }

    static void stopServer() {
        SERVER.values().forEach(Session::close);
        SERVER.clear();
    }

    static Session client() {
        Object id = connection.get();
        if (client != null && client.identity != id) closeClient(null);
        if (client == null && id != null) client = new Session(id);
        return client;
    }

    static void closeClient(Object id) {
        if (client != null && (id == null || client.identity == id)) {
            client.close();
            client = null;
        }
    }

    static void afterUploads(Runnable action) {
        Session session = client();
        if (session == null) return;
        // Builder operations may refer to both paint and workbench uploads.
        session.accept(session.bulk.afterPending(0,
                () -> session.accept(session.outgoing.afterPending(0, action, session::reject)), session::reject));
    }

    static boolean upload(AssetKind kind, String hash, byte[] bytes) {
        return upload(kind, hash, bytes, false);
    }

    static boolean upload(AssetKind kind, String hash, byte[] bytes, boolean repair) {
        Session session = client();
        if (session == null) return false;
        String key = hash == null ? null : kind + ":" + hash;
        if ((kind == AssetKind.WORKBENCH_PNG || kind == AssetKind.WORKBENCH_MESH)
                && session.storedWorkbench.contains(hash)) return true;
        var lane = repair ? session.repairs : switch (kind) {
            case PAINT_PNG -> session.outgoing;
            case STICKER_PNG -> session.decals;
            default -> session.bulk;
        };
        if (key != null && lane.contains(key)) return true;
        if (repair && session.decals.contains(key)) return true;
        if (kind == AssetKind.STICKER_PNG && !repair && session.repairs.contains(key)) {
            // The decal edit must follow the existing repair, even when the upload is deduplicated.
            session.awaitStickerRepair = true;
            return true;
        }
        if (!repair && hash != null && kind == AssetKind.STICKER_PNG && session.uploadedStickers.contains(hash)) return true;
        byte[] snapshot = bytes.clone();
        return session.accept(lane.submit(key, snapshot.length, () -> {
            String digest = AssetHash.ofBytes(snapshot).hex();
            if (hash != null && !digest.equals(hash)) throw new IllegalArgumentException("Upload SHA-256 mismatch");
            PacketId channel = repair ? STICKER_REPAIR_CHUNK : CustomNetOps.ASSET_CHUNK_UP_C2S;
            return slices(snapshot, (i, n, part) -> toServer(channel,
                    CustomBinaryCodec.encodeAssetChunkUpload(new AssetChunkUploadMsg(kind, digest, i, n, part))));
        }, session::reject));
    }

    // The operation byte is covered by the digest. Keep multi-image edits atomic and
    // let the original handler check reach, permissions and the configuration after assembly.
    static void paintEdit(PacketId id, byte[] payload) {
        Session session = client();
        if (session == null) return;
        session.accept(session.outgoing.submit(null, payload.length, () -> {
            if (payload.length <= FRAME_BYTES) return Stream.of(toServer(id, payload));
            byte[] edit = new byte[1 + payload.length];
            edit[0] = CustomNetOps.spec(id).opcode();
            System.arraycopy(payload, 0, edit, 1, payload.length);
            String hash = AssetHash.ofBytes(edit).hex();
            return slices(edit, (i, n, part) -> toServer(CustomNetOps.PAINT_EDIT_CHUNK_C2S,
                    CustomBinaryCodec.encodeAssetChunkDownload(new AssetChunkDownloadMsg(hash, i, n, part))));
        }, session::reject));
    }

    static boolean projection(byte[] edit) {
        Session session = client();
        if (session == null) return false;
        Supplier<Stream<Frame>> prepare = () -> {
            String hash = AssetHash.ofBytes(edit).hex();
            return slices(edit, (i, n, part) -> toServer(CustomNetOps.DECAL_PROJECTION_C2S,
                    CustomBinaryCodec.encodeAssetChunkDownload(new AssetChunkDownloadMsg(hash, i, n, part))));
        };
        if (session.awaitStickerRepair) {
            return session.accept(session.decals.afterPending(edit.length,
                    () -> session.accept(session.repairs.submit(null, edit.length, prepare, session::reject)),
                    session::reject));
        }
        return session.accept(session.decals.submit(null, edit.length, prepare, session::reject));
    }

    static Stream<Frame> download(UUID player, String hash, byte[] bytes) {
        return slices(bytes, (i, n, part) -> toPlayer(player, CustomNetOps.ASSET_CHUNK_DN_S2C,
                CustomBinaryCodec.encodeAssetChunkDownload(new AssetChunkDownloadMsg(hash, i, n, part))));
    }

    private interface Slice {
        Frame encode(int index, int count, byte[] part);
    }

    private static Stream<Frame> slices(byte[] bytes, Slice encoder) {
        // Keep the existing 256-part wire limit for workbench assets up to 16 MiB.
        int size = Math.max(DATA_BYTES, Math.ceilDiv(bytes.length, CustomNetOps.MAX_CHUNKS));
        if (size > CustomNetOps.MAX_CHUNK_BYTES) throw new IllegalArgumentException("Asset exceeds transfer limit");
        int total = Math.ceilDiv(bytes.length, size);
        return IntStream.range(0, total).mapToObj(i -> encoder.encode(i, total,
                Arrays.copyOfRange(bytes, i * size, Math.min(bytes.length, (i + 1) * size))));
    }

    /** Paint PNGs are at most 16 KiB. Split batches at image boundaries as well as by count. */
    static Stream<Frame> paints(UUID player, Map<String, byte[]> blobs) {
        var result = Stream.<Frame>builder();
        Map<String, byte[]> batch = new LinkedHashMap<>();
        int size = 4;
        for (var entry : blobs.entrySet()) {
            int cost = 72 + entry.getValue().length;
            if (batch.size() >= CustomNetOps.MAX_BATCH_REQUEST || size + cost > FRAME_BYTES) {
                result.add(paintFrame(player, batch));
                batch.clear();
                size = 4;
            }
            batch.put(entry.getKey(), entry.getValue());
            size += cost;
        }
        if (!batch.isEmpty()) result.add(paintFrame(player, batch));
        return result.build();
    }

    private static Frame paintFrame(UUID player, Map<String, byte[]> batch) {
        return toPlayer(player, CustomNetOps.PAINT_BATCH_DATA_S2C,
                CustomBinaryCodec.encodePaintBatchData(new PaintBatchDataMsg(batch)));
    }

    static Frame toServer(PacketId type, byte[] data) {
        return new Frame(data.length, () -> HexieCore.network().sendToServer(type, data));
    }

    private static Frame toPlayer(UUID player, PacketId type, byte[] data) {
        return new Frame(data.length, () -> HexieCore.network().sendToPlayer(player, type, data));
    }
}
