package willow.train.hexie.mc.neoforge1211.carbody;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import willow.train.hexie.HexieCore;

/**
 * MC 1.21.1 NeoForge native registries for Z7 Carbody structural base blocks and BlockEntities.
 * Loads {@code /data/hexie/vehicle_parts.json} into {@link HexieCore#partCatalog()} and exposes
 * dynamic block-type registration lists so Z11 rolling-stock packs attach their doors/end-faces
 * cleanly to the shared BlockEntityTypes without circular dependencies.
 */
public final class NeoForgeCarbodyRegistries {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HexieCore.MOD_ID);

    private static final List<Supplier<? extends Block>> DOOR_BLOCKS = new CopyOnWriteArrayList<>();
    private static final List<Supplier<? extends Block>> END_FACE_BLOCKS = new CopyOnWriteArrayList<>();

    public static final DeferredBlock<PartMemberBlock> VEHICLE_PART_MEMBER =
            BLOCKS.register("vehicle_part_member", () -> new PartMemberBlock(
                    BlockBehaviour.Properties.of()
                            .strength(2.0f, 6.0f)
                            .sound(SoundType.METAL)
                            .noOcclusion()
                            .noLootTable()));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CustomRenderedDoorEntity>>
            CUSTOM_RENDERED_DOOR_BE = BLOCK_ENTITIES.register("custom_rendered_door_entity", () -> {
                Block[] valid = DOOR_BLOCKS.stream().map(Supplier::get).toArray(Block[]::new);
                return BlockEntityType.Builder.of(CustomRenderedDoorEntity::new, valid).build(null);
            });

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<OBJRenderableEndFaceEntity>>
            OBJ_RENDERABLE_END_FACE_BE = BLOCK_ENTITIES.register("obj_renderable_end_face_block_entity", () -> {
                Block[] valid = END_FACE_BLOCKS.stream().map(Supplier::get).toArray(Block[]::new);
                return BlockEntityType.Builder.of(OBJRenderableEndFaceEntity::new, valid).build(null);
            });

    private NeoForgeCarbodyRegistries() {}

    public static void addDoorBlock(Supplier<? extends Block> blockSupplier) {
        DOOR_BLOCKS.add(blockSupplier);
    }

    public static void addEndFaceBlock(Supplier<? extends Block> blockSupplier) {
        END_FACE_BLOCKS.add(blockSupplier);
    }

    public static List<Block> doorBlocks() {
        return DOOR_BLOCKS.stream().map(s -> (Block) s.get()).toList();
    }

    public static List<Block> endFaceBlocks() {
        return END_FACE_BLOCKS.stream().map(s -> (Block) s.get()).toList();
    }

    public static void register(IEventBus modBus) {
        loadPartCatalog();
        BLOCKS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
    }

    private static void loadPartCatalog() {
        try (InputStream stream = NeoForgeCarbodyRegistries.class.getResourceAsStream("/data/hexie/vehicle_parts.json")) {
            if (stream != null) {
                HexieCore.partCatalog().loadJson(stream);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed loading /data/hexie/vehicle_parts.json into HexieCore.partCatalog()", e);
        }
    }
}
