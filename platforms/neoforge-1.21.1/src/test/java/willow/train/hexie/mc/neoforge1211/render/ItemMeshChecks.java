package willow.train.hexie.mc.neoforge1211.render;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/** Check the same atlas conversion and retained source ownership used by the client without a GL context. */
public final class ItemMeshChecks {
    @SuppressWarnings("deprecation")
    private static SimpleBakedModel model(List<BakedQuad> quads, boolean flat) {
        var faces = new EnumMap<Direction, List<BakedQuad>>(Direction.class);
        for (Direction face : Direction.values()) faces.put(face, List.of());
        faces.put(Direction.SOUTH, quads);
        return new SimpleBakedModel(List.of(), faces, true, true, !flat, null,
                ItemTransforms.NO_TRANSFORMS, ItemOverrides.EMPTY) {
            @Override public List<RenderType> getRenderTypes(ItemStack stack, boolean cull) {
                return List.of(flat ? RenderType.itemEntityTranslucentCull(TextureAtlas.LOCATION_BLOCKS)
                        : RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS));
            }
        };
    }

    public static void run() {
        int[] data = new int[32];
        for (int i = 0; i < 4; i++) {
            data[8*i] = Float.floatToRawIntBits(i == 1 || i == 2 ? 1 : 0);
            data[8*i + 1] = Float.floatToRawIntBits(i >= 2 ? 1 : 0);
            data[8*i + 2] = Float.floatToRawIntBits(.5f);
            data[8*i + 3] = -1;
            data[8*i + 4] = Float.floatToRawIntBits(.125f);
            data[8*i + 5] = Float.floatToRawIntBits(.75f);
        }
        var quads = List.of(new BakedQuad(data, 3, Direction.SOUTH, null, true));
        var log = new ItemStack(Items.OAK_LOG);
        var cube = model(quads, false);
        var block = NeoForgeItemMeshCompiler.compile(log, cube, i -> 0xff112230 + i);
        assert block != null && !block.flat();
        var mesh = block.mesh();
        assert !mesh.diskCacheable() && mesh.triangles().size() == 2;
        var face = mesh.triangles().getFirst();
        assert face.ax() == -.5 && face.ay() == -.5 && face.az() == 0 && face.cx() == .5;
        assert face.argb() == 0xff112233 && face.au() == .125 && face.av() == .75 && face.anz() == 1;
        var sprite = NeoForgeItemMeshCompiler.compile(new ItemStack(Items.APPLE), model(quads, true), i -> 0x7fabcdef);
        assert sprite != null && sprite.flat() && !face.translucent() && sprite.mesh().triangles().getFirst().translucent();
        assert !sprite.mesh().geometryId().equals(mesh.geometryId());
        log.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        assert NeoForgeItemMeshCompiler.compile(log, cube) == null;
        var compiler = new NeoForgeModelMeshCompiler();
        var compiled = compiler.registerProceduralMesh(mesh);
        assert compiled.triangles().size() == 2 && !compiled.diskCacheable();
        assert compiler.registerProceduralMesh(mesh) == compiled;
        var ref = ModelPartRef.of(mesh.geometryId(), "atlas:blocks");
        assert compiler.resolvePartMesh(ref.geometryId(), ref.materialId()) == compiled;
        var group = new ActionGroupFrame(1L, -1L, ActionGroupFrame.GroupKind.STATIC_WORLD,
                1, RenderPose.IDENTITY, Optional.empty(), List.of(ref), InstanceParams.DEFAULT);
        var live = RenderSubmission.builder("live", 0, 0).addGroup(group).addProceduralMesh(mesh).build();
        var removed = RenderSubmission.builder("live", 1, 0).build();
        var released = new HashSet<String>();
        compiler.trackRemovedProjections(live, removed);
        compiler.retireUnusedMeshes(List.of(live), released::add);
        assert released.isEmpty();
        compiler.retireUnusedMeshes(List.of(), released::add);
        assert released.contains(mesh.geometryId());
        assert !compiler.tryRestoreProceduralFromCache(mesh.geometryId(), mesh.revision());
        System.out.println("Item mesh and resource lifetime checks passed");
    }
}
