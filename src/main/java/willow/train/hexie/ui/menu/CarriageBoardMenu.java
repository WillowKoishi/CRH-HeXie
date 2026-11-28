package willow.train.hexie.ui.menu;

import net.minecraft.ChatFormatting;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.CarriageBoardItemView;
import willow.train.hexie.bridge.ui.MenuBridge.CarriageBoardMenuView;
import willow.train.hexie.bridge.ui.MenuBridge.CarriageBoardSessionView;
import willow.train.hexie.core.board.CarriageBoardAction;
import willow.train.hexie.core.board.CarriageBoardData;
import willow.train.hexie.core.board.CarriageBoardSummary;

/**
 * Server-authoritative editing session for the handheld Carriage Management Board.
 * Works identically for static carriages and assembled Create/Snapshot contraptions.
 */
public final class CarriageBoardMenu extends AbstractContainerMenu implements CarriageBoardMenuView {
    public final InteractionHand hand;
    public final CarriageBoardSummary summary;
    public final CarriageBoardData initialData;
    public final @Nullable CarriageBoardData templateData;
    private final @Nullable CarriageBoardSessionView session;

    public CarriageBoardMenu(int id, Inventory inventory, FriendlyByteBuf buf) {
        super(HexieBridges.menu().menuInit().carriageBoardMenu(), id);
        this.hand = buf.readEnum(InteractionHand.class);
        this.summary = CarriageBoardSummary.readBuf(buf);
        this.initialData = CarriageBoardData.readBuf(buf);
        this.templateData = buf.readBoolean() ? CarriageBoardData.readBuf(buf) : null;
        this.session = null;
    }

    public CarriageBoardMenu(int id, Inventory inventory, InteractionHand hand, CarriageBoardSessionView session) {
        super(HexieBridges.menu().menuInit().carriageBoardMenu(), id);
        this.hand = hand;
        this.session = session;
        this.summary = session.summary();
        this.initialData = session.initialData();
        this.templateData = CarriageBoardData.readItemTemplate(inventory.player.getItemInHand(hand));
    }

    public static boolean open(ServerPlayer player, InteractionHand hand, CarriageBoardSessionView session) {
        if (session == null || !session.stillValid(player)) return false;
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof CarriageBoardItemView)) return false;
        CarriageBoardData template = CarriageBoardData.readItemTemplate(stack);
        player.openMenu(
                new SimpleMenuProvider(
                        (id, inv, p) -> new CarriageBoardMenu(id, inv, hand, session),
                        Component.translatable("gui.hexie.carriage_board.title")),
                buf -> {
                    buf.writeEnum(hand);
                    session.summary().writeBuf(buf);
                    session.initialData().writeBuf(buf);
                    buf.writeBoolean(template != null);
                    if (template != null) template.writeBuf(buf);
                });
        return true;
    }

    @Override
    public boolean stillValid(Player player) {
        if (session == null) return true;
        return session.stillValid(player)
                && player.getItemInHand(hand).getItem() instanceof CarriageBoardItemView;
    }

    @Override
    public boolean handleAction(ServerPlayer player, CarriageBoardAction action,
            CarriageBoardData data, int categoryMask) {
        if (session == null || !stillValid(player) || action == null || data == null) return false;
        CarriageBoardData clean = data.sanitized();
        if (action == CarriageBoardAction.SAVE_TEMPLATE) {
            ItemStack held = player.getItemInHand(hand);
            if (!(held.getItem() instanceof CarriageBoardItemView)) return false;
            CarriageBoardData.writeItemTemplate(held, clean);
            player.getInventory().setChanged();
            player.containerMenu.broadcastChanges();
            player.displayClientMessage(
                    Component.translatable("gui.hexie.carriage_board.template_saved")
                            .withStyle(ChatFormatting.GREEN),
                    true);
            return true;
        }
        int updated = session.apply(player, clean, categoryMask);
        if (updated < 0) return false;
        player.displayClientMessage(
                Component.translatable("gui.hexie.carriage_board.applied", updated)
                        .withStyle(updated > 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW),
                true);
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
