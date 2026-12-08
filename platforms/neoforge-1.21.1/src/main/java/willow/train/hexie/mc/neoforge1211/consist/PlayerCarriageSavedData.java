package willow.train.hexie.mc.neoforge1211.consist;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 {@link SavedData} persistence adapter for `:core`
 * {@link ServerCarriagePlayerTracker.SavedAnchor}, storing each player's carriage-relative
 * logout anchor (including exact {@code EyeHeightOffset}, seat cell/slot, cab console cell,
 * and world-space fallback) so reconnecting players restore directly into their moving carriage
 * FIRST, falling back to world coordinates only when the carriage no longer exists.
 */
public final class PlayerCarriageSavedData extends SavedData {
    public static final String DATA_NAME = "hexie_player_carriages_v3";
    public static final String PLAYER_BACKUP_NBT_KEY = "HexieCarriageAnchor";
    private static final String KEY_ANCHORS = "Anchors";

    private static final String KEY_PLAYER_ID = "PlayerId";
    private static final String KEY_CARRIAGE_ID = "CarriageId";
    private static final String KEY_TRAIN_ID = "TrainId";
    private static final String KEY_DIMENSION = "Dimension";
    private static final String KEY_LOCAL_X = "LocalX";
    private static final String KEY_LOCAL_Y = "LocalY";
    private static final String KEY_LOCAL_Z = "LocalZ";
    private static final String KEY_LOCAL_YAW = "LocalYaw";
    private static final String KEY_PITCH = "Pitch";
    private static final String KEY_SEAT = "Seat";
    private static final String KEY_CAB_SEAT = "CabSeat";
    private static final String KEY_HAS_CONSOLE_CELL = "HasConsoleCell";
    private static final String KEY_CONSOLE_CELL = "ConsoleCell";
    private static final String KEY_SIMPLE_CAB = "SimpleCab";
    private static final String KEY_EYE_HEIGHT_OFFSET = "EyeHeightOffset";
    private static final String KEY_SEAT_CELL = "SeatCell";
    private static final String KEY_SEAT_SLOT = "SeatSlot";
    private static final String KEY_HAS_FALLBACK_WORLD = "HasFallbackWorld";
    private static final String KEY_WORLD_X = "WorldX";
    private static final String KEY_WORLD_Y = "WorldY";
    private static final String KEY_WORLD_Z = "WorldZ";

    /**
     * Platform compatibility view of a player's persisted carriage anchor preserving legacy MC
     * accessor signatures while persisting exact {@code EyeHeightOffset}, {@code SeatCell}, and
     * {@code SeatSlot} in lockstep with {@link ServerCarriagePlayerTracker.SavedAnchor}.
     */
    public record SavedAnchor(
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            Vec localPos,
            float localYaw,
            float pitch,
            boolean seat,
            boolean cabSeat,
            BlockPos consoleCell,
            boolean simpleCab,
            Vec fallbackWorldPos,
            double eyeHeightOffset,
            BlockPos seatCell,
            int seatSlot
    ) {
        public SavedAnchor {
            Objects.requireNonNull(carriageId, "carriageId");
            dimensionId = (dimensionId == null || dimensionId.isBlank())
                    ? ConsistTopology.DEFAULT_DIMENSION_ID : dimensionId;
            Objects.requireNonNull(localPos, "localPos");
            consoleCell = consoleCell == null ? BlockPos.ZERO : consoleCell.immutable();
            fallbackWorldPos = (fallbackWorldPos != null && CarriagePlayerProtocol.isFinite(fallbackWorldPos))
                    ? fallbackWorldPos : Vec.ZERO;
            eyeHeightOffset = Double.isFinite(eyeHeightOffset) ? eyeHeightOffset : SeatDismountSolver.EYE_HEIGHT;
            seatCell = seatCell == null ? null : seatCell.immutable();
        }

        public SavedAnchor(
                UUID carriageId,
                UUID trainId,
                String dimensionId,
                Vec localPos,
                float localYaw,
                float pitch,
                boolean seat,
                boolean cabSeat,
                BlockPos consoleCell,
                boolean simpleCab,
                Vec fallbackWorldPos,
                double eyeHeightOffset) {
            this(carriageId, trainId, dimensionId, localPos, localYaw, pitch,
                    seat, cabSeat, consoleCell, simpleCab, fallbackWorldPos,
                    eyeHeightOffset, null, -1);
        }

        public SavedAnchor(
                UUID carriageId,
                UUID trainId,
                String dimensionId,
                Vec localPos,
                float localYaw,
                float pitch,
                boolean seat,
                boolean cabSeat,
                BlockPos consoleCell,
                boolean simpleCab,
                Vec fallbackWorldPos) {
            this(carriageId, trainId, dimensionId, localPos, localYaw, pitch,
                    seat, cabSeat, consoleCell, simpleCab, fallbackWorldPos,
                    SeatDismountSolver.EYE_HEIGHT, null, -1);
        }

        public CompoundTag toTag() {
            return encodeFields(
                    null,
                    carriageId,
                    trainId,
                    dimensionId,
                    localPos,
                    localYaw,
                    pitch,
                    seat,
                    cabSeat,
                    cabSeat ? Optional.of(NeoForgeLevelBlockSpace.toCell(consoleCell)) : Optional.empty(),
                    simpleCab,
                    eyeHeightOffset,
                    seatCell == null ? null : NeoForgeLevelBlockSpace.toCell(seatCell),
                    seatSlot,
                    fallbackWorldPos);
        }

        public Optional<ServerCarriagePlayerTracker.SavedAnchor> toCore(UUID playerId) {
            if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)
                    || CarriagePlayerProtocol.isNilUuid(carriageId)
                    || !CarriagePlayerProtocol.isFinite(localPos)
                    || !Float.isFinite(localYaw) || !Float.isFinite(pitch)) {
                return Optional.empty();
            }
            Optional<Cell> coreConsole = cabSeat
                    ? Optional.of(NeoForgeLevelBlockSpace.toCell(consoleCell))
                    : Optional.empty();
            Cell coreSeatCell = seatCell == null ? null : NeoForgeLevelBlockSpace.toCell(seatCell);
            Vec coreFallback = CarriagePlayerProtocol.isFinite(fallbackWorldPos) ? fallbackWorldPos : null;
            return Optional.of(new ServerCarriagePlayerTracker.SavedAnchor(
                    playerId,
                    carriageId,
                    trainId,
                    dimensionId,
                    localPos,
                    localYaw,
                    pitch,
                    seat,
                    coreSeatCell,
                    seatSlot,
                    coreConsole,
                    cabSeat,
                    simpleCab,
                    eyeHeightOffset,
                    coreFallback));
        }

        public static SavedAnchor fromCore(ServerCarriagePlayerTracker.SavedAnchor core) {
            Objects.requireNonNull(core, "core");
            BlockPos consolePos = core.consoleCell().map(NeoForgeLevelBlockSpace::toBlockPos).orElse(BlockPos.ZERO);
            BlockPos seatPos = core.seatCell() == null ? null : NeoForgeLevelBlockSpace.toBlockPos(core.seatCell());
            Vec fallback = core.fallbackWorldPos() != null ? core.fallbackWorldPos() : Vec.ZERO;
            return new SavedAnchor(
                    core.carriageId(),
                    core.trainId(),
                    core.dimensionId(),
                    core.localPos(),
                    core.localYaw(),
                    core.pitch(),
                    core.seated(),
                    core.cabMode(),
                    consolePos,
                    core.simpleMode(),
                    fallback,
                    core.eyeHeightOffset(),
                    seatPos,
                    core.seatSlot());
        }

        public static Optional<SavedAnchor> fromTag(CompoundTag tag) {
            DecodedFields decoded = decodeFields(tag);
            if (decoded == null) {
                return Optional.empty();
            }
            BlockPos consolePos = decoded.consoleCell().map(NeoForgeLevelBlockSpace::toBlockPos).orElse(BlockPos.ZERO);
            BlockPos seatPos = decoded.seatCell() == null ? null : NeoForgeLevelBlockSpace.toBlockPos(decoded.seatCell());
            Vec fallback = decoded.fallbackWorldPos() != null ? decoded.fallbackWorldPos() : Vec.ZERO;
            return Optional.of(new SavedAnchor(
                    decoded.carriageId(),
                    decoded.trainId(),
                    decoded.dimensionId(),
                    decoded.localPos(),
                    decoded.localYaw(),
                    decoded.pitch(),
                    decoded.seated(),
                    decoded.cabMode(),
                    consolePos,
                    decoded.simpleMode(),
                    fallback,
                    decoded.eyeHeightOffset(),
                    seatPos,
                    decoded.seatSlot()));
        }
    }

    public static final SavedData.Factory<PlayerCarriageSavedData> FACTORY =
            new SavedData.Factory<>(PlayerCarriageSavedData::new, PlayerCarriageSavedData::load);

    private final Map<UUID, ServerCarriagePlayerTracker.SavedAnchor> anchors = new LinkedHashMap<>();

    public PlayerCarriageSavedData() {}

    public static PlayerCarriageSavedData getOrCreate(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    /** Serializes a `:core` {@link ServerCarriagePlayerTracker.SavedAnchor} including {@code EyeHeightOffset}. */
    public static CompoundTag writeAnchor(ServerCarriagePlayerTracker.SavedAnchor anchor) {
        Objects.requireNonNull(anchor, "anchor");
        return encodeFields(
                anchor.playerId(),
                anchor.carriageId(),
                anchor.trainId(),
                anchor.dimensionId(),
                anchor.localPos(),
                anchor.localYaw(),
                anchor.pitch(),
                anchor.seated(),
                anchor.cabMode(),
                anchor.consoleCell(),
                anchor.simpleMode(),
                anchor.eyeHeightOffset(),
                anchor.seatCell(),
                anchor.seatSlot(),
                anchor.fallbackWorldPos());
    }

    /** Deserializes a `:core` {@link ServerCarriagePlayerTracker.SavedAnchor} from NBT using {@code PlayerId} in tag. */
    public static Optional<ServerCarriagePlayerTracker.SavedAnchor> readAnchor(CompoundTag tag) {
        return readAnchor(null, tag);
    }

    /** Deserializes a `:core` {@link ServerCarriagePlayerTracker.SavedAnchor} from NBT (e.g. player backup NBT). */
    public static Optional<ServerCarriagePlayerTracker.SavedAnchor> readAnchor(UUID fallbackPlayerId, CompoundTag tag) {
        DecodedFields decoded = decodeFields(tag);
        if (decoded == null) {
            return Optional.empty();
        }
        UUID playerId = decoded.playerId() != null ? decoded.playerId() : fallbackPlayerId;
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId)) {
            return Optional.empty();
        }
        return Optional.of(new ServerCarriagePlayerTracker.SavedAnchor(
                playerId,
                decoded.carriageId(),
                decoded.trainId(),
                decoded.dimensionId(),
                decoded.localPos(),
                decoded.localYaw(),
                decoded.pitch(),
                decoded.seated(),
                decoded.seatCell(),
                decoded.seatSlot(),
                decoded.consoleCell(),
                decoded.cabMode(),
                decoded.simpleMode(),
                decoded.eyeHeightOffset(),
                decoded.fallbackWorldPos()));
    }

    public synchronized void putCore(ServerCarriagePlayerTracker.SavedAnchor anchor) {
        if (anchor == null) return;
        anchors.put(anchor.playerId(), anchor);
        setDirty();
    }

    public synchronized void put(UUID playerId, ServerCarriagePlayerTracker.SavedAnchor anchor) {
        if (playerId == null || CarriagePlayerProtocol.isNilUuid(playerId) || anchor == null) return;
        ServerCarriagePlayerTracker.SavedAnchor normalized = playerId.equals(anchor.playerId())
                ? anchor
                : new ServerCarriagePlayerTracker.SavedAnchor(
                        playerId, anchor.carriageId(), anchor.trainId(), anchor.dimensionId(),
                        anchor.localPos(), anchor.localYaw(), anchor.pitch(),
                        anchor.seated(), anchor.seatCell(), anchor.seatSlot(),
                        anchor.consoleCell(), anchor.cabMode(), anchor.simpleMode(),
                        anchor.eyeHeightOffset(), anchor.fallbackWorldPos());
        anchors.put(playerId, normalized);
        setDirty();
    }

    public synchronized void put(UUID playerId, SavedAnchor anchor) {
        if (playerId == null || anchor == null) return;
        anchor.toCore(playerId).ifPresent(core -> {
            anchors.put(playerId, core);
            setDirty();
        });
    }

    public synchronized Optional<ServerCarriagePlayerTracker.SavedAnchor> getCore(UUID playerId) {
        return playerId == null ? Optional.empty() : Optional.ofNullable(anchors.get(playerId));
    }

    public synchronized Optional<SavedAnchor> get(UUID playerId) {
        return getCore(playerId).map(SavedAnchor::fromCore);
    }

    public synchronized Map<UUID, ServerCarriagePlayerTracker.SavedAnchor> snapshotCoreAnchors() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(anchors));
    }

    public synchronized void remove(UUID playerId) {
        if (playerId != null && anchors.remove(playerId) != null) {
            setDirty();
        }
    }

    private static PlayerCarriageSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        PlayerCarriageSavedData data = new PlayerCarriageSavedData();
        ListTag list = tag.getList(KEY_ANCHORS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            readAnchor(list.getCompound(i)).ifPresent(anchor -> data.anchors.put(anchor.playerId(), anchor));
        }
        return data;
    }

    @Override
    public synchronized CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (ServerCarriagePlayerTracker.SavedAnchor anchor : anchors.values()) {
            list.add(writeAnchor(anchor));
        }
        tag.put(KEY_ANCHORS, list);
        return tag;
    }

    private record DecodedFields(
            UUID playerId,
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            Vec localPos,
            float localYaw,
            float pitch,
            boolean seated,
            boolean cabMode,
            Optional<Cell> consoleCell,
            boolean simpleMode,
            double eyeHeightOffset,
            Cell seatCell,
            int seatSlot,
            Vec fallbackWorldPos
    ) {}

    private static CompoundTag encodeFields(
            UUID playerId,
            UUID carriageId,
            UUID trainId,
            String dimensionId,
            Vec localPos,
            float localYaw,
            float pitch,
            boolean seated,
            boolean cabMode,
            Optional<Cell> consoleCell,
            boolean simpleMode,
            double eyeHeightOffset,
            Cell seatCell,
            int seatSlot,
            Vec fallbackWorldPos) {
        CompoundTag t = new CompoundTag();
        if (playerId != null && !CarriagePlayerProtocol.isNilUuid(playerId)) {
            t.putUUID(KEY_PLAYER_ID, playerId);
        }
        t.putUUID(KEY_CARRIAGE_ID, carriageId);
        if (trainId != null && !CarriagePlayerProtocol.isNilUuid(trainId)) {
            t.putUUID(KEY_TRAIN_ID, trainId);
        }
        t.putString(KEY_DIMENSION, (dimensionId == null || dimensionId.isBlank())
                ? ConsistTopology.DEFAULT_DIMENSION_ID : dimensionId);
        t.putDouble(KEY_LOCAL_X, localPos.x());
        t.putDouble(KEY_LOCAL_Y, localPos.y());
        t.putDouble(KEY_LOCAL_Z, localPos.z());
        t.putFloat(KEY_LOCAL_YAW, localYaw);
        t.putFloat(KEY_PITCH, pitch);
        t.putBoolean(KEY_SEAT, seated);
        t.putBoolean(KEY_CAB_SEAT, cabMode);
        boolean hasConsole = consoleCell != null && consoleCell.isPresent();
        t.putBoolean(KEY_HAS_CONSOLE_CELL, hasConsole);
        if (hasConsole) {
            t.putLong(KEY_CONSOLE_CELL, NeoForgeLevelBlockSpace.toBlockPos(consoleCell.get()).asLong());
        }
        t.putBoolean(KEY_SIMPLE_CAB, simpleMode);
        double safeEye = Double.isFinite(eyeHeightOffset) ? eyeHeightOffset : SeatDismountSolver.EYE_HEIGHT;
        t.putDouble(KEY_EYE_HEIGHT_OFFSET, safeEye);
        if (seatCell != null) {
            t.putLong(KEY_SEAT_CELL, NeoForgeLevelBlockSpace.toBlockPos(seatCell).asLong());
        }
        if (seatSlot >= 0) {
            t.putInt(KEY_SEAT_SLOT, seatSlot);
        }
        boolean hasFallback = fallbackWorldPos != null && CarriagePlayerProtocol.isFinite(fallbackWorldPos);
        t.putBoolean(KEY_HAS_FALLBACK_WORLD, hasFallback);
        if (hasFallback) {
            t.putDouble(KEY_WORLD_X, fallbackWorldPos.x());
            t.putDouble(KEY_WORLD_Y, fallbackWorldPos.y());
            t.putDouble(KEY_WORLD_Z, fallbackWorldPos.z());
        }
        return t;
    }

    private static DecodedFields decodeFields(CompoundTag t) {
        if (t == null || !t.hasUUID(KEY_CARRIAGE_ID)) {
            return null;
        }
        UUID carriageId = t.getUUID(KEY_CARRIAGE_ID);
        if (CarriagePlayerProtocol.isNilUuid(carriageId)) {
            return null;
        }
        UUID playerId = t.hasUUID(KEY_PLAYER_ID) ? t.getUUID(KEY_PLAYER_ID) : null;
        if (playerId != null && CarriagePlayerProtocol.isNilUuid(playerId)) {
            playerId = null;
        }
        UUID trainId = t.hasUUID(KEY_TRAIN_ID) ? t.getUUID(KEY_TRAIN_ID) : null;
        if (trainId != null && CarriagePlayerProtocol.isNilUuid(trainId)) {
            trainId = null;
        }
        String dim = t.contains(KEY_DIMENSION) ? t.getString(KEY_DIMENSION) : ConsistTopology.DEFAULT_DIMENSION_ID;
        Vec localPos = new Vec(t.getDouble(KEY_LOCAL_X), t.getDouble(KEY_LOCAL_Y), t.getDouble(KEY_LOCAL_Z));
        if (!CarriagePlayerProtocol.isFinite(localPos)) {
            return null;
        }
        float localYaw = t.getFloat(KEY_LOCAL_YAW);
        float pitch = t.getFloat(KEY_PITCH);
        if (!Float.isFinite(localYaw) || !Float.isFinite(pitch)) {
            return null;
        }
        boolean seated = t.getBoolean(KEY_SEAT);
        boolean cabMode = t.getBoolean(KEY_CAB_SEAT);
        boolean hasConsole = t.contains(KEY_HAS_CONSOLE_CELL)
                ? (t.getBoolean(KEY_HAS_CONSOLE_CELL) && t.contains(KEY_CONSOLE_CELL))
                : (cabMode && t.contains(KEY_CONSOLE_CELL));
        Optional<Cell> consoleCell = hasConsole
                ? Optional.of(NeoForgeLevelBlockSpace.toCell(BlockPos.of(t.getLong(KEY_CONSOLE_CELL))))
                : Optional.empty();
        boolean simpleMode = t.getBoolean(KEY_SIMPLE_CAB);
        double eyeHeightOffset = t.contains(KEY_EYE_HEIGHT_OFFSET)
                ? t.getDouble(KEY_EYE_HEIGHT_OFFSET)
                : SeatDismountSolver.EYE_HEIGHT;
        if (!Double.isFinite(eyeHeightOffset)) {
            eyeHeightOffset = SeatDismountSolver.EYE_HEIGHT;
        }
        Cell seatCell = t.contains(KEY_SEAT_CELL)
                ? NeoForgeLevelBlockSpace.toCell(BlockPos.of(t.getLong(KEY_SEAT_CELL)))
                : null;
        int seatSlot = t.contains(KEY_SEAT_SLOT) ? t.getInt(KEY_SEAT_SLOT) : -1;
        boolean hasFallback = t.contains(KEY_HAS_FALLBACK_WORLD)
                ? (t.getBoolean(KEY_HAS_FALLBACK_WORLD)
                        && t.contains(KEY_WORLD_X) && t.contains(KEY_WORLD_Y) && t.contains(KEY_WORLD_Z))
                : (t.contains(KEY_WORLD_X) && t.contains(KEY_WORLD_Y) && t.contains(KEY_WORLD_Z));
        Vec fallbackWorldPos = null;
        if (hasFallback) {
            Vec candidate = new Vec(t.getDouble(KEY_WORLD_X), t.getDouble(KEY_WORLD_Y), t.getDouble(KEY_WORLD_Z));
            if (CarriagePlayerProtocol.isFinite(candidate)) {
                fallbackWorldPos = candidate;
            }
        }
        return new DecodedFields(
                playerId, carriageId, trainId, dim, localPos, localYaw, pitch,
                seated, cabMode, consoleCell, simpleMode, eyeHeightOffset,
                seatCell, seatSlot, fallbackWorldPos);
    }
}
