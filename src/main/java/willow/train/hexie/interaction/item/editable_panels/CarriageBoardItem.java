package willow.train.hexie.interaction.item.editable_panels;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.CarriageBoardItemView;
import willow.train.hexie.core.board.CarriageBoardData;

/**
 * Handheld Carriage Management Board (车厢管理板 / 写字板).
 * Right-clicking a static carriage opens the single-carriage editor; Create contraption clicks
 * are intercepted client-side by CreateCarriageBoardClient.
 */
public class CarriageBoardItem extends Item implements CarriageBoardItemView {

    public CarriageBoardItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(
            @NotNull ItemStack stack,
            @Nullable TooltipContext context,
            List<Component> tooltips,
            TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.carriage_board.tooltip_1")
                .withStyle(ChatFormatting.AQUA));
        tooltips.add(Component.translatable("item.hexie.carriage_board.tooltip_2")
                .withStyle(ChatFormatting.GRAY));
        if (CarriageBoardData.hasItemTemplate(stack)) {
            tooltips.add(Component.translatable("item.hexie.carriage_board.tooltip_template")
                    .withStyle(ChatFormatting.GREEN));
        }
        super.appendHoverText(stack, context, tooltips, flag);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var player = context.getPlayer();
        if (player == null || player.isSpectator() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        var level = context.getLevel();
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            boolean opened = HexieBridges.worldRegistry().carriageBoardStatic()
                    .open(serverPlayer, context.getHand(), context.getClickedPos());
            return opened ? InteractionResult.CONSUME : InteractionResult.FAIL;
        }
        return InteractionResult.PASS;
    }
}
