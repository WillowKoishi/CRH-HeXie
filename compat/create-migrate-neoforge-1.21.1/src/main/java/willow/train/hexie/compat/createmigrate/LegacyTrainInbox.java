package willow.train.hexie.compat.createmigrate;

import com.simibubi.create.content.trains.RailwaySavedData;
import com.simibubi.create.content.trains.entity.Train;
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
    private final Map<UUID, CompoundTag> originals = new LinkedHashMap<>();
    private final Map<UUID, Train> loadedOriginals = new LinkedHashMap<>();
    private final ListTag malformed = new ListTag();
    private ListTag dimensions = new ListTag();

    public static boolean managed(CompoundTag train) {
        // CompatibilityTrain.fromSaved used this exact discriminator.
        return train.hasUUID("HeXieAssembly");
    }

    /** Keep the exact legacy payload alongside Create's normal loaded train until takeover. */
    public CompoundTag separate(CompoundTag original) {
        ListTag readable = new ListTag();
        for (Tag entry : original.getList("Trains", Tag.TAG_COMPOUND)) {
            var train = (CompoundTag) entry;
            if (managed(train)) {
                if (!train.hasUUID("Id")) {
                    // Train.read requires a UUID. Preserve even unreadable records verbatim.
                    malformed.add(train.copy());
                    continue;
                }
                UUID id = train.getUUID("Id");
                UUID owner = train.hasUUID("HeXieMotionOwner") ? train.getUUID("HeXieMotionOwner") : id;
                var source = train.copy();
                groups.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(source);
                originals.put(id, source);
            }
            readable.add(train);
        }
        if (isEmpty()) return original;
        dimensions = original.getList("DimensionPalette", Tag.TAG_COMPOUND).copy();
        if (malformed.isEmpty()) return original;
        CompoundTag filtered = new CompoundTag();
        for (String key : original.getAllKeys()) filtered.put(key, original.get(key));
        filtered.put("Trains", readable);
        return filtered;
    }

    /** Capture these references once, before the registry can contain HeXie shadows. */
    public void rememberOriginals(RailwaySavedData data) {
        for (UUID id : originals.keySet()) {
            var train = data.getTrains().get(id);
            if (train != null) loadedOriginals.put(id, train);
        }
    }

    void retireOriginal(RailwaySavedData data, UUID id) {
        var source = loadedOriginals.remove(id);
        if (source == null || data.getTrains().get(id) != source) return;
        data.getTrains().remove(id);
        var station = source.getCurrentStation();
        if (station != null) station.cancelReservation(source);
    }

    public boolean owns(UUID trainId) { return originals.containsKey(trainId); }

    public boolean isEmpty() { return groups.isEmpty() && malformed.isEmpty(); }

    public int pending() {
        return malformed.size() + groups.values().stream().mapToInt(List::size).sum();
    }

    Map<UUID, List<CompoundTag>> groups() { return Map.copyOf(groups); }

    void complete(UUID owner) {
        var group = groups.remove(owner);
        if (group != null) for (var entry : group) originals.remove(entry.getUUID("Id"), entry);
    }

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
        try {
            NbtIo.writeCompressed(original, temp);
            Files.move(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public CompoundTag palette() {
        CompoundTag tag = new CompoundTag();
        tag.put("DimensionPalette", dimensions.copy());
        return tag;
    }

    /** Preserve pending trains verbatim. Their dimension indices refer to the original palette. */
    public void appendTo(CompoundTag saved) {
        if (isEmpty()) return;
        var trains = saved.getList("Trains", Tag.TAG_COMPOUND);
        // Create has already serialized these trains. Replace its reduced payload, never duplicate it.
        trains.removeIf(t -> t instanceof CompoundTag entry && entry.hasUUID("Id") && owns(entry.getUUID("Id")));
        for (var group : groups.values()) for (var train : group) trains.add(train.copy());
        trains.addAll(malformed.copy());
        saved.put("Trains", trains);
    }
}
