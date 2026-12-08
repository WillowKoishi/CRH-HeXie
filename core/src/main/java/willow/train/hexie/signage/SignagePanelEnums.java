package willow.train.hexie.signage;

import java.util.Optional;

/**
 * Pure-Java canonical panel, floor/slab, upper-panel, display-mount, display-column,
 * attachment-hit, and Harmony-direction enums migrated verbatim from {@code H:\hexie}.
 *
 * <p>Exact counts preserved 1:1 for save/blockstate compatibility:
 * <ul>
 *   <li>{@link PanelTypes}: 21 bottom/mid livery panel types ({@code p25b .. m25m})</li>
 *   <li>{@link SlabTypes}: 13 floor &amp; direct-drainage toilet slab types ({@code s25b .. dcr200j})</li>
 *   <li>{@link UpperPanelTypes}: 12 upper-panel livery types ({@code p25ba .. cr200j_3})</li>
 *   <li>{@link PanelDisplayMountKind}: 7 shared electronic display mount layouts</li>
 *   <li>{@link PanelDisplayColumnKind}: 3 horizontal display installation columns</li>
 * </ul>
 */
public final class SignagePanelEnums {
    private SignagePanelEnums() {}

    /**
     * Exact 21 bottom/mid panel livery types verbatim from {@code core/util/enums/PanelTypes.java}.
     */
    public enum PanelTypes {
        P25B("p25b"),
        P25G("p25g"),
        P25ZA("p25za"),
        P25ZB("p25zb"),
        P25ZC("p25zc"),
        P25TA("p25ta"),
        P25TB("p25tb"),
        P25KA("p25ka"),
        P25KB("p25kb"), // 标识线
        P25KC("p25kc"),
        M25B("m25b"),
        M25G("m25g"),
        M25Z("m25z"),
        M25T("m25t"),
        M25KA("m25ka"), // 细线
        M25KB("m25kb"), // 标识线 / 粗线
        P25BM("p25bm"),
        P25GM("p25gm"),
        P25KM("p25km"),
        P25TM("p25tm"),
        M25M("m25m");

        private static final PanelTypes[] VALUES = values();
        private final String serializedName;

        PanelTypes(String serializedName) {
            this.serializedName = serializedName;
        }

        public String serializedName() {
            return serializedName;
        }

        @Override
        public String toString() {
            return serializedName;
        }

        /** Exact default carriage-type sign color from {@code CarriageTypeSignEntity.java:60-67}. */
        public int defaultSignColor() {
            return switch (this) {
                case P25B, P25BM -> SignTypography.YELLOW2;
                case P25G, P25GM -> SignTypography.RED;
                case P25ZA, P25ZB, P25ZC -> SignTypography.BLUE2;
                case P25TA, P25TB, P25TM -> SignTypography.BLUE3;
                case P25KA, P25KB, P25KC, P25KM -> SignTypography.BLUE;
                default -> SignTypography.YELLOW;
            };
        }

        /** Next entry in the 21-type wrap-around cycle (matches {@code TrainPanelItem.use}). */
        public PanelTypes next() {
            return VALUES[(ordinal() + 1) % VALUES.length];
        }

        /** Previous entry in the 21-type wrap-around cycle. */
        public PanelTypes previous() {
            return VALUES[(ordinal() - 1 + VALUES.length) % VALUES.length];
        }

        /** Matches original {@code PanelTypes.encode(String)}, defaulting to {@link #P25B}. */
        public static PanelTypes encode(String str) {
            return fromName(str, P25B);
        }

        public static PanelTypes fromName(String name) {
            return fromName(name, P25B);
        }

        public static PanelTypes fromName(String name, PanelTypes fallback) {
            if (name != null) {
                for (PanelTypes value : VALUES) {
                    if (value.serializedName.equals(name)) {
                        return value;
                    }
                }
            }
            return fallback;
        }
    }

    /**
     * Exact 13 slab/floor and direct-drainage toilet types verbatim from {@code core/util/enums/SlabTypes.java}.
     * ({@code S} -> 地板, {@code D} -> 便池).
     */
    public enum SlabTypes {
        S25B("s25b"),
        D25B("d25b"),
        S25G("s25g"),
        D25G("d25g"),
        S25Z("s25z"),
        D25Z("d25z"),
        S25K("s25k"),
        D25K("d25k"),
        S25T("s25t"),
        D25T("d25t"),
        S25M("s25m"),
        CR200J("cr200j"),
        DCR200J("dcr200j");

        private static final SlabTypes[] VALUES = values();
        private final String serializedName;

        SlabTypes(String serializedName) {
            this.serializedName = serializedName;
        }

        public String serializedName() {
            return serializedName;
        }

        @Override
        public String toString() {
            return serializedName;
        }

        /** True for direct-drainage toilet slabs ({@code D25B..D25T, DCR200J}). */
        public boolean isToiletSlab() {
            return switch (this) {
                case D25B, D25G, D25Z, D25K, D25T, DCR200J -> true;
                default -> false;
            };
        }

        /**
         * Exact speed-sign slab face height predicate from {@code TrainSpeedSignEntityRenderer.java:54-57}.
         * Returns {@code true} for {@code S25B, S25G, S25Z, S25K, S25T, S25M, DCR200J} (offset {@code 6/16}),
         * {@code false} for all other slabs (offset {@code 0.1}).
         */
        public boolean usesUpperSpeedSignHeight() {
            return switch (this) {
                case S25B, S25G, S25Z, S25K, S25T, S25M, DCR200J -> true;
                default -> false;
            };
        }

        /** Exact speed-sign Y offset in blocks from {@code TrainSpeedSignEntityRenderer.java:54-57}. */
        public double speedSignTextOffsetY() {
            return usesUpperSpeedSignHeight() ? 6.0 / 16.0 : 0.1;
        }

        public static SlabTypes encode(String str) {
            return fromName(str, S25B);
        }

        public static SlabTypes fromName(String name) {
            return fromName(name, S25B);
        }

        public static SlabTypes fromName(String name, SlabTypes fallback) {
            if (name != null) {
                for (SlabTypes value : VALUES) {
                    if (value.serializedName.equals(name)) {
                        return value;
                    }
                }
            }
            return fallback;
        }
    }

    /**
     * Exact 12 upper-panel livery types verbatim from {@code core/util/enums/UpperPanelTypes.java}.
     */
    public enum UpperPanelTypes {
        P25BA("p25ba"),
        P25BB("p25bb"),
        P25G("p25g"),
        P25Z("p25z"),
        P25K("p25k"),
        P25TA("p25ta"),
        P25TB("p25tb"),
        P25TC("p25tc"),
        M25A("m25a"),
        M25B("m25b"),
        CR200J("cr200j"),
        CR200J_3("cr200j_3");

        private static final UpperPanelTypes[] VALUES = values();
        private final String serializedName;

        UpperPanelTypes(String serializedName) {
            this.serializedName = serializedName;
        }

        public String serializedName() {
            return serializedName;
        }

        @Override
        public String toString() {
            return serializedName;
        }

        public static UpperPanelTypes encode(String str) {
            return fromName(str, P25BA);
        }

        public static UpperPanelTypes fromName(String name) {
            return fromName(name, P25BA);
        }

        public static UpperPanelTypes fromName(String name, UpperPanelTypes fallback) {
            if (name != null) {
                for (UpperPanelTypes value : VALUES) {
                    if (value.serializedName.equals(name)) {
                        return value;
                    }
                }
            }
            return fallback;
        }
    }

    /**
     * Exact 7 electronic passenger display mount layouts verbatim from
     * {@code world/blocks/signs/PanelDisplayMount.java}, 1:1 isomorphic to {@link PanelDisplayLayout}.
     */
    public enum PanelDisplayMountKind {
        NONE("none", 0, true),
        NUMBER_LEFT("number_left", 1, true),
        NUMBER_RIGHT("number_right", 1, false),
        SIGN_LEFT("sign_left", 2, false),
        SIGN_RIGHT("sign_right", 2, true),
        NUMBER_LEFT_SIGN_RIGHT("number_left_sign_right", 3, true),
        SIGN_LEFT_NUMBER_RIGHT("sign_left_number_right", 3, false);

        private static final PanelDisplayMountKind[] VALUES = values();
        private final String serializedName;
        private final int mask;
        private final boolean numberLeft;

        PanelDisplayMountKind(String serializedName, int mask, boolean numberLeft) {
            this.serializedName = serializedName;
            this.mask = mask;
            this.numberLeft = numberLeft;
        }

        public String serializedName() {
            return serializedName;
        }

        @Override
        public String toString() {
            return serializedName;
        }

        public boolean hasNumber() {
            return (mask & 1) != 0;
        }

        public boolean hasSign() {
            return (mask & 2) != 0;
        }

        public boolean numberLeft() {
            return numberLeft;
        }

        public PanelDisplayMountKind add(boolean number) {
            return of(mask | (number ? 1 : 2), numberLeft);
        }

        public PanelDisplayMountKind remove(boolean number) {
            return of(mask & ~(number ? 1 : 2), numberLeft);
        }

        public PanelDisplayMountKind swap() {
            return of(mask, !numberLeft);
        }

        public PanelDisplayLayout toLayout() {
            return PanelDisplayLayout.valueOf(name());
        }

        public static PanelDisplayMountKind fromLayout(PanelDisplayLayout layout) {
            return layout == null ? NONE : valueOf(layout.name());
        }

        public static PanelDisplayMountKind fromName(String name) {
            if (name != null) {
                for (PanelDisplayMountKind value : VALUES) {
                    if (value.serializedName.equals(name)) {
                        return value;
                    }
                }
            }
            return NONE;
        }

        private static PanelDisplayMountKind of(int mask, boolean left) {
            return switch (mask) {
                case 1 -> left ? NUMBER_LEFT : NUMBER_RIGHT;
                case 2 -> left ? SIGN_RIGHT : SIGN_LEFT;
                case 3 -> left ? NUMBER_LEFT_SIGN_RIGHT : SIGN_LEFT_NUMBER_RIGHT;
                default -> NONE;
            };
        }
    }

    /**
     * Exact 3 horizontal electronic-display installation columns relative to the panel root,
     * viewed from the painted exterior (verbatim from {@code world/blocks/signs/PanelDisplayColumn.java}).
     */
    public enum PanelDisplayColumnKind {
        ROOT("root", 0),
        NEGATIVE("negative", -1),
        POSITIVE("positive", 1);

        private static final PanelDisplayColumnKind[] VALUES = values();
        private final String serializedName;
        private final int offset;

        PanelDisplayColumnKind(String serializedName, int offset) {
            this.serializedName = serializedName;
            this.offset = offset;
        }

        public String serializedName() {
            return serializedName;
        }

        @Override
        public String toString() {
            return serializedName;
        }

        public int offset() {
            return offset;
        }

        /** Horizontal reflection reverses exterior-right (matches {@code PanelDisplayColumn.mirror}). */
        public PanelDisplayColumnKind mirrored() {
            return switch (this) {
                case ROOT -> ROOT;
                case NEGATIVE -> POSITIVE;
                case POSITIVE -> NEGATIVE;
            };
        }

        public static Optional<PanelDisplayColumnKind> fromOffset(int offset) {
            for (PanelDisplayColumnKind value : VALUES) {
                if (value.offset == offset) {
                    return Optional.of(value);
                }
            }
            return Optional.empty();
        }

        public static PanelDisplayColumnKind fromName(String name) {
            if (name != null) {
                for (PanelDisplayColumnKind value : VALUES) {
                    if (value.serializedName.equals(name)) {
                        return value;
                    }
                }
            }
            return ROOT;
        }
    }

    /**
     * Exact 7 panel attachment ray-hit kinds verbatim from {@code PanelAttachmentHit.java}.
     */
    public enum PanelAttachmentHitKind {
        NONE,
        SIGN,
        NUMBER,
        LEGACY,
        PANEL_TEXT,
        HARMONY,
        MARKING_FIELDS
    }

    /**
     * Exact CRH Harmony ("和谐号") side-emblem slot direction codes verbatim from
     * {@code CRH2PartEntity.harmony} ({@code 0 = none, 1 = left, 2 = right}).
     */
    public enum HarmonyDirection {
        NONE(0),
        LEFT(1),
        RIGHT(2);

        private final int code;

        HarmonyDirection(int code) {
            this.code = code;
        }

        public int code() {
            return code;
        }

        /** Matches {@code CRH2PartEntity.toggleHarmony}: swaps {@code 1 <-> 2}, keeps {@code 0}. */
        public HarmonyDirection toggled() {
            return switch (this) {
                case NONE -> NONE;
                case LEFT -> RIGHT;
                case RIGHT -> LEFT;
            };
        }

        public static HarmonyDirection fromCode(int code) {
            return switch (code) {
                case 1 -> LEFT;
                case 2 -> RIGHT;
                default -> NONE;
            };
        }
    }
}
