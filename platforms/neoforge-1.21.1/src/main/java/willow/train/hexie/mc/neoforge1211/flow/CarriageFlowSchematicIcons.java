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
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.component.DataComponents;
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
import willow.train.hexie.builder.carrier.MediaAppearanceResolver;
import willow.train.hexie.mc.neoforge1211.builder.NeoForgeMediaItemCodec;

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
        modBus.addListener(CarriageFlowSchematicIcons::additionalModels);
        modBus.addListener(CarriageFlowSchematicIcons::models);
    }

    private static void spriteSources(RegisterSpriteSourceTypesEvent event) {
        event.register(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "carriage_icons"), Source.TYPE);
    }

    private static ModelResourceLocation modelId(int index) {
        if (index == 0 || index == 129) {
            return ModelResourceLocation.inventory(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID,
                    index == 0 ? "harmony_floppy" : "harmony_magneto_optical_disc"));
        }
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "item/media/" + index));
    }

    private static void additionalModels(ModelEvent.RegisterAdditional event) {
        for (int i = 1; i < MediaAppearanceResolver.VARIANTS; ++i) {
            if (i != 129) event.register(modelId(i));
        }
    }

    private static void models(ModelEvent.ModifyBakingResult event) {
        // A fresh array belongs to this bake only. Neither hashes nor ItemStacks are cached.
        BakedModel[] variants = new BakedModel[MediaAppearanceResolver.VARIANTS];
        BakedModel missing = event.getModels().get(ModelBakery.MISSING_MODEL_VARIANT);
        for (int i = 0; i < variants.length; ++i) {
            BakedModel model = event.getModels().get(modelId(i));
            if (model != missing) variants[i] = model;
        }
        var motion = DiscHandMotion.bake(variants, event.getTextureGetter());
        for (int i : new int[] {0, 129}) {
            if (variants[i] != null) {
                event.getModels().put(modelId(i), new IconModel(variants[i], variants, motion, event.getTextureGetter()));
            }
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

        private IconModel(BakedModel original, BakedModel[] variants, BakedModel[] motion,
                          Function<Material, TextureAtlasSprite> textures) {
            super(original);
            overrides = new ItemOverrides() {
                @SuppressWarnings("deprecation")
                @Override
                public @Nullable BakedModel resolve(BakedModel model, ItemStack stack, @Nullable ClientLevel level,
                                                    @Nullable LivingEntity entity, int seed) {
                    var data = stack.get(DataComponents.CUSTOM_DATA);
                    ResourceLocation id = data != null && data.contains(TAG_ICON) ? iconFor(stack) : null;
                    if (id != null) {
                        BakedModel icon = icons.computeIfAbsent(id, key -> {
                            TextureAtlasSprite sprite = textures.apply(new Material(InventoryMenu.BLOCK_ATLAS, key));
                            return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())
                                    ? originalModel : bakeIcon(sprite, originalModel.getTransforms());
                        });
                        if (icon != originalModel) return icon;
                    }
                    int index = NeoForgeMediaItemCodec.variant(stack);
                    BakedModel moving = DiscHandMotion.resolve(motion, entity, stack, index);
                    if (moving != null) return moving;
                    if (index >= 0 && variants[index] != null && variants[index] != originalModel) return variants[index];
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
