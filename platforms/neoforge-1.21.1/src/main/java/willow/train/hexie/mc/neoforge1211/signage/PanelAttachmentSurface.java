package willow.train.hexie.mc.neoforge1211.signage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelAttachmentPicker;

/**
 * Thin MC surface-picking adapter over {@code :core} {@link PanelAttachmentPicker} for installed
 * exterior passenger screens, including panels whose visual mesh extends above their collision shape.
 */
public final class PanelAttachmentSurface {
    private static final Map<BlockState, CachedGeometry> CACHE = new IdentityHashMap<>();

    public enum Control {
        PANEL, SIGN, NUMBER;

        static Control fromCore(PanelAttachmentPicker.SurfaceControl control) {
            if (control == null) return PANEL;
            return switch (control) {
                case SIGN -> SIGN;
                case NUMBER -> NUMBER;
                case PANEL -> PANEL;
            };
        }
    }

    public record Screen(Control control, AABB box, Direction normal) {}

    public record Geometry(AABB bounds, List<Screen> screens) {}

    public record PickResult(Control control, BlockHitResult hit, BlockPos owner) {}

    private record CachedGeometry(Geometry mc, PanelAttachmentPicker.SurfaceGeometry core) {}

    private PanelAttachmentSurface() {}

    public static AABB bounds(BlockState state) {
        return geometry(state).mc().bounds();
    }

    public static List<Screen> screens(BlockState state) {
        return geometry(state).mc().screens();
    }

    /** Picks a single panel's exact exterior screen boxes (including visual overhang above the shape). */
    public static PickResult pick(BlockGetter blocks, BlockPos owner, BlockState state, Vec3 from, Vec3 to) {
        CachedGeometry cached = geometry(state);
        List<AABB> shapeBoxes = state.getShape(blocks, owner).toAabbs();
        List<willow.train.hexie.base.spatial.model.AABB> coreBoxes = new ArrayList<>(shapeBoxes.size());
        for (AABB b : shapeBoxes) {
            coreBoxes.add(PanelAttachmentHit.toCoreAabb(b));
        }

        Face facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING))
                : Face.UP;
        List<Cell> occupiedCells = null;
        if (!cached.core().screens().isEmpty() && state.getBlock() instanceof PartStructure part) {
            Set<BlockPos> keys = part.partCells(blocks, owner, state).keySet();
            occupiedCells = new ArrayList<>(keys.size());
            for (BlockPos cellPos : keys) {
                occupiedCells.add(NeoForgeLevelBlockSpace.toCell(cellPos));
            }
        }

        Optional<PanelAttachmentPicker.SurfacePick> picked = PanelAttachmentPicker.pickDisplaySurfaceBoxes(
                NeoForgeLevelBlockSpace.toCell(owner),
                facing,
                PanelDisplayColumn.get(state).core(),
                cached.core(),
                coreBoxes,
                occupiedCells,
                PanelAttachmentHit.toCoreVec(from),
                PanelAttachmentHit.toCoreVec(to));
        if (picked.isEmpty()) return null;

        PanelAttachmentPicker.SurfacePick res = picked.get();
        BlockHitResult hit = new BlockHitResult(
                new Vec3(res.hitPoint().x(), res.hitPoint().y(), res.hitPoint().z()),
                NeoForgeLevelBlockSpace.toDirection(res.hitFace()),
                NeoForgeLevelBlockSpace.toBlockPos(res.targetCell()),
                false);
        return new PickResult(Control.fromCore(res.control()), hit, owner);
    }

    /** Only use the fallback when the custom ray picker hasn't already selected a nearer surface. */
    static PickResult overhang(Player player, BlockPos clicked) {
        if (player == null || NeoForgeRayPickBridge.currentPick(clicked) != null) return null;
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        var frame = SableCompatHooks.logical(player.level(), clicked);
        return pickNearbyOverhang(player.level(), clicked, frame.toStorage(eye), frame.toStorage(end));
    }

    /**
     * Checks whether a ray aimed near {@code clicked} hits an overhanging mounted screen on an
     * adjacent/below panel root (for example, clicking the upper overhanging display lip above a 1-tall panel).
     */
    public static PickResult pickNearbyOverhang(BlockGetter blocks, BlockPos clicked, Vec3 from, Vec3 to) {
        PickResult best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        Set<BlockPos> visitedRoots = new HashSet<>();
        for (int dy = -2; dy <= 0; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos probe = clicked.offset(dx, dy, dz);
                    PartStructures.Root root = PartStructures.resolve(blocks, probe);
                    if (root == null || !visitedRoots.add(root.pos())) continue;
                    BlockState state = root.state();
                    if (geometry(state).mc().screens().isEmpty()) continue;
                    PickResult res = pick(blocks, root.pos(), state, from, to);
                    if (res == null || res.control() == Control.PANEL) continue;
                    double d2 = res.hit().getLocation().distanceToSqr(from);
                    if (d2 < bestDistSq) {
                        bestDistSq = d2;
                        best = res;
                    }
                }
            }
        }
        return best;
    }

    private static synchronized CachedGeometry geometry(BlockState state) {
        return CACHE.computeIfAbsent(state, PanelAttachmentSurface::build);
    }

    private static CachedGeometry build(BlockState state) {
        var shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        AABB original = shape.isEmpty() ? new AABB(BlockPos.ZERO) : shape.bounds();
        willow.train.hexie.base.spatial.model.AABB coreOriginal = PanelAttachmentHit.toCoreAabb(original);
        if (!PassengerDisplayPanel.supports(state.getBlock())
                || !PassengerDisplayInstallation.isRoot(state)
                || !(state.getBlock() instanceof PartStructure part)
                || !state.hasProperty(PanelDisplayMount.PROPERTY)
                || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                || !PanelDisplayColumn.isValid(state)) {
            return new CachedGeometry(
                    new Geometry(original, List.of()),
                    new PanelAttachmentPicker.SurfaceGeometry(coreOriginal, List.of()));
        }
        PanelDisplayMount mount = PanelDisplayMount.get(state);
        if (mount == PanelDisplayMount.NONE) {
            return new CachedGeometry(
                    new Geometry(original, List.of()),
                    new PanelAttachmentPicker.SurfaceGeometry(coreOriginal, List.of()));
        }
        AABB panel = PanelAttachmentHit.bounds(
                EmptyBlockGetter.INSTANCE, new PartStructures.Root(BlockPos.ZERO, state, part));
        if (panel == null) {
            return new CachedGeometry(
                    new Geometry(original, List.of()),
                    new PanelAttachmentPicker.SurfaceGeometry(coreOriginal, List.of()));
        }
        PanelAttachmentPicker.SurfaceGeometry coreGeo = PanelAttachmentPicker.buildDisplaySurface(
                coreOriginal,
                NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING)),
                mount.core(),
                PanelDisplayColumn.get(state).core(),
                PanelAttachmentHit.toCoreAabb(panel));
        List<Screen> screens = new ArrayList<>(coreGeo.screens().size());
        for (PanelAttachmentPicker.ScreenBox sb : coreGeo.screens()) {
            screens.add(new Screen(
                    Control.fromCore(sb.control()),
                    PanelAttachmentHit.toMcAabb(sb.box()),
                    NeoForgeLevelBlockSpace.toDirection(sb.normal())));
        }
        return new CachedGeometry(
                new Geometry(PanelAttachmentHit.toMcAabb(coreGeo.envelope()), List.copyOf(screens)),
                coreGeo);
    }
}
