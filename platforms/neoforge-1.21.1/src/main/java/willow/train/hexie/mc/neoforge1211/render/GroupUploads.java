package willow.train.hexie.mc.neoforge1211.render;

import static willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer.toPose;
import static willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer.toStyle;
import static willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer.toVec;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.OpeningRequest;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer.InstancedCarriageBodyPartsProvider;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.ActionGroupFrame.GroupKind;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.RenderPose;

/** Render-thread ownership of uploaded groups, their optional cut shells and shared model references. */
final class GroupUploads {
    static long cutId(long body) {
        return body ^ 0x517CC1B727220A95L;
    }
    private static final int MAX_DEFORMED_MODELS = 256;
    private static final ModelRef EMPTY_MODEL = new ModelRef("", "", Pose.IDENTITY);
    private static final Cell ORIGIN = new Cell(0, 0, 0);

    private final NeoForgeModelMeshCompiler compiler;
    private final LongSupplier revision;
    private final LongFunction<UUID> carriageId;
    private final Long2ObjectOpenHashMap<Entry> active = new Long2ObjectOpenHashMap<>(256);
    private final Object2IntOpenHashMap<String> bodyOwners = new Object2IntOpenHashMap<>();
    private record DeformedModel(String source, CompiledMesh mesh) {}
    private final LinkedHashMap<String, DeformedModel> deformed = new LinkedHashMap<>(64, 0.75f, true);
    private long deformGeneration = Long.MIN_VALUE;

    GroupUploads(NeoForgeModelMeshCompiler compiler, LongSupplier revision, LongFunction<UUID> carriageId) {
        this.compiler = compiler;
        this.revision = revision;
        this.carriageId = carriageId;
    }

    private sealed interface Entry permits Group, Cut {}

    // A new set of rigid attachments need not recut an otherwise identical metal shell.
    private record Cut(long id, String key, CompiledMesh host) implements Entry {}

    static final class Group implements Entry {
        private ActionGroupFrame source;
        private long generation;
        private List<OpeningCutoutSubmission> openings = List.of();
        private RenderPose baked;
        private int deformVertices;
        private long deformRevision;
        private InstancedCarriageBodyPartsProvider provider;
        private BlockPos anchor;
        private String bodyKey;
        private Cut cut;
        private RenderPose current;
        private RenderPose previous;
        private GroupPose pose;
        private GroupPose childPose;
        private boolean pending;
        private int triangles;

        private boolean matches(ActionGroupFrame group, long models, List<OpeningCutoutSubmission> cuts,
                                RenderPose fixed, DeformedMeshSubmission deform, InstancedCarriageBodyPartsProvider body) {
            return source != null && generation == models && provider == body
                    && source.kind() == group.kind() && source.parentGroupId() == group.parentGroupId()
                    && source.structureRevision() == group.structureRevision()
                    && Objects.equals(baked, fixed)
                    && deformVertices == (deform == null ? -1 : deform.vertices().size())
                    && (deform == null || deformRevision == deform.poseRevision())
                    && (source.parts() == group.parts() || source.parts().equals(group.parts()))
                    && openings.equals(cuts);
        }

        int triangles() {
            return triangles;
        }

        boolean append(SourcePoseCache poses, ActionGroupFrame group, LongSet claimed, boolean basic) {
            long id = group.groupId();
            long parent = group.isRoot() ? GroupPose.ROOT : group.parentGroupId();
            InstanceStyle style = toStyle(id, group.groupParams());
            boolean interior = basic && group.kind() != GroupKind.STATIC_WORLD;
            var next = baked == null ? group.currentPose() : RenderPose.IDENTITY;
            var prev = group.previousMotionPose().orElse(null);
            if (pose == null || pose.attachParentId() != parent || !next.equals(current)
                    || !Objects.equals(prev, previous) || !pose.style().equals(style)) {
                Pose currPose = baked != null ? Pose.IDENTITY
                        : next.equals(current) ? pose.evaluatedOrCurr() : toPose(next);
                Optional<Pose> start = prev == null ? Optional.empty()
                        : Optional.of(prev.equals(current) ? pose.evaluatedOrCurr() : toPose(prev));
                pose = new GroupPose(id, parent, currPose, start, style);
                current = next;
                previous = prev;
            }
            poses.add(pose, baked != null, interior);
            if (cut != null) {
                if (!claimed.add(cut.id)) return false;
                if (childPose == null || !childPose.style().equals(style)) {
                    childPose = new GroupPose(cut.id, id, Pose.IDENTITY, Optional.empty(), style);
                }
                poses.add(childPose, true, interior);
            }
            return !pending;
        }
    }

    LongSet ids() {
        return active.keySet();
    }

    void remove(HexieRenderEngine engine, long id) {
        if (active.remove(id) instanceof Group group) {
            releaseBody(engine, id, group);
            dropCut(engine, group);
        }
        if (engine != null) engine.removeGroup(id);
    }

    private void releaseBody(HexieRenderEngine engine, long id, Group group) {
        if (group.bodyKey == null) return;
        compiler.evictCarriageSpecialCache(id);
        releaseModel(engine, group.bodyKey);
        group.bodyKey = null;
    }

    private void releaseModel(HexieRenderEngine engine, String key) {
        if (bodyOwners.addTo(key, -1) == 1) {
            bodyOwners.removeInt(key);
            if (engine != null) engine.unregisterModel(key);
        }
    }

    private void dropCut(HexieRenderEngine engine, Group group) {
        if (group.cut == null) return;
        long id = group.cut.id;
        if (active.get(id) == group.cut) {
            active.remove(id);
            if (engine != null) engine.removeGroup(id);
        }
        group.cut = null;
        group.childPose = null;
    }

    /** Replacing a model does not necessarily change the group or its structure revision. */
    LongSet invalidateParts(HexieRenderEngine engine) {
        Set<String> changed = compiler.takeReplacedParts(engine::unregisterModel);
        if (changed.isEmpty()) return LongSet.of();
        deformed.entrySet().removeIf(entry -> {
            if (!changed.contains(entry.getValue().source)) return false;
            engine.unregisterModel(entry.getKey());
            return true;
        });
        var affected = new LongOpenHashSet();
        for (var entry : active.values()) {
            if (!(entry instanceof Group group) || group.source == null) continue;
            var parts = group.source.parts();
            for (int i = 0; i < parts.size(); i++) {
                if (!changed.contains(parts.get(i).geometryId())) continue;
                affected.add(group.source.groupId());
                group.source = null;
                break;
            }
        }
        return affected;
    }

    LongSet evictAbsent(HexieRenderEngine engine, LongSet live) {
        LongSet evicted = new LongOpenHashSet(8);
        var it = active.long2ObjectEntrySet().fastIterator();
        while (it.hasNext()) {
            var entry = it.next();
            long id = entry.getLongKey();
            if (live.contains(id)) continue;
            if (entry.getValue() instanceof Group group) releaseBody(engine, id, group);
            it.remove();
            engine.removeGroup(id);
            evicted.add(id);
        }
        return evicted;
    }

    void clear(HexieRenderEngine engine, boolean keepAnchors) {
        if (engine != null) {
            active.keySet().forEach((long id) -> engine.removeGroup(id));
            bodyOwners.keySet().forEach(engine::unregisterModel);
        }
        bodyOwners.clear();
        if (keepAnchors) {
            // A resource reload must not move a travelling carriage's biome tint sampling point.
            var it = active.long2ObjectEntrySet().fastIterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (entry.getValue() instanceof Group old && old.anchor != null) {
                    var fresh = new Group();
                    fresh.anchor = old.anchor;
                    entry.setValue(fresh);
                } else it.remove();
            }
        } else active.clear();
        clearDeforms(engine);
        compiler.clearPanelParts(engine == null ? key -> {} : engine::unregisterModel);
        compiler.clearCarriageBatches();
        compiler.prepareBlockShadows(false);
    }

    Group ensure(HexieRenderEngine engine, HexieRenderEngine.StructureBatch batch, ActionGroupFrame frame,
                 List<OpeningCutoutSubmission> openings, DeformedMeshSubmission deform, boolean fixed,
                 InstancedCarriageBodyPartsProvider provider) {
        long id = frame.groupId();
        var group = active.get(id) instanceof Group existing ? existing : new Group();
        if (frame.kind() != GroupKind.CARRIAGE_BODY) provider = null;
        RenderPose baked = fixed ? frame.currentPose() : null;
        long models = compiler.modelGeneration();
        boolean same = group.matches(frame, models, openings, baked, deform, provider)
                && (group.cut == null || active.get(group.cut.id) == group.cut);
        if (same && !group.pending) return group;

        var upload = new Upload(engine, batch, group, frame);
        var body = provider == null ? null : upload.resolve(provider, openings);
        // The network can deliver the body after its pose. Keep the fallback stable while waiting.
        if (same && body == null) return group;
        group.pending = provider != null && body == null;
        if (provider == null) group.anchor = null;
        group.provider = provider;
        group.generation = models;
        group.source = frame;
        group.baked = baked;
        group.deformVertices = deform == null ? -1 : deform.vertices().size();
        group.deformRevision = deform == null ? 0L : deform.poseRevision();
        upload.publish(body, openings, deform);
        active.put(id, group);
        return group;
    }

    /** One geometry change. Shared instances, body panels and ordinary parts use the same ordered model list. */
    private final class Upload implements NeoForgeModelMeshCompiler.BodyInstanceSink {
        private final HexieRenderEngine engine;
        private final HexieRenderEngine.StructureBatch batch;
        private final Group group;
        private final ActionGroupFrame frame;
        private final long id;
        private final List<ModelRef> models;
        private int triangles;

        Upload(HexieRenderEngine engine, HexieRenderEngine.StructureBatch batch, Group group, ActionGroupFrame frame) {
            this.engine = engine;
            this.batch = batch;
            this.group = group;
            this.frame = frame;
            this.id = frame.groupId();
            this.models = new ArrayList<>(frame.parts().size());
        }

        @Override public void add(ModelRef ref, CompiledMesh mesh) {
            engine.registerCompiledModel(ref.geometryId(), mesh);
            models.add(ref);
            triangles += mesh.triangles().size();
        }

        NeoForgeModelMeshCompiler.CompiledCarriageBody resolve(InstancedCarriageBodyPartsProvider provider,
                                                             List<OpeningCutoutSubmission> openings) {
            if (group.anchor == null) {
                var tr = frame.currentPose().translation();
                group.anchor = BlockPos.containing(tr.x(), tr.y(), tr.z());
            }
            return provider.resolve(id, frame.structureRevision(), group.anchor, openings.isEmpty() ? this : null, openings);
        }

        void publish(NeoForgeModelMeshCompiler.CompiledCarriageBody body, List<OpeningCutoutSubmission> openings,
                     DeformedMeshSubmission deform) {
            long next = revision.getAsLong();
            if (body == null || body.bodyModelKey() == null || body.bodyMesh() == null || body.bodyMesh().isEmpty()) {
                releaseBody(engine, id, group);
                dropCut(engine, group);
            } else {
                shell(body.bodyModelKey(), body.bodyMesh(), openings);
            }
            parts(body == null ? deform : null);
            // The frame's opening lists are pooled. Keep an immutable snapshot beyond this collection.
            group.openings = List.copyOf(openings);
            var cuts = group.cut == null ? requests(next, models, openings) : List.<OpeningRequest>of();
            boolean world = frame.kind() == GroupKind.STATIC_WORLD && frame.isRoot();
            batch.submit(new StructureRevision(id, next, host(frame), models, cuts, world));
            group.triangles = triangles;
        }

        private void shell(String key, CompiledMesh mesh, List<OpeningCutoutSubmission> openings) {
            if (!key.equals(group.bodyKey)) {
                if (group.bodyKey != null) releaseModel(engine, group.bodyKey);
                bodyOwners.addTo(key, 1);
                group.bodyKey = key;
            }
            engine.registerCompiledModel(key, mesh);
            triangles += mesh.triangles().size();
            if (openings.isEmpty()) {
                dropCut(engine, group);
                models.add(new ModelRef(key, "solid", Pose.IDENTITY));
                return;
            }
            var cut = group.cut;
            if (cut != null && active.get(cut.id) == cut && cut.host == mesh && cut.key.equals(key)
                    && group.openings.equals(openings)) return;
            long child = cutId(id);
            long next = revision.getAsLong();
            var target = List.of(new ModelRef(key, "solid", Pose.IDENTITY));
            var host = new SurfaceHostId.Carriage(carriageId.apply(id), ORIGIN);
            batch.submit(new StructureRevision(child, next, host, target, requests(next, target, openings)));
            group.cut = new Cut(child, key, mesh);
            active.put(child, group.cut);
        }

        private void parts(DeformedMeshSubmission deform) {
            var parts = frame.parts();
            for (int i = 0; i < parts.size(); i++) {
                var part = parts.get(i);
                var mesh = compiler.resolvePartMesh(part.geometryId(), part.materialId());
                if (mesh.isEmpty()) continue;
                String key = compiler.resolvedCacheKey(part.geometryId(), part.materialId());
                if (i == 0 && deform != null && mesh.triangles().size() == deform.triangleCount()) {
                    key = deform.poseRevision() == 1L ? "hexie:deformed_rest:" + key
                            : "hexie:deform_q:" + key + ":" + Long.toHexString(deform.poseRevision());
                    mesh = deformedModel(engine, part.geometryId(), key, mesh, deform);
                }
                var local = group.baked == null ? part.localPose() : group.baked.compose(part.localPose());
                add(new ModelRef(key, part.materialId(), toPose(local), toStyle(part.params())), mesh);
            }
        }
    }

    private SurfaceHostId host(ActionGroupFrame group) {
        var tr = group.currentPose().translation();
        if (group.kind() == GroupKind.STATIC_WORLD) {
            Minecraft mc = Minecraft.getInstance();
            String dim = mc != null && mc.level != null
                    ? mc.level.dimension().location().toString() : "minecraft:overworld";
            return new SurfaceHostId.World(dim, new Cell(
                    (int) Math.floor(tr.x()) >> 4, (int) Math.floor(tr.y()) >> 4, (int) Math.floor(tr.z()) >> 4));
        }
        long root = group.isRoot() ? group.groupId() : group.parentGroupId();
        Cell local = group.isRoot() ? ORIGIN : Cell.containing(toVec(tr));
        return new SurfaceHostId.Carriage(carriageId.apply(root), local);
    }

    private static List<OpeningRequest> requests(long revision, List<ModelRef> models, List<OpeningCutoutSubmission> openings) {
        if (openings.isEmpty()) return List.of();
        var target = models.isEmpty() ? EMPTY_MODEL : models.getFirst();
        var requests = new ArrayList<OpeningRequest>(openings.size());
        for (var op : openings) {
            requests.add(new OpeningRequest(target, toPose(op.placement()), toVec(op.inwardNormal()),
                    new StructureRevision.AnchorHit(revision, op.openingId(), 0.5, 0.5),
                    StructureRevision.CutMode.ANCHORED_LAYER, Optional.of(op.formattedCutMask()),
                    EMPTY_MODEL, op.parameters()));
        }
        return requests;
    }

    private void clearDeforms(HexieRenderEngine engine) {
        if (engine != null) deformed.keySet().forEach(engine::unregisterModel);
        deformed.clear();
    }

    private CompiledMesh deformedModel(HexieRenderEngine engine, String source, String key,
                                       CompiledMesh base, DeformedMeshSubmission dm) {
        long models = compiler.modelGeneration();
        if (deformGeneration != models) {
            clearDeforms(engine);
            deformGeneration = models;
        }
        var cached = deformed.get(key);
        if (cached != null) return cached.mesh;
        if (deformed.size() >= MAX_DEFORMED_MODELS) engine.unregisterModel(deformed.pollFirstEntry().getKey());
        CompiledMesh mesh = base.deform((index, vertex) -> new CompiledMesh.Vertex(toVec(dm.vertices().get(index)),
                dm.normals().isEmpty() ? vertex.normal() : toVec(dm.normals().get(index)), vertex.u(), vertex.v()));
        if (dm.poseRevision() != 1L) mesh = mesh.withoutDiskCache();
        deformed.put(key, new DeformedModel(source, mesh));
        return mesh;
    }
}
