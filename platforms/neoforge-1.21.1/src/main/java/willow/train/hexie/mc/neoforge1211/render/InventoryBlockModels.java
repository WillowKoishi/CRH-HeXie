package willow.train.hexie.mc.neoforge1211.render;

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
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.InventoryModelFit;
import willow.train.hexie.render.ProceduralMeshSpec;

/** Fits each block item once per bake. World models and non-GUI item transforms stay untouched. */
public final class InventoryBlockModels extends BakedModelWrapper<BakedModel> {
    private final ItemTransform gui;
    private final BakedModel guiModel;

    private InventoryBlockModels(BakedModel original, BakedModel guiModel, InventoryModelFit.Transform fit) {
        super(original);
        this.guiModel = guiModel;
        gui = transform(fit);
    }

    @SuppressWarnings("deprecation")
    public static void register(ModelEvent.ModifyBakingResult event) {
        var models = event.getModels();
        BakedModel missing = models.get(ModelBakery.MISSING_MODEL_VARIANT);
        for (var item : BuiltInRegistries.ITEM) {
            var id = BuiltInRegistries.ITEM.getKey(item);
            if (!HexieCore.MOD_ID.equals(id.getNamespace())) continue;
            // Station gates use a plain item registered under the block's identifier.
            if (!(item instanceof BlockItem) && !BuiltInRegistries.BLOCK.containsKey(id)) continue;
            var key = ModelResourceLocation.inventory(id);
            BakedModel model = models.get(key);
            if (model == null || model == missing || model.isCustomRenderer() || !model.isGui3d()) continue;

            // A separate_transforms model can have an empty base and a dedicated GUI mesh.
            BakedModel guiModel = model.applyTransform(ItemDisplayContext.GUI, new PoseStack(), false);
            if (guiModel.isCustomRenderer() || !guiModel.isGui3d() || guiModel == missing) continue;
            Vector3f angle = guiModel.getTransforms().gui.rotation;
            var fit = new InventoryModelFit(angle.x, angle.y, angle.z);
            var random = RandomSource.create(42L);
            // Match ItemRenderer, including composite OBJ passes and direction-culled faces.
            for (BakedModel pass : guiModel.getRenderPasses(new ItemStack(item), true)) {
                for (Direction side : Direction.values()) measure(pass, side, random, fit);
                measure(pass, null, random, fit);
            }
            fit.finish().ifPresent(result -> models.put(key, new InventoryBlockModels(model, guiModel, result)));
        }
    }

    private static void measure(BakedModel pass, Direction side, RandomSource random, InventoryModelFit fit) {
        random.setSeed(42L);
        for (var quad : pass.getQuads(null, side, random, ModelData.EMPTY, null)) fit.includeQuad(quad.getVertices());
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
        return guiModel;
    }

    /** Custom item renderers receive the original GUI transform and half-block shift already applied.
     * Cache the local correction with the mesh so the outer slot pose (including GUI scale) survives. */
    public static Matrix4f meshCorrection(ItemTransform original, ProceduralMeshSpec mesh) {
        Vector3f angle = original.rotation;
        var fit = new InventoryModelFit(angle.x, angle.y, angle.z);
        fit.include(mesh);
        // Keep a full pixel on each side for painted presets and imported workbench scenes.
        var result = fit.finish(14.0 / 16.0);
        if (result.isEmpty()) return new Matrix4f();
        Matrix4f before = itemMatrix(original);
        if (Math.abs(before.determinant()) < 1e-10f) return new Matrix4f();
        return before.invert().mul(itemMatrix(transform(result.get())));
    }

    private static Matrix4f itemMatrix(ItemTransform transform) {
        PoseStack pose = new PoseStack();
        transform.apply(false, pose);
        pose.translate(-0.5f, -0.5f, -0.5f);
        return pose.last().pose();
    }
}
