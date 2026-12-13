package willow.train.hexie.mc.forge1201.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.model.BakedModelWrapper;
import org.joml.Vector3f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.InventoryModelFit;

/** Fits each block item once per bake. World models and non-GUI item transforms stay untouched. */
public final class InventoryBlockModels extends BakedModelWrapper<BakedModel> {
    private final ItemTransform gui;

    private InventoryBlockModels(BakedModel original, InventoryModelFit.Transform fit) {
        super(original);
        gui = transform(fit);
    }

    @SuppressWarnings("deprecation")
    public static void register(ModelEvent.ModifyBakingResult event) {
        var models = event.getModels();
        BakedModel missing = models.get(ModelBakery.MISSING_MODEL_LOCATION);
        for (var item : BuiltInRegistries.ITEM) {
            if (!(item instanceof BlockItem)) continue;
            var id = BuiltInRegistries.ITEM.getKey(item);
            if (!HexieCore.MOD_ID.equals(id.getNamespace())) continue;
            var key = new ModelResourceLocation(id, "inventory");
            BakedModel model = models.get(key);
            if (model == null || model == missing || model.isCustomRenderer() || !model.isGui3d()) continue;

            Vector3f angle = model.getTransforms().gui.rotation;
            var fit = new InventoryModelFit(angle.x, angle.y, angle.z);
            var random = RandomSource.create(42L);
            // Match ItemRenderer, including composite OBJ passes and direction-culled faces.
            for (BakedModel pass : model.getRenderPasses(new ItemStack(item), true)) {
                for (Direction side : Direction.values()) measure(pass, side, random, fit);
                measure(pass, null, random, fit);
            }
            fit.finish().ifPresent(result -> models.put(key, new InventoryBlockModels(model, result)));
        }
    }

    private static void measure(BakedModel pass, Direction side, RandomSource random, InventoryModelFit fit) {
        random.setSeed(42L);
        for (var quad : pass.getQuads(null, side, random)) fit.includeQuad(quad.getVertices());
    }

    private static ItemTransform transform(InventoryModelFit.Transform fit) {
        return new ItemTransform(vector(fit.degrees()), vector(fit.translation()), new Vector3f((float) fit.scale()));
    }

    private static Vector3f vector(Vec v) {
        return new Vector3f((float) v.x(), (float) v.y(), (float) v.z());
    }

    @Override
    public BakedModel applyTransform(ItemDisplayContext context, PoseStack pose, boolean leftHand) {
        if (context != ItemDisplayContext.GUI) return originalModel.applyTransform(context, pose, leftHand);
        gui.apply(false, pose);
        return originalModel;
    }

}
