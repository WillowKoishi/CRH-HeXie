package willow.train.hexie.compat.aeronautics.simurail;

import com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.carbody.PartBlockItem;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgePacksRegistries;

/**
 * Registers {@code hexie:crh2a_physical_head} and {@code hexie:crh2a_physical_head_bogey}
 * preserving the original {@code hexie:} IDs for seamless legacy save compatibility when SimuRail is loaded.
 */
public final class SimurailHeadRegistration {
    private static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(Registries.BLOCK, HexieCore.MOD_ID);
    private static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(Registries.ITEM, HexieCore.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);

    public static final DeferredHolder<Block, PhysicalHeadBlock> PHYSICAL_HEAD =
            BLOCKS.register("crh2a_physical_head", () -> new PhysicalHeadBlock(
                    properties(), () -> SimurailHeadRegistration.PHYSICAL_HEAD_BOGEY.get()));

    public static final DeferredHolder<Block, PhysicalHeadBogeyBlock> PHYSICAL_HEAD_BOGEY =
            BLOCKS.register("crh2a_physical_head_bogey", () -> new PhysicalHeadBogeyBlock(
                    properties().noLootTable()));

    public static final DeferredHolder<Item, BlockItem> PHYSICAL_HEAD_ITEM =
            ITEMS.register("crh2a_physical_head", () -> new PartBlockItem(PHYSICAL_HEAD.get(), new Item.Properties()) {
                @Override
                public BlockPlaceContext updatePlacementContext(BlockPlaceContext context) {
                    BlockPlaceContext base = super.updatePlacementContext(context);
                    return base != null && getBlock() instanceof PhysicalHeadBlock head
                            ? head.placementContext(base)
                            : base;
                }
            });

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PhysicsBogeyBlockEntity>> PHYSICAL_HEAD_BOGEY_ENTITY =
            ENTITIES.register("crh2a_physical_head_bogey", () -> BlockEntityType.Builder.<PhysicsBogeyBlockEntity>of(
                    PhysicalHeadBogeyBlockEntity::new, PHYSICAL_HEAD_BOGEY.get()).build(null));

    private SimurailHeadRegistration() {}

    private static BlockBehaviour.Properties properties() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0f)
                .sound(SoundType.METAL)
                .noOcclusion();
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        ENTITIES.register(modBus);
        modBus.addListener(SimurailHeadRegistration::addValidBlocks);
        modBus.addListener(SimurailHeadRegistration::registerCapabilities);
    }

    private static void addValidBlocks(BlockEntityTypeAddBlocksEvent event) {
        event.modify(NeoForgePacksRegistries.CRH2A_HEAD_BE.get(), PHYSICAL_HEAD.get());
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        if (ModList.get().isLoaded("computercraft")) {
            PhysicalHeadComputerSupport.register(event);
        }
    }
}
