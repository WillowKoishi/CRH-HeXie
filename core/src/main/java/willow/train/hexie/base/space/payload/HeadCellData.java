package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Pure-Java SSOT payload hierarchy for all 4 locomotive / EMU head block entities:
 * CRH2A ({@link Crh2Head}), CRH1A ({@link Crh1Head}), SS7D ({@link Ss7dHead}), and CR200J ({@link Cr200jFront}).
 */
public sealed interface HeadCellData extends CellPayload permits
        HeadCellData.Crh2Head,
        HeadCellData.Crh1Head,
        HeadCellData.Ss7dHead,
        HeadCellData.Cr200jFront {

    int SUB_CRH2 = 0x01;
    int SUB_CRH1 = 0x02;
    int SUB_SS7D = 0x03;
    int SUB_CR200J = 0x04;

    int subTag();

    @Override
    default int typeTag() {
        return TAG_HEAD;
    }

    /**
     * CRH2A head payload verbatim to {@code CRH2HeadEntity} &amp; {@code HeadBogey}:
     * editable head number (max 32 code points), integrated DT206 head bogey enable flag and
     * {@link BogeyCellData}, plus optional opaque physical-bogey bytes preserved across save/load.
     */
    record Crh2Head(
            String number,
            boolean bogeyEnabled,
            BogeyCellData bogey,
            byte[] physicalBogeyOpaque
    ) implements HeadCellData {

        public static final int MAX_LENGTH = 32;
        public static final String DEFAULT_BOGEY_STYLE = BogeyCellData.DEFAULT_HEAD_BOGEY_STYLE;
        public static final int MAX_PHYSICAL_OPAQUE_BYTES = 262_144;

        public static final Crh2Head DEFAULT = new Crh2Head(
                "", false, BogeyCellData.defaultHeadBogey(Face.NORTH), new byte[0]);

        public Crh2Head {
            number = clean(number);
            if (bogey == null) {
                bogey = BogeyCellData.defaultHeadBogey(Face.NORTH);
            } else if (bogey.bogeyTypeId().isEmpty()) {
                bogey = bogey.withBogeyTypeId(DEFAULT_BOGEY_STYLE).withHeadMounted(true);
            } else if (!bogey.headMounted()) {
                bogey = bogey.withHeadMounted(true);
            }
            if (physicalBogeyOpaque == null) {
                physicalBogeyOpaque = new byte[0];
            } else {
                if (physicalBogeyOpaque.length > MAX_PHYSICAL_OPAQUE_BYTES) {
                    throw new IllegalArgumentException(
                            "physicalBogeyOpaque exceeds max bytes: " + physicalBogeyOpaque.length);
                }
                physicalBogeyOpaque = physicalBogeyOpaque.clone();
            }
        }

        public Crh2Head(String number, boolean bogeyEnabled, BogeyCellData bogey) {
            this(number, bogeyEnabled, bogey, new byte[0]);
        }

        public static String clean(String text) {
            return PayloadUtil.cleanControlAndFormat(text, MAX_LENGTH);
        }

        @Override
        public byte[] physicalBogeyOpaque() {
            return physicalBogeyOpaque.clone();
        }

        public boolean hasPhysicalBogeyOpaque() {
            return physicalBogeyOpaque.length > 0;
        }

        public String bogeyStyle() {
            return bogey.bogeyTypeId().isEmpty() ? DEFAULT_BOGEY_STYLE : bogey.bogeyTypeId();
        }

        public boolean upsideDown() {
            return bogey.upsideDown();
        }

        public Crh2Head withNumber(String nextNumber) {
            return new Crh2Head(nextNumber, bogeyEnabled, bogey, physicalBogeyOpaque);
        }

        public Crh2Head withBogey(boolean enabled, BogeyCellData nextBogey) {
            return new Crh2Head(number, enabled, nextBogey, physicalBogeyOpaque);
        }

        /** Exact longitudinal reorientation matching {@code CRH2HeadEntity.reorientBogey(before, after)}. */
        public Crh2Head reorientBogey(Face before, Face after) {
            return new Crh2Head(number, bogeyEnabled, bogey.reorient(before, after), physicalBogeyOpaque);
        }

        /** Facing-aware CW rotation delegating directly to {@link #reorientBogey(Face, Face)}. */
        public Crh2Head rotateCW(int steps, Face sourceFacing) {
            int s = CellPayload.normalizeQuarterTurns(steps);
            if (s == 0) return this;
            Face after = PayloadUtil.rotateFaceCW(sourceFacing, s);
            return reorientBogey(sourceFacing, after);
        }

        @Override
        public Crh2Head rotateCW(int steps) {
            return new Crh2Head(number, bogeyEnabled, bogey.rotateCW(steps), physicalBogeyOpaque);
        }

        @Override
        public int subTag() {
            return SUB_CRH2;
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof Crh2Head that
                    && bogeyEnabled == that.bogeyEnabled
                    && number.equals(that.number)
                    && bogey.equals(that.bogey)
                    && Arrays.equals(physicalBogeyOpaque, that.physicalBogeyOpaque);
        }

        @Override
        public int hashCode() {
            int h = Objects.hash(number, bogeyEnabled, bogey);
            return 31 * h + Arrays.hashCode(physicalBogeyOpaque);
        }

        @Override
        public String toString() {
            return "Crh2Head[number=" + number + ", bogeyEnabled=" + bogeyEnabled
                    + ", bogey=" + bogey + ", physicalBogeyOpaque=" + physicalBogeyOpaque.length + "B]";
        }
    }

    /**
     * CRH1A head cover and telescoping coupler animation payload verbatim to
     * {@code CRH1HeadEntity} &amp; {@code CRH1HeadAnimation}.
     */
    record Crh1Head(
            boolean hasAnimation,
            float animFrom,
            long animStartTick,
            boolean animTargetOpen
    ) implements HeadCellData {

        public static final double DURATION = 32.0;
        public static final double EXTENSION = 0.350;

        public static final Crh1Head DEFAULT = new Crh1Head(false, 0f, 0L, false);

        public Crh1Head {
            animFrom = PayloadUtil.clampFinite(animFrom, 0f, 1f, 0f);
        }

        public Crh1Head(float animFrom, long animStartTick, boolean animTargetOpen) {
            this(true, animFrom, animStartTick, animTargetOpen);
        }

        /** Evaluates normalized cover+coupler timeline progress in {@code [0, 1]} at game time {@code time}. */
        public float progress(boolean stateOpen, double time) {
            float target = hasAnimation ? (animTargetOpen ? 1f : 0f) : (stateOpen ? 1f : 0f);
            if (!hasAnimation) return target;
            double elapsed = Math.max(0.0, time - animStartTick);
            return PayloadUtil.approach(animFrom, target, (float) (elapsed / DURATION));
        }

        public static float withdraw(float progress) {
            return PayloadUtil.clampFinite(progress / 0.125f, 0f, 1f, 0f);
        }

        public static float open(float progress) {
            return PayloadUtil.clampFinite((progress - 0.125f) / 0.625f, 0f, 1f, 0f);
        }

        public static float extension(float progress) {
            return PayloadUtil.clampFinite((progress - 0.75f) / 0.25f, 0f, 1f, 0f);
        }

        public boolean ready(boolean stateOpen, double time) {
            return stateOpen && extension(progress(stateOpen, time)) >= 1f;
        }

        public Crh1Head beginAnimation(boolean currentStateOpen, long nowTick) {
            float current = progress(currentStateOpen, nowTick);
            return new Crh1Head(true, current, nowTick, !currentStateOpen);
        }

        @Override
        public int subTag() {
            return SUB_CRH1;
        }
    }

    /**
     * SS7D locomotive head plate lettering and end-marker payload verbatim to {@code SS7DHeadEntity}.
     */
    record Ss7dHead(
            String digits,
            String bureau,
            String depot,
            boolean depotVisible,
            boolean secondEnd
    ) implements HeadCellData {

        public static final String DEFAULT_DIGITS = "0001";
        public static final int MAX_UNIT_LENGTH = 12;

        public static final Ss7dHead DEFAULT = new Ss7dHead(DEFAULT_DIGITS, "", "", true, false);

        public Ss7dHead {
            digits = validDigits(digits) ? digits : DEFAULT_DIGITS;
            bureau = validUnit(bureau) ? bureau.strip() : "";
            depot = validUnit(depot) ? depot.strip() : "";
        }

        public static boolean validDigits(String value) {
            return value != null
                    && value.length() == 4
                    && value.chars().allMatch(c -> c >= '0' && c <= '9');
        }

        public static boolean validUnit(String value) {
            return value != null
                    && value.length() <= MAX_UNIT_LENGTH
                    && value.codePoints().noneMatch(c -> Character.isISOControl(c)
                            || Character.getType(c) == Character.FORMAT
                            || c == 0xA7);
        }

        public static boolean hasSidePlates(String value) {
            return !validDigits(value) || Integer.parseInt(value) <= 2;
        }

        public boolean hasSidePlates() {
            return hasSidePlates(digits);
        }

        public String endLabel() {
            return secondEnd ? "II" : "I";
        }

        public String depotLabel() {
            return (bureau.isBlank() ? "X" : bureau) + "局" + (depot.isBlank() ? "X" : depot) + "段";
        }

        public Ss7dHead withDigits(String nextDigits) {
            return validDigits(nextDigits)
                    ? new Ss7dHead(nextDigits, bureau, depot, depotVisible, secondEnd)
                    : this;
        }

        public Ss7dHead withDepot(String nextBureau, String nextDepot, boolean visible) {
            if (!validUnit(nextBureau) || !validUnit(nextDepot)) return this;
            return new Ss7dHead(digits, nextBureau.strip(), nextDepot.strip(), visible, secondEnd);
        }

        public Ss7dHead withSecondEnd(boolean nextSecondEnd) {
            return new Ss7dHead(digits, bureau, depot, depotVisible, nextSecondEnd);
        }

        @Override
        public int subTag() {
            return SUB_SS7D;
        }
    }

    /**
     * CR200J front fairing and windshield state payload verbatim to {@code CR200jFrontBlockEntity}.
     */
    record Cr200jFront(
            boolean fairingOpen,
            boolean windShieldActive
    ) implements HeadCellData {

        public static final Cr200jFront DEFAULT = new Cr200jFront(false, true);

        public Cr200jFront withFairingOpen(boolean nextFairingOpen) {
            return new Cr200jFront(nextFairingOpen, windShieldActive);
        }

        public Cr200jFront withWindShieldActive(boolean nextWindShieldActive) {
            return new Cr200jFront(fairingOpen, nextWindShieldActive);
        }

        public Cr200jFront toggleFairing() {
            return new Cr200jFront(!fairingOpen, windShieldActive);
        }

        public Cr200jFront toggleWindShield() {
            return new Cr200jFront(fairingOpen, !windShieldActive);
        }

        @Override
        public int subTag() {
            return SUB_CR200J;
        }
    }
}
