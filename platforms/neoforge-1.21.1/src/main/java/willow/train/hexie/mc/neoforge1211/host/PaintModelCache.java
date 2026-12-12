package willow.train.hexie.mc.neoforge1211.host;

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
final class PaintModelCache {
    record Key(Face facing, PanelConfig panel, RoofConfig roof, boolean open, OmniConfig omni) {
        Key {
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

        Model describe(Predicate<String> available) {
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

        ProceduralMeshSpec build(String id, long revision, Predicate<String> available) {
            if (panel != null) return CustomSceneEmitter.buildFreePaintPanelMesh(
                    id, revision, 0, 0, 0, facing, panel, available);
            if (roof != null) return CustomSceneEmitter.buildFreePaintRoofMesh(
                    id, revision, facing, roof, open, available);
            return CustomSceneEmitter.buildFreePaintOmniMesh(id, revision, 0, 0, 0, facing, omni, available);
        }
    }

    record Model(String geometryId, String material, List<String> hashes, boolean complete, long signature) {
        ModelPartRef place(double x, double y, double z) {
            return ModelPartRef.of(geometryId, material, RenderPose.translated(x, y, z));
        }
    }

    private final Map<Key, Model> models = new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key, Model> eldest) {
            return size() > 16_384;
        }
    };

    void clear() { models.clear(); }

    /** Resolve once per distinct model in a submission. Pending variants live only in this batch. */
    final class Batch {
        private final Map<Key, Model> used = new HashMap<>();
        private final Predicate<String> available;
        private final Predicate<String> restore;
        private final Consumer<ProceduralMeshSpec> emit;

        Batch(Predicate<String> available, Predicate<String> restore, Consumer<ProceduralMeshSpec> emit) {
            this.available = available;
            this.restore = restore;
            this.emit = emit;
        }

        Model resolve(Key key) {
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
