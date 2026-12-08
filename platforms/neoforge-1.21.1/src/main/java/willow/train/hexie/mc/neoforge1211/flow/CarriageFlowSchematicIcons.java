package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.renderer.texture.atlas.SpriteSourceType;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.BlockModelRotation;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.RenderTypeGroup;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterSpriteSourceTypesEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IModelBuilder;
import net.neoforged.neoforge.client.model.geometry.UnbakedGeometryHelper;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;

/**
 * Registers the {@code hexie:carriage_icons} atlas {@link SpriteSourceType} and overrides
 * {@code hexie:harmony_floppy} item models so CarriageFlow prefab media stacks render their
 * per-coach {@code schematic_25*.png} icon by reading ONLY the lightweight
 * {@link CarriageFlowPrefabBridge#TAG_ICON} ({@code HexiePrefabSchematicIcon}) via
 * {@link CarriageFlowPrefabBridge#icon(ItemStack)} (ZERO raw {@code .crh} bytes, ZERO Create).
 */
public final class CarriageFlowSchematicIcons {
    public static final String TAG_ICON = CarriageFlowPrefabBridge.TAG_ICON;
    public static final String TAG_SCHEMATIC = CarriageFlowPrefabBridge.TAG_SCHEMATIC;

    private CarriageFlowSchematicIcons() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(CarriageFlowSchematicIcons::spriteSources);
        modBus.addListener(CarriageFlowSchematicIcons::models);
    }

    private static void spriteSources(RegisterSpriteSourceTypesEvent event) {
        event.register(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "carriage_icons"), Source.TYPE);
    }

    private static void models(ModelEvent.ModifyBakingResult event) {
        var id = ModelResourceLocation.inventory(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "harmony_floppy"));
        BakedModel original = event.getModels().get(id);
        if (original != null) {
            event.getModels().put(id, new IconModel(original, event.getTextureGetter()));
        }
    }

    public static @Nullable ResourceLocation iconFor(@Nullable ItemStack stack) {
        return CarriageFlowPrefabBridge.icon(stack);
    }

    /** Directory source scanning PNGs living alongside carriage.json outside {@code textures/}. */
    private record Source(String directory) implements SpriteSource {
        private static final MapCodec<Source> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.STRING.fieldOf("directory").forGetter(Source::directory)).apply(instance, Source::new));
        private static final SpriteSourceType TYPE = new SpriteSourceType(CODEC);

        @Override
        public void run(ResourceManager resources, Output output) {
            resources.listResources(directory, id -> id.getPath().endsWith(".png")).forEach(output::add);
        }

        @Override
        public SpriteSourceType type() {
            return TYPE;
        }
    }

    private static final class IconModel extends BakedModelWrapper<BakedModel> {
        private final Map<ResourceLocation, BakedModel> icons = new HashMap<>();
        private final ItemOverrides overrides;

        private IconModel(BakedModel original, Function<Material, TextureAtlasSprite> textures) {
            super(original);
            overrides = new ItemOverrides() {
                @SuppressWarnings("deprecation")
                @Override
                public @Nullable BakedModel resolve(BakedModel model, ItemStack stack, @Nullable ClientLevel level,
                                                    @Nullable LivingEntity entity, int seed) {
                    ResourceLocation id = iconFor(stack);
                    if (id != null) {
                        BakedModel icon = icons.computeIfAbsent(id, key -> {
                            TextureAtlasSprite sprite = textures.apply(new Material(InventoryMenu.BLOCK_ATLAS, key));
                            return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())
                                    ? originalModel : bakeIcon(sprite, originalModel.getTransforms());
                        });
                        if (icon != originalModel) return icon;
                    }
                    return originalModel.getOverrides().resolve(originalModel, stack, level, entity, seed);
                }
            };
        }

        @Override
        public ItemOverrides getOverrides() {
            return overrides;
        }
    }

    private static BakedModel bakeIcon(TextureAtlasSprite sprite, ItemTransforms transforms) {
        var builder = IModelBuilder.of(false, false, false, transforms, ItemOverrides.EMPTY, sprite, RenderTypeGroup.EMPTY);
        var elements = UnbakedGeometryHelper.createUnbakedItemElements(0, sprite);
        UnbakedGeometryHelper.bakeElements(builder, elements, material -> sprite, BlockModelRotation.X0_Y0);
        return builder.build();
    }
}
