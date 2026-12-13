package willow.train.hexie.compat.createmigrate;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/** A chunk copy is never a source of train ownership. The original is held in RailwaySavedData. */
public final class LegacyAssembledCarriageEntity extends Entity {
    private CompoundTag capturedTag;
    private UUID legacyTrainId;
    private int waitTicks;

    public LegacyAssembledCarriageEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        // No synched data needed; entity discards immediately after migration.
    }

    @Override
    public void tick() {
        if (!(level() instanceof ServerLevel level) || legacyTrainId == null || waitTicks++ % 100 != 0) return;
        var state = LegacyMigrationSavedData.getOrCreate(level.getServer());
        if (state.isCreateTrainMigrated(legacyTrainId)
                && !LegacyCreateTrainMigrator.pending(level.getServer(), legacyTrainId)) {
            state.markEntityMigrated(getUUID());
            discard();
        }
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag compound) {
        this.capturedTag = compound.copy();
        if (compound.hasUUID("TrainId")) {
            this.legacyTrainId = compound.getUUID("TrainId");
        } else if (compound.hasUUID("Train")) {
            this.legacyTrainId = compound.getUUID("Train");
        } else if (compound.contains("Contraption", Tag.TAG_COMPOUND)) {
            CompoundTag c = compound.getCompound("Contraption");
            if (c.hasUUID("TrainId")) {
                this.legacyTrainId = c.getUUID("TrainId");
            } else if (c.hasUUID("Train")) {
                this.legacyTrainId = c.getUUID("Train");
            }
        }
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag compound) {
        // Unclaimed or pending chunk copies must survive a save and reload.
        if (capturedTag != null) {
            for (String key : capturedTag.getAllKeys()) {
                if (!compound.contains(key)) {
                    compound.put(key, capturedTag.get(key).copy());
                }
            }
        }
    }

    @Override
    public boolean shouldBeSaved() {
        return !isRemoved() && capturedTag != null;
    }
}
