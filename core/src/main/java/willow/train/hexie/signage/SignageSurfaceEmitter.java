package willow.train.hexie.signage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.VectorTextSurface.ImagePrimitive;
import willow.train.hexie.render.VectorTextSurface.TextAlign;
import willow.train.hexie.render.VectorTextSurface.TextRun;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Z8 pure-Java API-6 Channel B emitter for ALL carriage signage and electronic displays:
 * <ul>
 *   <li>Lacquered destination boards (水牌, 1024x184 opaque Pass.SOLID enamel + stick.png belts + CR emblem + equal-slot Han names);</li>
 *   <li>Carriage type signs (5-field {@link CarriageMarkingLayout} with Field 0 0.13/0.18 aspect ratio, reversal &amp; {@link SignTypography#metrics()} {@code D3-17});</li>
 *   <li>Carriage number signs (exact {@code 0..8/64} front-face UV crop {@code D3-20} + centered number at Y=+0.025);</li>
 *   <li>Train speed-limit slab signs ({@code hexie:speed_mark}, slab-type Y + X/Y revert);</li>
 *   <li>Electronic passenger information displays (PIS, delegating to {@link SignTypography#buildPassengerDisplaySurface} with 94% {@code ClipRect} &amp; {@code dynamicSurface} {@code D3-15});</li>
 *   <li>Vehicle marking panels (custom {@code panel_text} labels, {@link HarmonyMarkingLayout} unclipped emblems,
 *       3-field EMU &amp; 5-field Series 25 markings with {@link PanelMarkingProfile#buildVerticalDepthProfile} curved-surface profiles {@code D3-07}
 *       and {@link SignTypography#metrics()} ink measurements {@code D3-17});</li>
 *   <li>25G DC600V end-face stencils (delegated to {@link HeadPlateSurfaceEmitter});</li>
 *   <li>Live Channel D {@link Viewport3DRequest} for {@code PanelTextScreen}.</li>
 * </ul>
 *
 * <p>Zero Minecraft, loader, AWT, Gson, or renderer-internal dependencies; runs identically on Forge 1.20.1 &amp; NeoForge 1.21.1.
 */
public final class SignageSurfaceEmitter {
    public static final String FONT_HEAD_NUMBER     = "hexie:head_number";
    public static final String FONT_MARKING_CHINESE = "hexie:carriage_marking_chinese";
    public static final String FONT_VEHICLE_CHINESE = "hexie:vehicle_chinese";
    public static final String FONT_VEHICLE_PINYIN  = "hexie:vehicle_pinyin";
    public static final String FONT_VEHICLE_CODE    = "hexie:vehicle_code";
    public static final String FONT_CARRIAGE_NUMBER = "hexie:carriage_number";
    public static final String FONT_SPEED           = "hexie:speed_mark";
    public static final String FONT_ROUTE_NAME      = "hexie:route_name";
    public static final String FONT_ROUTE_PINYIN    = "hexie:route_pinyin";
    public static final String FONT_ROUTE_SERVICE   = "hexie:route_service";
    public static final String FONT_ROUTE_NUMBER    = "hexie:route_number";
    public static final String FONT_SS7D_NUMBER     = "hexie:ss7d_number";
    public static final String FONT_SS7D_DEPOT      = "hexie:ss7d_depot";

    public static final String TEX_LACQUERED_STICKER = "hexie:textures/laquered_board/stick.png";
    public static final String TEX_LACQUERED_LOGO    = "hexie:textures/laquered_board/laquered_board_logo.png";
    public static final String TEX_CARRIAGE_NO_SIGN  = "hexie:textures/entity/carriage_no_sign_texture.png";
    public static final String TEX_HARMONY_LEFT      = "hexie:textures/logo/crh-chinarailwayhighspeed.png";
    public static final String TEX_HARMONY_RIGHT     = "hexie:textures/logo/crh-chinarailwayhighspeed_r.png";
    public static final String TEX_25G_EMBLEM        = "hexie:textures/block/carriage25/25g/endface/railway_emblem.png";

    /**
     * Exact front-face UV bounds for {@code carriage_no_sign_texture.png} ({@code D3-20}):
     * {@code CarriageNoSignModel:49-61} defines {@code texOffs(0, 0).addBox(-1, -1, 0, 2, 2, 0)} on
     * a {@code 16x16} layer grid -> {@code (0..2)/16 = (0..8)/64} in both U and V.
     */
    public static final float CARRIAGE_NO_SIGN_UV_U0 = 0.0f;
    public static final float CARRIAGE_NO_SIGN_UV_V0 = 0.0f;
    public static final float CARRIAGE_NO_SIGN_UV_U1 = 8.0f / 64.0f;
    public static final float CARRIAGE_NO_SIGN_UV_V1 = 8.0f / 64.0f;

    /** Standard outward clearance in meters for exterior curved/flat panel marking overlays. */
    public static final double MARKING_PROUD_OFFSET = 0.003;

    private static final float LBOARD_HEIGHT = 0.17955f;
    private static final float LBOARD_Z_BIAS = 0.0025f;
    private static final float[] LBOARD_COL_CENTERS = {0.2075f, 0.7925f};
    private static final int LBOARD_TEX_W = 1024;
    private static final int LBOARD_TEX_H = 184;

    /** Pure-Java projection of one custom exterior panel text label slot. */
    public record PanelLabelData(String text, float sizePx16, int quarterX, int quarterY, String fontId, int spacingPct) {
        public static PanelLabelData from(PanelTextData data) {
            if (data == null) {
                return new PanelLabelData("", PanelTextData.DEFAULT_SIZE, 0, 0, PanelTextData.DEFAULT_FONT, 0);
            }
            return new PanelLabelData(data.text(), data.size(), data.x(), data.y(), data.fontId(), data.spacing());
        }

        public PanelTextData toPanelTextData() {
            return new PanelTextData(text, fontId, sizePx16, SignTypography.EMU_DARK, quarterX, quarterY, spacingPct);
        }
    }

    /** Pure-Java projection of 25G DC600V end-face stencil markings (kept for legacy callers; canonical model is {@link SignDataModels.EndFace25gMarkings}). */
    public record EndFace25gData(
            String depot, String capacity, String tareWeight, String loadWeight,
            String totalLength, String conversionLength, String endNumber,
            List<String> repairDates, List<String> repairUnits, int emblemColorRgb
    ) {
        private static String disp(String s) { return (s == null || s.isBlank()) ? "xxx" : s.trim(); }
        public String displayDepot() { return disp(depot); }
        public String displayCapacity() { return disp(capacity); }
        public String displayTareWeight() { return disp(tareWeight); }
        public String displayLoadWeight() { return disp(loadWeight); }
        public String displayTotalLength() { return disp(totalLength); }
        public String displayConversionLength() { return disp(conversionLength); }
        public String displayEndNumber() { return disp(endNumber); }
        public String displayRepairDate(int row) {
            return (repairDates != null && row >= 0 && row < repairDates.size()) ? repairDates.get(row) : "";
        }
        public String displayRepairUnit(int row) {
            return (repairUnits != null && row >= 0 && row < repairUnits.size()) ? repairUnits.get(row) : "";
        }

        public SignDataModels.EndFace25gMarkings toMarkings() {
            return new SignDataModels.EndFace25gMarkings(
                    depot, capacity, tareWeight, loadWeight,
                    totalLength, conversionLength, endNumber,
                    repairDates, repairUnits, emblemColorRgb);
        }
    }

    private SignageSurfaceEmitter() {}

    // =========================================================================
    // 1. Lacquered Destination Board (水牌)
    // =========================================================================

    /** Strong-typed overload accepting {@link SignDataModels.LacqueredBoard}. */
    public static VectorTextSurface buildLacqueredBoardSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            SignDataModels.LacqueredBoard board) {
        SignDataModels.LacqueredBoard safe = board == null ? SignDataModels.LacqueredBoard.DEFAULT : board;
        return buildLacqueredBoardSurface(surfaceId, groupId, revision, pos, facing,
                safe.xOffset(), safe.boardType(), safe.beltColorRgb(), safe.textColorRgb(),
                safe.pinyinColorRgb(), safe.toMessages6());
    }

    /** Strong-typed overload accepting Z0 {@link SignageCellData.LacqueredBoard}. */
    public static VectorTextSurface buildLacqueredBoardSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            SignageCellData.LacqueredBoard board) {
        SignageCellData.LacqueredBoard safe = board == null ? SignageCellData.LacqueredBoard.DEFAULT : board;
        String[] msgs6 = new String[6];
        for (int i = 0; i < 6; i++) {
            msgs6[i] = i < safe.messages().size() ? safe.messages().get(i) : "";
        }
        return buildLacqueredBoardSurface(surfaceId, groupId, revision, pos, facing,
                safe.xOffset(), safe.boardType(), safe.beltColor(), safe.textColor(),
                safe.pinyinColor(), msgs6);
    }

    /** Pure-Java 1024x184 opaque Pass.SOLID Lacquered Destination Board (水牌) matching {@code LacqueredBoardGroups} verbatim. */
    public static VectorTextSurface buildLacqueredBoardSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            double xOffset, int boardType, int beltRgb, int textRgb, int pinyinRgb, String[] msgs6) {
        List<ImagePrimitive> images = new ArrayList<>(4);
        List<TextRun> runs = new ArrayList<>(12);

        // 1. Base white enamel board texture (stick.png)
        images.add(new ImagePrimitive(TEX_LACQUERED_STICKER, 0f, 0f, LBOARD_TEX_W, LBOARD_TEX_H, 0xFFFFFFFF));

        if (boardType == 0 && msgs6 != null && msgs6.length >= 6) {
            int beltArgb = 0xFF000000 | (beltRgb & 0xFFFFFF);
            int inkArgb = legacyTextColor(textRgb);
            int beltInkArgb = legacyTextColor(pinyinRgb);

            for (int col = 0; col < 2; col++) {
                float cx = LBOARD_COL_CENTERS[col];
                // Tinted stick.png belt preserving enamel grain (matching LacqueredBoardGroups.drawTintedStickerRect)
                images.add(new ImagePrimitive(
                        TEX_LACQUERED_STICKER,
                        (cx - 0.1925f) * LBOARD_TEX_W, 0.66f * LBOARD_TEX_H,
                        0.385f * LBOARD_TEX_W, 0.24f * LBOARD_TEX_H,
                        beltArgb));
                appendLacqueredStation(runs, msgs6[col], cx, inkArgb);
                addLacqueredText(runs, FONT_ROUTE_PINYIN, msgs6[col + 2], cx, 0.705f, 0.15f, 0.355f, beltInkArgb);
            }

            images.add(new ImagePrimitive(
                    TEX_LACQUERED_LOGO,
                    0.44375f * LBOARD_TEX_W,
                    0.08f * LBOARD_TEX_H,
                    0.1125f * LBOARD_TEX_W,
                    (0.1125f / LBOARD_HEIGHT) * LBOARD_TEX_H,
                    0xFFFFFFFF));

            String service = msgs6[4] == null ? "" : msgs6[4].strip();
            int[] letters = service.codePoints().filter(c -> !Character.isWhitespace(c)).toArray();
            int split = (letters.length + 1) / 2;
            if (letters.length == 1) {
                addLacqueredText(runs, FONT_ROUTE_SERVICE, service, 0.415f, 0.035f, 0.16f, 0.055f, inkArgb);
            } else if (letters.length > 1) {
                addLacqueredText(runs, FONT_ROUTE_SERVICE, new String(letters, 0, split), 0.415f, 0.035f, 0.16f, 0.055f, inkArgb);
                addLacqueredText(runs, FONT_ROUTE_SERVICE, new String(letters, split, letters.length - split), 0.585f, 0.035f, 0.16f, 0.055f, inkArgb);
            }
            addLacqueredText(runs, FONT_ROUTE_NUMBER, msgs6[5], 0.5f, 0.85f, 0.10f, 0.185f, inkArgb);
        }

        double yRotDeg = -oppositeYRotDeg(facing);
        double centerY = 0.91 - LBOARD_HEIGHT * 0.68;
        RenderPose root = RenderPose.rigid(new Vec(pos.x() + 0.5, pos.y(), pos.z() + 0.5),
                Quat.rotationY(Math.toRadians(yRotDeg)));
        RenderPose local = RenderPose.translated(xOffset, centerY, -0.43 + LBOARD_Z_BIAS);

        return new VectorTextSurface(surfaceId, groupId, revision, root.compose(local),
                1.0, LBOARD_HEIGHT, LBOARD_TEX_W, LBOARD_TEX_H,
                0xFFFFFFFF, false, List.of(), List.of(), runs, images, List.of(), false, true);
    }

    private static void appendLacqueredStation(List<TextRun> runs, String raw, float center, int argb) {
        if (raw == null || raw.isBlank()) return;
        int[] letters = raw.strip().codePoints().toArray();
        if (letters.length >= 2 && letters.length <= 4
                && Arrays.stream(letters).allMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) {
            float cell = 0.34f / letters.length;
            for (int i = 0; i < letters.length; i++) {
                addLacqueredText(runs, FONT_ROUTE_NAME, new String(letters, i, 1),
                        center - 0.17f + cell * (i + 0.5f), 0.13f, 0.44f, cell * 0.94f, argb);
            }
        } else {
            addLacqueredText(runs, FONT_ROUTE_NAME, raw.strip(), center, 0.13f, 0.44f, 0.355f, argb);
        }
    }

    private static void addLacqueredText(List<TextRun> runs, String fontId, String raw,
                                         float xFrac, float yFrac, float hFrac, float maxWFrac, int argb) {
        if (raw == null || raw.isBlank()) return;
        String clean = raw.strip();
        // Exact parity with LacqueredBoardEntityRenderer:100-103 & LacqueredBoardGroups:566-569:
        // vertically center width-constrained uniform-shrunk text inside its row box using SignTypography.metrics().
        float boxHM = hFrac * LBOARD_HEIGHT;
        float fittedHM = SignTypography.metrics().measureHeight(fontId, clean, boxHM, maxWFrac);
        float effHM = fittedHM > 0.0f ? Math.min(boxHM, fittedHM) : boxHM;
        float topYM = yFrac * LBOARD_HEIGHT + (boxHM - effHM) * 0.5f;
        float topYPx = (topYM / LBOARD_HEIGHT) * LBOARD_TEX_H;
        float heightPx = Math.max(6.0f, (effHM / LBOARD_HEIGHT) * LBOARD_TEX_H);
        runs.add(TextRun.signUniform(clean, fontId,
                xFrac * LBOARD_TEX_W, topYPx, heightPx, argb, TextAlign.CENTER,
                maxWFrac * LBOARD_TEX_W));
    }

    // =========================================================================
    // 2. Carriage Type Sign (25-series 5-field sign)
    // =========================================================================

    /** Strong-typed overload accepting {@link SignDataModels.CarriageTypeSign}. */
    public static VectorTextSurface buildCarriageTypeSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            SignDataModels.CarriageTypeSign sign) {
        SignDataModels.CarriageTypeSign safe = sign == null ? SignDataModels.CarriageTypeSign.DEFAULT : sign;
        return buildCarriageTypeSignSurface(surfaceId, groupId, revision, pos, facing,
                safe.mirrored(), safe.colorRgb(), safe.toFields());
    }

    /** Strong-typed overload accepting Z0 {@link SignageCellData.CarriageTypeSign}. */
    public static VectorTextSurface buildCarriageTypeSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            boolean reversed, SignageCellData.CarriageTypeSign sign) {
        SignageCellData.CarriageTypeSign safe = sign == null ? SignageCellData.CarriageTypeSign.DEFAULT : sign;
        String[] fields = safe.fields().toArray(new String[0]);
        return buildCarriageTypeSignSurface(surfaceId, groupId, revision, pos, facing,
                reversed, safe.color(), fields);
    }

    /** Pure-Java 5-field 25-series carriage type sign Channel B surface (exact Field 0 0.13/0.18 aspect + {@code D3-17} profile metrics). */
    public static VectorTextSurface buildCarriageTypeSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            boolean reversed, int colorRgb, String[] msgs5) {
        int canvasW = 768;
        int canvasH = 192;
        double physW = 1.60;
        double physH = 0.40;
        float pxPerBlock = (float) (canvasW / physW);
        List<TextRun> runs = new ArrayList<>(5);
        int argb = legacyTextColor(colorRgb);

        if (msgs5 != null && msgs5.length >= 5) {
            var layout = VehicleMarkingLayout.measureSeries25(msgs5, reversed);
            float unit = CarriageMarkingLayout.SERIES25_UNIT;
            double originX = reversed ? 0.4 - layout.width() * unit : -0.4;
            double topY = 0.2 + 1.7 * unit;
            double canvasTopBlockY = 0.2 + physH * 0.5;
            for (int i = 0; i < 5; i++) {
                if (msgs5[i] == null || msgs5[i].isBlank()) continue;
                CarriageMarkingLayout.Part part = layout.parts()[i];
                double bx = originX + part.x() * unit;
                double byTop = topY - part.y() * unit;
                float px = (float) ((bx + physW * 0.5) * pxPerBlock);
                float py = (float) ((canvasTopBlockY - byTop) * pxPerBlock);
                runs.add(VehicleMarkingLayout.series25Run(i, part, msgs5[i].strip(), argb, px, py, pxPerBlock, pxPerBlock));
            }
        }

        double yRotDeg = -oppositeYRotDeg(facing);
        RenderPose pose = RenderPose.rigid(new Vec(pos.x() + 0.5, pos.y(), pos.z() + 0.5),
                Quat.rotationY(Math.toRadians(yRotDeg)))
                .compose(RenderPose.translated(0.0, 0.2, -0.42));
        return new VectorTextSurface(surfaceId, groupId, revision, pose, physW, physH,
                canvasW, canvasH, 0x00000000, false, List.of(), List.of(), runs, List.of());
    }

    // =========================================================================
    // 3. Carriage Number Sign (车厢号牌 — D3-20 0..8/64 front-face UV fix)
    // =========================================================================

    /** Strong-typed overload accepting {@link SignDataModels.CarriageNoSign}. */
    public static VectorTextSurface buildCarriageNoSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            SignDataModels.CarriageNoSign sign) {
        SignDataModels.CarriageNoSign safe = sign == null ? SignDataModels.CarriageNoSign.DEFAULT : sign;
        return buildCarriageNoSignSurface(surfaceId, groupId, revision, pos, facing,
                safe.leftSide(), safe.colorRgb(), safe.carriageNumber());
    }

    /** Strong-typed overload accepting Z0 {@link SignageCellData.CarriageNoSign}. */
    public static VectorTextSurface buildCarriageNoSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            SignageCellData.CarriageNoSign sign) {
        SignageCellData.CarriageNoSign safe = sign == null ? SignageCellData.CarriageNoSign.DEFAULT : sign;
        return buildCarriageNoSignSurface(surfaceId, groupId, revision, pos, facing,
                safe.leftSide(), safe.color(), safe.message());
    }

    /**
     * Pure-Java carriage number sign: exact {@code (0..8/64, 0..8/64)} front-face backing plate UV
     * crop ({@code D3-20}, verbatim to {@code CarriageNoSignModel:49-61}) + centered number at {@code Y = +0.025}.
     */
    public static VectorTextSurface buildCarriageNoSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            boolean leftSide, int colorRgb, String text) {
        int sizePx = 128;
        double physSize = 0.1875; // 2/16 * 1.5
        // D3-20: CarriageNoSignModel texOffs(0,0).addBox(-1,-1,0, 2,2,0) on 16x16 grid => 0..2/16 = 0..8/64 square
        List<ImagePrimitive> images = List.of(
                new ImagePrimitive(TEX_CARRIAGE_NO_SIGN, 0.0f, 0.0f, sizePx, sizePx, 0xFFFFFFFF,
                        CARRIAGE_NO_SIGN_UV_U0, CARRIAGE_NO_SIGN_UV_V0,
                        CARRIAGE_NO_SIGN_UV_U1, CARRIAGE_NO_SIGN_UV_V1));
        List<TextRun> runs = new ArrayList<>(1);
        if (text != null && !text.isBlank()) {
            runs.add(TextRun.signUniform(text.strip(), FONT_CARRIAGE_NUMBER,
                    sizePx * 0.5f, sizePx * 0.22f, sizePx * 0.56f,
                    legacyTextColor(colorRgb), TextAlign.CENTER, sizePx * 0.86f));
        }
        double yRotDeg = -oppositeYRotDeg(facing);
        double plateX = leftSide ? -0.4075 : 0.4075;
        RenderPose pose = RenderPose.rigid(new Vec(pos.x() + 0.5, pos.y(), pos.z() + 0.5),
                Quat.rotationY(Math.toRadians(yRotDeg)))
                .compose(RenderPose.translated(plateX, 0.025, -0.43));
        return new VectorTextSurface(surfaceId, groupId, revision, pose, physSize, physSize,
                sizePx, sizePx, 0x00000000, false, List.of(), List.of(), runs, images);
    }

    // =========================================================================
    // 4. Train Speed-Limit Slab Sign (限速标牌)
    // =========================================================================

    /** Strong-typed overload accepting {@link SignDataModels.TrainSpeedSign} and {@link SignagePanelEnums.SlabTypes}. */
    public static VectorTextSurface buildTrainSpeedSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            SignagePanelEnums.SlabTypes slabType, SignDataModels.TrainSpeedSign sign) {
        boolean upperHeight = slabType == null || slabType.usesUpperSpeedSignHeight();
        return buildTrainSpeedSignSurface(surfaceId, groupId, revision, pos, facing, upperHeight, sign);
    }

    /** Strong-typed overload accepting {@link SignDataModels.TrainSpeedSign}. */
    public static VectorTextSurface buildTrainSpeedSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            boolean is25SeriesOrDcr200jSlab, SignDataModels.TrainSpeedSign sign) {
        SignDataModels.TrainSpeedSign safe = sign == null ? SignDataModels.TrainSpeedSign.DEFAULT : sign;
        return buildTrainSpeedSignSurface(surfaceId, groupId, revision, pos, facing,
                is25SeriesOrDcr200jSlab, safe.xOffset(), safe.yOffset(),
                safe.xRevert(), safe.yRevert(), safe.colorRgb(), safe.speedText());
    }

    /** Strong-typed overload accepting Z0 {@link SignageCellData.TrainSpeedSign}. */
    public static VectorTextSurface buildTrainSpeedSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            boolean is25SeriesOrDcr200jSlab, SignageCellData.TrainSpeedSign sign) {
        SignageCellData.TrainSpeedSign safe = sign == null ? SignageCellData.TrainSpeedSign.DEFAULT : sign;
        return buildTrainSpeedSignSurface(surfaceId, groupId, revision, pos, facing,
                is25SeriesOrDcr200jSlab, safe.xOffset(), safe.yOffset(),
                safe.xRevert(), safe.yRevert(), safe.color(), safe.content());
    }

    /** Pure-Java train speed-limit slab sign Channel B surface ({@code hexie:speed_mark}, exact 0.16m cap height). */
    public static VectorTextSurface buildTrainSpeedSignSurface(
            String surfaceId, long groupId, long revision, Cell pos, Face facing,
            boolean is25SeriesOrDcr200jSlab, float xOff, float yOff, boolean xRev, boolean yRev,
            int colorRgb, String text) {
        int canvasW = 1024;
        int canvasH = 128;
        double physW = 2.0;
        double physH = 0.25;
        List<TextRun> runs = new ArrayList<>(1);
        if (text != null && !text.isBlank()) {
            // Ref TrainSpeedSignEntityRenderer: 8 * 0.2 * 0.1 = 0.16m cap height -> 0.16/0.25 * 128 = 81.92px
            float capPx = (float) (0.16 / physH * canvasH);
            float topPx = (canvasH - capPx) * 0.5f;
            runs.add(TextRun.sign(text.strip(), FONT_SPEED,
                    canvasW * 0.5f, topPx, capPx,
                    legacyTextColor(colorRgb), TextAlign.CENTER, canvasW * 0.96f));
        }
        double effX = xRev ? -xOff : xOff;
        double effY = yRev ? -yOff : yOff;
        double textY = 0.5 + (is25SeriesOrDcr200jSlab ? 6.0 / 16.0 : 0.1) - effY;
        double yRotDeg = -oppositeYRotDeg(facing);
        RenderPose pose = RenderPose.rigid(new Vec(pos.x() + 0.5, pos.y(), pos.z() + 0.5),
                Quat.rotationY(Math.toRadians(yRotDeg)))
                .compose(RenderPose.translated(effX, textY, 0.501));
        return new VectorTextSurface(surfaceId, groupId, revision, pose, physW, physH,
                canvasW, canvasH, 0x00000000, false, List.of(), List.of(), runs, List.of());
    }

    // =========================================================================
    // 5. Electronic Passenger Information Display (PIS — D3-15 94% ClipRect & dynamicSurface)
    // =========================================================================

    /**
     * Delegates to {@link SignTypography#buildPassengerDisplaySurface} preserving the exact 94%
     * bezel {@link VectorTextSurface.ClipRect}, {@link SignTypography#metrics()} scroll widths,
     * and {@code dynamicSurface = true} when scrolled ({@code D3-15}).
     */
    public static VectorTextSurface buildPassengerDisplaySurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            SignDataModels.PassengerDisplayInfo info, boolean showCarriageNumber, double elapsedSeconds) {
        return SignTypography.buildPassengerDisplaySurface(
                surfaceId, ownerGroupId, revision, localPose, info, showCarriageNumber, elapsedSeconds);
    }

    public static VectorTextSurface buildPassengerDisplaySurface(
            String surfaceId, long ownerGroupId, long revision, RenderPose localPose,
            double widthM, double heightM, SignDataModels.PassengerDisplayInfo info,
            double scrollPhaseSeconds, boolean numberDisplayOnly) {
        return SignTypography.buildPassengerDisplaySurface(
                surfaceId, ownerGroupId, revision, localPose, widthM, heightM,
                info, scrollPhaseSeconds, numberDisplayOnly);
    }

    // =========================================================================
    // 6. Vehicle Marking Panel Overlay (Curved CRH1A/CRH2A D3-07 + Metrics D3-17)
    // =========================================================================

    /**
     * Strong-typed curved/flat vehicle marking emitter accepting {@link SignDataModels.VehicleMarkingData}
     * and {@link PanelMarkingProfile} ({@code D3-07} vertical depth profile + {@code D3-17} font metrics).
     */
    public static VectorTextSurface buildVehicleMarkingSurface(
            String surfaceId, long groupId, long revision, RenderPose panelRootPose,
            AABB localBounds, int slots, PanelMarkingProfile profile,
            SignDataModels.VehicleMarkingData data) {
        return buildVehicleMarkingSurface(surfaceId, groupId, revision, panelRootPose,
                localBounds, slots, profile, data, null, null, null);
    }

    /**
     * Mesh-aware strong-typed vehicle marking emitter backed by optional {@link PartTriangleSource}.
     */
    public static VectorTextSurface buildVehicleMarkingSurface(
            String surfaceId, long groupId, long revision, RenderPose panelRootPose,
            AABB localBounds, int slots, PanelMarkingProfile profile,
            SignDataModels.VehicleMarkingData data,
            PartTriangleSource triangleSource, String modelId, String materialId) {
        var layout = VehicleMarkingLayout.forProfile(localBounds, slots, profile);
        layout.add(data);
        return layout.build(surfaceId, groupId, revision, panelRootPose, triangleSource, modelId, materialId);
    }

    /**
     * Strong-typed curved/flat vehicle marking emitter accepting Z0 {@link SignageCellData.VehicleMarkingPanel}
     * directly (zero SNBT parsing for {@code Z7-C04}/{@code Z7-C05}).
     */
    public static VectorTextSurface buildVehicleMarkingSurface(
            String surfaceId, long groupId, long revision, RenderPose panelRootPose,
            AABB localBounds, int slots, PanelMarkingProfile profile,
            SignageCellData.VehicleMarkingPanel panel) {
        return buildVehicleMarkingSurface(surfaceId, groupId, revision, panelRootPose,
                localBounds, slots, profile, panel, null, null, null);
    }

    /**
     * Strong-typed vehicle marking emitter accepting BOTH explicit captured {@code (surfaceDepthZ, harmonyOffsetY)}
     * and an optional curved {@link PanelMarkingProfile} for Z0 {@link SignageCellData.VehicleMarkingPanel}.
     */
    public static VectorTextSurface buildVehicleMarkingSurface(
            String surfaceId, long groupId, long revision, RenderPose panelRootPose,
            AABB localBounds, int slots, double surfaceDepthZ, double harmonyOffsetY,
            PanelMarkingProfile profile, SignageCellData.VehicleMarkingPanel panel) {
        var layout = new VehicleMarkingLayout(localBounds, slots, profile, surfaceDepthZ, harmonyOffsetY);
        if (panel != null) layout.add(SignageToolService.fromCellData(panel));
        return layout.build(surfaceId, groupId, revision, panelRootPose);
    }

    /**
     * Mesh-aware Z0 {@link SignageCellData.VehicleMarkingPanel} vehicle marking emitter.
     */
    public static VectorTextSurface buildVehicleMarkingSurface(
            String surfaceId, long groupId, long revision, RenderPose panelRootPose,
            AABB localBounds, int slots, PanelMarkingProfile profile,
            SignageCellData.VehicleMarkingPanel panel,
            PartTriangleSource triangleSource, String modelId, String materialId) {
        return buildVehicleMarkingSurface(surfaceId, groupId, revision, panelRootPose, localBounds, slots, profile,
                panel == null ? null : SignageToolService.fromCellData(panel), triangleSource, modelId, materialId);
    }

    /**
     * Curved/flat vehicle marking emitter taking {@link PanelMarkingProfile} and raw label/field arrays
     * ({@code D3-07} vertical depth profile + {@code D3-17} font metrics).
     */
    public static VectorTextSurface buildVehicleMarkingSurface(
            String surfaceId, long groupId, long revision, RenderPose panelRootPose,
            AABB localBounds, int slots, PanelMarkingProfile profile,
            PanelLabelData[] labels, int[] harmony, boolean hasMarkingText, int markingSlot,
            PanelMarkingStyle style, int markingColorRgb, boolean descriptionLeft,
            String[] emuFields3, String[] series25Fields5) {
        var layout = VehicleMarkingLayout.forProfile(localBounds, slots, profile);
        addAttachments(layout, slots, labels, harmony);
        if (hasMarkingText) {
            layout.marking(markingSlot, style, markingColorRgb, descriptionLeft, emuFields3, series25Fields5);
        }
        return layout.build(surfaceId, groupId, revision, panelRootPose);
    }

    /**
     * Legacy planar vehicle marking panel overlay Channel B surface (preserved for backward compatibility
     * with flat GUI previews and tests; curved panels should pass {@link PanelMarkingProfile}).
     */
    public static VectorTextSurface buildVehicleMarkingSurface(
            String surfaceId, long groupId, long revision, RenderPose panelRootPose,
            AABB localBounds, int slots, double surfaceDepthZ, double harmonyOffsetY,
            PanelLabelData[] labels, int[] harmony, boolean hasMarkingText, int markingSlot,
            PanelMarkingStyle style, int markingColorRgb, boolean descriptionLeft,
            String[] emuFields3, String[] series25Fields5) {
        var layout = new VehicleMarkingLayout(localBounds, slots, null, surfaceDepthZ, harmonyOffsetY);
        addAttachments(layout, slots, labels, harmony);
        if (hasMarkingText) {
            layout.marking(markingSlot, style, markingColorRgb, descriptionLeft, emuFields3, series25Fields5);
        }
        return layout.build(surfaceId, groupId, revision, panelRootPose);
    }

    private static void addAttachments(VehicleMarkingLayout layout, int slots, PanelLabelData[] labels, int[] harmony) {
        int count = Math.max(labels == null ? 0 : labels.length, harmony == null ? 0 : harmony.length);
        for (int i = 0; i < Math.min(slots, count); i++) {
            if (harmony != null && i < harmony.length) layout.emblem(i, harmony[i]);
            if (labels != null && i < labels.length && labels[i] != null) layout.label(i, labels[i].toPanelTextData());
        }
    }

    // =========================================================================
    // 7. 25G DC600V End-Face Markings (delegated to HeadPlateSurfaceEmitter)
    // =========================================================================

    /** Delegates to {@link HeadPlateSurfaceEmitter#buildCarriage25gEndFaceSurfaces}. */
    public static List<VectorTextSurface> build25gEndFaceMarkingsSurfaces(
            String idPrefix, long ownerGroupId, long revision,
            Cell cell, Face facing, SignDataModels.EndFace25gMarkings markings) {
        return HeadPlateSurfaceEmitter.buildCarriage25gEndFaceSurfaces(
                idPrefix, ownerGroupId, revision, cell, facing, markings);
    }

    /** Legacy {@link EndFace25gData} overload delegating cleanly to {@link HeadPlateSurfaceEmitter}. */
    public static List<VectorTextSurface> build25gEndFaceMarkingsSurfaces(
            String idPrefix, long ownerGroupId, long revision,
            Cell cell, Face facing, EndFace25gData m) {
        SignDataModels.EndFace25gMarkings markings = m == null
                ? SignDataModels.EndFace25gMarkings.DEFAULT : m.toMarkings();
        return HeadPlateSurfaceEmitter.buildCarriage25gEndFaceSurfaces(
                idPrefix, ownerGroupId, revision, cell, facing, markings);
    }

    // =========================================================================
    // 8. Live Channel D GUI Preview for PanelTextScreen
    // =========================================================================

    /** Channel D GUI preview request for {@code PanelTextScreen} with curved {@link PanelMarkingProfile} support. */
    public static Viewport3DRequest buildPanelTextPreviewViewport(
            String requestId, String panelBlockGeometryId, AABB localBounds, int slot,
            PanelMarkingProfile profile, PanelTextData draftLabel, long revision, int pixelW, int pixelH) {
        var layout = VehicleMarkingLayout.forProfile(localBounds, slot + 1, profile);
        return preview(requestId, panelBlockGeometryId, localBounds, slot, layout, draftLabel, revision, pixelW, pixelH);
    }

    /** Channel D GUI preview request for {@code PanelTextScreen} (legacy signature, zero renderer imports in MC UI!). */
    public static Viewport3DRequest buildPanelTextPreviewViewport(
            String requestId, String panelBlockGeometryId, AABB localBounds, int slot,
            double surfaceDepthZ, PanelLabelData draftLabel, long revision, int pixelW, int pixelH) {
        var layout = new VehicleMarkingLayout(localBounds, slot + 1, null, surfaceDepthZ, 0.0);
        PanelTextData label = draftLabel == null || draftLabel.text().isBlank() ? null : draftLabel.toPanelTextData();
        return preview(requestId, panelBlockGeometryId, localBounds, slot, layout, label, revision, pixelW, pixelH);
    }

    private static Viewport3DRequest preview(
            String requestId, String panelBlockGeometryId, AABB localBounds, int slot, VehicleMarkingLayout layout,
            PanelTextData draftLabel, long revision, int pixelW, int pixelH) {
        ActionGroupFrame panelGroup = new ActionGroupFrame(
                1L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                1L, RenderPose.IDENTITY, Optional.empty(),
                List.of(ModelPartRef.of(panelBlockGeometryId, "atlas:blocks")),
                InstanceParams.DEFAULT);

        List<VectorTextSurface> surfaces = List.of();
        if (draftLabel != null && !draftLabel.isEmpty()) {
            layout.label(slot, draftLabel);
            surfaces = List.of(layout.build(requestId + "_label", 2L, revision, RenderPose.IDENTITY));
        }

        double cx = (localBounds.minX() + localBounds.maxX()) * 0.5;
        double cy = (localBounds.minY() + localBounds.maxY()) * 0.5;
        double cz = (localBounds.minZ() + localBounds.maxZ()) * 0.5;
        double span = Math.max((localBounds.maxX() - localBounds.minX()) + 0.5,
                (localBounds.maxY() - localBounds.minY()) + 0.5);
        double camDist = Math.max(1.8, span * 1.45);
        return new Viewport3DRequest(requestId, Viewport3DRequest.Target.GUI_VIEWPORT,
                Math.max(1, pixelW), Math.max(1, pixelH),
                camDist, 0.0, 0.0, 36.0, new Vec(cx, cy, cz),
                Viewport3DRequest.LightingPreset.STUDIO,
                List.of(panelGroup), List.of(), List.of(), surfaces);
    }

    // =========================================================================
    // Shared Coordinate & Typography Helpers
    // =========================================================================

    public static RenderPose blockFacingPose(Cell pos, Face facing) {
        double yawDeg = switch (facing) {
            case EAST -> -90.0;
            case SOUTH -> 180.0;
            case WEST -> 90.0;
            default -> 0.0;
        };
        Quat q = Quat.rotationY(Math.toRadians(yawDeg));
        Vec offset = q.rotate(new Vec(-0.5, 0.0, -0.5));
        return RenderPose.rigid(new Vec(pos.x() + 0.5 + offset.x(), pos.y(), pos.z() + 0.5 + offset.z()), q);
    }

    private static double oppositeYRotDeg(Face facing) {
        return switch (facing) {
            case SOUTH -> 180.0;
            case WEST -> -90.0;
            case EAST -> 90.0;
            default -> 0.0;
        };
    }

    private static int legacyTextColor(int rgb) {
        int r = (int) (((rgb >>> 16) & 0xFF) * 0.8f);
        int g = (int) (((rgb >>> 8) & 0xFF) * 0.8f);
        int b = (int) ((rgb & 0xFF) * 0.8f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
