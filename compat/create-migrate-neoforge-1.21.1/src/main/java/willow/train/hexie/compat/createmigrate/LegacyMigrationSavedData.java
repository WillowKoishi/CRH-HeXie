package willow.train.hexie.compat.createmigrate;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Overworld-scoped {@link SavedData} recording completed legacy Create-to-HeXie migrations so
 * re-entering a world never double-converts trains, snapshot assemblies, entities, or assets.
 */
public final class LegacyMigrationSavedData extends SavedData {
    public static final String DATA_NAME = "hexie_create_migration";

    private boolean assetsMigrated;
    private int totalAssetsMigrated;
    private final Set<UUID> migratedCreateTrains = new LinkedHashSet<>();
    private final Set<UUID> migratedAssemblies = new LinkedHashSet<>();
    private final Set<UUID> migratedSnapshots = new LinkedHashSet<>();
    private final Set<UUID> migratedEntities = new LinkedHashSet<>();

    // Transient per-server-boot notification counters (not saved across restarts).
    private transient int sessionTrainsMigrated;
    private transient int sessionAssetsMigrated;
    private transient final Set<UUID> notifiedPlayers = new LinkedHashSet<>();

    public static LegacyMigrationSavedData getOrCreate(MinecraftServer server) {
        if (server == null) {
            return new LegacyMigrationSavedData();
        }
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return new LegacyMigrationSavedData();
        }
        return overworld.getDataStorage().computeIfAbsent(
                new Factory<>(LegacyMigrationSavedData::new, LegacyMigrationSavedData::load),
                DATA_NAME);
    }

    public boolean assetsMigrated() {
        return assetsMigrated;
    }

    public void recordAssets(int newlyImported, boolean complete) {
        if (newlyImported == 0 && assetsMigrated == complete) return;
        this.assetsMigrated = complete;
        if (newlyImported > 0) {
            this.totalAssetsMigrated += newlyImported;
            this.sessionAssetsMigrated += newlyImported;
        }
        setDirty();
    }

    public int totalAssetsMigrated() {
        return totalAssetsMigrated;
    }

    public boolean isCreateTrainMigrated(UUID trainId) {
        return trainId != null && migratedCreateTrains.contains(trainId);
    }

    public void markCreateTrainMigrated(UUID trainId) {
        if (trainId != null && migratedCreateTrains.add(trainId)) {
            setDirty();
        }
    }

    public boolean isAssemblyMigrated(UUID assemblyId) {
        return assemblyId != null && migratedAssemblies.contains(assemblyId);
    }

    public void markAssemblyMigrated(UUID assemblyId) {
        if (assemblyId != null && migratedAssemblies.add(assemblyId)) {
            setDirty();
        }
    }

    public boolean isSnapshotMigrated(UUID snapshotId) {
        return snapshotId != null && migratedSnapshots.contains(snapshotId);
    }

    public void markSnapshotMigrated(UUID snapshotId) {
        if (snapshotId != null && migratedSnapshots.add(snapshotId)) {
            setDirty();
        }
    }

    public boolean isEntityMigrated(UUID entityId) {
        return entityId != null && migratedEntities.contains(entityId);
    }

    public void markEntityMigrated(UUID entityId) {
        if (entityId != null && migratedEntities.add(entityId)) {
            setDirty();
        }
    }

    public void recordSessionTrains(int count) {
        if (count > 0) {
            this.sessionTrainsMigrated += count;
        }
    }

    public int sessionTrainsMigrated() {
        return sessionTrainsMigrated;
    }

    public int sessionAssetsMigrated() {
        return sessionAssetsMigrated;
    }

    public boolean consumePlayerNotice(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        if (sessionTrainsMigrated <= 0 && sessionAssetsMigrated <= 0) {
            return false;
        }
        return notifiedPlayers.add(playerId);
    }

    public Set<UUID> migratedCreateTrains() {
        return Collections.unmodifiableSet(migratedCreateTrains);
    }

    public Set<UUID> migratedAssemblies() {
        return Collections.unmodifiableSet(migratedAssemblies);
    }

    public Set<UUID> migratedSnapshots() {
        return Collections.unmodifiableSet(migratedSnapshots);
    }

    public Set<UUID> migratedEntities() {
        return Collections.unmodifiableSet(migratedEntities);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean("AssetsMigrated", assetsMigrated);
        tag.putInt("TotalAssetsMigrated", totalAssetsMigrated);
        tag.put("MigratedCreateTrains", writeUuidList(migratedCreateTrains));
        tag.put("MigratedAssemblies", writeUuidList(migratedAssemblies));
        tag.put("MigratedSnapshots", writeUuidList(migratedSnapshots));
        tag.put("MigratedEntities", writeUuidList(migratedEntities));
        return tag;
    }

    private static LegacyMigrationSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        LegacyMigrationSavedData data = new LegacyMigrationSavedData();
        data.assetsMigrated = tag.getBoolean("AssetsMigrated");
        data.totalAssetsMigrated = tag.getInt("TotalAssetsMigrated");
        readUuidList(tag, "MigratedCreateTrains", data.migratedCreateTrains);
        readUuidList(tag, "MigratedAssemblies", data.migratedAssemblies);
        readUuidList(tag, "MigratedSnapshots", data.migratedSnapshots);
        readUuidList(tag, "MigratedEntities", data.migratedEntities);
        return data;
    }

    private static ListTag writeUuidList(Set<UUID> uuids) {
        ListTag list = new ListTag();
        for (UUID id : uuids) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Id", id);
            list.add(entry);
        }
        return list;
    }

    private static void readUuidList(CompoundTag tag, String key, Set<UUID> target) {
        if (!tag.contains(key, Tag.TAG_LIST)) {
            return;
        }
        ListTag list = tag.getList(key, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            if (entry.hasUUID("Id")) {
                target.add(entry.getUUID("Id"));
            }
        }
    }
}
