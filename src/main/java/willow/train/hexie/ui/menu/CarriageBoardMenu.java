package willow.train.hexie.ui.menu;

import java.util.ArrayList;
import java.util.List;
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
import willow.train.hexie.core.board.CarriageBoardCarriage;
import willow.train.hexie.core.board.CarriageBoardData;
import willow.train.hexie.core.board.CarriageBoardSummary;

/**
 * Server-authoritative editing session for the handheld Carriage Management Board.
 * Supports single static carriages as well as whole assembled Create/Snapshot trains.
 */
public final class CarriageBoardMenu extends AbstractContainerMenu implements CarriageBoardMenuView {
    public final InteractionHand hand;
    public final List<CarriageBoardCarriage> carriages;
    public final int initialCarriageIndex;
    public final CarriageBoardSummary summary;
    public final CarriageBoardData initialData;
    public final @Nullable CarriageBoardData templateData;
    private final @Nullable CarriageBoardSessionView session;

    public CarriageBoardMenu(int id, Inventory inventory, FriendlyByteBuf buf) {
        super(HexieBridges.menu().menuInit().carriageBoardMenu(), id);
        this.hand = buf.readEnum(InteractionHand.class);
        int count = Math.max(1, Math.min(CarriageBoardCarriage.MAX_CARRIAGES, buf.readVarInt()));
        List<CarriageBoardCarriage> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(CarriageBoardCarriage.readBuf(buf));
        }
        this.carriages = List.copyOf(list);
        this.initialCarriageIndex = Math.max(0, Math.min(this.carriages.size() - 1, buf.readVarInt()));
        CarriageBoardCarriage initial = this.carriages.get(this.initialCarriageIndex);
        this.summary = initial.summary();
        this.initialData = initial.initialData();
        this.templateData = buf.readBoolean() ? CarriageBoardData.readBuf(buf) : null;
        this.session = null;
    }

    public CarriageBoardMenu(int id, Inventory inventory, InteractionHand hand, CarriageBoardSessionView session) {
        super(HexieBridges.menu().menuInit().carriageBoardMenu(), id);
        this.hand = hand;
        this.session = session;
        List<CarriageBoardCarriage> list = session.carriages();
        this.carriages = list == null || list.isEmpty()
                ? List.of(new CarriageBoardCarriage(0, session.summary(), session.initialData()))
                : List.copyOf(list);
        this.initialCarriageIndex = Math.max(0, Math.min(this.carriages.size() - 1, session.initialCarriageIndex()));
        CarriageBoardCarriage initial = this.carriages.get(this.initialCarriageIndex);
        this.summary = initial.summary();
        this.initialData = initial.initialData();
        this.templateData = CarriageBoardData.readItemTemplate(inventory.player.getItemInHand(hand));
    }

    public static boolean open(ServerPlayer player, InteractionHand hand, CarriageBoardSessionView session) {
        if (session == null || !session.stillValid(player)) return false;
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof CarriageBoardItemView)) return false;
        CarriageBoardData template = CarriageBoardData.readItemTemplate(stack);
        List<CarriageBoardCarriage> raw = session.carriages();
        List<CarriageBoardCarriage> carriages = raw == null || raw.isEmpty()
                ? List.of(new CarriageBoardCarriage(0, session.summary(), session.initialData()))
                : List.copyOf(raw);
        int initIdx = Math.max(0, Math.min(carriages.size() - 1, session.initialCarriageIndex()));
        player.openMenu(
                new SimpleMenuProvider(
                        (id, inv, p) -> new CarriageBoardMenu(id, inv, hand, session),
                        Component.translatable("gui.hexie.carriage_board.title")),
                buf -> {
                    buf.writeEnum(hand);
                    buf.writeVarInt(carriages.size());
                    for (CarriageBoardCarriage entry : carriages) {
                        entry.writeBuf(buf);
                    }
                    buf.writeVarInt(initIdx);
                    buf.writeBoolean(template != null);
                    if (template != null) template.writeBuf(buf);
                });
        return true;
    }

    public boolean isAssembledTrain() {
        return summary.contraption();
    }

    @Override
    public boolean stillValid(Player player) {
        if (session == null) return true;
        return session.stillValid(player)
                && player.getItemInHand(hand).getItem() instanceof CarriageBoardItemView;
    }

    @Override
    public boolean handleAction(ServerPlayer player, int carriageIndex, CarriageBoardAction action,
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
        int updated = session.apply(player, carriageIndex, clean, categoryMask);
        if (updated < 0) return false;
        Component msg = carriages.size() > 1
                ? Component.translatable("gui.hexie.carriage_board.applied_car", carriageIndex + 1, updated)
                : Component.translatable("gui.hexie.carriage_board.applied", updated);
        player.displayClientMessage(
                msg.copy().withStyle(updated > 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW),
                true);
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
