package willow.train.hexie.mc.forge1201.running;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * MC 1.20.1 Forge BlockEntity persisting coupler type ID, mounted adapter ID, cover open progress,
 * and end-face markings.
 */
public final class UniversalCouplerBlockEntity extends BlockEntity {
    private String couplerModelId = "hexie:janney_coupler";
    private String adapterItemId = "";
    private float coverProgress = 0.0f;
    private CompoundTag endFaceMarkings = new CompoundTag();

    public UniversalCouplerBlockEntity(BlockPos pos, BlockState state) {
        super(ForgeRunningRegistries.UNIVERSAL_COUPLER_BE.get(), pos, state);
    }

    public String couplerModelId() { return couplerModelId; }
    public String adapterItemId() { return adapterItemId; }
    public float coverProgress() { return coverProgress; }
    public CompoundTag endFaceMarkings() { return endFaceMarkings.copy(); }

    public void setCouplerModelId(String id) {
        if (id != null && !id.isBlank()) {
            this.couplerModelId = id;
            sync();
        }
    }

    public void setAdapterItemId(String adapterItemId) {
        this.adapterItemId = adapterItemId == null ? "" : adapterItemId;
        sync();
    }

    public void setCoverProgress(float progress) {
        this.coverProgress = Math.max(0.0f, Math.min(1.0f, progress));
    }

    public void setEndFaceMarkings(CompoundTag tag) {
        this.endFaceMarkings = tag == null ? new CompoundTag() : tag.copy();
        sync();
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString("CouplerModelId", couplerModelId);
        if (!adapterItemId.isEmpty()) tag.putString("AdapterItemId", adapterItemId);
        if (!endFaceMarkings.isEmpty()) tag.put("EndFaceMarkings", endFaceMarkings.copy());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("CouplerModelId")) couplerModelId = tag.getString("CouplerModelId");
        adapterItemId = tag.getString("AdapterItemId");
        endFaceMarkings = tag.contains("EndFaceMarkings", CompoundTag.TAG_COMPOUND)
                ? tag.getCompound("EndFaceMarkings").copy() : new CompoundTag();
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
