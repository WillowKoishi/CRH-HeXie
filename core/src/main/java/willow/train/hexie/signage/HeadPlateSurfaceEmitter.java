package willow.train.hexie.signage;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.VectorTextSurface.ImagePrimitive;
import willow.train.hexie.render.VectorTextSurface.RectPrimitive;
import willow.train.hexie.render.VectorTextSurface.TextAlign;
import willow.train.hexie.render.VectorTextSurface.TextRun;

/**
 * Pure-Java API-6 Channel B ({@link VectorTextSurface}) emitter for rolling-stock head number
 * plates and 25G DC600V end-face markings, migrated verbatim from {@code H:\hexie}:
 * <ul>
 *   <li><b>CRH2A nose/head number plate</b> ({@code HeadNumberRenderer.java}, {@code MarkingGroups.java:790-823}):
 *       authored 4-triangle tapered lower side panel projection on both left and right sides,
 *       door-edge anchored at {@code Z = -2.4}, bottom anchored at {@code Y = 1.15},
 *       {@code hexie:head_number} metrics via {@link SignTypography#metrics()} ({@code D3-17});</li>
 *   <li><b>SS7D electric locomotive 3-plate lettering</b> ({@code SS7DPlateLettering.java},
 *       {@code ss7d_head_geometry.json}): front nose + left/right side plates, 3-span
 *       {@code "SS"} + 55% subscript {@code "7D"} + 4-digit unit number, raised relief vs body-painted
 *       side lettering, depot inscription ({@code Y = 1.4}), and cab-end mark {@code "I"/"II"}
 *       ({@code Y = 1.1125, Z - 0.203125});</li>
 *   <li><b>25G DC600V end-face markings &amp; emblem</b> ({@code Carriage25EndFaceMarkingsRenderer.java}):
 *       dual 180°-rotated planes ({@code Z = -0.178} electrical box + {@code Z = -0.058} main wall),
 *       red stencil ink ({@code 0xB82820}), {@code "xxx"} blank placeholders, tintable
 *       {@code railway_emblem.png}, 5 basic parameter rows, bordered 5-row {@code A1..A5} repair table,
 *       4 socket captions, 4 {@code DC600V} power labels, and dual bottom corner end numbers.</li>
 * </ul>
 *
 * <p>Intentionally omits CR200J head plates (original {@code H:\hexie} {@code CR200jFrontRenderer}
 * has no head number plates). Zero Minecraft, NeoForge, JOML, AWT, or Gson dependencies.
 */
public final class HeadPlateSurfaceEmitter {
    /** Partial model ID for SS7D raised side relief plates (used when unit number {@code <= 0002}). */
    public static final String SS7D_SIDE_PLATES_MODEL = "hexie:block/locos/ss7d/head/side_plates";

    /** Exact SS7D white relief-plate lettering color ({@code SS7DPlateLettering.PLATE_LETTERING}). */
    public static final int SS7D_PLATE_LETTERING = 0xFFF8F7F3;
    /** Exact SS7D red body-painted lettering color for side plates when {@code !sidePlates}. */
    public static final int SS7D_BODY_LETTERING = 0xFF9E1818;

    /** Exact CRH2A head-number dimensions &amp; anchors ({@code HeadNumberRenderer.java:22-25}). */
    public static final float CRH2A_NUMBER_WIDTH = 0.88f;
    public static final float CRH2A_NUMBER_HEIGHT = 0.132f;
    public static final float CRH2A_NUMBER_BOTTOM = 1.15f;
    public static final float CRH2A_NUMBER_DOOR_EDGE_Z = -2.4f;
    public static final int CRH2A_NUMBER_COLOR = 0xFF000000 | SignTypography.EMU_DARK;

    /** Exact authored CRH2A lower side panel triangles from {@code HeadNumberRenderer.java:28-33}. */
    private static final double[][][] CRH2A_NUMBER_PANELS = {
            {{2.15, 1.3625, -3.0}, {2.1875, 1.3625, -2.0}, {2.1875, 1.0, -2.0}},
            {{2.15, 1.3625, -3.0}, {2.1875, 1.0, -2.0}, {2.1875, 1.0, -3.0}},
            {{2.109375, 1.33125, -4.0}, {2.15, 1.3625, -3.0}, {2.1875, 1.0, -3.0}},
            {{2.109375, 1.33125, -4.0}, {2.1875, 1.0, -3.0}, {2.1875, 1.0, -4.0}}
    };

    /** Pure-Java representation of one authored SS7D plate from {@code data/hexie/ss7d_head_geometry.json}. */
    public record Ss7dPlateSpec(
            Vec center,
            Vec printedCenter,
            Vec right,
            Vec normal,
            float width,
            float height
    ) {
        public Ss7dPlateSpec {
            Objects.requireNonNull(center, "center");
            Objects.requireNonNull(printedCenter, "printedCenter");
            Objects.requireNonNull(right, "right");
            Objects.requireNonNull(normal, "normal");
        }

        public boolean isSide() {
            return Math.abs(normal.x()) > 0.9;
        }

        public Vec surface(boolean sidePlates) {
            return isSide() && !sidePlates ? printedCenter : center;
        }
    }

    /** Exact 3 authored SS7D locomotive plates verbatim from {@code data/hexie/ss7d_head_geometry.json:30-103}. */
    public static final List<Ss7dPlateSpec> SS7D_PLATES = List.of(
            // Plate 0: Right (+X) side plate
            new Ss7dPlateSpec(
                    new Vec(2.09575, 1.875, -0.15625),
                    new Vec(2.0645, 1.875, -0.15625),
                    new Vec(0.0, 0.0, -1.0),
                    new Vec(1.0, 0.0, 0.0),
                    0.5625f,
                    0.1640625f
            ),
            // Plate 1: Left (-X) side plate
            new Ss7dPlateSpec(
                    new Vec(-1.09575, 1.875, -0.15625),
                    new Vec(-1.0645, 1.875, -0.15625),
                    new Vec(0.0, 0.0, 1.0),
                    new Vec(-1.0, 0.0, 0.0),
                    0.5625f,
                    0.1640625f
            ),
            // Plate 2: Front (-Z) nose plate
            new Ss7dPlateSpec(
                    new Vec(0.5, 0.875, -1.1895),
                    new Vec(0.5, 0.875, -1.1895),
                    new Vec(-1.0, 0.0, 0.0),
                    new Vec(0.0, 0.0, -1.0),
                    0.75f,
                    0.21875f
            )
    );

    /** Exact 25G DC600V end-face stencil constants ({@code Carriage25EndFaceMarkingsRenderer.java:26-35}). */
    public static final int RED_25G_TEXT = 0xFF000000 | SignDataModels.EndFace25gMarkings.DEFAULT_RED;
    private static final double BOX_SURFACE_Z = -0.178;
    private static final double WALL_SURFACE_Z = -0.058;
    private static final String[] BOX_RIGHT_COL = {"电", "化", "区", "段"};
    private static final String[] BOX_LEFT_COL = {"严", "禁", "攀", "登"};
    private static final String[] PARAM_LABELS_25G = {"定员", "自重", "载重", "全长", "换长"};
    private static final String[] REPAIR_LABELS_25G = {"A1", "A2", "A3", "A4", "A5"};

    private HeadPlateSurfaceEmitter() {}

    // =========================================================================
    // 1. CRH2A Head Number Plates (tapered 4-triangle lower side panels)
    // =========================================================================

    /** Evaluates the authored right-side (+X) tapered lower panel X coordinate at {@code (y, z)} in NORTH space. */
    public static double crh2aSurfaceX(double y, double z) {
        for (double[][] t : CRH2A_NUMBER_PANELS) {
            double[] a = t[0];
            double[] b = t[1];
            double[] c = t[2];
            double d = (b[1] - a[1]) * (c[2] - a[2]) - (c[1] - a[1]) * (b[2] - a[2]);
            double u = ((y - a[1]) * (c[2] - a[2]) - (c[1] - a[1]) * (z - a[2])) / d;
            double v = ((b[1] - a[1]) * (z - a[2]) - (y - a[1]) * (b[2] - a[2])) / d;
            if (u >= -1e-6 && v >= -1e-6 && u + v <= 1.000001) {
                return a[0] + u * (b[0] - a[0]) + v * (c[0] - a[0]);
            }
        }
        return 2.1875;
    }

    /** Emits CRH2A head number surfaces on both lower side panels directly into {@code builder}. */
    public static void emitCrh2aHeadNumber(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            String headNumber
    ) {
        Objects.requireNonNull(builder, "builder");
        for (VectorTextSurface surface : buildCrh2aHeadNumberSurfaces(
                idPrefix, ownerGroupId, rev, cell, face, headNumber)) {
            builder.addVectorTextSurface(surface);
        }
    }

    /** Emits CRH2A head number surfaces from strong-typed {@link SignDataModels.HeadNumberPlate}. */
    public static void emitCrh2aHeadNumber(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            SignDataModels.HeadNumberPlate plate
    ) {
        Objects.requireNonNull(builder, "builder");
        if (plate == null || plate.isEmpty()) return;
        for (VectorTextSurface surface : buildCrh2aHeadNumberSurfaces(
                idPrefix, ownerGroupId, rev, cell, face, plate)) {
            builder.addVectorTextSurface(surface);
        }
    }

    /** Emits CRH2A head number surfaces from Z0 {@link HeadCellData.Crh2Head} payload. */
    public static void emitCrh2aHeadNumber(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            HeadCellData.Crh2Head head
    ) {
        Objects.requireNonNull(builder, "builder");
        if (head == null || head.number().isBlank()) return;
        emitCrh2aHeadNumber(builder, idPrefix, ownerGroupId, rev, cell, face, head.number());
    }

    /** Builds the 2 (left + right) CRH2A lower side panel head-number {@link VectorTextSurface}s. */
    public static List<VectorTextSurface> buildCrh2aHeadNumberSurfaces(
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            String headNumber
    ) {
        return buildCrh2aHeadNumberSurfaces(idPrefix, ownerGroupId, rev, cell, face,
                headNumber, CRH2A_NUMBER_COLOR);
    }

    /** Builds the 2 CRH2A head-number surfaces from {@link SignDataModels.HeadNumberPlate}. */
    public static List<VectorTextSurface> buildCrh2aHeadNumberSurfaces(
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            SignDataModels.HeadNumberPlate plate
    ) {
        if (plate == null || plate.isEmpty()) return List.of();
        int argb = 0xFF000000 | (plate.colorRgb() & 0xFFFFFF);
        return buildCrh2aHeadNumberSurfaces(idPrefix, ownerGroupId, rev, cell, face,
                plate.headNumber(), argb);
    }

    private static List<VectorTextSurface> buildCrh2aHeadNumberSurfaces(
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            String headNumber,
            int colorArgb
    ) {
        String clean = SignTypography.clean(headNumber, SignTypography.MAX_HEAD_NUMBER);
        if (clean.isBlank()) return List.of();

        // D3-17: use authentic hexie:head_number ink metrics (matching HeadNumberRenderer.java:61-64)
        SignMetricsProvider.InkMetrics metrics = SignTypography.metrics().inkMetrics(
                SignageSurfaceEmitter.FONT_HEAD_NUMBER, clean, CRH2A_NUMBER_HEIGHT, CRH2A_NUMBER_WIDTH);
        float inkWidth = metrics.width() > 0.0f
                ? Math.min(CRH2A_NUMBER_WIDTH, metrics.width())
                : CRH2A_NUMBER_WIDTH;
        float inkHeight = metrics.height() > 0.0f
                ? Math.min(CRH2A_NUMBER_HEIGHT, metrics.height())
                : CRH2A_NUMBER_HEIGHT;

        double centerZ = CRH2A_NUMBER_DOOR_EDGE_Z - inkWidth * 0.5;
        double centerY = CRH2A_NUMBER_BOTTOM + inkHeight * 0.5;
        double spanZ = Math.max(0.25, inkWidth + 0.04);
        double physH = CRH2A_NUMBER_HEIGHT * 1.20;
        double halfZ = spanZ * 0.5;
        double halfY = Math.max(0.01, inkHeight * 0.5);

        // Sample the authored 4-triangle CRH2A lower side panel (center, edges, & corners across z=-3 fold)
        double xCenter = crh2aSurfaceX(centerY, centerZ);
        double xFront = crh2aSurfaceX(centerY, centerZ - halfZ);
        double xBack = crh2aSurfaceX(centerY, centerZ + halfZ);
        double xTop = crh2aSurfaceX(centerY + halfY, centerZ);
        double xBot = crh2aSurfaceX(centerY - halfY, centerZ);
        double xMaxSample = xCenter;
        double[] sampleYs = {centerY - halfY, centerY, centerY + halfY};
        double[] sampleZs = {centerZ - halfZ, centerZ, centerZ + halfZ};
        for (double sy : sampleYs) {
            for (double sz : sampleZs) {
                xMaxSample = Math.max(xMaxSample, crh2aSurfaceX(sy, sz));
            }
        }
        // Keep full surface at least 2.5-3.0 mm proud of the tapered panel across any fold
        double proudOffset = Math.max(0.003, (xMaxSample - xCenter) * 0.5 + 0.003);

        RenderPose blockBase = SignageSurfaceEmitter.blockFacingPose(cell, face);
        int canH = 64;
        int canW = Math.max(64, Math.min(512, (int) Math.round((spanZ / physH) * canH)));
        float inkPxH = (float) Math.max(6.0, (inkHeight / physH) * canH);
        float topPx = (canH - inkPxH) * 0.5f;
        float maxPxW = (float) Math.max(16.0, Math.min(canW - 2.0, (inkWidth / spanZ) * canW));
        TextRun run = TextRun.signUniform(
                clean, SignageSurfaceEmitter.FONT_HEAD_NUMBER,
                canW * 0.5f, topPx, inkPxH, colorArgb, TextAlign.CENTER, maxPxW);

        List<VectorTextSurface> out = new ArrayList<>(2);
        for (int side : new int[]{-1, 1}) {
            // Right (+X): +U toward -Z (nose), +V toward +Y (up), +N outward (+X)
            // Left  (-X): +U toward +Z (door), +V toward +Y (up), +N outward (-X)
            Vec rVec = normalize(side > 0
                    ? new Vec(xFront - xBack, 0.0, -spanZ)
                    : new Vec(-(xBack - xFront), 0.0, spanZ));
            Vec uVec = normalize(new Vec(side * (xTop - xBot), inkHeight, 0.0));
            Vec nVec = normalize(rVec.cross(uVec));
            if (nVec.x() * side < 0.0) {
                nVec = nVec.scale(-1.0);
            }
            uVec = normalize(nVec.cross(rVec));

            double baseX = side > 0 ? xCenter : (1.0 - xCenter);
            double px = baseX + nVec.x() * proudOffset;
            double py = centerY + nVec.y() * proudOffset;
            double pz = centerZ + nVec.z() * proudOffset;
            Mat4 surfMat = Mat4.fromAffineRows(
                    rVec.x(), uVec.x(), nVec.x(), px,
                    rVec.y(), uVec.y(), nVec.y(), py,
                    rVec.z(), uVec.z(), nVec.z(), pz);
            RenderPose sidePose = blockBase.compose(RenderPose.fromMat4(surfMat));
            out.add(new VectorTextSurface(
                    idPrefix + (side > 0 ? "_r" : "_l"), ownerGroupId, rev, sidePose,
                    spanZ, physH, canW, canH,
                    0x00000000, false, List.of(), List.of(), List.of(run), List.of(), List.of()));
        }
        return List.copyOf(out);
    }

    private static Vec normalize(Vec v) {
        double len = v.length();
        return len > 1e-12 ? v.scale(1.0 / len) : Vec.ZERO;
    }

    // =========================================================================
    // 2. SS7D Locomotive 3-Plate Lettering, Depot Inscription & End Mark
    // =========================================================================

    /**
     * Emits all 3 SS7D number plates (front + left/right sides), optional side depot inscriptions,
     * and side cab-end marks ({@code "I"/"II"}) directly into {@code builder}.
     */
    public static void emitSs7dNumberPlates(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            SignDataModels.Ss7dNumberPlate data,
            boolean sidePlates
    ) {
        Objects.requireNonNull(builder, "builder");
        for (VectorTextSurface surface : buildSs7dNumberPlateSurfaces(
                idPrefix, ownerGroupId, rev, cell, face, data, sidePlates)) {
            builder.addVectorTextSurface(surface);
        }
    }

    /** Convenience overload automatically resolving {@code sidePlates = data.hasSidePlates()}. */
    public static void emitSs7dNumberPlates(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            SignDataModels.Ss7dNumberPlate data
    ) {
        SignDataModels.Ss7dNumberPlate safe = data == null ? SignDataModels.Ss7dNumberPlate.DEFAULT : data;
        emitSs7dNumberPlates(builder, idPrefix, ownerGroupId, rev, cell, face, safe, safe.hasSidePlates());
    }

    /** Emits SS7D plates directly from Z0 {@link HeadCellData.Ss7dHead} payload. */
    public static void emitSs7dNumberPlates(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            HeadCellData.Ss7dHead head
    ) {
        Objects.requireNonNull(builder, "builder");
        HeadCellData.Ss7dHead safe = head == null ? HeadCellData.Ss7dHead.DEFAULT : head;
        emitSs7dNumberPlates(builder, idPrefix, ownerGroupId, rev, cell, face,
                safe.digits(), safe.depotLabel(), safe.endLabel(), safe.depotVisible(), safe.hasSidePlates());
    }

    /** Raw-field overload matching legacy {@code PackHeadCollisionGeometry.emitSs7dPlateSurfaces}. */
    public static void emitSs7dNumberPlates(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            String digits,
            String depotLabel,
            String endLabel,
            boolean depotVisible,
            boolean sidePlates
    ) {
        Objects.requireNonNull(builder, "builder");
        for (VectorTextSurface surface : buildSs7dNumberPlateSurfaces(
                idPrefix, ownerGroupId, rev, cell, face,
                digits, depotLabel, endLabel, depotVisible, sidePlates)) {
            builder.addVectorTextSurface(surface);
        }
    }

    /** Builds all SS7D number plate, depot, and cab-end surfaces from {@link SignDataModels.Ss7dNumberPlate}. */
    public static List<VectorTextSurface> buildSs7dNumberPlateSurfaces(
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            SignDataModels.Ss7dNumberPlate data,
            boolean sidePlates
    ) {
        SignDataModels.Ss7dNumberPlate safe = data == null ? SignDataModels.Ss7dNumberPlate.DEFAULT : data;
        return buildSs7dNumberPlateSurfaces(idPrefix, ownerGroupId, rev, cell, face,
                safe.digits(), safe.depotLabel(), safe.endLabel(), safe.depotVisible(), sidePlates);
    }

    /** Builds all SS7D number plate, depot, and cab-end surfaces verbatim to {@code SS7DPlateLettering.java}. */
    public static List<VectorTextSurface> buildSs7dNumberPlateSurfaces(
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            String digits,
            String depotLabel,
            String endLabel,
            boolean depotVisible,
            boolean sidePlates
    ) {
        String safeDigits = digits == null || digits.isBlank()
                ? SignDataModels.Ss7dNumberPlate.DEFAULT_DIGITS
                : digits.trim();
        RenderPose blockBase = SignageSurfaceEmitter.blockFacingPose(cell, face);
        List<VectorTextSurface> out = new ArrayList<>(7);

        final int plateCanH = 64;
        final float fullH = plateCanH;
        final float bottomY = plateCanH;
        final int depotCanW = 256;
        final int depotCanH = 60;
        final int endCanW = 64;
        final int endCanH = 50;

        for (int i = 0; i < SS7D_PLATES.size(); i++) {
            Ss7dPlateSpec plate = SS7D_PLATES.get(i);
            Vec center = plate.surface(sidePlates);
            double yawRad = Math.atan2(plate.normal().x(), plate.normal().z());
            RenderPose platePose = blockBase.compose(RenderPose.fromMat4(
                    Mat4.translation(center.x(), center.y(), center.z()).mul(Mat4.rotationY(yawRad))));
            int color = plate.isSide() && !sidePlates ? SS7D_BODY_LETTERING : SS7D_PLATE_LETTERING;
            float w = plate.width() * 0.94f;
            float h = plate.height() * 0.90f;
            int plateCanW = Math.max(64, (int) Math.round(plateCanH * (w / h)));

            // Exact SS7DPlateLettering.java:29-40 spans & D3-17 metrics-backed bottom anchoring:
            // "SS"   : [-0.500 .. -0.225] (width 0.275), full height
            // "7D"   : [-0.222 .. -0.062] (width 0.160), 55% height subscript, bottom-aligned
            // digits : [-0.058 .. +0.500] (width 0.558), full height
            List<TextRun> plateRuns = List.of(
                    buildSs7dPlateSpan("SS", 0.0f + 0.275f * 0.5f, 0.275f, 1.0f,
                            w, h, plateCanW, fullH, bottomY, color),
                    buildSs7dPlateSpan("7D", 0.5f - 0.222f + 0.16f * 0.5f, 0.16f, 0.55f,
                            w, h, plateCanW, fullH, bottomY, color),
                    buildSs7dPlateSpan(safeDigits, 0.5f - 0.058f + 0.558f * 0.5f, 0.558f, 1.0f,
                            w, h, plateCanW, fullH, bottomY, color)
            );
            out.add(new VectorTextSurface(
                    idPrefix + "_p" + i, ownerGroupId, rev, platePose, w, h, plateCanW, plateCanH,
                    0x00000000, false, List.of(), List.of(), plateRuns, List.of(), List.of()));

            if (plate.isSide()) {
                Vec side = plate.printedCenter();
                if (depotVisible && depotLabel != null && !depotLabel.isBlank()) {
                    String trimmedDepot = depotLabel.trim();
                    RenderPose depotPose = blockBase.compose(RenderPose.fromMat4(
                            Mat4.translation(side.x(), 1.4, side.z()).mul(Mat4.rotationY(yawRad))));
                    float fittedH = SignTypography.metrics().measureHeight(
                            SignageSurfaceEmitter.FONT_SS7D_DEPOT, trimmedDepot, 0.15f, 0.64f);
                    float effH = fittedH > 0.0f ? Math.min(0.15f, fittedH) : 0.15f;
                    float pxH = Math.max(6.0f, (effH / 0.15f) * depotCanH);
                    float topY = (depotCanH - pxH) * 0.5f;
                    TextRun depRun = TextRun.signUniform(
                            trimmedDepot, SignageSurfaceEmitter.FONT_SS7D_DEPOT,
                            depotCanW * 0.5f, topY, pxH, SS7D_PLATE_LETTERING, TextAlign.CENTER, (float) depotCanW);
                    out.add(new VectorTextSurface(
                            idPrefix + "_d" + i, ownerGroupId, rev, depotPose, 0.64, 0.15, depotCanW, depotCanH,
                            0x00000000, false, List.of(), List.of(), List.of(depRun), List.of(), List.of()));
                }
                if (endLabel != null && !endLabel.isBlank()) {
                    String trimmedEnd = endLabel.trim();
                    RenderPose endPose = blockBase.compose(RenderPose.fromMat4(
                            Mat4.translation(side.x(), 1.1125, side.z() - 0.203125).mul(Mat4.rotationY(yawRad))));
                    float fittedH = SignTypography.metrics().measureHeight(
                            SignageSurfaceEmitter.FONT_SS7D_DEPOT, trimmedEnd, 0.11f, 0.14f);
                    float effH = fittedH > 0.0f ? Math.min(0.11f, fittedH) : 0.11f;
                    float pxH = Math.max(6.0f, (effH / 0.11f) * endCanH);
                    float topY = (endCanH - pxH) * 0.5f;
                    TextRun endRun = TextRun.signUniform(
                            trimmedEnd, SignageSurfaceEmitter.FONT_SS7D_DEPOT,
                            endCanW * 0.5f, topY, pxH, SS7D_PLATE_LETTERING, TextAlign.CENTER, (float) endCanW);
                    out.add(new VectorTextSurface(
                            idPrefix + "_e" + i, ownerGroupId, rev, endPose, 0.14, 0.11, endCanW, endCanH,
                            0x00000000, false, List.of(), List.of(), List.of(endRun), List.of(), List.of()));
                }
            }
        }
        return List.copyOf(out);
    }

    private static TextRun buildSs7dPlateSpan(
            String text,
            float centerXFrac,
            float widthFrac,
            float heightFrac,
            float platePhysW,
            float platePhysH,
            int canW,
            float fullH,
            float bottomY,
            int colorArgb
    ) {
        float boxPhysH = platePhysH * heightFrac;
        float boxPhysW = platePhysW * widthFrac;
        float fittedH = SignTypography.metrics().measureHeight(
                SignageSurfaceEmitter.FONT_SS7D_NUMBER, text, boxPhysH, boxPhysW);
        float effH = fittedH > 0.0f ? Math.min(boxPhysH, fittedH) : boxPhysH;
        float pxH = Math.max(4.0f, (effH / platePhysH) * fullH);
        return TextRun.signUniform(
                text, SignageSurfaceEmitter.FONT_SS7D_NUMBER,
                centerXFrac * canW, bottomY - pxH, pxH, colorArgb,
                TextAlign.CENTER, widthFrac * canW);
    }

    // =========================================================================
    // 3. 25G DC600V End-Face Markings & Tintable Railway Emblem
    // =========================================================================

    /**
     * Emits both 25G DC600V end-face stencil planes (upper-left electrical box + main end-face wall
     * with tintable railway emblem, 5 basic parameters, 5-row {@code A1..A5} repair table, socket
     * captions, {@code DC600V} labels, and dual end numbers) directly into {@code builder}.
     */
    public static void emitCarriage25gEndFace(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            SignDataModels.EndFace25gMarkings markings
    ) {
        Objects.requireNonNull(builder, "builder");
        for (VectorTextSurface surface : buildCarriage25gEndFaceSurfaces(
                idPrefix, ownerGroupId, rev, cell, face, markings)) {
            builder.addVectorTextSurface(surface);
        }
    }

    /** Emits 25G DC600V end-face surfaces directly from Z0 {@link CouplerCellData.EndFace25gMarkingsData}. */
    public static void emitCarriage25gEndFace(
            RenderSubmission.Builder builder,
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            CouplerCellData.EndFace25gMarkingsData markings
    ) {
        SignDataModels.EndFace25gMarkings converted = markings == null
                ? SignDataModels.EndFace25gMarkings.DEFAULT
                : new SignDataModels.EndFace25gMarkings(
                        markings.depot(), markings.capacity(), markings.tareWeight(),
                        markings.loadWeight(), markings.totalLength(), markings.conversionLength(),
                        markings.endNumber(), markings.repairDates(), markings.repairUnits(),
                        markings.emblemColor());
        emitCarriage25gEndFace(builder, idPrefix, ownerGroupId, rev, cell, face, converted);
    }

    /**
     * Exact 1:1 pure-Java port of {@code Carriage25EndFaceMarkingsRenderer.java:39-160}:
     * emits both stencil planes rotated 180° around Y (facing outward {@code -Z} in NORTH block space).
     */
    public static List<VectorTextSurface> buildCarriage25gEndFaceSurfaces(
            String idPrefix,
            long ownerGroupId,
            long rev,
            Cell cell,
            Face face,
            SignDataModels.EndFace25gMarkings markings
    ) {
        SignDataModels.EndFace25gMarkings data =
                markings == null ? SignDataModels.EndFace25gMarkings.DEFAULT : markings;
        RenderPose blockBase = SignageSurfaceEmitter.blockFacingPose(cell, face);

        // Plane 1: Upper-left electrical box (X in [-1.46..-0.98], Y in [2.58..3.22], Z = -0.178, rotated 180 deg Y)
        double bxMin = -1.46;
        double bxMax = -0.98;
        double byMin = 2.58;
        double byMax = 3.22;
        double bPhysW = bxMax - bxMin;
        double bPhysH = byMax - byMin;
        int bCanW = 192;
        int bCanH = 256;
        float bSx = (float) (bCanW / bPhysW);
        float bSy = (float) (bCanH / bPhysH);
        List<TextRun> boxRuns = new ArrayList<>(8);
        float[] boxYs = {3.11f, 2.97f, 2.83f, 2.69f};
        for (int i = 0; i < 4; i++) {
            addEndFaceCentered(boxRuns, BOX_RIGHT_COL[i], -1.145f, boxYs[i], 0.095f, 0.12f,
                    bxMin, byMax, bSx, bSy);
            addEndFaceCentered(boxRuns, BOX_LEFT_COL[i], -1.295f, boxYs[i], 0.095f, 0.12f,
                    bxMin, byMax, bSx, bSy);
        }
        RenderPose boxPose = blockBase.compose(RenderPose.fromMat4(
                Mat4.translation(0.5, 0.0, BOX_SURFACE_Z)
                        .mul(Mat4.rotationY(Math.PI))
                        .mul(Mat4.translation((bxMin + bxMax) * 0.5, (byMin + byMax) * 0.5, 0.0))));
        VectorTextSurface boxSurf = new VectorTextSurface(
                idPrefix + "_box", ownerGroupId, rev, boxPose, bPhysW, bPhysH,
                bCanW, bCanH, 0x00000000, false, List.of(), List.of(), boxRuns, List.of());

        // Plane 2: Main end-face wall (X in [-1.60..+1.60], Y in [0.78..2.60], Z = -0.058, rotated 180 deg Y)
        double wxMin = -1.60;
        double wxMax = 1.60;
        double wyMin = 0.78;
        double wyMax = 2.60;
        double wPhysW = wxMax - wxMin;
        double wPhysH = wyMax - wyMin;
        int wCanW = 1024;
        int wCanH = 584;
        float wSx = (float) (wCanW / wPhysW);
        float wSy = (float) (wCanH / wPhysH);

        List<RectPrimitive> wallRects = new ArrayList<>(12);
        List<ImagePrimitive> wallImages = new ArrayList<>(1);
        List<TextRun> wallRuns = new ArrayList<>(40);

        // 2a. Railway emblem (tintable white-alpha texture with custom player RGB color)
        int emblemArgb = 0xFF000000 | (data.emblemColor() & 0xFFFFFF);
        float emblemH = 0.150f;
        float emblemW = emblemH * (100.0f / 116.0f);
        float emblemCenterX = -1.175f;
        float emblemTopY = 2.515f;
        wallImages.add(new ImagePrimitive(
                SignageSurfaceEmitter.TEX_25G_EMBLEM,
                (float) ((emblemCenterX - emblemW * 0.5f - wxMin) * wSx),
                (float) ((wyMax - emblemTopY) * wSy),
                emblemW * wSx, emblemH * wSy, emblemArgb));

        // 2b. Left side: 车厢基本参数 (depot + 5 rows; blank fields render as "xxx")
        addEndFaceCentered(wallRuns, data.displayDepot(), -1.195f, 2.310f, 0.068f, 0.56f, wxMin, wyMax, wSx, wSy);
        String[] paramValues = {
                data.displayCapacity(), data.displayTareWeight(), data.displayLoadWeight(),
                data.displayTotalLength(), data.displayConversionLength()
        };
        float paramStartY = 2.185f;
        float paramStepY = 0.078f;
        for (int i = 0; i < 5; i++) {
            float cy = paramStartY - i * paramStepY;
            addEndFaceLeft(wallRuns, PARAM_LABELS_25G[i], -1.425f, cy, 0.056f, 0.17f, wxMin, wyMax, wSx, wSy);
            addEndFaceLeft(wallRuns, paramValues[i], -1.215f, cy, 0.056f, 0.30f, wxMin, wyMax, wSx, wSy);
        }

        // 2c. Right side: 厂修记录 (bordered A1-A5 table, 5 repair rows)
        float tx0 = 0.785f;
        float tx1 = 0.905f;
        float tx2 = 1.275f;
        float tx3 = 1.470f;
        float tyTop = 2.140f;
        float rowH = 0.090f;
        float tyBot = tyTop - 5.0f * rowH;
        float border = 0.007f;
        for (int r = 0; r <= 5; r++) {
            float y = tyTop - r * rowH;
            wallRects.add(new RectPrimitive(
                    (float) ((tx0 - border * 0.5f - wxMin) * wSx),
                    (float) ((wyMax - (y + border * 0.5f)) * wSy),
                    (tx3 - tx0 + border) * wSx, Math.max(1.5f, border * wSy),
                    RED_25G_TEXT, 0, 0.0f));
        }
        for (float x : new float[]{tx0, tx1, tx2, tx3}) {
            wallRects.add(new RectPrimitive(
                    (float) ((x - border * 0.5f - wxMin) * wSx),
                    (float) ((wyMax - (tyTop + border * 0.5f)) * wSy),
                    Math.max(1.5f, border * wSx), (tyTop - tyBot + border) * wSy,
                    RED_25G_TEXT, 0, 0.0f));
        }
        for (int r = 0; r < SignDataModels.EndFace25gMarkings.REPAIR_ROWS; r++) {
            float cy = tyTop - (r + 0.5f) * rowH;
            addEndFaceCentered(wallRuns, REPAIR_LABELS_25G[r], (tx0 + tx1) * 0.5f, cy,
                    0.054f, (tx1 - tx0) - 0.016f, wxMin, wyMax, wSx, wSy);
            addEndFaceCentered(wallRuns, data.displayRepairDate(r), (tx1 + tx2) * 0.5f, cy,
                    0.054f, (tx2 - tx1) - 0.020f, wxMin, wyMax, wSx, wSy);
            addEndFaceCentered(wallRuns, data.displayRepairUnit(r), (tx2 + tx3) * 0.5f, cy,
                    0.054f, (tx3 - tx2) - 0.018f, wxMin, wyMax, wSx, wSy);
        }

        // 2d. Small round socket captions
        addEndFaceCentered(wallRuns, "集控控制", -1.4125f, 1.415f, 0.042f, 0.25f, wxMin, wyMax, wSx, wSy);
        addEndFaceCentered(wallRuns, "通信控制", -0.8750f, 1.415f, 0.042f, 0.25f, wxMin, wyMax, wSx, wSy);
        addEndFaceCentered(wallRuns, "通信控制",  0.8750f, 1.415f, 0.042f, 0.25f, wxMin, wyMax, wSx, wSy);
        addEndFaceCentered(wallRuns, "集控控制",  1.4125f, 1.415f, 0.042f, 0.25f, wxMin, wyMax, wSx, wSy);

        // 2e. Power socket labels (DC600V)
        addEndFaceCentered(wallRuns, "DC600V", -1.1625f, 1.095f, 0.046f, 0.26f, wxMin, wyMax, wSx, wSy);
        addEndFaceCentered(wallRuns, "DC600V", -0.9750f, 0.955f, 0.046f, 0.26f, wxMin, wyMax, wSx, wSy);
        addEndFaceCentered(wallRuns, "DC600V",  1.1625f, 1.095f, 0.046f, 0.26f, wxMin, wyMax, wSx, wSy);
        addEndFaceCentered(wallRuns, "DC600V",  0.9750f, 0.955f, 0.046f, 0.26f, wxMin, wyMax, wSx, wSy);

        // 2f. Bottom-left & bottom-right end numbers
        String endNum = data.displayEndNumber();
        addEndFaceCentered(wallRuns, endNum, -1.400f, 0.905f, 0.110f, 0.22f, wxMin, wyMax, wSx, wSy);
        addEndFaceCentered(wallRuns, endNum,  1.400f, 0.905f, 0.110f, 0.22f, wxMin, wyMax, wSx, wSy);

        RenderPose wallPose = blockBase.compose(RenderPose.fromMat4(
                Mat4.translation(0.5, 0.0, WALL_SURFACE_Z)
                        .mul(Mat4.rotationY(Math.PI))
                        .mul(Mat4.translation((wxMin + wxMax) * 0.5, (wyMin + wyMax) * 0.5, 0.0))));
        VectorTextSurface wallSurf = new VectorTextSurface(
                idPrefix + "_wall", ownerGroupId, rev, wallPose, wPhysW, wPhysH,
                wCanW, wCanH, 0x00000000, false, wallRects, List.of(), wallRuns, wallImages);

        return List.of(boxSurf, wallSurf);
    }

    private static void addEndFaceCentered(
            List<TextRun> out, String text, float cx, float cy, float hM, float maxWM,
            double minX, double maxY, float sx, float sy
    ) {
        if (text == null || text.isBlank()) return;
        String clean = text.strip();
        float fittedH = SignTypography.metrics().measureHeight(
                SignageSurfaceEmitter.FONT_ROUTE_SERVICE, clean, hM, maxWM);
        float effH = fittedH > 0.0f ? Math.min(hM, fittedH) : hM;
        float hPx = Math.max(4.0f, effH * sy);
        float px = (float) ((cx - minX) * sx);
        float py = (float) ((maxY - cy) * sy - hPx * 0.5f);
        out.add(TextRun.signUniform(clean, SignageSurfaceEmitter.FONT_ROUTE_SERVICE, px, py, hPx,
                RED_25G_TEXT, TextAlign.CENTER, maxWM * sx));
    }

    private static void addEndFaceLeft(
            List<TextRun> out, String text, float lx, float cy, float hM, float maxWM,
            double minX, double maxY, float sx, float sy
    ) {
        if (text == null || text.isBlank()) return;
        String clean = text.strip();
        float fittedH = SignTypography.metrics().measureHeight(
                SignageSurfaceEmitter.FONT_ROUTE_SERVICE, clean, hM, maxWM);
        float effH = fittedH > 0.0f ? Math.min(hM, fittedH) : hM;
        float hPx = Math.max(4.0f, effH * sy);
        float px = (float) ((lx - minX) * sx);
        float py = (float) ((maxY - cy) * sy - hPx * 0.5f);
        out.add(TextRun.signUniform(clean, SignageSurfaceEmitter.FONT_ROUTE_SERVICE, px, py, hPx,
                RED_25G_TEXT, TextAlign.LEFT, maxWM * sx));
    }
}
