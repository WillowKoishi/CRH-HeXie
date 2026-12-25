package willow.train.hexie.compat.create.blocks;

import com.simibubi.create.content.processing.sequenced.SequencedAssemblyItem;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackMaterial;
import com.simibubi.create.content.trains.track.TrackMaterialFactory;
import com.simibubi.create.foundation.data.CreateRegistrate;
import com.tterrag.registrate.util.entry.BlockEntry;
import com.tterrag.registrate.util.entry.ItemEntry;
import com.tterrag.registrate.util.nullness.NonNullSupplier;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.compat.create.HexieCreateCompatBootstrap;
import willow.train.hexie.compat.create.HexieCreateCompatMod;
import willow.train.hexie.compat.create.client.BallastTrackModel;
import willow.train.hexie.compat.create.console.CreateFrequencyPickerMenu;
import willow.train.hexie.compat.create.railx.RailxCompat;

/**
 * Registers HeXie's three Create-style tracks (standard, ballastless, tieless),
 * their materials, incomplete assembly items, legacy save-migration aliases,
 * and the standard track paving menu.
 */
public final class CreateTrackRegistries {
    public enum TrackBed {
        BALLAST,
        SLAB,
        NONE
    }

    public static final double STANDARD_SURFACE_HEIGHT = 0.75;
    public static final double RAIL_HEIGHT_INCREASE = 0.4074;

    private static final ResourceLocation CREATE_PARTICLE =
            ResourceLocation.fromNamespaceAndPath("create", "block/palettes/stone_types/polished/andesite_cut_polished");

    public static final ResourceLocation STANDARD_MATERIAL_ID = HexieCreateCompatMod.hexieId("create_standard");
    public static final ResourceLocation BALLASTLESS_MATERIAL_ID = HexieCreateCompatMod.hexieId("create_ballastless");
    public static final ResourceLocation TIELESS_MATERIAL_ID = HexieCreateCompatMod.hexieId("create_tieless");

    // SimuRail registers its own dimensions and default bogey under this distinct key.
    public static final TrackMaterial.TrackType STANDARD_TRACK_TYPE =
            new TrackMaterial.TrackType(HexieCreateCompatMod.hexieId("standard"), StandardTrackBlock::new);

    private static final Map<TrackMaterial, TrackBed> BEDS = new IdentityHashMap<>();
    private static final Map<TrackMaterial, Double> SURFACE_HEIGHTS = new IdentityHashMap<>();

    public static final TrackMaterial STANDARD_MATERIAL = createMaterial(
            STANDARD_MATERIAL_ID, "standard", "create_standard_track", "Create Standard",
            TrackBed.BALLAST, HexieCreateCompatMod.hexieId("block/track/standard/tie"));
    public static final TrackMaterial BALLASTLESS_MATERIAL = createMaterial(
            BALLASTLESS_MATERIAL_ID, "ballastless", "create_ballastless_track", "Create Ballastless",
            TrackBed.SLAB, HexieCreateCompatMod.hexieId("block/track/ballastless/tie"));
    public static final TrackMaterial TIELESS_MATERIAL = createMaterial(
            TIELESS_MATERIAL_ID, "tieless", "create_tieless_track", "Create Tieless",
            TrackBed.NONE, HexieCreateCompatMod.hexieId("block/track/standard/vacuum"));

    public static final BlockEntry<TrackBlock> STANDARD_TRACK = registerTrack(
            "create_standard_track", "standard_track", STANDARD_MATERIAL);
    public static final BlockEntry<TrackBlock> BALLASTLESS_TRACK = registerTrack(
            "create_ballastless_track", "ballastless_track", BALLASTLESS_MATERIAL);
    public static final BlockEntry<TrackBlock> TIELESS_TRACK = registerTrack(
            "create_tieless_track", "tieless_track", TIELESS_MATERIAL);

    // Sequenced-assembly intermediate items (Create TrackItems convention)
    public static final ItemEntry<SequencedAssemblyItem> TRACK_INCOMPLETE_STANDARD =
            registerSequencedIncomplete("standard");
    public static final ItemEntry<SequencedAssemblyItem> TRACK_INCOMPLETE_BALLASTLESS =
            registerSequencedIncomplete("ballastless");
    public static final ItemEntry<SequencedAssemblyItem> TRACK_INCOMPLETE_TIELESS =
            registerSequencedIncomplete("tieless");

    // Crafting-ingredient incomplete track items (ResourceItemInit convention)
    public static final ItemEntry<Item> INCOMPLETE_STANDARD_TRACK =
            registerResourceIncomplete("incomplete_standard_track");
    public static final ItemEntry<Item> INCOMPLETE_BALLASTLESS_TRACK =
            registerResourceIncomplete("incomplete_ballastless_track");
    public static final ItemEntry<Item> INCOMPLETE_TIELESS_TRACK =
            registerResourceIncomplete("incomplete_tieless_track");

    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, HexieCore.MOD_ID);

    public static final DeferredHolder<MenuType<?>, MenuType<StandardTrackPavingMenu>> STANDARD_TRACK_PAVING_MENU =
            MENUS.register("standard_track_paving", () -> IMenuTypeExtension.create(StandardTrackPavingMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<CreateFrequencyPickerMenu>> CUSTOM_CONSOLE_CREATE_FREQ_MENU =
            MENUS.register("custom_console_create_freq", () -> IMenuTypeExtension.create(CreateFrequencyPickerMenu::new));

    private CreateTrackRegistries() {}

    public static void register(IEventBus modBus) {
        MENUS.register(modBus);
        RailxCompat.registerTracks(modBus);
    }

    public static boolean supports(TrackMaterial material) {
        return material != null && BEDS.containsKey(material);
    }

    public static TrackBed bed(TrackMaterial material) {
        return material == null ? TrackBed.NONE : BEDS.getOrDefault(material, TrackBed.NONE);
    }

    public static double surfaceHeight(TrackMaterial material) {
        return material == null ? STANDARD_SURFACE_HEIGHT
                : SURFACE_HEIGHTS.getOrDefault(material, STANDARD_SURFACE_HEIGHT);
    }

    public static double heightIncrease(TrackMaterial material) {
        return RAIL_HEIGHT_INCREASE + (surfaceHeight(material) - STANDARD_SURFACE_HEIGHT);
    }

    public static Block[] allTrackBlocks() {
        Block[] base = new Block[] { STANDARD_TRACK.get(), BALLASTLESS_TRACK.get(), TIELESS_TRACK.get() };
        Block[] railx = RailxCompat.allRailxTrackBlocks();
        if (railx.length == 0) {
            return base;
        }
        Block[] combined = new Block[base.length + railx.length];
        System.arraycopy(base, 0, combined, 0, base.length);
        System.arraycopy(railx, 0, combined, base.length, railx.length);
        return combined;
    }

    private static TrackMaterial createMaterial(
            ResourceLocation materialId,
            String legacyMaterialPath,
            String blockPath,
            String langName,
            TrackBed bed,
            ResourceLocation sleeperModel
    ) {
        ResourceLocation blockId = HexieCreateCompatMod.hexieId(blockPath);
        ResourceLocation leftRail = HexieCreateCompatMod.hexieId("block/track/standard/segment_left");
        ResourceLocation rightRail = HexieCreateCompatMod.hexieId("block/track/standard/segment_right");
        NonNullSupplier<TrackBlock> blockSupplier = () -> (TrackBlock) BuiltInRegistries.BLOCK.get(blockId);

        TrackMaterial material = TrackMaterialFactory.make(materialId)
                .lang(langName)
                .block(() -> blockSupplier)
                .particle(CREATE_PARTICLE)
                .trackType(TrackMaterial.TrackType.STANDARD)
                .customBlockFactory(StandardTrackBlock::new)
                .sleeper(Blocks.ANDESITE_SLAB)
                .customModels(
                        () -> () -> PartialModel.of(sleeperModel),
                        () -> () -> PartialModel.of(leftRail),
                        () -> () -> PartialModel.of(rightRail))
                .build();

        BEDS.put(material, bed);
        SURFACE_HEIGHTS.put(material, STANDARD_SURFACE_HEIGHT);
        // Preserve Create TrackMaterial.ALL save-compatibility alias (e.g. hexie:standard -> hexie:create_standard).
        TrackMaterial.ALL.put(HexieCreateCompatMod.hexieId(legacyMaterialPath), material);
        return material;
    }

    private static BlockEntry<TrackBlock> registerTrack(
            String blockPath, String legacyBlockPath, TrackMaterial material
    ) {
        CreateRegistrate registrate = HexieCreateCompatBootstrap.registrate();
        ResourceLocation oldId = HexieCreateCompatMod.hexieId(legacyBlockPath);
        ResourceLocation newId = HexieCreateCompatMod.hexieId(blockPath);

        BlockEntry<TrackBlock> entry = registrate.block(blockPath, material::createBlock)
                .initialProperties(() -> Blocks.STONE)
                .properties(properties -> properties.mapColor(MapColor.METAL)
                        .strength(0.8F)
                        .sound(SoundType.METAL)
                        .noOcclusion()
                        .forceSolidOn())
                .onRegister(CreateRegistrate.blockModel(() -> BallastTrackModel.factory()))
                .item(StandardTrackItem::new)
                .build()
                .register();

        registrate.addRegisterCallback(blockPath, Registries.BLOCK,
                ignored -> BuiltInRegistries.BLOCK.addAlias(oldId, newId));
        registrate.addRegisterCallback(blockPath, Registries.ITEM,
                ignored -> BuiltInRegistries.ITEM.addAlias(oldId, newId));
        return entry;
    }

    private static ItemEntry<SequencedAssemblyItem> registerSequencedIncomplete(String suffix) {
        ResourceLocation legacy = HexieCreateCompatMod.hexieId("track_incomplete_" + suffix);
        ResourceLocation current = HexieCreateCompatMod.hexieId("create_track_incomplete_" + suffix);
        return HexieCreateCompatBootstrap.registrate()
                .item(current.getPath(), SequencedAssemblyItem::new)
                .onRegister(item -> BuiltInRegistries.ITEM.addAlias(legacy, current))
                .register();
    }

    private static ItemEntry<Item> registerResourceIncomplete(String legacyPath) {
        ResourceLocation legacy = HexieCreateCompatMod.hexieId(legacyPath);
        ResourceLocation current = HexieCreateCompatMod.hexieId("create_" + legacyPath);
        return HexieCreateCompatBootstrap.registrate()
                .item(current.getPath(), Item::new)
                .onRegister(item -> BuiltInRegistries.ITEM.addAlias(legacy, current))
                .register();
    }
}
