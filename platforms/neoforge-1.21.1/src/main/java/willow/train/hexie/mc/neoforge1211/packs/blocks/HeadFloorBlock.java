package willow.train.hexie.mc.neoforge1211.packs.blocks;

import static willow.train.hexie.mc.neoforge1211.packs.blocks.PackBlockProperties.FACING;

import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.carbody.OwnedPartBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;

/** Common behaviour for invisible structural cells under a train head. */
public abstract sealed class HeadFloorBlock extends OwnedPartBlock implements PartStructure
        permits HeadFloor6Block, HeadFloor45Block {
    interface Owner extends PartStructure {
        Block floorBlock();

        default boolean dropsFromFloor() {
            return true;
        }
    }

    private final IntegerProperty part;

    HeadFloorBlock(BlockBehaviour.Properties properties, IntegerProperty part) {
        super(properties);
        this.part = part;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(part, 0));
    }

    abstract int mirrorPart(int index);

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        if (mirror == Mirror.NONE) return state;
        return rotate(state, mirror.getRotation(state.getValue(FACING)))
                .setValue(part, mirrorPart(state.getValue(part)));
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return getShape(state, world, pos, context);
    }

    @Override
    public boolean isPartMember() {
        return true;
    }

    @Override
    public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState ignored) {
        if (level == null || root == null) return Map.of();
        if (level instanceof Level world && !world.isLoaded(root)) return Map.of();
        BlockState owner = level.getBlockState(root);
        if (owner.getBlock() instanceof Owner head && head.floorBlock() == this) {
            return head.partCells(level, root, owner);
        }
        return Map.of();
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        var origin = builder.getOptionalParameter(LootContextParams.ORIGIN);
        if (origin == null) return List.of();
        var root = PartStructures.resolve(builder.getLevel(), BlockPos.containing(origin), state);
        if (root == null || !(root.structure() instanceof Owner head) || !head.dropsFromFloor()) return List.of();
        return List.of(root.state().getBlock().asItem().getDefaultInstance());
    }
}
