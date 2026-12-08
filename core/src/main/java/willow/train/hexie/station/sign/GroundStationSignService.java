package willow.train.hexie.station.sign;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.MultiBlockTransaction;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Z10 3x3 Ground Station Sign (落地站牌) unidirectionally reusing Z7 {@link MultiBlockTransaction}.
 * Preserves legacy {@code GroundStationSignBlock} / {@code GroundStationSignEntity} exact 9-cell indexing:
 * {@code part 0..8}, root at {@code part == 1} (bottom center), {@code right = part % 3 - 1}, {@code up = part / 3},
 * 4 fields ({@code StationName}, {@code Pinyin}, {@code PreviousStation}, {@code NextStation}), and 3 font styles.
 */
public final class GroundStationSignService {
    public static final BlockId BLOCK_ID = new BlockId("hexie", "ground_station_sign");
    public static final int ROOT_PART_INDEX = 1;
    public static final int MAX_TEXT = 64;
    public static final int FONT_COUNT = 3;
    public static final String DEFAULT_TEXT = "滚滚长江东逝水";
    public static final int INK_ARGB = 0xFF171717;

    /** Board face geometry in 1/16 block units matching {@code H:\hexie GroundStationSignRenderer.java:47-57}. */
    public static final float BOARD_TOP_SIXTEENTHS = 43.0f;
    public static final float BOARD_BOTTOM_SIXTEENTHS = 24.0f;
    public static final float BOARD_WIDTH_SIXTEENTHS = 32.0f;
    public static final float BOARD_HEIGHT_SIXTEENTHS = BOARD_TOP_SIXTEENTHS - BOARD_BOTTOM_SIXTEENTHS; // 19.0f
    public static final float PX_PER_SIXTEENTH = 16.0f;
    public static final int CANVAS_WIDTH_PX = 512;  // 32 * 16
    public static final int CANVAS_HEIGHT_PX = 304; // 19 * 16

    /**
     * Exact top-down Y coordinates (in 1/16 block units from board top y=43.0) matching
     * {@code H:\hexie GroundStationSignRenderer.java:47-57} and {@code SignTextRenderer.java:156} (D3-08):
     * {@code SignTextRenderer.drawLine} places the top edge of ink at {@code boardY} extending downward.
     */
    public static final float STATION_NAME_BOARD_Y = 35.8f;
    public static final float PINYIN_BOARD_Y = 30.7f;
    public static final float NEIGHBOR_BOARD_Y = 27.4f;
    public static final float ARROW_BOARD_Y = 26.4f;

    public static final float STATION_NAME_TOP_Y = BOARD_TOP_SIXTEENTHS - STATION_NAME_BOARD_Y; // 7.2f (height 4.5f)
    public static final float PINYIN_TOP_Y = BOARD_TOP_SIXTEENTHS - PINYIN_BOARD_Y;             // 12.3f (height 2.3f)
    public static final float NEIGHBOR_TOP_Y = BOARD_TOP_SIXTEENTHS - NEIGHBOR_BOARD_Y;         // 15.6f (height 2.0f)
    public static final float ARROW_CENTER_Y = BOARD_TOP_SIXTEENTHS - ARROW_BOARD_Y;            // 16.6f

    /**
     * Structural members in 1/16 block units relative to root cell (x in [-16..32], y in [0..48]):
     * left post, right post, lower bar, sign board face.
     */
    public static final double[][] STRUCTURAL_MEMBERS_SIXTEENTHS = {
            {-10, 0, -7, 40},
            {23, 0, 26, 40},
            {-7, 22, 23, 24},
            {-8, 24, 24, 43}
    };

    public record SignContent(
            String stationName,
            String stationPinyin,
            String prevStation,
            String nextStation,
            int fontStyle
    ) {
        public static final SignContent DEFAULT = new SignContent(
                DEFAULT_TEXT, DEFAULT_TEXT, DEFAULT_TEXT, DEFAULT_TEXT, 0);

        public SignContent {
            stationName = clean(stationName);
            stationPinyin = clean(stationPinyin);
            prevStation = clean(prevStation);
            nextStation = clean(nextStation);
            fontStyle = (fontStyle >= 0 && fontStyle < FONT_COUNT) ? fontStyle : 0;
        }

        public static SignContent fromFields(String[] fields, int fontStyle) {
            if (fields == null || fields.length < 4) return new SignContent(DEFAULT_TEXT, DEFAULT_TEXT, DEFAULT_TEXT, DEFAULT_TEXT, fontStyle);
            return new SignContent(fields[0], fields[1], fields[2], fields[3], fontStyle);
        }

        public String[] toFields() {
            return new String[]{stationName, stationPinyin, prevStation, nextStation};
        }

        public SignContent cycleFont() {
            return new SignContent(stationName, stationPinyin, prevStation, nextStation, (fontStyle + 1) % FONT_COUNT);
        }

        public String fontProfileSuffix() {
            return switch (fontStyle) {
                case 1 -> "_serif";
                case 2 -> "_heavy";
                default -> "";
            };
        }
    }

    private GroundStationSignService() {}

    /** Exact sanitization matching original {@code GroundStationSignEntity.clean}. */
    public static String clean(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder();
        value.codePoints()
                .filter(c -> !Character.isISOControl(c) && c != 0xA7 && Character.getType(c) != Character.FORMAT)
                .limit(MAX_TEXT)
                .forEach(out::appendCodePoint);
        return out.toString();
    }

    /** Builds the exact 9-cell 3x3 {@link MultiBlockTransaction.MultiBlockLayout} rooted at bottom center. */
    public static MultiBlockTransaction.MultiBlockLayout layout(Cell bottomCenterRoot, Face facing) {
        Objects.requireNonNull(bottomCenterRoot, "bottomCenterRoot");
        Objects.requireNonNull(facing, "facing");
        String facingName = facing.name().toLowerCase(Locale.ROOT);
        List<MultiBlockTransaction.MemberSpec> members = new ArrayList<>(9);
        for (int part = 0; part < 9; part++) {
            int rightOffset = (part % 3) - 1;
            int upOffset = part / 3;
            BlockStateData state = new BlockStateData(BLOCK_ID, Map.of(
                    "facing", facingName,
                    "part", Integer.toString(part)));
            members.add(new MultiBlockTransaction.MemberSpec(rightOffset, upOffset, 0, part, state));
        }
        return new MultiBlockTransaction.MultiBlockLayout(bottomCenterRoot, facing, members);
    }

    public static MultiBlockTransaction.Result place(BlockSpace space, Cell bottomCenterRoot, Face facing) {
        return MultiBlockTransaction.placeAtomically(space, layout(bottomCenterRoot, facing));
    }

    public static int remove(BlockSpace space, Cell bottomCenterRoot, Face facing) {
        return MultiBlockTransaction.removeAtomically(space, layout(bottomCenterRoot, facing));
    }

    public static int repair(BlockSpace space, Cell bottomCenterRoot, Face facing) {
        return MultiBlockTransaction.repair(space, layout(bottomCenterRoot, facing), ROOT_PART_INDEX);
    }

    /**
     * Produces a Channel B {@link VectorTextSurface} matching original {@code H:\hexie GroundStationSignRenderer.renderFace}:
     * board face spans 32x19 sixteenths (2.0m x 1.1875m), transparent background, exact top-down Y layout
     * ({@code 7.2f} / {@code 12.3f} / {@code 15.6f} / {@code 16.6f}), font profiles, and solid filled arrows.
     */
    public static VectorTextSurface toVectorSurface(String surfaceId, long ownerGroupId, long revision,
                                                    RenderPose localPose, SignContent content, boolean reverseSide) {
        Objects.requireNonNull(content, "content");
        // Board canvas: 32x19 sixteenths scaled at 16 px per sixteenth => 512x304 px.
        // Board Y spans [24..43] sixteenths; canvas y = (43 - boardY) * 16, canvas x = (boardX + 16) * 16.
        final float pxPerSixteenth = PX_PER_SIXTEENTH;
        final int canvasW = CANVAS_WIDTH_PX;
        final int canvasH = CANVAS_HEIGHT_PX;
        String suffix = content.fontProfileSuffix();
        String nameFont = "hexie:station_name" + suffix;
        String pinyinFont = "hexie:station_pinyin" + suffix;
        String neighborFont = "hexie:station_neighbor" + suffix;

        List<VectorTextSurface.QuadPrimitive> quads = new ArrayList<>();
        List<VectorTextSurface.TextRun> runs = new ArrayList<>();

        if (!content.stationName().isBlank()) {
            runs.add(VectorTextSurface.TextRun.signUniform(
                    content.stationName(), nameFont,
                    canvasW * 0.5f, STATION_NAME_TOP_Y * pxPerSixteenth, 4.5f * pxPerSixteenth,
                    INK_ARGB, VectorTextSurface.TextAlign.CENTER, 27.0f * pxPerSixteenth));
        }
        if (!content.stationPinyin().isBlank()) {
            runs.add(VectorTextSurface.TextRun.signUniform(
                    content.stationPinyin(), pinyinFont,
                    canvasW * 0.5f, PINYIN_TOP_Y * pxPerSixteenth, 2.3f * pxPerSixteenth,
                    INK_ARGB, VectorTextSurface.TextAlign.CENTER, 27.0f * pxPerSixteenth));
        }
        String leftStation = reverseSide ? content.nextStation() : content.prevStation();
        String rightStation = reverseSide ? content.prevStation() : content.nextStation();

        if (!leftStation.isBlank()) {
            runs.add(VectorTextSurface.TextRun.signUniform(
                    leftStation, neighborFont,
                    (16.0f - 9.75f) * pxPerSixteenth, NEIGHBOR_TOP_Y * pxPerSixteenth, 2.0f * pxPerSixteenth,
                    INK_ARGB, VectorTextSurface.TextAlign.CENTER, 8.5f * pxPerSixteenth));
            addSolidArrow(quads, (16.0f - 2.8f) * pxPerSixteenth, ARROW_CENTER_Y * pxPerSixteenth, -1, pxPerSixteenth);
        }
        if (!rightStation.isBlank()) {
            runs.add(VectorTextSurface.TextRun.signUniform(
                    rightStation, neighborFont,
                    (16.0f + 9.75f) * pxPerSixteenth, NEIGHBOR_TOP_Y * pxPerSixteenth, 2.0f * pxPerSixteenth,
                    INK_ARGB, VectorTextSurface.TextAlign.CENTER, 8.5f * pxPerSixteenth));
            addSolidArrow(quads, (16.0f + 2.8f) * pxPerSixteenth, ARROW_CENTER_Y * pxPerSixteenth, 1, pxPerSixteenth);
        }

        return new VectorTextSurface(surfaceId, ownerGroupId, revision, localPose,
                2.0, 19.0 / 16.0, canvasW, canvasH, 0x00000000, false, List.of(), List.of(), runs, List.of(), quads);
    }

    /** Emits both front and back Channel B surfaces for a 3x3 ground station sign onto {@code ownerGroupId}. */
    public static void emitSurfaces(RenderSubmission.Builder builder, String idPrefix, long ownerGroupId, long rev,
                                    Cell rootCell, Face facing, SignContent content) {
        Objects.requireNonNull(builder, "builder");
        Objects.requireNonNull(rootCell, "rootCell");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(content, "content");
        String prefix = (idPrefix == null || idPrefix.isBlank()) ? "gss" : idPrefix;
        long effectiveRev = Math.max(1L, rev);
        double yRotDeg = switch (facing) {
            case SOUTH -> 0.0;
            case WEST -> 90.0;
            case NORTH -> 180.0;
            case EAST -> -90.0;
            default -> 0.0;
        };
        RenderPose rootPose = RenderPose.rigid(
                new Vec(rootCell.x() + 0.5, rootCell.y(), rootCell.z() + 0.5),
                Quat.rotationY(Math.toRadians(-yRotDeg)));
        RenderPose frontPose = rootPose.compose(RenderPose.translated(0.0, 33.5 / 16.0, 1.025 / 16.0));
        RenderPose backPose = rootPose.compose(RenderPose.rigid(
                new Vec(0.0, 33.5 / 16.0, -1.025 / 16.0), Quat.rotationY(Math.PI)));
        String key = rootCell.x() + "_" + rootCell.y() + "_" + rootCell.z();
        builder.addVectorTextSurface(toVectorSurface(prefix + "_f_" + key, ownerGroupId, effectiveRev, frontPose, content, false));
        builder.addVectorTextSurface(toVectorSurface(prefix + "_b_" + key, ownerGroupId, effectiveRev, backPose, content, true));
    }

    /** Emits both front and back Channel B surfaces for a world-placed 3x3 ground station sign. */
    public static void emitWorldSurfaces(RenderSubmission.Builder builder, long baseGroupId,
                                         Cell rootCell, Face facing, SignContent content) {
        long rev = Math.max(1L, content.hashCode() & 0x7FFFFFFFL);
        emitSurfaces(builder, "gss", ActionGroupFrame.ROOT_PARENT, rev, rootCell, facing, content);
    }

    /** Channel D GUI preview request for {@code GroundStationSignScreen} (flat orthographic head-on view, zero clipping). */
    public static Viewport3DRequest buildPreviewViewport(String requestId, SignContent content, long revision,
                                                         int pixelW, int pixelH) {
        ActionGroupFrame signBlock = new ActionGroupFrame(
                1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                1L, RenderPose.IDENTITY, Optional.empty(),
                List.of(ModelPartRef.of("block:" + BLOCK_ID.namespace() + ":" + BLOCK_ID.path(), "atlas:blocks")),
                InstanceParams.DEFAULT);
        RenderPose frontPose = RenderPose.translated(0.5, 33.5 / 16.0, 0.5 + 1.025 / 16.0);
        VectorTextSurface textSurface = toVectorSurface(requestId + "_face", 2L, revision, frontPose, content, false);
        int pw = Math.max(1, pixelW);
        int ph = Math.max(1, pixelH);
        // Match REF GroundStationSignScreen scale = min(available / 38, 150 / 43):
        // full sign spans 36/16 = 2.25m wide (pad to 38/16 = 2.375m -> halfW 1.20m) and 43/16 = 2.6875m tall (halfH 1.45m).
        double aspect = Math.max(0.25, (double) pw / (double) ph);
        double orthoHalfHeight = Math.max(1.45, 1.22 / aspect);
        return new Viewport3DRequest(requestId, Viewport3DRequest.Target.GUI_VIEWPORT,
                pw, ph,
                4.4, 0.0, 0.0, 38.0, new Vec(0.5, 1.36, 0.5),
                Viewport3DRequest.LightingPreset.FLAT_UI,
                List.of(signBlock), List.of(), List.of(), List.of(textSurface), List.of(), orthoHalfHeight);
    }

    /** Exact solid filled shaft + solid filled triangle arrowhead matching {@code GroundStationSignRenderer.java:65-78}. */
    private static void addSolidArrow(List<VectorTextSurface.QuadPrimitive> quads, float cx, float cy, int dir, float scale) {
        float tail = cx - dir * 2.0f * scale;
        float neck = cx + dir * 0.75f * scale;
        float tip = cx + dir * 2.0f * scale;
        float left = Math.min(tail, neck);
        float right = Math.max(tail, neck);
        float halfShaft = 0.14f * scale;
        float wing = 0.55f * scale;
        // Solid shaft rectangle
        quads.add(new VectorTextSurface.QuadPrimitive(
                left, cy - halfShaft, right, cy - halfShaft, right, cy + halfShaft, left, cy + halfShaft, INK_ARGB));
        // Solid filled triangle arrowhead
        quads.add(new VectorTextSurface.QuadPrimitive(
                neck, cy - wing, tip, cy, neck, cy + wing, neck, cy - wing, INK_ARGB));
    }
}
