package willow.train.hexie.ui.carriage25;

import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.RegisterEvent;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.ColoredBrushView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceEditor;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;

/** Container menu for editing 25G DC600V end-face parameters, A1-A5 overhaul record, and emblem color. */
@EventBusSubscriber(modid = HexieConstants.MOD_ID)
public final class Carriage25EndFaceMenu extends AbstractContainerMenu implements Carriage25EndFaceEditor.MarkingsMenuTarget {
    public static final DeferredHolder<MenuType<?>, MenuType<Carriage25EndFaceMenu>> TYPE = DeferredHolder.create(
            Registries.MENU, HexieConstants.asResource("carriage25g_endface_markings"));
    private static final Component TITLE = Component.translatable("gui.hexie.carriage25g_endface.title");

    public final Carriage25EndFaceMarkings initial;
    private final Predicate<Player> validCheck;
    private final BiConsumer<ServerPlayer, Carriage25EndFaceMarkings> applyCallback;

    public Carriage25EndFaceMenu(int id, Inventory inventory, FriendlyByteBuf buf) {
        super(TYPE.get(), id);
        this.initial = Carriage25EndFaceMarkings.readBuf(buf);
        this.validCheck = p -> true;
        this.applyCallback = null;
    }

    private Carriage25EndFaceMenu(int id, Carriage25EndFaceMarkings initial,
                                  Predicate<Player> validCheck,
                                  BiConsumer<ServerPlayer, Carriage25EndFaceMarkings> applyCallback) {
        super(TYPE.get(), id);
        this.initial = initial;
        this.validCheck = validCheck;
        this.applyCallback = applyCallback;
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.MENU, helper -> helper.register(TYPE.getId(),
                IMenuTypeExtension.create(Carriage25EndFaceMenu::new)));
    }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> Carriage25EndFaceEditor.registerOpener(Carriage25EndFaceMenu::open));
    }

    private static void open(ServerPlayer player, Carriage25EndFaceMarkings initial,
                             Predicate<Player> validCheck,
                             BiConsumer<ServerPlayer, Carriage25EndFaceMarkings> applyCallback) {
        player.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new Carriage25EndFaceMenu(id, initial, validCheck, applyCallback), TITLE),
                initial::writeBuf);
    }

    @Override public boolean stillValid(Player player) {
        if (!(player.getMainHandItem().getItem() instanceof ColoredBrushView)
                && !(player.getOffhandItem().getItem() instanceof ColoredBrushView)) return false;
        return validCheck == null || validCheck.test(player);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    @Override public void applyMarkings(ServerPlayer player, Carriage25EndFaceMarkings markings) {
        if (applyCallback != null) applyCallback.accept(player, markings);
    }
}
