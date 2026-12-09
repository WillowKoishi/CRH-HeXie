package willow.train.hexie.compat.createmigrate;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * Temporary collector entity registered exclusively by {@code hexie_create_migrate} under the
 * legacy entity ID {@code hexie:create_assembled_carriage}.
 *
 * <p>Prevents Minecraft from silently discarding chunk-saved legacy Create carriage entities on
 * load, captures their raw NBT ({@code HexieStructure}, {@code WorkingState}, {@code Contraption},
 * {@code HexieStickers}, {@code TrainId}), hands off unmigrated structures to
 * {@link LegacyCreateTrainMigrator}, and immediately discards itself.</p>
 */
public final class LegacyAssembledCarriageEntity extends Entity {
    private CompoundTag capturedTag;
    private UUID legacyTrainId;
    private int waitTicks;

    public LegacyAssembledCarriageEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    public CompoundTag capturedTag() {
        return capturedTag;
    }

    public UUID legacyTrainId() {
        return legacyTrainId;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        // No synched data needed; entity discards immediately after migration.
    }

    @Override
    public void tick() {
        if (level().isClientSide) {
            return;
        }
        // Wait until the server's initial post-TrackGraph migration pass has executed so trains
        // already converted from Create.RAILWAYS / hexie_carriage_snapshots.dat are recognized.
        if (!HexieCreateMigrateMod.initialPassCompleted() && waitTicks < 40) {
            waitTicks++;
            return;
        }
        if (level() instanceof ServerLevel serverLevel) {
            LegacyCreateTrainMigrator.handleLegacyEntity(serverLevel, this);
        }
        discard();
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
        // Only preserve captured tag if unloaded before migration completed.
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
        return !isRemoved() && capturedTag != null && !HexieCreateMigrateMod.initialPassCompleted();
    }
}
