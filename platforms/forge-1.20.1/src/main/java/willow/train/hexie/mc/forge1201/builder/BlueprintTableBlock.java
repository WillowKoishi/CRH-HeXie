package willow.train.hexie.mc.forge1201.builder;

import java.io.IOException;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.network.NetworkHooks;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.forge1201.world.ForgeHexieServerState;

/**
 * MC 1.20.1 native Blueprint Table (蓝图台) block supporting both Harmony Floppy and Harmony Magneto-Optical Disc
 * {@code .crh} blueprint import/export via {@link willow.train.hexie.builder.blueprint.BlueprintTableService}.
 */
public final class BlueprintTableBlock extends HorizontalDirectionalBlock {
    public BlueprintTableBlock(Properties props) {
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
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        ItemStack held = player.getItemInHand(hand);

        // Quick sneak-export when holding a loaded Floppy or Magneto-Optical Disc
        if (player.isShiftKeyDown() && held.getItem() instanceof HarmonyMediaItem mediaItem) {
            StorageMediaRef ref = mediaItem.readRef(held);
            if (ref.isLoaded()) {
                try {
                    String baseName = ref.title().isEmpty() ? ("crh_" + ref.archiveHash().hex().substring(0, 8)) : ref.title();
                    var exported = ForgeHexieServerState.blueprintService().exportToFile(
                            ref, baseName, ForgeHexieServerState.assetStore());
                    player.displayClientMessage(Component.literal("Exported .crh -> " + exported.getFileName())
                            .withStyle(ChatFormatting.GREEN), true);
                } catch (IOException e) {
                    player.displayClientMessage(Component.literal("Export failed: " + e.getMessage())
                            .withStyle(ChatFormatting.RED), true);
                }
                return InteractionResult.CONSUME;
            }
        }

        if (player instanceof ServerPlayer serverPlayer) {
            NetworkHooks.openScreen(serverPlayer,
                    new SimpleMenuProvider(
                            (id, inv, p) -> new BlueprintTableMenu(id, inv, pos),
                            Component.translatable("block.hexie.blueprint_table")),
                    pos);
        }
        return InteractionResult.CONSUME;
    }
}
