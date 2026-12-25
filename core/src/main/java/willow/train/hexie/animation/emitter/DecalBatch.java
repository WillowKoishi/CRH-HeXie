package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.sticker.DecalDoor;
import willow.train.hexie.custom.sticker.DecalMeshes;
import willow.train.hexie.custom.sticker.DecalWindows;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;

/** One rigid mesh per chunk or carriage, plus one child per independently animated surface.
 * The renderer evaluates the existing parents. Even an interpolated door needs no new vertices. */
public final class DecalBatch {
    public static final String WINDOW_PART = "@window/";

    /** Keep placement order on the mesh material only. Texture uploads remain keyed by hash. */
    public static String layeredMaterial(String texture, long layer) {
        return texture + "@" + layer;
    }

    @FunctionalInterface
    public interface WindowPose {
        RenderPose resolve(Cell cell, BlockStateData state, String key);
    }

    @FunctionalInterface
    public interface Frames {
        void visit(Cell cell, CarriageDynamicVisualEmitter.PartVisitor sink);
    }

    public static String partKey(String channel, int slot) {
        return channel + "/" + slot;
    }

    public static ActionGroupFrame find(Frames source, Cell cell, String key) {
        ActionGroupFrame[] found = new ActionGroupFrame[1];
        source.visit(cell, (channel, slot, frame) -> {
            if (key.equals(partKey(channel, slot))) found[0] = frame;
        });
        return found[0];
    }

    private record Part(Cell cell, String name) {}
    private static final Part BODY = new Part(null, "");
    public record Draw(ActionGroupFrame frame, ProceduralMeshSpec mesh) {}
    public record Motion(RenderPose previous, RenderPose current) {}

    private final List<StickerEntry> entries;
    private final Set<String> hashes;
    private List<Draw> draws = List.of();
    private Cell uncutOrigin;
    private boolean pending = true;
    private long parent = Long.MIN_VALUE;
    private long generation = Long.MIN_VALUE;
    private final Set<Part> unresolved = new LinkedHashSet<>();
    private final Map<Part, BlockStateData> stateParts = new LinkedHashMap<>();
    private final Map<Part, Motion> motions = new LinkedHashMap<>();

    public DecalBatch(List<StickerEntry> entries) {
        this.entries = List.copyOf(entries);
        var images = new LinkedHashSet<String>();
        for (var e : entries) {
            images.add(e.decal().imageHash());
            String key = e.fragment().partKey();
            if (DecalDoor.HINGE.equals(key) || key.startsWith(WINDOW_PART)) {
                stateParts.put(new Part(e.anchorCell(), key), null);
            }
        }
        hashes = Set.copyOf(images);
    }

    public List<StickerEntry> entries() { return entries; }
    public Set<String> hashes() { return hashes; }
    public List<Draw> draws() { return draws; }
    public boolean pending() { return pending || !unresolved.isEmpty(); }

    /** Baked doors and window sashes switch models without emitting animated parent frames. */
    public boolean updateStateParts(Function<Cell, BlockStateData> blocks, WindowPose windows) {
        if (stateParts.isEmpty()) return false;
        boolean changed = false;
        for (var entry : stateParts.entrySet()) {
            Part part = entry.getKey();
            var state = blocks.apply(part.cell);
            if (java.util.Objects.equals(entry.getValue(), state)) continue;
            entry.setValue(state);
            var pose = DecalDoor.HINGE.equals(part.name) ? DecalDoor.pose(part.cell, state)
                    : windows.resolve(part.cell, state, part.name);
            if (pose == null) motions.remove(part);
            else motions.put(part, new Motion(pose, pose));
            changed = true;
        }
        return changed;
    }

    public boolean needsBuild(long body, long assetGeneration, Frames frames) {
        if (parent != body || pending && generation != assetGeneration) return true;
        if (!unresolved.isEmpty()) for (var part : unresolved) {
            if (find(frames, part.cell, part.name) != null) return true;
        }
        return false;
    }

    public void build(String source, long body, Cell origin, Frames frames, long assetGeneration,
                      Predicate<String> hasTexture, DecalWindows windows) {
        build(source, body, origin, frames, assetGeneration, hasTexture, windows, Map.of());
    }

    public void build(String source, long body, Cell origin, Frames frames, long assetGeneration,
                      Predicate<String> hasTexture, DecalWindows windows, Map<Cell, Motion> movingBlocks) {
        parent = body;
        generation = assetGeneration;
        pending = false;
        unresolved.clear();
        var materials = new LinkedHashMap<String, String>();
        for (String hash : hashes) {
            if (hasTexture.test(hash)) materials.put(hash, "decal:" + hash);
            else pending = true;
        }
        // Entries and material IDs are immutable. A sash or hinge then changes only the pose.
        // Window cuts depend on that pose and pistons can change the grouping itself.
        boolean uncut = !stateParts.isEmpty() && windows.isEmpty() && movingBlocks.isEmpty() && !pending;
        boolean reuse = uncut && origin.equals(uncutOrigin);
        Map<Part, List<StickerEntry>> parts = new LinkedHashMap<>();
        for (var entry : entries) {
            if (!materials.containsKey(entry.decal().imageHash())) continue;
            var fragment = entry.fragment();
            Part part = fragment.moving() || !movingBlocks.isEmpty() && movingBlocks.containsKey(entry.anchorCell())
                    ? new Part(entry.anchorCell(), fragment.partKey()) : BODY;
            parts.computeIfAbsent(part, key -> new ArrayList<>()).add(entry);
        }
        List<Draw> result = new ArrayList<>(parts.size());
        for (var pair : parts.entrySet()) {
            Part part = pair.getKey();
            long attach = body;
            RenderPose pose = RenderPose.IDENTITY;
            Mat4 partToSpace = null;
            Motion motion = part != BODY && part.name.isEmpty() ? movingBlocks.get(part.cell) : null;
            if (part != BODY && stateParts.containsKey(part)) {
                motion = motions.get(part);
                if (motion == null) continue;
            }
            if (motion != null) {
                pose = motion.current;
                partToSpace = pose.toMat4();
            } else if (part != BODY) {
                var frame = find(frames, part.cell, part.name);
                if (frame == null) {
                    unresolved.add(part);
                    continue;
                }
                attach = frame.groupId();
                partToSpace = frame.currentPose().toMat4();
            } else {
                pose = RenderPose.translated(origin.x(), origin.y(), origin.z());
            }
            long group = ActionGroupId.forWorldGroup("decal/" + source + "/" + part);
            String geometry = "hexie:projected/" + Long.toUnsignedString(group, 16);
            var previous = reuse && result.size() < draws.size() ? draws.get(result.size()) : null;
            var mesh = previous != null && previous.frame().groupId() == group ? previous.mesh()
                    : buildMesh(geometry, pair.getValue(), part == BODY ? origin : null, partToSpace, materials, windows);
            if (mesh.isEmpty()) continue;
            var frame = new ActionGroupFrame(group, attach,
                    motion != null ? ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART
                            : attach == ActionGroupFrame.ROOT_PARENT ? ActionGroupFrame.GroupKind.STATIC_WORLD
                            : ActionGroupFrame.GroupKind.ATTACHMENT,
                    mesh.revision(), pose, motion == null ? Optional.empty() : Optional.of(motion.previous),
                    List.of(ModelPartRef.of(geometry, "translucent")),
                    InstanceParams.DEFAULT);
            result.add(new Draw(frame, mesh));
        }
        draws = List.copyOf(result);
        uncutOrigin = uncut ? origin : null;
    }

    private static ProceduralMeshSpec buildMesh(String geometry, List<StickerEntry> entries, Cell bodyOrigin,
                                                Mat4 partToSpace, Map<String, String> materials, DecalWindows windows) {
        var triangles = new ArrayList<ProceduralMeshSpec.Tri>();
        long revision = 1;
        entries.sort(Comparator.comparingLong(e -> e.fragment().drawLayer()));
        long lastLayer = Long.MIN_VALUE;
        String lastTexture = null, material = null;
        for (var entry : entries) {
            long layer = entry.fragment().drawLayer();
            String texture = materials.get(entry.decal().imageHash());
            if (layer != lastLayer || texture != lastTexture) {
                material = layeredMaterial(texture, layer);
                lastLayer = layer;
                lastTexture = texture;
            }
            var c = entry.anchorCell();
            Mat4 transform = bodyOrigin == null ? Mat4.IDENTITY
                    : Mat4.translation(c.x() - bodyOrigin.x(), c.y() - bodyOrigin.y(), c.z() - bodyOrigin.z());
            var placement = partToSpace != null ? partToSpace : Mat4.translation(c.x(), c.y(), c.z());
            for (var visible : windows.visible(entry.fragment().mesh(), placement)) {
                DecalMeshes.append(triangles, visible, transform, material);
                revision = revision * 0x9E3779B97F4A7C15L + entry.hashCode() * 31L + visible.hashCode();
            }
        }
        return ProceduralMeshSpec.temporary(geometry, revision, triangles);
    }
}
