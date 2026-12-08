package willow.train.hexie.animation.emitter;

import java.util.Objects;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java SPI for authentic blockstate-aware lighting inspection inside running carriages.
 *
 * <p>Runtime platform adapters (e.g. {@code NeoForgeBlockLightInspector}) reconstruct the real
 * Minecraft {@code BlockState} from {@link BlockStateData#properties()} (honoring {@code lit=true},
 * candle counts, hanging lanterns, wall-torch facing, and {@code BakedModelMeshCompiler.ceilingEmitterOffsetY})
 * instead of inspecting {@code defaultBlockState()}.
 *
 * <p>Direct 1:1 contract port of original {@code H:\hexie}
 * {@code CreateContraptionCasters.java:312-319, 548-607} and
 * {@code BakedModelMeshCompiler.java:51-76}.
 */
@FunctionalInterface
public interface BlockLightInspector {

    /**
     * Exact 5-tier moving-carriage linear RGB color categories verbatim from
     * {@code CreateContraptionCasters.java:596-602}.
     */
    enum LightColorKind {
        /** Soul torch / wall torch / lantern / campfire / fire. */
        SOUL(new Vec(0.22, 0.72, 1.0)),
        /** Sea lantern / end rod / beacon. */
        COOL_SEA_END(new Vec(0.78, 0.91, 1.0)),
        /** Redstone torch / redstone wall torch. */
        REDSTONE(new Vec(1.0, 0.16, 0.07)),
        /** HeXie ceiling roof/shelf downward interior emitters. */
        CEILING_ROOF(new Vec(1.0, 0.94, 0.84)),
        /** Default warm moving-carriage emitter color. */
        WARM_DEFAULT(new Vec(1.0, 0.64, 0.30));

        private final Vec linearRgb;

        LightColorKind(Vec linearRgb) {
            this.linearRgb = linearRgb;
        }

        public Vec linearRgb() {
            return linearRgb;
        }

        /**
         * Classifies a block into the exact 5-tier priority table from
         * {@code CreateContraptionCasters.java:597-602}:
         * {@code SOUL -> COOL_SEA_END -> REDSTONE -> CEILING_ROOF -> WARM_DEFAULT}.
         */
        public static LightColorKind classify(BlockId blockId, boolean isCeilingRoof) {
            if (blockId != null && "minecraft".equals(blockId.namespace())) {
                switch (blockId.path()) {
                    case "soul_torch", "soul_wall_torch", "soul_lantern", "soul_campfire", "soul_fire":
                        return SOUL;
                    case "sea_lantern", "end_rod", "beacon":
                        return COOL_SEA_END;
                    case "redstone_torch", "redstone_wall_torch":
                        return REDSTONE;
                    default:
                        break;
                }
            }
            return isCeilingRoof ? CEILING_ROOF : WARM_DEFAULT;
        }
    }

    /** Emitter mounting geometry determining point-lamp offset vs 2x1x2 strip clustering. */
    enum LampMountKind {
        FULL_OR_STRIP,
        STANDING_TORCH,
        WALL_TORCH,
        STANDING_LANTERN,
        HANGING_LANTERN;

        /** True for torch/lantern mounts emitted as individual point lamps without strip clustering. */
        public boolean isPointLamp() {
            return this != FULL_OR_STRIP;
        }
    }

    /**
     * Inspected lighting and occlusion metadata for a single {@link BlockStateData}.
     *
     * @param emission       block light emission in {@code [0, 15]}
     * @param ceilingOffsetY local Y offset in {@code [0.20, 0.72]} beneath an opaque upper ceiling plate,
     *                       or {@link Double#NaN} if not a ceiling roof emitter
     * @param mountKind      point mount offset kind or {@link LampMountKind#FULL_OR_STRIP}
     * @param wallFacing     facing direction for {@link LampMountKind#WALL_TORCH}
     * @param colorKind      5-tier color category
     * @param solidBlocker   whether this cell blocks strip-cluster line-of-sight and centroids
     *                       (matching {@code state.canOcclude() || state.blocksMotion()})
     */
    record CellLightInfo(
            int emission,
            double ceilingOffsetY,
            LampMountKind mountKind,
            Face wallFacing,
            LightColorKind colorKind,
            boolean solidBlocker
    ) {
        public static final CellLightInfo NONE = new CellLightInfo(
                0, Double.NaN, LampMountKind.FULL_OR_STRIP, Face.NORTH, LightColorKind.WARM_DEFAULT, false);

        public CellLightInfo {
            if (emission < 0) {
                emission = 0;
            } else if (emission > 15) {
                emission = 15;
            }
            if (!Double.isFinite(ceilingOffsetY)) {
                ceilingOffsetY = Double.NaN;
            }
            mountKind = mountKind != null ? mountKind : LampMountKind.FULL_OR_STRIP;
            wallFacing = wallFacing != null ? wallFacing : Face.NORTH;
            colorKind = colorKind != null ? colorKind : LightColorKind.WARM_DEFAULT;
        }

        public boolean isCeilingRoof() {
            return Double.isFinite(ceilingOffsetY);
        }

        public boolean emitsLight() {
            return emission > 0;
        }

        public static CellLightInfo blocker() {
            return new CellLightInfo(
                    0, Double.NaN, LampMountKind.FULL_OR_STRIP, Face.NORTH, LightColorKind.WARM_DEFAULT, true);
        }

        public static CellLightInfo strip(int emission, LightColorKind colorKind, boolean solidBlocker) {
            return new CellLightInfo(
                    emission, Double.NaN, LampMountKind.FULL_OR_STRIP, Face.NORTH, colorKind, solidBlocker);
        }

        public static CellLightInfo ceilingRoof(int emission, double ceilingOffsetY,
                                                LightColorKind colorKind, boolean solidBlocker) {
            return new CellLightInfo(
                    emission, ceilingOffsetY, LampMountKind.FULL_OR_STRIP, Face.NORTH, colorKind, solidBlocker);
        }

        public static CellLightInfo standingTorch(int emission, LightColorKind colorKind) {
            return new CellLightInfo(
                    emission, Double.NaN, LampMountKind.STANDING_TORCH, Face.NORTH, colorKind, false);
        }

        public static CellLightInfo wallTorch(int emission, Face wallFacing, LightColorKind colorKind) {
            return new CellLightInfo(
                    emission, Double.NaN, LampMountKind.WALL_TORCH, wallFacing, colorKind, false);
        }

        public static CellLightInfo standingLantern(int emission, LightColorKind colorKind) {
            return new CellLightInfo(
                    emission, Double.NaN, LampMountKind.STANDING_LANTERN, Face.NORTH, colorKind, true);
        }

        public static CellLightInfo hangingLantern(int emission, LightColorKind colorKind) {
            return new CellLightInfo(
                    emission, Double.NaN, LampMountKind.HANGING_LANTERN, Face.NORTH, colorKind, true);
        }
    }

    /** Inspects an actual {@link BlockStateData} (including its blockstate properties) for lighting rules. */
    CellLightInfo inspect(BlockStateData state);

    /**
     * Exact pure-Java ceiling-emitter Y-offset threshold &amp; clamp formula from
     * {@code BakedModelMeshCompiler.java:71-73}:
     * returns {@code clamp(minUpperY - 0.28, 0.20, 0.72)} when {@code maxY >= 0.72} and
     * {@code doubleSidedProjectedAreaY * 0.5 >= 0.42}, otherwise {@link Double#NaN}.
     */
    static double computeCeilingOffsetY(double minUpperY, double maxY, double doubleSidedProjectedAreaY) {
        if (!Double.isFinite(minUpperY) || !Double.isFinite(maxY) || !Double.isFinite(doubleSidedProjectedAreaY)) {
            return Double.NaN;
        }
        if (maxY >= 0.72 && (doubleSidedProjectedAreaY * 0.5) >= 0.42) {
            return Math.max(0.20, Math.min(0.72, minUpperY - 0.28));
        }
        return Double.NaN;
    }

    /**
     * Pure-Java property-aware fallback inspector for headless {@code :core} tests and servers without a
     * Minecraft client model registry. Covers vanilla property-dependent emitters ({@code lit=true},
     * {@code hanging}, wall-torch {@code facing}, {@code candles}, {@code charges}, {@code pickles},
     * {@code level}) and HeXie's {@code hexie:ceilin_shelf} ceiling shelf emitter ({@code lightLevel=12}).
     */
    static BlockLightInspector pureJavaFallback() {
        return PureJavaFallbackInspector.INSTANCE;
    }

    final class PureJavaFallbackInspector implements BlockLightInspector {
        static final PureJavaFallbackInspector INSTANCE = new PureJavaFallbackInspector();
        /** Default ceiling offset for {@code hexie:ceilin_shelf} when live BakedModel triangles are absent. */
        static final double HEXIE_CEILING_SHELF_OFFSET_Y = 0.52;

        private PureJavaFallbackInspector() {}

        @Override
        public CellLightInfo inspect(BlockStateData state) {
            if (state == null || state.isAir()) {
                return CellLightInfo.NONE;
            }
            BlockId id = state.blockId();
            if (id.isHexie()) {
                if ("ceilin_shelf".equals(id.path())) {
                    return CellLightInfo.ceilingRoof(
                            12, HEXIE_CEILING_SHELF_OFFSET_Y, LightColorKind.CEILING_ROOF, true);
                }
                return new CellLightInfo(
                        0, Double.NaN, LampMountKind.FULL_OR_STRIP, Face.NORTH,
                        LightColorKind.WARM_DEFAULT, true);
            }
            if (!"minecraft".equals(id.namespace())) {
                return CellLightInfo.blocker();
            }

            String path = id.path();
            switch (path) {
                case "torch":
                    return CellLightInfo.standingTorch(14, LightColorKind.WARM_DEFAULT);
                case "wall_torch":
                    return CellLightInfo.wallTorch(14, parseFacing(state), LightColorKind.WARM_DEFAULT);
                case "soul_torch":
                    return CellLightInfo.standingTorch(10, LightColorKind.SOUL);
                case "soul_wall_torch":
                    return CellLightInfo.wallTorch(10, parseFacing(state), LightColorKind.SOUL);
                case "redstone_torch": {
                    int em = state.booleanProperty("lit", true) ? 7 : 0;
                    return CellLightInfo.standingTorch(em, LightColorKind.REDSTONE);
                }
                case "redstone_wall_torch": {
                    int em = state.booleanProperty("lit", true) ? 7 : 0;
                    return CellLightInfo.wallTorch(em, parseFacing(state), LightColorKind.REDSTONE);
                }
                case "lantern":
                    return state.booleanProperty("hanging", false)
                            ? CellLightInfo.hangingLantern(15, LightColorKind.WARM_DEFAULT)
                            : CellLightInfo.standingLantern(15, LightColorKind.WARM_DEFAULT);
                case "soul_lantern":
                    return state.booleanProperty("hanging", false)
                            ? CellLightInfo.hangingLantern(10, LightColorKind.SOUL)
                            : CellLightInfo.standingLantern(10, LightColorKind.SOUL);
                case "sea_lantern", "beacon":
                    return CellLightInfo.strip(15, LightColorKind.COOL_SEA_END, true);
                case "end_rod":
                    return CellLightInfo.strip(14, LightColorKind.COOL_SEA_END, true);
                case "soul_campfire":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", true) ? 10 : 0, LightColorKind.SOUL, true);
                case "soul_fire":
                    return CellLightInfo.strip(10, LightColorKind.SOUL, false);
                case "glowstone", "shroomlight", "ochre_froglight", "verdant_froglight",
                     "pearlescent_froglight", "jack_o_lantern", "conduit":
                    return CellLightInfo.strip(15, LightColorKind.WARM_DEFAULT, true);
                case "lava", "fire":
                    return CellLightInfo.strip(15, LightColorKind.WARM_DEFAULT, false);
                case "redstone_lamp":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", false) ? 15 : 0, LightColorKind.WARM_DEFAULT, true);
                case "campfire":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", true) ? 15 : 0, LightColorKind.WARM_DEFAULT, true);
                case "furnace", "blast_furnace", "smoker":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", false) ? 13 : 0, LightColorKind.WARM_DEFAULT, true);
                case "copper_bulb", "waxed_copper_bulb":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", false) ? 15 : 0, LightColorKind.WARM_DEFAULT, true);
                case "exposed_copper_bulb", "waxed_exposed_copper_bulb":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", false) ? 12 : 0, LightColorKind.WARM_DEFAULT, true);
                case "weathered_copper_bulb", "waxed_weathered_copper_bulb":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", false) ? 8 : 0, LightColorKind.WARM_DEFAULT, true);
                case "oxidized_copper_bulb", "waxed_oxidized_copper_bulb":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", false) ? 4 : 0, LightColorKind.WARM_DEFAULT, true);
                case "light": {
                    int level = clampInt(state.intProperty("level", 15), 0, 15);
                    return CellLightInfo.strip(level, LightColorKind.WARM_DEFAULT, false);
                }
                case "crying_obsidian":
                    return CellLightInfo.strip(10, LightColorKind.WARM_DEFAULT, true);
                case "respawn_anchor": {
                    int charges = clampInt(state.intProperty("charges", 0), 0, 4);
                    int em = charges == 0 ? 0 : 3 + 4 * (charges - 1);
                    return CellLightInfo.strip(em, LightColorKind.WARM_DEFAULT, true);
                }
                case "sea_pickle": {
                    int em = state.booleanProperty("waterlogged", true)
                            ? 3 + 3 * clampInt(state.intProperty("pickles", 1), 1, 4)
                            : 0;
                    return CellLightInfo.strip(em, LightColorKind.WARM_DEFAULT, false);
                }
                case "redstone_ore", "deepslate_redstone_ore":
                    return CellLightInfo.strip(
                            state.booleanProperty("lit", false) ? 9 : 0, LightColorKind.WARM_DEFAULT, true);
                case "enchanting_table", "ender_chest":
                    return CellLightInfo.strip(7, LightColorKind.WARM_DEFAULT, true);
                case "glow_lichen":
                    return CellLightInfo.strip(7, LightColorKind.WARM_DEFAULT, false);
                case "cave_vines", "cave_vines_plant":
                    return CellLightInfo.strip(
                            state.booleanProperty("berries", false) ? 14 : 0, LightColorKind.WARM_DEFAULT, false);
                case "amethyst_cluster":
                    return CellLightInfo.strip(5, LightColorKind.WARM_DEFAULT, true);
                case "large_amethyst_bud":
                    return CellLightInfo.strip(4, LightColorKind.WARM_DEFAULT, true);
                case "medium_amethyst_bud":
                    return CellLightInfo.strip(2, LightColorKind.WARM_DEFAULT, true);
                case "small_amethyst_bud":
                    return CellLightInfo.strip(1, LightColorKind.WARM_DEFAULT, true);
                case "magma_block":
                    return CellLightInfo.strip(3, LightColorKind.WARM_DEFAULT, true);
                case "water", "structure_void", "barrier":
                    return CellLightInfo.NONE;
                default:
                    break;
            }

            if ("candle".equals(path) || path.endsWith("_candle")) {
                int em = state.booleanProperty("lit", false)
                        ? 3 * clampInt(state.intProperty("candles", 1), 1, 4)
                        : 0;
                return CellLightInfo.strip(em, LightColorKind.WARM_DEFAULT, false);
            }
            return CellLightInfo.blocker();
        }

        private static Face parseFacing(BlockStateData state) {
            Face parsed = BlockStateData.parseHorizontalFace(state.propertyOrDefault("facing", "north"));
            return Objects.requireNonNullElse(parsed, Face.NORTH);
        }

        private static int clampInt(int v, int lo, int hi) {
            return Math.max(lo, Math.min(hi, v));
        }
    }
}
