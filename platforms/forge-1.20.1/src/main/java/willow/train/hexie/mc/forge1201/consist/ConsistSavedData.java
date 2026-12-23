package willow.train.hexie.mc.forge1201.consist;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistStateCodec;

/**
 * Thin MC 1.20.1 {@link SavedData} persistence shell for authoritative Z2 {@link ConsistManager} state.
 */
public final class ConsistSavedData extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-ConsistSave-Forge1201");
    public static final String DATA_NAME = "hexie_consists_v3";
    private static final String KEY_BLOB = "ConsistBlob";
    private static final String KEY_EQUIPMENT = "TrainControlEquipment";

    private final Map<UUID, String> equipment = new HashMap<>();
    private byte[] pendingBytes = new byte[0];
    private ConsistManager boundManager;

    public ConsistSavedData() {}

    public static ConsistSavedData load(CompoundTag tag) {
        ConsistSavedData data = new ConsistSavedData();
        if (tag.contains(KEY_BLOB)) {
            data.pendingBytes = tag.getByteArray(KEY_BLOB).clone();
        }
        ListTag entries = tag.getList(KEY_EQUIPMENT, Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            String systemId = entry.getString("System");
            if (entry.hasUUID("Carriage") && !systemId.isBlank()) {
                data.equipment.put(entry.getUUID("Carriage"), systemId);
            }
        }
        return data;
    }

    public static ConsistSavedData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(ConsistSavedData::load, ConsistSavedData::new, DATA_NAME);
    }

    public String equipment(UUID carriageId) {
        return equipment.get(carriageId);
    }

    /** Server thread only. A null id removes the equipment from this carriage. */
    public void equip(UUID carriageId, String systemId) {
        Objects.requireNonNull(carriageId);
        if (systemId != null && HexieCore.trainControls().find(systemId).isEmpty()) {
            throw new IllegalArgumentException("Unregistered train control: " + systemId);
        }
        String old = systemId == null ? equipment.remove(carriageId) : equipment.put(carriageId, systemId);
        if (!Objects.equals(old, systemId)) setDirty();
    }

    public void bindAndRestore(ConsistManager manager) {
        this.boundManager = manager;
        if (pendingBytes.length > 0) {
            try {
                ConsistStateCodec.decodeInto(pendingBytes, manager);
            } catch (IOException ex) {
                LOGGER.error("Failed to decode persisted Z2 consists", ex);
            }
            pendingBytes = new byte[0];
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        if (boundManager != null) {
            try {
                tag.putByteArray(KEY_BLOB, ConsistStateCodec.encodeAll(boundManager));
            } catch (IOException ex) {
                LOGGER.error("Failed to encode Z2 consists for SavedData", ex);
            }
        } else if (pendingBytes.length > 0) {
            tag.putByteArray(KEY_BLOB, pendingBytes);
        }
        if (!equipment.isEmpty()) {
            ListTag entries = new ListTag();
            equipment.forEach((carriageId, systemId) -> {
                CompoundTag entry = new CompoundTag();
                entry.putUUID("Carriage", carriageId);
                entry.putString("System", systemId);
                entries.add(entry);
            });
            tag.put(KEY_EQUIPMENT, entries);
        } else {
            tag.remove(KEY_EQUIPMENT);
        }
        return tag;
    }
}
