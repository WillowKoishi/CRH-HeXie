package willow.train.hexie.mc.forge1201.consist;

import java.io.IOException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistStateCodec;

/**
 * Thin MC 1.20.1 {@link SavedData} persistence shell for authoritative Z2 {@link ConsistManager} state.
 */
public final class ConsistSavedData extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-ConsistSave-Forge1201");
    public static final String DATA_NAME = "hexie_consists_v3";
    private static final String KEY_BLOB = "ConsistBlob";

    private byte[] pendingBytes = new byte[0];
    private ConsistManager boundManager;

    public ConsistSavedData() {}

    public static ConsistSavedData load(CompoundTag tag) {
        ConsistSavedData data = new ConsistSavedData();
        if (tag.contains(KEY_BLOB)) {
            data.pendingBytes = tag.getByteArray(KEY_BLOB).clone();
        }
        return data;
    }

    public static ConsistSavedData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(ConsistSavedData::load, ConsistSavedData::new, DATA_NAME);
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
        return tag;
    }
}
