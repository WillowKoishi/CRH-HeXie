package willow.train.hexie.mc.neoforge1211.running;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Server-authoritative store and S2C/C2S sync bridge for arbitrary-block {@link BogeyAttachmentPayload}
 * entries persisted via {@link BogeyAttachments#CHUNK_BOGEYS}.
 */
public final class BogeyAttachmentStore {
    public static final PacketId BOGEY_CHUNK_SYNC_S2C = PacketId.hexie("running_bogey_chunk_sync");
    public static final PacketId BOGEY_SELECT_APPLY_C2S = PacketId.hexie("running_bogey_select_apply");

    // UUID, three coordinates, axis, string length, two settings and reversal flag.
    private static final int MIN_ENTRY_BYTES = 2 * Long.BYTES + 5 * Integer.BYTES + Short.BYTES + 2;
    private static final Map<Long, List<BogeyAttachmentPayload>> CLIENT_CHUNKS = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong CLIENT_REVISION = new java.util.concurrent.atomic.AtomicLong(0L);
    private static volatile boolean eventsRegistered;
    private static volatile boolean networkRegistered;

    public static long clientRevision() {
        return CLIENT_REVISION.get();
    }

    private BogeyAttachmentStore() {}

    public static synchronized void registerEvents() {
        if (eventsRegistered) return;
        eventsRegistered = true;
        NeoForge.EVENT_BUS.addListener(BogeyAttachmentStore::onChunkSent);
        NeoForge.EVENT_BUS.addListener(BogeyAttachmentStore::onBlockBreak);
    }

    public static synchronized void registerNetwork() {
        if (networkRegistered) return;
        networkRegistered = true;

        HexieCore.network().register(PacketDirection.S2C, BOGEY_CHUNK_SYNC_S2C, (ctx, payload) -> {
            decodeChunkSync(payload);
        });

        HexieCore.network().register(PacketDirection.C2S, BOGEY_SELECT_APPLY_C2S, (ctx, payload) -> {
            ApplyRequest req = decodeApplyRequest(payload);
            var server = ServerLifecycleHooks.getCurrentServer();
            if (req == null || server == null || ctx.senderPlayerId().isEmpty()) return;
            UUID senderId = ctx.senderPlayerId().get();
            server.execute(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(senderId);
                if (player == null) return;
                applySelectionOnServer(player, req);
            });
        });
    }

    // ---- Queries ----

    public static Optional<BogeyAttachmentPayload> find(Level level, BlockPos pos) {
        if (level == null || pos == null) return Optional.empty();
        if (level.isClientSide) {
            long ck = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
            List<BogeyAttachmentPayload> list = CLIENT_CHUNKS.get(ck);
            if (list != null) {
                for (BogeyAttachmentPayload bp : list) {
                    if (bp.anchorCell().x() == pos.getX()
                            && bp.anchorCell().y() == pos.getY()
                            && bp.anchorCell().z() == pos.getZ()) {
                        return Optional.of(bp);
                    }
                }
            }
            return Optional.empty();
        }
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        if (!level.hasChunk(cx, cz)) return Optional.empty();
        LevelChunk chunk = level.getChunk(cx, cz);
        if (!chunk.hasData(BogeyAttachments.CHUNK_BOGEYS.get())) return Optional.empty();
        return chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get()).get(pos);
    }

    public static List<BogeyAttachmentPayload> entriesInChunk(Level level, int cx, int cz) {
        if (level == null) return List.of();
        if (level.isClientSide) {
            return clientEntriesInChunk(cx, cz);
        }
        if (!level.hasChunk(cx, cz)) return List.of();
        LevelChunk chunk = level.getChunk(cx, cz);
        if (!chunk.hasData(BogeyAttachments.CHUNK_BOGEYS.get())) return List.of();
        return chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get()).allEntries();
    }

    public static List<BogeyAttachmentPayload> clientEntriesInChunk(int cx, int cz) {
        return CLIENT_CHUNKS.getOrDefault(ChunkPos.asLong(cx, cz), List.of());
    }

    public static boolean hasClientEntries() {
        return !CLIENT_CHUNKS.isEmpty();
    }

    public static void forEachClientChunk(BiConsumer<Long, List<BogeyAttachmentPayload>> visitor) {
        CLIENT_CHUNKS.forEach(visitor);
    }

    public static void collectClientEntriesInRange(int cx0, int cz0, int radius, List<BogeyAttachmentPayload> out) {
        if (CLIENT_CHUNKS.isEmpty() || out == null) {
            return;
        }
        for (Map.Entry<Long, List<BogeyAttachmentPayload>> entry : CLIENT_CHUNKS.entrySet()) {
            long ck = entry.getKey();
            int cx = ChunkPos.getX(ck);
            int cz = ChunkPos.getZ(ck);
            if (Math.abs(cx - cx0) <= radius && Math.abs(cz - cz0) <= radius) {
                List<BogeyAttachmentPayload> list = entry.getValue();
                if (list != null && !list.isEmpty()) {
                    out.addAll(list);
                }
            }
        }
    }

    /** Discard picking and rendering data as soon as this chunk stops being tracked. */
    public static void unloadClientChunk(long key) {
        if (CLIENT_CHUNKS.remove(key) != null) CLIENT_REVISION.incrementAndGet();
    }

    public static void clearClientCache() {
        CLIENT_CHUNKS.clear();
        CLIENT_REVISION.incrementAndGet();
    }

    // ---- Server Mutations ----

    public static void upsert(ServerLevel level, BogeyAttachmentPayload payload) {
        if (level == null || payload == null) return;
        BlockPos pos = new BlockPos(payload.anchorCell().x(), payload.anchorCell().y(), payload.anchorCell().z());
        if (!level.isLoaded(pos)) return;
        LevelChunk chunk = level.getChunkAt(pos);
        ChunkBogeyData data = chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get());
        data.put(payload);
        chunk.setUnsaved(true);
        syncChunkToTracking(level, chunk.getPos(), data.allEntries());
    }

    public static void moveAnchor(LevelChunk source, LevelChunk target, BlockPos from, Cell to,
                                  int turns, BogeyAttachmentPayload payload) {
        source.getData(BogeyAttachments.CHUNK_BOGEYS.get()).remove(from);
        target.getData(BogeyAttachments.CHUNK_BOGEYS.get()).put(payload.rotateCW(turns, to));
    }

    public static void syncChangedChunk(LevelChunk chunk) {
        var data = chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get());
        chunk.setUnsaved(true);
        syncChunkToTracking((ServerLevel) chunk.getLevel(), chunk.getPos(), data.allEntries());
    }

    public static boolean remove(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isLoaded(pos)) return false;
        LevelChunk chunk = level.getChunkAt(pos);
        if (!chunk.hasData(BogeyAttachments.CHUNK_BOGEYS.get())) return false;
        ChunkBogeyData data = chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get());
        if (data.remove(pos).isEmpty()) return false;
        chunk.setUnsaved(true);
        syncChunkToTracking(level, chunk.getPos(), data.allEntries());
        return true;
    }

    public static boolean removeById(ServerLevel level, BlockPos pos, UUID id) {
        if (level == null || pos == null || id == null || !level.isLoaded(pos)) return false;
        LevelChunk chunk = level.getChunkAt(pos);
        if (!chunk.hasData(BogeyAttachments.CHUNK_BOGEYS.get())) return false;
        ChunkBogeyData data = chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get());
        if (!data.removeById(pos, id)) return false;
        chunk.setUnsaved(true);
        syncChunkToTracking(level, chunk.getPos(), data.allEntries());
        return true;
    }

    // ---- Events ----

    private static void onChunkSent(ChunkWatchEvent.Sent event) {
        byte[] payload = initialChunkPayload(event.getChunk());
        if (payload != null) {
            HexieCore.network().sendToPlayer(event.getPlayer().getUUID(), BOGEY_CHUNK_SYNC_S2C, payload);
        }
    }

    public static byte[] initialChunkPayload(LevelChunk chunk) {
        if (!chunk.hasData(BogeyAttachments.CHUNK_BOGEYS.get())) return null;
        var entries = chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get()).allEntries();
        return entries.isEmpty() ? null : encodeChunkSync(chunk.getPos().x, chunk.getPos().z, entries);
    }

    private static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel sl) {
            remove(sl, event.getPos());
        }
    }

    private static void syncChunkToTracking(ServerLevel level, ChunkPos cp, List<BogeyAttachmentPayload> entries) {
        byte[] bytes = encodeChunkSync(cp.x, cp.z, entries);
        for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayers(cp, false)) {
            HexieCore.network().sendToPlayer(player.getUUID(), BOGEY_CHUNK_SYNC_S2C, bytes);
        }
    }

    // ---- Client-to-Server Selection Apply (bogeyTypeId + longitudinal + reversed) ----

    public static void sendSelectionApply(BlockPos pos, String bogeyTypeId, int longitudinal) {
        sendSelectionApply(pos, bogeyTypeId, longitudinal, false);
    }

    public static void sendSelectionApply(BlockPos pos, String bogeyTypeId, int longitudinal, boolean reversed) {
        byte[] bytes = encodeApplyRequest(pos, bogeyTypeId, BogeyTuning.clampLongitudinal(longitudinal), reversed);
        HexieCore.network().sendToServer(BOGEY_SELECT_APPLY_C2S, bytes);
    }

    private static void applySelectionOnServer(ServerPlayer player, ApplyRequest req) {
        if (player == null || player.isSpectator() || !player.mayBuild()) return;
        // Prefer the open menu if still open; however client onClose() may send ContainerClosePacket
        // ahead of server.execute(), so also allow direct server-validated apply when holding BogeyToolItem.
        if (player.containerMenu instanceof BogeySelectionMenu menu
                && menu.bogeyPos().equals(req.pos())
                && menu.stillValid(player)) {
            menu.applySelection(player, req.bogeyTypeId(), req.longitudinal(), req.reversed());
            return;
        }
        boolean holdingTool = player.getMainHandItem().getItem() instanceof BogeyToolItem
                || player.getOffhandItem().getItem() instanceof BogeyToolItem;
        if (!holdingTool) return;
        ServerLevel level = player.serverLevel();
        BlockPos pos = req.pos();
        double reachPad = Crh2aHeadBlocks.owner(level, pos) != null ? 8.0 : 2.0;
        if (!level.isLoaded(pos) || !level.mayInteract(player, pos) || !player.canInteractWithBlock(pos, reachPad)) {
            return;
        }
        BogeySelectionMenu temp = new BogeySelectionMenu(-1, player.getInventory(), pos);
        temp.applySelection(player, req.bogeyTypeId(), req.longitudinal(), req.reversed());
    }

    private record ApplyRequest(BlockPos pos, String bogeyTypeId, int longitudinal, boolean reversed) {}

    // ---- Binary Codecs ----

    private static byte[] encodeChunkSync(int cx, int cz, List<BogeyAttachmentPayload> entries) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeInt(cx);
            out.writeInt(cz);
            out.writeInt(entries.size());
            for (BogeyAttachmentPayload bp : entries) {
                out.writeLong(bp.id().getMostSignificantBits());
                out.writeLong(bp.id().getLeastSignificantBits());
                out.writeInt(bp.anchorCell().x());
                out.writeInt(bp.anchorCell().y());
                out.writeInt(bp.anchorCell().z());
                out.writeBoolean(bp.xAxis());
                BogeyCellData bd = bp.bogey();
                byte[] typeBytes = bd.bogeyTypeId().getBytes(StandardCharsets.UTF_8);
                out.writeShort(typeBytes.length);
                out.write(typeBytes);
                out.writeInt(bd.floorHeight());
                out.writeInt(bd.longitudinal());
                out.writeBoolean(bd.reversed());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return baos.toByteArray();
    }

    private static void decodeChunkSync(byte[] payload) {
        if (payload == null || payload.length < 12) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int cx = in.readInt();
            int cz = in.readInt();
            int n = in.readInt();
            if (n < 0 || n > in.available() / MIN_ENTRY_BYTES) return;
            long key = ChunkPos.asLong(cx, cz);
            if (n == 0) {
                if (in.available() != 0) return;
                unloadClientChunk(key);
                return;
            }
            List<BogeyAttachmentPayload> list = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                UUID id = new UUID(in.readLong(), in.readLong());
                Cell anchor = new Cell(in.readInt(), in.readInt(), in.readInt());
                boolean xAxis = in.readBoolean();
                int len = in.readUnsignedShort();
                if (len > 512) return;
                byte[] tb = in.readNBytes(len);
                if (tb.length != len) return;
                String typeId = new String(tb, StandardCharsets.UTF_8);
                int floorHeight = in.readInt();
                int longitudinal = in.readInt();
                boolean reversed = in.readBoolean();
                BogeyCellData bd = new BogeyCellData(typeId, floorHeight, longitudinal, reversed, false, false);
                list.add(new BogeyAttachmentPayload(id, anchor, bd, xAxis));
            }
            if (in.available() != 0) return;
            List<BogeyAttachmentPayload> previous = CLIENT_CHUNKS.put(key, List.copyOf(list));
            if (!list.equals(previous)) CLIENT_REVISION.incrementAndGet();
        } catch (IOException ignored) {
            // Malformed sync packet ignored safely
        }
    }

    private static byte[] encodeApplyRequest(BlockPos pos, String bogeyTypeId, int longitudinal, boolean reversed) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(65);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
            byte[] tb = (bogeyTypeId == null ? "" : bogeyTypeId).getBytes(StandardCharsets.UTF_8);
            out.writeShort(tb.length);
            out.write(tb);
            out.writeInt(longitudinal);
            out.writeBoolean(reversed);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return baos.toByteArray();
    }

    private static ApplyRequest decodeApplyRequest(byte[] payload) {
        if (payload == null || payload.length < 18) return null;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            int len = in.readUnsignedShort();
            if (len > 512) return null;
            byte[] tb = in.readNBytes(len);
            if (tb.length != len) return null;
            String typeId = new String(tb, StandardCharsets.UTF_8);
            int longitudinal = BogeyTuning.clampLongitudinal(in.readInt());
            boolean reversed = in.available() > 0 && in.readBoolean();
            return new ApplyRequest(pos, typeId, longitudinal, reversed);
        } catch (IOException ignored) {
            return null;
        }
    }
}
