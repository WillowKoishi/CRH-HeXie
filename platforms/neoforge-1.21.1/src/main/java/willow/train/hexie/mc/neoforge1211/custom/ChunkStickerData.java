package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.common.util.INBTSerializable;
import willow.train.hexie.custom.sticker.StickerChunkIndex;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 chunk-attachment shell for Free Stickers (parametric windows and image decals),
 * delegating all primary/reverse indexing to {@code :core} {@link StickerChunkIndex} and
 * {@code H:\hexie}-compatible NBT serialization to {@link StickerNbtCodec}.
 */
public final class ChunkStickerData implements INBTSerializable<CompoundTag> {
    public record AnchorKey(BlockPos pos, Direction facing) {
        public AnchorKey {
            pos = Objects.requireNonNull(pos, "pos").immutable();
            Objects.requireNonNull(facing, "facing");
        }
    }

    private final StickerChunkIndex index = new StickerChunkIndex();
    private long revision = 0L;

    public synchronized long revision() {
        return revision;
    }

    public static AnchorKey keyOf(StickerEntry e) {
        Objects.requireNonNull(e, "entry");
        return new AnchorKey(
                NeoForgeLevelBlockSpace.toBlockPos(e.anchorCell()),
                NeoForgeLevelBlockSpace.toDirection(e.facing()));
    }

    /** Exposes the backing {@code :core} {@link StickerChunkIndex}. */
    public StickerChunkIndex index() {
        return index;
    }

    public Optional<StickerEntry> findExact(BlockPos anchorPos, Direction facing) {
        if (anchorPos == null || facing == null) return Optional.empty();
        return index.findExact(
                NeoForgeLevelBlockSpace.toCell(anchorPos),
                NeoForgeLevelBlockSpace.toFace(facing));
    }

    public Optional<StickerEntry> findById(UUID id) {
        return index.findById(id);
    }

    public List<StickerEntry> allEntries() {
        return index.allEntries();
    }

    public List<StickerEntry> entriesAffecting(BlockPos pos) {
        if (pos == null) return List.of();
        return index.entriesAffecting(NeoForgeLevelBlockSpace.toCell(pos));
    }

    /** Inserts or replaces {@code entry}, returning any overwritten entry for lease release. */
    public synchronized Optional<StickerEntry> put(StickerEntry entry) {
        if (entry == null) return Optional.empty();
        Optional<StickerEntry> prev = index.upsert(entry);
        revision++;
        return prev;
    }

    public synchronized Optional<StickerEntry> removeExact(BlockPos anchorPos, Direction facing) {
        if (anchorPos == null || facing == null) return Optional.empty();
        Optional<StickerEntry> removed = index.removeExact(
                NeoForgeLevelBlockSpace.toCell(anchorPos),
                NeoForgeLevelBlockSpace.toFace(facing));
        if (removed.isPresent()) {
            revision++;
        }
        return removed;
    }

    public synchronized Optional<StickerEntry> removeById(UUID id) {
        Optional<StickerEntry> removed = index.removeById(id);
        if (removed.isPresent()) {
            revision++;
        }
        return removed;
    }

    public synchronized List<StickerEntry> removeTouching(BlockPos pos, Direction facing) {
        if (pos == null) return List.of();
        List<StickerEntry> removed = index.removeTouching(
                NeoForgeLevelBlockSpace.toCell(pos),
                facing == null ? null : NeoForgeLevelBlockSpace.toFace(facing));
        if (!removed.isEmpty()) {
            revision++;
        }
        return removed;
    }

    public synchronized void replaceAll(List<StickerEntry> next) {
        index.replaceAll(next);
        revision++;
    }

    public boolean isEmpty() {
        return index.isEmpty();
    }

    @Override
    public synchronized CompoundTag serializeNBT(HolderLookup.Provider provider) {
        CompoundTag root = StickerNbtCodec.saveChunkEntries(index.allEntries());
        root.putLong("Revision", revision);
        return root;
    }

    @Override
    public synchronized void deserializeNBT(HolderLookup.Provider provider, CompoundTag nbt) {
        revision = nbt == null ? 0L : Math.max(0L, nbt.getLong("Revision"));
        index.replaceAll(StickerNbtCodec.loadChunkEntries(nbt));
    }
}
