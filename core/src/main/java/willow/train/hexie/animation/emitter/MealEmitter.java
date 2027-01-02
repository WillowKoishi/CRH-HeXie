package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.TableMealData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.station.facilities.NoodleMesh;

final class MealEmitter {
    private Map<Cell, BlockStateData> snapshot;
    private List<ModelPartRef> parts;
    private List<ProceduralMeshSpec> meshes;

    List<ModelPartRef> submit(Map<Cell, BlockStateData> cells, RenderSubmission.Builder out) {
        if (snapshot != cells) {
            var models = new ArrayList<ModelPartRef>();
            var unique = new LinkedHashMap<String, ProceduralMeshSpec>();
            cells.forEach((cell, state) -> {
                if (!(state.payload().orElse(null) instanceof TableMealData table)) return;
                for (var cup : table.cups()) {
                    var mesh = NoodleMesh.of(cup.flavor(), cup.bites());
                    unique.put(mesh.geometryId(), mesh);
                    models.add(ModelPartRef.of(mesh.geometryId(), "cutout", RenderPose.translated(
                            cell.x()+cup.x()/16, cell.y()+TableMealData.TOP/16, cell.z()+cup.z()/16)));
                }
            });
            parts = List.copyOf(models);
            meshes = List.copyOf(unique.values());
            snapshot = cells;
        }
        for (var mesh : meshes) if (!out.proceduralMeshes().contains(mesh)) out.addProceduralMesh(mesh);
        return parts;
    }
}
