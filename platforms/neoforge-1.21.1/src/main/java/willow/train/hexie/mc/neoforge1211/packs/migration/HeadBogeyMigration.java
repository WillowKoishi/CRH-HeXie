package willow.train.hexie.mc.neoforge1211.packs.migration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.packs.crh2a.Crh2aPackRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Create-free migration converting a legacy head-mounted DT206 bogey into an owned
 * {@code crh2a_head_floor} cell while transferring its {@code BogeyData} to the CRH2A head root.
 * Standalone bogeys keep their own identity.
 */
public final class HeadBogeyMigration {
    public static final String KEY_BOGEY_ENABLED = BogeyTuning.KEY_HEAD_BOGEY_ENABLED;
    private static final String PART_PROPERTY_NAME = "part";

    private HeadBogeyMigration() {}

    public static boolean legacy(BlockState state, Direction facing) {
        return state != null
                && facing != null
                && state.is(Crh2aPackRegistries.DT206_BOGEY.get())
                && state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                && state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED)
                && state.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)
                && state.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS) == facing.getAxis();
    }

    public static BlockState floor(Direction facing) {
        BlockState state = Crh2aPackRegistries.CRH2A_HEAD_FLOOR.get().defaultBlockState();
        if (facing != null && state.hasProperty(HorizontalDirectionalBlock.FACING)) {
            state = state.setValue(HorizontalDirectionalBlock.FACING, facing);
        }
        if (state.getBlock().getStateDefinition().getProperty(PART_PROPERTY_NAME) instanceof IntegerProperty partProp) {
            state = state.setValue(partProp, HeadLayoutMath.CRH2A_BOGEY_PART);
        }
        return state;
    }

    public static CompoundTag defaultData(Direction facing) {
        Direction resolved = facing == null ? Direction.NORTH : facing;
        CompoundTag data = new CompoundTag();
        data.putString(BlockEntityPayloadCodec.KEY_BOGEY_STYLE, BogeyCellData.DEFAULT_HEAD_BOGEY_STYLE);
        data.putBoolean(BlockEntityPayloadCodec.KEY_UPSIDE_DOWN, false);
        data.putInt(BogeyTuning.KEY_LONGITUDINAL, 3 * resolved.getAxisDirection().getStep());
        return data;
    }

    public static CompoundTag transfer(CompoundTag head, CompoundTag bogey, Direction facing) {
        CompoundTag result = head == null ? new CompoundTag() : head.copy();
        CompoundTag data = defaultData(facing);
        if (bogey != null && bogey.contains(BlockEntityPayloadCodec.KEY_BOGEY_DATA, Tag.TAG_COMPOUND)) {
            data.merge(bogey.getCompound(BlockEntityPayloadCodec.KEY_BOGEY_DATA));
        }
        result.putBoolean(KEY_BOGEY_ENABLED, true);
        result.put(BlockEntityPayloadCodec.KEY_BOGEY_DATA, data);
        return result;
    }

    public static BlockPos mountOffset(Direction facing) {
        Cell offset = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, toFace(facing));
        return new BlockPos(offset.x(), offset.y(), offset.z());
    }

    public static BlockPos mount(BlockPos headPos, Direction facing) {
        return headPos.offset(mountOffset(facing));
    }

    /**
     * Migrates legacy head-mounted DT206 entries in a serialized snapshot {@code Blocks} list
     * into owned {@code crh2a_head_floor} cells, preserving support positions and runtime IDs.
     */
    public static CompoundTag snapshot(CompoundTag snapshotTag, RegistryAccess registries) {
        if (snapshotTag == null || !snapshotTag.contains("Blocks", Tag.TAG_LIST)) {
            return snapshotTag;
        }
        HolderGetter<Block> blockLookup = registries.lookupOrThrow(Registries.BLOCK);
        ListTag blocks = snapshotTag.getList("Blocks", Tag.TAG_COMPOUND);
        Map<BlockPos, Integer> indices = new HashMap<>(blocks.size());
        for (int i = 0; i < blocks.size(); i++) {
            BlockPos pos = readPosition(blocks.getCompound(i));
            if (pos != null) {
                indices.put(pos, i);
            }
        }
        CompoundTag result = null;
        ListTag resultBlocks = null;
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag root = blocks.getCompound(i);
            if (!root.contains("State", Tag.TAG_COMPOUND) || !root.contains("BlockEntity", Tag.TAG_COMPOUND)) {
                continue;
            }
            BlockState rootState = NbtUtils.readBlockState(blockLookup, root.getCompound("State"));
            if (!isCrh2Head(rootState)) {
                continue;
            }
            Direction facing = rootState.hasProperty(HorizontalDirectionalBlock.FACING)
                    ? rootState.getValue(HorizontalDirectionalBlock.FACING)
                    : Direction.NORTH;
            BlockPos rootPos = readPosition(root);
            if (rootPos == null) {
                continue;
            }
            BlockPos mountPos = mount(rootPos, facing);
            Integer mountIndex = indices.get(mountPos);
            if (mountIndex == null) {
                continue;
            }
            CompoundTag mountEntry = blocks.getCompound(mountIndex);
            if (!mountEntry.contains("State", Tag.TAG_COMPOUND)) {
                continue;
            }
            BlockState mountState = NbtUtils.readBlockState(blockLookup, mountEntry.getCompound("State"));
            if (!legacy(mountState, facing)) {
                continue;
            }
            if (result == null) {
                result = snapshotTag.copy();
                resultBlocks = result.getList("Blocks", Tag.TAG_COMPOUND);
            }
            CompoundTag migratedRoot = resultBlocks.getCompound(i);
            CompoundTag migratedMount = resultBlocks.getCompound(mountIndex);
            CompoundTag bogeyEntity = migratedMount.contains("BlockEntity", Tag.TAG_COMPOUND)
                    ? migratedMount.getCompound("BlockEntity")
                    : null;
            migratedRoot.put("BlockEntity", transfer(migratedRoot.getCompound("BlockEntity"), bogeyEntity, facing));
            migratedMount.put("State", NbtUtils.writeBlockState(floor(facing)));
            migratedMount.remove("BlockEntity");
        }
        return result == null ? snapshotTag : result;
    }

    /** Old live settings override the old support BE; redirect them to its migrated head owner. */
    public static CompoundTag working(
            CompoundTag original,
            Map<BlockPos, StructureTemplate.StructureBlockInfo> base,
            RegistryAccess registries) {
        if (original == null || !original.contains("ChangedBlocks", Tag.TAG_LIST)) {
            return original;
        }
        HolderGetter<Block> blockLookup = registries.lookupOrThrow(Registries.BLOCK);
        CompoundTag result = original.copy();
        ListTag changes = result.getList("ChangedBlocks", Tag.TAG_COMPOUND);
        Map<BlockPos, CompoundTag> byPosition = new HashMap<>();
        for (Tag value : changes) {
            CompoundTag change = (CompoundTag) value;
            BlockPos pos = readChangedPosition(change);
            if (byPosition.put(pos, change) != null) {
                throw new IllegalArgumentException("Duplicate working block " + pos);
            }
            StructureTemplate.StructureBlockInfo previous = base.get(pos);
            if (previous == null || !isCrh2Head(previous.state()) || previous.nbt() == null) {
                continue;
            }
            CompoundTag data = change.getCompound("BlockEntity");
            if (!data.contains(KEY_BOGEY_ENABLED) && previous.nbt().contains(KEY_BOGEY_ENABLED)) {
                data.putBoolean(KEY_BOGEY_ENABLED, previous.nbt().getBoolean(KEY_BOGEY_ENABLED));
                data.put(BlockEntityPayloadCodec.KEY_BOGEY_DATA,
                        previous.nbt().getCompound(BlockEntityPayloadCodec.KEY_BOGEY_DATA).copy());
                change.put("BlockEntity", data);
            }
        }
        for (Tag value : List.copyOf(changes)) {
            CompoundTag change = (CompoundTag) value;
            BlockPos pos = readChangedPosition(change);
            StructureTemplate.StructureBlockInfo previous = base.get(pos);
            if (previous == null || !isBogeyHeadFloor(previous.state())) {
                continue;
            }
            Direction facing = previous.state().hasProperty(HorizontalDirectionalBlock.FACING)
                    ? previous.state().getValue(HorizontalDirectionalBlock.FACING)
                    : Direction.NORTH;
            BlockState incoming = NbtUtils.readBlockState(blockLookup, change.getCompound("State"));
            if (!legacy(incoming, facing)) {
                continue;
            }
            BlockPos owner = pos.subtract(mountOffset(facing));
            StructureTemplate.StructureBlockInfo head = base.get(owner);
            if (head == null || !isCrh2Head(head.state()) || head.nbt() == null) {
                continue;
            }
            Direction headFacing = head.state().hasProperty(HorizontalDirectionalBlock.FACING)
                    ? head.state().getValue(HorizontalDirectionalBlock.FACING)
                    : Direction.NORTH;
            if (headFacing != facing) {
                continue;
            }
            CompoundTag headChange = byPosition.get(owner);
            if (headChange == null) {
                headChange = new CompoundTag();
                headChange.put("Pos", NbtUtils.writeBlockPos(owner));
                headChange.put("State", NbtUtils.writeBlockState(head.state()));
                headChange.put("BlockEntity", head.nbt().copy());
                byPosition.put(owner, headChange);
                changes.add(headChange);
            }
            CompoundTag data = headChange.getCompound("BlockEntity");
            headChange.put("BlockEntity", transfer(data, change.getCompound("BlockEntity"), facing));
            change.put("State", NbtUtils.writeBlockState(previous.state()));
            change.remove("BlockEntity");
        }
        return result;
    }

    private static boolean isCrh2Head(BlockState state) {
        return state.is(Crh2aPackRegistries.CRH2A_HEAD.get());
    }

    private static boolean isBogeyHeadFloor(BlockState state) {
        if (!state.is(Crh2aPackRegistries.CRH2A_HEAD_FLOOR.get())) {
            return false;
        }
        if (!(state.getBlock().getStateDefinition().getProperty(PART_PROPERTY_NAME) instanceof IntegerProperty partProp)) {
            return false;
        }
        return state.getValue(partProp) == HeadLayoutMath.CRH2A_BOGEY_PART;
    }

    private static BlockPos readPosition(CompoundTag entry) {
        if (!entry.contains("Pos")) {
            return null;
        }
        return readChangedPosition(entry);
    }

    private static BlockPos readChangedPosition(CompoundTag change) {
        return NbtUtils.readBlockPos(change, "Pos").orElseGet(() -> {
            CompoundTag legacy = change.getCompound("Pos");
            return new BlockPos(legacy.getInt("X"), legacy.getInt("Y"), legacy.getInt("Z"));
        });
    }

    private static Face toFace(Direction direction) {
        return switch (direction) {
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
            case EAST -> Face.EAST;
            default -> Face.NORTH;
        };
    }
}
