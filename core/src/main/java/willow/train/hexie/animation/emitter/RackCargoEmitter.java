package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/** The rigid bundle owns only the anchors. Read inventory from the live cell snapshot. */
final class RackCargoEmitter {
    private final List<Cell> racks;
    private Map<Cell, BlockStateData> snapshot;
    private long itemGeneration;
    private List<ModelPartRef> instances = List.of();
    private List<ProceduralMeshSpec> meshes = List.of();

    RackCargoEmitter(List<Cell> racks) {
        this.racks = List.copyOf(racks);
    }

    List<ModelPartRef> carriage(Map<Cell, BlockStateData> live, AssetAvailability assets, RenderSubmission.Builder out) {
        // CarriageBody replaces its immutable live view on a patch. Motion alone never changes it.
        long generation = assets.itemModelGeneration();
        if (snapshot != live || itemGeneration != generation) {
            var parts = new ArrayList<ModelPartRef>();
            var unique = new LinkedHashMap<String, ProceduralMeshSpec>();
            collect(live, assets, parts, unique);
            instances = List.copyOf(parts);
            meshes = List.copyOf(unique.values());
            snapshot = live;
            itemGeneration = generation;
        }
        for (var mesh : meshes) submit(mesh, out);
        return instances;
    }

    private void collect(Map<Cell, BlockStateData> live, AssetAvailability assets, List<ModelPartRef> parts,
                         Map<String, ProceduralMeshSpec> unique) {
        for (Cell cell : racks) {
            BlockStateData state = live.get(cell);
            if (state == null || !(state.payload().orElse(null) instanceof FreePlaceCellData data)
                    || !data.hasCargo()) continue;
            var pose = CustomSceneEmitter.computeFreePlacePose(cell, FreePlaceConfig.fromCellData(state.blockId(), data));
            append(parts, data, pose, assets, mesh -> unique.put(mesh.geometryId(), mesh));
        }
    }

    static List<ModelPartRef> world(FreePlaceCellData data, AssetAvailability assets, RenderSubmission.Builder out) {
        var parts = new ArrayList<ModelPartRef>(2);
        append(parts, data, RenderPose.IDENTITY, assets, mesh -> submit(mesh, out));
        return parts;
    }

    private static void append(List<ModelPartRef> parts, FreePlaceCellData data, RenderPose pose,
                               AssetAvailability assets, Consumer<ProceduralMeshSpec> sink) {
        RackProfile profile = data.rackProfile();
        var slot = LuggageRack.slot(profile);
        add(parts, data.leftCargo(), profile, slot, true, pose, assets, sink);
        add(parts, data.rightCargo(), profile, slot, false, pose, assets, sink);
    }

    private static void add(List<ModelPartRef> parts, String cargo, RackProfile profile, LuggageRack.Slot slot,
                            boolean left, RenderPose pose, AssetAvailability assets,
                            Consumer<ProceduralMeshSpec> sink) {
        if (cargo.isEmpty()) return;
        var display = assets.rackItem(cargo);
        if (display == null) return;
        RenderPose localPose = display.resolvePose(profile, slot, left);
        if (display.isSuitcaseModel()) {
            parts.add(ModelPartRef.of(display.modelPath(), "cutout", pose.compose(localPose)));
            return;
        }
        var mesh = display.mesh();
        if (mesh == null) return;
        parts.add(ModelPartRef.of(mesh.geometryId(), "atlas:blocks", pose.compose(localPose)));
        sink.accept(mesh);
    }

    private static void submit(ProceduralMeshSpec mesh, RenderSubmission.Builder out) {
        // Retain one reference per submission so a source can retire without evicting another's mesh.
        for (var present : out.proceduralMeshes()) {
            if (present.geometryId().equals(mesh.geometryId())) return;
        }
        out.addProceduralMesh(mesh);
    }
}
