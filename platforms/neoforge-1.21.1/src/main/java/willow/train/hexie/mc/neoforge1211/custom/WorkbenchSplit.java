package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorTag;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.CouplerSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.custom.workbench.WorkbenchTransform;

/** Apply editor groups one destination at a time. A refused group stays intact at the source. */
final class WorkbenchSplit {
    private static final Cell HOME = new Cell(0, 0, 0);

    private record Target(ModelWorkbenchBlockEntity bench, SceneConfig scene) {
        void save(ServerLevel level) {
            bench.setConfig(scene);
            BlockState state = bench.getBlockState();
            level.sendBlockUpdated(bench.getBlockPos(), state, state, Block.UPDATE_ALL);
        }
    }

    private WorkbenchSplit() {}

    static void apply(ServerLevel level, ModelWorkbenchBlockEntity source, SceneConfig incoming,
                      AnchorOrientation sourceOrientation, Predicate<BlockPos> canEdit) {
        BlockPos origin = source.getBlockPos();
        if (!incoming.hasAnchorTaggedRoots()) {
            if (sourceOrientation != null) orient(level, origin, source.getBlockState(), sourceOrientation);
            new Target(source, incoming).save(level);
            return;
        }

        Map<Cell, List<Node>> groups = new LinkedHashMap<>();
        AnchorOrientation home = sourceOrientation;
        for (Node root : incoming.roots()) {
            Cell offset = offset(root);
            groups.computeIfAbsent(offset, k -> new ArrayList<>()).add(root);
            // An explicit edit of the actual block takes precedence over zero-offset split targets.
            if (sourceOrientation == null && offset.equals(HOME) && tagged(root)) home = root.anchorTag().orientation();
        }

        Set<Cell> reserved = sharedColliders(groups);
        Map<Cell, Target> moved = new LinkedHashMap<>();
        for (var entry : groups.entrySet()) {
            Cell offset = entry.getKey();
            if (offset.equals(HOME) || reserved.contains(offset)) continue;
            BlockPos pos = origin.offset(offset.x(), offset.y(), offset.z());
            if (level.isOutsideBuildHeight(pos) || !canEdit.test(pos)) continue;
            Target target = place(level, origin, pos, offset, entry.getValue());
            if (target != null) moved.put(offset, target);
        }

        // Keep the input order. Translating rejected roots back would clamp out-of-range vertices twice.
        List<Node> remaining = new ArrayList<>();
        for (Node root : incoming.roots()) {
            if (!moved.containsKey(offset(root))) {
                remaining.add(tagged(root) ? root.withAnchorTag(AnchorTag.NONE) : root);
            }
        }
        if (home != null) orient(level, origin, source.getBlockState(), home);
        // Release stale source colliders before new owners attempt to claim those cells.
        new Target(source, new SceneConfig(remaining, incoming.version())).save(level);
        for (Target target : moved.values()) target.save(level);
    }

    private static boolean tagged(Node node) {
        return node.group() && node.anchorTag().enabled();
    }

    private static Cell offset(Node node) {
        if (!tagged(node)) return HOME;
        AnchorTag tag = node.anchorTag();
        return new Cell(tag.offsetX(), tag.offsetY(), tag.offsetZ());
    }

    private static Set<Cell> sharedColliders(Map<Cell, List<Node>> groups) {
        if (groups.size() < 2) return Set.of();
        Set<Cell> reserved = new HashSet<>();
        for (var entry : groups.entrySet()) {
            var group = new SceneConfig(entry.getValue(), SceneConfig.CURRENT_VERSION);
            for (Cell cell : group.spannedExternalCells()) {
                if (groups.containsKey(cell) && !cell.equals(entry.getKey())) reserved.add(cell);
            }
        }
        return reserved;
    }

    private static Target place(ServerLevel level, BlockPos origin, BlockPos pos, Cell offset, List<Node> roots) {
        BlockState state = level.getBlockState(pos);
        Block block = NeoForgeCustomRegistries.MODEL_WORKBENCH.get();
        boolean proxy = state.is(NeoForgeCustomRegistries.MODEL_WORKBENCH_COLLIDER.get());
        List<Node> existing = List.of();
        if (state.is(block)) {
            if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity bench)) return null;
            existing = bench.config().roots();
        } else if (proxy) {
            if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity collider)
                    || !origin.equals(collider.anchorPos())) return null;
        } else if (state.hasBlockEntity() || (!state.isAir() && !state.canBeReplaced())) {
            return null;
        }

        SceneConfig merged = merge(existing, roots, offset);
        if (merged == null) return null;
        BlockState base = state.is(block) ? state : block.defaultBlockState();
        AnchorOrientation orientation = roots.get(0).anchorTag().orientation();
        // Replacing a proxy through normal removal would also destroy the workbench that owns it.
        if (proxy) {
            ModelWorkbenchBlockEntity.runInternalColliderMutation(() -> orient(level, pos, base, orientation));
        } else {
            orient(level, pos, base, orientation);
        }
        return level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity bench ? new Target(bench, merged) : null;
    }

    private static void orient(ServerLevel level, BlockPos pos, BlockState base, AnchorOrientation orientation) {
        BlockState next = ModelWorkbenchBlock.withOrientation(base, orientation);
        if (!next.equals(level.getBlockState(pos))) level.setBlock(pos, next, Block.UPDATE_ALL);
    }

    private static SceneConfig merge(List<Node> existing, List<Node> incoming, Cell offset) {
        if (existing.size() + incoming.size() > SceneConfig.MAX_ROOTS) return null;
        Set<String> ids = new HashSet<>();
        if (!unique(existing, ids) || !unique(incoming, ids)) return null;
        List<Node> merged = new ArrayList<>(existing);
        for (Node root : incoming) {
            if (!fits(root, offset)) return null;
            merged.add(WorkbenchTransform.translateNodeRoot(root, -offset.x(), -offset.y(), -offset.z()));
        }
        return new SceneConfig(merged, SceneConfig.CURRENT_VERSION);
    }

    private static boolean unique(List<Node> nodes, Set<String> ids) {
        for (Node node : nodes) {
            if (!ids.add(node.id()) || !unique(node.children(), ids)) return false;
        }
        return true;
    }

    private static boolean fits(Node root, Cell offset) {
        if (!fits(root.posX(), root.posY(), root.posZ(), offset, Node.MAX_POS)) return false;
        CouplerSpec c = root.couplerSpec();
        if (c != null && (!fits(c.pivotX(), c.pivotY(), c.pivotZ(), offset, CouplerSpec.MAX_COORD)
                || !fits(c.contactX(), c.contactY(), c.contactZ(), offset, CouplerSpec.MAX_COORD))) return false;
        return boxesFit(root, offset);
    }

    private static boolean fits(float x, float y, float z, Cell offset, float limit) {
        return Math.abs(x - offset.x()) <= limit && Math.abs(y - offset.y()) <= limit && Math.abs(z - offset.z()) <= limit;
    }

    private static boolean boxesFit(Node node, Cell offset) {
        for (CollisionBox b : node.collisionBoxes()) {
            if (b.minX() - offset.x() < CollisionBox.MIN_COORD || b.maxX() - offset.x() > CollisionBox.MAX_COORD
                    || b.minY() - offset.y() < CollisionBox.MIN_COORD || b.maxY() - offset.y() > CollisionBox.MAX_COORD
                    || b.minZ() - offset.z() < CollisionBox.MIN_COORD || b.maxZ() - offset.z() > CollisionBox.MAX_COORD) {
                return false;
            }
        }
        for (Node child : node.children()) if (!boxesFit(child, offset)) return false;
        return true;
    }
}
