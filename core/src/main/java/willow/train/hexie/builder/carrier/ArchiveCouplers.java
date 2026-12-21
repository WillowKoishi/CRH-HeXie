package willow.train.hexie.builder.carrier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive.CouplerSnapshot;
import willow.train.hexie.builder.bench.BlockStateRotator;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;

/** Restore endpoint slots in archive order. Only incomplete snapshots need the current block definitions. */
final class ArchiveCouplers {
    // Workbench models use floats, while .crh coordinates may be stored as doubles.
    private static final double TOLERANCE = 1e-6;
    private final CouplerCatalog catalog = CouplerCatalog.instance();
    private final CouplerRegistry registry;
    private final boolean pickedUp;
    private final Map<Cell, List<CouplingEndpoint>> available = new HashMap<>();
    private final Map<Cell, List<CouplerSnapshot>> exact = new HashMap<>();

    private ArchiveCouplers(CouplerRegistry registry, boolean pickedUp) {
        this.registry = registry;
        this.pickedUp = pickedUp;
    }

    static List<CouplingEndpoint> restore(List<CouplerSnapshot> snapshots, CarriageBlockSpace space,
                                           CouplerRegistry registry, boolean pickedUp) {
        return new ArchiveCouplers(registry, pickedUp).restoreSlots(snapshots, space);
    }

    private List<CouplingEndpoint> restoreSlots(List<CouplerSnapshot> snapshots, CarriageBlockSpace space) {
        List<CouplingEndpoint> endpoints = new ArrayList<>(snapshots.size());
        Set<Cell> captured = new HashSet<>();
        if (snapshots.stream().anyMatch(s -> s.start() == null)) {
            for (CouplerSnapshot s : snapshots) {
                if (s.start() != null) exact.computeIfAbsent(cell(s.pivotLocal()), k -> new ArrayList<>()).add(s);
            }
        }
        for (CouplerSnapshot s : snapshots) {
            Cell cell = cell(s.pivotLocal());
            boolean first = captured.add(cell);
            if (s.start() != null) {
                endpoints.add(saved(s, s.start(), s.complete(), s.profileId(), s.adapter()));
                continue;
            }
            BlockStateData state = space.getBlock(cell);
            var scene = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (scene != null && scene.hasCouplerRoots()) {
                // Old blueprints could describe a whole workbench with one placeholder.
                if (!pickedUp && !exact.containsKey(cell)) {
                    if (first) appendWorkbench(endpoints, scene, s.pivotLocal(), state);
                    continue;
                }
                CouplingEndpoint head = workbenchHead(cell, scene, state, s);
                if (head != null) {
                    endpoints.add(head);
                    continue;
                }
            }
            endpoints.add(legacy(s, state));
        }
        if (!pickedUp || snapshots.isEmpty()) appendUnrecorded(space, captured, endpoints);
        return endpoints;
    }

    private static CouplingEndpoint saved(CouplerSnapshot s, Point3 start, Point3 complete,
                                           String model, CouplerAdapter adapter) {
        return new CouplingEndpoint(UUID.randomUUID(), s.pivotLocal(), s.facing(),
                new CouplingEndpoint.Axis(s.axisX(), s.axisZ()), start, complete,
                s.couplingKind(), s.reachMeters(), model, adapter, s.visual());
    }

    private CouplingEndpoint workbenchHead(Cell cell, ModelWorkbenchCellData scene, BlockStateData state,
                                            CouplerSnapshot snapshot) {
        var candidates = available.computeIfAbsent(cell, key -> {
            var heads = new ArrayList<CouplingEndpoint>();
            appendWorkbench(heads, scene, snapshot.pivotLocal(), state);
            // Reserve exact contacts first, even if their slots occur later in the file.
            for (var full : exact.getOrDefault(key, List.of())) take(heads, full);
            return heads;
        });
        CouplingEndpoint head = take(candidates, snapshot);
        if (head == null || !pickedUp) return head;
        return saved(snapshot, head.start(), head.complete(), head.model(), head.adapter());
    }

    private static CouplingEndpoint take(List<CouplingEndpoint> candidates, CouplerSnapshot s) {
        String model = CouplerAdapter.canonicalizeModel(s.profileId());
        int match = -1;
        for (int i = 0; i < candidates.size(); i++) {
            CouplingEndpoint head = candidates.get(i);
            if (head.facing() != s.facing() || !head.model().equals(model)
                    || Math.abs(head.axis().x() - s.axisX()) > TOLERANCE
                    || Math.abs(head.axis().z() - s.axisZ()) > TOLERANCE) continue;
            if (s.complete() != null && s.complete().minus(head.complete()).lengthSquared() > TOLERANCE * TOLERANCE)
                continue;
            if (Math.abs(head.maxExtension() - s.reachMeters()) < TOLERANCE) return candidates.remove(i);
            if (match < 0) match = i;
        }
        return match < 0 ? null : candidates.remove(match);
    }

    private CouplingEndpoint legacy(CouplerSnapshot s, BlockStateData state) {
        var custom = catalog.resolveExternal(state).orElse(null);
        if (custom != null && !pickedUp) return catalogEndpoint(custom, s.pivotLocal(), state);
        String profile = CouplerAdapter.canonicalizeModel(s.profileId());
        CouplerType type = custom != null && CouplerAdapter.canonicalizeModel(custom.type().model()).equals(profile)
                ? custom.type() : resolveCouplerType(state, s.profileId(), profile);
        double reach = s.reachMeters() > 0 ? s.reachMeters() : CouplingEndpoint.DEFAULT_MAX_EXTENSION;
        Point3 start = type != null ? type.start() : new Point3(0, 0.5, -Math.max(0.1, reach * 0.4));
        Point3 complete = type != null ? type.complete() : new Point3(0, 0.5, -reach);
        String model = type == null || (pickedUp && !profile.isBlank()) ? profile : CouplerAdapter.canonicalizeModel(type.model());
        if (model.isBlank()) model = CouplingEndpoint.DEFAULT_MODEL;
        CouplerAdapter adapter = catalog.resolveMountedAdapter(state, model, registry);
        // A picked-up consist stored all mechanical properties except the missing start and contact.
        if (pickedUp) return saved(s, start, complete, model, adapter);

        boolean useAxis = type != null && Math.abs(s.axisX()) <= 1e-6 && Math.abs(s.axisZ()) <= 1e-6;
        CouplingEndpoint.Axis axis = useAxis ? type.axis() : new CouplingEndpoint.Axis(s.axisX(), s.axisZ());
        if (type != null && Math.abs(reach - CouplingEndpoint.DEFAULT_MAX_EXTENSION) <= 1e-6) reach = type.maxExtension();
        return new CouplingEndpoint(UUID.randomUUID(), s.pivotLocal(), s.facing(), axis, start, complete,
                type == null ? s.couplingKind() : type.kind(), reach, model, adapter);
    }

    private void appendUnrecorded(CarriageBlockSpace space, Set<Cell> captured, List<CouplingEndpoint> endpoints) {
        for (var entry : space.cells().entrySet()) {
            Cell cell = entry.getKey();
            if (captured.contains(cell)) continue;
            BlockStateData state = entry.getValue();
            var scene = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (scene != null && scene.hasCouplerRoots()) {
                appendWorkbench(endpoints, scene, center(cell), state);
            } else if (!catalog.isEmpty()) {
                var custom = catalog.resolveExternal(state).orElse(null);
                if (custom != null) endpoints.add(catalogEndpoint(custom, center(cell), state));
            }
        }
    }

    private static Point3 center(Cell cell) {
        return new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }

    static Cell cell(Point3 point) {
        return new Cell(
                (int) Math.floor(point.x()),
                (int) Math.floor(point.y()),
                (int) Math.floor(point.z()));
    }

    private void appendWorkbench(List<CouplingEndpoint> out, ModelWorkbenchCellData scene, Point3 center,
                                 BlockStateData state) {
        for (var root : scene.couplerRoots()) {
            if (!root.visible()) continue;
            var spec = root.couplerSpec() == null ? ModelWorkbenchCellData.CouplerSpec.DEFAULT : root.couplerSpec();
            var face = spec.effectiveFacing();
            int turns = BlockStateRotator.cwStepsToNorth(face);
            Point3 pivot = BlockStateRotator.rotatePoint(
                    new Point3(spec.pivotX(), spec.pivotY() - 0.5, spec.pivotZ()), turns);
            Point3 contact = BlockStateRotator.rotatePoint(
                    new Point3(spec.contactX(), spec.contactY() - 0.5, spec.contactZ()), turns);
            String model = CouplerAdapter.canonicalizeModel(spec.couplerModelId());
            if (model.isBlank()) model = ModelWorkbenchCellData.CouplerSpec.DEFAULT_MODEL_ID;
            out.add(new CouplingEndpoint(UUID.randomUUID(), center, BlockStateRotator.toCouplingFacing(face),
                    new CouplingEndpoint.Axis(pivot.x(), pivot.z()), contact, contact,
                    CouplingKind.RIGID, spec.maxExtension(), model, catalog.resolveMountedAdapter(state, model, registry)));
        }
    }

    private CouplingEndpoint catalogEndpoint(CouplerCatalog.ResolvedDefinition def, Point3 center, BlockStateData state) {
        var type = def.type();
        return new CouplingEndpoint(UUID.randomUUID(), center, BlockStateRotator.toCouplingFacing(def.direction()),
                type.axis(), type.start(), type.complete(), type.kind(), type.maxExtension(), type.model(),
                catalog.resolveMountedAdapter(state, type.model(), registry));
    }

    private CouplerType resolveCouplerType(BlockStateData state, String profileId, String canonicalProfile) {
        if (registry == null) return null;
        // Several couplers share a model. Prefer a matching registration on the actual block.
        CouplerType blockType = state.isAir() ? null : registry.findType(state.blockId()).orElse(null);
        if (blockType != null && (canonicalProfile.isEmpty()
                || canonicalProfile.equals(CouplerAdapter.canonicalizeModel(blockType.model()))
                || profileId.equals(blockType.id().toString())
                || profileId.equals(blockType.id().path()))) return blockType;

        if (profileId.isBlank()) return null;
        try {
            Optional<CouplerType> direct = registry.findType(BlockId.parse(profileId));
            if (direct.isPresent()) {
                return direct.get();
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through to model-name match
        }
        for (CouplerType t : registry.allTypes()) {
            if (canonicalProfile.equals(CouplerAdapter.canonicalizeModel(t.model()))
                    || profileId.equals(t.model())
                    || profileId.equals(t.id().path())) {
                return t;
            }
        }
        return null;
    }
}
