package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.network.NetworkHooks;

/** Menu for placing or editing a custom {@link PanelText} label on a {@link VehicleMarkingPartEntity}. */
public final class PanelTextMenu extends AbstractContainerMenu {
    public final BlockPos pos;
    public final int slot;
    public final PanelText initial;
    public final BlockState panelState;
    private final InteractionHand consumeHand;
    private final boolean contentOnly;

    public PanelTextMenu(int id, Inventory inv, FriendlyByteBuf buf) {
        super(ForgeSignageRegistries.PANEL_TEXT_MENU.get(), id);
        this.pos = buf.readBlockPos();
        this.slot = Math.max(0, Math.min(1, buf.readInt()));
        this.initial = new PanelText(buf);
        this.panelState = Block.stateById(buf.readInt());
        this.contentOnly = buf.readBoolean();
        this.consumeHand = null;
    }

    public PanelTextMenu(int id, BlockPos pos, int slot, PanelText initial,
                         BlockState panelState, InteractionHand consumeHand, boolean contentOnly) {
        super(ForgeSignageRegistries.PANEL_TEXT_MENU.get(), id);
        this.pos = pos;
        this.slot = Math.max(0, Math.min(1, slot));
        this.initial = initial == null ? PanelText.EMPTY : initial;
        this.panelState = panelState == null ? Blocks.AIR.defaultBlockState() : panelState;
        this.consumeHand = consumeHand;
        this.contentOnly = contentOnly;
    }

    public boolean contentOnly() {
        return contentOnly;
    }

    public static void open(ServerPlayer player, VehicleMarkingPartEntity entity, int slot, InteractionHand hand) {
        int clampedSlot = Math.max(0, Math.min(1, slot));
        PanelText current = entity.panelText(clampedSlot);
        BlockState state = entity.getBlockState();
        NetworkHooks.openScreen(player, new SimpleMenuProvider(
                (id, inv, p) -> new PanelTextMenu(id, entity.getBlockPos(), clampedSlot, current, state, hand, false),
                Component.translatable("gui.hexie.panel_text.title")),
                buf -> {
                    buf.writeBlockPos(entity.getBlockPos());
                    buf.writeInt(clampedSlot);
                    current.write(buf);
                    buf.writeInt(Block.getId(state));
                    buf.writeBoolean(false);
                });
    }

    public void commit(ServerPlayer player, PanelText updated) {
        if (!stillValid(player) || updated == null) return;
        if (!(player.level().getBlockEntity(pos) instanceof VehicleMarkingPartEntity entity)) return;
        PanelText applied = contentOnly
                ? new PanelText(updated.text(), updated.size(), initial.x(), initial.y(), updated.font(), updated.spacing())
                : updated;
        if (contentOnly && applied.text().isBlank()) return;
        boolean wasEmpty = entity.panelText(slot).text().isEmpty();
        entity.setPanelText(slot, applied);
        if (wasEmpty && !applied.text().isEmpty() && consumeHand != null && !player.getAbilities().instabuild) {
            ItemStack held = player.getItemInHand(consumeHand);
            if (held.is(ForgeSignageRegistries.PANEL_TEXT.get())) {
                held.shrink(1);
            }
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return player.level().getBlockEntity(pos) instanceof VehicleMarkingPartEntity entity
                && !entity.isRemoved()
                && player.distanceToSqr(pos.getCenter()) <= 64.0
                && player.mayBuild() && !player.isSpectator();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
