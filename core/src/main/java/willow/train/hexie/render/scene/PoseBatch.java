package willow.train.hexie.render.scene;

import java.util.Arrays;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.RenderPose;

/**
 * Dense primitive-array dynamic pose stream ({@code Core -> Renderer}).
 * Carries ONLY moving/animated root &amp; joint slots per frame using flat primitive arrays
 * with full {@code double}-precision world translations (zero jitter at &plusmn;30M blocks),
 * quaternion + scale (or optional 3x3 shear linear matrix), parent group links, and ZERO per-node boxing.
 */
public final class PoseBatch {
    public static final int TRANS_DOUBLES = 3; // tx, ty, tz
    public static final int ROT_SCALE_FLOATS = 7; // qx, qy, qz, qw, sx, sy, sz
    public static final int SHEAR_FLOATS = 9; // col0(3), col1(3), col2(3)
    public static final byte FLAG_IDENTITY = 1;
    public static final byte FLAG_HAS_SHEAR = 2;

    private final String sourceId;
    private long sceneEpoch;
    private long sampleTick;
    private long[] nodeIds;
    private long[] parentIds;
    private double[] currTrans;
    private float[] currRotScale;
    private byte[] flags;
    private float[] shearLinear;
    private int count;
    private Mat4.Product product;

    public PoseBatch(long sceneEpoch, String sourceId, long sampleTick, int initialCapacity) {
        this.sceneEpoch = sceneEpoch;
        this.sourceId = (sourceId == null || sourceId.isBlank()) ? "default" : sourceId;
        this.sampleTick = sampleTick;
        int cap = Math.max(8, initialCapacity);
        this.nodeIds = new long[cap];
        this.parentIds = new long[cap];
        this.currTrans = new double[cap * TRANS_DOUBLES];
        this.currRotScale = new float[cap * ROT_SCALE_FLOATS];
        this.flags = new byte[cap];
    }

    public void reset(long sceneEpoch, long sampleTick) {
        this.sceneEpoch = sceneEpoch;
        this.sampleTick = sampleTick;
        this.count = 0;
    }

    /** The exact same simulation sample may be presented more than once. */
    public void advanceFrame(long sceneEpoch) {
        this.sceneEpoch = sceneEpoch;
    }

    private int reserve(long nodeId, long parentId) {
        if (count == nodeIds.length) {
            int next = nodeIds.length * 2;
            nodeIds = Arrays.copyOf(nodeIds, next);
            parentIds = Arrays.copyOf(parentIds, next);
            currTrans = Arrays.copyOf(currTrans, next * TRANS_DOUBLES);
            currRotScale = Arrays.copyOf(currRotScale, next * ROT_SCALE_FLOATS);
            flags = Arrays.copyOf(flags, next);
            if (shearLinear != null) {
                shearLinear = Arrays.copyOf(shearLinear, next * SHEAR_FLOATS);
            }
        }
        int idx = count++;
        nodeIds[idx] = nodeId;
        parentIds[idx] = parentId;
        return idx;
    }

    /** Matches addPose(RenderPose.ofAffine(matrix)) without decomposing non-rigid transforms. */
    public void addTransform(long nodeId, long parentId, Mat4 matrix) {
        int idx = reserve(nodeId, parentId);
        int to = idx * TRANS_DOUBLES;
        currTrans[to] = matrix.get(0, 3);
        currTrans[to + 1] = matrix.get(1, 3);
        currTrans[to + 2] = matrix.get(2, 3);
        if (matrix.isRigid()) {
            // Match RenderPose.rigid followed by addPose, including both normalizations.
            writeRotationScale(idx, matrix.extractRotation().normalize(), 1f, 1f, 1f);
        } else {
            writeLinear(idx, matrix);
        }
    }

    /** Exact equivalent of addTransform(nodeId, parentId, left.mulProduct(middle, right)). */
    public void addProduct(long nodeId, long parentId, Mat4 left, Mat4 middle, Mat4 right) {
        if (product == null) product = new Mat4.Product();
        product.set(left, middle, right);
        int idx = reserve(nodeId, parentId);
        product.copyTranslation(currTrans, idx * TRANS_DOUBLES);
        Quat rotation = product.rigidRotation();
        if (rotation != null) {
            writeRotationScale(idx, rotation.normalize(), 1f, 1f, 1f);
        } else {
            product.copyLinear(shearBuffer(idx), idx * SHEAR_FLOATS);
        }
    }

    public void addPose(long nodeId, long parentId, RenderPose pose) {
        int idx = reserve(nodeId, parentId);
        if (pose == null || pose == RenderPose.IDENTITY) {
            flags[idx] = FLAG_IDENTITY;
            int to = idx * TRANS_DOUBLES;
            currTrans[to] = 0.0;
            currTrans[to + 1] = 0.0;
            currTrans[to + 2] = 0.0;
            int ro = idx * ROT_SCALE_FLOATS;
            currRotScale[ro] = 0f;
            currRotScale[ro + 1] = 0f;
            currRotScale[ro + 2] = 0f;
            currRotScale[ro + 3] = 1f;
            currRotScale[ro + 4] = 1f;
            currRotScale[ro + 5] = 1f;
            currRotScale[ro + 6] = 1f;
            return;
        }
        Vec t = pose.translation();
        int to = idx * TRANS_DOUBLES;
        currTrans[to] = t.x();
        currTrans[to + 1] = t.y();
        currTrans[to + 2] = t.z();

        if (pose.hasShear()) {
            writeLinear(idx, pose.affineMatrix());
        } else {
            Vec s = pose.effectiveScale();
            writeRotationScale(idx, pose.rotation(), (float) s.x(), (float) s.y(), (float) s.z());
        }
    }

    private void writeRotationScale(int idx, Quat rotation, float sx, float sy, float sz) {
        flags[idx] = 0;
        Quat q = rotation.normalize();
        int ro = idx * ROT_SCALE_FLOATS;
        currRotScale[ro]     = (float) q.x();
        currRotScale[ro + 1] = (float) q.y();
        currRotScale[ro + 2] = (float) q.z();
        currRotScale[ro + 3] = (float) q.w();
        currRotScale[ro + 4] = sx;
        currRotScale[ro + 5] = sy;
        currRotScale[ro + 6] = sz;
    }

    private float[] shearBuffer(int idx) {
        flags[idx] = FLAG_HAS_SHEAR;
        if (shearLinear == null) shearLinear = new float[nodeIds.length * SHEAR_FLOATS];
        return shearLinear;
    }

    private void writeLinear(int idx, Mat4 m) {
        shearBuffer(idx);
        int so = idx * SHEAR_FLOATS;
        shearLinear[so]     = (float) m.get(0, 0);
        shearLinear[so + 1] = (float) m.get(1, 0);
        shearLinear[so + 2] = (float) m.get(2, 0);
        shearLinear[so + 3] = (float) m.get(0, 1);
        shearLinear[so + 4] = (float) m.get(1, 1);
        shearLinear[so + 5] = (float) m.get(2, 1);
        shearLinear[so + 6] = (float) m.get(0, 2);
        shearLinear[so + 7] = (float) m.get(1, 2);
        shearLinear[so + 8] = (float) m.get(2, 2);
    }

    public long sceneEpoch() { return sceneEpoch; }
    public String sourceId() { return sourceId; }
    public long sampleTick() { return sampleTick; }
    public int count() { return count; }
    public long[] nodeIds() { return nodeIds; }
    public long[] parentIds() { return parentIds; }
    public double[] currTrans() { return currTrans; }
    public float[] currRotScale() { return currRotScale; }
    public byte[] flags() { return flags; }
    public float[] shearLinear() { return shearLinear; }

    public void clear() {
        count = 0;
    }
}
