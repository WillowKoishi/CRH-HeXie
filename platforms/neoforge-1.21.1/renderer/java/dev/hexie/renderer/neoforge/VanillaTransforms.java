package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.shaders.Uniform;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Render-thread scratch for a sequence of draws with the same vanilla or Iris shader. */
final class VanillaTransforms {
    private final Matrix4f view = new Matrix4f();
    private final Matrix4f inverseView = new Matrix4f();
    private final Matrix4f local = new Matrix4f();
    private final Matrix4f model = new Matrix4f();
    private final Matrix4f inverse = new Matrix4f();
    private final Matrix3f viewNormal = new Matrix3f();
    private final Matrix3f localNormal = new Matrix3f();
    private final Matrix3f normal = new Matrix3f();
    private final Quaternionf rotation = new Quaternionf();
    private final Vector3f offset = new Vector3f();
    private final float[] linear = new float[9];

    private Uniform chunk, modelView, modelInverse, normalMatrix;
    private boolean chunkChanged, modelChanged, normalChanged, inverseReady;

    void begin(Matrix4f base, Uniform chunk, Uniform modelView, Uniform modelInverse, Uniform normalMatrix) {
        view.set(base);
        this.chunk = active(chunk);
        this.modelView = active(modelView);
        this.modelInverse = active(modelInverse);
        this.normalMatrix = active(normalMatrix);
        if (this.chunk != null) this.chunk.set(0f, 0f, 0f);
        if (this.modelInverse != null) inverseView.set(base).invertAffine();
        if (this.normalMatrix != null) viewNormal.set(base);
        chunkChanged = modelChanged = normalChanged = inverseReady = false;
    }

    private static Uniform active(Uniform uniform) {
        return uniform != null && uniform.getLocation() >= 0 ? uniform : null;
    }

    void end() {
        try {
            resetChunk();
        } finally {
            chunk = modelView = modelInverse = normalMatrix = null;
        }
    }

    void place(Pose pose, Vec localOrigin, Vec eye) {
        Vec origin = pose == Pose.IDENTITY ? localOrigin : pose.apply(localOrigin);
        float x = (float) (origin.x() - eye.x());
        float y = (float) (origin.y() - eye.y());
        float z = (float) (origin.z() - eye.z());
        if (pose == Pose.IDENTITY || pose.isLinearIdentity()) {
            translate(x, y, z);
            return;
        }

        boolean affine = pose.hasScale() || pose.hasCustomLinear();
        if (affine) applyLinear(pose, x, y, z);
        else rotate(pose, x, y, z);
        uploadModel();
        if (modelInverse != null) {
            model.invertAffine(inverse);
            // A zero scale has no inverse. Never send non-finite matrices to an Iris shader.
            uploadInverse(inverse.isFinite() ? inverse : inverseView);
        }
        if (normalMatrix != null) {
            if (affine) {
                pose.writeNormal3x3(linear);
                viewNormal.mul(localNormal.set(linear), normal);
            } else {
                normal.set(model);
            }
            uploadNormal(normal);
            normalChanged = true;
        }
    }

    private void translate(float x, float y, float z) {
        if (chunk != null) {
            setChunk(x, y, z);
            if (modelChanged && modelView != null) {
                modelView.set(view);
                modelView.upload();
            }
            if (modelInverse != null && (modelChanged || !inverseReady)) {
                uploadInverse(inverseView);
                inverseReady = true;
            }
            modelChanged = false;
        } else {
            model.set(view).translate(x, y, z);
            uploadModel();
            if (modelInverse != null) uploadInverse(inverse.translation(-x, -y, -z).mul(inverseView));
        }
        if (normalChanged) {
            uploadNormal(viewNormal);
            normalChanged = false;
        }
    }

    // Keep the translation in ChunkOffset where available so fog uses camera-relative distances.
    private void rotate(Pose pose, float x, float y, float z) {
        rotation.set((float) pose.x(), (float) pose.y(), (float) pose.z(), (float) pose.w());
        model.set(view);
        if (chunk == null) model.translate(x, y, z);
        model.rotate(rotation);
        if (chunk != null) {
            rotation.conjugate().transform(x, y, z, offset);
            setChunk(offset.x, offset.y, offset.z);
        }
    }

    private void applyLinear(Pose pose, float x, float y, float z) {
        pose.writeLinear3x3(linear);
        local.set(linear[0], linear[1], linear[2], 0f,
                linear[3], linear[4], linear[5], 0f,
                linear[6], linear[7], linear[8], 0f,
                0f, 0f, 0f, 1f);
        model.set(view);
        if (chunk != null && Math.abs(local.determinant3x3()) > 1e-6f) {
            localNormal.set(local).invert().transform(x, y, z, offset);
            setChunk(offset.x, offset.y, offset.z);
        } else {
            resetChunk();
            model.translate(x, y, z);
        }
        model.mul(local);
    }

    private void setChunk(float x, float y, float z) {
        chunk.set(x, y, z);
        chunk.upload();
        chunkChanged = true;
    }

    private void resetChunk() {
        if (!chunkChanged) return;
        chunk.set(0f, 0f, 0f);
        chunk.upload();
        chunkChanged = false;
    }

    private void uploadModel() {
        if (modelView != null) {
            modelView.set(model);
            modelView.upload();
        }
        modelChanged = true;
    }

    private void uploadInverse(Matrix4f matrix) {
        modelInverse.set(matrix);
        modelInverse.upload();
    }

    private void uploadNormal(Matrix3f matrix) {
        normalMatrix.set(matrix);
        normalMatrix.upload();
    }
}
