package willow.train.hexie.mc.neoforge1211.running;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.mc.neoforge1211.base.LargeBlockEntityUpdates;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;

/**
 * Sole MC 1.21.1 {@code hexie:coupler} BlockEntity matching original {@code CouplerBlockEntityBase}:
 * persists the reversible adapter stack ({@code HexieCouplerAdapter}), rescue knuckle animation state
 * ({@code HexieRescueKnuckle*}), and 25G DC600V end-face markings ({@code EndFaceMarkings}) via
 * {@link BlockEntityPayloadCodec}, while advancing client cover &amp; rescue animations lazily on demand.
 */
public class UniversalCouplerBlockEntity extends BlockEntity {
    @FunctionalInterface
    public interface EntityFactory {
        UniversalCouplerBlockEntity create(BlockPos pos, BlockState state);
    }

    private static volatile EntityFactory entityFactory = UniversalCouplerBlockEntity::new;
    private static volatile boolean physicalCouplersActive;

    public static void setEntityFactory(EntityFactory factory, boolean physicalActive) {
        entityFactory = factory != null ? factory : UniversalCouplerBlockEntity::new;
        physicalCouplersActive = physicalActive;
    }

    public static boolean hasPhysicalCouplers() {
        return physicalCouplersActive;
    }

    public static UniversalCouplerBlockEntity create(BlockPos pos, BlockState state) {
        return entityFactory.create(pos, state);
    }

    /** Implemented by coupler and end-face blocks sharing {@code hexie:coupler} BlockEntityType. */
    public interface CouplerModelSource {
        String defaultCouplerModelId();

        default boolean allowsCouplerAdapters() {
            return true;
        }
    }

    private String couplerModelId = CouplerAdapterRules.KNUCKLE_MODEL;
    private @Nullable CouplerCellData.AdapterRecord adapter;
    private @Nullable CouplerCellData.RescueKnuckleState rescueKnuckle;
    private CompoundTag endFaceMarkings = new CompoundTag();

    private float previousCoverProgress;
    private float coverProgress;
    private float previousRescueProgress = 1.0f;
    private float rescueProgress = 1.0f;
    private boolean rescueAnimationInitialized;
    private boolean rescueTargetOpen = true;
    private @Nullable CouplerCellData.AdapterRecord rescueAnimationAdapter;
    private String rescueAnimationBaseModel = "";
    private long lastClientAnimTick = Long.MIN_VALUE;

    public UniversalCouplerBlockEntity(BlockPos pos, BlockState state) {
        this(NeoForgeRunningRegistries.UNIVERSAL_COUPLER_BE.get(), pos, state);
    }

    protected UniversalCouplerBlockEntity(
            net.minecraft.world.level.block.entity.BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        String resolved = resolveModelFromState(state);
        if (!resolved.isEmpty()) {
            this.couplerModelId = resolved;
        }
        this.coverProgress = this.previousCoverProgress = coverOpen(state) ? 1.0f : 0.0f;
    }

    /** Optional physical uncoupling toggle implemented by SimuRail's {@code PhysicalCouplerBlockEntity}. */
    public boolean uncouplePhysical() {
        return false;
    }

    /** Optional redstone neighbor-change hook implemented by SimuRail's {@code PhysicalCouplerBlockEntity}. */
    public void onNeighborSignalChanged() {}

    /** Lazily advances client-side cover &amp; rescue animations using gameTime so world couplers need no client ticker. */
    private void syncClientAnimation() {
        if (level == null || !level.isClientSide) {
            return;
        }
        long nowTick = level.getGameTime();
        float coverTarget = coverOpen(getBlockState()) ? 1.0f : 0.0f;
        float rescueTarget = rescueTargetOpen ? 1.0f : 0.0f;
        if (lastClientAnimTick == Long.MIN_VALUE) {
            lastClientAnimTick = nowTick;
            if (coverProgress != coverTarget || rescueProgress != rescueTarget) {
                previousCoverProgress = coverProgress;
                coverProgress = Mth.approach(coverProgress, coverTarget, 0.1f);
                previousRescueProgress = rescueProgress;
                rescueProgress = Mth.approach(rescueProgress, rescueTarget, 0.1f);
            }
            return;
        }
        long elapsed = nowTick - lastClientAnimTick;
        if (elapsed <= 0L) {
            if (elapsed < 0L) {
                lastClientAnimTick = nowTick;
            }
            return;
        }
        if (previousCoverProgress == coverTarget && coverProgress == coverTarget
                && previousRescueProgress == rescueTarget && rescueProgress == rescueTarget) {
            lastClientAnimTick = nowTick;
            return;
        }
        int steps = (int) Math.min(elapsed, 20L);
        for (int i = 0; i < steps; i++) {
            previousCoverProgress = coverProgress;
            coverProgress = Mth.approach(coverProgress, coverTarget, 0.1f);
            previousRescueProgress = rescueProgress;
            rescueProgress = Mth.approach(rescueProgress, rescueTarget, 0.1f);
            if (previousCoverProgress == coverTarget && coverProgress == coverTarget
                    && previousRescueProgress == rescueTarget && rescueProgress == rescueTarget) {
                break;
            }
        }
        lastClientAnimTick = nowTick;
    }

    private static boolean coverOpen(@Nullable BlockState state) {
        return state != null
                && state.hasProperty(BlockStateProperties.OPEN)
                && state.getValue(BlockStateProperties.OPEN);
    }

    /** Shared world/vehicle display animation; the persisted OPEN block state is authoritative. */
    public void tickCoverAnimation() {
        updateMountedKnuckle();
        previousCoverProgress = coverProgress;
        coverProgress = Mth.approach(coverProgress, coverOpen(getBlockState()) ? 1.0f : 0.0f, 0.1f);
        previousRescueProgress = rescueProgress;
        rescueProgress = Mth.approach(rescueProgress, rescueTargetOpen ? 1.0f : 0.0f, 0.1f);
        if (level != null && level.isClientSide) {
            lastClientAnimTick = level.getGameTime();
        }
    }

    public float coverProgress() {
        return coverProgress(1.0f);
    }

    public float coverProgress(float partialTick) {
        syncClientAnimation();
        return Mth.lerp(partialTick, previousCoverProgress, coverProgress);
    }

    public void setCoverProgress(float progress) {
        float clamped = Mth.clamp(progress, 0.0f, 1.0f);
        this.previousCoverProgress = clamped;
        this.coverProgress = clamped;
    }

    public void restoreAnimation(@Nullable BlockEntity previous) {
        if (previous instanceof UniversalCouplerBlockEntity source) {
            previousCoverProgress = source.previousCoverProgress;
            coverProgress = source.coverProgress;
            previousRescueProgress = source.previousRescueProgress;
            rescueProgress = source.rescueProgress;
            rescueAnimationInitialized = true;
        }
    }

    public String couplerModelId() {
        return resolveHostModelId();
    }

    public String resolveHostModelId() {
        String fromState = resolveModelFromState(getBlockState());
        return !fromState.isEmpty() ? fromState : CouplerAdapterRules.canonicalizeModelId(couplerModelId);
    }

    public String effectiveCouplerModelId() {
        String base = resolveHostModelId();
        if (adapter == null) {
            return base;
        }
        String converted = adapter.otherModel(base);
        return converted != null ? converted : base;
    }

    public void setCouplerModelId(String id) {
        String canonical = CouplerAdapterRules.canonicalizeModelId(id);
        if (!canonical.isEmpty() && !canonical.equals(this.couplerModelId)) {
            this.couplerModelId = canonical;
            sync();
        }
    }

    public @Nullable CouplerCellData.AdapterRecord adapter() {
        return adapter;
    }

    public @Nullable CouplerCellData.RescueKnuckleState rescueKnuckleState() {
        return rescueKnuckle;
    }

    public String adapterItemId() {
        return adapter == null ? "" : adapter.outer().itemId();
    }

    public void setAdapterItemId(String adapterItemId) {
        if (adapterItemId == null || adapterItemId.isBlank()) {
            this.adapter = null;
            this.rescueKnuckle = null;
            readRescueAnimationTarget();
            sync();
            return;
        }
        if (CouplerAdapterRules.isRescueCouplerAdapter(adapterItemId)) {
            if (!install(RescueCouplerItem.DEFAULT_ADAPTER)) {
                BlockState state = getBlockState();
                String hostModel = resolveHostModelId();
                boolean allowed = state != null && state.getBlock() instanceof CouplerModelSource src
                        && src.allowsCouplerAdapters()
                        && !CouplerAdapterRules.isDirectOnlyModel(hostModel)
                        && RescueCouplerItem.DEFAULT_ADAPTER.otherModel(hostModel) != null;
                if (allowed) {
                    this.adapter = RescueCouplerItem.DEFAULT_ADAPTER;
                    syncRescueKnuckleState(hostModel, false);
                    readRescueAnimationTarget();
                    updateMountedKnuckle();
                    sync();
                }
            }
        }
    }

    /** Physical coupling state drives the same persisted knuckle state as carriage runtime. */
    public void updatePhysicalCouplingAnimation(boolean coupled) {
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof AdapterMountableCoupler hook)) {
            return;
        }
        if (adapter == null && isStandaloneJanneyKnuckle(hook, state)
                && state.hasProperty(BlockStateProperties.OPEN)
                && state.getValue(BlockStateProperties.OPEN) == coupled) {
            level.setBlock(worldPosition, state.setValue(BlockStateProperties.OPEN, !coupled), Block.UPDATE_ALL);
        }
        syncRescueKnuckleState(hook.couplerModelId(state), coupled);
        readRescueAnimationTarget();
        sync();
    }

    public boolean hasRescueCoupler() {
        return isRescueInstalled(adapter);
    }

    public boolean rescueKnuckleOpen() {
        return rescueTargetOpen;
    }

    public float rescueKnuckleProgress(float partialTick) {
        syncClientAnimation();
        return Mth.lerp(partialTick, previousRescueProgress, rescueProgress);
    }

    public float rescueKnuckleProgress(int layerIndex, float partialTick) {
        return isRescueExposed(rescueAnimationAdapter, rescueAnimationBaseModel, layerIndex)
                ? rescueKnuckleProgress(partialTick)
                : 0.0f;
    }

    /** Supplies the carriage pose target when block-change packets do not carry BlockEntity NBT. */
    public void updateRescueAnimationTarget(
            @Nullable CouplerCellData.AdapterRecord mounted, String baseModel, boolean coupled) {
        rescueAnimationAdapter = mounted;
        rescueAnimationBaseModel = CouplerAdapterRules.canonicalizeModelId(baseModel);
        rescueTargetOpen = isRescueExposed(mounted, rescueAnimationBaseModel) && !coupled;
        rescueAnimationInitialized = true;
    }

    public boolean install(@Nullable CouplerCellData.AdapterRecord value) {
        BlockState state = getBlockState();
        if (value == null || !(state.getBlock() instanceof AdapterMountableCoupler coupler)
                || !coupler.allowsAdapters(state)) {
            return false;
        }
        String baseModel = CouplerAdapterRules.canonicalizeModelId(coupler.couplerModelId(state));
        if (baseModel.isEmpty() || CouplerAdapterRules.isDirectOnlyModel(baseModel)) {
            return false;
        }
        String exposedModel = adapter == null ? baseModel : adapter.otherModel(baseModel);
        if (exposedModel == null || value.otherModel(exposedModel) == null) {
            return false;
        }
        adapter = CouplerCellData.AdapterRecord.append(baseModel, adapter, value);
        syncRescueKnuckleState(baseModel, false);
        readRescueAnimationTarget();
        updateMountedKnuckle();
        sync();
        return true;
    }

    public @Nullable CouplerCellData.AdapterRecord removeOuter() {
        BlockState state = getBlockState();
        if (adapter == null || !(state.getBlock() instanceof AdapterMountableCoupler hook)) {
            return null;
        }
        String baseModel = CouplerAdapterRules.canonicalizeModelId(hook.couplerModelId(state));
        CouplerCellData.AdapterRecord removed = adapter.outer();
        adapter = adapter.withoutOuter(baseModel);
        syncRescueKnuckleState(baseModel, false);
        readRescueAnimationTarget();
        updateMountedKnuckle();
        if (adapter == null && realServerBlock()
                && isStandaloneJanneyKnuckle(hook, state)
                && state.hasProperty(BlockStateProperties.OPEN)) {
            level.setBlock(worldPosition, state.setValue(BlockStateProperties.OPEN, true), Block.UPDATE_ALL);
        }
        sync();
        return removed;
    }

    public CompoundTag endFaceMarkings() {
        return endFaceMarkings.copy();
    }

    public void setEndFaceMarkings(@Nullable CompoundTag tag) {
        this.endFaceMarkings = tag == null ? new CompoundTag() : tag.copy();
        sync();
    }

    /** Produces the pure-Java {@link CouplerCellData} snapshot matching this BlockEntity's persisted state. */
    public CouplerCellData toCellData() {
        Optional<CouplerCellData.EndFace25gMarkingsData> markings = endFaceMarkings.isEmpty()
                ? Optional.empty()
                : Optional.of(BlockEntityPayloadCodec.readEndFace25g(endFaceMarkings));
        return new CouplerCellData(Optional.ofNullable(adapter), Optional.ofNullable(rescueKnuckle), markings);
    }

    private void syncRescueKnuckleState(String baseModel, boolean coupled) {
        if (!isRescueInstalled(adapter)) {
            rescueKnuckle = null;
            return;
        }
        boolean exposed = isRescueExposed(adapter, baseModel);
        long now = level == null ? 0L : level.getGameTime();
        CouplerCellData.RescueKnuckleState current = rescueKnuckle != null
                ? rescueKnuckle
                : CouplerCellData.RescueKnuckleState.DEFAULT;
        rescueKnuckle = current.sync(exposed, coupled, now);
    }

    private void readRescueAnimationTarget() {
        rescueAnimationAdapter = adapter;
        rescueAnimationBaseModel = resolveHostModelId();
        rescueTargetOpen = rescueKnuckle == null || rescueKnuckle.open();
        if (!rescueAnimationInitialized) {
            rescueProgress = previousRescueProgress = rescueTargetOpen ? 1.0f : 0.0f;
            rescueAnimationInitialized = true;
        }
    }

    private void updateMountedKnuckle() {
        BlockState state = getBlockState();
        if (!realServerBlock() || !(state.getBlock() instanceof AdapterMountableCoupler hook)
                || !isStandaloneJanneyKnuckle(hook, state)
                || !state.hasProperty(BlockStateProperties.OPEN)) {
            return;
        }
        if (adapter != null && state.getValue(BlockStateProperties.OPEN)) {
            level.setBlock(worldPosition, state.setValue(BlockStateProperties.OPEN, false), Block.UPDATE_ALL);
        }
    }

    private boolean realServerBlock() {
        return level != null && !level.isClientSide && level.getBlockEntity(worldPosition) == this;
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static boolean isStandaloneJanneyKnuckle(AdapterMountableCoupler hook, BlockState state) {
        return CouplerAdapterRules.shouldCloseJanneyKnuckleOnMount(
                hook.couplerModelId(state), hook.hasCoverToggle(), hook.hasMovableKnuckle());
    }

    private static String resolveModelFromState(@Nullable BlockState state) {
        if (state == null) {
            return "";
        }
        if (state.getBlock() instanceof AdapterMountableCoupler mountable) {
            return CouplerAdapterRules.canonicalizeModelId(mountable.couplerModelId(state));
        }
        if (state.getBlock() instanceof CouplerModelSource src) {
            return CouplerAdapterRules.canonicalizeModelId(src.defaultCouplerModelId());
        }
        return "";
    }

    public static boolean isRescueInstalled(@Nullable CouplerCellData.AdapterRecord adapter) {
        if (adapter == null) {
            return false;
        }
        for (CouplerCellData.AdapterRecord layer : adapter.items()) {
            if (CouplerAdapterRules.isRescueCouplerAdapter(layer.itemId())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isRescueExposed(
            @Nullable CouplerCellData.AdapterRecord adapter, String baseModel, int layerIndex) {
        if (adapter == null) {
            return false;
        }
        List<CouplerCellData.AdapterRecord> items = adapter.items();
        if (layerIndex != items.size() - 1) {
            return false;
        }
        String model = CouplerAdapterRules.canonicalizeModelId(baseModel);
        for (int i = 0; i < items.size(); i++) {
            CouplerCellData.AdapterRecord layer = items.get(i);
            if (i == layerIndex) {
                return CouplerAdapterRules.isRescueCouplerAdapter(layer.itemId())
                        && model.equals(layer.firstModel())
                        && CouplerAdapterRules.KNUCKLE_MODEL.equals(layer.secondModel());
            }
            model = layer.otherModel(model);
            if (model == null) {
                return false;
            }
        }
        return false;
    }

    public static boolean isRescueExposed(@Nullable CouplerCellData.AdapterRecord adapter, String baseModel) {
        return adapter != null && isRescueExposed(adapter, baseModel, adapter.items().size() - 1);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        CouplerCellData payload = new CouplerCellData(
                Optional.ofNullable(adapter),
                Optional.ofNullable(rescueKnuckle),
                Optional.empty());
        BlockEntityPayloadCodec.writeCoupler(tag, payload);
        if (!endFaceMarkings.isEmpty()) {
            tag.put(BlockEntityPayloadCodec.KEY_END_FACE_MARKINGS, endFaceMarkings.copy());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("CouplerModelId", Tag.TAG_STRING)) {
            String loadedModel = CouplerAdapterRules.canonicalizeModelId(tag.getString("CouplerModelId"));
            if (!loadedModel.isEmpty()) {
                couplerModelId = loadedModel;
            }
        }
        CouplerCellData decoded = BlockEntityPayloadCodec.readCoupler(tag);
        CouplerCellData.AdapterRecord loaded = decoded.adapter().orElse(null);
        BlockState state = getBlockState();
        if (loaded != null && state != null && state.getBlock() instanceof AdapterMountableCoupler coupler) {
            String hostModel = CouplerAdapterRules.canonicalizeModelId(coupler.couplerModelId(state));
            adapter = coupler.allowsAdapters(state) && loaded.otherModel(hostModel) != null ? loaded : null;
        } else if (loaded != null && state != null && state.getBlock() instanceof CouplerModelSource src) {
            String hostModel = CouplerAdapterRules.canonicalizeModelId(src.defaultCouplerModelId());
            adapter = src.allowsCouplerAdapters() && loaded.otherModel(hostModel) != null ? loaded : null;
        } else {
            adapter = null;
        }
        rescueKnuckle = decoded.rescueKnuckle().orElse(null);
        endFaceMarkings = tag.contains(BlockEntityPayloadCodec.KEY_END_FACE_MARKINGS, Tag.TAG_COMPOUND)
                ? tag.getCompound(BlockEntityPayloadCodec.KEY_END_FACE_MARKINGS).copy()
                : new CompoundTag();
        readRescueAnimationTarget();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return LargeBlockEntityUpdates.publish(this, saveWithoutMetadata(registries));
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        if (!LargeBlockEntityUpdates.requestIfDeferred(this, tag)) super.handleUpdateTag(tag, registries);
    }

    @Override
    public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet,
                             HolderLookup.Provider registries) {
        if (!packet.getTag().isEmpty()) handleUpdateTag(packet.getTag(), registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
