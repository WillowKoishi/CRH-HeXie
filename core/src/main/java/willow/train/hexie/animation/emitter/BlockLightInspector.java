package willow.train.hexie.animation.emitter;

import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/** Inspects a carriage cell's light output, mounting point, colour and occlusion. */
@FunctionalInterface
public interface BlockLightInspector {

    /** Linear RGB palette shared by the platform and the headless inspector. */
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

        /** Named vanilla lamps take priority over the ceiling material. */
        public static LightColorKind classify(BlockId blockId, boolean isCeilingRoof) {
            LightColorKind fallback = isCeilingRoof ? CEILING_ROOF : WARM_DEFAULT;
            if (blockId == null || !"minecraft".equals(blockId.namespace())) return fallback;
            return switch (blockId.path()) {
                case "soul_torch", "soul_wall_torch", "soul_lantern", "soul_campfire", "soul_fire" -> SOUL;
                case "sea_lantern", "end_rod", "beacon" -> COOL_SEA_END;
                case "redstone_torch", "redstone_wall_torch" -> REDSTONE;
                default -> fallback;
            };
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
        private static final CellLightInfo BLOCKER = new CellLightInfo(
                0, Double.NaN, LampMountKind.FULL_OR_STRIP, Face.NORTH, LightColorKind.WARM_DEFAULT, true);

        public CellLightInfo {
            emission = Math.max(0, Math.min(15, emission));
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
            return BLOCKER;
        }

        public static CellLightInfo strip(int emission, LightColorKind colorKind, boolean solidBlocker) {
            if (emission == 0 && colorKind == LightColorKind.WARM_DEFAULT) return solidBlocker ? BLOCKER : NONE;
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
     * Returns {@code clamp(minUpperY - 0.28, 0.20, 0.72)} when {@code maxY >= 0.72} and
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
     * Property-aware lighting for tests and servers without a Minecraft model registry.
     * Unknown blocks conservatively occlude light.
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
            if (state == null || state.isAir()) return CellLightInfo.NONE;
            BlockId id = state.blockId();
            String path = id.path();
            if (id.isHexie() && "ceilin_shelf".equals(path)) {
                return CellLightInfo.ceilingRoof(12, HEXIE_CEILING_SHELF_OFFSET_Y, LightColorKind.CEILING_ROOF, true);
            }
            if (!"minecraft".equals(id.namespace())) return CellLightInfo.blocker();
            LightColorKind color = LightColorKind.classify(id, false);
            return switch (path) {
                case "torch", "wall_torch", "soul_torch", "soul_wall_torch",
                        "redstone_torch", "redstone_wall_torch" -> torch(state, path, color);
                case "lantern", "soul_lantern" -> {
                    int level = color == LightColorKind.SOUL ? 10 : 15;
                    yield state.booleanProperty("hanging", false)
                            ? CellLightInfo.hangingLantern(level, color)
                            : CellLightInfo.standingLantern(level, color);
                }
                case "water", "structure_void", "barrier" -> CellLightInfo.NONE;
                case "lava", "fire", "end_gateway", "end_portal" -> CellLightInfo.strip(15, color, false);
                case "nether_portal" -> CellLightInfo.strip(11, color, false);
                case "end_rod" -> CellLightInfo.strip(14, color, false);
                case "soul_fire" -> CellLightInfo.strip(10, color, false);
                case "brown_mushroom" -> CellLightInfo.strip(1, color, false);
                case "light" -> CellLightInfo.strip(state.intProperty("level", 15), color, false);
                case "sea_pickle" -> CellLightInfo.strip(state.booleanProperty("waterlogged", true)
                        ? 3 + 3 * count(state, "pickles") : 0, color, false);
                case "cave_vines", "cave_vines_plant" ->
                        CellLightInfo.strip(state.booleanProperty("berries", false) ? 14 : 0, color, false);
                case "glow_lichen" -> CellLightInfo.strip(hasLichenFace(state) ? 7 : 0, color, false);
                default -> {
                    if (path.equals("candle") || path.endsWith("_candle")) {
                        yield CellLightInfo.strip(lit(state, 3 * count(state, "candles")), color, false);
                    }
                    yield CellLightInfo.strip(solidEmission(state, path), color, true);
                }
            };
        }

        private static CellLightInfo torch(BlockStateData state, String path, LightColorKind color) {
            int level = switch (color) {
                case REDSTONE -> state.booleanProperty("lit", true) ? 7 : 0;
                case SOUL -> 10;
                default -> 14;
            };
            if (!path.endsWith("wall_torch")) return CellLightInfo.standingTorch(level, color);
            Face face = BlockStateData.parseHorizontalFace(state.propertyOrDefault("facing", "north"));
            return CellLightInfo.wallTorch(level, face, color);
        }

        private static int solidEmission(BlockStateData state, String path) {
            return switch (path) {
                case "glowstone", "shroomlight", "ochre_froglight", "verdant_froglight", "pearlescent_froglight",
                        "jack_o_lantern", "conduit", "sea_lantern", "beacon", "lava_cauldron" -> 15;
                case "campfire" -> state.booleanProperty("lit", true) ? 15 : 0;
                case "soul_campfire" -> state.booleanProperty("lit", true) ? 10 : 0;
                case "redstone_lamp", "copper_bulb", "waxed_copper_bulb" -> lit(state, 15);
                case "exposed_copper_bulb", "waxed_exposed_copper_bulb" -> lit(state, 12);
                case "weathered_copper_bulb", "waxed_weathered_copper_bulb" -> lit(state, 8);
                case "oxidized_copper_bulb", "waxed_oxidized_copper_bulb" -> lit(state, 4);
                case "furnace", "blast_furnace", "smoker" -> lit(state, 13);
                case "redstone_ore", "deepslate_redstone_ore" -> lit(state, 9);
                case "respawn_anchor" -> Math.max(0, 4 * Math.max(0, Math.min(4, state.intProperty("charges", 0))) - 1);
                case "trial_spawner" -> trialLight(state);
                case "vault" -> switch (state.propertyOrDefault("vault_state", "inactive")) {
                    case "active", "unlocking", "ejecting" -> 12;
                    default -> 6;
                };
                case "crying_obsidian" -> 10;
                case "enchanting_table", "ender_chest" -> 7;
                case "sculk_catalyst" -> 6;
                case "amethyst_cluster" -> 5;
                case "large_amethyst_bud" -> 4;
                case "magma_block" -> 3;
                case "medium_amethyst_bud" -> 2;
                case "small_amethyst_bud", "brewing_stand", "dragon_egg", "end_portal_frame",
                        "sculk_sensor", "calibrated_sculk_sensor" -> 1;
                default -> (path.equals("candle_cake") || path.endsWith("_candle_cake")) ? lit(state, 3) : 0;
            };
        }

        private static int trialLight(BlockStateData state) {
            return switch (state.propertyOrDefault("trial_spawner_state", "inactive")) {
                case "waiting_for_players" -> 4;
                case "active", "waiting_for_reward_ejection", "ejecting_reward" -> 8;
                default -> 0;
            };
        }

        private static int lit(BlockStateData state, int level) {
            return state.booleanProperty("lit", false) ? level : 0;
        }

        private static int count(BlockStateData state, String key) {
            return Math.max(1, Math.min(4, state.intProperty(key, 1)));
        }

        private static boolean hasLichenFace(BlockStateData state) {
            return state.booleanProperty("north", false) || state.booleanProperty("south", false)
                    || state.booleanProperty("west", false) || state.booleanProperty("east", false)
                    || state.booleanProperty("up", false) || state.booleanProperty("down", false);
        }
    }
}
