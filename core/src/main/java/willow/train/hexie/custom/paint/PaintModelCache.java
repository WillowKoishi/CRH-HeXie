package willow.train.hexie.custom.paint;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;

/** Client-thread descriptors for local geometry. The compiler owns the actual shared meshes. */
public final class PaintModelCache {
    public record Key(Face facing, PanelConfig panel, RoofConfig roof, boolean open, OmniConfig omni) {
        public Key {
            if (panel != null && (!panel.presetId().isEmpty() || !panel.presetName().isEmpty())) {
                panel = panel.withPreset("", "");
            }
            if (roof != null && (!roof.presetId().isEmpty() || !roof.presetName().isEmpty())) {
                roof = roof.withPreset("", "");
            }
            if (omni != null && (!omni.presetId().isEmpty() || !omni.presetName().isEmpty())) {
                omni = omni.withPreset("", "");
            }
        }

        public Model describe(Predicate<String> available) {
            List<String> hashes = List.copyOf(panel != null ? panel.allReferencedHashes()
                    : roof != null ? roof.allReferencedHashes() : omni.allReferencedHashes());
            long mask = 0;
            boolean complete = true;
            for (int i = 0; i < hashes.size(); i++) {
                if (available.test(hashes.get(i))) mask = mask * 31 + i + 1;
                else complete = false;
            }
            long sig = panel != null ? panel.renderSignature() : roof != null ? roof.renderSignature() : omni.renderSignature();
            String prefix = panel != null ? "hexie:fpp_cfg:" : roof != null ? "hexie:fpr_cfg:" : "hexie:fpo_cfg:";
            String id = prefix + Long.toHexString(sig) + "_" + facing.ordinal() + "_"
                    + (roof == null ? "" : open ? "1_" : "0_") + Long.toHexString(mask);
            String material = panel != null ? CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID
                    : roof != null ? "solid" : CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT);
            return new Model(complete ? id : id + "~pending", material, hashes, complete,
                    sig * 31 + facing.ordinal() * (panel != null ? 17 : roof != null ? 13 : 19)
                            + (open ? 1 : 0) + mask);
        }

        public ProceduralMeshSpec build(String id, long revision, Predicate<String> available) {
            if (panel != null) return CustomSceneEmitter.buildFreePaintPanelMesh(
                    id, revision, 0, 0, 0, facing, panel, available);
            if (roof != null) return CustomSceneEmitter.buildFreePaintRoofMesh(
                    id, revision, facing, roof, open, available);
            return CustomSceneEmitter.buildFreePaintOmniMesh(id, revision, 0, 0, 0, facing, omni, available);
        }
    }

    public record Model(String geometryId, String material, List<String> hashes, boolean complete, long signature) {
        public ModelPartRef place(double x, double y, double z) {
            return ModelPartRef.of(geometryId, material, RenderPose.translated(x, y, z));
        }
    }

    private final Map<Key, Model> models = new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key, Model> eldest) {
            return size() > 16_384;
        }
    };

    public void clear() { models.clear(); }

    /** Resolve once per distinct model in a submission. Pending variants live only in this batch. */
    public final class Batch {
        private final Map<Key, Model> used = new HashMap<>();
        private final Predicate<String> available;
        private final Predicate<String> restore;
        private final Consumer<ProceduralMeshSpec> emit;

        public Batch(Predicate<String> available, Predicate<String> restore, Consumer<ProceduralMeshSpec> emit) {
            this.available = available;
            this.restore = restore;
            this.emit = emit;
        }

        public Model resolve(Key key) {
            return resolveWith(key, available);
        }

        /** A live train can bind an exact visual fallback at the final texture address.
         * This changes only whether the mesh can already use the final UVs and material. */
        public Model resolve(Key key, Predicate<String> fallback) {
            return resolveWith(key, hash -> available.test(hash) || fallback.test(hash));
        }

        private Model resolveWith(Key key, Predicate<String> available) {
            Model model = used.get(key);
            if (model != null) return model;
            model = models.get(key);
            if (model != null) {
                for (String hash : model.hashes) {
                    if (!available.test(hash)) {
                        model = null;
                        break;
                    }
                }
            }
            if (model == null) {
                model = key.describe(available);
                if (model.complete) models.put(key, model);
            }
            if (!restore.test(model.geometryId)) emit.accept(key.build(model.geometryId, 1L, available));
            used.put(key, model);
            return model;
        }
    }
}
