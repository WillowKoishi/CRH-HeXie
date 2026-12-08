package willow.train.hexie.mc.forge1201.carbody;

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
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import willow.train.hexie.HexieCore;

/**
 * MC 1.21.1 NeoForge native registries for Z7 Carbody structural base blocks and BlockEntities.
 * Loads {@code /data/hexie/vehicle_parts.json} into {@link HexieCore#partCatalog()} and exposes
 * dynamic block-type registration lists so Z11 rolling-stock packs attach their doors/end-faces
 * cleanly to the shared BlockEntityTypes without circular dependencies.
 */
public final class ForgeCarbodyRegistries {
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, HexieCore.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, HexieCore.MOD_ID);

    private static final List<Supplier<? extends Block>> DOOR_BLOCKS = new CopyOnWriteArrayList<>();
    private static final List<Supplier<? extends Block>> END_FACE_BLOCKS = new CopyOnWriteArrayList<>();

    public static final RegistryObject<PartMemberBlock> VEHICLE_PART_MEMBER =
            BLOCKS.register("vehicle_part_member", () -> new PartMemberBlock(
                    BlockBehaviour.Properties.of()
                            .strength(2.0f, 6.0f)
                            .sound(SoundType.METAL)
                            .noOcclusion()));

    public static final RegistryObject<BlockEntityType<CustomRenderedDoorEntity>>
            CUSTOM_RENDERED_DOOR_BE = BLOCK_ENTITIES.register("custom_rendered_door_entity", () -> {
                Block[] valid = DOOR_BLOCKS.stream().map(Supplier::get).toArray(Block[]::new);
                return BlockEntityType.Builder.of(CustomRenderedDoorEntity::new, valid).build(null);
            });

    public static final RegistryObject<BlockEntityType<OBJRenderableEndFaceEntity>>
            OBJ_RENDERABLE_END_FACE_BE = BLOCK_ENTITIES.register("obj_renderable_end_face_block_entity", () -> {
                Block[] valid = END_FACE_BLOCKS.stream().map(Supplier::get).toArray(Block[]::new);
                return BlockEntityType.Builder.of(OBJRenderableEndFaceEntity::new, valid).build(null);
            });

    private ForgeCarbodyRegistries() {}

    public static void addDoorBlock(Supplier<? extends Block> blockSupplier) {
        DOOR_BLOCKS.add(blockSupplier);
    }

    public static void addEndFaceBlock(Supplier<? extends Block> blockSupplier) {
        END_FACE_BLOCKS.add(blockSupplier);
    }

    public static void register(IEventBus modBus) {
        loadPartCatalog();
        BLOCKS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
    }

    private static void loadPartCatalog() {
        try (InputStream stream = ForgeCarbodyRegistries.class.getResourceAsStream("/data/hexie/vehicle_parts.json")) {
            if (stream != null) {
                HexieCore.partCatalog().loadJson(stream);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed loading /data/hexie/vehicle_parts.json into HexieCore.partCatalog()", e);
        }
    }
}
