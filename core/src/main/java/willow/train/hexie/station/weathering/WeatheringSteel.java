package willow.train.hexie.station.weathering;

import java.util.Objects;
import java.util.Optional;

/**
 * Z10 Weathering Resistant Steel (耐候钢) 6-stage oxidation and waxing state machine,
 * migrated verbatim from original {@code H:\hexie} {@code IWeatheringSteel},
 * {@code IChange6OverTimeBlock}, {@code FullWeatheringSteelBlock}, and
 * {@code WeatheringResistantSteelBlockInit}.
 *
 * <p>Matching {@code Z10-C05} / NeoForge 1.21.1 block data maps:
 * <ul>
 *   <li>All 6 unwaxed stages are registered as {@code FullWeatheringSteelBlock} instances
 *       implementing {@code IWeatheringSteel} / {@code IChange6OverTimeBlock} (random tick
 *       trigger {@code 0.05688889F}, neighbor search radius {@code 4}, Manhattan cap {@code 6},
 *       stage-0 modifier {@code 0.75F}, stages 1..5 modifier {@code 1.0F}).</li>
 *   <li>All 6 waxed stages are registered as plain {@code Block} instances (no dedicated
 *       waxed subclass) and wired via canonical {@code neoforge:oxidizables} and
 *       {@code neoforge:waxables} block data maps for honeycomb waxing, axe unwaxing, and
 *       axe oxidation scraping.</li>
 * </ul>
 */
public final class WeatheringSteel {
    public static final float RANDOM_TICK_TRIGGER_CHANCE = 0.05688889F;
    public static final int NEIGHBOR_SEARCH_RADIUS = 4;
    public static final int NEIGHBOR_MAX_MANHATTAN_DISTANCE = 6;
    public static final int STAGE_COUNT = 6;

    public enum Stage {
        WS(0, "weathering_resistant_steel_block_0", 0.75f),
        EXPOSED_WS(1, "exposed_weathering_steel_block", 1.0f),
        YELLOWING_WS(2, "yellowing_weathering_steel_block", 1.0f),
        RUSTED_WS(3, "rusted_weathering_steel_block", 1.0f),
        STABLY_WS(4, "stably_rusted_weathering_steel_block", 1.0f),
        FULLY_WS(5, "fully_rusted_weathering_steel_block", 1.0f);

        private final int age;
        private final String blockPath;
        private final float chanceModifier;

        Stage(int age, String blockPath, float chanceModifier) {
            this.age = age;
            this.blockPath = blockPath;
            this.chanceModifier = chanceModifier;
        }

        public int age() { return age; }
        public String blockPath() { return blockPath; }
        public String waxedBlockPath() { return "waxed_" + blockPath; }
        public float chanceModifier() { return chanceModifier; }

        /** Returns the initial unoxidized stage ({@link #WS}), matching {@code IWeatheringSteel.getFirst}. */
        public static Stage first() { return WS; }

        /** Returns true iff this stage can still oxidize further (matching {@code FullWeatheringSteelBlock.isRandomlyTicking}). */
        public boolean isRandomlyTicking() { return next().isPresent(); }

        public Optional<Stage> next() {
            Stage[] vals = values();
            return age + 1 < vals.length ? Optional.of(vals[age + 1]) : Optional.empty();
        }

        public Optional<Stage> previous() {
            return age > 0 ? Optional.of(values()[age - 1]) : Optional.empty();
        }

        public static Optional<SteelState> fromBlockPath(String path) {
            if (path == null) return Optional.empty();
            String normalized = path.startsWith("hexie:") ? path.substring("hexie:".length()) : path;
            for (Stage s : values()) {
                if (s.blockPath.equals(normalized)) return Optional.of(new SteelState(s, false));
                if (s.waxedBlockPath().equals(normalized)) return Optional.of(new SteelState(s, true));
            }
            return Optional.empty();
        }
    }

    /**
     * Exact neighbor-coupled oxidation probability from {@code IChange6OverTimeBlock.applyChangeOverTime}.
     * Any younger neighbor within Manhattan distance &lt;= 6 suppresses oxidation completely ({@code 0.0f}).
     */
    public static float oxidationProbability(Stage selfStage, int sameAgeNeighbors, int olderNeighbors,
                                             boolean hasYoungerNeighbor) {
        if (selfStage == null || selfStage.next().isEmpty() || hasYoungerNeighbor) {
            return 0.0f;
        }
        int same = Math.max(0, sameAgeNeighbors);
        int older = Math.max(0, olderNeighbors);
        float f = (float) (older + 1) / (float) (older + same + 1);
        return f * f * selfStage.chanceModifier();
    }

    public record SteelState(Stage stage, boolean waxed) {
        public SteelState {
            Objects.requireNonNull(stage, "stage");
        }

        /** Random tick oxidation: waxed blocks never oxidize; unwaxed blocks advance one stage up to {@link Stage#FULLY_WS}. */
        public SteelState advanceOxidation() {
            if (waxed) return this;
            return stage.next().map(next -> new SteelState(next, false)).orElse(this);
        }

        /** Honeycomb waxing transition backed by {@code neoforge:waxables}. */
        public SteelState wax() {
            return waxed ? this : new SteelState(stage, true);
        }

        /** Axe scraping transition: unwaxes if waxed ({@code neoforge:waxables}), otherwise steps back one stage ({@code neoforge:oxidizables}). */
        public Optional<SteelState> scrape() {
            if (waxed) return Optional.of(new SteelState(stage, false));
            return stage.previous().map(prev -> new SteelState(prev, false));
        }

        public String blockPath() {
            return waxed ? stage.waxedBlockPath() : stage.blockPath();
        }
    }

    private WeatheringSteel() {}
}
