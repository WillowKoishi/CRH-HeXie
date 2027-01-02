package willow.train.hexie.mc.neoforge1211.station;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Dining supplies and meals. Only the basin and steamer mechanics depend on Create. */
public final class DiningItems {
    private static final DeferredRegister.Items ITEMS = NeoForgeStationRegistries.ITEMS;

    private static final DeferredItem<Item> MEAL_BOX = ITEMS.registerSimpleItem("meal_box");
    private static final DeferredItem<Item> ROUND_MEAL_BOX = ITEMS.registerSimpleItem("round_meal_box");
    private static final DeferredItem<Item> WHITE_CAN = ITEMS.registerSimpleItem("white_can");
    public static final DeferredItem<Item> SALT = ITEMS.registerSimpleItem("salt");
    public static final DeferredItem<Item> MSG = ITEMS.registerSimpleItem("msg");
    public static final DeferredItem<Item> RAW_BAOZI =
            ITEMS.register("raw_baozi", () -> new WithHint(new Item.Properties()));
    public static final DeferredItem<Item> MANTOU = food("mantou", 5, 0.6f, true);
    public static final DeferredItem<Item> BAOZI = food("baozi", 8, 0.8f, true);
    public static final DeferredItem<Item> BOILED_EGG = food("boiled_egg", 4, 0.5f, true);
    public static final DeferredItem<Item> SPICED_EGG = food("six_spice_egg", 6, 0.7f, true);
    public static final DeferredItem<Item> CENTURY_EGG = food("century_egg", 5, 0.6f, true);

    public static final DeferredItem<NoodleFork> FORK = ITEMS.register("noodle_fork", NoodleFork::new);
    public static final DeferredItem<Item> EMPTY_CUP = ITEMS.registerSimpleItem("empty_noodle_cup");
    public static final DeferredItem<NoodleItem> BRAISED = ITEMS.register("braised_beef_noodles",
            () -> new NoodleItem(willow.train.hexie.base.space.payload.TableMealData.Flavor.BRAISED));
    public static final DeferredItem<NoodleItem> SPICY = ITEMS.register("spicy_beef_noodles",
            () -> new NoodleItem(willow.train.hexie.base.space.payload.TableMealData.Flavor.SPICY));
    public static final DeferredItem<NoodleItem> MUSHROOM = ITEMS.register("mushroom_chicken_noodles",
            () -> new NoodleItem(willow.train.hexie.base.space.payload.TableMealData.Flavor.MUSHROOM));

    private DiningItems() {}

    static void register() {
        ITEMS.registerSimpleItem("plastic_sheet");
        ITEMS.registerSimpleItem("minced_pork");
        ITEMS.registerSimpleItem("uncooked_seven_treasure_porridge");
        ITEMS.registerSimpleItem("uncooked_century_egg_congee");
        food("yuzhongyu_sausage", 4, 0.5f, false);
        food("dried_radish", 2, 0.3f, false);
        meal("fried_instant_noodles", 9, () -> Items.BOWL);
        meal("breakfast_box_a", 16, MEAL_BOX);
        meal("breakfast_box_b", 12, MEAL_BOX);
        meal("seven_treasure_porridge", 8, WHITE_CAN);
        meal("century_egg_congee", 9, ROUND_MEAL_BOX);
    }

    private static DeferredItem<Item> food(String id, int nutrition, float saturation, boolean hint) {
        return ITEMS.register(id, () -> {
            var properties = new Item.Properties().food(new FoodProperties.Builder()
                    .nutrition(nutrition).saturationModifier(saturation).build());
            return hint ? new WithHint(properties) : new Item(properties);
        });
    }

    private static void meal(String id, int nutrition, Supplier<Item> container) {
        ITEMS.register(id, () -> new Item(new Item.Properties().stacksTo(16).food(new FoodProperties.Builder()
                .nutrition(nutrition).saturationModifier(0.8f).usingConvertsTo(container.get()).build())));
    }

    private static final class WithHint extends Item {
        WithHint(Properties properties) {
            super(properties);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable(getDescriptionId() + ".tooltip").withStyle(ChatFormatting.GRAY));
        }
    }
}
