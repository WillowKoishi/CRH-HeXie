package willow.train.hexie.animation.bogey;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java port of legacy {@code BogeySuspensionModels} and {@code BogeySuspensionPartsRenderer}.
 * Preserves all 9 built-in bogey suspension assemblies and every authored anchor coordinate verbatim.
 */
public final class BogeySuspensionCatalog {
    public enum Attachment { BODY, FRAME, TRANSLATION, LINK, SLEEVE, BODY_SLEEVE, PISTON }

    public record PartSpec(
            String geometryId,
            Attachment attachment,
            Vec frameAnchor,
            Vec bodyAnchor,
            double pistonReach
    ) {
        public PartSpec {
            Objects.requireNonNull(geometryId, "geometryId");
            Objects.requireNonNull(attachment, "attachment");
        }
    }

    public record EvaluatedPart(String geometryId, Mat4 localTransform) {}

    public static final class SuspensionModel {
        private final String directory;
        private final double frameOffset;
        private final List<PartSpec> parts;
        private final Mat4 offset;

        private SuspensionModel(String directory, double frameOffset, List<PartSpec> parts) {
            this.directory = directory;
            this.frameOffset = frameOffset;
            this.parts = List.copyOf(parts);
            this.offset = Mat4.translation(0, frameOffset, 0);
        }

        public String directory() { return directory; }
        public double frameOffset() { return frameOffset; }
        public List<PartSpec> parts() { return parts; }

        /**
         * Evaluates all suspension part transforms in bogey-local coordinates, verbatim to
         * {@code BogeySuspensionPartsRenderer.render(...)}.
         */
        public List<EvaluatedPart> evaluate(Mat4 bodyInBogey, boolean reversed, double modelYawDeg) {
            List<EvaluatedPart> out = new ArrayList<>(parts.size());
            evaluate(bodyInBogey, reversed, modelYawDeg, (index, id, base, part) ->
                    out.add(new EvaluatedPart(id, base.mul(part))));
            return List.copyOf(out);
        }

        @FunctionalInterface
        interface PartSink {
            void accept(int index, String geometryId, Mat4 base, Mat4 part);
        }

        void evaluate(Mat4 bodyInBogey, boolean reversed, double modelYawDeg, PartSink sink) {
            Mat4 body = BogeyLinkMath.inModelSpace(bodyInBogey, reversed, frameOffset);
            Mat4 basePrefix = offset;
            if (modelYawDeg != 0.0) {
                double rad = Math.toRadians(modelYawDeg);
                Mat4 yaw = Mat4.rotationY(rad);
                body = Mat4.rotationY(-rad).mul(body).mul(yaw);
                basePrefix = yaw.mul(offset);
            }
            for (int i = 0; i < parts.size(); i++) {
                PartSpec part = parts.get(i);
                Mat4 transform = switch (part.attachment()) {
                    case BODY -> body;
                    case FRAME -> Mat4.IDENTITY;
                    case TRANSLATION -> BogeyLinkMath.translationAt(body, part.bodyAnchor());
                    case LINK, SLEEVE -> BogeyLinkMath.between(
                            part.frameAnchor(), part.bodyAnchor(),
                            body.transformPosition(part.bodyAnchor()),
                            part.attachment() == Attachment.LINK);
                    case BODY_SLEEVE -> BogeyLinkMath.between(
                            part.bodyAnchor(), part.frameAnchor(),
                            body.transformPosition(part.bodyAnchor()),
                            part.frameAnchor(), false);
                    case PISTON -> BogeyLinkMath.telescopicPiston(
                            part.frameAnchor(), part.bodyAnchor(),
                            body.transformPosition(part.bodyAnchor()),
                            part.pistonReach());
                };
                sink.accept(i, part.geometryId(), basePrefix, transform);
            }
        }
    }

    private static final class Builder {
        private final String directory;
        private final double frameOffset;
        private final List<PartSpec> parts = new ArrayList<>();

        private Builder(String directory, double frameOffset, boolean airSpring) {
            this.directory = directory;
            this.frameOffset = frameOffset;
            if (airSpring) translated("air_spring_upper", new Vec(0.0, 0.0, 0.0));
        }

        private String partId(String name) {
            return "hexie:block/bogey/" + directory + "/" + name;
        }

        Builder attached(String name, Attachment attachment) {
            parts.add(new PartSpec(partId(name), attachment, null, null, 0.0));
            return this;
        }

        Builder translated(String name, Vec bodyAnchor) {
            parts.add(new PartSpec(partId(name), Attachment.TRANSLATION, null, bodyAnchor, 0.0));
            return this;
        }

        Builder link(String name, Vec frame, Vec body, boolean stretch) {
            parts.add(new PartSpec(partId(name), stretch ? Attachment.LINK : Attachment.SLEEVE, frame, body, 0.0));
            return this;
        }

        Builder bodySleeve(String name, Vec frame, Vec body) {
            parts.add(new PartSpec(partId(name), Attachment.BODY_SLEEVE, frame, body, 0.0));
            return this;
        }

        Builder piston(String name, Vec frame, Vec body, double restReach) {
            parts.add(new PartSpec(partId(name), Attachment.PISTON, frame, body, restReach));
            return this;
        }

        SuspensionModel build() {
            return new SuspensionModel(directory, frameOffset, parts);
        }
    }

    public static final SuspensionModel CW2 = longitudinal("hx_standard", 0.0, true,
            1.340625, 0.921875, 0.834375, 0.184375, 0.184375, false);
    public static final SuspensionModel SW160 = longitudinal("sw160", 0.264, true,
            1.4125, 0.56875, 0.326492915, -0.484375, -0.484375, true);
    public static final SuspensionModel PK209P = longitudinal("pk209p", 0.91, false,
            1.5, 0.225, 0.496875, -0.3375, -0.33125, true);
    public static final SuspensionModel SW220K = sw220k();
    public static final SuspensionModel DT206 = emu("dt206");
    public static final SuspensionModel SKTB200 = emu("sktb200");
    public static final SuspensionModel CRH1A_MOTOR = crh1a("crh1a_motor", true);
    public static final SuspensionModel CRH1A_TRAILER = crh1a("crh1a_trailer", false);
    public static final SuspensionModel DF11G = df11g();

    private static final Map<String, SuspensionModel> BY_KEY;
    static {
        Map<String, SuspensionModel> map = new LinkedHashMap<>();
        map.put("cw2", CW2);
        map.put("hx_standard", CW2);
        map.put("sw160", SW160);
        map.put("pk209p", PK209P);
        map.put("sw220k", SW220K);
        map.put("dt206", DT206);
        map.put("sktb200", SKTB200);
        map.put("crh1a_motor", CRH1A_MOTOR);
        map.put("crh1a_trailer", CRH1A_TRAILER);
        map.put("df11g", DF11G);
        BY_KEY = Map.copyOf(map);
    }

    private BogeySuspensionCatalog() {}

    public static SuspensionModel byKey(String key) {
        return BY_KEY.get(key);
    }

    public static Map<String, SuspensionModel> all() {
        return BY_KEY;
    }

    public static SuspensionModel longitudinal(String directory, double offset, boolean airSpring,
                                               double x, double y, double frameZ,
                                               double leftBodyZ, double rightBodyZ, boolean opposite) {
        Builder b = new Builder(directory, offset, airSpring).attached("bolster", Attachment.BODY);
        for (int side : new int[]{-1, 1}) {
            String name = side < 0 ? "left" : "right";
            double zSign = opposite ? side : 1.0;
            double bodyZ = side < 0 ? leftBodyZ : rightBodyZ;
            b.link("longitudinal_link_" + name,
                            new Vec(side * x, y, frameZ * zSign),
                            new Vec(side * x, y, bodyZ * zSign), true)
                    .attached("longitudinal_link_mount_" + name, Attachment.BODY);
        }
        return b.build();
    }

    public static SuspensionModel emu(String directory) {
        Builder b = new Builder(directory, 0.7726 + 5.0 / 16.0, true);
        for (int side : new int[]{-1, 1}) {
            String name = side < 0 ? "left" : "right";
            Vec frame = new Vec(side * 1.3625, -0.33125, -0.0625);
            Vec body = new Vec(side * 1.3625, -0.33125, -0.6875);
            b.link("rod_" + name + "_shaft", frame, body, true)
                    .link("rod_" + name + "_sleeve", frame, body, false)
                    .attached("rod_" + name + "_upper_mount", Attachment.BODY);
        }
        return b.build();
    }

    public static SuspensionModel crh1a(String directory, boolean motor) {
        Builder b = new Builder(directory, 0.8006, false)
                .attached("bolster", Attachment.BODY)
                .attached("primary_suspension", Attachment.FRAME)
                .attached("brakes", Attachment.FRAME)
                .attached("anti_roll_bar", Attachment.FRAME)
                .link("traction_rod", crh1aTractionAnchor(0.5), crh1aTractionAnchor(-10.8), true);
        if (motor) b.attached("motors", Attachment.FRAME);
        for (int side : new int[]{-1, 1}) {
            String name = side < 0 ? "left" : "right";
            b.translated("air_spring_" + name, new Vec(side * 15.15 / 16.0, 7.5 / 16.0, 0.0))
                    .link("vertical_damper_" + name,
                            new Vec(side * 9.2 / 16.0, -0.1 / 16.0, -4.5 / 16.0),
                            new Vec(side * 9.2 / 16.0, 8.3 / 16.0, -4.5 / 16.0), true)
                    .link("anti_roll_link_" + name,
                            new Vec(side * 9.2 / 16.0, -2.8 / 16.0, 3.6 / 16.0),
                            new Vec(side * 9.2 / 16.0, 8.3 / 16.0, 3.6 / 16.0), true);
            Vec frame = crh1aDamperAnchor(side, 9.2);
            Vec body = crh1aDamperAnchor(side, -2.8);
            // Source piston tip is 6/16 from the frame pivot, overlapping the sleeve by 0.6/16.
            b.piston("yaw_damper_" + name + "_shaft", frame, body, 6.0 / 16.0)
                    .bodySleeve("yaw_damper_" + name + "_sleeve", frame, body)
                    .attached("yaw_damper_" + name + "_upper_mount", Attachment.BODY);
        }
        return b.build();
    }

    private static Vec crh1aDamperAnchor(int side, double z) {
        double sin = Math.sin(Math.toRadians(5.0));
        double cos = Math.cos(Math.toRadians(5.0));
        return new Vec(side * 21.6 / 16.0, (1.8 - (z - 0.5) * sin) / 16.0, (0.5 + (z - 0.5) * cos) / 16.0);
    }

    private static Vec crh1aTractionAnchor(double z) {
        double sin = Math.sin(Math.toRadians(10.0));
        double cos = Math.cos(Math.toRadians(10.0));
        return new Vec(0.0, (0.7 + cos - z * sin) / 16.0, (5.6 + sin + z * cos) / 16.0);
    }

    public static SuspensionModel sw220k() {
        Builder b = new Builder("sw220k", 0.635, true);
        for (int side : new int[]{-1, 1}) {
            String name = side < 0 ? "left" : "right";
            Vec frame = new Vec(side * 1.3734375, 0.2696875, 0.0046875);
            Vec body = new Vec(side * 1.3734375, 0.2696875, 0.81796875);
            b.link("traction_rod_" + name, frame, body, true)
                    .attached("traction_frame_mount_" + name, Attachment.FRAME);
        }
        return b.build();
    }

    public static SuspensionModel df11g() {
        Builder b = new Builder("df11g", 0.375, false);
        for (int side : new int[]{-1, 1}) {
            String name = side < 0 ? "left" : "right";
            b.link("suspension_link_" + name + "_front",
                            new Vec(side * 1.34921875, 0.5987134742, 0.0195621395),
                            new Vec(side * 1.34921875, 1.157427795, 0.2894340427), true)
                    .link("suspension_link_" + name + "_rear",
                            new Vec(side * 1.34921875, 0.5987134742, -0.0195621395),
                            new Vec(side * 1.34921875, 1.153840138, -0.2980954134), true)
                    .link("traction_rod_" + name,
                            new Vec(side * 1.3734375, 0.5734375, -0.0140625),
                            new Vec(side * 1.3734375, 0.5734375, 1.0609375), true)
                    .attached("traction_top_" + name, Attachment.BODY)
                    .attached("suspension_frame_mount_" + name, Attachment.FRAME);
        }
        return b.build();
    }
}
