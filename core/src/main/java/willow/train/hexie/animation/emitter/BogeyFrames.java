package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator.BogeySample;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.scene.PoseBatch;

/** One bogey's tick geometry. Display-frame sampling must never change the cached endpoints. */
final class BogeyFrames {
    enum Sampling { TICK, WHEELS, FULL }

    record Step(BogeySample from, RenderPose start, BogeySample to, RenderPose end,
                double speed, boolean speedVaries, boolean wave) {
        boolean moved() {
            return to.wheelDegrees() != from.wheelDegrees() || !start.equals(end)
                    || !from.bodyMount().equals(to.bodyMount());
        }

        boolean fastSpin() {
            return Math.abs(to.wheelDegrees() - from.wheelDegrees()) > 45.0;
        }
    }

    private final UUID car;
    private final UUID bogey;
    private final long bodyGroupId;
    private String modelId;
    private boolean reversed;
    private double angle;
    private double signedSpeedBpt;
    private RenderPose lastSupport;
    private RenderPose lastMount;
    private Mat4 bodyInBogey;
    private List<ModelPartRef> parts = List.of();
    private boolean mergedFrame;
    private long frameGroupId;
    private long frameRev;
    private List<ModelPartRef> frameParts = List.of();
    private long[] partGroupIds = new long[0];
    private long[] partRevs = new long[0];
    private List<List<ModelPartRef>> identityParts = List.of();
    private ActionGroupFrame[] cachedFrames = new ActionGroupFrame[0];
    private boolean interpolating;

    BogeyFrames(UUID car, UUID bogey, long bodyGroupId) {
        this.car = car;
        this.bogey = bogey;
        this.bodyGroupId = bodyGroupId;
    }

    Sampling submit(Step step, RenderSubmission.Builder out) {
        if (BogeyRenderEmitter.isArticulatedPlate(step.to.modelId())) return Sampling.TICK;
        int wheels = BogeyRenderEmitter.trailingWheelPartCount(step.to.modelId());
        boolean articulated = wheels == 0;
        boolean speedChanged = articulated && Double.compare(signedSpeedBpt, step.speed) != 0;
        boolean sameModel = !parts.isEmpty() && Objects.equals(modelId, step.to.modelId())
                && reversed == step.to.reversed();
        boolean continues = sameModel && step.start.equals(lastSupport)
                && step.from.bodyMount().equals(lastMount) && step.from.wheelDegrees() == angle;
        boolean full = step.wave || (articulated && (step.speedVaries || step.moved()));
        boolean changed = refreshParts(step, wheels, !sameModel || speedChanged);
        if (changed || !continues || interpolating || !step.start.equals(step.end)) {
            rebuild(step, wheels, full, continues, speedChanged);
        }
        for (var frame : cachedFrames) out.addGroup(frame);
        if (full) return Sampling.FULL;
        if (!step.fastSpin()) return Sampling.TICK;
        return mergedFrame ? Sampling.WHEELS : Sampling.FULL;
    }

    private boolean refreshParts(Step step, int wheels, boolean rebuild) {
        // The rail samples alone can be identical throughout a straight-track sway cycle.
        var next = step.to;
        var mount = step.end.equals(lastSupport) && next.bodyMount().equals(lastMount)
                ? bodyInBogey : relativeMount(step.end, next.bodyMount());
        lastSupport = step.end;
        lastMount = next.bodyMount();
        boolean turned = Double.compare(angle, next.wheelDegrees()) != 0;
        angle = next.wheelDegrees();
        if (!rebuild && mount.equals(bodyInBogey)) {
            if (!turned) return false;
            if (BogeyRenderEmitter.updateWheelPartsInPlace(modelId, parts, angle, reversed, true, false) > 0) {
                return true;
            }
        }
        modelId = next.modelId();
        reversed = next.reversed();
        bodyInBogey = mount;
        signedSpeedBpt = step.speed;
        parts = sampleParts(next, mount, signedSpeedBpt);
        updateLayout(wheels);
        return true;
    }

    private void rebuild(Step step, int wheels, boolean full, boolean continues, boolean speedChanged) {
        int count = parts.size();
        var frames = new ActionGroupFrame[count];
        int first = mergedFrame ? 1 : 0;
        long parent = mergedFrame ? frameGroupId : bodyGroupId;
        interpolating = mergedFrame && !step.start.equals(step.end);
        if (mergedFrame) {
            frames[0] = new ActionGroupFrame(frameGroupId, bodyGroupId, ActionGroupFrame.GroupKind.BOGEY,
                    frameRev, step.end, interpolating ? Optional.of(step.start) : Optional.empty(),
                    frameParts, InstanceParams.DEFAULT);
        }
        // On first visibility or skipped ticks the cached frame may not be the start of this window.
        List<ModelPartRef> start = List.of();
        if (mergedFrame && !continues && !full && step.moved() && Objects.equals(step.from.modelId(), modelId)
                && step.from.reversed() == reversed) {
            start = sampleParts(step.from, relativeMount(step.start, step.from.bodyMount()), step.speed);
        }
        int stop = full ? 0 : step.fastSpin() ? count - wheels : count;
        for (int i = first; i < count; i++) {
            int slot = i - first;
            var local = parts.get(i).localPose();
            var pose = mergedFrame ? local : step.end.compose(local);
            RenderPose from = null;
            if (i < stop) {
                if (continues && !speedChanged && i < cachedFrames.length
                        && cachedFrames[i].groupId() == partGroupIds[slot]
                        && cachedFrames[i].structureRevision() == partRevs[slot]) {
                    from = cachedFrames[i].currentPose();
                } else if (start.size() == count) {
                    from = start.get(i).localPose();
                }
            }
            var previous = pose.equals(from) ? Optional.<RenderPose>empty() : Optional.ofNullable(from);
            interpolating |= previous.isPresent();
            frames[i] = new ActionGroupFrame(partGroupIds[slot], parent, ActionGroupFrame.GroupKind.BOGEY,
                    partRevs[slot], pose, previous, identityParts.get(slot), InstanceParams.DEFAULT);
        }
        cachedFrames = frames;
    }

    double speed() {
        return signedSpeedBpt;
    }

    static List<ModelPartRef> sampleParts(BogeySample sample, Mat4 mount, double speed) {
        return BogeyRenderEmitter.emitParts(sample.modelId(), sample.wheelDegrees(), sample.reversed(), mount,
                true, speed, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
    }

    boolean writeWheels(double degrees, Mat4 mount, PoseBatch batch) {
        return BogeyRenderEmitter.writeMovingPoses(modelId, degrees, reversed, mount, frameGroupId, partGroupIds, batch);
    }

    boolean writeMotion(PoseBatch batch, BogeySample sample, RenderPose support, double speed) {
        Mat4 mount = relativeMount(support, sample.bodyMount());
        if (mergedFrame) {
            batch.addPose(frameGroupId, bodyGroupId, support);
            if (writeWheels(sample.wheelDegrees(), mount, batch)) return true;
        }
        var sampled = BogeyRenderEmitter.emitParts(modelId, sample.wheelDegrees(), reversed, mount,
                true, speed, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
        int start = mergedFrame ? 1 : 0;
        long parent = mergedFrame ? frameGroupId : bodyGroupId;
        for (int i = start, end = Math.min(sampled.size(), parts.size()); i < end; i++) {
            var part = sampled.get(i);
            if (!parts.get(i).geometryId().equals(part.geometryId())) continue;
            var local = part.localPose();
            batch.addPose(partGroupIds[i - start], parent, mergedFrame ? local : support.compose(local));
        }
        return false;
    }

    /** Reuse the part definitions and group IDs while only their joint poses change. */
    private void updateLayout(int trailingWheels) {
        boolean merged = trailingWheels > 0 && parts.size() > trailingWheels;
        int first = merged ? 1 : 0;
        int count = parts.size() - first;
        boolean resize = merged != mergedFrame || partGroupIds.length != count;
        mergedFrame = merged;
        if (merged) {
            ModelPartRef frame = parts.get(0);
            if (frameParts.isEmpty() || !frame.equals(frameParts.get(0))) {
                frameGroupId = ActionGroupId.forMovingPart(car, "bogey:" + bogey + ":frame");
                frameParts = List.of(frame);
                frameRev = stableBogeyFrameRev(frameParts);
            }
        } else {
            frameParts = List.of();
        }
        if (resize) {
            partGroupIds = new long[count];
            partRevs = new long[count];
            identityParts = new ArrayList<>(count);
        }
        for (int i = 0; i < count; i++) {
            ModelPartRef part = parts.get(first + i);
            long rev = stableBogeyPartRev(part);
            if (resize) {
                partGroupIds[i] = ActionGroupId.forMovingPart(car, "bogey:" + bogey + (merged ? ":m" : ":p") + i);
            } else if (partRevs[i] == rev) {
                var previous = identityParts.get(i).get(0);
                if (previous.geometryId().equals(part.geometryId()) && previous.materialId().equals(part.materialId())
                        && previous.params().equals(part.params())) continue;
            }
            partRevs[i] = rev;
            var identity = List.of(new ModelPartRef(part.geometryId(), part.materialId(), RenderPose.IDENTITY, part.params()));
            if (resize) identityParts.add(identity);
            else identityParts.set(i, identity);
        }
    }

    static Mat4 relativeMount(RenderPose support, RenderPose mount) {
        if (support.isRigidUnitScale() && mount.isRigidUnitScale()) {
            Quat inv = support.rotation().conjugate();
            return Mat4.fromRigid(inv.rotate(mount.translation().subtract(support.translation())),
                    inv.mul(mount.rotation()));
        }
        return support.toMat4().invertAffine().mul(mount.toMat4());
    }

    private static long stableBogeyPartRev(ModelPartRef part) {
        long h = 17L;
        h = h * 31L + part.geometryId().hashCode();
        h = h * 31L + part.materialId().hashCode();
        h = h * 31L + part.params().hashCode();
        return h == 0L ? 1L : (h & 0x7FFF_FFFF_FFFF_FFFFL);
    }

    private static long stableBogeyFrameRev(List<ModelPartRef> frameParts) {
        long h = 0x9E3779B97F4A7C15L ^ frameParts.size();
        for (int i = 0, n = frameParts.size(); i < n; i++) {
            ModelPartRef part = frameParts.get(i);
            h = h * 31L + part.geometryId().hashCode();
            h = h * 31L + part.materialId().hashCode();
            h = h * 31L + part.localPose().hashCode();
            h = h * 31L + part.params().hashCode();
        }
        return h == 0L ? 1L : (h & 0x7FFF_FFFF_FFFF_FFFFL);
    }
}
