package willow.train.hexie.compat.aeronautics.simurail;

import com.crystaelix.simurail.api.bogey.BogeySubtype;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import com.crystaelix.simurail.content.bogey.PhysicsBogeyOptions;
import com.simibubi.create.compat.computercraft.AbstractComputerBehaviour;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.bogey.BogeyTuning;

/** Native SimuRail controller identity and physical attachment use distinct, persistent frames. */
public final class PhysicalHeadBogeyBlockEntity extends PhysicsBogeyBlockEntity
        implements Crh2aHeadBlocks.HeadController {
    private static final String HEAD_DATA = "HexieHeadBogeyData";
    private static final String HEAD_ENABLED = "HexieHeadBogeyEnabled";
    private static final String MANUAL_ENABLED = "HexieManualEnabled";

    private CompoundTag headData;
    private BogeyCellData syncedBogey;
    private Crh2aHeadBlocks.Crh2aHeadBlockEntity syncedHead;
    private long syncedSettingsRevision;
    private boolean headEnabled;
    private boolean manualEnabled = true;
    private boolean syncingHead;
    private boolean carriageView;

    public PhysicalHeadBogeyBlockEntity(BlockPos pos, BlockState state) {
        super(SimurailHeadRegistration.PHYSICAL_HEAD_BOGEY_ENTITY.get(), pos, state);
        headData = defaultHeadData(getFacing());
        options.type = new BogeySubtype(HeXieSimurailCompat.DT206.type());
        options.enabled = false;
        updateAttachment(false);
    }

    private static CompoundTag defaultHeadData(Direction facing) {
        CompoundTag tag = new CompoundTag();
        BogeyCellData def = BogeyCellData.defaultHeadBogey(NeoForgeLevelBlockSpace.toFace(facing));
        tag.putInt(BogeyTuning.KEY_FLOOR_HEIGHT, def.floorHeight());
        tag.putInt(BogeyTuning.KEY_LONGITUDINAL, def.longitudinal());
        tag.putBoolean(BogeyTuning.KEY_REVERSED, def.reversed());
        return tag;
    }

    private static int floorHeightFromTag(CompoundTag tag) {
        if (tag == null || !tag.contains(BogeyTuning.KEY_FLOOR_HEIGHT)) {
            return BogeyTuning.DEFAULT_HEIGHT;
        }
        int h = tag.getInt(BogeyTuning.KEY_FLOOR_HEIGHT);
        return BogeyTuning.validHeight(h) ? h : BogeyTuning.DEFAULT_HEIGHT;
    }

    private static int longitudinalFromTag(CompoundTag tag) {
        if (tag == null || !tag.contains(BogeyTuning.KEY_LONGITUDINAL)) {
            return 0;
        }
        int l = tag.getInt(BogeyTuning.KEY_LONGITUDINAL);
        return BogeyTuning.validLongitudinal(l) ? l : 0;
    }

    public BlockPos headRoot() {
        return getBlockPos().relative(getFacing());
    }

    public boolean headBogeyEnabled() {
        return headEnabled;
    }

    public Vector3dc attachmentCenter() {
        return new Vector3d(localCenter);
    }

    public Vec3 attachmentOffset() {
        return new Vec3(
                localCenter.x() - getBlockPos().getX() - 0.5,
                localCenter.y() - getBlockPos().getY() - 0.5,
                localCenter.z() - getBlockPos().getZ() - 0.5);
    }

    @Override
    public BlockEntity asBlockEntity() {
        return this;
    }

    public void markCarriageView() {
        carriageView = true;
        LOADED_BOGEYS.remove(this);
    }

    public boolean isCarriageView() {
        return carriageView;
    }

    public AbstractComputerBehaviour computerBehaviour() {
        return computerBehaviour;
    }

    private Crh2aHeadBlocks.Crh2aHeadBlockEntity head() {
        if (level == null) return null;
        Direction facing = getFacing();
        BlockPos root = getBlockPos().relative(facing);
        if (!level.isLoaded(root)) return null;
        BlockState state = level.getBlockState(root);
        return state.getBlock() instanceof PhysicalHeadBlock
                && state.getValue(Crh2aHeadBlocks.Crh2aHeadBlock.FACING) == facing
                && level.getBlockEntity(root) instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity head
                ? head : null;
    }

    @Override
    public void syncFromHead(Crh2aHeadBlocks.Crh2aHeadBlockEntity head) {
        if (syncingHead || carriageView || level == null || level.isClientSide
                || !head.getBlockPos().equals(headRoot())) {
            return;
        }
        // SimuRail also calls init on physics substeps. Head settings are copied on
        // publication, so an unchanged owner and revision require no NBT traversal.
        BogeyCellData bogey = head.bogey();
        boolean settingsChanged = head != syncedHead || syncedSettingsRevision != head.physicalBogeyRevision();
        if (!settingsChanged && syncedBogey == bogey && headEnabled == head.bogeyEnabled()) return;

        syncingHead = true;
        try {
            boolean restored = false;
            if (settingsChanged) {
                CompoundTag settings = head.physicalBogeyData();
                if (!settings.isEmpty()) {
                    restoreSettings(settings);
                    restored = true;
                }
            }
            CompoundTag data = head.bogeyData();
            boolean heightChanged = floorHeightFromTag(data) != floorHeightFromTag(headData);
            boolean changed = restored || headEnabled != head.bogeyEnabled() || !data.equals(headData);
            if (changed) {
                headData = data;
                headEnabled = head.bogeyEnabled();
                CompoundTag extra = options.type.extra().copy();
                for (String key : headData.getAllKeys()) {
                    if (!key.equals("BogeyStyle") && !key.equals("UpsideDown")) {
                        extra.put(key, headData.get(key).copy());
                    }
                }
                PhysicsBogeyOptions next = new PhysicsBogeyOptions().set(options);
                next.type = new BogeySubtype(options.type.type(), extra);
                next.enabled = manualEnabled && headEnabled;
                if (heightChanged) {
                    next.setAxleOffset((float) BogeyTuning.heightOffset(floorHeightFromTag(headData)));
                }
                applyOptions(next);
                updateAttachment(true);
                setChanged();
                sendData();
            }
            syncedHead = head;
            syncedBogey = bogey;
            pushSettings(head);
        } finally {
            syncingHead = false;
        }
    }

    private void applyOptions(PhysicsBogeyOptions next) {
        if (computerBehaviour == null) {
            options.set(next);
            bogeyData = null;
        } else {
            super.setOptions(next);
            options.enabled = next.enabled;
            options.setAxleOffset(next.getAxleOffset());
        }
    }

    private void updateAttachment(boolean rebuild) {
        if (localCenter == null || headData == null) return;
        Direction facing = getFacing();
        BlockPos mount = Crh2aHeadBlocks.bogeyMount(headRoot(), facing);
        boolean xAxis = facing.getAxis() == Direction.Axis.X;
        Point3 delta = BogeyTuning.longitudinalDisplacement(xAxis, longitudinalFromTag(headData));
        Vector3d next = new Vector3d(mount.getX() + 0.5 + delta.x(), mount.getY() + 0.5, mount.getZ() + 0.5 + delta.z());
        if (localCenter.equals(next, 1e-9)) return;
        ((Vector3d) localCenter).set(next);
        if (!rebuild || !initialized || carriageView || level == null) return;
        if (!level.isClientSide && Sable.HELPER.getContaining(this) instanceof ServerSubLevel subLevel) {
            removePivot(subLevel);
            if (localPivotOffset != null) localPivotOffset.zero();
            initialized = false;
            init();
        } else {
            resetPivotPose();
        }
    }

    @Override
    public void init() {
        if (carriageView) return;
        if (!syncingHead && level != null && !level.isClientSide) {
            Crh2aHeadBlocks.Crh2aHeadBlockEntity owner = head();
            if (owner != null) syncFromHead(owner);
        }
        super.init();
    }

    @Override
    public void tick() {
        if (carriageView) return;
        super.tick();
        if (level != null && !level.isClientSide && !syncingHead) {
            Crh2aHeadBlocks.Crh2aHeadBlockEntity owner = head();
            if (owner != null) pushSettings(owner);
        }
    }

    @Override
    public void setOptions(PhysicsBogeyOptions requested) {
        PhysicsBogeyOptions next = new PhysicsBogeyOptions().set(requested);
        Crh2aHeadBlocks.Crh2aHeadBlockEntity owner = ensureHeadSettings();
        if (computerBehaviour == null || !computerBehaviour.hasAttachedComputer()) {
            manualEnabled = next.enabled;
        }
        next.enabled = manualEnabled && headEnabled;
        applyOptions(next);
        if (owner != null) pushSettings(owner);
    }

    @Override
    public void setCustomName(Component name) {
        Crh2aHeadBlocks.Crh2aHeadBlockEntity owner = ensureHeadSettings();
        super.setCustomName(name);
        if (owner != null) pushSettings(owner);
    }

    @Override
    public void setChanged() {
        if (syncedHead != null && !syncingHead
                && options.enabled != (manualEnabled && headEnabled)) {
            manualEnabled = options.enabled;
            options.enabled = manualEnabled && headEnabled;
        }
        super.setChanged();
        if (syncedHead != null && !syncingHead && !carriageView && level != null && !level.isClientSide) {
            Crh2aHeadBlocks.Crh2aHeadBlockEntity owner = head();
            if (owner != null) pushSettings(owner);
        }
    }

    @Override
    public boolean readFromClipboard(HolderLookup.Provider registries, CompoundTag data, Player player,
                                     Direction side, boolean simulate) {
        if (!simulate) ensureHeadSettings();
        boolean requestedEnable = data.contains("options")
                ? new PhysicsBogeyOptions().read(data.getCompound("options")).enabled
                : manualEnabled;
        boolean accepted = super.readFromClipboard(registries, data, player, side, simulate);
        if (accepted && !simulate) {
            manualEnabled = requestedEnable;
            options.enabled = manualEnabled && headEnabled;
            Crh2aHeadBlocks.Crh2aHeadBlockEntity owner = head();
            if (owner != null) pushSettings(owner);
        }
        return accepted;
    }

    @Override
    public void setBlockState(BlockState state) {
        super.setBlockState(state);
        updateAttachment(true);
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        if (carriageView) LOADED_BOGEYS.remove(this);
    }

    @Override
    public CompoundTag safeSettings() {
        CompoundTag data = new CompoundTag();
        data.put("options", options.write());
        data.putBoolean(MANUAL_ENABLED, manualEnabled);
        if (customName != null && level != null) {
            data.putString("custom_name", Component.Serializer.toJson(customName, level.registryAccess()));
        }
        return data;
    }

    private void restoreSettings(CompoundTag data) {
        if (data.contains("options")) options.read(data.getCompound("options"));
        manualEnabled = data.contains(MANUAL_ENABLED) ? data.getBoolean(MANUAL_ENABLED) : options.enabled;
        if (level != null) {
            customName = data.contains("custom_name")
                    ? Component.Serializer.fromJson(data.getString("custom_name"), level.registryAccess())
                    : null;
        }
        bogeyData = null;
    }

    private void pushSettings(Crh2aHeadBlocks.Crh2aHeadBlockEntity owner) {
        if (owner != syncedHead || carriageView || level == null || level.isClientSide) return;
        owner.updatePhysicalBogeyData(safeSettings());
        syncedSettingsRevision = owner.physicalBogeyRevision();
    }

    private Crh2aHeadBlocks.Crh2aHeadBlockEntity ensureHeadSettings() {
        Crh2aHeadBlocks.Crh2aHeadBlockEntity owner = head();
        if (owner != null && owner != syncedHead && !syncingHead) {
            syncFromHead(owner);
        }
        return owner;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        writeHeadData(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        writeHeadData(tag);
    }

    private void writeHeadData(CompoundTag tag) {
        tag.put(HEAD_DATA, headData.copy());
        tag.putBoolean(HEAD_ENABLED, headEnabled);
        tag.putBoolean(MANUAL_ENABLED, manualEnabled);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        syncedHead = null;
        syncedBogey = null;
        super.read(tag, registries, clientPacket);
        headData = tag.contains(HEAD_DATA) ? tag.getCompound(HEAD_DATA).copy() : defaultHeadData(getFacing());
        headEnabled = tag.getBoolean(HEAD_ENABLED);
        manualEnabled = tag.contains(MANUAL_ENABLED) ? tag.getBoolean(MANUAL_ENABLED) : options.enabled;
        updateAttachment(initialized && !clientPacket);
    }
}
