package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.builder.carrier.MediaAppearanceResolver;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Lightweight MC 1.21.1 {@link DataComponents#CUSTOM_DATA} codec for {@link StorageMediaRef}
 * on Harmony floppy disks and magneto-optical discs.
 *
 * <p>Items store summary metadata and a SHA-256
 * {@link AssetHash} under {@value #TAG_KEY}. The archive itself stays outside item NBT.
 */
public final class NeoForgeMediaItemCodec {
    public static final String TAG_KEY = "HexieMediaRef";

    private static final String DRAFT = "HexieMediaDraft";
    private NeoForgeMediaItemCodec() {}

    public static byte style(ItemStack stack) {
        return stack.getOrDefault(NeoForgeBuilderRegistries.MEDIA_STYLE.get(), (byte) 0);
    }

    public static int variant(ItemStack stack) {
        if (!(stack.getItem() instanceof HarmonyMediaItem media)) return -1;
        Byte saved = stack.get(NeoForgeBuilderRegistries.MEDIA_STYLE.get());
        if (saved == null) saved = (byte) MediaAppearanceResolver.defaultShell(media.mediaKind());
        return MediaAppearanceResolver.variant(media.mediaKind(), saved);
    }

    public static boolean loaded(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.contains(TAG_KEY) && stack.has(NeoForgeBuilderRegistries.MEDIA_STYLE.get());
    }

    public static void setStyle(ItemStack stack, StorageMediaRef ref, byte style) {
        if (ref.isEmpty() && (style & 0xf8) == 0) stack.remove(NeoForgeBuilderRegistries.MEDIA_STYLE.get());
        else stack.set(NeoForgeBuilderRegistries.MEDIA_STYLE.get(), style);
    }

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
            CompoundTag draft = root.getCompound(DRAFT);
            return StorageMediaRef.draft(expectedKind, draft.getString("Title"), draft.getString("Author"),
                    draft.getString("TrainName"));
        }
        return readTag(root.getCompound(TAG_KEY), expectedKind);
    }

    public static void write(ItemStack stack, StorageMediaRef ref) {
        if (stack == null || stack.isEmpty()) return;
        byte previous = style(stack);
        byte next = MediaAppearanceResolver.onWrite(ref, previous);
        if (next != previous) stack.set(NeoForgeBuilderRegistries.MEDIA_STYLE.get(), next);
        writeSummary(stack, ref);
    }

    /** Restoring a bench or editing credits never initializes or changes the shell. */
    static void writeSummary(ItemStack stack, StorageMediaRef ref) {
        CustomData existing = stack.get(DataComponents.CUSTOM_DATA);
        CompoundTag root = existing != null ? existing.copyTag() : new CompoundTag();
        root.remove(DRAFT);
        if (ref == null || ref.isEmpty()) {
            root.remove(TAG_KEY);
            root.remove(MediaRackCargo.RECEIPT);
            if (ref != null && (!ref.title().isEmpty() || !ref.author().isEmpty() || !ref.trainName().isEmpty())) {
                CompoundTag draft = new CompoundTag();
                draft.putString("Title", ref.title());
                draft.putString("Author", ref.author());
                if (!ref.trainName().isEmpty()) draft.putString("TrainName", ref.trainName());
                root.put(DRAFT, draft);
            }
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
        // Registry alias harmony_hard_drive resolves to the current disc item. Trust the
        // actual item type, including when the legacy tag still says HARD_DRIVE.
        StorageMediaRef.MediaKind kind = fallbackKind;
        String hashHex = tag.contains("ArchiveHash", Tag.TAG_STRING) ? tag.getString("ArchiveHash") : "";
        if (hashHex.isEmpty() || !AssetHash.isValidHex(hashHex)) {
            return tag.getBoolean("Draft")
                    ? StorageMediaRef.draft(kind, tag.getString("Title"), tag.getString("Author"), tag.getString("TrainName"))
                    : StorageMediaRef.empty(kind);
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
        String ownerName = tag.contains("TrainOwner", Tag.TAG_STRING) ? tag.getString("TrainOwner") : "";
        boolean hasNativeSchedule = tag.getBoolean("NativeSchedule");
        return new StorageMediaRef(kind, hash, title, tag.getString("Author"), tag.getString("TrainName"),
                carriages, blocks, len, floorH, ownerName, hasNativeSchedule);
    }

    public static CompoundTag writeTag(StorageMediaRef ref) {
        CompoundTag tag = new CompoundTag();
        if (ref == null) return tag;
        tag.putString("MediaKind", ref.mediaKind().name());
        if (ref.archiveHash() != null) {
            tag.putString("ArchiveHash", ref.archiveHash().hex());
        }
        if (ref.isEmpty()) tag.putBoolean("Draft", true);
        tag.putString("Title", ref.title());
        tag.putString("Author", ref.author());
        if (!ref.trainName().isEmpty()) tag.putString("TrainName", ref.trainName());
        if (!ref.ownerName().isEmpty()) tag.putString("TrainOwner", ref.ownerName());
        if (ref.hasNativeSchedule()) tag.putBoolean("NativeSchedule", true);
        tag.putInt("CarriageCount", ref.carriageCount());
        tag.putInt("BlockCount", ref.blockCount());
        tag.putDouble("TotalLength", ref.totalLengthMeters());
        tag.putInt("FloorHeight", ref.floorHeight());
        return tag;
    }
}
