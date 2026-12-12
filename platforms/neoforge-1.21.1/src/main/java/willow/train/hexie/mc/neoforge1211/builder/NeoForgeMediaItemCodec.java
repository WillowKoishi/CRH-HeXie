package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Lightweight MC 1.21.1 {@link DataComponents#CUSTOM_DATA} codec for {@link StorageMediaRef}
 * on Harmony Floppy &amp; Harmony Magneto-Optical Disc.
 *
 * <p><strong>Hard V3 invariant (Turn 12 Ban #6):</strong> Stores ONLY summary metadata and SHA-256
 * {@link AssetHash} under {@value #TAG_KEY} — raw {@code .crh} archive bytes are NEVER stored in
 * item components/NBT.
 */
public final class NeoForgeMediaItemCodec {
    public static final String TAG_KEY = "HexieMediaRef";

    private NeoForgeMediaItemCodec() {}

    public static StorageMediaRef read(ItemStack stack, StorageMediaRef.MediaKind expectedKind) {
        if (stack == null || stack.isEmpty()) {
            return StorageMediaRef.empty(expectedKind);
        }
        CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null || cd.isEmpty()) {
            return StorageMediaRef.empty(expectedKind);
        }
        CompoundTag root = cd.copyTag();
        if (!root.contains(TAG_KEY, Tag.TAG_COMPOUND)) {
            return StorageMediaRef.empty(expectedKind);
        }
        return readTag(root.getCompound(TAG_KEY), expectedKind);
    }

    public static void write(ItemStack stack, StorageMediaRef ref) {
        if (stack == null || stack.isEmpty()) return;
        CustomData existing = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag root = existing != null ? existing.copyTag() : new CompoundTag();
        if (ref == null || ref.isEmpty()) {
            root.remove(TAG_KEY);
        } else {
            root.put(TAG_KEY, writeTag(ref));
        }
        if (root.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        }
    }

    public static StorageMediaRef readTag(CompoundTag tag, StorageMediaRef.MediaKind fallbackKind) {
        if (tag == null || tag.isEmpty()) return StorageMediaRef.empty(fallbackKind);
        StorageMediaRef.MediaKind kind = fallbackKind;
        if (tag.contains("MediaKind", Tag.TAG_STRING)) {
            try {
                kind = StorageMediaRef.MediaKind.valueOf(tag.getString("MediaKind"));
            } catch (IllegalArgumentException ex) {
                HexieNeoForgeMod.LOGGER.debug("Unknown MediaKind '{}', falling back to {}",
                        tag.getString("MediaKind"), fallbackKind, ex);
            }
        }
        String hashHex = tag.contains("ArchiveHash", Tag.TAG_STRING) ? tag.getString("ArchiveHash") : "";
        if (hashHex.isEmpty() || !AssetHash.isValidHex(hashHex)) {
            return StorageMediaRef.empty(kind);
        }
        AssetHash hash = new AssetHash(hashHex);
        String title = tag.contains("Title", Tag.TAG_STRING) ? tag.getString("Title") : "";
        int carriages = tag.contains("CarriageCount", Tag.TAG_ANY_NUMERIC) ? Math.max(1, tag.getInt("CarriageCount")) : 1;
        int blocks = tag.contains("BlockCount", Tag.TAG_ANY_NUMERIC) ? Math.max(0, tag.getInt("BlockCount")) : 0;
        double rawLen = tag.contains("TotalLength", Tag.TAG_ANY_NUMERIC) ? tag.getDouble("TotalLength") : 0.0;
        double len = (Double.isFinite(rawLen) && rawLen > 0.0) ? rawLen : 0.0;
        int floorH = tag.contains("FloorHeight", Tag.TAG_ANY_NUMERIC)
                ? BogeyTuning.clampHeight(tag.getInt("FloorHeight"))
                : BogeyTuning.DEFAULT_HEIGHT;
        if (kind == StorageMediaRef.MediaKind.FLOPPY) carriages = 1;
        return new StorageMediaRef(kind, hash, title, carriages, blocks, len, floorH);
    }

    public static CompoundTag writeTag(StorageMediaRef ref) {
        CompoundTag tag = new CompoundTag();
        if (ref == null) return tag;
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
