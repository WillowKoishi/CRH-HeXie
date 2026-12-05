package willow.train.hexie.render.rendererbridge;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.DrivingConsoleEntityView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.TestDrivingConsoleBlockView;
import willow.train.hexie.core.api.cab.CabSurfaceHost;
import willow.train.hexie.core.api.interaction.ControlSurface;
import willow.train.hexie.render.blockentity.console.DrivingConsoleRenderer;

/**
 * Routes world-placed cab driving console 3D models (throttle/brake/reverser levers, switches,
 * handles, and CTCS2 DMI grey housing) into {@link HexieRenderEngine}'s GPU-driven MDI pipeline.
 * <ul>
 *   <li>Compiles each standalone {@link ModelResourceLocation} part ONCE into a shared {@link CompiledMesh} cache.</li>
 *   <li>Publishes ONE {@link StructureRevision} per world console with shared {@link ModelRef}s (zero mesh duplication
 *       across cabs!), updating only when cab controls/state change.</li>
 *   <li>Skips CPU {@code DrivingConsoleRenderer} entirely when out of 28m DMI range (or when no DMI mount exists),
 *       while keeping live glowing CTCS2 DMI screen rendering within 28m.</li>
 * </ul>
 */
final class ConsoleGroups {
    private static final long WORLD_CONSOLE_GROUP_PREFIX = 0x4858434E_00000000L; // "HXCN"
    private static final AtomicLong NEXT_WORLD_CONSOLE_ID = new AtomicLong(WORLD_CONSOLE_GROUP_PREFIX + 1L);

    private record PartKey(ModelResourceLocation model, String layerName) {}
    private static final Map<PartKey, CompiledMesh> PART_MESH_CACHE = new ConcurrentHashMap<>();

    private static final class WorldConsoleEntry {
        final BlockPos pos;
        DrivingConsoleEntityView cachedCab;
        BlockState lastState;
        long groupId;
        long lastPartsSig = Long.MIN_VALUE;
        boolean emptyHandled;
        boolean hasDmiMount;
        StructureRevision revision;
        GroupPose cachedPose;
        long registeredClearGen = Long.MIN_VALUE;

        WorldConsoleEntry(BlockPos pos) {
            this.pos = pos;
        }
    }

    private static final Map<BlockPos, WorldConsoleEntry> TRACKED_WORLD = new HashMap<>(64);
    private static final ArrayList<WorldConsoleEntry> TRACKED_WORLD_LIST = new ArrayList<>(64);
    private static final IdentityHashMap<BlockEntity, WorldConsoleEntry> FAST_SKIP_CONSOLES = new IdentityHashMap<>(64);
    private static long fastSkipClearGen = Long.MIN_VALUE;
    private static ClientLevel fastSkipLevel;
    private static ClientLevel lastWorldLevel;
    private static long lastWorldCheckTick = Long.MIN_VALUE;
    private static int worldValidatePhase;

    private ConsoleGroups() {}

    private static String partGeomId(ModelResourceLocation model, RenderType layer) {
        String ltag = layer == RenderType.translucent() ? ":t"
                : (layer == RenderType.solid() ? ":s" : ":c");
        return "hexie:console_part|" + model.id() + "#" + model.variant() + ltag;
    }

    private static CompiledMesh compileConsolePart(ModelResourceLocation model, RenderType layer) {
        String layerKey = layer == RenderType.translucent() ? "translucent"
                : (layer == RenderType.solid() ? "solid" : "cutout");
        return PART_MESH_CACHE.computeIfAbsent(new PartKey(model, layerKey), k -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return CompiledMesh.EMPTY;
            BakedModel baked = mc.getModelManager().getModel(model);
            if (baked == null) return CompiledMesh.EMPTY;
            return BakedModelMeshCompiler.compilePartialModel(baked, layer);
        });
    }

    /**
     * Returns {@code true} when {@link HexieRenderEngine} owns the 3D console models of this world
     * {@code DrivingConsoleEntity}, suppressing CPU {@code ModelRenderer.renderModel} duplication.
     */
    static boolean handleRender(DrivingConsoleEntityView cab) {
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        if (engine == null) return false;
        BlockEntity be = cab.asBlockEntity();
        BlockState state = be.getBlockState();
        if (state.getBlock() instanceof TestDrivingConsoleBlockView) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;

        long clearGen = engine.clearGeneration();
        if (fastSkipClearGen != clearGen || fastSkipLevel != mc.level) {
            FAST_SKIP_CONSOLES.clear();
            fastSkipClearGen = clearGen;
            fastSkipLevel = mc.level;
        }
        if (!be.isRemoved() && FAST_SKIP_CONSOLES.containsKey(be)) {
            return true;
        }
        Level level = be.getLevel();
        if (level != mc.level || mc.level.getBlockEntity(be.getBlockPos()) != be) {
            return false;
        }

        BlockPos pos = be.getBlockPos().immutable();
        WorldConsoleEntry entry = TRACKED_WORLD.get(pos);
        if (entry == null) {
            entry = new WorldConsoleEntry(pos);
            entry.cachedCab = cab;
            TRACKED_WORLD.put(pos, entry);
            TRACKED_WORLD_LIST.add(entry);
            return false;
        }
        if (entry.emptyHandled) {
            if (!be.isRemoved()) FAST_SKIP_CONSOLES.put(be, entry);
            return true;
        }
        if (entry.groupId == 0L) return false;
        var snap = engine.snapshot();
        if (snap != null && snap.sections().containsKey(entry.groupId) && snap.world().containsKey(entry.groupId)) {
            if (!be.isRemoved()) FAST_SKIP_CONSOLES.put(be, entry);
            return true;
        }
        return false;
    }

    /** Full world-BE skip check at Sodium HEAD: skips completely when 3D geometry is GPU-managed and DMI screen is not needed. */
    static boolean shouldSkipWorldConsole(DrivingConsoleEntityView cab) {
        if (!handleRender(cab)) return false;
        if (ClientRenderState.isIrisShadowPass()) return true;
        BlockEntity be = cab.asBlockEntity();
        WorldConsoleEntry entry = FAST_SKIP_CONSOLES.get(be);
        if (entry != null && !entry.hasDmiMount) {
            if (!be.isRemoved()) ClientRenderState.markFastSkipWorldBe(be);
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameRenderer == null) return false;
        var cam = mc.gameRenderer.getMainCamera().getPosition();
        BlockPos pos = be.getBlockPos();
        double dx = (pos.getX() + 0.5) - cam.x;
        double dy = (pos.getY() + 0.5) - cam.y;
        double dz = (pos.getZ() + 0.5) - cam.z;
        return (dx * dx + dy * dy + dz * dz) > 29.0 * 29.0;
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine, List<GroupPose> poses) {
        if (level == null || engine == null || TRACKED_WORLD.isEmpty()) return;
        String dim = level.dimension().location().toString();
        long tick = level.getGameTime();
        long clearGen = engine.clearGeneration();
        boolean validateSlice = (level != lastWorldLevel) || (tick != lastWorldCheckTick);
        if (validateSlice) {
            lastWorldLevel = level;
            lastWorldCheckTick = tick;
            worldValidatePhase = (worldValidatePhase + 1) & 7;
        }
        var mc = Minecraft.getInstance();
        var cam = (mc != null && mc.gameRenderer != null) ? mc.gameRenderer.getMainCamera().getPosition() : null;

        for (int idx = TRACKED_WORLD_LIST.size() - 1; idx >= 0; idx--) {
            WorldConsoleEntry entry = TRACKED_WORLD_LIST.get(idx);
            BlockPos pos = entry.pos;
            DrivingConsoleEntityView cab = entry.cachedCab;
            boolean inSlice = validateSlice && ((idx & 7) == worldValidatePhase);
            boolean checkThis = cab == null || cab.asBlockEntity().isRemoved() || inSlice;
            if (checkThis) {
                if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                    evictWorldEntry(engine, entry);
                    TRACKED_WORLD.remove(pos);
                    swapRemove(idx);
                    continue;
                }
                BlockEntity be = level.getBlockEntity(pos);
                if (!(be instanceof DrivingConsoleEntityView liveCab) || be.isRemoved()) {
                    evictWorldEntry(engine, entry);
                    TRACKED_WORLD.remove(pos);
                    swapRemove(idx);
                    continue;
                }
                cab = liveCab;
                entry.cachedCab = liveCab;
            }
            BlockEntity be = cab.asBlockEntity();
            BlockState state = be.getBlockState();
            boolean nearPlayer = cam != null
                    && (Math.abs(pos.getX() + 0.5 - cam.x) <= 12.0
                    && Math.abs(pos.getY() + 0.5 - cam.y) <= 12.0
                    && Math.abs(pos.getZ() + 0.5 - cam.z) <= 12.0);
            boolean settled = entry.registeredClearGen == clearGen
                    && entry.lastState == state
                    && (entry.emptyHandled || entry.groupId != 0L)
                    && !inSlice && !nearPlayer;
            if (settled) {
                if (entry.cachedPose != null) poses.add(entry.cachedPose);
                continue;
            }

            if (!(state.getBlock() instanceof CabSurfaceHost host) || state.getBlock() instanceof TestDrivingConsoleBlockView) {
                evictWorldEntry(engine, entry);
                entry.emptyHandled = false;
                continue;
            }
            ControlSurface surface = host.surfaceGeometry(state);
            if (surface == ControlSurface.EMPTY) {
                evictWorldEntry(engine, entry);
                entry.emptyHandled = true;
                entry.hasDmiMount = false;
                entry.lastState = state;
                entry.registeredClearGen = clearGen;
                continue;
            }

            boolean hasDmi = false;
            var ctcs2 = HexieBridges.cabControl().ctcs2Panel().instance();
            for (var mount : surface.mounts()) {
                if (mount.module() == ctcs2) {
                    hasDmi = true;
                    break;
                }
            }
            entry.hasDmiMount = hasDmi;

            PoseStack baseStack = new PoseStack();
            baseStack.translate(pos.getX(), pos.getY(), pos.getZ());
            DrivingConsoleRenderer.orient(baseStack, host.cabFacing(state));
            Matrix4f baseMat = new Matrix4f(baseStack.last().pose());

            var refs = new ArrayList<ModelRef>(12);
            long[] sigBox = {17L * 31L + System.identityHashCode(state)};
            DrivingConsoleRenderer.visitModels(cab, surface, (model, transform, layer) -> {
                CompiledMesh cm = compileConsolePart(model, layer);
                if (cm.isEmpty()) return;
                String geomId = partGeomId(model, layer);
                Matrix4f full = new Matrix4f(baseMat).mul(transform);
                Pose p = DoorGroups.poseFromMatrix(full);
                refs.add(new ModelRef(geomId, "atlas:blocks", p));
                long h = sigBox[0];
                h = h * 31L + geomId.hashCode();
                h = h * 31L + Double.doubleToLongBits(Math.round(p.translation().x() * 10000.0));
                h = h * 31L + Double.doubleToLongBits(Math.round(p.translation().y() * 10000.0));
                h = h * 31L + Double.doubleToLongBits(Math.round(p.translation().z() * 10000.0));
                h = h * 31L + Double.doubleToLongBits(Math.round(p.x() * 10000.0));
                h = h * 31L + Double.doubleToLongBits(Math.round(p.y() * 10000.0));
                h = h * 31L + Double.doubleToLongBits(Math.round(p.z() * 10000.0));
                h = h * 31L + Double.doubleToLongBits(Math.round(p.w() * 10000.0));
                sigBox[0] = h;
            });

            if (refs.isEmpty()) {
                evictWorldEntry(engine, entry);
                entry.emptyHandled = true;
                entry.lastState = state;
                entry.registeredClearGen = clearGen;
                continue;
            }

            long sig = sigBox[0];
            if (entry.groupId == 0L || entry.lastPartsSig != sig || entry.registeredClearGen != clearGen || !engine.hasGroup(entry.groupId)) {
                // Ensure all shared part meshes are registered with the engine
                DrivingConsoleRenderer.visitModels(cab, surface, (model, transform, layer) -> {
                    CompiledMesh cm = compileConsolePart(model, layer);
                    if (!cm.isEmpty()) {
                        engine.registerCompiledModel(partGeomId(model, layer), cm);
                    }
                });
                if (entry.groupId == 0L) {
                    entry.groupId = NEXT_WORLD_CONSOLE_ID.getAndIncrement();
                }
                var hostId = new SurfaceHostId.World(dim, new Cell(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
                var rev = new StructureRevision(
                        entry.groupId,
                        HexieRendererAdapter.nextRevision(),
                        hostId,
                        refs,
                        List.of());
                engine.structure(rev);
                entry.revision = rev;
                entry.cachedPose = new GroupPose(entry.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty());
                entry.lastPartsSig = sig;
                entry.emptyHandled = false;
                entry.lastState = state;
                entry.registeredClearGen = clearGen;
            }
            if (entry.cachedPose != null) poses.add(entry.cachedPose);
        }
    }

    private static void swapRemove(int idx) {
        int last = TRACKED_WORLD_LIST.size() - 1;
        if (idx != last) TRACKED_WORLD_LIST.set(idx, TRACKED_WORLD_LIST.get(last));
        TRACKED_WORLD_LIST.remove(last);
    }

    private static void evictWorldEntry(HexieRenderEngine engine, WorldConsoleEntry entry) {
        if (entry.cachedCab != null) {
            BlockEntity be = entry.cachedCab.asBlockEntity();
            FAST_SKIP_CONSOLES.remove(be);
            ClientRenderState.unmarkFastSkipWorldBe(be);
        }
        if (engine != null && entry.groupId != 0L) {
            engine.removeGroup(entry.groupId);
        }
        entry.groupId = 0L;
        entry.revision = null;
        entry.cachedPose = null;
        entry.lastPartsSig = Long.MIN_VALUE;
        entry.emptyHandled = false;
        entry.registeredClearGen = Long.MIN_VALUE;
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        for (var e : TRACKED_WORLD.values()) evictWorldEntry(engine, e);
        TRACKED_WORLD.clear();
        TRACKED_WORLD_LIST.clear();
        FAST_SKIP_CONSOLES.clear();
        fastSkipLevel = null;
        fastSkipClearGen = Long.MIN_VALUE;
        lastWorldLevel = null;
        lastWorldCheckTick = Long.MIN_VALUE;
    }

    static void clearModelCaches() {
        PART_MESH_CACHE.clear();
        FAST_SKIP_CONSOLES.clear();
        for (var e : TRACKED_WORLD.values()) {
            e.lastState = null;
            e.lastPartsSig = Long.MIN_VALUE;
        }
    }
}
