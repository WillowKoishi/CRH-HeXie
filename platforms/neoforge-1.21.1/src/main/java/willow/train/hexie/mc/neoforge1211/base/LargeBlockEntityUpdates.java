package willow.train.hexie.mc.neoforge1211.base;

import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.mc.neoforge1211.network.PacketBuffers;

/**
 * Keep large update tags out of vanilla chunk and block-entity packets. Only a client already
 * tracking the chunk and holding the current marker can request the published update. A request
 * never causes a chunk load or calls a block entity's save methods.
 */
public final class LargeBlockEntityUpdates {
    private static final String MARKER = "hexie:deferred_update";
    private static final PacketId REQUEST = PacketId.hexie("block_entity/request_update");
    private static final PacketId UPDATE = PacketId.hexie("block_entity/update");
    private static final Map<BlockEntity, Published> PUBLISHED = new WeakHashMap<>();
    private static final Map<BlockEntity, Request> WAITING = new WeakHashMap<>();
    private static Supplier<Level> clientLevel = () -> null;

    private record Published(UUID key, byte[] packet) {}
    private record Request(UUID key, boolean refresh) {}

    private LargeBlockEntityUpdates() {}

    public static void setClientLevel(Supplier<Level> supplier) {
        clientLevel = supplier;
    }

    public static CompoundTag publish(BlockEntity entity, CompoundTag tag) {
        if (!(entity.getLevel() instanceof ServerLevel)) return tag;
        // Routing threshold only. Leave room for other block entities in the same chunk.
        int size = tag.sizeInBytes();
        if (size >= 0 && size <= NetworkChannel.MAX_PAYLOAD_BYTES / 4) {
            PUBLISHED.remove(entity);
            return tag;
        }
        Published previous = PUBLISHED.get(entity);
        UUID key = previous == null ? UUID.randomUUID() : previous.key();
        PUBLISHED.put(entity, new Published(key, encode(entity.getBlockPos(), key, tag)));
        CompoundTag marker = new CompoundTag();
        marker.putUUID(MARKER, key);
        return marker;
    }

    static byte[] encode(BlockPos pos, UUID key, CompoundTag tag) {
        return PacketBuffers.encode(buf -> {
            buf.writeBlockPos(pos);
            buf.writeUUID(key);
            try {
                NbtIo.write(tag, new ByteBufOutputStream(buf));
            } catch (IOException ex) {
                throw new EncoderException(ex);
            }
        });
    }

    static CompoundTag readReply(FriendlyByteBuf buf, UUID expectedKey) {
        if (!buf.readUUID().equals(expectedKey)) {
            buf.skipBytes(buf.readableBytes());
            return null;
        }
        try {
            // NBT's accounting includes Java object overhead for each encoded value.
            var budget = NbtAccounter.create(64L * buf.readableBytes());
            CompoundTag tag = NbtIo.read(new ByteBufInputStream(buf), budget);
            if (buf.isReadable() || tag.contains(MARKER)) throw new DecoderException("Invalid block entity update");
            return tag;
        } catch (IOException ex) {
            throw new DecoderException(ex);
        }
    }

    /** An inline update or replacement entity invalidates any outstanding reply. */
    public static boolean requestIfDeferred(BlockEntity entity, CompoundTag tag) {
        if (!tag.hasUUID(MARKER)) {
            WAITING.remove(entity);
            return false;
        }
        UUID key = tag.getUUID(MARKER);
        Request pending = WAITING.get(entity);
        if (pending != null && pending.key().equals(key)) {
            WAITING.put(entity, new Request(key, true));
        } else {
            request(entity, key);
        }
        return true;
    }

    private static void request(BlockEntity entity, UUID key) {
        WAITING.put(entity, new Request(key, false));
        HexieCore.network().sendToServer(REQUEST, PacketBuffers.encode(buf -> {
            buf.writeBlockPos(entity.getBlockPos());
            buf.writeUUID(key);
        }));
    }

    public static void register() {
        HexieCore.network().register(PacketDirection.C2S, REQUEST, (ctx, payload) -> {
            if (payload.length != Long.BYTES * 3) return;
            var server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            var player = ctx.senderPlayerId().map(server.getPlayerList()::getPlayer).orElse(null);
            if (player == null) return;
            ServerLevel level = player.serverLevel();
            Published update = PacketBuffers.decode(payload, buf -> {
                BlockPos pos = buf.readBlockPos();
                UUID key = buf.readUUID();
                ChunkPos cp = new ChunkPos(pos);
                var chunk = level.getChunkSource().getChunkNow(cp.x, cp.z);
                if (chunk == null || !level.getChunkSource().chunkMap.getPlayers(cp, false).contains(player)) return null;
                BlockEntity entity = chunk.getBlockEntities().get(pos);
                Published latest = PUBLISHED.get(entity);
                return latest != null && key.equals(latest.key()) ? latest : null;
            });
            if (update != null) ctx.reply(UPDATE, update.packet());
        });

        HexieCore.network().register(PacketDirection.S2C, UPDATE, (ctx, payload) -> {
            Level level = clientLevel.get();
            if (level == null) return;
            PacketBuffers.decode(payload, buf -> {
                BlockPos pos = buf.readBlockPos();
                var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                BlockEntity entity = chunk == null ? null : chunk.getBlockEntities().get(pos);
                Request pending = WAITING.get(entity);
                CompoundTag tag = readReply(buf, pending == null ? null : pending.key());
                if (tag == null) return null;
                WAITING.remove(entity);
                entity.handleUpdateTag(tag, level.registryAccess());
                if (pending.refresh()) request(entity, pending.key());
                return null;
            });
        });
    }
}
