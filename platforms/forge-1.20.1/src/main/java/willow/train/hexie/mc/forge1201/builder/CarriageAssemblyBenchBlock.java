package willow.train.hexie.mc.forge1201.builder;

import java.io.IOException;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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
import willow.train.hexie.HexieCore;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.forge1201.world.ForgeHexieServerState;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * MC 1.20.1 native Carriage Assembly Bench (造车台) block delegating expansion, conflict checking,
 * and atomic extract-pack-clear directly to Z6 {@link CarriageAssemblyBench}.
 */
public final class CarriageAssemblyBenchBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public CarriageAssemblyBenchBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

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
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be)) {
            return InteractionResult.PASS;
        }
        CarriageAssemblyBench bench = be.bench();
        ItemStack held = player.getItemInHand(hand);
        ForgeLevelBlockSpace worldSpace = new ForgeLevelBlockSpace(level);

        // Insert Harmony Floppy when bench is not actively editing
        if (held.getItem() instanceof HarmonyMediaItem mediaItem) {
            if (mediaItem.mediaKind() != StorageMediaRef.MediaKind.FLOPPY) {
                player.displayClientMessage(Component.literal(
                        "Assembly Bench accepts Harmony Floppy only (use Blueprint Table for Magneto-Optical Disc)")
                        .withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            StorageMediaRef ref = mediaItem.readRef(held);
            try {
                CarriageAssemblyBench.ExpandResult res = bench.insertAndExpand(
                        ref, worldSpace, ForgeHexieServerState.assetStore(), HexieCore.archives());
                if (res.success()) {
                    held.shrink(1);
                    be.syncToClients();
                    player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
                } else {
                    be.syncToClients();
                    player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
                }
            } catch (IOException e) {
                player.displayClientMessage(Component.literal("Bench error: " + e.getMessage()).withStyle(ChatFormatting.RED), true);
            }
            return InteractionResult.CONSUME;
        }

        // Empty-hand right-click while editing -> atomic extract, pack, clear, and return populated Floppy
        if (held.isEmpty() && bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            CarriageAssemblyBench.ExtractResult res = bench.extractPackAndClear(
                    worldSpace, ForgeHexieServerState.assetStore(), HexieCore.archives(),
                    player.getGameProfile().getName(), System.currentTimeMillis(), "3.0.0");
            if (res.success() && res.floppyRef() != null) {
                ItemStack out = new ItemStack(ForgeBuilderRegistries.HARMONY_FLOPPY.get());
                ForgeMediaItemCodec.write(out, res.floppyRef());
                player.setItemInHand(hand, out);
                be.syncToClients();
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
            } else {
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
            }
            return InteractionResult.CONSUME;
        }

        player.displayClientMessage(Component.literal(
                "Assembly Bench [" + bench.slotState() + "] floor=" + bench.floorHeight()
                        + " box=" + bench.widthX() + "x" + bench.heightY() + "x" + bench.lengthZ())
                .withStyle(ChatFormatting.AQUA), true);
        return InteractionResult.CONSUME;
    }
}
