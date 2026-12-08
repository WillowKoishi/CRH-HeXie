package willow.train.hexie.animation.coupler;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java verbatim port of legacy {@code BellowsGeometry.BellowsDeformation}.
 * Solves the angle-bisector contact plane between fixed body mounting planes without aligning openings,
 * clamps reach to {@code [baseZ - maxThickness, baseZ]}, extrapolates outer skirts linearly from
 * {@link ContactSpan}, and transforms surface normals by the inverse-transpose depth Jacobian.
 */
public record BellowsDeformation(
        double baseZ,
        double frontZ,
        double maxThickness,
        double deltaAtOrigin,
        double slopeX,
        double slopeY,
        ContactSpan contactSpan
) {
    /** Authored lower/upper contact edges; all side parts inherit the solution between them. */
    public record ContactSpan(double lowerY, double upperY) {
        public ContactSpan {
            if (!Double.isFinite(lowerY) || !Double.isFinite(upperY) || lowerY >= upperY) {
                throw new IllegalArgumentException("Invalid bellows contact edges");
            }
        }
    }

    /** Relative pose of the partner carriage's bellows mount in this carriage's bellows local frame. */
    public record PartnerMount(Vec position, Quat rotation) {
        public PartnerMount {
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(rotation, "rotation");
        }

        public Vec transform(Vec localPoint) {
            return position.add(rotation.normalize().rotate(localPoint));
        }

        /**
         * Computes the partner's north-facing block-corner frame expressed in this block's north-facing
         * block-corner frame, verbatim to {@code SnapshotCouplerAnimation.PartnerPose.between}.
         */
        public static PartnerMount between(
                RenderPose ownBodyWorld, Cell ownCell, Face ownFacing,
                RenderPose partnerBodyWorld, Cell partnerCell, Face partnerFacing) {
            Objects.requireNonNull(ownBodyWorld, "ownBodyWorld");
            Objects.requireNonNull(ownCell, "ownCell");
            Objects.requireNonNull(partnerBodyWorld, "partnerBodyWorld");
            Objects.requireNonNull(partnerCell, "partnerCell");
            Quat ownRot = ownBodyWorld.rotation().normalize().mul(Quat.rotationY(facingYawRad(ownFacing))).normalize();
            Quat invOwn = ownRot.conjugate();
            Quat partnerRot = partnerBodyWorld.rotation().normalize().mul(Quat.rotationY(facingYawRad(partnerFacing))).normalize();
            Quat relative = invOwn.mul(partnerRot).normalize();
            Vec ownCenterWorld = ownBodyWorld.transformPoint(new Vec(ownCell.x() + 0.5, ownCell.y() + 0.5, ownCell.z() + 0.5));
            Vec partnerCenterWorld = partnerBodyWorld.transformPoint(new Vec(partnerCell.x() + 0.5, partnerCell.y() + 0.5, partnerCell.z() + 0.5));
            Vec localDelta = invOwn.rotate(partnerCenterWorld.subtract(ownCenterWorld));
            Vec rotatedCenter = relative.rotate(new Vec(0.5, 0.5, 0.5));
            Vec origin = new Vec(
                    0.5 + localDelta.x() - rotatedCenter.x(),
                    0.5 + localDelta.y() - rotatedCenter.y(),
                    0.5 + localDelta.z() - rotatedCenter.z());
            return new PartnerMount(origin, relative);
        }

        /** Linearly interpolates position and slerps rotation verbatim to {@code PartnerPose.interpolate}. */
        public PartnerMount interpolate(PartnerMount next, double fraction) {
            if (next == null || fraction >= 1.0) return next;
            double t = MathClamp.clamp(fraction, 0.0, 1.0);
            if (t <= 0.0) return this;
            Vec pos = new Vec(
                    position.x() + (next.position.x() - position.x()) * t,
                    position.y() + (next.position.y() - position.y()) * t,
                    position.z() + (next.position.z() - position.z()) * t);
            return new PartnerMount(pos, rotation.normalize().slerp(next.rotation.normalize(), t).normalize());
        }

        private static double facingYawRad(Face facing) {
            if (facing == null) return 0.0;
            return switch (facing) {
                case EAST -> -Math.PI * 0.5;
                case SOUTH -> Math.PI;
                case WEST -> Math.PI * 0.5;
                default -> 0.0;
            };
        }
    }

    /** Input parameters for one bellows end-face (equivalent to legacy SnapshotCouplerAnimationParameters). */
    public record Parameters(boolean coupled, PartnerMount partnerMount, double yawRad, double pitchRad, double extension) {}

    public BellowsDeformation(double baseZ, double frontZ, double maxThickness,
                              double deltaAtOrigin, double slopeX, double slopeY) {
        this(baseZ, frontZ, maxThickness, deltaAtOrigin, slopeX, slopeY, null);
    }

    public BellowsDeformation withContactSpan(ContactSpan span) {
        return new BellowsDeformation(baseZ, frontZ, maxThickness, deltaAtOrigin, slopeX, slopeY, span);
    }

    public static BellowsDeformation free(double baseZ, double frontZ, double maxThickness) {
        return new BellowsDeformation(baseZ, frontZ, maxThickness, baseZ - maxThickness - frontZ, 0.0, 0.0);
    }

    public static BellowsDeformation of(Vec pivot, double baseZ, double frontZ, double maxThickness,
                                        Parameters parameters, double extensionShare) {
        if (parameters == null) return new BellowsDeformation(baseZ, frontZ, maxThickness, 0.0, 0.0, 0.0);
        if (!parameters.coupled()) return free(baseZ, frontZ, maxThickness);
        PartnerMount partner = parameters.partnerMount();
        if (partner != null) {
            // Both ends use the same angle-bisector plane between their fixed mounting planes.
            Vec mateNormal = partner.rotation().normalize().rotate(new Vec(0.0, 0.0, -1.0));
            Vec mateMount = partner.transform(new Vec(0.0, 0.0, baseZ));
            double nx = -mateNormal.x();
            double ny = -mateNormal.y();
            double nz = -1.0 - mateNormal.z();
            double distance = -baseZ - (mateNormal.x() * mateMount.x()
                    + mateNormal.y() * mateMount.y() + mateNormal.z() * mateMount.z());
            // Facing planes parallel to the extrusion direction have no finite depth intersection.
            if (Math.abs(nz) < 1e-6) return free(baseZ, frontZ, maxThickness);
            return new BellowsDeformation(baseZ, frontZ, maxThickness,
                    distance / nz - frontZ, -nx / nz, -ny / nz);
        }
        // Fallback when no partner mount is available (legacy yaw/pitch/extension payload).
        double yaw = parameters.yawRad(), pitch = parameters.pitchRad();
        if (yaw == 0.0 && pitch == 0.0 && parameters.extension() == 0.0) {
            return new BellowsDeformation(baseZ, frontZ, maxThickness, 0.0, 0.0, 0.0);
        }
        double nx = -Math.sin(yaw) * Math.cos(pitch);
        double ny = Math.sin(pitch);
        double nz = -Math.cos(yaw) * Math.cos(pitch);
        if (Math.abs(nz) < 1e-6) return new BellowsDeformation(baseZ, frontZ, maxThickness, 0.0, 0.0, 0.0);
        double sx = -nx / nz, sy = -ny / nz;
        double planeZ = pivot.z() + (pivot.z() - frontZ + parameters.extension() * extensionShare) / nz;
        return new BellowsDeformation(baseZ, frontZ, maxThickness,
                planeZ - frontZ - sx * pivot.x() - sy * pivot.y(), sx, sy);
    }

    public double front(double x, double y) {
        if (contactSpan == null) return edge(x, y);
        double lower = edge(x, contactSpan.lowerY());
        double upper = edge(x, contactSpan.upperY());
        double fraction = (y - contactSpan.lowerY()) / (contactSpan.upperY() - contactSpan.lowerY());
        // Extrapolate outer rubber skirts linearly before clamping thickness.
        return limit(lower + fraction * (upper - lower));
    }

    private double limit(double z) {
        return Math.max(baseZ - maxThickness, Math.min(baseZ, z));
    }

    private double edge(double x, double y) {
        return limit(frontZ + deltaAtOrigin + slopeX * x + slopeY * y);
    }

    private boolean limited(double z) {
        return z <= baseZ - maxThickness || z >= baseZ;
    }

    public double frontSlopeX(double x, double y) {
        if (limited(front(x, y))) return 0.0;
        if (contactSpan == null) return slopeX;
        double fraction = (y - contactSpan.lowerY()) / (contactSpan.upperY() - contactSpan.lowerY());
        return (1.0 - fraction) * (limited(edge(x, contactSpan.lowerY())) ? 0.0 : slopeX)
                + fraction * (limited(edge(x, contactSpan.upperY())) ? 0.0 : slopeX);
    }

    public double frontSlopeY(double x, double y) {
        if (limited(front(x, y))) return 0.0;
        if (contactSpan == null) return slopeY;
        return (edge(x, contactSpan.upperY()) - edge(x, contactSpan.lowerY()))
                / (contactSpan.upperY() - contactSpan.lowerY());
    }

    public double depth(double x, double y, double z) {
        double fraction = Math.max(0.0, Math.min(1.0, (z - baseZ) / (frontZ - baseZ)));
        return z + fraction * (front(x, y) - frontZ);
    }

    public Vec deformVertex(Vec vertex) {
        return new Vec(vertex.x(), vertex.y(), depth(vertex.x(), vertex.y(), vertex.z()));
    }

    /** Inverse-transpose of the depth deformation's Jacobian. */
    public Vec deformNormal(Vec restVertex, Vec restNormal) {
        double length = frontZ - baseZ;
        double fraction = Math.max(0.0, Math.min(1.0, (restVertex.z() - baseZ) / length));
        double front = front(restVertex.x(), restVertex.y());
        double scale = Math.max(1e-6, (front - baseZ) / length);
        double nx = restNormal.x() - fraction * frontSlopeX(restVertex.x(), restVertex.y()) * restNormal.z() / scale;
        double ny = restNormal.y() - fraction * frontSlopeY(restVertex.x(), restVertex.y()) * restNormal.z() / scale;
        double nz = restNormal.z() / scale;
        double len = Math.hypot(Math.hypot(nx, ny), nz);
        return len > 1e-12 ? new Vec(nx / len, ny / len, nz / len) : restNormal;
    }

    /** Produces an API-6 {@link DeformedMeshSubmission} from rest-pose LOD0 triangle vertices & optional normals. */
    public DeformedMeshSubmission deformMesh(long groupId, long instanceId, long poseRevision,
                                             List<Vec> restVertices, List<Vec> restNormals) {
        List<Vec> outVerts = new ArrayList<>(restVertices.size());
        List<Vec> outNormals = restNormals.isEmpty() ? List.of() : new ArrayList<>(restNormals.size());
        for (int i = 0; i < restVertices.size(); i++) {
            Vec v = restVertices.get(i);
            outVerts.add(deformVertex(v));
            if (!restNormals.isEmpty()) {
                outNormals.add(deformNormal(v, restNormals.get(i)));
            }
        }
        return new DeformedMeshSubmission(groupId, instanceId, poseRevision, outVerts, outNormals);
    }
}
