package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;

/**
 * White Brush ({@code brush}) — selectively removes signage attachments, free stickers, or
 * bogeys attached to unassembled world blocks.
 */
public class BrushItem extends Item {
    public BrushItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable TooltipContext context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.brush.tooltip"));
        super.appendHoverText(stack, context, tooltips, flag);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        InteractionResult res = PanelAttachmentRemoval.remove(context);
        if (res != InteractionResult.PASS) {
            return res;
        }
        // Static-world ONLY (unassembled): allow White Brush to clean bogeys attached to arbitrary floor blocks
        // (including CRH2A fish-head bogey attached at canonical part==17 from any head floor cell)
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        if (player != null && !player.isSpectator() && player.mayBuild() && level.mayInteract(player, pos)) {
            BlockPos bogeyPos = pos;
            Crh2aHeadBlocks.Crh2aHeadBlockEntity crh2aHead = null;
            if (BogeyAttachmentStore.find(level, pos).isEmpty()) {
                BlockPos crh2aRoot = Crh2aHeadBlocks.owner(level, pos);
                if (crh2aRoot != null && level.hasChunkAt(crh2aRoot)) {
                    BlockState rootState = level.getBlockState(crh2aRoot);
                    if (rootState.getBlock() instanceof Crh2aHeadBlocks.Crh2aHeadBlock) {
                        bogeyPos = Crh2aHeadBlocks.bogeyMount(
                                crh2aRoot, rootState.getValue(Crh2aHeadBlocks.Crh2aHeadBlock.FACING));
                        if (level.getBlockEntity(crh2aRoot) instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity be) {
                            crh2aHead = be;
                        }
                    }
                }
            }
            boolean hasAttached = level.hasChunkAt(bogeyPos) && BogeyAttachmentStore.find(level, bogeyPos).isPresent();
            boolean hasLegacyHead = crh2aHead != null && crh2aHead.bogeyEnabled();
            if ((hasAttached || hasLegacyHead) && level.mayInteract(player, bogeyPos)) {
                if (!level.isClientSide && level instanceof ServerLevel sl) {
                    if (hasAttached) {
                        BogeyAttachmentStore.remove(sl, bogeyPos);
                    }
                    if (hasLegacyHead) {
                        crh2aHead.updateBogey(false, crh2aHead.bogey());
                    }
                    level.playSound(null, bogeyPos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.7f, 1.15f);
                    player.displayClientMessage(Component.translatable("gui.hexie.bogey_tool.removed"), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        return InteractionResult.PASS;
    }
}
