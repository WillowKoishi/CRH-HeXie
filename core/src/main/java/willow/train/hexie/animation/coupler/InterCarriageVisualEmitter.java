package willow.train.hexie.animation.coupler;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java Z4 emitter for inter-carriage dynamic visuals &amp; lighting:
 * <ul>
 *   <li>CRH1A phased nose cover &amp; telescoping coupler ({@link CouplerCoverKinematics} + exact authored {@code crh1a_head_geometry.json} pivots);</li>
 *   <li>CR200J symmetric nose coupler fairings;</li>
 *   <li>Aimed moving inter-carriage coupler arms ({@link CouplerRenderEmitter#emitMovingArm});</li>
 *   <li>Pleated 3D corridor bellows deformed through {@link BellowsDeformation};</li>
 *   <li>Tubular 3D hanging cables deformed through {@link CableDeformation} + {@link BuiltinCableShapes};</li>
 *   <li>Channel C directional headlight spotlights &amp; red taillight point markers ({@link LightSubmission}).</li>
 * </ul>
 */
public final class InterCarriageVisualEmitter {
    public static final String CR200J_FAIRING_RIGHT = "hexie:block/carriage/carriage_marshalled_cr200j/head/coupler_fairing";
    public static final String CR200J_FAIRING_LEFT = "hexie:block/carriage/carriage_marshalled_cr200j/head/coupler_fairing_lh";
    public static final String CR200J_WIND_SHIELD_1 = "hexie:block/carriage/carriage_marshalled_cr200j/head/wind_shield_1";
    public static final String CR200J_WIND_SHIELD_2 = "hexie:block/carriage/carriage_marshalled_cr200j/head/wind_shield_2";

    // Exact authored CRH1A constants verbatim from resources/packs/crh1a/data/hexie/crh1a_head_geometry.json
    public static final Vec CRH1A_ARM_ORIGIN = new Vec(0.5, 0.6, -0.45);
    public static final Vec CRH1A_UPPER_PIVOT = new Vec(0.827178125, 0.83124625, -2.194671875);
    public static final Vec CRH1A_UPPER_DELTA = new Vec(0.0, 0.5, 0.325);
    public static final Vec CRH1A_LOWER_DELTA = new Vec(0.0, -0.0375, 0.2375);
    public static final double CRH1A_UPPER_ANGLE_DEG = 20.0;

    /** Exact CR200jFrontRenderer constants verbatim from original H:\hexie (60Hz step &amp; 20Hz per-tick equivalent). */
    public static final float CR200J_FAIRING_STEP = 0.025f;
    public static final float CR200J_WIPER_STEP = 0.0125f;
    public static final float CR200J_FAIRING_PER_TICK = CR200J_FAIRING_STEP * 3.0f; // 0.075f (~0.67s full open)
    public static final float CR200J_WIPER_PER_TICK = CR200J_WIPER_STEP * 3.0f;     // 0.0375f (~4.5s full cycle)
    public static final double CR200J_WIPER_LIMIT = 0.85;
    private static final double CR200J_FAIRING_ANGLE_DEG = 50.0;

    private InterCarriageVisualEmitter() {}

    /** Emits CRH1A nose upper/lower covers + telescoping Scharfenberg coupler using exact authored pivots. */
    public static List<ModelPartRef> emitCrh1aHeadCoupler(Face facing, float openProgress, boolean includeArm) {
        Mat4 root = blockFacingTransform(facing);
        List<ModelPartRef> out = new ArrayList<>(4);
        Mat4 lower = root.mul(CouplerCoverKinematics.crh1LowerCoverTransform(CRH1A_LOWER_DELTA, openProgress));
        Mat4 upper = root.mul(CouplerCoverKinematics.crh1UpperCoverTransform(
                CRH1A_UPPER_DELTA, CRH1A_UPPER_PIVOT, CRH1A_UPPER_ANGLE_DEG, openProgress));
        addPart(out, CouplerRenderEmitter.CRH1_HEAD_COVER_LOWER, lower);
        addPart(out, CouplerRenderEmitter.CRH1_HEAD_COVER_UPPER, upper);
        if (includeArm) {
            addPart(out, CouplerRenderEmitter.CRH1_HEAD_COUPLER_REAR, root);
            Mat4 front = root.mul(CouplerCoverKinematics.crh1CouplerFrontTransform(CRH1A_ARM_ORIGIN, false, openProgress));
            addPart(out, CouplerRenderEmitter.CRH1_HEAD_COUPLER_FRONT, front);
        }
        return out;
    }

    /** Emits CR200J nose coupler left/right hinged fairings and two-stage windshield wiper verbatim from {@code CR200jFrontRenderer}. */
    public static List<ModelPartRef> emitCr200jHeadParts(Face facing, float counterFairing, float counterWindShield) {
        double headingRad = cr200jHeadingRad(facing);
        double fairingRad = Math.toRadians(CR200J_FAIRING_ANGLE_DEG * counterFairing);
        Mat4 fairingBase = Mat4.translation(0.5, -0.03, 0.5)
                .mul(Mat4.rotationY(headingRad))
                .mul(Mat4.translation(0.0, 0.0, 4.625));
        List<ModelPartRef> out = new ArrayList<>(4);
        addPartMaterial(out, CR200J_FAIRING_LEFT, "solid", fairingBase.mul(Mat4.rotationY(fairingRad)));
        addPartMaterial(out, CR200J_FAIRING_RIGHT, "solid", fairingBase.mul(Mat4.rotationY(-fairingRad)));

        double progress = Math.max(0.0, Math.min(1.0, counterWindShield));
        double angleDeg = 75.0 * (progress - 0.5);
        double angleRad = Math.toRadians(angleDeg);
        Mat4 wiperBase = Mat4.translation(0.5, 0.0, 0.5)
                .mul(Mat4.rotationY(headingRad))
                .mul(Mat4.translation(0.0, 2.3, 3.71))
                .mul(Mat4.rotationX(Math.toRadians(37.5)))
                .mul(Mat4.rotationY(Math.PI));
        addPartMaterial(out, CR200J_WIND_SHIELD_1, "solid", wiperBase.mul(Mat4.rotationY(angleRad)));
        Mat4 wiperBlade = wiperBase
                .mul(Mat4.translation(Math.sin(angleRad) * 0.9375, -0.05, Math.cos(angleRad) * 0.9375))
                .mul(Mat4.rotationY(Math.toRadians(20.0 * (progress - 0.5))));
        addPartMaterial(out, CR200J_WIND_SHIELD_2, "solid", wiperBlade);
        return out;
    }

    /** Convenience overload emitting CR200J fairings with wiper at centered rest position. */
    public static List<ModelPartRef> emitCr200jNoseFairings(Face facing, float openProgress) {
        return emitCr200jHeadParts(facing, openProgress, 0.5f);
    }

    private static double cr200jHeadingRad(Face facing) {
        // Verbatim -facing.getOpposite().toYRot() in radians (NORTH:0, EAST:-90, SOUTH:180, WEST:+90)
        return switch (facing == null ? Face.NORTH : facing) {
            case EAST -> -Math.PI * 0.5;
            case SOUTH -> Math.PI;
            case WEST -> Math.PI * 0.5;
            default -> 0.0;
        };
    }

    /**
     * Aims a moving coupler arm from {@code pivotInBody} toward {@code partnerContactInBody}
     * in carriage-body coordinates (strictly yaw-only, matching original {@code CouplerAngles.java}).
     */
    public static List<ModelPartRef> emitMovingCouplerArm(String couplerModelId, Vec pivotInBody,
                                                          Vec partnerContactInBody, float progress,
                                                          String mountedAdapterId) {
        return emitMovingCouplerArm(couplerModelId, pivotInBody, partnerContactInBody, progress, mountedAdapterId, progress);
    }

    public static List<ModelPartRef> emitMovingCouplerArm(String couplerModelId, Vec pivotInBody,
                                                          Vec partnerContactInBody, float progress,
                                                          String mountedAdapterId, float adapterKnuckleProgress) {
        Vec dir = partnerContactInBody.subtract(pivotInBody);
        double horiz = Math.hypot(dir.x(), dir.z());
        double yawRad = horiz > 1e-6 ? Math.atan2(-dir.x(), -dir.z()) : 0.0;
        Mat4 aim = Mat4.translation(pivotInBody).mul(Mat4.rotationY(yawRad));
        List<ModelPartRef> raw = CouplerRenderEmitter.emitMovingArm(couplerModelId, progress, mountedAdapterId, adapterKnuckleProgress);
        List<ModelPartRef> out = new ArrayList<>(raw.size());
        for (ModelPartRef p : raw) {
            RenderPose aimed = RenderPose.fromMat4(aim).compose(p.localPose());
            out.add(new ModelPartRef(p.geometryId(), p.materialId(), aimed, p.params()));
        }
        return out;
    }

    /**
     * Builds a real pleated 3D gangway bellows mesh deformed vertex-by-vertex and normal-by-normal
     * by {@link BellowsDeformation}, transformed into carriage-local space by {@code facing} and {@code anchorCell}.
     */
    public static ProceduralMeshSpec buildDeformedBellowsMesh(
            String geometryId, long revision, BellowsDeformation def, Face facing,
            double halfWidth, double lowerY, double upperY, double baseZ, double frontZ,
            double wallThickness, int argb) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(96);
        Mat4 frame = blockFacingTransform(facing);
        int ribs = 5;
        double dz = (frontZ - baseZ) / ribs;
        double pleatAmp = 0.032;

        // 4 corridor perimeter strips (left wall, right wall, top roof, bottom sill)
        for (int i = 0; i < ribs; i++) {
            double z0 = baseZ + dz * i;
            double z1 = baseZ + dz * (i + 1);
            double zMid = (z0 + z1) * 0.5;
            double p0 = (i % 2 == 0) ? 0.0 : pleatAmp;
            double p1 = (i % 2 == 0) ? pleatAmp : 0.0;

            // Left outer wall (x = 0.5 - halfWidth)
            double lx0 = 0.5 - halfWidth - p0, lx1 = 0.5 - halfWidth - p1;
            addDeformedQuad(tris, frame, def, 0,
                    new Vec(lx0, lowerY, z0), new Vec(lx0, upperY, z0),
                    new Vec(lx1, upperY, z1), new Vec(lx1, lowerY, z1),
                    new Vec(-1, 0, 0), argb);
            // Right outer wall (x = 0.5 + halfWidth)
            double rx0 = 0.5 + halfWidth + p0, rx1 = 0.5 + halfWidth + p1;
            addDeformedQuad(tris, frame, def, 1,
                    new Vec(rx0, upperY, z0), new Vec(rx0, lowerY, z0),
                    new Vec(rx1, lowerY, z1), new Vec(rx1, upperY, z1),
                    new Vec(1, 0, 0), argb);
            // Top roof strip (y = upperY)
            double ty0 = upperY + p0, ty1 = upperY + p1;
            addDeformedQuad(tris, frame, def, 2,
                    new Vec(0.5 - halfWidth, ty0, z0), new Vec(0.5 + halfWidth, ty0, z0),
                    new Vec(0.5 + halfWidth, ty1, z1), new Vec(0.5 - halfWidth, ty1, z1),
                    new Vec(0, 1, 0), argb);
            // Bottom sill strip (y = lowerY)
            double by0 = lowerY - p0 * 0.5, by1 = lowerY - p1 * 0.5;
            addDeformedQuad(tris, frame, def, 3,
                    new Vec(0.5 + halfWidth, by0, z0), new Vec(0.5 - halfWidth, by0, z0),
                    new Vec(0.5 - halfWidth, by1, z1), new Vec(0.5 + halfWidth, by1, z1),
                    new Vec(0, -1, 0), argb);

            // Inner corridor side walls (recessed by wallThickness)
            double ilx = 0.5 - halfWidth + wallThickness;
            double irx = 0.5 + halfWidth - wallThickness;
            double iy0 = lowerY + wallThickness, iy1 = upperY - wallThickness;
            if (ilx < irx && iy0 < iy1) {
                addDeformedQuad(tris, frame, def, 4,
                        new Vec(ilx, upperY, z0), new Vec(ilx, lowerY, z0),
                        new Vec(ilx, lowerY, z1), new Vec(ilx, upperY, z1),
                        new Vec(1, 0, 0), darkenArgb(argb, 0.72));
                addDeformedQuad(tris, frame, def, 5,
                        new Vec(irx, lowerY, z0), new Vec(irx, upperY, z0),
                        new Vec(irx, upperY, z1), new Vec(irx, lowerY, z1),
                        new Vec(-1, 0, 0), darkenArgb(argb, 0.72));
                // Subtle mid-rib crease highlight
                if (zMid != z0) {
                    addDeformedQuad(tris, frame, def, 6,
                            new Vec(0.5 + halfWidth - wallThickness, iy1, z0),
                            new Vec(0.5 - halfWidth + wallThickness, iy1, z0),
                            new Vec(0.5 - halfWidth + wallThickness, iy1, z1),
                            new Vec(0.5 + halfWidth - wallThickness, iy1, z1),
                            new Vec(0, -1, 0), darkenArgb(argb, 0.65));
                }
            }
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /**
     * Solves a hanging inter-carriage cable via {@link CableDeformation#solve} from a {@link BuiltinCableShapes}
     * rest shape and builds a smooth 4-sided tubular 3D {@link ProceduralMeshSpec}.
     */
    public static ProceduralMeshSpec buildDeformedCableMesh(
            String geometryId, long revision, CableDeformation.RestShape rest, Face facing,
            BellowsDeformation.PartnerMount partnerMount, int argb) {
        CableDeformation.Endpoint start = rest.start();
        CableDeformation.Endpoint end;
        if (partnerMount != null) {
            Vec pPos = partnerMount.transform(rest.end().position());
            Quat pRot = partnerMount.rotation().normalize();
            end = new CableDeformation.Endpoint(pPos, pRot.rotate(rest.end().tangent()), pRot.rotate(rest.end().up()));
        } else {
            end = rest.end();
        }
        CableDeformation solved = CableDeformation.solve(rest, start, end, rest.sagDirection());
        Mat4 frame = blockFacingTransform(facing);

        // Build tubular rings along the solved cable spline via solved.center(f)
        int samples = 12;
        double radius = 0.028;
        int sides = 4;
        Vec[] centers = new Vec[samples + 1];
        for (int i = 0; i <= samples; i++) {
            centers[i] = solved.center((double) i / samples);
        }
        Vec[][] rings = new Vec[samples + 1][sides];
        Vec[][] norms = new Vec[samples + 1][sides];
        for (int i = 0; i <= samples; i++) {
            Vec center = centers[i];
            Vec tang = unit(i < samples ? centers[i + 1].subtract(center) : center.subtract(centers[i - 1]),
                    new Vec(0, 0, -1));
            Vec refUp = Math.abs(tang.y()) > 0.9 ? new Vec(1, 0, 0) : new Vec(0, 1, 0);
            Vec e1 = unit(tang.cross(refUp), new Vec(1, 0, 0)).scale(radius);
            Vec e2 = unit(e1.cross(tang), new Vec(0, 1, 0)).scale(radius);
            for (int s = 0; s < sides; s++) {
                double a = (Math.PI * 2.0 * s) / sides;
                Vec off = e1.scale(Math.cos(a)).add(e2.scale(Math.sin(a)));
                Vec worldLocal = transformPoint(frame, center.add(off));
                Vec n = transformNormal(frame, unit(off, new Vec(0, 1, 0)));
                rings[i][s] = worldLocal;
                norms[i][s] = n;
            }
        }

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(samples * sides * 2);
        for (int i = 0; i < samples; i++) {
            for (int s = 0; s < sides; s++) {
                int ns = (s + 1) % sides;
                Vec a = rings[i][s], b = rings[i][ns], c = rings[i + 1][ns], d = rings[i + 1][s];
                Vec na = norms[i][s], nb = norms[i][ns], nc = norms[i + 1][ns], nd = norms[i + 1][s];
                tris.add(new ProceduralMeshSpec.Tri(s,
                        a.x(), a.y(), a.z(), na.x(), na.y(), na.z(), 0, 0,
                        b.x(), b.y(), b.z(), nb.x(), nb.y(), nb.z(), 1, 0,
                        c.x(), c.y(), c.z(), nc.x(), nc.y(), nc.z(), 1, 1,
                        "solid", argb, false));
                tris.add(new ProceduralMeshSpec.Tri(s,
                        a.x(), a.y(), a.z(), na.x(), na.y(), na.z(), 0, 0,
                        c.x(), c.y(), c.z(), nc.x(), nc.y(), nc.z(), 1, 1,
                        d.x(), d.y(), d.z(), nd.x(), nd.y(), nd.z(), 0, 1,
                        "solid", argb, false));
            }
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Exact per-head exterior lamp positions in block-local NORTH space for all 7 rolling-stock heads. */
    public enum HeadLightProfile {
        CRH1A(new Vec(-0.75, 1.35, -2.55), new Vec(1.75, 1.35, -2.55), new Vec(0, 0, -1)),
        CRH2A(new Vec(-0.65, 1.45, -7.85), new Vec(1.65, 1.45, -7.85), new Vec(0, 0, -1)),
        CR200J(new Vec(-0.65, 1.45, 4.45), new Vec(1.65, 1.45, 4.45), new Vec(0, 0, 1)),
        SS7D(new Vec(-0.70, 1.35, -1.75), new Vec(1.70, 1.35, -1.75), new Vec(0, 0, -1)),
        DF11G(new Vec(-0.70, 1.40, -1.75), new Vec(1.70, 1.40, -1.75), new Vec(0, 0, -1)),
        HXD3D(new Vec(-0.70, 1.40, -1.75), new Vec(1.70, 1.40, -1.75), new Vec(0, 0, -1)),
        QJ(new Vec(-0.55, 1.25, -1.65), new Vec(1.55, 1.25, -1.65), new Vec(0, 0, -1));

        private final Vec leftLamp;
        private final Vec rightLamp;
        private final Vec localOutward;

        HeadLightProfile(Vec leftLamp, Vec rightLamp, Vec localOutward) {
            this.leftLamp = leftLamp;
            this.rightLamp = rightLamp;
            this.localOutward = localOutward;
        }

        public Vec leftLamp() { return leftLamp; }
        public Vec rightLamp() { return rightLamp; }
        public Vec localOutward() { return localOutward; }

        public static HeadLightProfile forBlockPath(String path) {
            if (path == null) return SS7D;
            return switch (path) {
                case "crh1a_head" -> CRH1A;
                case "crh2a_head", "crh2a_physical_head" -> CRH2A;
                case "cr200j_front" -> CR200J;
                case "df11g_front2" -> DF11G;
                case "hxd3d_front" -> HXD3D;
                case "qj_pot_carcass" -> QJ;
                default -> SS7D;
            };
        }
    }

    /**
     * Determines whether a head block on a consist is leading forward by comparing its outward nose vector
     * in carriage-local / world coordinates against actual consist travel direction.
     */
    public static boolean isHeadLeading(String headPath, Face blockFacing, double travelSign,
                                        Quat carriageWorldRot, Vec worldVelocity) {
        HeadLightProfile profile = HeadLightProfile.forBlockPath(headPath);
        Vec localDir = transformNormal(blockFacingTransform(blockFacing), profile.localOutward());
        if (worldVelocity != null && carriageWorldRot != null) {
            double spd = Math.hypot(worldVelocity.x(), worldVelocity.z());
            if (spd > 1e-3) {
                Vec worldDir = carriageWorldRot.normalize().rotate(localDir);
                return (worldDir.x() * worldVelocity.x() + worldDir.z() * worldVelocity.z()) >= 0.0;
            }
        }
        // Stationary / no-velocity fallback: compare local nose Z axis against canonical forward (-Z) * travelSign
        double forwardZ = travelSign >= 0.0 ? -1.0 : 1.0;
        return localDir.z() * forwardZ >= 0.0;
    }

    /** Backward-compatible overload defaulting to SS7D/generic nose lamp positions. */
    public static List<LightSubmission> emitHeadAndTailLights(long baseLightId, long ownerGroupId,
                                                              Cell cell, Face facing, boolean forwardLead) {
        return emitHeadAndTailLights(baseLightId, ownerGroupId, "ss7d_head", cell, facing, forwardLead);
    }

    /**
     * Emits supported Channel E dynamic point lights attached cleanly to {@code ownerGroupId}
     * (never fake attachment IDs 1L/2L and never unsupported SPOT kind) at exact per-head nose lamp positions.
     */
    public static List<LightSubmission> emitHeadAndTailLights(long baseLightId, long ownerGroupId,
                                                              String headPath, Cell cell, Face facing,
                                                              boolean forwardLead) {
        HeadLightProfile profile = HeadLightProfile.forBlockPath(headPath);
        Mat4 frame = blockFacingTransform(facing);
        Vec leftLocal = transformPoint(frame, profile.leftLamp()).add(new Vec(cell.x(), cell.y(), cell.z()));
        Vec rightLocal = transformPoint(frame, profile.rightLamp()).add(new Vec(cell.x(), cell.y(), cell.z()));

        if (forwardLead) {
            Vec warmWhite = new Vec(1.0, 0.94, 0.80);
            if (profile == HeadLightProfile.QJ) {
                Vec topLamp = transformPoint(frame, new Vec(0.5, 2.85, -1.65)).add(new Vec(cell.x(), cell.y(), cell.z()));
                return List.of(
                        LightSubmission.point(baseLightId, ownerGroupId, ownerGroupId, topLamp, warmWhite, 14.0, 24.0, true),
                        LightSubmission.point(baseLightId + 1L, ownerGroupId, ownerGroupId, leftLocal, warmWhite, 8.0, 16.0, true),
                        LightSubmission.point(baseLightId + 2L, ownerGroupId, ownerGroupId, rightLocal, warmWhite, 8.0, 16.0, true));
            }
            return List.of(
                    LightSubmission.point(baseLightId, ownerGroupId, ownerGroupId, leftLocal, warmWhite, 12.0, 22.0, true),
                    LightSubmission.point(baseLightId + 1L, ownerGroupId, ownerGroupId, rightLocal, warmWhite, 12.0, 22.0, true));
        }
        Vec tailRed = new Vec(1.0, 0.08, 0.05);
        return List.of(
                LightSubmission.point(baseLightId, ownerGroupId, ownerGroupId, leftLocal, tailRed, 4.5, 9.0, true),
                LightSubmission.point(baseLightId + 1L, ownerGroupId, ownerGroupId, rightLocal, tailRed, 4.5, 9.0, true));
    }

    public static Mat4 blockFacingTransform(Face facing) {
        double yaw = switch (facing) {
            case EAST -> -90.0;
            case SOUTH -> 180.0;
            case WEST -> 90.0;
            default -> 0.0;
        };
        return Mat4.translation(0.5, 0.5, 0.5)
                .mul(Mat4.rotationY(Math.toRadians(yaw)))
                .mul(Mat4.translation(-0.5, -0.5, -0.5));
    }

    private static void addPart(List<ModelPartRef> out, String modelPath, Mat4 localMatrix) {
        addPartMaterial(out, modelPath, "cutout", localMatrix);
    }

    private static void addPartMaterial(List<ModelPartRef> out, String modelPath, String materialId, Mat4 localMatrix) {
        out.add(new ModelPartRef(modelPath, materialId, RenderPose.fromMat4(localMatrix), InstanceParams.DEFAULT));
    }

    private static Vec unit(Vec v, Vec fallback) {
        double len = v.length();
        return len > 1e-9 ? v.scale(1.0 / len) : fallback;
    }

    private static void addDeformedQuad(List<ProceduralMeshSpec.Tri> tris, Mat4 frame, BellowsDeformation def,
                                        int faceId, Vec v0, Vec v1, Vec v2, Vec v3, Vec restNormal, int argb) {
        Vec a = transformPoint(frame, def.deformVertex(v0));
        Vec b = transformPoint(frame, def.deformVertex(v1));
        Vec c = transformPoint(frame, def.deformVertex(v2));
        Vec d = transformPoint(frame, def.deformVertex(v3));
        Vec na = transformNormal(frame, def.deformNormal(v0, restNormal));
        Vec nb = transformNormal(frame, def.deformNormal(v1, restNormal));
        Vec nc = transformNormal(frame, def.deformNormal(v2, restNormal));
        Vec nd = transformNormal(frame, def.deformNormal(v3, restNormal));
        tris.add(new ProceduralMeshSpec.Tri(faceId,
                a.x(), a.y(), a.z(), na.x(), na.y(), na.z(), 0, 0,
                b.x(), b.y(), b.z(), nb.x(), nb.y(), nb.z(), 0, 1,
                c.x(), c.y(), c.z(), nc.x(), nc.y(), nc.z(), 1, 1,
                "solid", argb, false));
        tris.add(new ProceduralMeshSpec.Tri(faceId,
                a.x(), a.y(), a.z(), na.x(), na.y(), na.z(), 0, 0,
                c.x(), c.y(), c.z(), nc.x(), nc.y(), nc.z(), 1, 1,
                d.x(), d.y(), d.z(), nd.x(), nd.y(), nd.z(), 1, 0,
                "solid", argb, false));
    }

    private static Vec transformPoint(Mat4 m, Vec v) {
        return new Vec(
                m.get(0, 0) * v.x() + m.get(0, 1) * v.y() + m.get(0, 2) * v.z() + m.get(0, 3),
                m.get(1, 0) * v.x() + m.get(1, 1) * v.y() + m.get(1, 2) * v.z() + m.get(1, 3),
                m.get(2, 0) * v.x() + m.get(2, 1) * v.y() + m.get(2, 2) * v.z() + m.get(2, 3));
    }

    private static Vec transformNormal(Mat4 m, Vec n) {
        double x = m.get(0, 0) * n.x() + m.get(0, 1) * n.y() + m.get(0, 2) * n.z();
        double y = m.get(1, 0) * n.x() + m.get(1, 1) * n.y() + m.get(1, 2) * n.z();
        double z = m.get(2, 0) * n.x() + m.get(2, 1) * n.y() + m.get(2, 2) * n.z();
        double len = Math.hypot(Math.hypot(x, y), z);
        return len > 1e-9 ? new Vec(x / len, y / len, z / len) : n;
    }

    private static int darkenArgb(int argb, double factor) {
        int a = (argb >>> 24) & 0xFF;
        int r = (int) Math.round(((argb >>> 16) & 0xFF) * factor);
        int g = (int) Math.round(((argb >>> 8) & 0xFF) * factor);
        int b = (int) Math.round((argb & 0xFF) * factor);
        return (a << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }
}
