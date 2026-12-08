package willow.train.hexie.mc.neoforge1211.consist;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.ConsistStateCodec;

/**
 * Thin MC 1.21.1 {@link SavedData} persistence shell for authoritative Z2 {@link ConsistManager} state
 * and Z1/Z3 per-consist track anchors, delegating binary v4 serialization to {@link ConsistStateCodec}.
 */
public final class ConsistSavedData extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-ConsistSave-NeoForge1211");
    public static final String DATA_NAME = "hexie_consists_v3";
    private static final String KEY_BLOB = "ConsistBlob";

    private byte[] pendingBytes = new byte[0];
    private ConsistManager boundManager;
    private Function<UUID, ConsistStateCodec.TrackAnchor> anchorLookup = id -> null;
    private final Map<UUID, ConsistStateCodec.TrackAnchor> restoredAnchors = new LinkedHashMap<>();

    public static final SavedData.Factory<ConsistSavedData> FACTORY =
            new SavedData.Factory<>(ConsistSavedData::new, ConsistSavedData::load);

    public ConsistSavedData() {}

    private static ConsistSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        ConsistSavedData data = new ConsistSavedData();
        if (tag.contains(KEY_BLOB, Tag.TAG_BYTE_ARRAY)) {
            data.pendingBytes = tag.getByteArray(KEY_BLOB).clone();
        }
        return data;
    }

    public static ConsistSavedData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public void bindAndRestore(ConsistManager manager, Function<UUID, ConsistStateCodec.TrackAnchor> anchorLookup) {
        this.boundManager = Objects.requireNonNull(manager, "manager");
        this.anchorLookup = anchorLookup == null ? id -> null : anchorLookup;
        this.restoredAnchors.clear();
        if (pendingBytes.length > 0) {
            try {
                ConsistStateCodec.decodeInto(pendingBytes, manager, restoredAnchors);
            } catch (IOException ex) {
                LOGGER.error("Failed to decode persisted Z2 consists", ex);
            }
            pendingBytes = new byte[0];
        }
    }

    public ConsistStateCodec.TrackAnchor restoredAnchor(UUID trainId) {
        return restoredAnchors.get(trainId);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (boundManager != null) {
            try {
                tag.putByteArray(KEY_BLOB, ConsistStateCodec.encodeAll(boundManager, anchorLookup));
            } catch (IOException ex) {
                LOGGER.error("Failed to encode Z2 consists for SavedData", ex);
            }
        } else if (pendingBytes.length > 0) {
            tag.putByteArray(KEY_BLOB, pendingBytes);
        }
        return tag;
    }
}
