package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.RoofVentPlacement;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Read-only roof geometry for the placement preview and the vent editor. */
final class RoofVentSurface {
    private RoofVentSurface() {}

    static FreePlaceConfig fit(BlockAndTintGetter level, BlockPos pos, FreePlaceConfig cfg) {
        if (!RoofVentPlacement.isVent(cfg.model()) || cfg.pitch() != 0 || cfg.roll() != 0) return cfg;
        BlockPos support = pos.below();
        var state = level.getBlockState(support);
        if (PanelExtensionBridge.definitionOf(state).extension() != PartCatalog.Extension.ROOF) {
            return cfg;
        }
        var consumer = HexieNeoForgeClientInit.renderConsumer();
        if (consumer == null) return cfg;
        Vec foot = new Vec(pos.getX() + 0.5 + cfg.offsetX(), pos.getY() + cfg.offsetY(), pos.getZ() + 0.5 + cfg.offsetZ());
        double radius = (cfg.model().placementProbeBounds().maxX() - 0.5) / Math.cos(Math.PI / 8);
        var surfaces = new ArrayList<SurfaceQuad>();
        // Overhanging roofs can have an owner outside the footprint. Include it and any adjoining panels.
        collectRoof(consumer.compiler(), level, support, state, foot, radius, surfaces);
        for (BlockPos other : BlockPos.betweenClosed(
                BlockPos.containing(foot.x() - radius, support.getY(), foot.z() - radius),
                BlockPos.containing(foot.x() + radius, support.getY(), foot.z() + radius))) {
            if (other.equals(support) || (level instanceof ClientLevel world && !world.isLoaded(other))) continue;
            var neighbor = level.getBlockState(other);
            if (PanelExtensionBridge.definitionOf(neighbor).extension() == PartCatalog.Extension.ROOF) {
                collectRoof(consumer.compiler(), level, other, neighbor, foot, radius, surfaces);
            }
        }
        return RoofVentPlacement.fit(NeoForgeLevelBlockSpace.toCell(pos), cfg, surfaces);
    }

    private static void collectRoof(NeoForgeModelMeshCompiler compiler, BlockAndTintGetter level,
                                    BlockPos pos, BlockState state, Vec foot, double radius, List<SurfaceQuad> surfaces) {
        // Sample the same mesh as windows, but keep slopes beyond the window sampler's depth band.
        var mesh = compiler.resolveWorldBlockMesh(level, pos, state);
        if (mesh == null || mesh.isEmpty()) return;
        double x = foot.x() - pos.getX(), z = foot.z() - pos.getZ();
        for (var triangle : mesh.triangles()) {
            var a = triangle.a().pos();
            var b = triangle.b().pos();
            var c = triangle.c().pos();
            if (Math.max(a.x(), Math.max(b.x(), c.x())) < x - radius
                    || Math.min(a.x(), Math.min(b.x(), c.x())) > x + radius
                    || Math.max(a.z(), Math.max(b.z(), c.z())) < z - radius
                    || Math.min(a.z(), Math.min(b.z(), c.z())) > z + radius) continue;
            Vec p = worldPoint(pos, a), q = worldPoint(pos, b), r = worldPoint(pos, c);
            Vec normal = q.sub(p).cross(r.sub(p));
            double length = normal.length();
            if (length <= 1e-8 || normal.y() < 0.25 * length) continue;
            surfaces.add(new SurfaceQuad(p, q, r, r, normal.scale(1 / length), (p.y() + q.y() + r.y()) / 3 - foot.y()));
        }
    }

    private static Vec worldPoint(BlockPos pos, dev.hexie.renderer.Vec p) {
        return new Vec(pos.getX() + p.x(), pos.getY() + p.y(), pos.getZ() + p.z());
    }
}
