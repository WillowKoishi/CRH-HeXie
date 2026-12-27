package willow.train.hexie.compat.create.console;

import com.simibubi.create.foundation.gui.menu.GhostItemMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.mc.neoforge1211.customconsole.CustomConsoleNetwork;
import willow.train.hexie.mc.neoforge1211.customconsole.CustomDrivingConsoleBlockEntity;

/**
 * Native Create {@link GhostItemMenu} mirroring {@code LinkedControllerMenu} for configuring a
 * Wireless Redstone Link dual-frequency pair alongside the Minecraft player inventory.
 *
 * <p>Uses Create's own {@code GhostItemMenu} interaction logic (click, right-click clear, shift-click,
 * JEI ghost-drag, {@code IClearableMenu} / {@code ClearMenuPacket}) and exact {@code LinkedControllerMenu}
 * slot coordinates ({@code addPlayerSlots(8, 131)} + frequency slots at {@code (12, 34)} and {@code (12, 52)}).</p>
 */
public final class CreateFrequencyPickerMenu extends GhostItemMenu<CreateFrequencyPickerMenu.Target> {
    public record Target(
            BlockPos consolePos,
            String controlUid,
            int notchIndex,
            int bindingIndex,
            String item1,
            String item2
    ) {}

    private boolean committed = false;

    public CreateFrequencyPickerMenu(int id, Inventory inv, RegistryFriendlyByteBuf extraData) {
        super(CreateTrackRegistries.CUSTOM_CONSOLE_CREATE_FREQ_MENU.get(), id, inv, extraData);
    }

    public CreateFrequencyPickerMenu(int id, Inventory inv, Target target) {
        super(CreateTrackRegistries.CUSTOM_CONSOLE_CREATE_FREQ_MENU.get(), id, inv, target);
    }

    @Override
    protected Target createOnClient(RegistryFriendlyByteBuf extraData) {
        return new Target(
                extraData.readBlockPos(),
                extraData.readUtf(64),
                extraData.readInt(),
                extraData.readInt(),
                extraData.readUtf(128),
                extraData.readUtf(128));
    }

    @Override
    protected ItemStackHandler createGhostInventory() {
        ItemStackHandler handler = new ItemStackHandler(2);
        if (contentHolder != null) {
            handler.setStackInSlot(0, resolveStack(contentHolder.item1()));
            handler.setStackInSlot(1, resolveStack(contentHolder.item2()));
        }
        return handler;
    }

    @Override
    protected boolean allowRepeats() {
        // Matches LinkedControllerMenu: Redstone Link allows the same item in both Frequency #1 and Frequency #2.
        return true;
    }

    @Override
    protected void addSlots() {
        // Player inventory MUST be added first (indices 0..35) to match GhostItemMenu's slot index contract
        // and LinkedControllerMenu's exact coordinates.
        addPlayerSlots(8, 131);

        // Native LinkedControllerMenu Column 0 frequency pair: Frequency #1 (top) and Frequency #2 (bottom)
        addSlot(new SlotItemHandler(ghostInventory, 0, 12, 34));
        addSlot(new SlotItemHandler(ghostInventory, 1, 12, 52));
    }

    @Override
    public boolean stillValid(Player player) {
        if (contentHolder == null) return false;
        if (player.level().isClientSide) return true;
        BlockPos pos = contentHolder.consolePos();
        return player.isAlive() && !player.isSpectator()
                && player.level().isLoaded(pos)
                && player.level().getBlockEntity(pos) instanceof CustomDrivingConsoleBlockEntity;
    }

    @Override
    protected void saveData(Target target) {
        if (target == null || committed || player == null || player.level().isClientSide) return;
        if (!(player instanceof ServerPlayer sp)) return;
        committed = true;
        BlockPos pos = target.consolePos();
        if (sp.serverLevel().isLoaded(pos)
                && sp.serverLevel().getBlockEntity(pos) instanceof CustomDrivingConsoleBlockEntity be) {
            String id1 = encodeStackId(ghostInventory.getStackInSlot(0));
            String id2 = encodeStackId(ghostInventory.getStackInSlot(1));
            be.updateCreateFrequencyBinding(
                    target.controlUid(), target.notchIndex(), target.bindingIndex(), id1, id2);
            CustomConsoleNetwork.sendReopenEditor(sp, pos, target.controlUid());
        }
    }

    private static ItemStack resolveStack(String itemId) {
        if (itemId == null || itemId.isBlank()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rl == null) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.get(rl);
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, 1);
    }

    private static String encodeStackId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        ResourceLocation rl = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return rl == null || stack.getItem() == Items.AIR ? "" : rl.toString();
    }
}
