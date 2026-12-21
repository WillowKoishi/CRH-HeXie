package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllMountedStorageTypes;
import com.simibubi.create.api.behaviour.interaction.ConductorBlockInteractionBehavior;
import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorageType;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorageType;
import com.simibubi.create.content.contraptions.actors.contraptionControls.ContraptionControlsMovement;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlock;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.contraptions.behaviour.DoorMovingInteraction;
import com.simibubi.create.content.contraptions.behaviour.FenceGateMovingInteraction;
import com.simibubi.create.content.contraptions.behaviour.LeverMovingInteraction;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.behaviour.TrapdoorMovingInteraction;
import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import com.simibubi.create.content.decoration.slidingDoor.SlidingDoorBlock;
import com.simibubi.create.content.fluids.tank.FluidTankMovementBehavior;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.logistics.depot.MountedDepotInteractionBehaviour;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import org.apache.commons.lang3.tuple.MutablePair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.compat.create.cee.CeeCompat;
import willow.train.hexie.compat.create.cee.PantographMounting;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.compat.CopycatPanels;
import willow.train.hexie.mc.neoforge1211.consist.CarriageLocalLevel;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeCarriageInteractionAdapter;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * Create carriage for railway equipment, passenger interactions and cargo. Work machines keep
 * their model and their original cell data, without running their contraption behaviours.
 *
 * <p>All HeXie carbody, panel, window, glass, decal, signage, bogey, and coupler blocks are strictly
 * excluded so Create never duplicates V3 geometry or interferes with HeXie's own block rendering.</p>
 */
public final class ShadowCarriageContraption extends CarriageContraption {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Create-Shadow");
    private static final String DISABLED = "Disabled";
    private long sourceSpaceRevision = Long.MIN_VALUE;
    private int lastSyncedCargoVersion = Integer.MIN_VALUE;
    private final Set<BlockPos> changedBlocks = new LinkedHashSet<>();
    private boolean menuDirty;
    private final Map<BlockPos, BlockStateData> mountedStorageCells = new HashMap<>();

    public ShadowCarriageContraption() {
        super(Direction.NORTH);
    }

    public ShadowCarriageContraption(Direction assemblyDirection) {
        super(assemblyDirection == null ? Direction.NORTH : assemblyDirection);
    }

    /** Capture, revision hashing and client picking share the same rules. Visual-only blocks have no actor. */
    private record Projection(BlockState state, boolean actor, MovingInteractionBehaviour interaction, boolean cargo) {
        static Projection of(BlockState state, BlockId id) {
            if (state == null || state.isAir() || id == null || id.isHexie()) return null;
            Block block = state.getBlock();
            MovementBehaviour movement = MovementBehaviour.REGISTRY.get(block);
            MovingInteractionBehaviour interaction = MovingInteractionBehaviour.REGISTRY.get(block);
            if (interaction == null && movement != null && PantographMounting.isCee(id)) {
                interaction = CeeCompat.pantographInteraction();
            }
            boolean equipment = AllBlocks.TRAIN_CONTROLS.has(state) || AllBlocks.CONTRAPTION_CONTROLS.has(state)
                    || block instanceof SeatBlock || block instanceof SlidingDoorBlock
                    || block instanceof BlazeBurnerBlock || block instanceof PortableStorageInterfaceBlock
                    || movement instanceof FluidTankMovementBehavior
                    || interaction instanceof ConductorBlockInteractionBehavior
                    || PantographMounting.isPaw(id) || NavigatorDisplay.isDisplay(id)
                    || (movement != null && (RailwaysCompat.isTrainEquipment(movement)
                            || CeeCompat.isMovingEquipment(state)));

            // Explicit mounted storage is cargo. The generic fallback also matches machine inventories.
            var items = MountedItemStorageType.REGISTRY.get(block);
            boolean cargo = (items != null && items != AllMountedStorageTypes.FALLBACK.get())
                    || MountedFluidStorageType.REGISTRY.get(block) != null;
            if (!equipment && movement != null) {
                // Dispensers and droppers can carry cargo without firing as the train moves.
                cargo = items == AllMountedStorageTypes.DISPENSER.get();
                interaction = null;
            } else if (!equipment && !(interaction instanceof DoorMovingInteraction
                    || interaction instanceof TrapdoorMovingInteraction || interaction instanceof FenceGateMovingInteraction
                    || interaction instanceof LeverMovingInteraction || interaction instanceof MountedDepotInteractionBehaviour)) {
                interaction = null;
            }
            // Passive copycat cladding stores a material in a block entity, but the
            // carriage renderer already restores that material and its neighbours.
            // Only mirror blocks with a second job in Create (actors, cargo, etc.).
            boolean needsEntity = state.hasBlockEntity() && !CopycatPanels.isCladding(id);
            if (!equipment && !cargo && interaction == null && !needsEntity
                    && !RenderRules.isCreateDynamicRenderedBlock(state) && !AllBlocks.STEAM_WHISTLE_EXTENSION.has(state)
                    && !CeeCompat.isCeeManagedBlock(state)) return null;
            return new Projection(state, equipment && movement != null, interaction, cargo);
        }
    }

    /** One lookup per distinct state in a pass. Inventory contents do not change a block's roles. */
    private static final class Palette {
        private final Map<BlockStateData, Optional<Projection>> entries = new HashMap<>();

        Projection get(BlockStateData data) {
            if (data == null || data.isAir() || data.blockId().isHexie()) return null;
            return entries.computeIfAbsent(data.withoutPayload(), key -> Optional.ofNullable(
                    Projection.of(BlockStateCodec.resolve(key), key.blockId()))).orElse(null);
        }
    }

    public static boolean isCreateManagedBlock(BlockState state, BlockId blockId) {
        return Projection.of(state, blockId) != null;
    }

    /** Inspecting a vanilla block in a carriage should not initialize Create's
     * entire contraption hierarchy on the first render frame. */
    public static final class RenderRules {
        private RenderRules() {}

        /**
         * Client-side mutually-exclusive dynamic-render classifier registered into
         * {@code NeoForgeModelMeshCompiler.setExternalDynamicBlockFilter}.
         *
         * <p>Because {@code MixinShadowContraptionVisual} and {@code MixinShadowContraptionRenderer} suppress
         * Create's static {@code setupStructure} / {@code chunkBufferLayers} mesh pass for
         * {@link ShadowCarriageEntity}, ALL Create blocks with a static {@code RenderShape.MODEL} base
         * (PSI/PFI base, Blaze Burner cage, Drill/Saw/Harvester/Deployer casings, CEE Pantograph base,
         * seats, tanks, vaults, displays) MUST stay in V3's static carbody mesh so they never disappear!
         * Meanwhile {@link #transformStaticCarbodyState} sets {@code SlidingDoorBlock.VISIBLE = false} so
         * Create's {@code SlidingDoorMovementBehaviour} renders only the moving door leaves, and Create's
         * block entity renderers supply stationary parts for machines without an actor.</p>
         */
        public static boolean isCreateDynamicRenderedBlock(BlockState state) {
            if (state == null || state.isAir()) {
                return false;
            }
            return state.getRenderShape() == net.minecraft.world.level.block.RenderShape.ENTITYBLOCK_ANIMATED;
        }

        /**
         * State transform registered into {@code NeoForgeModelMeshCompiler.setExternalBlockStateTransform}
         * matching Create's {@code SlidingDoorBlock.VISIBLE = false} capture rule so sliding door leaves
         * are rendered exclusively by Create's {@code SlidingDoorMovementBehaviour} without ghosting.
         */
        public static BlockState transformStaticCarbodyState(BlockState state) {
            if (state != null && state.hasProperty(SlidingDoorBlock.VISIBLE)) {
                return state.setValue(SlidingDoorBlock.VISIBLE, false);
            }
            return state;
        }

        public static boolean isActorDoor(BlockStateData data) {
            BlockState state = BlockStateCodec.resolveOrAir(data);
            return state != null && state.getBlock() instanceof SlidingDoorBlock
                    && state.hasProperty(SlidingDoorBlock.VISIBLE) && state.hasProperty(SlidingDoorBlock.OPEN)
                    && MovementBehaviour.REGISTRY.get(state.getBlock()) != null;
        }

        /** Client-side empty-hand interactive check for non-HeXie Create blocks inside moving carriages. */
        public static boolean isCreateInteractiveBlockData(BlockStateData data) {
            if (data == null || data.isAir() || data.blockId().isHexie()) {
                return false;
            }
            BlockState state = BlockStateCodec.resolveOrAir(data);
            Projection projection = Projection.of(state, data.blockId());
            return projection != null && (projection.interaction() != null || projection.cargo()
                    || state.getBlock() instanceof SeatBlock);
        }
    }

    public static boolean isCreateDynamicRenderedBlock(BlockState state) {
        return RenderRules.isCreateDynamicRenderedBlock(state);
    }

    public static BlockState transformStaticCarbodyState(BlockState state) {
        return RenderRules.transformStaticCarbodyState(state);
    }

    public static boolean isCreateInteractiveBlockData(BlockStateData data) {
        return RenderRules.isCreateInteractiveBlockData(data);
    }

    @Override
    public boolean assemble(Level world, BlockPos pos) {
        // Populated strictly from V3 CarriageBlockSpace, never from world blocks!
        return false;
    }

    public long sourceSpaceRevision() {
        return sourceSpaceRevision;
    }

    /** Advances {@code sourceSpaceRevision} without rebuilding when only HeXie-owned blocks changed. */
    public void markSourceSpaceRevision(long revision) {
        this.sourceSpaceRevision = revision;
    }

    /** Edits outside the mirrored subset (including vanilla buttons) must not respawn actors. */
    public static long computeManagedContentHash(CarriageBlockSpace space) {
        if (space == null || space.cells().isEmpty()) {
            return 0L;
        }
        Palette palette = new Palette();
        long h = 0L;
        int count = 0;
        for (Map.Entry<Cell, BlockStateData> entry : space.cells().entrySet()) {
            BlockStateData data = entry.getValue();
            if (palette.get(data) == null) continue;
            count++;
            Cell c = entry.getKey();
            long entryHash = (((long) c.x() * 73856093L) ^ ((long) c.y() * 19349663L) ^ ((long) c.z() * 83492791L));
            entryHash = entryHash * 31L + data.blockId().hashCode();
            entryHash = entryHash * 31L + data.properties().hashCode();
            entryHash = entryHash * 31L + data.payload().hashCode();
            if (PantographMounting.isSupported(data.blockId())) {
                var roof = space.getBlock(new Cell(c.x(), c.y() - 1, c.z()));
                entryHash = entryHash * 31L + roof.hashCode();
            }
            h += Long.rotateLeft(entryHash, (int) (entryHash & 31));
        }
        return count == 0 ? 0L : (h == 0L ? 1L : h);
    }

    private void rememberStorage(CarriageBlockSpace space, BlockPos pos) {
        Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
        NeoForgeCarriageInteractionAdapter.onStorageMounted(space, cell);
        mountedStorageCells.put(pos, space.getBlock(cell));
    }

    // Native menus directly mutate the mounted handlers, bypassing TrainCargoManager's version counter.
    private final Map<ServerPlayer, AbstractContainerMenu> storageMenus = new HashMap<>();

    void watchStorageMenu(ServerPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        storageMenus.put(player, menu);
        menu.addSlotListener(new ContainerListener() {
            @Override public void slotChanged(AbstractContainerMenu source, int slot, ItemStack stack) {
                if (!(source.getSlot(slot).container instanceof Inventory)) menuDirty = true;
            }
            @Override public void dataChanged(AbstractContainerMenu source, int id, int value) {}
        });
    }

    void closeStorageMenus() {
        if (storageMenus.isEmpty()) return;
        storageMenus.forEach((player, menu) -> {
            if (player.containerMenu == menu) player.closeContainer();
        });
        storageMenus.clear();
        menuDirty = true;
    }

    // Keep both halves under one owner. Create's generic mounted menu does not check vanilla locks.
    private boolean allowMount(StructureBlockInfo info) {
        if (requiresNativeAccess(info)) return false;
        BlockState state = info.state();
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos partner = info.pos().relative(ChestBlock.getConnectedDirection(state));
            StructureBlockInfo other = blocks.get(partner);
            if (other == null || other.nbt() == null || !other.state().is(state.getBlock())) return false;
            BlockState adjacent = other.state();
            return adjacent.getValue(ChestBlock.FACING) == state.getValue(ChestBlock.FACING)
                    && adjacent.getValue(ChestBlock.TYPE) == state.getValue(ChestBlock.TYPE).getOpposite()
                    && !requiresNativeAccess(other);
        }
        return true;
    }

    private static boolean requiresNativeAccess(StructureBlockInfo info) {
        CompoundTag tag = info.nbt();
        return tag != null && (tag.contains("LootTable") || !tag.getString("Lock").isEmpty());
    }

    void recordChange(BlockPos pos, StructureBlockInfo info) {
        updateBlockAndActor(pos, info);
        changedBlocks.add(pos.immutable());
    }

    /** CRN edits the block map and actor NBT directly, bypassing the usual entity.setBlock callback. */
    public void recordDisplayChanges(Set<BlockPos> positions) {
        for (BlockPos pos : positions) {
            var info = blocks.get(pos);
            if (info == null) continue;
            var id = BuiltInRegistries.BLOCK.getKey(info.state().getBlock());
            if (NavigatorDisplay.isDisplay(new BlockId(id.getNamespace(), id.getPath()))) recordChange(pos, info);
        }
    }

    /** The movement context shares this block's NBT. New trackers also need the spawn update tag. */
    public void setCeePantograph(StructureBlockInfo block, Boolean raised) {
        CompoundTag tag = block.nbt();
        if (raised == null) tag.remove(PantographMounting.CEE_RAISED);
        else tag.putBoolean(PantographMounting.CEE_RAISED, raised);
        PantographMounting.copyCeeSwitch(tag, updateTags.computeIfAbsent(block.pos(), ignored -> new CompoundTag()));
        changedBlocks.add(block.pos());
    }

    // Create normally writes Disabled on disassembly. A shadow may be saved or rebuilt while moving.
    void captureSwitches(BlockPos pos) {
        var info = blocks.get(pos);
        if (info != null && AllBlocks.CONTRAPTION_CONTROLS.has(info.state())) {
            // An unfiltered switch can affect all the other switches on this carriage.
            for (var actor : actors) {
                var ctx = actor.getRight();
                if (ctx == null || !AllBlocks.CONTRAPTION_CONTROLS.has(ctx.state)) continue;
                var filter = ContraptionControlsMovement.getFilter(ctx);
                if (filter == null) continue;
                boolean disabled = isActorTypeDisabled(filter) || isActorTypeDisabled(ItemStack.EMPTY);
                if (ctx.blockEntityData.getBoolean(DISABLED) == disabled) continue;
                ctx.blockEntityData.putBoolean(DISABLED, disabled);
                updateTags.computeIfAbsent(ctx.localPos, ignored -> new CompoundTag()).putBoolean(DISABLED, disabled);
                changedBlocks.add(ctx.localPos);
            }
            return;
        }
        // PAW changes actor NBT directly. Persist the switch, never transient animation or mounting data.
        if (info == null || info.nbt() == null || !info.nbt().contains(PantographMounting.EXPANDABLE)) return;
        var id = BuiltInRegistries.BLOCK.getKey(info.state().getBlock());
        if (!"pantographsandwires".equals(id.getNamespace()) || !"pantograph".equals(id.getPath())) return;
        CompoundTag update = updateTags.computeIfAbsent(pos.immutable(), ignored -> new CompoundTag());
        update.putBoolean(PantographMounting.EXPANDABLE, info.nbt().getBoolean(PantographMounting.EXPANDABLE));
        changedBlocks.add(pos.immutable());
    }

    boolean hasChangedBlocks() {
        return !changedBlocks.isEmpty();
    }

    boolean syncChangedBlocks(CarriageBlockSpace space) {
        if (changedBlocks.isEmpty()) return false;
        long before = space.revision();
        space.runBulkStructureEdit(() -> {
            for (BlockPos pos : changedBlocks) {
                StructureBlockInfo info = blocks.get(pos);
                Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
                BlockStateData current = space.getBlock(cell);
                if (info == null || current.isAir() || current.blockId().isHexie()) continue;
                BlockState original = BlockStateCodec.resolveOrAir(current);
                if (!original.is(info.state().getBlock())) continue;
                boolean controls = AllBlocks.CONTRAPTION_CONTROLS.has(original);
                BlockStateData next;
                if (controls) {
                    next = current;
                } else if (info.state().getBlock() instanceof SlidingDoorBlock) {
                    // VISIBLE=false belongs to the moving model only.
                    next = current.withProperty("open", Boolean.toString(info.state().getValue(SlidingDoorBlock.OPEN)));
                } else {
                    next = CarriageLocalLevel.mergeState(current, info.state());
                }
                String switchKey = controls ? DISABLED
                        : PantographMounting.isPaw(current.blockId()) ? PantographMounting.EXPANDABLE : null;
                boolean cee = PantographMounting.isCee(current.blockId());
                if (NavigatorDisplay.isDisplay(current.blockId())) {
                    next = NavigatorDisplay.saveSettings(next, info);
                } else if (info.nbt() != null && (cee || switchKey != null && info.nbt().contains(switchKey))) {
                    CompoundTag tag = current.payload().map(payload -> BlockEntityPayloadCodec.toCompoundTag(
                            current.blockId(), payload, original, pos)).orElseGet(CompoundTag::new);
                    if (!tag.contains("id")) tag.putString("id", info.nbt().getString("id"));
                    if (cee) PantographMounting.copyCeeSwitch(info.nbt(), tag);
                    else tag.putBoolean(switchKey, info.nbt().getBoolean(switchKey));
                    var payload = BlockEntityPayloadCodec.fromCompoundTag(current.blockId(), tag, original, pos);
                    if (payload.isPresent()) next = next.withPayload(payload.get());
                }
                space.setBlock(cell, next);
            }
        });
        changedBlocks.clear();
        return space.revision() != before;
    }

    // Mirrors CarriageContraption.assemble after all controls have been captured, in either cell order.
    private void indexConductorPositions() {
        Direction forward = getAssemblyDirection();
        for (Direction direction : List.of(forward, forward.getOpposite())) {
            boolean side = direction != forward;
            for (BlockPos seat : seats) {
                if (inControl(seat, direction)) {
                    conductorSeats.computeIfAbsent(seat, p -> Couple.create(false, false)).set(side, true);
                }
            }
            for (var entry : interactors.entrySet()) {
                if (entry.getValue() instanceof ConductorBlockInteractionBehavior conductor
                        && inControl(entry.getKey(), direction)
                        && conductor.isValidConductor(blocks.get(entry.getKey()).state())) {
                    blockConductors.set(side, true);
                    break;
                }
            }
        }
    }

    public boolean hasManagedContent() {
        return !blocks.isEmpty() || !actors.isEmpty() || !mountedStorageCells.isEmpty();
    }

    /**
     * Populates this shadow contraption and the owning carriage's {@link TrainCargoManager} from
     * V3's authoritative {@link CarriageBlockSpace}.
     */
    public void populateFromBlockSpace(ServerLevel level, CarriageBlockSpace space, TrainCargoManager cargo) {
        if (level == null || space == null || cargo == null) {
            return;
        }
        resetProjection();
        ProjectionPass pass = new ProjectionPass(new CarriageLocalLevel(level, space));
        space.cells().forEach(pass::add);
        pass.updateDisplays();
        indexConductorPositions();
        pass.mountStorage(cargo, space);
        storageProxy = cargo;
        mountedStorageCells.clear();
        for (BlockPos pos : cargo.getAllItemStorages().keySet()) rememberStorage(space, pos);
        for (BlockPos pos : cargo.getFluids().storages.keySet()) rememberStorage(space, pos);

        bounds = BoundingBox.encapsulatingPositions(blocks.keySet())
                .map(AABB::of).map(ShadowRenderBounds::forCreate).orElseGet(() -> new AABB(BlockPos.ZERO));
        sourceSpaceRevision = space.revision();
        lastSyncedCargoVersion = cargo.getVersion();
    }

    private void resetProjection() {
        closeStorageMenus();
        anchor = BlockPos.ZERO;
        changedBlocks.clear();
        menuDirty = false;
        updateTags.clear();
        capturedMultiblocks.clear();
        blocks.clear();
        actors.clear();
        interactors.clear();
        seats.clear();
        getSeatMapping().clear();
        conductorSeats.clear();
        blockConductors = Couple.create(false, false);
    }

    /** Keep all temporary entities on the same local level until panels and containers see their peers. */
    private final class ProjectionPass {
        private final CarriageLocalLevel local;
        private final Palette palette = new Palette();
        private final List<StructureBlockInfo> cargoBlocks = new ArrayList<>();
        private final List<SmartBlockEntity> displays = new ArrayList<>();

        ProjectionPass(CarriageLocalLevel local) {
            this.local = local;
        }

        void add(Cell cell, BlockStateData data) {
            Projection projection = palette.get(data);
            if (projection == null) return;
            BlockState state = projection.state();
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            ShadowBlockEntity loaded;
            CompoundTag tag;
            try {
                loaded = ShadowBlockEntity.load(local, pos, state, data);
                tag = loaded == null ? null : loaded.snapshot(local);
            } catch (RuntimeException ex) {
                local.removeBlockEntity(pos);
                LOGGER.warn("Skipping unreadable carriage block {} at {}: {}", data.blockId(), pos, ex.toString());
                return;
            }

            var info = new StructureBlockInfo(pos, RenderRules.transformStaticCarbodyState(state), tag);
            blocks.put(pos, info);
            if (loaded != null) captureEntity(loaded.entity(), data.blockId(), info, projection.actor());
            // Create.startMoving binds the actor context after the cargo and entity are ready.
            if (projection.actor()) actors.add(MutablePair.of(info, null));
            if (projection.interaction() != null) interactors.put(pos, projection.interaction());
            if (projection.cargo()) cargoBlocks.add(info);
            if (state.getBlock() instanceof SeatBlock) seats.add(pos);
        }

        private void captureEntity(BlockEntity entity, BlockId id, StructureBlockInfo info, boolean actor) {
            if (entity instanceof SmartBlockEntity display && NavigatorDisplay.isDisplay(id)) {
                displays.add(display);
                return;
            }
            // Only the client update should stop a stationary kinetic block. Keep its saved speed.
            if (!actor && entity instanceof KineticBlockEntity kinetic) kinetic.setSpeed(0);
            CompoundTag update = entity.getUpdateTag(local.registryAccess());
            if (info.nbt() != null && PantographMounting.isSupported(id)) {
                double offset = PantographMounting.offset(local, info.pos());
                info.nbt().putDouble(PantographMounting.OFFSET, offset);
                update.putDouble(PantographMounting.OFFSET, offset);
                if (PantographMounting.isCee(id)) PantographMounting.copyCeeSwitch(info.nbt(), update);
            }
            // Even an empty update tag selects Create's normal client path over legacy full NBT.
            updateTags.put(info.pos(), update);
            captureMultiblock(info.pos(), info, entity);
        }

        void updateDisplays() {
            // CRN may point at an old controller. All peer updates must finish before taking snapshots.
            for (var display : displays) display.lazyTick();
            for (var display : displays) {
                var pos = display.getBlockPos();
                var info = blocks.get(pos);
                var update = display.getUpdateTag(local.registryAccess());
                info.nbt().merge(update);
                updateTags.put(pos, update);
                captureMultiblock(pos, info, display);
            }
        }

        void mountStorage(TrainCargoManager cargo, CarriageBlockSpace space) {
            TrainCargoManager fresh = new TrainCargoManager();
            for (StructureBlockInfo info : cargoBlocks) {
                BlockPos pos = info.pos();
                BlockState state = info.state();
                BlockEntity entity = local.getBlockEntity(pos);
                if ((state.hasBlockEntity() && entity == null) || !allowMount(info)) continue;
                try {
                    fresh.addBlock(local, state, pos, pos, entity);
                } catch (RuntimeException ex) {
                    LOGGER.warn("Cannot mount carriage storage {} at {}", state, pos, ex);
                }
            }
            fresh.initialize();
            CompoundTag snapshot = new CompoundTag();
            fresh.write(snapshot, local.registryAccess(), false);
            // Rebuilding a seat or a switch must not restart the timetable's idle cargo wait.
            if (cargo.getTicksSinceLastExchange() > 0 && sameStorage(cargo, fresh, space)) {
                snapshot.putInt("TicksSinceLastExchange", cargo.getTicksSinceLastExchange());
            }
            cargo.read(snapshot, local.registryAccess(), false, ShadowCarriageContraption.this);
        }
    }

    private boolean sameStorage(TrainCargoManager previous, TrainCargoManager fresh, CarriageBlockSpace space) {
        if (storageProxy != previous || sourceSpaceRevision == Long.MIN_VALUE) return false;
        if (!previous.getAllItemStorages().keySet().equals(fresh.getAllItemStorages().keySet())
                || !previous.getFluids().storages.keySet().equals(fresh.getFluids().storages.keySet())) return false;
        for (var entry : mountedStorageCells.entrySet()) {
            BlockPos pos = entry.getKey();
            if (!entry.getValue().equals(space.getBlock(new Cell(pos.getX(), pos.getY(), pos.getZ())))) return false;
        }
        return true;
    }

    /**
     * Flushes any item/fluid changes from Create's {@link TrainCargoManager} (PSI/PFI transfers,
     * station mail, player storage interaction) back into V3's authoritative {@link CarriageBlockSpace}
     * so cargo persists cleanly across save/reload and floppy/magneto-optical disc pickup.
     */
    public boolean syncCargoBackToBlockSpace(ServerLevel level, CarriageBlockSpace space, TrainCargoManager cargo, boolean force) {
        if (level == null || space == null || cargo == null || mountedStorageCells.isEmpty()) {
            return false;
        }
        if (!storageMenus.isEmpty()
                && storageMenus.entrySet().removeIf(e -> e.getKey().containerMenu != e.getValue())) {
            menuDirty = true;
        }
        int ver = cargo.getVersion();
        if (!force && !menuDirty && ver == lastSyncedCargoVersion) {
            return false;
        }
        boolean upToDate = sourceSpaceRevision == space.revision();
        CarriageLocalLevel local = new CarriageLocalLevel(level, space);
        boolean anyWritten = false;
        boolean failed = false;
        for (var entry : mountedStorageCells.entrySet()) {
            try {
                anyWritten |= saveStorageCell(local, space, cargo, entry);
            } catch (RuntimeException ex) {
                failed = true;
                LOGGER.warn("Cannot save carriage storage {} at {}", entry.getValue().blockId(), entry.getKey(), ex);
            }
        }
        menuDirty = failed;
        if (!failed) lastSyncedCargoVersion = ver;
        if (anyWritten) {
            if (upToDate) this.sourceSpaceRevision = space.revision();
            NeoForgeHexieServerState.markSavedDirty();
        }
        return anyWritten;
    }

    private boolean saveStorageCell(CarriageLocalLevel local, CarriageBlockSpace space, TrainCargoManager cargo,
                                    Map.Entry<BlockPos, BlockStateData> entry) {
        BlockPos pos = entry.getKey();
        Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
        var info = blocks.get(pos);
        BlockStateData current = space.getBlock(cell);
        // A later edit owns the replacement inventory, including during an old entity's final flush.
        if (info == null || current.isAir() || !entry.getValue().payload().equals(current.payload())) return false;
        BlockState state = BlockStateCodec.resolveOrAir(current);
        if (!state.is(info.state().getBlock())) return false;
        var loaded = ShadowBlockEntity.load(local, pos, state, current);
        if (loaded == null) return false;
        CompoundTag saved = loaded.unload(local, cargo, info);
        if (saved == null) return false;

        CellPayload payload = BlockEntityPayloadCodec.fromCompoundTag(current.blockId(), saved, state, pos).orElseThrow();
        BlockStateData next = current.withPayload(payload);
        if (next == current) return false;
        var update = loaded.entity().getUpdateTag(local.registryAccess());
        space.setBlock(cell, next);
        entry.setValue(next);
        updateTags.put(pos, update);
        updateBlockAndActor(pos, new StructureBlockInfo(pos, info.state(), saved));
        return true;
    }

    /**
     * Atomically updates both {@code blocks} and any matching {@code actors} entry so
     * {@link MovementBehaviour}s (e.g. Create sliding doors) observe the updated state without
     * state-forking or resetting existing animation progress in {@link MovementContext#data}.
     */
    public void updateBlockAndActor(BlockPos localPos, StructureBlockInfo newInfo) {
        if (localPos == null || newInfo == null) {
            return;
        }
        this.blocks.put(localPos, newInfo);
        for (MutablePair<StructureBlockInfo, MovementContext> pair : this.actors) {
            StructureBlockInfo cur = pair.getLeft();
            if (cur != null && localPos.equals(cur.pos())) {
                pair.setLeft(newInfo);
                MovementContext ctx = pair.getRight();
                if (ctx != null) {
                    ctx.state = newInfo.state();
                    if (newInfo.nbt() != null) {
                        ctx.blockEntityData = newInfo.nbt();
                    }
                }
            }
        }
    }

    public List<BlockPos> slidingDoorPositions() {
        return slidingDoorPositions(false);
    }

    /** A disabled door skips automatic opening. Departure still closes any open leaves. */
    List<BlockPos> slidingDoorPositions(boolean opening) {
        List<BlockPos> out = new ArrayList<>();
        for (var actor : actors) {
            if (!(actor.left.state().getBlock() instanceof SlidingDoorBlock)) continue;
            if (opening && actor.right != null && actor.right.disabled) continue;
            out.add(actor.left.pos());
        }
        return out;
    }
}
