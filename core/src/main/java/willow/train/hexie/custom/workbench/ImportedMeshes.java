package willow.train.hexie.custom.workbench;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import willow.train.hexie.custom.workbench.ExternalModelImporter.ImportResult;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.MaterialGroup;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.Tri;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/** Converts imported geometry to editable workbench nodes without truncating a model at a blob limit. */
final class ImportedMeshes {
    private final String format;
    private final Map<String, byte[]> blobs;
    private int count;

    ImportedMeshes(String format, Map<String, byte[]> blobs) {
        this.format = format;
        this.blobs = blobs;
    }

    ImportResult result(String name, List<Node> nodes, int textureCount) {
        Node root = nodes.size() == 1 ? nodes.get(0) : group(name, nodes);
        return new ImportResult(root, blobs, count, textureCount);
    }

    static Node group(String name, List<Node> nodes) {
        while (nodes.size() > Node.MAX_CHILDREN) {
            var level = new ArrayList<Node>();
            for (int i = 0; i < nodes.size(); i += Node.MAX_CHILDREN) {
                int end = Math.min(nodes.size(), i + Node.MAX_CHILDREN);
                level.add(Node.createGroup(name + "_" + (level.size() + 1)).withChildren(nodes.subList(i, end)));
            }
            nodes = level;
        }
        return Node.createGroup(name).withChildren(nodes);
    }

    Node add(String name, WorkbenchMeshData mesh) throws IOException {
        if (mesh.triangles().size() <= WorkbenchMeshData.MAX_TRIANGLES
                && mesh.materials().size() <= WorkbenchMeshData.MAX_MATERIALS) return store(name, mesh);

        var parts = new ArrayList<Node>();
        var mapping = new HashMap<Integer, Integer>();
        var materials = new ArrayList<MaterialGroup>();
        var faces = new ArrayList<Tri>();
        for (Tri face : mesh.triangles()) {
            int source = face.materialIndex();
            if (faces.size() == WorkbenchMeshData.MAX_TRIANGLES
                    || (materials.size() == WorkbenchMeshData.MAX_MATERIALS && !mapping.containsKey(source))) {
                parts.add(store(name + "_" + (parts.size() + 1), new WorkbenchMeshData(materials, faces)));
                materials.clear();
                mapping.clear();
                faces.clear();
            }
            if (mesh.materials().isEmpty()) {
                faces.add(face);
                continue;
            }
            if (source < 0 || source >= mesh.materials().size()) throw new IOException("Invalid material index " + source);
            int local = mapping.computeIfAbsent(source, key -> {
                materials.add(mesh.materials().get(key));
                return materials.size() - 1;
            });
            faces.add(face.withMaterial(local));
        }
        if (parts.isEmpty()) return store(name, new WorkbenchMeshData(materials, faces));
        if (!faces.isEmpty()) parts.add(store(name + "_" + (parts.size() + 1), new WorkbenchMeshData(materials, faces)));
        return group(name, parts);
    }

    private Node store(String name, WorkbenchMeshData mesh) throws IOException {
        byte[] encoded = mesh.encodeGzip();
        String hash = WorkbenchMeshData.sha256Hex(encoded);
        blobs.putIfAbsent(hash, encoded);
        count++;
        return Node.createImportedModel(name, hash, "", format);
    }
}
