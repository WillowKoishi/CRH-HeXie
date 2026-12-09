package willow.train.hexie.mc.neoforge1211.consist;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * Thin MC 1.21.1 entity shell tracking one Z2 carriage managed by {@code ConsistManager}.
 *
 * <p>Holds ONLY authoritative {@code trainId}/{@code carriageId} references and world anchor position;
 * never saved to chunk NBT ({@link #shouldBeSaved()} is {@code false}), always ticks
 * ({@link #isAlwaysTicking()} is {@code true}), and performs ZERO vanilla rendering.
 */
public final class CarriageRuntimeEntity extends Entity {
    private static final EntityDataAccessor<String> DATA_TRAIN_ID =
            SynchedEntityData.defineId(CarriageRuntimeEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_CARRIAGE_ID =
            SynchedEntityData.defineId(CarriageRuntimeEntity.class, EntityDataSerializers.STRING);

    public CarriageRuntimeEntity(EntityType<? extends CarriageRuntimeEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        setNoGravity(true);
        this.noCulling = true;
    }

    private String cachedTrainIdStr;
    private Optional<UUID> cachedTrainId = Optional.empty();
    private String cachedCarriageIdStr;
    private Optional<UUID> cachedCarriageId = Optional.empty();

    public void bindIds(UUID trainId, UUID carriageId) {
        String tStr = trainId == null ? "" : trainId.toString();
        String cStr = carriageId == null ? "" : carriageId.toString();
        this.entityData.set(DATA_TRAIN_ID, tStr);
        this.entityData.set(DATA_CARRIAGE_ID, cStr);
        this.cachedTrainIdStr = tStr;
        this.cachedTrainId = Optional.ofNullable(trainId);
        this.cachedCarriageIdStr = cStr;
        this.cachedCarriageId = Optional.ofNullable(carriageId);
    }

    public Optional<UUID> trainId() {
        String raw = this.entityData.get(DATA_TRAIN_ID);
        if (raw.equals(this.cachedTrainIdStr)) {
            return this.cachedTrainId;
        }
        this.cachedTrainIdStr = raw;
        this.cachedTrainId = parseUuid(raw);
        return this.cachedTrainId;
    }

    public Optional<UUID> carriageId() {
        String raw = this.entityData.get(DATA_CARRIAGE_ID);
        if (raw.equals(this.cachedCarriageIdStr)) {
            return this.cachedCarriageId;
        }
        this.cachedCarriageIdStr = raw;
        this.cachedCarriageId = parseUuid(raw);
        return this.cachedCarriageId;
    }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide && carriageId().isEmpty()) {
            discard();
        }
    }

    @Override
    public boolean isAlwaysTicking() {
        return true;
    }

    @Override
    public boolean shouldBeSaved() {
        return false; // ConsistSavedData is the sole persistence owner for Z2 consists
    }

    @Override
    public boolean isPickable() {
        return false; // All picking flows strictly through Z0 RayPickService (ConsistPickTarget)
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_TRAIN_ID, "");
        builder.define(DATA_CARRIAGE_ID, "");
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        if (tag.contains("TrainId")) this.entityData.set(DATA_TRAIN_ID, tag.getString("TrainId"));
        if (tag.contains("CarriageId")) this.entityData.set(DATA_CARRIAGE_ID, tag.getString("CarriageId"));
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putString("TrainId", this.entityData.get(DATA_TRAIN_ID));
        tag.putString("CarriageId", this.entityData.get(DATA_CARRIAGE_ID));
    }

    private static Optional<UUID> parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        try {
            return Optional.of(UUID.fromString(raw));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
