package willow.train.hexie.mc.neoforge1211.builder;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.LightState;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.host.BlockRenderFrame;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/**
 * HeXie Renderer ({@link HexieRenderEngine}) emissive overlay for ONLY the CRT screen face of
 * placed {@link McIntosh128KBlock} blocks.
 *
 * <p>Submits a 2-triangle {@link CompiledMesh} per horizontal {@link Direction} referencing the
 * exact CRT screen region ({@code 2SaOQffx}) of {@code hexie:block/mcintosh128k} on the block
 * atlas with {@link InstanceStyle#withEmissive(float)} ({@code 1.22f} — full-bright unshaded
 * phosphor + soft HeXie bloom) and a short-range cool-cyan {@link LightState} point glow right in
 * front of the bezel, while leaving the beige chassis, keyboard, and mouse 100% normally lit.
 */
public final class McIntosh128KScreenGlowOverlay {
    private static final String HOST_PROVIDER_ID = "hexie:mcintosh128k_screen_glow";
    private static final String MATERIAL_SOLID = "atlas:blocks";
    private static final long GROUP_STATIC_SCREENS = 0x48584D43_00000001L;
    private static final long LIGHT_ID_MASK = 0x48584D4C_00000000L;
    private static final ResourceLocation SCREEN_SPRITE_ID =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "block/mcintosh128k");

    /**
     * Emissive strength > 1.0 gives crisp unshaded full-bright output across FULL/BASIC/IRIS tiers
     * and gently crosses {@code HexiePostProcess}'s 0.86 bloom threshold on bright cyan pixels
     * while keeping the dark happy-Mac smiley face crisp and legible.
     */
    private static final InstanceStyle SCREEN_EMISSIVE_STYLE =
            InstanceStyle.DEFAULT.withEmissive(1.22f);

    private static final Vec CRT_LIGHT_RGB = new Vec(0.28, 0.82, 1.0);
    private static final double CRT_LIGHT_INTENSITY = 0.42;
    private static final double CRT_LIGHT_RADIUS = 3.2;
    private static final double CRT_LIGHT_MAX_DIST_SQ = 24.0 * 24.0;

    private static final class CachedScreenModel {
        final String modelKey;
        final CompiledMesh mesh;
        long registeredClearGen = Long.MIN_VALUE;

        CachedScreenModel(String modelKey, CompiledMesh mesh) {
            this.modelKey = modelKey;
            this.mesh = mesh;
        }
    }

    private record ScreenLight(willow.train.hexie.base.spatial.model.Vec centre, LightState light) {}
    private record ScreenGroup(BlockRenderFrame frame, GroupPose pose, List<ScreenLight> lights) {}

    private static final List<ScreenGroup> groups = new ArrayList<>();
    private static final Long2ObjectLinkedOpenHashMap<Map<BlockPos, Direction>> TRACKED_SCREENS =
            new Long2ObjectLinkedOpenHashMap<>();
    private static final Map<Direction, CachedScreenModel> MESH_CACHE = new EnumMap<>(Direction.class);
    private static boolean registered;
    private static boolean structureDirty;
    private static long staticRevCounter = 1L;
    private static long reloadGeneration = 1L;
    private static long lastEngineClearGen = Long.MIN_VALUE;
    private static ClientLevel trackedLevel;

    private McIntosh128KScreenGlowOverlay() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        ClientRenderState.registerHostProvider(HOST_PROVIDER_ID, McIntosh128KScreenGlowOverlay::collectHostFrame);
    }

    public static void chunkUnloaded(long key) {
        if (TRACKED_SCREENS.remove(key) != null) structureDirty = true;
    }

    public static void blockChanged(ClientLevel level, BlockPos pos, BlockState state) {
        ensureLevel(level);
        long key = ChunkPos.asLong(pos);
        if (state != null && state.getBlock() instanceof McIntosh128KBlock) {
            Direction facing = state.getValue(McIntosh128KBlock.FACING);
            var screens = TRACKED_SCREENS.computeIfAbsent(key, k -> new LinkedHashMap<>());
            if (screens.put(pos.immutable(), facing) != facing) structureDirty = true;
        } else {
            var screens = TRACKED_SCREENS.get(key);
            if (screens == null || screens.remove(pos) == null) return;
            if (screens.isEmpty()) TRACKED_SCREENS.remove(key);
            structureDirty = true;
        }
    }

    public static synchronized void onResourceReload() {
        MESH_CACHE.clear();
        reloadGeneration++;
        structureDirty = true;
    }

    public static synchronized void clear() {
        TRACKED_SCREENS.clear();
        MESH_CACHE.clear();
        trackedLevel = null;
        structureDirty = false;
        HexieRenderEngine eng = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        if (eng != null) for (var group : groups) eng.removeGroup(group.pose().groupId());
        groups.clear();
    }

    private static void ensureLevel(ClientLevel level) {
        if (trackedLevel != level) {
            TRACKED_SCREENS.clear();
            trackedLevel = level;
            structureDirty = true;
        }
    }

    private static synchronized void collectHostFrame(long frameId, float partialTick,
                                                      List<GroupPose> outPoses,
                                                      List<ProceduralDeform> outDeforms,
                                                      List<LightState> outLights) {
        if (ClientRenderState.demo == null) return;
        HexieRenderEngine engine = ClientRenderState.engine();
        if (engine == null) return;

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        ensureLevel(level);

        long clearGen = engine.clearGeneration();
        if (clearGen != lastEngineClearGen) {
            lastEngineClearGen = clearGen;
            groups.clear();
            structureDirty = true;
        }
        if (structureDirty) rebuild(engine, level, clearGen);
        if (groups.isEmpty()) return;
        var cam = mc.gameRenderer.getMainCamera().getPosition();
        for (int i = 0; i < groups.size(); i++) {
            ScreenGroup group = groups.get(i);
            outPoses.add(group.pose());
            var pose = group.frame().worldPose(frameId, partialTick);
            for (int j = 0; j < group.lights().size(); j++) {
                var entry = group.lights().get(j);
                var p = group.frame() == BlockRenderFrame.WORLD ? entry.centre() : pose.transformPoint(entry.centre());
                if (cam.distanceToSqr(p.x(), p.y(), p.z()) <= CRT_LIGHT_MAX_DIST_SQ) outLights.add(entry.light());
            }
        }
    }

    private static void rebuild(HexieRenderEngine engine, ClientLevel level, long clearGen) {
        structureDirty = false;
        int previousCount = groups.size();
        groups.clear();
        var screens = new LinkedHashMap<BlockRenderFrame, List<Map.Entry<BlockPos, Direction>>>();
        for (var chunk : TRACKED_SCREENS.long2ObjectEntrySet()) {
            var frame = NeoForgeWorldRenderBridge.blockFrame(chunk.getLongKey());
            screens.computeIfAbsent(frame, ignored -> new ArrayList<>()).addAll(chunk.getValue().entrySet());
        }
        for (var batch : screens.entrySet()) {
            BlockRenderFrame frame = batch.getKey();
            long id = GROUP_STATIC_SCREENS + groups.size();
            var refs = new ArrayList<StructureRevision.ModelRef>(batch.getValue().size());
            var lights = new ArrayList<ScreenLight>(batch.getValue().size());
            for (var entry : batch.getValue()) {
                Direction facing = entry.getValue();
                String model = ensureScreenModelRegistered(engine, clearGen, facing);
                if (model == null) {
                    structureDirty = true;
                    continue;
                }
                BlockPos p = frame.local(entry.getKey());
                refs.add(new StructureRevision.ModelRef(model, MATERIAL_SOLID,
                        new Pose(new Vec(p.getX(), p.getY(), p.getZ()), 0, 0, 0, 1), SCREEN_EMISSIVE_STYLE));
                double lx = p.getX() + McIntosh128KDriveGeometry.rotatePointX(
                        McIntosh128KDriveGeometry.SCREEN_LIGHT_LOCAL_X,
                        McIntosh128KDriveGeometry.SCREEN_LIGHT_LOCAL_Z, facing);
                double ly = p.getY() + McIntosh128KDriveGeometry.SCREEN_LIGHT_LOCAL_Y;
                double lz = p.getZ() + McIntosh128KDriveGeometry.rotatePointZ(
                        McIntosh128KDriveGeometry.SCREEN_LIGHT_LOCAL_X,
                        McIntosh128KDriveGeometry.SCREEN_LIGHT_LOCAL_Z, facing);
                long lightId = LIGHT_ID_MASK ^ (entry.getKey().asLong() * 0x9E3779B97F4A7C15L);
                var centre = new willow.train.hexie.base.spatial.model.Vec(p.getX() + 0.5, p.getY() + 0.7, p.getZ() + 0.5);
                lights.add(new ScreenLight(centre, new LightState(lightId, id, frame.parent(),
                        new Vec(lx, ly, lz), CRT_LIGHT_RGB, CRT_LIGHT_INTENSITY, CRT_LIGHT_RADIUS,
                        true, LightState.LightKind.POINT, 0.0, 0.0)));
            }
            if (refs.isEmpty()) continue;
            var host = new StructureRevision.SurfaceHostId.World(level.dimension().location().toString(),
                    new StructureRevision.Cell(0, 0, 0));
            engine.structure(new StructureRevision(id, ++staticRevCounter, host, refs, List.of(),
                    frame == BlockRenderFrame.WORLD));
            groups.add(new ScreenGroup(frame, new GroupPose(id, frame.parent(), Pose.IDENTITY, Optional.empty()), lights));
        }
        for (int i = groups.size(); i < previousCount; i++) engine.removeGroup(GROUP_STATIC_SCREENS + i);
    }

    private static String ensureScreenModelRegistered(HexieRenderEngine engine, long clearGen, Direction facing) {
        Direction dir = (facing != null && facing.getAxis().isHorizontal()) ? facing : Direction.NORTH;
        CachedScreenModel cached = MESH_CACHE.get(dir);
        if (cached == null) {
            CompiledMesh built = buildScreenMesh(dir);
            if (built.isEmpty()) return null;
            String key = "hexie:mcintosh128k_screen:" + reloadGeneration + ":" + dir.getName();
            cached = new CachedScreenModel(key, built);
            MESH_CACHE.put(dir, cached);
        }
        if (cached.registeredClearGen != clearGen) {
            engine.registerCompiledModel(cached.modelKey, cached.mesh);
            cached.registeredClearGen = clearGen;
        }
        return cached.modelKey;
    }

    private static CompiledMesh buildScreenMesh(Direction facing) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return CompiledMesh.EMPTY;
        TextureAtlasSprite sprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(SCREEN_SPRITE_ID);
        if (sprite == null || MissingTextureAtlasSprite.getLocation().equals(sprite.contents().name())) {
            return CompiledMesh.EMPTY;
        }

        double u0 = sprite.getU0();
        double u1 = sprite.getU1();
        double v0 = sprite.getV0();
        double v1 = sprite.getV1();
        double uLeft = u0 + (u1 - u0) * McIntosh128KDriveGeometry.SCREEN_U_MIN;
        double uRight = u0 + (u1 - u0) * McIntosh128KDriveGeometry.SCREEN_U_MAX;
        double vTop = v0 + (v1 - v0) * McIntosh128KDriveGeometry.SCREEN_V_MIN;
        double vBot = v0 + (v1 - v0) * McIntosh128KDriveGeometry.SCREEN_V_MAX;

        double nx = McIntosh128KDriveGeometry.rotateVectorX(
                McIntosh128KDriveGeometry.SCREEN_NORMAL_X, McIntosh128KDriveGeometry.SCREEN_NORMAL_Z, facing);
        double ny = McIntosh128KDriveGeometry.SCREEN_NORMAL_Y;
        double nz = McIntosh128KDriveGeometry.rotateVectorZ(
                McIntosh128KDriveGeometry.SCREEN_NORMAL_X, McIntosh128KDriveGeometry.SCREEN_NORMAL_Z, facing);
        Vec normal = new Vec(nx, ny, nz);

        double off = McIntosh128KDriveGeometry.SCREEN_NORMAL_OFFSET;
        CompiledMesh.Vertex tl = screenVertex(
                McIntosh128KDriveGeometry.SCREEN_LEFT_X,
                McIntosh128KDriveGeometry.SCREEN_TOP_Y,
                McIntosh128KDriveGeometry.SCREEN_TOP_Z,
                facing, normal, off, uLeft, vTop);
        CompiledMesh.Vertex bl = screenVertex(
                McIntosh128KDriveGeometry.SCREEN_LEFT_X,
                McIntosh128KDriveGeometry.SCREEN_BOT_Y,
                McIntosh128KDriveGeometry.SCREEN_BOT_Z,
                facing, normal, off, uLeft, vBot);
        CompiledMesh.Vertex br = screenVertex(
                McIntosh128KDriveGeometry.SCREEN_RIGHT_X,
                McIntosh128KDriveGeometry.SCREEN_BOT_Y,
                McIntosh128KDriveGeometry.SCREEN_BOT_Z,
                facing, normal, off, uRight, vBot);
        CompiledMesh.Vertex tr = screenVertex(
                McIntosh128KDriveGeometry.SCREEN_RIGHT_X,
                McIntosh128KDriveGeometry.SCREEN_TOP_Y,
                McIntosh128KDriveGeometry.SCREEN_TOP_Z,
                facing, normal, off, uRight, vTop);

        CompiledMesh.Tri t0 = new CompiledMesh.Tri(0, tl, bl, br, MATERIAL_SOLID, 0xFFFFFFFF, false);
        CompiledMesh.Tri t1 = new CompiledMesh.Tri(0, tl, br, tr, MATERIAL_SOLID, 0xFFFFFFFF, false);
        return CompiledMesh.of(List.of(t0, t1)).withoutDiskCache();
    }

    private static CompiledMesh.Vertex screenVertex(double northX, double northY, double northZ,
                                                    Direction facing, Vec normal, double normalOffset,
                                                    double u, double v) {
        double rx = McIntosh128KDriveGeometry.rotatePointX(northX, northZ, facing) + normal.x() * normalOffset;
        double ry = northY + normal.y() * normalOffset;
        double rz = McIntosh128KDriveGeometry.rotatePointZ(northX, northZ, facing) + normal.z() * normalOffset;
        return new CompiledMesh.Vertex(new Vec(rx, ry, rz), normal, u, v);
    }
}
