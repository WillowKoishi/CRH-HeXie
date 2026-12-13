package willow.train.hexie.compat.createmigrate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;

/** Owned by one Create RailwaySavedData instance. Never infer ownership from blocks or bogeys. */
public final class LegacyTrainInbox {
    public interface Holder {
        LegacyTrainInbox hexie$inbox();
        void hexie$inbox(LegacyTrainInbox inbox);
    }

    private final Map<UUID, List<CompoundTag>> groups = new LinkedHashMap<>();
    private final ListTag malformed = new ListTag();
    private ListTag dimensions = new ListTag();

    public static boolean managed(CompoundTag train) {
        // CompatibilityTrain.fromSaved used this exact discriminator.
        return train.hasUUID("HeXieAssembly");
    }

    /** Run before Train.read can construct entities or invalidate a train in a loaded chunk. */
    public CompoundTag separate(CompoundTag original) {
        ListTag trains = original.getList("Trains", Tag.TAG_COMPOUND);
        ListTag nativeTrains = new ListTag();
        for (Tag entry : trains) {
            CompoundTag train = (CompoundTag) entry;
            if (!managed(train)) {
                nativeTrains.add(train);
            } else if (!train.hasUUID("Id")) {
                malformed.add(train);
            } else {
                UUID owner = train.hasUUID("HeXieMotionOwner") ? train.getUUID("HeXieMotionOwner") : train.getUUID("Id");
                groups.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(train);
            }
        }
        if (isEmpty()) return original;
        dimensions = original.getList("DimensionPalette", Tag.TAG_COMPOUND).copy();
        CompoundTag filtered = new CompoundTag();
        for (String key : original.getAllKeys()) filtered.put(key, original.get(key));
        filtered.put("Trains", nativeTrains);
        return filtered;
    }

    public boolean isEmpty() { return groups.isEmpty() && malformed.isEmpty(); }

    public int pending() {
        return malformed.size() + groups.values().stream().mapToInt(List::size).sum();
    }

    Map<UUID, List<CompoundTag>> groups() { return Map.copyOf(groups); }

    void complete(UUID owner) { groups.remove(owner); }

    void backup(Path world, UUID owner, List<CompoundTag> group) throws IOException {
        CompoundTag original = palette();
        ListTag trains = new ListTag();
        trains.addAll(group);
        original.put("Trains", trains);
        Path dir = Files.createDirectories(world.resolve("hexie-backups").resolve("managed-trains"));
        Path target = dir.resolve(owner + ".dat");
        if (Files.exists(target)) {
            if (original.equals(NbtIo.readCompressed(target, NbtAccounter.unlimitedHeap()))) return;
            target = dir.resolve(owner + "-" + UUID.randomUUID() + ".dat");
        }
        Path temp = Files.createTempFile(dir, owner.toString(), ".tmp");
        NbtIo.writeCompressed(original, temp);
        Files.move(temp, target);
    }

    public CompoundTag palette() {
        CompoundTag tag = new CompoundTag();
        tag.put("DimensionPalette", dimensions.copy());
        return tag;
    }

    /** Preserve pending trains verbatim. Their dimension indices refer to the original palette. */
    public void appendTo(CompoundTag saved) {
        if (isEmpty()) return;
        ListTag trains = saved.getList("Trains", Tag.TAG_COMPOUND);
        for (List<CompoundTag> group : groups.values())
            for (CompoundTag train : group) trains.add(train.copy());
        trains.addAll(malformed.copy());
        saved.put("Trains", trains);
    }
}
