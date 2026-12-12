package willow.train.hexie.mc.forge1201.builder;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Lightweight MC 1.20.1 NBT codec for {@link StorageMediaRef} on Harmony Floppy &amp; Harmony Magneto-Optical Disc.
 *
 * <p><strong>Hard V3 invariant:</strong> Stores ONLY summary metadata and SHA-256 {@link AssetHash} —
 * raw {@code .crh} archive bytes are NEVER written into item NBT.
 */
public final class ForgeMediaItemCodec {
    public static final String TAG_KEY = "HexieMediaRef";

    private ForgeMediaItemCodec() {}

    public static StorageMediaRef read(ItemStack stack, StorageMediaRef.MediaKind expectedKind) {
        CompoundTag root = stack.getTag();
        if (root == null || !root.contains(TAG_KEY, CompoundTag.TAG_COMPOUND)) {
            return StorageMediaRef.empty(expectedKind);
        }
        return readTag(root.getCompound(TAG_KEY), expectedKind);
    }

    public static void write(ItemStack stack, StorageMediaRef ref) {
        CompoundTag root = stack.getOrCreateTag();
        if (ref == null || ref.isEmpty()) {
            root.remove(TAG_KEY);
            return;
        }
        root.put(TAG_KEY, writeTag(ref));
    }

    public static StorageMediaRef readTag(CompoundTag tag, StorageMediaRef.MediaKind fallbackKind) {
        if (tag == null || tag.isEmpty()) return StorageMediaRef.empty(fallbackKind);
        StorageMediaRef.MediaKind kind = fallbackKind;
        if (tag.contains("MediaKind")) {
            try {
                kind = StorageMediaRef.MediaKind.valueOf(tag.getString("MediaKind"));
            } catch (IllegalArgumentException ignored) {}
        }
        String hashHex = tag.getString("ArchiveHash");
        if (hashHex.isEmpty() || !AssetHash.isValidHex(hashHex)) {
            return StorageMediaRef.empty(kind);
        }
        AssetHash hash = new AssetHash(hashHex);
        String title = tag.getString("Title");
        int carriages = Math.max(1, tag.getInt("CarriageCount"));
        int blocks = Math.max(0, tag.getInt("BlockCount"));
        double len = Math.max(0.0, tag.getDouble("TotalLength"));
        int floorH = tag.contains("FloorHeight") ? tag.getInt("FloorHeight") : BogeyTuning.ORIGINAL_HEIGHT;
        if (kind == StorageMediaRef.MediaKind.FLOPPY) carriages = 1;
        return new StorageMediaRef(kind, hash, title, carriages, blocks, len, floorH);
    }

    public static CompoundTag writeTag(StorageMediaRef ref) {
        CompoundTag tag = new CompoundTag();
        tag.putString("MediaKind", ref.mediaKind().name());
        if (ref.archiveHash() != null) {
            tag.putString("ArchiveHash", ref.archiveHash().hex());
        }
        tag.putString("Title", ref.title());
        tag.putInt("CarriageCount", ref.carriageCount());
        tag.putInt("BlockCount", ref.blockCount());
        tag.putDouble("TotalLength", ref.totalLengthMeters());
        tag.putInt("FloorHeight", ref.floorHeight());
        return tag;
    }
}
