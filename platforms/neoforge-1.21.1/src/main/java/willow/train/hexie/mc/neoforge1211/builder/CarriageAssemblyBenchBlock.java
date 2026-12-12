package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.serialization.MapCodec;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * MC 1.21.1 native Carriage Assembly Bench (造车台) block delegating empty-tool build activation,
 * pre-expand conflict checking, CarriageFlow prefab floppy expansion (via Z9A
 * {@link CarriageFlowPrefabBridge#resolveIfPrefab}), and atomic extract-pack-clear directly to Z6
 * {@link CarriageAssemblyBench}.
 *
 * <p>Strictly enforces Turn 12 Must-Keep #2 &amp; #7 and Bans #1/#3/#4/#5/#6/#8: capture box starts
 * {@link CarriageAssemblyBench#ELEVATION_Y} (+3) blocks above, floor height {@code 10..30} default
 * {@code 24}, Harmony Floppy only (Magneto-Optical Disc belongs to Blueprint Table), zero Harmony Wrench coupling,
 * and zero raw {@code .crh} bytes in item NBT.
 */
public final class CarriageAssemblyBenchBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final MapCodec<CarriageAssemblyBenchBlock> CODEC = simpleCodec(CarriageAssemblyBenchBlock::new);

    public CarriageAssemblyBenchBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        // Perpendicular to player's look direction so the long capture box lies horizontally across in front of the player.
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getClockWise());
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CarriageAssemblyBenchBlockEntity(pos, state);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(held.getItem() instanceof HarmonyMediaItem mediaItem)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide) return ItemInteractionResult.SUCCESS;
        if (!(level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (mediaItem.mediaKind() != StorageMediaRef.MediaKind.FLOPPY) {
            player.displayClientMessage(Component.literal(
                    "Assembly Bench accepts Harmony Floppy only (use Blueprint Table for Magneto-Optical Disc)")
                    .withStyle(ChatFormatting.YELLOW), true);
            return ItemInteractionResult.CONSUME;
        }
        var res = be.insertFloppyStack(level, held);
        if (res.success()) {
            held.shrink(1);
            player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
        } else {
            player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
        }
        return ItemInteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be)) {
            return InteractionResult.PASS;
        }
        CarriageAssemblyBench bench = be.bench();
        if (player.isShiftKeyDown() && bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            var res = be.extractFloppyStack(level, player.getGameProfile().getName());
            if (res.success() && !res.floppy().isEmpty()) {
                ItemStack out = res.floppy();
                if (player.getMainHandItem().isEmpty()) {
                    player.setItemInHand(InteractionHand.MAIN_HAND, out);
                } else {
                    player.getInventory().placeItemBackInInventory(out);
                }
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
            } else {
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
            }
            return InteractionResult.CONSUME;
        }

        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (id, inv, p) -> new AssemblyBenchMenu(id, inv, pos, be,
                                    ContainerLevelAccess.create(level, pos)),
                            Component.translatable("block.hexie.carriage_assembly_bench")),
                    buf -> AssemblyBenchMenu.writeOpenData(buf, pos, bench));
        }
        return InteractionResult.CONSUME;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide
                && level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be) {
            CarriageAssemblyBench bench = be.bench();
            if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING && bench.insertedFloppy().isPresent()) {
                ItemStack floppy = new ItemStack(NeoForgeBuilderRegistries.HARMONY_FLOPPY.get());
                NeoForgeMediaItemCodec.write(floppy, bench.insertedFloppy().get());
                Block.popResource(level, pos, floppy);
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }
}
