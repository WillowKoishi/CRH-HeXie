package willow.train.hexie.base.space.payload;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.text.DisplayText;

/**
 * Pure-Java SSOT payload for all coupler and end-face block entities ({@code CouplerBlockEntityBase}):
 * reversible adapter stack ({@link AdapterRecord}), rescue coupler knuckle animation state
 * ({@link RescueKnuckleState}), and optional 25G DC600V end-face markings ({@link EndFace25gMarkingsData}).
 */
public record CouplerCellData(
        Optional<AdapterRecord> adapter,
        Optional<RescueKnuckleState> rescueKnuckle,
        Optional<EndFace25gMarkingsData> endFace25g
) implements CellPayload {

    public static final String CANONICAL_KNUCKLE_MODEL = "hexie:knuckle";
    public static final String LEGACY_KNUCKLE_MODEL = "railways:knuckle";
    public static final String RESCUE_COUPLER_ITEM_ID = "hexie:crh2a_rescue_coupler";
    public static final String ARTICULATED_SEAT = "hexie:articulated_seat";
    public static final String ARTICULATED_PLATE = "hexie:articulated_plate";

    public static boolean isArticulatedPair(String first, String second) {
        return ARTICULATED_SEAT.equals(first) && ARTICULATED_PLATE.equals(second)
                || ARTICULATED_PLATE.equals(first) && ARTICULATED_SEAT.equals(second);
    }

    public static final CouplerCellData EMPTY = new CouplerCellData(
            Optional.empty(), Optional.empty(), Optional.empty());

    public CouplerCellData {
        Objects.requireNonNull(adapter, "adapter");
        Objects.requireNonNull(rescueKnuckle, "rescueKnuckle");
        Objects.requireNonNull(endFace25g, "endFace25g");
    }

    /** Canonicalizes legacy {@code "railways:knuckle"} alias to {@code "hexie:knuckle"}. */
    public static String canonicalizeCouplerModel(String model) {
        if (model == null) return "";
        String trimmed = model.trim();
        return LEGACY_KNUCKLE_MODEL.equals(trimmed) ? CANONICAL_KNUCKLE_MODEL : trimmed;
    }

    public boolean isEmpty() {
        return adapter.isEmpty() && rescueKnuckle.isEmpty() && endFace25g.isEmpty();
    }

    public CouplerCellData withAdapter(AdapterRecord nextAdapter) {
        return new CouplerCellData(Optional.ofNullable(nextAdapter), rescueKnuckle, endFace25g);
    }

    public CouplerCellData withRescueKnuckle(RescueKnuckleState nextRescue) {
        return new CouplerCellData(adapter, Optional.ofNullable(nextRescue), endFace25g);
    }

    public CouplerCellData withEndFace25g(EndFace25gMarkingsData nextMarkings) {
        return new CouplerCellData(adapter, rescueKnuckle, Optional.ofNullable(nextMarkings));
    }

    @Override
    public int typeTag() {
        return TAG_COUPLER;
    }

    /**
     * Pure-Z0 reversible coupler adapter stack matching original {@code CouplerAdapter} &amp; {@code CouplerAdapterData}.
     */
    public record AdapterRecord(
            String itemId,
            String firstModel,
            String secondModel,
            double thickness,
            Point3 offset,
            List<AdapterRecord> layers
    ) {
        public AdapterRecord(String itemId, String firstModel, String secondModel, double thickness) {
            this(itemId, firstModel, secondModel, thickness, new Point3(0.0, 0.0, -thickness), List.of());
        }

        public AdapterRecord(String itemId, String firstModel, String secondModel,
                             double thickness, List<AdapterRecord> layers) {
            this(itemId, firstModel, secondModel, thickness,
                    (layers == null || layers.isEmpty())
                            ? new Point3(0.0, 0.0, -thickness)
                            : offsetOf(canonicalizeCouplerModel(firstModel), layers),
                    layers == null ? List.of() : layers);
        }

        public AdapterRecord(String itemId, String firstModel, String secondModel,
                             double thickness, Point3 offset) {
            this(itemId, firstModel, secondModel, thickness, offset, List.of());
        }

        public AdapterRecord {
            requireIdentifier(itemId, "adapter item");
            itemId = itemId.trim();
            firstModel = canonicalizeCouplerModel(firstModel);
            secondModel = canonicalizeCouplerModel(secondModel);
            requireIdentifier(firstModel, "first coupling model");
            requireIdentifier(secondModel, "second coupling model");
            if (!Double.isFinite(thickness) || thickness <= 0.0) {
                throw new IllegalArgumentException("Coupler adapter thickness must be finite and positive");
            }
            layers = layers == null ? List.of() : List.copyOf(layers);
            Objects.requireNonNull(offset, "adapter interface offset");
            if (Math.abs(offset.z() + thickness) > 1e-9) {
                throw new IllegalArgumentException("Adapter depth differs from interface offset");
            }
            if (!layers.isEmpty()) {
                String exposed = firstModel;
                double total = 0.0;
                for (AdapterRecord layer : layers) {
                    if (layer == null || !layer.layers.isEmpty() || (exposed = layer.otherModel(exposed)) == null) {
                        throw new IllegalArgumentException("Incompatible adapter stack");
                    }
                    total += layer.thickness;
                }
                if (!exposed.equals(secondModel) || Math.abs(total - thickness) > 1e-9) {
                    throw new IllegalArgumentException("Invalid adapter stack summary");
                }
                Point3 expected = offsetOf(firstModel, layers);
                if (Math.abs(expected.x() - offset.x()) > 1e-9
                        || Math.abs(expected.y() - offset.y()) > 1e-9
                        || Math.abs(expected.z() - offset.z()) > 1e-9) {
                    throw new IllegalArgumentException("Invalid adapter stack offset");
                }
            }
        }

        /** Individual adapter items ordered from the original hook outwards. */
        public List<AdapterRecord> items() {
            return layers.isEmpty() ? List.of(this) : layers;
        }

        public AdapterRecord outer() {
            List<AdapterRecord> all = items();
            return all.get(all.size() - 1);
        }

        public AdapterRecord withoutOuter(String baseModel) {
            List<AdapterRecord> all = items();
            return stack(baseModel, all.subList(0, all.size() - 1));
        }

        public static AdapterRecord stack(String baseModel, List<AdapterRecord> items) {
            if (items == null || items.isEmpty()) return null;
            String canonicalBase = canonicalizeCouplerModel(baseModel);
            String exposed = canonicalBase;
            double totalThickness = 0.0;
            for (AdapterRecord item : items) {
                if (item == null || !item.layers.isEmpty() || (exposed = item.otherModel(exposed)) == null) {
                    throw new IllegalArgumentException("Adapter does not match the exposed coupling model");
                }
                totalThickness += item.thickness;
            }
            if (items.size() == 1) return items.get(0);
            return new AdapterRecord(items.get(0).itemId, canonicalBase, exposed, totalThickness, items);
        }

        public static AdapterRecord append(String baseModel, AdapterRecord installed, AdapterRecord next) {
            Objects.requireNonNull(next, "next");
            List<AdapterRecord> combined = new ArrayList<>();
            if (installed != null) combined.addAll(installed.items());
            combined.addAll(next.items());
            return stack(baseModel, combined);
        }

        public Point3 offsetFrom(String mountedModel) {
            String m = canonicalizeCouplerModel(mountedModel);
            if (firstModel.equals(m)) return offset;
            if (secondModel.equals(m)) return new Point3(offset.x(), -offset.y(), offset.z());
            throw new IllegalArgumentException("Adapter does not match its mounting interface");
        }

        public String otherModel(String model) {
            String m = canonicalizeCouplerModel(model);
            if (firstModel.equals(m)) return secondModel;
            if (secondModel.equals(m)) return firstModel;
            return null;
        }

        private static Point3 offsetOf(String baseModel, List<AdapterRecord> layers) {
            Point3 result = new Point3(0.0, 0.0, 0.0);
            String model = baseModel;
            for (AdapterRecord layer : layers) {
                if (layer == null) {
                    throw new IllegalArgumentException("Null adapter layer");
                }
                result = result.plus(layer.offsetFrom(model));
                model = layer.otherModel(model);
            }
            return result;
        }

        private static void requireIdentifier(String value, String label) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing " + label);
            }
        }
    }

    /**
     * Pure-Z0 rescue coupler knuckle animation state verbatim to {@code RescueCouplerState}.
     */
    public record RescueKnuckleState(
            boolean open,
            boolean hasTransition,
            float from,
            long changedAt,
            boolean hasSyncFlags,
            boolean exposed,
            boolean coupled
    ) {
        public static final float STEP_PER_TICK = 0.1f;

        public static final RescueKnuckleState DEFAULT =
                new RescueKnuckleState(true, false, 1f, 0L, false, false, false);

        public RescueKnuckleState {
            from = PayloadUtil.clampFinite(from, 0f, 1f, open ? 1f : 0f);
        }

        public float progress(long now, float partialTick) {
            float target = open ? 1f : 0f;
            if (!hasTransition) return target;
            float elapsed = (float) Math.max(0.0, (now - changedAt) + partialTick);
            return PayloadUtil.approach(from, target, elapsed * STEP_PER_TICK);
        }

        public RescueKnuckleState withOpen(boolean nextOpen, long now) {
            if (hasTransition && open == nextOpen) return this;
            return new RescueKnuckleState(nextOpen, true, progress(now, 0f), now, hasSyncFlags, exposed, coupled);
        }

        public RescueKnuckleState sync(boolean nextExposed, boolean nextCoupled, long now) {
            if (!hasSyncFlags || exposed != nextExposed || coupled != nextCoupled) {
                RescueKnuckleState updated = withOpen(nextExposed && !nextCoupled, now);
                return new RescueKnuckleState(
                        updated.open, updated.hasTransition, updated.from, updated.changedAt,
                        true, nextExposed, nextCoupled);
            }
            return this;
        }
    }

    /**
     * Pure-Z0 25G DC600V end-face markings verbatim to {@code Carriage25EndFaceMarkings}.
     */
    public record EndFace25gMarkingsData(
            String depot,
            String capacity,
            String tareWeight,
            String loadWeight,
            String totalLength,
            String conversionLength,
            String endNumber,
            List<String> repairDates,
            List<String> repairUnits,
            int emblemColor
    ) {
        public static final int DEFAULT_RED = 0xB82820;
        public static final int REPAIR_ROWS = 5;
        public static final int MAX_FIELD_LENGTH = 24;
        public static final String EMPTY_PLACEHOLDER = "xxx";

        public static final EndFace25gMarkingsData DEFAULT = new EndFace25gMarkingsData(
                "", "", "", "", "", "", "",
                List.of("", "", "", "", ""),
                List.of("", "", "", "", ""),
                DEFAULT_RED);

        public EndFace25gMarkingsData {
            depot = sanitize(depot);
            capacity = sanitize(capacity);
            tareWeight = sanitize(tareWeight);
            loadWeight = sanitize(loadWeight);
            totalLength = sanitize(totalLength);
            conversionLength = sanitize(conversionLength);
            endNumber = sanitize(endNumber);
            repairDates = normalizeRows(repairDates);
            repairUnits = normalizeRows(repairUnits);
            emblemColor = emblemColor & 0xFFFFFF;
        }

        public static String sanitize(String raw) {
            return raw == null ? "" : DisplayText.truncateUtf16(raw.trim(), MAX_FIELD_LENGTH);
        }

        private static List<String> normalizeRows(List<String> rows) {
            String[] out = new String[REPAIR_ROWS];
            Arrays.fill(out, "");
            if (rows != null) {
                int n = Math.min(REPAIR_ROWS, rows.size());
                for (int i = 0; i < n; i++) {
                    out[i] = sanitize(rows.get(i));
                }
            }
            return List.of(out);
        }

        public static String displayValue(String raw) {
            return raw == null || raw.isBlank() ? EMPTY_PLACEHOLDER : raw;
        }

        public String displayDepot() { return displayValue(depot); }
        public String displayCapacity() { return displayValue(capacity); }
        public String displayTareWeight() { return displayValue(tareWeight); }
        public String displayLoadWeight() { return displayValue(loadWeight); }
        public String displayTotalLength() { return displayValue(totalLength); }
        public String displayConversionLength() { return displayValue(conversionLength); }
        public String displayEndNumber() { return displayValue(endNumber); }
        public String displayRepairDate(int row) { return repairDates.get(row); }
        public String displayRepairUnit(int row) { return repairUnits.get(row); }
    }
}
