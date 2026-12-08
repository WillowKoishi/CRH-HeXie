package willow.train.hexie.mc.neoforge1211.packs.shared;

import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.mc.neoforge1211.base.ToolTipsItemHelper;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.carbody.DoorModelLocations;
import willow.train.hexie.mc.neoforge1211.carbody.NeoForgeCarbodyRegistries;
import willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceBlock;
import willow.train.hexie.mc.neoforge1211.carbody.TrainDoorBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceItem;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.packs.DrivingConsoleItem;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlock;
import willow.train.hexie.mc.neoforge1211.signage.PanelConversionRegistry;
import willow.train.hexie.mc.neoforge1211.signage.PanelTypes;
import willow.train.hexie.mc.neoforge1211.signage.SlabTypes;
import willow.train.hexie.mc.neoforge1211.signage.UpperPanelTypes;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Shared MC 1.21.1 DeferredRegister containers, exact P0-4 block property factories,
 * and layered pack registration helpers used by all 9 per-pack registrars.
 */
public final class PackRegistrationHelper {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HexieCore.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);

    private PackRegistrationHelper() {}

    // ---- Exact H:\hexie BlockBehaviour.Properties Factories ----

    /** Tool-required non-occluding metal properties (series25 / df11g / cr200j / hxd3d). */
    public static BlockBehaviour.Properties metalProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(1.5f, 3.0f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops()
                .noOcclusion();
    }

    /** Tool-required solid metal properties (without {@code noOcclusion}). */
    public static BlockBehaviour.Properties metalPropsSolid() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(1.5f, 3.0f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }

    /**
     * P0-4 no-tool non-occluding metal properties (NO {@code requiresCorrectToolForDrops()}):
     * used ONLY on the exact original no-tool pack list ({@code carriage25} 8 non-AC, {@code crh1a} 11+2,
     * {@code crh2a} 16+1, {@code ss7d} 7+1).
     */
    public static BlockBehaviour.Properties metalPropsNoTool() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0f)
                .sound(SoundType.METAL)
                .noOcclusion();
    }

    /**
     * P0-4 no-tool solid metal properties (NO {@code requiresCorrectToolForDrops()}, NO {@code noOcclusion()}):
     * verbatim {@code Carriage25Blocks} properties for {@code carriage25g_ac_kld29} &amp; {@code carriage25g_ac_kld40}.
     */
    public static BlockBehaviour.Properties metalPropsNoToolSolid() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0f)
                .sound(SoundType.METAL);
    }

    /**
     * Verbatim {@code LocomotiveFrontBlockRegistration} properties for {@code df11g_front2} &amp; {@code hxd3d_front}:
     * {@code Blocks.GOLD_BLOCK} copy + {@code MapColor.COLOR_BLUE} + {@code noOcclusion()}.
     */
    public static BlockBehaviour.Properties staticFrontProps() {
        return BlockBehaviour.Properties.ofFullCopy(Blocks.GOLD_BLOCK)
                .mapColor(MapColor.COLOR_BLUE)
                .noOcclusion();
    }

    public static BlockBehaviour.Properties copperProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.PLANT)
                .strength(1.5f, 3.0f)
                .sound(SoundType.COPPER)
                .requiresCorrectToolForDrops()
                .noOcclusion();
    }

    public static BlockBehaviour.Properties deepslateProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.STONE)
                .strength(1.5f, 3.0f)
                .sound(SoundType.POLISHED_DEEPSLATE)
                .requiresCorrectToolForDrops();
    }

    /** No-tool seat properties ({@code seat_yz}, {@code seat_rz}, {@code crh2a_driver_seat}, {@code crh2a_cab_seat}). */
    public static BlockBehaviour.Properties seatProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.WOOL)
                .strength(1.5f, 3.0f)
                .sound(SoundType.WOOL)
                .noOcclusion();
    }

    /** Verbatim {@code BlockInit.Seats.driverSeatProperties()} (no tool). */
    public static BlockBehaviour.Properties driverSeatProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_GRAY)
                .strength(1.5f)
                .sound(SoundType.WOOL)
                .noOcclusion();
    }

    /** Verbatim {@code BlockInit.Seats.passengerSeatProperties()} (no tool, {@code seat_yz}/{@code seat_rz}). */
    public static BlockBehaviour.Properties passengerSeatProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.NONE)
                .strength(1.5f, 3.0f)
                .sound(SoundType.STONE)
                .noOcclusion();
    }

    /** Verbatim {@code yz_seat22} properties (keeps {@code requiresCorrectToolForDrops()}). */
    public static BlockBehaviour.Properties hardSeat22Props() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.NONE)
                .strength(1.5f, 3.0f)
                .sound(SoundType.STONE)
                .requiresCorrectToolForDrops()
                .noOcclusion();
    }

    // ---- Layered Block / Item / BE Registration Helpers ----

    /** Registers a block with {@link ToolTipsItemHelper} (multi-block {@code PartBlockItem} + automatic localized tooltips). */
    public static <T extends Block> DeferredBlock<T> reg(String name, Supplier<T> factory) {
        DeferredBlock<T> b = BLOCKS.register(name, factory);
        ITEMS.register(name, () -> new ToolTipsItemHelper(b.get(), new Item.Properties()));
        return b;
    }

    /** Registers a multi-block part with {@link ToolTipsItemHelper} (extends {@code carbody.PartBlockItem}). */
    public static <T extends Block> DeferredBlock<T> regPart(String name, Supplier<T> factory) {
        return reg(name, factory);
    }

    /** Registers a block with a plain {@link BlockItem} (e.g. {@code carriage25g_endface_dc600}). */
    public static <T extends Block> DeferredBlock<T> regBlockItem(String name, Supplier<T> factory) {
        DeferredBlock<T> b = BLOCKS.register(name, factory);
        ITEMS.register(name, () -> new BlockItem(b.get(), new Item.Properties()));
        return b;
    }

    /** Registers a block-only entry with NO item (e.g. {@code isolation_door_25bg}, head floors, door members). */
    public static <T extends Block> DeferredBlock<T> regBlockOnly(String name, Supplier<T> factory) {
        return BLOCKS.register(name, factory);
    }

    /** Alias for {@link #regBlockOnly(String, Supplier)}. */
    public static <T extends Block> DeferredBlock<T> regNoItem(String name, Supplier<T> factory) {
        return regBlockOnly(name, factory);
    }

    /** Registers a locomotive static front block ({@code df11g_front2}, {@code hxd3d_front}) with {@link #staticFrontProps()}. */
    public static <T extends Block> DeferredBlock<T> regStaticFront(
            String name, Function<BlockBehaviour.Properties, T> factory) {
        return reg(name, () -> factory.apply(staticFrontProps()));
    }

    public static <T extends CustomRenderedDoorBlock> DeferredBlock<T> regPartDoor(String name, Supplier<T> factory) {
        DeferredBlock<T> b = regPart(name, factory);
        NeoForgeCarbodyRegistries.addDoorBlock(b);
        return b;
    }

    public static <T extends Block> DeferredBlock<T> regConsole(
            String name, Supplier<T> factory, Supplier<? extends Block> seat) {
        DeferredBlock<T> b = BLOCKS.register(name, factory);
        ITEMS.register(name, () -> new DrivingConsoleItem(b.get(), new Item.Properties(), seat));
        return b;
    }

    /** Registers a custom FreePlace block (e.g. {@code Carriage25AirConditionerBlock}) with {@link FreePlaceItem} and BE registration. */
    public static <T extends Block> DeferredBlock<T> regFreePlace(
            String name, Supplier<T> factory, FreePlaceModel model) {
        DeferredBlock<T> b = BLOCKS.register(name, factory);
        ITEMS.register(name, () -> new FreePlaceItem(b.get(), model, new Item.Properties()));
        NeoForgeCustomRegistries.addFreePlaceBlock(b);
        return b;
    }

    /** Registers a FreePlace AC block using P0-4 {@link #metalPropsNoToolSolid()} and {@code :core} {@link FreePlaceModel}. */
    public static DeferredBlock<FreePlaceBlock> regFreePlaceAc(String name, FreePlaceModel model) {
        return regFreePlace(name, () -> new FreePlaceBlock(metalPropsNoToolSolid(), model.id()), model);
    }

    public static DeferredBlock<StandaloneBogeyBlock> regBogey(String name, BuiltinBogeyModel model) {
        return regBogey(name, model, NeoForgeRunningRegistries.BogeyFamily.STANDARD);
    }

    public static DeferredBlock<StandaloneBogeyBlock> regBogey(
            String name, BuiltinBogeyModel model, NeoForgeRunningRegistries.BogeyFamily family) {
        DeferredBlock<StandaloneBogeyBlock> b = reg(name, () -> new StandaloneBogeyBlock(
                NeoForgeRunningRegistries.bogeyProps(), model.id().toString(), family));
        NeoForgeRunningRegistries.addBogeyBlock(family, b);
        return b;
    }

    public static DeferredBlock<UniversalCouplerBlock> regCouplerWithOpen(
            String name, String couplerModelId, boolean defaultOpen,
            boolean allowsAdapters, boolean hasCoverToggle, String geometryResource) {
        DeferredBlock<UniversalCouplerBlock> b = reg(name, () -> new UniversalCouplerBlock(
                NeoForgeRunningRegistries.couplerProps(), couplerModelId,
                true, defaultOpen, allowsAdapters, hasCoverToggle, geometryResource));
        NeoForgeRunningRegistries.addCouplerBlock(b);
        return b;
    }

    public static DeferredBlock<UniversalCouplerBlock.NoOpenCouplerBlock> regCoupler(String name, String couplerModelId) {
        DeferredBlock<UniversalCouplerBlock.NoOpenCouplerBlock> b = reg(name,
                () -> new UniversalCouplerBlock.NoOpenCouplerBlock(NeoForgeRunningRegistries.couplerProps(), couplerModelId));
        NeoForgeRunningRegistries.addCouplerBlock(b);
        return b;
    }

    public static DeferredBlock<TrainDoorBlock> regTrainDoor(String name) {
        return reg(name, () -> new TrainDoorBlock(metalProps()));
    }

    public static ResourceLocation blockModel(String relativePath) {
        return ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "block/" + relativePath);
    }

    public static DeferredBlock<CustomRenderedDoorBlock> regCustomDoor(
            String name, String leftBottom, String leftTop, String rightBottom, String rightTop, boolean slide) {
        DoorModelLocations left = new DoorModelLocations(blockModel(leftBottom), blockModel(leftTop));
        DoorModelLocations right = new DoorModelLocations(blockModel(rightBottom), blockModel(rightTop));
        DeferredBlock<CustomRenderedDoorBlock> b = reg(name, () -> new CustomRenderedDoorBlock(
                metalProps(), left, right, RenderShape.ENTITYBLOCK_ANIMATED, slide));
        NeoForgeCarbodyRegistries.addDoorBlock(b);
        return b;
    }

    public static DeferredBlock<OBJRenderableEndFaceBlock> regObjEndFace(
            String name, String leftDoorModel, String rightDoorModel, boolean rotateDoor) {
        DoorModelLocations locs = new DoorModelLocations(blockModel(leftDoorModel), blockModel(rightDoorModel));
        DeferredBlock<OBJRenderableEndFaceBlock> b = reg(name, () -> new OBJRenderableEndFaceBlock(
                metalProps(), locs, rotateDoor));
        NeoForgeCarbodyRegistries.addEndFaceBlock(b);
        return b;
    }

    private static Supplier<Block> blockByPath(String path) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, path);
        return () -> BuiltInRegistries.BLOCK.get(id);
    }

    public static void regBottomConv(String path, PanelTypes type) {
        PanelConversionRegistry.registerBottom(blockByPath(path), type);
    }

    public static void regUpperConv(String path, UpperPanelTypes type) {
        PanelConversionRegistry.registerUpper(blockByPath(path), type);
    }

    public static void regSlabConv(String path, SlabTypes type) {
        PanelConversionRegistry.registerSlab(blockByPath(path), type);
    }
}
