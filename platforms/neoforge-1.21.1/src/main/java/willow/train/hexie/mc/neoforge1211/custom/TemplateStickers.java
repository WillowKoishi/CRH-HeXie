package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerTransform;
import willow.train.hexie.custom.sticker.StickerTransform.MirrorAxis;
import willow.train.hexie.custom.sticker.StickerTransform.Rotation90;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 adapter persisting chunk-stored Free Stickers (windows &amp; image decals) inside vanilla
 * {@link StructureTemplate}s across save, load, rotate, mirror, and paste (Create {@code SchematicLevel}
 * stripped), delegating all bounds capture and mirror/rotation math to {@code :core} {@link StickerTransform}.
 */
public final class TemplateStickers {
    public static final String NBT_KEY = "HexieStickers";
    public static final String IMAGES_NBT_KEY = "HexieStickerImages";

    public record Captured(List<StickerEntry> entries, Map<String, byte[]> images) {
        public static final Captured EMPTY = new Captured(List.of(), Map.of());
        public boolean isEmpty() { return entries.isEmpty(); }
    }

    private TemplateStickers() {}

    public static Captured capture(Level level, BlockPos minPos, BlockPos maxPos) {
        if (level == null || minPos == null || maxPos == null) return Captured.EMPTY;
        int[] bounds = StickerTransform.affectedChunkBounds(
                NeoForgeLevelBlockSpace.toCell(minPos),
                NeoForgeLevelBlockSpace.toCell(maxPos));

        List<StickerEntry> candidates = new ArrayList<>();
        for (int cx = bounds[0]; cx <= bounds[1]; cx++) {
            for (int cz = bounds[2]; cz <= bounds[3]; cz++) {
                candidates.addAll(StickerServerStore.entriesInChunk(level, cx, cz));
            }
        }
        Function<String, Optional<byte[]>> imageLoader = hash -> level instanceof ServerLevel
                ? StickerServerStore.loadImage(hash)
                : Optional.empty();
        return capture(candidates, minPos, maxPos, imageLoader);
    }

    static Captured capture(Collection<StickerEntry> candidates, BlockPos minPos, BlockPos maxPos,
                            Function<String, Optional<byte[]>> imageLoader) {
        if (candidates == null || candidates.isEmpty() || minPos == null || maxPos == null) {
            return Captured.EMPTY;
        }
        List<StickerEntry> localEntries = StickerTransform.captureInBounds(
                candidates,
                NeoForgeLevelBlockSpace.toCell(minPos),
                NeoForgeLevelBlockSpace.toCell(maxPos));
        if (localEntries.isEmpty()) return Captured.EMPTY;

        Map<String, byte[]> images = new LinkedHashMap<>();
        Set<String> requested = new HashSet<>();
        for (StickerEntry e : localEntries) {
            if (e.mode() == StickerMode.DECAL && e.decal().hasImage()) {
                String hash = e.decal().imageHash();
                if (requested.add(hash) && imageLoader != null) {
                    imageLoader.apply(hash).ifPresent(bytes -> {
                        if (bytes.length > 0 && bytes.length <= StickerData.MAX_SINGLE_IMAGE_BYTES) {
                            images.put(hash, bytes.clone());
                        }
                    });
                }
            }
        }
        return new Captured(localEntries,
                images.isEmpty() ? Map.of() : Collections.unmodifiableMap(images));
    }

    public static void writeToTag(CompoundTag root, List<StickerEntry> entries, Map<String, byte[]> images) {
        if (root == null) return;
        root.remove(NBT_KEY);
        root.remove(IMAGES_NBT_KEY);
        if (entries == null || entries.isEmpty()) return;
        ListTag list = new ListTag();
        for (StickerEntry e : entries) list.add(StickerNbtCodec.saveEntry(e));
        root.put(NBT_KEY, list);
        if (images != null && !images.isEmpty()) {
            CompoundTag imgTag = new CompoundTag();
            for (var e : images.entrySet()) {
                if (e.getKey() != null && !e.getKey().isEmpty()
                        && e.getValue() != null && e.getValue().length > 0) {
                    imgTag.putByteArray(e.getKey(), e.getValue());
                }
            }
            if (!imgTag.isEmpty()) root.put(IMAGES_NBT_KEY, imgTag);
        }
    }

    public static Captured readFromTag(CompoundTag root) {
        if (root == null || !root.contains(NBT_KEY, Tag.TAG_LIST)) return Captured.EMPTY;
        ListTag list = root.getList(NBT_KEY, Tag.TAG_COMPOUND);
        if (list.isEmpty()) return Captured.EMPTY;
        List<StickerEntry> entries = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            entries.add(StickerNbtCodec.loadEntry(list.getCompound(i)));
        }
        Map<String, byte[]> images = new LinkedHashMap<>();
        if (root.contains(IMAGES_NBT_KEY, Tag.TAG_COMPOUND)) {
            CompoundTag imgTag = root.getCompound(IMAGES_NBT_KEY);
            for (String hash : imgTag.getAllKeys()) {
                byte[] bytes = imgTag.getByteArray(hash);
                if (bytes.length > 0 && bytes.length <= StickerData.MAX_SINGLE_IMAGE_BYTES) {
                    images.put(hash, bytes);
                }
            }
        }
        return new Captured(List.copyOf(entries),
                images.isEmpty() ? Map.of() : Collections.unmodifiableMap(images));
    }

    public static void onPlaceInWorld(ServerLevelAccessor levelAccessor, List<StickerEntry> localEntries,
                                      Map<String, byte[]> images, BlockPos offset, StructurePlaceSettings settings) {
        onPlaceInWorld(levelAccessor, localEntries, images, offset, settings, new LinkedHashMap<>());
    }

    /** Repeated placements of the same template must not share a layout or modify the source NBT. */
    public static CompoundTag copyLayoutPart(CompoundTag original, StructurePlaceSettings settings,
                                              Map<UUID, UUID> groups) {
        var data = FreePlaceNbtCodec.readCellData(original);
        var member = data.member();
        if (member == null && !FreePlaceModel.ID_LUGGAGE_RACK.equals(data.modelId())) return original;
        var mirror = switch (settings.getMirror()) {
            case LEFT_RIGHT -> FreePlaceCellData.MirrorMode.LEFT_RIGHT;
            case FRONT_BACK -> FreePlaceCellData.MirrorMode.FRONT_BACK;
            default -> FreePlaceCellData.MirrorMode.NONE;
        };
        var placed = data.withCargo("", "")
                .transform(mirror, toRotation90(settings.getRotation()).quarterTurns())
                .withMember(member == null ? null : member.copy(groups));
        var copy = original.copy();
        FreePlaceNbtCodec.writeCellData(copy, placed);
        return copy;
    }

    public static void onPlaceInWorld(ServerLevelAccessor levelAccessor, List<StickerEntry> localEntries,
                                      Map<String, byte[]> images, BlockPos offset, StructurePlaceSettings settings,
                                      Map<UUID, UUID> groups) {
        if (!(levelAccessor instanceof ServerLevel serverLevel)
                || localEntries == null || localEntries.isEmpty() || offset == null || settings == null) {
            return;
        }
        if (images != null && !images.isEmpty()) {
            for (byte[] bytes : images.values()) {
                if (bytes != null && bytes.length > 0 && bytes.length <= StickerData.MAX_SINGLE_IMAGE_BYTES) {
                    StickerServerStore.saveImage(bytes).ifPresent(CustomNetworkHandlers::templateStickerStored);
                }
            }
        }
        var copies = new java.util.HashMap<UUID, UUID>();
        for (StickerEntry e : transformForPlacement(localEntries, offset, settings)) {
            // Fresh UUID per placement so pasting the same template twice never collides on assembly or lease keys.
            StickerEntry placed = new StickerEntry(
                    UUID.randomUUID(), e.anchorCell(), e.facing(), e.mode(), e.window(), e.decal(), 1L,
                    e.fragment() == null ? null : e.fragment().copy(copies.computeIfAbsent(
                            e.fragment().placementId(), ignored -> UUID.randomUUID())),
                    e.member() == null ? null : e.member().copy(groups));
            StickerServerStore.upsert(serverLevel, placed);
        }
    }

    public static List<StickerEntry> transformForPlacement(List<StickerEntry> localEntries,
                                                           BlockPos offset, StructurePlaceSettings settings) {
        if (localEntries == null || localEntries.isEmpty() || offset == null || settings == null) {
            return List.of();
        }
        Rotation90 rot = toRotation90(settings.getRotation());
        MirrorAxis mirror = toMirrorAxis(settings.getMirror());
        BlockPos pivotPos = settings.getRotationPivot();
        Cell pivot = pivotPos != null ? NeoForgeLevelBlockSpace.toCell(pivotPos) : StickerTransform.ZERO_CELL;
        Cell worldOffset = NeoForgeLevelBlockSpace.toCell(offset);
        return StickerTransform.transformForPlacement(localEntries, rot, mirror, pivot, worldOffset);
    }

    private static Rotation90 toRotation90(Rotation rotation) {
        if (rotation == null) return Rotation90.NONE;
        return switch (rotation) {
            case CLOCKWISE_90 -> Rotation90.CLOCKWISE_90;
            case CLOCKWISE_180 -> Rotation90.CLOCKWISE_180;
            case COUNTERCLOCKWISE_90 -> Rotation90.COUNTERCLOCKWISE_90;
            case NONE -> Rotation90.NONE;
        };
    }

    private static MirrorAxis toMirrorAxis(Mirror mirror) {
        if (mirror == null) return MirrorAxis.NONE;
        return switch (mirror) {
            case LEFT_RIGHT -> MirrorAxis.LEFT_RIGHT;
            case FRONT_BACK -> MirrorAxis.FRONT_BACK;
            case NONE -> MirrorAxis.NONE;
        };
    }
}
