package willow.train.hexie.mc.forge1201.signage;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.mc.forge1201.carbody.PartInstallation;
import willow.train.hexie.mc.forge1201.carbody.PartStructure;

/** Atomic conversion between plain 25-series/CR200J panels and editable sign blocks. */
public final class PanelConversion {
    private PanelConversion() {}

    public static InteractionResult bottom(Level level, BlockPos pos, BlockState state,
                                           Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        Block block = state.getBlock();
        boolean brush = stack.is(ForgeSignageRegistries.COLORED_BRUSH.get());
        boolean board = stack.is(ForgeSignageRegistries.LACQUERED_BOARD_ITEM.get());
        PanelTypes type = PanelConversionRegistry.matchBottomBlock(block);
        if ((!brush && !board) || type == null) return InteractionResult.PASS;
        BlockState target = brush
                ? ForgeSignageRegistries.TRAIN_BOTTOM_PANEL_BLOCK.get().defaultBlockState().setValue(TrainPanelBlock.TYPE, type)
                : ForgeSignageRegistries.LAQUERED_BOARD_BLOCK.get().defaultBlockState().setValue(LacqueredBoardBlock.TYPE, type);
        return apply(level, pos, state, target, player, hand, hit, brush);
    }

    public static InteractionResult upper(Level level, BlockPos pos, BlockState state,
                                          Player player, InteractionHand hand, BlockHitResult hit) {
        UpperPanelTypes type = PanelConversionRegistry.matchUpperBlock(state.getBlock());
        if (!player.getItemInHand(hand).is(ForgeSignageRegistries.STICKER_ITEM.get()) || type == null) {
            return InteractionResult.PASS;
        }
        BlockState target = ForgeSignageRegistries.TRAIN_NO_BLOCK.get().defaultBlockState().setValue(TrainNoBlock.TYPE, type);
        return apply(level, pos, state, target, player, hand, hit, false);
    }

    public static InteractionResult slab(Level level, BlockPos pos, BlockState state,
                                         Player player, InteractionHand hand, BlockHitResult hit) {
        SlabTypes type = PanelConversionRegistry.matchSlabBlock(state.getBlock());
        if (!player.getItemInHand(hand).is(ForgeSignageRegistries.COLORED_BRUSH.get()) || type == null) {
            return InteractionResult.PASS;
        }
        BlockState target = ForgeSignageRegistries.TRAIN_SPEED_BLOCK.get().defaultBlockState().setValue(TrainSpeedSignBlock.TYPE, type);
        return apply(level, pos, state, target, player, hand, hit, true);
    }

    private static <T extends Comparable<T>> BlockState copy(BlockState source, BlockState target, Property<T> property) {
        return target.hasProperty(property) ? target.setValue(property, source.getValue(property)) : target;
    }

    public static BlockState preservePlacement(BlockState source, BlockState target) {
        for (Property<?> property : source.getProperties()) {
            if (!property.getName().equals("type")) {
                target = copy(source, target, property);
            }
        }
        return target;
    }

    public static InteractionResult apply(Level level, BlockPos pos, BlockState oldState, BlockState target,
                                          Player player, InteractionHand hand, BlockHitResult hit, boolean brush) {
        if (!player.mayBuild() || player.isSpectator()
                || !player.mayUseItemAt(pos, hit.getDirection(), player.getItemInHand(hand))) {
            return InteractionResult.FAIL;
        }
        // Prevent discarding mounted electronic displays when converting panel block type
        if (!oldState.is(target.getBlock()) && oldState.hasProperty(PanelDisplayMount.PROPERTY)
                && PanelDisplayMount.get(oldState) != PanelDisplayMount.NONE) {
            return InteractionResult.FAIL;
        }
        target = preservePlacement(oldState, target);
        Map<BlockPos, BlockState> previous = oldState.getBlock() instanceof PartStructure part
                ? part.partCells(level, pos, oldState) : Map.of(pos, oldState);
        Map<BlockPos, BlockState> next = target.getBlock() instanceof PartStructure part
                ? part.partCells(level, pos, target) : Map.of(pos, target);
        if (!PartInstallation.replace(level, previous, next, at -> false,
                at -> player.mayUseItemAt(at, hit.getDirection(), player.getItemInHand(hand)))) {
            return InteractionResult.FAIL;
        }
        if (level.isClientSide) {
            for (int i = 0; i < 12; i++) {
                level.addParticle(ParticleTypes.HAPPY_VILLAGER,
                        pos.getX() + level.random.nextDouble(),
                        pos.getY() + level.random.nextDouble(),
                        pos.getZ() + level.random.nextDouble(),
                        0d, 0.05d, 0d);
            }
        } else {
            level.playSound(null, pos, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 8f, 1f);
            if (!player.isCreative()) {
                if (brush) {
                    player.setItemInHand(hand, ColoredBrushItem.onEffectiveUse(player.getItemInHand(hand)));
                } else {
                    player.getItemInHand(hand).shrink(1);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
