package willow.train.hexie.mc.neoforge1211.custom;

import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.network.PacketId;

/** Only successful, explicit uploads enter the player's list. The shared blob cache has no authorship. */
final class StickerUploadHistory {
    static final PacketId SYNC = PacketId.hexie("custom/my_sticker_uploads");
    private static final String TAG = "hexie:sticker_uploads";
    private static final int DIGEST_BYTES = 32;
    private static final int LIMIT = 512;

    private StickerUploadHistory() {}

    static List<String> read(byte[] packed) {
        if (packed.length > LIMIT * DIGEST_BYTES || packed.length % DIGEST_BYTES != 0) return List.of();
        var hashes = new LinkedHashSet<String>();
        for (int i = 0; i < packed.length; i += DIGEST_BYTES) {
            hashes.add(HexFormat.of().formatHex(packed, i, i + DIGEST_BYTES));
        }
        return List.copyOf(hashes);
    }

    static byte[] prepend(byte[] packed, String hash) {
        if (!AssetHash.isValidHex(hash)) throw new IllegalArgumentException("Invalid sticker hash");
        var hashes = new LinkedHashSet<String>();
        hashes.add(hash);
        hashes.addAll(read(packed));
        byte[] updated = new byte[Math.min(hashes.size(), LIMIT) * DIGEST_BYTES];
        int pos = 0;
        for (String entry : hashes) {
            if (pos == updated.length) break;
            System.arraycopy(HexFormat.of().parseHex(entry), 0, updated, pos, DIGEST_BYTES);
            pos += DIGEST_BYTES;
        }
        return updated;
    }

    static void remember(ServerPlayer player, String hash) {
        // A completed background upload can outlive the pre-respawn ServerPlayer.
        var current = player.serverLevel().getServer().getPlayerList().getPlayer(player.getUUID());
        if (current == null || current.connection != player.connection) return;
        CompoundTag root = current.getPersistentData();
        CompoundTag saved = root.getCompound(Player.PERSISTED_NBT_TAG);
        byte[] updated = prepend(saved.getByteArray(TAG), hash);
        saved.putByteArray(TAG, updated);
        root.put(Player.PERSISTED_NBT_TAG, saved);
        HexieCore.network().sendToPlayer(current.getUUID(), SYNC, updated);
    }

    static void sync(ServerPlayer player) {
        byte[] packed = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getByteArray(TAG);
        if (packed.length > 0 && packed.length <= LIMIT * DIGEST_BYTES) {
            HexieCore.network().sendToPlayer(player.getUUID(), SYNC, packed);
        }
    }
}
