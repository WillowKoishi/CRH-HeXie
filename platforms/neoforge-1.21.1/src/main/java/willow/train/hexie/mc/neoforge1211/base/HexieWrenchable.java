package willow.train.hexie.mc.neoforge1211.base;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import willow.train.hexie.HexieCore;

/**
 * Native MC 1.21.1 wrench interaction contract (zero Create dependency).
 * Recognizes {@code hexie:harmony_wrench} (and legacy alias {@code hexie:floor_switcher}).
 */
public interface HexieWrenchable {
    ResourceLocation HARMONY_WRENCH_ID = ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "harmony_wrench");
    ResourceLocation LEGACY_WRENCH_ID = ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "floor_switcher");

    static boolean isHarmonyWrench(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return HARMONY_WRENCH_ID.equals(id) || LEGACY_WRENCH_ID.equals(id);
    }

    default InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        var player = context.getPlayer();
        if (player != null && (player.isSpectator() || !player.mayBuild()
                || !level.mayInteract(player, pos))) {
            return InteractionResult.FAIL;
        }
        BlockState rotated = getRotatedBlockState(state, context.getClickedFace());
        if (!rotated.canSurvive(level, pos) || rotated.equals(state)) return InteractionResult.PASS;

        level.setBlock(pos, rotated, Block.UPDATE_ALL);
        playRotateSound(level, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    default InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        Level rawLevel = context.getLevel();
        BlockPos pos = context.getClickedPos();
        var player = context.getPlayer();
        if (player != null && (player.isSpectator() || !player.mayBuild()
                || !rawLevel.mayInteract(player, pos)
                || !player.mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand()))) {
            return InteractionResult.FAIL;
        }
        if (!(rawLevel instanceof ServerLevel level)) return InteractionResult.SUCCESS;
        if (player != null && NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player)).isCanceled()) {
            return InteractionResult.FAIL;
        }
        if (player != null && !player.isCreative()) {
            Block.getDrops(state, level, pos, level.getBlockEntity(pos), player, context.getItemInHand())
                    .forEach(stack -> player.getInventory().placeItemBackInInventory(stack));
        }
        state.spawnAfterBreak(level, pos, ItemStack.EMPTY, true);
        level.destroyBlock(pos, false);
        playRemoveSound(level, pos);
        return InteractionResult.SUCCESS;
    }

    default BlockState getRotatedBlockState(BlockState state, Direction targetedFace) {
        Direction.Axis axis = targetedFace.getAxis();
        if (axis == Direction.Axis.Y) {
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_AXIS))
                return state.cycle(BlockStateProperties.HORIZONTAL_AXIS);
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
                return state.setValue(BlockStateProperties.HORIZONTAL_FACING,
                        state.getValue(BlockStateProperties.HORIZONTAL_FACING).getClockWise());
        }
        if (state.hasProperty(BlockStateProperties.AXIS)) {
            Direction facing = Direction.fromAxisAndDirection(state.getValue(BlockStateProperties.AXIS),
                    Direction.AxisDirection.POSITIVE);
            return state.setValue(BlockStateProperties.AXIS, facing.getClockWise(axis).getAxis());
        }
        if (state.hasProperty(BlockStateProperties.FACING)) {
            Direction facing = state.getValue(BlockStateProperties.FACING);
            return state.setValue(BlockStateProperties.FACING, facing.getClockWise(axis));
        }
        return state;
    }

    static void playRotateSound(Level level, BlockPos pos) {
        if (!level.isClientSide) {
            level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.5f, 1.35f);
        }
    }

    static void playRemoveSound(Level level, BlockPos pos) {
        if (!level.isClientSide) {
            level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.6f, 0.85f);
        }
    }
}
