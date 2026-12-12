package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.Util;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.BlockModelRotation;
import net.minecraft.client.resources.model.Material;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.RenderTypeGroup;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IModelBuilder;
import net.neoforged.neoforge.client.model.geometry.UnbakedGeometryHelper;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.builder.carrier.MediaMotion;
import willow.train.hexie.mc.neoforge1211.builder.NeoForgeMediaItemCodec;

import static willow.train.hexie.builder.carrier.MediaMotion.FRAMES;

/** Local presentation only. No item data, archive references or per-tick updates. */
public final class DiscHandMotion {
    private static final DiscHandMotion MAIN = new DiscHandMotion();
    private static final DiscHandMotion OFF = new DiscHandMotion();
    private int slot, variant, initialFrame;
    private boolean reversed;
    private long startMs = -1;

    private DiscHandMotion() {}

    public static void start(LocalPlayer player, ItemStack stack, boolean offhand, boolean reversed) {
        int variant = NeoForgeMediaItemCodec.variant(stack);
        if (variant < 128) return;
        DiscHandMotion motion = offhand ? OFF : MAIN;
        int slot = offhand ? Inventory.SLOT_OFFHAND : player.getInventory().selected;
        long now = Util.getMillis();
        motion.initialFrame = motion.frame(now, slot, variant);
        motion.slot = slot;
        motion.variant = variant;
        motion.reversed = reversed;
        motion.startMs = now;
    }

    private int frame(long now, int slot, int variant) {
        if (startMs == -1) return 0;
        if (now - startMs >= MediaMotion.FLIP_MS || this.slot != slot || this.variant != variant) {
            startMs = -1;
            return 0;
        }
        return MediaMotion.handFrame(now - startMs, initialFrame, reversed);
    }

    static @Nullable BakedModel resolve(BakedModel[] frames, @Nullable LivingEntity entity, ItemStack stack, int index) {
        if (index < 128 || !(entity instanceof LocalPlayer player)) return null;
        int frame;
        if (stack == player.getMainHandItem()) {
            frame = MAIN.frame(Util.getMillis(), player.getInventory().selected, index);
        } else if (stack == player.getOffhandItem()) {
            frame = OFF.frame(Util.getMillis(), Inventory.SLOT_OFFHAND, index);
        } else return null;
        return frame == 0 ? null : frames[(index - 128) * FRAMES + frame];
    }

    // All variants share 32 shell/face meshes and four sets of thin two-sided highlights.
    static BakedModel[] bake(BakedModel[] variants, Function<Material, TextureAtlasSprite> textures) {
        BakedModel[] frames = new BakedModel[128 * FRAMES];
        var meshes = new ArrayList<List<BakedQuad>>();
        for (int i = 0; i < 32 + 4 * FRAMES; i++) {
            boolean glint = i >= 32;
            String name = glint ? "glint_" + (i - 32) : "base_" + i;
            var sprite = textures.apply(new Material(InventoryMenu.BLOCK_ATLAS,
                    ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "item/disc_motion/" + name)));
            if (sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())) return frames;
            var elements = UnbakedGeometryHelper.createUnbakedItemElements(0, sprite);
            if (glint) {
                elements = elements.subList(0, 1);
                elements.getFirst().from.z = 7.47f;
                elements.getFirst().to.z = 8.53f;
            }
            meshes.add(UnbakedGeometryHelper.bakeElements(elements, unused -> sprite, BlockModelRotation.X0_Y0));
        }
        for (int style = 0; style < 128; style++) {
            BakedModel idle = variants[128 + style];
            if (idle == null) continue;
            for (int f = 1; f < FRAMES; f++) {
                var builder = IModelBuilder.of(false, false, false, idle.getTransforms(),
                        ItemOverrides.EMPTY, idle.getParticleIcon(), RenderTypeGroup.EMPTY);
                meshes.get(style & 31).forEach(builder::addUnculledFace);
                meshes.get(32 + (style >> 5) * FRAMES + f).forEach(builder::addUnculledFace);
                frames[style * FRAMES + f] = new HandFrame(idle, builder.build());
            }
        }
        return frames;
    }

    private static final class HandFrame extends BakedModelWrapper<BakedModel> {
        private final BakedModel animated;

        HandFrame(BakedModel idle, BakedModel animated) {
            super(idle);
            this.animated = animated;
        }

        @Override
        public BakedModel applyTransform(ItemDisplayContext context, PoseStack pose, boolean leftHand) {
            BakedModel idle = originalModel.applyTransform(context, pose, leftHand);
            return switch (context) {
                case FIRST_PERSON_LEFT_HAND, FIRST_PERSON_RIGHT_HAND,
                        THIRD_PERSON_LEFT_HAND, THIRD_PERSON_RIGHT_HAND -> animated;
                default -> idle;
            };
        }
    }
}
