package willow.train.hexie.mc.forge1201.running;

import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;

/** Native MC 1.20.1 Forge Z3 running gear registrations (mirror-symmetric with NeoForge 1.21.1). */
public final class ForgeRunningRegistries {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, HexieCore.MOD_ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, HexieCore.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, HexieCore.MOD_ID);

    public static final RegistryObject<StandaloneBogeyBlock> STANDALONE_BOGEY =
            BLOCKS.register("hx_standard_bogey", () -> new StandaloneBogeyBlock(
                    BlockBehaviour.Properties.of().strength(4.0f, 6.0f).sound(SoundType.METAL).noOcclusion()));
    public static final RegistryObject<Item> STANDALONE_BOGEY_ITEM =
            ITEMS.register("hx_standard_bogey", () -> new BlockItem(STANDALONE_BOGEY.get(), new Item.Properties()));

    public static final RegistryObject<UniversalCouplerBlock> UNIVERSAL_COUPLER =
            BLOCKS.register("universal_coupler", () -> new UniversalCouplerBlock(
                    BlockBehaviour.Properties.of().strength(3.0f, 6.0f).sound(SoundType.METAL).noOcclusion()));
    public static final RegistryObject<Item> UNIVERSAL_COUPLER_ITEM =
            ITEMS.register("universal_coupler", () -> new BlockItem(UNIVERSAL_COUPLER.get(), new Item.Properties()));

    public static final RegistryObject<HarmonyWrenchItem> HARMONY_WRENCH =
            ITEMS.register("harmony_wrench", () -> new HarmonyWrenchItem(new Item.Properties().stacksTo(1)));

    public static final RegistryObject<BlockEntityType<StandaloneBogeyBlockEntity>> STANDALONE_BOGEY_BE =
            BLOCK_ENTITIES.register("hx_standard_bogey", () -> BlockEntityType.Builder.of(
                    StandaloneBogeyBlockEntity::new, STANDALONE_BOGEY.get()).build(null));

    public static final RegistryObject<BlockEntityType<UniversalCouplerBlockEntity>> UNIVERSAL_COUPLER_BE =
            BLOCK_ENTITIES.register("universal_coupler", () -> BlockEntityType.Builder.of(
                    UniversalCouplerBlockEntity::new, UNIVERSAL_COUPLER.get()).build(null));

    public static final RegistryObject<MenuType<BogeySelectionMenu>> BOGEY_SELECTION_MENU =
            MENUS.register("bogey_selection", () -> IForgeMenuType.create(BogeySelectionMenu::new));

    private ForgeRunningRegistries() {}

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
    }
}
