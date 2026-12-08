package willow.train.hexie.mc.forge1201.custom;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraftforge.common.util.INBTSerializable;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * Chunk-indexed storage for Free Stickers (parametric windows and decals) keyed by (anchorPos, facing)
 * with reverse index by every affected BlockPos, save-compatible with {@code H:\hexie}.
 */
public final class ChunkStickerData implements INBTSerializable<CompoundTag> {
    public record AnchorKey(BlockPos pos, Direction facing) {
        public AnchorKey {
            pos = pos.immutable();
            Objects.requireNonNull(facing);
        }
    }

    private final Map<AnchorKey, StickerEntry> entries = new LinkedHashMap<>();
    private final Map<BlockPos, Set<AnchorKey>> reverseIndex = new HashMap<>();

    public static AnchorKey keyOf(StickerEntry e) {
        return new AnchorKey(
                ForgeLevelBlockSpace.toBlockPos(e.anchorCell()),
                ForgeLevelBlockSpace.toDirection(e.facing()));
    }

    public synchronized Optional<StickerEntry> findExact(BlockPos anchorPos, Direction facing) {
        return Optional.ofNullable(entries.get(new AnchorKey(anchorPos, facing)));
    }

    public synchronized List<StickerEntry> allEntries() {
        return List.copyOf(entries.values());
    }

    public synchronized List<StickerEntry> entriesAffecting(BlockPos pos) {
        Set<AnchorKey> keys = reverseIndex.get(pos.immutable());
        if (keys == null || keys.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>(keys.size());
        for (AnchorKey k : keys) {
            StickerEntry e = entries.get(k);
            if (e != null) out.add(e);
        }
        return List.copyOf(out);
    }

    public synchronized void put(StickerEntry entry) {
        AnchorKey key = keyOf(entry);
        StickerEntry prev = entries.put(key, entry);
        if (prev != null) unindex(prev);
        index(entry);
    }

    public synchronized Optional<StickerEntry> removeExact(BlockPos anchorPos, Direction facing) {
        AnchorKey key = new AnchorKey(anchorPos, facing);
        StickerEntry removed = entries.remove(key);
        if (removed != null) unindex(removed);
        return Optional.ofNullable(removed);
    }

    public synchronized List<StickerEntry> removeTouching(BlockPos pos, Direction facing) {
        List<StickerEntry> removed = new ArrayList<>();
        removeExact(pos, facing).ifPresent(removed::add);
        Set<AnchorKey> keys = reverseIndex.get(pos.immutable());
        if (keys != null) {
            for (AnchorKey k : List.copyOf(keys)) {
                if (facing == null || k.facing() == facing) {
                    StickerEntry e = entries.remove(k);
                    if (e != null) {
                        unindex(e);
                        removed.add(e);
                    }
                }
            }
        }
        return removed;
    }

    public synchronized void replaceAll(List<StickerEntry> next) {
        entries.clear();
        reverseIndex.clear();
        for (StickerEntry e : next) {
            entries.put(keyOf(e), e);
            index(e);
        }
    }

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    private void index(StickerEntry entry) {
        AnchorKey key = keyOf(entry);
        reverseIndex.computeIfAbsent(key.pos(), p -> new LinkedHashSet<>()).add(key);
        for (Cell c : entry.affectedCells()) {
            reverseIndex.computeIfAbsent(ForgeLevelBlockSpace.toBlockPos(c), p -> new LinkedHashSet<>()).add(key);
        }
    }

    private void unindex(StickerEntry entry) {
        AnchorKey key = keyOf(entry);
        removeReverse(key.pos(), key);
        for (Cell c : entry.affectedCells()) {
            removeReverse(ForgeLevelBlockSpace.toBlockPos(c), key);
        }
    }

    private void removeReverse(BlockPos pos, AnchorKey key) {
        Set<AnchorKey> set = reverseIndex.get(pos.immutable());
        if (set != null) {
            set.remove(key);
            if (set.isEmpty()) reverseIndex.remove(pos.immutable());
        }
    }

    @Override
    public synchronized CompoundTag serializeNBT() {
        CompoundTag root = new CompoundTag();
        ListTag list = new ListTag();
        for (StickerEntry e : entries.values()) list.add(StickerNbtCodec.saveEntry(e));
        root.put("Entries", list);
        return root;
    }

    @Override
    public synchronized void deserializeNBT(CompoundTag nbt) {
        entries.clear();
        reverseIndex.clear();
        if (nbt == null || !nbt.contains("Entries", Tag.TAG_LIST)) return;
        ListTag list = nbt.getList("Entries", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            StickerEntry e = StickerNbtCodec.loadEntry(list.getCompound(i));
            entries.put(keyOf(e), e);
            index(e);
        }
    }
}
