package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.render.ProceduralMeshSpec;

/** Client-thread adapter for stationary item displays using the block atlas. Unsupported passes
 * fall back as a whole, never leaving half an item in the retained scene. */
public final class NeoForgeItemMeshCompiler {
    static final String PREFIX = "hexie:item_display/";
    private static long serial;

    private NeoForgeItemMeshCompiler() {}

    public record Model(ProceduralMeshSpec mesh, boolean flat) {}

    public static Model compile(ItemStack stack, BakedModel model) {
        return compile(stack, model, index -> Minecraft.getInstance().getItemColors().getColor(stack, index));
    }

    static Model compile(ItemStack stack, BakedModel model, IntUnaryOperator tint) {
        if (stack.hasFoil() || model.isCustomRenderer() || stack.is(Items.TRIDENT) || stack.is(Items.SPYGLASS)
                || stack.is(Items.CLOCK) || stack.is(Items.COMPASS) || stack.is(Items.RECOVERY_COMPASS)) return null;
        var pose = new PoseStack();
        var actual = model.applyTransform(ItemDisplayContext.NONE, pose, false);
        if (actual.isCustomRenderer() || !pose.last().pose().equals(new org.joml.Matrix4f())) return null;
        boolean cull = !(stack.getItem() instanceof BlockItem block
                && (block.getBlock() instanceof HalfTransparentBlock || block.getBlock() instanceof StainedGlassPaneBlock));
        var triangles = new ArrayList<CompiledMesh.Tri>();
        var random = RandomSource.create(42);
        var faces = Direction.values();
        for (var pass : actual.getRenderPasses(stack, cull)) {
            if (pass.isCustomRenderer()) return null;
            var layers = pass.getRenderTypes(stack, cull);
            if (layers.size() != 1) return null;
            var layer = layers.getFirst();
            var atlas = TextureAtlas.LOCATION_BLOCKS;
            boolean translucent = layer == RenderType.entityTranslucentCull(atlas)
                    || layer == RenderType.itemEntityTranslucentCull(atlas);
            if (!translucent && layer != RenderType.entityCutout(atlas) && layer != RenderType.entitySolid(atlas)) return null;
            for (int i = 0; i <= faces.length; i++) {
                random.setSeed(42);
                var quads = pass.getQuads(null, i == faces.length ? null : faces[i], random, ModelData.EMPTY, null);
                append(quads, translucent, tint, triangles);
            }
        }
        return triangles.isEmpty() ? null : new Model(mesh(triangles), !actual.isGui3d());
    }

    private static void append(List<BakedQuad> quads, boolean translucent, IntUnaryOperator tint,
                       List<CompiledMesh.Tri> triangles) {
        var material = translucent ? "atlas:blocks:translucent" : "atlas:blocks:cutout";
        for (var quad : quads) {
            int argb = quad.isTinted() ? tint.applyAsInt(quad.getTintIndex()) : -1;
            BakedQuadCompiler.unpackQuad(quad, -.5, -.5, -.5, material, translucent, 0,
                    false, argb, triangles.size(), triangles, null);
        }
    }

    // Atlas UVs and tint values are valid only for this client resource generation.
    private static ProceduralMeshSpec mesh(List<CompiledMesh.Tri> triangles) {
        var out = new ArrayList<ProceduralMeshSpec.Tri>(triangles.size());
        for (var tri : triangles) {
            var a = tri.a();
            var b = tri.b();
            var c = tri.c();
            out.add(new ProceduralMeshSpec.Tri(tri.originalFaceId(),
                    a.pos().x(), a.pos().y(), a.pos().z(), a.normal().x(), a.normal().y(), a.normal().z(), a.u(), a.v(),
                    b.pos().x(), b.pos().y(), b.pos().z(), b.normal().x(), b.normal().y(), b.normal().z(), b.u(), b.v(),
                    c.pos().x(), c.pos().y(), c.pos().z(), c.normal().x(), c.normal().y(), c.normal().z(), c.u(), c.v(),
                    tri.materialId(), tri.argb(), tri.translucent()));
        }
        return ProceduralMeshSpec.temporary(PREFIX + (++serial), 1L, out);
    }
}
