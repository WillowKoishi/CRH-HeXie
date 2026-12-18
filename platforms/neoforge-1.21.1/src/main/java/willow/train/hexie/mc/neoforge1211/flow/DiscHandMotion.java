package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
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
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IModelBuilder;
import net.neoforged.neoforge.client.model.data.ModelData;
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
    private static int reflection;
    private int slot, variant, initialFrame, currentFrame;
    private boolean reversed;
    private long startMs = -1;

    private DiscHandMotion() {}

    public static void start(LocalPlayer player, ItemStack stack, boolean offhand, boolean reversed) {
        int variant = NeoForgeMediaItemCodec.variant(stack);
        if (variant < 128) return;
        DiscHandMotion motion = offhand ? OFF : MAIN;
        int slot = offhand ? Inventory.SLOT_OFFHAND : player.getInventory().selected;
        long now = Util.getMillis();
        motion.initialFrame = motion.matches(slot, variant) ? motion.currentFrame : 0;
        motion.currentFrame = motion.initialFrame;
        motion.slot = slot;
        motion.variant = variant;
        motion.reversed = reversed;
        motion.startMs = now;
    }

    // Sample once before either render pass. At full speed a frame is only 20 ms.
    public static void beforeFrame(RenderFrameEvent.Pre event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            MAIN.startMs = OFF.startMs = -1;
            return;
        }
        // Capture before the inventory screen temporarily turns the paper doll.
        reflection = MediaMotion.reflectionFrame(player.getYRot());
        if (MAIN.startMs < 0 && OFF.startMs < 0) return;
        long now = Util.getMillis();
        MAIN.sample(now);
        OFF.sample(now);
    }

    private void sample(long now) {
        if (startMs < 0) return;
        currentFrame = MediaMotion.handFrame(now - startMs, initialFrame, reversed);
        if (now - startMs >= MediaMotion.FLIP_MS) startMs = -1;
    }

    private boolean matches(int slot, int variant) {
        if (startMs < 0) return false;
        if (this.slot == slot && this.variant == variant) return true;
        startMs = -1;
        return false;
    }

    static @Nullable BakedModel resolve(BakedModel[] frames, @Nullable LivingEntity entity, ItemStack stack, int index) {
        if (index < 128 || !(entity instanceof LocalPlayer player)) return null;
        int offset = 0;
        if (stack == player.getMainHandItem()) {
            if (MAIN.matches(player.getInventory().selected, index)) offset = MAIN.currentFrame;
        } else if (stack == player.getOffhandItem()) {
            if (OFF.matches(Inventory.SLOT_OFFHAND, index)) offset = OFF.currentFrame;
        } else if (reflection == 0 || !inPlayerInventory(player.getInventory(), stack)) {
            return null;
        }
        int frame = (reflection + offset) % FRAMES;
        return frame == 0 ? null : frames[(index - 128) * FRAMES + frame];
    }

    // Use identity so a matching stack in a container or a recipe preview stays still.
    private static boolean inPlayerInventory(Inventory inventory, ItemStack stack) {
        for (int i = 0; i < inventory.items.size(); i++) {
            if (inventory.items.get(i) == stack) return true;
        }
        return false;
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
            var particle = idle.getParticleIcon(ModelData.EMPTY);
            for (int f = 1; f < FRAMES; f++) {
                // HandFrame applies the idle model's transform before returning the animated mesh.
                var builder = IModelBuilder.of(false, false, false, ItemTransforms.NO_TRANSFORMS,
                        ItemOverrides.EMPTY, particle, RenderTypeGroup.EMPTY);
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
                case GUI, FIRST_PERSON_LEFT_HAND, FIRST_PERSON_RIGHT_HAND,
                        THIRD_PERSON_LEFT_HAND, THIRD_PERSON_RIGHT_HAND -> animated;
                default -> idle;
            };
        }
    }
}
