package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.behaviour.interaction.ConductorBlockInteractionBehavior;
import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.api.contraption.storage.fluid.MountedFluidStorageType;
import com.simibubi.create.api.contraption.storage.item.MountedItemStorageType;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlock;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import com.simibubi.create.content.decoration.slidingDoor.SlidingDoorBlock;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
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
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * Selective Create {@link CarriageContraption} mirroring ONLY Create-ecosystem functional blocks
 * from a V3 {@link CarriageBlockSpace} (portable storage/fluid interfaces, mounted containers/tanks,
 * blaze burners/conductors, Create sliding doors, CEE/PAW pantographs, third-party Create actors
 * and interactors).
 *
 * <p>All HeXie carbody, panel, window, glass, decal, signage, bogey, and coupler blocks are strictly
 * excluded so Create never duplicates V3 geometry or interferes with HeXie's own block rendering.</p>
 */
public final class ShadowCarriageContraption extends CarriageContraption {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Create-Shadow");
    private long sourceSpaceRevision = Long.MIN_VALUE;
    private int lastSyncedCargoVersion = Integer.MIN_VALUE;
    private final Map<BlockPos, Cell> mountedStorageCells = new HashMap<>();

    public ShadowCarriageContraption() {
        super(Direction.NORTH);
    }

    public ShadowCarriageContraption(Direction assemblyDirection) {
        super(assemblyDirection == null ? Direction.NORTH : assemblyDirection);
    }

    /**
     * Generic registry-driven classifier determining whether a block from a V3 carriage should be
     * mirrored into {@link ShadowCarriageContraption} for Create and Create-addon compatibility.
     */
    public static boolean isCreateManagedBlock(BlockState state, BlockId blockId) {
        if (state == null || state.isAir() || blockId == null || blockId.isHexie()) {
            return false;
        }
        Block block = state.getBlock();
        if (MovementBehaviour.REGISTRY.get(block) != null) {
            return true;
        }
        if (MovingInteractionBehaviour.REGISTRY.get(block) != null) {
            return true;
        }
        if (MountedItemStorageType.REGISTRY.get(block) != null) {
            return true;
        }
        if (MountedFluidStorageType.REGISTRY.get(block) != null) {
            return true;
        }
        if (block instanceof SlidingDoorBlock
                || block instanceof BlazeBurnerBlock
                || block instanceof SeatBlock
                || block instanceof PortableStorageInterfaceBlock
                || AllBlocks.TRAIN_CONTROLS.has(state)) {
            return true;
        }
        if (CeeCompat.isCeeManagedBlock(state)) {
            return true;
        }
        // Include Create & Create-addon BlockEntities (Display Boards, Nixie Tubes, Kinetic blocks,
        // Steam Whistles, etc.) so Create's BlockEntityRenderHelper & ContraptionVisual render them!
        String ns = blockId.namespace().toLowerCase(Locale.ROOT);
        if (block instanceof EntityBlock
                && ("create".equals(ns) || "railways".equals(ns) || "electroenergetics".equals(ns)
                        || "railx".equals(ns) || "createrailwaysnavigator".equals(ns)
                        || "copycats".equals(ns) || "steam_rails".equals(ns))) {
            return true;
        }
        // Catch third-party addon blocks (e.g. CEE / PAW pantographs, Steam 'n' Rails conductors/whistles)
        // that scan contraption blocks by class/registry name rather than registering a MovementBehaviour.
        String path = blockId.path().toLowerCase(Locale.ROOT);
        String cls = block.getClass().getName().toLowerCase(Locale.ROOT);
        return path.contains("pantograph")
                || path.contains("conductor")
                || path.contains("whistle")
                || cls.contains("pantograph")
                || cls.contains("electroenergetics");
    }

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
     * {@code ActorVisual} / {@code BlockEntityRenderer} renders all moving sub-parts on top.</p>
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

    /** Client-side empty-hand interactive check for non-HeXie Create blocks inside moving carriages. */
    public static boolean isCreateInteractiveBlockData(BlockStateData data) {
        if (data == null || data.isAir() || data.blockId().isHexie()) {
            return false;
        }
        ResourceLocation rl = ResourceLocation.tryParse(data.blockId().toString());
        if (rl == null || !BuiltInRegistries.BLOCK.containsKey(rl)) {
            return false;
        }
        Block block = BuiltInRegistries.BLOCK.get(rl);
        return MovingInteractionBehaviour.REGISTRY.get(block) != null
                || MountedItemStorageType.REGISTRY.get(block) != null
                || MountedFluidStorageType.REGISTRY.get(block) != null
                || block instanceof SlidingDoorBlock
                || block instanceof BlazeBurnerBlock
                || block instanceof SeatBlock;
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

    /** Computes a deterministic hash of ONLY non-HeXie cells so HeXie door/sign/cab edits never churn Flywheel. */
    public static long computeNonHexieContentHash(CarriageBlockSpace space) {
        if (space == null || space.cells().isEmpty()) {
            return 0L;
        }
        long h = 0L;
        int count = 0;
        for (Map.Entry<Cell, BlockStateData> entry : space.cells().entrySet()) {
            BlockStateData data = entry.getValue();
            if (data == null || data.isAir() || data.blockId().isHexie()) {
                continue;
            }
            count++;
            Cell c = entry.getKey();
            long entryHash = (((long) c.x() * 73856093L) ^ ((long) c.y() * 19349663L) ^ ((long) c.z() * 83492791L));
            entryHash = entryHash * 31L + data.blockId().hashCode();
            entryHash = entryHash * 31L + data.properties().hashCode();
            entryHash = entryHash * 31L + data.payload().hashCode();
            h += Long.rotateLeft(entryHash, count & 31);
        }
        return count == 0 ? 0L : (h == 0L ? 1L : h);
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
        this.blocks.clear();
        this.actors.clear();
        this.interactors.clear();
        this.seats.clear();
        this.conductorSeats.clear();
        this.blockConductors = Couple.create(false, false);
        this.mountedStorageCells.clear();

        TrainCargoManager freshCargo = new TrainCargoManager();
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;

        for (Map.Entry<Cell, BlockStateData> entry : space.cells().entrySet()) {
            BlockStateData data = entry.getValue();
            if (data == null || data.isAir() || data.blockId().isHexie()) {
                continue;
            }
            BlockState mcState = BlockEntityEditMenu.resolveBlockState(data);
            if (!isCreateManagedBlock(mcState, data.blockId())) {
                continue;
            }
            Cell cell = entry.getKey();
            BlockPos localPos = new BlockPos(cell.x(), cell.y(), cell.z());
            Block block = mcState.getBlock();

            CompoundTag beTag = null;
            BlockEntity tempBe = null;
            if (block instanceof EntityBlock eb) {
                try {
                    tempBe = eb.newBlockEntity(localPos, mcState);
                    if (tempBe != null) {
                        tempBe.setLevel(level);
                        CompoundTag rawPayloadTag = null;
                        if (data.payload().isPresent()) {
                            rawPayloadTag = BlockEntityPayloadCodec.toCompoundTag(
                                    data.blockId(), data.payload().get(), mcState, localPos);
                            try {
                                tempBe.loadWithComponents(rawPayloadTag, level.registryAccess());
                            } catch (Throwable loadEx) {
                                LOGGER.warn("[ShadowCarriageContraption] Failed loadWithComponents for {} at {}: {}",
                                        data.blockId(), localPos, loadEx.toString());
                            }
                        }
                        // CRITICAL: saveWithFullMetadata writes "id", "x", "y", "z", and all DataComponents/NBT.
                        // ClientContraption.readBlockEntity -> BlockEntity.loadStatic() REQUIRES "id" or returns null,
                        // which previously left ClientContraption.presentBlockEntities empty (breaking Create doors,
                        // Blaze Burners, PSI/PFI, display boards, and addon BlockEntityRenderers/ActorVisuals).
                        beTag = tempBe.saveWithFullMetadata(level.registryAccess());
                        if (rawPayloadTag != null) {
                            for (String key : rawPayloadTag.getAllKeys()) {
                                if (!beTag.contains(key)) {
                                    Tag val = rawPayloadTag.get(key);
                                    if (val != null) {
                                        beTag.put(key, val.copy());
                                    }
                                }
                            }
                        }
                        if (!beTag.contains("id")) {
                            ResourceLocation beTypeKey = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(tempBe.getType());
                            if (beTypeKey != null) {
                                beTag.putString("id", beTypeKey.toString());
                            }
                        }
                    }
                } catch (Throwable ex) {
                    LOGGER.warn("[ShadowCarriageContraption] Failed capturing BE for {} at {}: {}",
                            data.blockId(), localPos, ex.toString());
                    tempBe = null;
                }
            }

            BlockState capturedState = mcState.hasProperty(SlidingDoorBlock.VISIBLE)
                    ? mcState.setValue(SlidingDoorBlock.VISIBLE, false)
                    : mcState;
            StructureBlockInfo info = new StructureBlockInfo(localPos, capturedState, beTag);
            this.blocks.put(localPos, info);

            minX = Math.min(minX, localPos.getX());
            minY = Math.min(minY, localPos.getY());
            minZ = Math.min(minZ, localPos.getZ());
            maxX = Math.max(maxX, localPos.getX() + 1.0);
            maxY = Math.max(maxY, localPos.getY() + 1.0);
            maxZ = Math.max(maxZ, localPos.getZ() + 1.0);

            MovementBehaviour mb = MovementBehaviour.REGISTRY.get(block);
            if (mb != null) {
                MovementContext ctx = new MovementContext(level, info, this);
                ctx.world = level;
                this.actors.add(MutablePair.of(info, ctx));
            }

            MovingInteractionBehaviour mib = MovingInteractionBehaviour.REGISTRY.get(block);
            if (mib != null) {
                this.interactors.put(localPos, mib);
                if (mib instanceof ConductorBlockInteractionBehavior conductor && conductor.isValidConductor(mcState)) {
                    this.blockConductors = Couple.create(true, true);
                }
            }

            if (block instanceof BlazeBurnerBlock) {
                this.blockConductors = Couple.create(true, true);
            }
            if (block instanceof SeatBlock) {
                this.seats.add(localPos);
                this.conductorSeats.put(localPos, Couple.create(true, true));
            }

            if (MountedItemStorageType.REGISTRY.get(block) != null
                    || MountedFluidStorageType.REGISTRY.get(block) != null) {
                try {
                    freshCargo.addBlock(level, mcState, localPos, localPos, tempBe);
                    this.mountedStorageCells.put(localPos, cell);
                } catch (Throwable ignored) {
                    // Isolate third-party storage mounting quirks.
                }
            }
        }

        freshCargo.initialize();
        // Copy initialized cargo into the carriage's TrainCargoManager via NBT transfer so
        // existing references held by Carriage.storage stay valid.
        CompoundTag cargoTag = new CompoundTag();
        freshCargo.write(cargoTag, level.registryAccess(), false);
        cargo.read(cargoTag, level.registryAccess(), false, this);
        this.storageProxy = cargo;

        if (Double.isFinite(minX)) {
            this.bounds = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        } else {
            this.bounds = new AABB(0, 0, 0, 1, 1, 1);
        }
        this.anchor = BlockPos.ZERO;
        this.sourceSpaceRevision = space.revision();
        this.lastSyncedCargoVersion = cargo.getVersion();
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
        int ver = cargo.getVersion();
        if (!force && ver == lastSyncedCargoVersion) {
            return false;
        }
        boolean anyWritten = false;
        for (Map.Entry<BlockPos, Cell> entry : mountedStorageCells.entrySet()) {
            BlockPos localPos = entry.getKey();
            Cell cell = entry.getValue();
            StructureBlockInfo info = this.blocks.get(localPos);
            BlockStateData currentData = space.getBlock(cell);
            if (info == null || currentData == null || currentData.isAir()) {
                continue;
            }
            BlockState mcState = BlockEntityEditMenu.resolveBlockState(currentData);
            if (!(mcState.getBlock() instanceof EntityBlock eb)) {
                continue;
            }
            try {
                BlockEntity tempBe = eb.newBlockEntity(localPos, mcState);
                if (tempBe == null) continue;
                tempBe.setLevel(level);
                if (currentData.payload().isPresent()) {
                    CompoundTag prevTag = BlockEntityPayloadCodec.toCompoundTag(
                            currentData.blockId(), currentData.payload().get(), mcState, localPos);
                    tempBe.loadWithComponents(prevTag, level.registryAccess());
                }
                cargo.unmount(level, info, localPos, tempBe);
                CompoundTag updatedTag = tempBe.saveWithFullMetadata(level.registryAccess());
                Optional<CellPayload> updatedPayload = BlockEntityPayloadCodec.fromCompoundTag(
                        currentData.blockId(), updatedTag);
                BlockStateData nextData = updatedPayload.isPresent()
                        ? currentData.withPayload(updatedPayload.get())
                        : currentData;
                if (!nextData.equals(currentData)) {
                    space.setBlock(cell, nextData);
                    updateBlockAndActor(localPos, new StructureBlockInfo(localPos, info.state(), updatedTag));
                    anyWritten = true;
                }
            } catch (Throwable ignored) {
                // Keep resilient against third-party BE unmount exceptions.
            }
        }
        this.lastSyncedCargoVersion = ver;
        if (anyWritten) {
            this.sourceSpaceRevision = space.revision();
            NeoForgeHexieServerState.markSavedDirty();
        }
        return anyWritten;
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

    /** Returns all local positions containing Create sliding doors in this shadow contraption. */
    public List<BlockPos> slidingDoorPositions() {
        List<BlockPos> out = new ArrayList<>();
        for (Map.Entry<BlockPos, StructureBlockInfo> e : blocks.entrySet()) {
            if (e.getValue().state().getBlock() instanceof SlidingDoorBlock) {
                out.add(e.getKey());
            }
        }
        return out;
    }
}
