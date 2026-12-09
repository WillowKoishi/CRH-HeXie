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
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.Cell;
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
     * <p>Blocks returning {@code true} are excluded from V3's static carbody mesh because their
     * animated parts are rendered once by {@link ShadowCarriageEntity}'s Create actor/BER pass
     * locked to V3's exact interpolated {@code ClientCarriagePose}. Purely static blocks (chests,
     * vaults, tanks, casings) return {@code false} and remain in V3's carbody mesh.</p>
     */
    public static boolean isCreateDynamicRenderedBlock(BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        Block block = state.getBlock();
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
        if (key != null && "hexie".equals(key.getNamespace())) {
            return false;
        }
        // Sliding doors keep their static frame (with VISIBLE=false transform) in V3 mesh while
        // Create's SlidingDoorMovementBehaviour renders the moving door leaves.
        if (block instanceof SlidingDoorBlock) {
            return false;
        }
        if (block instanceof PortableStorageInterfaceBlock || block instanceof BlazeBurnerBlock) {
            return true;
        }
        MovementBehaviour mb = MovementBehaviour.REGISTRY.get(block);
        if (mb != null && !mb.disableBlockEntityRendering()) {
            return true;
        }
        if (mb != null) {
            // Actors with custom dynamic visuals/renderers (pantographs, drills, harvesters, etc.)
            String cls = block.getClass().getName().toLowerCase(Locale.ROOT);
            String path = key != null ? key.getPath().toLowerCase(Locale.ROOT) : "";
            if (path.contains("pantograph") || cls.contains("pantograph")
                    || path.contains("drill") || path.contains("harvester")
                    || path.contains("plough") || path.contains("saw")
                    || path.contains("deployer")) {
                return true;
            }
        }
        return false;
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
                        if (data.payload().isPresent()) {
                            beTag = BlockEntityPayloadCodec.toCompoundTag(
                                    data.blockId(), data.payload().get(), mcState, localPos);
                            tempBe.loadWithComponents(beTag, level.registryAccess());
                        } else {
                            beTag = tempBe.saveWithoutMetadata(level.registryAccess());
                        }
                    }
                } catch (Throwable ignored) {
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
     * so cargo persists cleanly across save/reload and floppy/harddisk pickup.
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
                CompoundTag updatedTag = tempBe.saveWithoutMetadata(level.registryAccess());
                Optional<CellPayload> updatedPayload = BlockEntityPayloadCodec.fromCompoundTag(
                        currentData.blockId(), updatedTag);
                BlockStateData nextData = updatedPayload.isPresent()
                        ? currentData.withPayload(updatedPayload.get())
                        : currentData;
                if (!nextData.equals(currentData)) {
                    space.setBlock(cell, nextData);
                    this.blocks.put(localPos, new StructureBlockInfo(localPos, info.state(), updatedTag));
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
