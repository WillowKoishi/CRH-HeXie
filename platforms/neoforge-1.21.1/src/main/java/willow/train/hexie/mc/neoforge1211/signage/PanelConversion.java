package willow.train.hexie.mc.neoforge1211.signage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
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
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.PanelConversionCatalog.ConversionPlan;
import willow.train.hexie.signage.PanelConversionCatalog.ConversionResult;
import willow.train.hexie.signage.PanelConversionCatalog.ConversionStatus;
import willow.train.hexie.signage.PanelConversionCatalog.ConversionTool;

/**
 * Thin MC atomic conversion shim between plain 25-series/CR200J panels and legacy editable sign blocks,
 * delegating conversion planning and display-block guards to {@code :core} {@link PanelConversionCatalog}.
 */
public final class PanelConversion {
    private PanelConversion() {}

    public static InteractionResult bottom(Level level, BlockPos pos, BlockState state,
                                           Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        ConversionTool tool = ConversionTool.fromItemId(itemId(stack)).orElse(null);
        if ((tool != ConversionTool.COLORED_BRUSH && tool != ConversionTool.LACQUERED_BOARD)
                || !PanelConversionRegistry.canTransformBottom(state.getBlock())) {
            return InteractionResult.PASS;
        }
        return evaluateAndApply(level, pos, state, tool, player, hand, hit, () -> {
            PanelTypes type = PanelConversionRegistry.matchBottomBlock(state.getBlock());
            if (type == null) return null;
            return tool == ConversionTool.COLORED_BRUSH
                    ? NeoForgeSignageRegistries.TRAIN_BOTTOM_PANEL_BLOCK.get().defaultBlockState()
                            .setValue(TrainPanelBlock.TYPE, type)
                    : NeoForgeSignageRegistries.LAQUERED_BOARD_BLOCK.get().defaultBlockState()
                            .setValue(LacqueredBoardBlock.TYPE, type);
        });
    }

    public static InteractionResult upper(Level level, BlockPos pos, BlockState state,
                                          Player player, InteractionHand hand, BlockHitResult hit) {
        ConversionTool tool = ConversionTool.fromItemId(itemId(player.getItemInHand(hand))).orElse(null);
        if (tool != ConversionTool.STICKER || !PanelConversionRegistry.canTransformUpper(state.getBlock())) {
            return InteractionResult.PASS;
        }
        return evaluateAndApply(level, pos, state, tool, player, hand, hit, () -> {
            UpperPanelTypes type = PanelConversionRegistry.matchUpperBlock(state.getBlock());
            return type == null ? null
                    : NeoForgeSignageRegistries.TRAIN_NO_BLOCK.get().defaultBlockState()
                            .setValue(TrainNoBlock.TYPE, type);
        });
    }

    public static InteractionResult slab(Level level, BlockPos pos, BlockState state,
                                         Player player, InteractionHand hand, BlockHitResult hit) {
        ConversionTool tool = ConversionTool.fromItemId(itemId(player.getItemInHand(hand))).orElse(null);
        if (tool != ConversionTool.COLORED_BRUSH || !PanelConversionRegistry.canTransformSlab(state.getBlock())) {
            return InteractionResult.PASS;
        }
        return evaluateAndApply(level, pos, state, tool, player, hand, hit, () -> {
            SlabTypes type = PanelConversionRegistry.matchSlabBlock(state.getBlock());
            return type == null ? null
                    : NeoForgeSignageRegistries.TRAIN_SPEED_BLOCK.get().defaultBlockState()
                            .setValue(TrainSpeedSignBlock.TYPE, type);
        });
    }

    private static InteractionResult evaluateAndApply(
            Level level, BlockPos pos, BlockState state, ConversionTool tool,
            Player player, InteractionHand hand, BlockHitResult hit,
            java.util.function.Supplier<BlockState> dynamicFallback) {
        ConversionResult result = PanelConversionCatalog.evaluateConversion(toStateData(state), tool);
        if (result.status() == ConversionStatus.BLOCKED_BY_MOUNTED_DISPLAY) {
            return InteractionResult.FAIL;
        }
        if (result.isReady()) {
            ConversionPlan plan = result.plan().get();
            BlockState target = resolveConvertedState(plan.targetState());
            if (target == null) return InteractionResult.PASS;
            return apply(level, pos, state, target, player, hand, hit, plan.consumesColoredBrushDurability());
        }
        BlockState fallbackTarget = dynamicFallback.get();
        if (fallbackTarget == null) return InteractionResult.PASS;
        return apply(level, pos, state, fallbackTarget, player, hand, hit, tool == ConversionTool.COLORED_BRUSH);
    }

    private static <T extends Comparable<T>> BlockState copy(BlockState source, BlockState target, Property<T> property) {
        return target.hasProperty(property) ? target.setValue(property, source.getValue(property)) : target;
    }

    public static BlockState preservePlacement(BlockState source, BlockState target) {
        for (Property<?> property : source.getProperties()) {
            if (!PanelConversionCatalog.PROP_TYPE.equals(property.getName())) {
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
        if (!oldState.is(target.getBlock()) && PanelConversionCatalog.hasMountedPassengerDisplay(toStateData(oldState))) {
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

    /**
     * Converts a Minecraft {@link BlockState} into a lightweight {@code :core} {@link BlockStateData}
     * (properties only, aligning MC {@code "displays"} with {@link PanelConversionCatalog#PROP_DISPLAY_MOUNT}).
     */
    static BlockStateData toStateData(BlockState state) {
        if (state == null || state.isAir()) return BlockStateData.AIR;
        BlockId id = PanelConversionRegistry.blockId(state.getBlock());
        if (id == null) return BlockStateData.AIR;
        Map<String, String> props = new LinkedHashMap<>();
        for (Property<?> prop : state.getProperties()) {
            props.put(prop.getName(), propertyValueName(state, prop));
        }
        if (state.hasProperty(PanelDisplayMount.PROPERTY)) {
            props.put(PanelConversionCatalog.PROP_DISPLAY_MOUNT,
                    PanelDisplayMount.get(state).getSerializedName());
        }
        return new BlockStateData(id, props, Optional.empty());
    }

    static BlockId itemId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return rl == null ? null : new BlockId(rl.getNamespace(), rl.getPath());
    }

    private static BlockState resolveConvertedState(BlockStateData targetData) {
        Block block = PanelConversionRegistry.resolveBlock(targetData.blockId());
        if (block == null) return null;
        BlockState state = block.defaultBlockState();
        String typeProp = targetData.properties().get(PanelConversionCatalog.PROP_TYPE);
        if (typeProp != null) {
            if (block instanceof TrainPanelBlock) {
                state = state.setValue(TrainPanelBlock.TYPE, PanelTypes.encode(typeProp));
            } else if (block instanceof LacqueredBoardBlock) {
                state = state.setValue(LacqueredBoardBlock.TYPE, PanelTypes.encode(typeProp));
            } else if (block instanceof TrainNoBlock) {
                state = state.setValue(TrainNoBlock.TYPE, decodeUpper(typeProp));
            } else if (block instanceof TrainSpeedSignBlock) {
                state = state.setValue(TrainSpeedSignBlock.TYPE, decodeSlab(typeProp));
            }
        }
        return state;
    }

    private static UpperPanelTypes decodeUpper(String serialized) {
        for (UpperPanelTypes value : UpperPanelTypes.values()) {
            if (value.getSerializedName().equals(serialized)) return value;
        }
        return UpperPanelTypes.P25BA;
    }

    private static SlabTypes decodeSlab(String serialized) {
        for (SlabTypes value : SlabTypes.values()) {
            if (value.getSerializedName().equals(serialized)) return value;
        }
        return SlabTypes.S25M;
    }

    private static <T extends Comparable<T>> String propertyValueName(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }
}
