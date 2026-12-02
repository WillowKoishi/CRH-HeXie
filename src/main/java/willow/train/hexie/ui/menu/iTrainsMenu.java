package willow.train.hexie.ui.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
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
import willow.train.hexie.bridge.interaction.ToolOpsBridge.iTrainsItemView;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsMenuView;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsSessionView;
import willow.train.hexie.core.itrains.iTrainsAction;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsConsistAction;
import willow.train.hexie.core.itrains.iTrainsConsistResult;
import willow.train.hexie.core.itrains.iTrainsCouplerEnd;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.iTrainsSummary;

/**
 * Server-authoritative editing session for iTrains (handheld Carriage Management Board).
 * Supports single static carriages as well as whole assembled Create/Snapshot trains.
 */
public final class iTrainsMenu extends AbstractContainerMenu implements iTrainsMenuView {
    private static final int MAX_TRAIN_NAME_LEN = 128;

    public final InteractionHand hand;
    public final String trainName;
    public final List<iTrainsCarriage> carriages;
    public final int initialCarriageIndex;
    public final iTrainsSummary summary;
    public final iTrainsData initialData;
    public final @Nullable iTrainsData templateData;
    public final boolean supportsConsistEdit;
    public boolean trainStopped;
    public final boolean hasBoundaryBeforeFirst;
    public final iTrainsCouplerEnd boundaryBeforeFirst;
    public final boolean hasBoundaryAfterLast;
    public final iTrainsCouplerEnd boundaryAfterLast;
    private final @Nullable iTrainsSessionView session;
    private @Nullable Consumer<iTrainsConsistResult> consistResultListener;

    public iTrainsMenu(int id, Inventory inventory, FriendlyByteBuf buf) {
        super(HexieBridges.menu().menuInit().itrainsMenu(), id);
        this.hand = buf.readEnum(InteractionHand.class);
        this.trainName = iTrainsPresets.clean(buf.readUtf(MAX_TRAIN_NAME_LEN), MAX_TRAIN_NAME_LEN).trim();
        int count = Math.max(1, Math.min(iTrainsCarriage.MAX_CARRIAGES, buf.readVarInt()));
        List<iTrainsCarriage> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(iTrainsCarriage.readBuf(buf));
        }
        this.carriages = List.copyOf(list);
        this.initialCarriageIndex = Math.max(0, Math.min(this.carriages.size() - 1, buf.readVarInt()));
        iTrainsCarriage initial = this.carriages.get(this.initialCarriageIndex);
        this.summary = initial.summary();
        this.initialData = initial.initialData();
        this.templateData = buf.readBoolean() ? iTrainsData.readBuf(buf) : null;
        this.supportsConsistEdit = buf.readBoolean();
        this.trainStopped = buf.readBoolean();
        this.hasBoundaryBeforeFirst = buf.readBoolean();
        this.boundaryBeforeFirst = this.hasBoundaryBeforeFirst ? iTrainsCouplerEnd.readBuf(buf) : iTrainsCouplerEnd.NONE;
        this.hasBoundaryAfterLast = buf.readBoolean();
        this.boundaryAfterLast = this.hasBoundaryAfterLast ? iTrainsCouplerEnd.readBuf(buf) : iTrainsCouplerEnd.NONE;
        this.session = null;
    }

    public iTrainsMenu(int id, Inventory inventory, InteractionHand hand, iTrainsSessionView session) {
        super(HexieBridges.menu().menuInit().itrainsMenu(), id);
        this.hand = hand;
        this.session = session;
        this.trainName = iTrainsPresets.clean(session.trainName(), MAX_TRAIN_NAME_LEN).trim();
        List<iTrainsCarriage> list = session.carriages();
        this.carriages = list == null || list.isEmpty()
                ? List.of(new iTrainsCarriage(0, session.summary(), session.initialData()))
                : List.copyOf(list);
        this.initialCarriageIndex = Math.max(0, Math.min(this.carriages.size() - 1, session.initialCarriageIndex()));
        iTrainsCarriage initial = this.carriages.get(this.initialCarriageIndex);
        this.summary = initial.summary();
        this.initialData = initial.initialData();
        this.templateData = iTrainsData.readItemTemplate(inventory.player.getItemInHand(hand));
        this.supportsConsistEdit = session.supportsConsistEdit();
        this.trainStopped = session.trainStopped();
        this.hasBoundaryBeforeFirst = session.hasBoundaryBeforeFirst();
        this.boundaryBeforeFirst = this.hasBoundaryBeforeFirst ? session.boundaryBeforeFirst() : iTrainsCouplerEnd.NONE;
        this.hasBoundaryAfterLast = session.hasBoundaryAfterLast();
        this.boundaryAfterLast = this.hasBoundaryAfterLast ? session.boundaryAfterLast() : iTrainsCouplerEnd.NONE;
    }

    public static boolean open(ServerPlayer player, InteractionHand hand, iTrainsSessionView session) {
        if (session == null || !session.stillValid(player)) return false;
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof iTrainsItemView)) return false;
        String cleanTrainName = iTrainsPresets.clean(session.trainName(), MAX_TRAIN_NAME_LEN).trim();
        iTrainsData template = iTrainsData.readItemTemplate(stack);
        List<iTrainsCarriage> raw = session.carriages();
        List<iTrainsCarriage> carriages = raw == null || raw.isEmpty()
                ? List.of(new iTrainsCarriage(0, session.summary(), session.initialData()))
                : List.copyOf(raw);
        int initIdx = Math.max(0, Math.min(carriages.size() - 1, session.initialCarriageIndex()));
        boolean supportsEdit = session.supportsConsistEdit();
        boolean stopped = session.trainStopped();
        boolean hasLeftBound = session.hasBoundaryBeforeFirst();
        iTrainsCouplerEnd leftBound = hasLeftBound ? session.boundaryBeforeFirst() : iTrainsCouplerEnd.NONE;
        boolean hasRightBound = session.hasBoundaryAfterLast();
        iTrainsCouplerEnd rightBound = hasRightBound ? session.boundaryAfterLast() : iTrainsCouplerEnd.NONE;
        player.openMenu(
                new SimpleMenuProvider(
                        (id, inv, p) -> new iTrainsMenu(id, inv, hand, session),
                        Component.translatable("gui.hexie.itrains.title")),
                buf -> {
                    buf.writeEnum(hand);
                    buf.writeUtf(cleanTrainName, MAX_TRAIN_NAME_LEN);
                    buf.writeVarInt(carriages.size());
                    for (iTrainsCarriage entry : carriages) {
                        entry.writeBuf(buf);
                    }
                    buf.writeVarInt(initIdx);
                    buf.writeBoolean(template != null);
                    if (template != null) template.writeBuf(buf);
                    buf.writeBoolean(supportsEdit);
                    buf.writeBoolean(stopped);
                    buf.writeBoolean(hasLeftBound);
                    if (hasLeftBound) leftBound.writeBuf(buf);
                    buf.writeBoolean(hasRightBound);
                    if (hasRightBound) rightBound.writeBuf(buf);
                });
        return true;
    }

    public void setConsistResultListener(@Nullable Consumer<iTrainsConsistResult> listener) {
        this.consistResultListener = listener;
    }

    public boolean isAssembledTrain() {
        return summary.contraption();
    }

    @Override
    public boolean stillValid(Player player) {
        if (session == null) return true;
        return session.stillValid(player)
                && player.getItemInHand(hand).getItem() instanceof iTrainsItemView;
    }

    @Override
    public boolean handleAction(ServerPlayer player, int carriageIndex, iTrainsAction action,
            iTrainsData data, int categoryMask) {
        if (session == null || !stillValid(player) || action == null || data == null) return false;
        iTrainsData clean = data.sanitized();
        if (action == iTrainsAction.SAVE_TEMPLATE) {
            ItemStack held = player.getItemInHand(hand);
            if (!(held.getItem() instanceof iTrainsItemView)) return false;
            iTrainsData.writeItemTemplate(held, clean);
            player.getInventory().setChanged();
            player.containerMenu.broadcastChanges();
            player.displayClientMessage(
                    Component.translatable("gui.hexie.itrains.template_saved")
                            .withStyle(ChatFormatting.GREEN),
                    true);
            return true;
        }
        int updated = session.apply(player, carriageIndex, clean, categoryMask);
        if (updated < 0) return false;
        Component msg = carriages.size() > 1
                ? Component.translatable("gui.hexie.itrains.applied_car", carriageIndex + 1, updated)
                : Component.translatable("gui.hexie.itrains.applied", updated);
        player.displayClientMessage(
                msg.copy().withStyle(updated > 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW),
                true);
        return true;
    }

    @Override
    public boolean handleConsistAction(ServerPlayer player, iTrainsConsistAction action,
            int fromIndex, int toIndex) {
        if (session == null || action == null) return false;
        iTrainsConsistResult result = switch (action) {
            case REORDER -> session.reorderCarriage(player, fromIndex, toIndex);
            case FLIP_180 -> session.flipCarriage180(player, fromIndex);
        };
        this.trainStopped = result.trainStopped();
        HexieBridges.sync().sendiTrainsConsistResultToPlayer(player, this.containerId, result);
        player.displayClientMessage(
                result.message().copy().withStyle(result.success() ? ChatFormatting.GREEN : ChatFormatting.RED),
                true);
        return result.success();
    }

    @Override
    public void applyConsistResult(iTrainsConsistResult result) {
        if (result == null) return;
        this.trainStopped = result.trainStopped();
        if (consistResultListener != null) {
            consistResultListener.accept(result);
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
