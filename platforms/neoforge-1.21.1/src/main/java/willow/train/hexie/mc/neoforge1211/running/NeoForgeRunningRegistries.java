package willow.train.hexie.mc.neoforge1211.running;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Native MC 1.21.1 NeoForge Z3 running gear registrations:
 * all 16 built-in standalone bogeys across the 4 original BE family IDs
 * ({@code hexie:hx_standard_bogey}, {@code hexie:df11g_bogey}, {@code hexie:ss7d_bogey},
 * {@code hexie:crh_bogey}), couplers ({@code hexie:coupler}), rescue adapter,
 * Harmony Wrench (with weapon attributes &amp; legacy aliases), and 3D bogey selection menu.
 *
 * <p>Per V3 Confirmed Baseline §4, pure HeXie registers ZERO physical track blocks;
 * external railway backends feed Z1 via API-2 {@code ExternalTrackSink}.
 */
public final class NeoForgeRunningRegistries {
    public enum BogeyFamily {
        STANDARD,
        DF11G,
        SS7D,
        CRH
    }

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HexieCore.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, HexieCore.MOD_ID);

    private static final Map<BogeyFamily, List<Supplier<? extends Block>>> BOGEY_BLOCKS_BY_FAMILY = new EnumMap<>(BogeyFamily.class);
    static {
        for (BogeyFamily f : BogeyFamily.values()) {
            BOGEY_BLOCKS_BY_FAMILY.put(f, new CopyOnWriteArrayList<>());
        }
    }
    private static final List<Supplier<? extends Block>> COUPLER_BLOCKS = new CopyOnWriteArrayList<>();

    // --- 16 Internal Bogey Model Host Blocks (no standalone BlockItem; players use hexie:bogey_tool) ---
    public static final DeferredBlock<StandaloneBogeyBlock> STANDALONE_BOGEY =
            registerBogey("hx_standard_bogey", MapColor.PODZOL, BuiltinBogeyModel.CW2, BogeyFamily.STANDARD);

    public static final DeferredBlock<StandaloneBogeyBlock> DF11G_BOGEY =
            registerBogey("df11g_bogey", MapColor.PODZOL, BuiltinBogeyModel.DF11G, BogeyFamily.DF11G);
    public static final DeferredBlock<StandaloneBogeyBlock> SS7D_FRONT_BOGEY =
            registerBogey("ss7d_front_bogey", MapColor.METAL, BuiltinBogeyModel.SS7D_FRONT, BogeyFamily.SS7D);
    public static final DeferredBlock<StandaloneBogeyBlock> DF11G_BACKWARD_BOGEY =
            registerBogey("df11g_backward_bogey", MapColor.PODZOL, BuiltinBogeyModel.DF11G_BACKWARD, BogeyFamily.DF11G);
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_BOGEY =
            registerBogey("pk209p_bogey", MapColor.PODZOL, BuiltinBogeyModel.PK209P, BogeyFamily.STANDARD);
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_NO_MOTOR_BOGEY =
            registerBogey("pk209p_no_motor_bogey", MapColor.PODZOL, BuiltinBogeyModel.PK209P_NO_MOTOR, BogeyFamily.STANDARD);
    public static final DeferredBlock<StandaloneBogeyBlock> PK209P_BACKWARD_BOGEY =
            registerBogey("pk209p_backward_bogey", MapColor.PODZOL, BuiltinBogeyModel.PK209P_BACKWARD, BogeyFamily.STANDARD);
    public static final DeferredBlock<StandaloneBogeyBlock> SW220K_BOGEY =
            registerBogey("sw220k_bogey", MapColor.PODZOL, BuiltinBogeyModel.SW220K, BogeyFamily.STANDARD);
    public static final DeferredBlock<StandaloneBogeyBlock> SW220K_BACKWARD_BOGEY =
            registerBogey("sw220k_backward_bogey", MapColor.PODZOL, BuiltinBogeyModel.SW220K_BACKWARD, BogeyFamily.STANDARD);
    public static final DeferredBlock<StandaloneBogeyBlock> QJ_BOGEY =
            registerBogey("qj_bogey", MapColor.PODZOL, BuiltinBogeyModel.QJ, BogeyFamily.DF11G);
    public static final DeferredBlock<StandaloneBogeyBlock> QJ_BACKWARD_BOGEY =
            registerBogey("qj_backward_bogey", MapColor.PODZOL, BuiltinBogeyModel.QJ_BACKWARD, BogeyFamily.DF11G);
    public static final DeferredBlock<StandaloneBogeyBlock> SW160_BOGEY =
            registerBogey("sw160_bogey", MapColor.PODZOL, BuiltinBogeyModel.SW160, BogeyFamily.STANDARD);
    public static final DeferredBlock<StandaloneBogeyBlock> DT206_BOGEY =
            registerBogey("dt206_bogey", MapColor.METAL, BuiltinBogeyModel.DT206, BogeyFamily.CRH);
    public static final DeferredBlock<StandaloneBogeyBlock> SKTB200_BOGEY =
            registerBogey("sktb200_bogey", MapColor.METAL, BuiltinBogeyModel.SKTB200, BogeyFamily.CRH);
    public static final DeferredBlock<StandaloneBogeyBlock> CRH1A_MOTOR_BOGEY =
            registerBogey("crh1a_motor_bogey", MapColor.METAL, BuiltinBogeyModel.CRH1A_MOTOR, BogeyFamily.CRH);
    public static final DeferredBlock<StandaloneBogeyBlock> CRH1A_TRAILER_BOGEY =
            registerBogey("crh1a_trailer_bogey", MapColor.METAL, BuiltinBogeyModel.CRH1A_TRAILER, BogeyFamily.CRH);

    // --- Couplers & Rescue Adapter ---
    public static final DeferredBlock<UniversalCouplerBlock> GENERAL_JANNEY_COUPLER =
            BLOCKS.register("general_janney_coupler", () -> new UniversalCouplerBlock(
                    couplerProps(), "hexie:knuckle", true, true, true, false,
                    "/data/hexie/general_janney_coupler_geometry.json"));
    public static final DeferredItem<BlockItem> GENERAL_JANNEY_COUPLER_ITEM =
            ITEMS.registerSimpleBlockItem(GENERAL_JANNEY_COUPLER);

    public static final DeferredBlock<UniversalCouplerBlock.NoOpenCouplerBlock> SCHARFENBERG_COUPLER =
            BLOCKS.register("scharfenberg_coupler", () -> new UniversalCouplerBlock.NoOpenCouplerBlock(
                    couplerProps(), "hexie:scharfenberg", false,
                    "/data/hexie/scharfenberg_coupler_geometry.json"));
    public static final DeferredItem<BlockItem> SCHARFENBERG_COUPLER_ITEM =
            ITEMS.registerSimpleBlockItem(SCHARFENBERG_COUPLER);

    public static final DeferredItem<RescueCouplerItem> CRH2A_RESCUE_COUPLER =
            ITEMS.register("crh2a_rescue_coupler", () -> new RescueCouplerItem(new Item.Properties().stacksTo(64)));

    // --- Bogey Utility Tool (creates & configures bogeys on any floor block) ---
    public static final DeferredItem<BogeyToolItem> BOGEY_TOOL =
            ITEMS.register("bogey_tool", () -> new BogeyToolItem(new Item.Properties().stacksTo(1)));

    // --- Harmony Wrench (with original AllItemsInit weapon attributes: +7.0 damage, -2.8 speed) ---
    public static final DeferredItem<HarmonyWrenchItem> HARMONY_WRENCH =
            ITEMS.register("harmony_wrench", () -> new HarmonyWrenchItem(new Item.Properties()
                    .stacksTo(1)
                    .attributes(ItemAttributeModifiers.builder()
                            .add(Attributes.ATTACK_DAMAGE,
                                    new AttributeModifier(Item.BASE_ATTACK_DAMAGE_ID, 7.0,
                                            AttributeModifier.Operation.ADD_VALUE),
                                    EquipmentSlotGroup.MAINHAND)
                            .add(Attributes.ATTACK_SPEED,
                                    new AttributeModifier(Item.BASE_ATTACK_SPEED_ID, -2.8,
                                            AttributeModifier.Operation.ADD_VALUE),
                                    EquipmentSlotGroup.MAINHAND)
                            .build())));

    // --- BlockEntities (restoring all 4 original BogeyEntityInit IDs for save compatibility) ---
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StandaloneBogeyBlockEntity>> STANDALONE_BOGEY_BE =
            BLOCK_ENTITIES.register("hx_standard_bogey", () -> buildBogeyBeType(BogeyFamily.STANDARD));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StandaloneBogeyBlockEntity>> DF11G_BOGEY_BE =
            BLOCK_ENTITIES.register("df11g_bogey", () -> buildBogeyBeType(BogeyFamily.DF11G));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StandaloneBogeyBlockEntity>> SS7D_BOGEY_BE =
            BLOCK_ENTITIES.register("ss7d_bogey", () -> buildBogeyBeType(BogeyFamily.SS7D));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StandaloneBogeyBlockEntity>> CRH_BOGEY_BE =
            BLOCK_ENTITIES.register("crh_bogey", () -> buildBogeyBeType(BogeyFamily.CRH));

    private static DeferredBlock<StandaloneBogeyBlock> registerBogey(
            String id, MapColor color, BuiltinBogeyModel model, BogeyFamily family) {
        DeferredBlock<StandaloneBogeyBlock> holder = BLOCKS.register(id, () -> new StandaloneBogeyBlock(
                bogeyProps(color), model.id().toString(), family));
        addBogeyBlock(family, holder);
        return holder;
    }

    private static DeferredBlock<StandaloneBogeyBlock> registerBogeyWithItem(
            String id, MapColor color, BuiltinBogeyModel model, BogeyFamily family) {
        DeferredBlock<StandaloneBogeyBlock> holder = registerBogey(id, color, model, family);
        ITEMS.registerSimpleBlockItem(holder);
        return holder;
    }

    private static BlockEntityType<StandaloneBogeyBlockEntity> buildBogeyBeType(BogeyFamily family) {
        List<Block> valid = new ArrayList<>();
        for (Supplier<? extends Block> s : BOGEY_BLOCKS_BY_FAMILY.get(family)) {
            Block b = s.get();
            if (!valid.contains(b)) {
                valid.add(b);
            }
        }
        return BlockEntityType.Builder.of(
                (pos, state) -> new StandaloneBogeyBlockEntity(bogeyBeType(family), pos, state),
                valid.toArray(Block[]::new)).build(null);
    }

    public static BlockEntityType<StandaloneBogeyBlockEntity> bogeyBeType(BogeyFamily family) {
        return switch (family) {
            case DF11G -> DF11G_BOGEY_BE.get();
            case SS7D -> SS7D_BOGEY_BE.get();
            case CRH -> CRH_BOGEY_BE.get();
            case STANDARD -> STANDALONE_BOGEY_BE.get();
        };
    }

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<UniversalCouplerBlockEntity>> UNIVERSAL_COUPLER_BE =
            BLOCK_ENTITIES.register("coupler", () -> {
                List<Block> valid = new ArrayList<>();
                valid.add(GENERAL_JANNEY_COUPLER.get());
                valid.add(SCHARFENBERG_COUPLER.get());
                for (Supplier<? extends Block> s : COUPLER_BLOCKS) {
                    Block b = s.get();
                    if (!valid.contains(b)) {
                        valid.add(b);
                    }
                }
                return BlockEntityType.Builder.of(UniversalCouplerBlockEntity::new, valid.toArray(Block[]::new)).build(null);
            });

    public static final DeferredHolder<MenuType<?>, MenuType<BogeySelectionMenu>> BOGEY_SELECTION_MENU =
            MENUS.register("bogey_selection", () -> IMenuTypeExtension.create(BogeySelectionMenu::new));

    private NeoForgeRunningRegistries() {}

    public static void addBogeyBlock(Supplier<? extends Block> block) {
        addBogeyBlock(BogeyFamily.STANDARD, block);
    }

    public static void addBogeyBlock(BogeyFamily family, Supplier<? extends Block> block) {
        BOGEY_BLOCKS_BY_FAMILY.get(family == null ? BogeyFamily.STANDARD : family).add(block);
    }

    public static void addCouplerBlock(Supplier<? extends Block> block) { COUPLER_BLOCKS.add(block); }

    public static BlockBehaviour.Properties bogeyProps() {
        return BlockBehaviour.Properties.of().strength(4.0f, 6.0f).sound(SoundType.METAL).noOcclusion();
    }

    public static BlockBehaviour.Properties bogeyProps(MapColor color) {
        return BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(4.0f, 6.0f)
                .requiresCorrectToolForDrops()
                .sound(SoundType.NETHERITE_BLOCK)
                .noOcclusion();
    }

    public static BlockBehaviour.Properties couplerProps() {
        return BlockBehaviour.Properties.of().strength(3.0f, 6.0f).sound(SoundType.METAL).noOcclusion();
    }

    public static void register(IEventBus modBus) {
        // Legacy save-compatibility aliases matching original AllItemsInit
        ITEMS.addAlias(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "floor_switcher"),
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "harmony_wrench"));
        ITEMS.addAlias(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "carriage_board"),
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "itrains"));
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
        BogeyAttachments.register(modBus);
    }
}
