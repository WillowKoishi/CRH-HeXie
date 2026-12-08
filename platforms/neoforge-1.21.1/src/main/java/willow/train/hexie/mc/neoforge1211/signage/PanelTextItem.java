package willow.train.hexie.mc.neoforge1211.signage;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.signage.SignageToolService;

/** Custom Exterior Panel Text item ({@code panel_text}). */
public final class PanelTextItem extends Item {
    public PanelTextItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.hexie.panel_text.tooltip"));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        PartStructures.Root root = PartStructures.resolve(level, context.getClickedPos());
        BlockState state = root == null ? level.getBlockState(context.getClickedPos()) : root.state();
        if (!(state.getBlock() instanceof VehicleMarkingSurface panel)) return InteractionResult.PASS;
        var player = context.getPlayer();
        if (player == null || player.level() != level
                || !SignageToolService.canOpenEditor(
                        SignageToolService.SignageEditorKind.PANEL_TEXT,
                        SignageToolService.SignageTool.PANEL_TEXT_ITEM,
                        SignageToolService.SignageTool.OTHER,
                        player.isShiftKeyDown(),
                        false,
                        player.mayBuild(),
                        player.isSpectator(),
                        true)) {
            return InteractionResult.FAIL;
        }
        BlockPos pos = root == null ? panel.markingRoot(level, context.getClickedPos(), state) : root.pos();
        if (!(level.getBlockEntity(pos) instanceof VehicleMarkingPartEntity entity)) return InteractionResult.PASS;
        if (player instanceof ServerPlayer server
                && !PanelTextMenu.openStatic(server, entity,
                        panel.markingSlot(state, pos, context.getClickLocation()), context.getHand())) {
            return InteractionResult.FAIL;
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
