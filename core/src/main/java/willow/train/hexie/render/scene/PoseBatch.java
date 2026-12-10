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

    public void addPose(long nodeId, long parentId, RenderPose pose) {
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
            flags[idx] = FLAG_HAS_SHEAR;
            if (shearLinear == null) {
                shearLinear = new float[nodeIds.length * SHEAR_FLOATS];
            }
            Mat4 m = pose.affineMatrix();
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
        } else {
            flags[idx] = 0;
            Quat q = pose.rotation().normalize();
            Vec s = pose.effectiveScale();
            int ro = idx * ROT_SCALE_FLOATS;
            currRotScale[ro]     = (float) q.x();
            currRotScale[ro + 1] = (float) q.y();
            currRotScale[ro + 2] = (float) q.z();
            currRotScale[ro + 3] = (float) q.w();
            currRotScale[ro + 4] = (float) s.x();
            currRotScale[ro + 5] = (float) s.y();
            currRotScale[ro + 6] = (float) s.z();
        }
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
