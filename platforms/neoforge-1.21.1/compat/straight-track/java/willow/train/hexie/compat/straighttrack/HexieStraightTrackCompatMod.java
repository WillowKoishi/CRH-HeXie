package willow.train.hexie.compat.straighttrack;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgeCreativeTabs;

/**
 * Standalone external track compatibility mod feeding HeXie V3's canonical Z1 track network
 * strictly through the public {@code ExternalTrackSink} SPI.
 */
@Mod(HexieStraightTrackCompatMod.MOD_ID)
public final class HexieStraightTrackCompatMod {
    public static final String MOD_ID = "hexie_straight_track";

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);

    public static final DeferredBlock<StraightTrackBlock> STRAIGHT_TRACK = BLOCKS.register(
            "straight_track",
            () -> new StraightTrackBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.0f, 6.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredItem<BlockItem> STRAIGHT_TRACK_ITEM =
            ITEMS.registerSimpleBlockItem(STRAIGHT_TRACK);

    public HexieStraightTrackCompatMod(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(this::onCommonSetup);
        modBus.addListener(this::onBuildCreativeTab);
    }

    private void onCommonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(() -> CarriageFlowCatalog.registerTrackPredicate(
                id -> id != null && MOD_ID.equals(id.namespace()) && "straight_track".equals(id.path())));
    }

    private void onBuildCreativeTab(final BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(NeoForgeCreativeTabs.HEXIE_MAIN.getKey())) {
            event.accept(STRAIGHT_TRACK_ITEM.get());
        }
    }
}
