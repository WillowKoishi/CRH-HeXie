package willow.train.hexie.mc.forge1201.signage;

import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.network.NetworkHooks;
import willow.train.hexie.signage.PassengerCarriageNumber;

/** Menu for editing the 2-digit local electronic carriage number on a display host. */
public final class CarriageNumberMenu extends AbstractContainerMenu {
    public final String initialNumber;
    private final Predicate<Player> valid;
    private final Consumer<String> apply;

    public CarriageNumberMenu(int id, Inventory inv, FriendlyByteBuf buf) {
        super(ForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), id);
        this.initialNumber = PassengerCarriageNumber.sanitize(buf.readUtf(PassengerCarriageNumber.MAX_DIGITS));
        this.valid = player -> true;
        this.apply = value -> {};
    }

    public CarriageNumberMenu(int id, String initialNumber, Predicate<Player> valid, Consumer<String> apply) {
        super(ForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), id);
        this.initialNumber = PassengerCarriageNumber.sanitize(initialNumber);
        this.valid = valid;
        this.apply = apply;
    }

    public static boolean openStatic(ServerPlayer player, BlockEntity blockEntity) {
        if (!(blockEntity instanceof PassengerDisplayHost host) || blockEntity.isRemoved()) return false;
        BlockPos pos = blockEntity.getBlockPos();
        String initial = host.carriageNumber();
        NetworkHooks.openScreen(player, new SimpleMenuProvider(
                (id, inv, p) -> new CarriageNumberMenu(id, initial,
                        pl -> !blockEntity.isRemoved()
                                && pl.level().getBlockEntity(pos) == blockEntity
                                && pl.distanceToSqr(pos.getCenter()) <= 64.0
                                && pl.mayBuild() && !pl.isSpectator(),
                        host::setCarriageNumber),
                Component.translatable("gui.hexie.carriage_number.title")),
                buf -> buf.writeUtf(initial, PassengerCarriageNumber.MAX_DIGITS));
        return true;
    }

    public void commit(Player player, String number) {
        if (!PassengerCarriageNumber.valid(number) || !stillValid(player)) return;
        apply.accept(number);
    }

    @Override
    public boolean stillValid(Player player) {
        return valid.test(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
