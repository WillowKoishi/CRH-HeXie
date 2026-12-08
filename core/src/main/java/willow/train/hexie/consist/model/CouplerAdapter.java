package willow.train.hexie.consist.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.Point3;

/** One reversible adapter mounted on the original hook head. Thickness is measured in blocks. */
public record CouplerAdapter(String itemId, String firstModel, String secondModel, double thickness,
                             List<CouplerAdapter> layers, Point3 offset) {
    /** Canonical V3 standard knuckle coupler model ID. */
    public static final String CANONICAL_KNUCKLE_MODEL = "hexie:knuckle";
    /** Read-only legacy save/compat alias normalized to {@link #CANONICAL_KNUCKLE_MODEL}. */
    public static final String LEGACY_KNUCKLE_MODEL = "railways:knuckle";

    public CouplerAdapter(String itemId, String firstModel, String secondModel, double thickness) {
        this(itemId, firstModel, secondModel, thickness, List.of(), new Point3(0, 0, -thickness));
    }

    public CouplerAdapter(String itemId, String firstModel, String secondModel, double thickness,
                          List<CouplerAdapter> layers) {
        this(itemId, firstModel, secondModel, thickness, layers,
                layers.isEmpty() ? new Point3(0, 0, -thickness) : offsetOf(canonicalizeModel(firstModel), layers));
    }

    public CouplerAdapter(String itemId, String firstModel, String secondModel, double thickness, Point3 offset) {
        this(itemId, firstModel, secondModel, thickness, List.of(), offset);
    }

    public CouplerAdapter {
        requireIdentifier(itemId, "adapter item");
        itemId = itemId.trim();
        requireIdentifier(firstModel, "first coupling model");
        requireIdentifier(secondModel, "second coupling model");
        firstModel = canonicalizeModel(firstModel);
        secondModel = canonicalizeModel(secondModel);
        if (!Double.isFinite(thickness) || thickness <= 0) {
            throw new IllegalArgumentException("Coupler adapter thickness must be finite and positive");
        }
        layers = List.copyOf(layers);
        Objects.requireNonNull(offset, "adapter interface offset");
        if (Math.abs(offset.z() + thickness) > 1e-9) {
            throw new IllegalArgumentException("Adapter depth differs from interface offset");
        }
        if (!layers.isEmpty()) {
            String exposed = firstModel;
            double total = 0;
            for (var layer : layers) {
                if (!layer.layers.isEmpty() || (exposed = layer.otherModel(exposed)) == null) {
                    throw new IllegalArgumentException("Incompatible adapter stack");
                }
                total += layer.thickness;
            }
            if (!exposed.equals(secondModel) || Math.abs(total - thickness) > 1e-9) {
                throw new IllegalArgumentException("Invalid adapter stack summary");
            }
            var expected = offsetOf(firstModel, layers);
            if (Math.abs(expected.x() - offset.x()) > 1e-9 || Math.abs(expected.y() - offset.y()) > 1e-9
                    || Math.abs(expected.z() - offset.z()) > 1e-9) {
                throw new IllegalArgumentException("Invalid adapter stack offset");
            }
        }
    }

    /** Individual items, ordered from the original hook outwards. */
    public List<CouplerAdapter> items() { return layers.isEmpty() ? List.of(this) : layers; }

    public static CouplerAdapter stack(String baseModel, List<CouplerAdapter> items) {
        if (items.isEmpty()) return null;
        String canonicalBase = canonicalizeModel(baseModel);
        String exposed = canonicalBase;
        double thickness = 0;
        for (var item : items) {
            if (!item.layers.isEmpty() || (exposed = item.otherModel(exposed)) == null) {
                throw new IllegalArgumentException("Adapter does not match the exposed coupling model");
            }
            thickness += item.thickness;
        }
        if (items.size() == 1) return items.get(0);
        return new CouplerAdapter(items.get(0).itemId, canonicalBase, exposed, thickness, items);
    }

    public static CouplerAdapter append(String baseModel, CouplerAdapter installed, CouplerAdapter next) {
        var items = new ArrayList<CouplerAdapter>();
        if (installed != null) items.addAll(installed.items());
        items.addAll(next.items());
        return stack(baseModel, items);
    }

    public CouplerAdapter withoutOuter(String baseModel) {
        return stack(baseModel, items().subList(0, items().size() - 1));
    }

    public CouplerAdapter outer() {
        List<CouplerAdapter> all = items();
        return all.get(all.size() - 1);
    }

    /** Local north remains outward. Reversing the rigid adapter changes its interface height sign. */
    public Point3 offsetFrom(String mountedModel) {
        String canonical = canonicalizeModel(mountedModel);
        if (firstModel.equals(canonical)) return offset;
        if (secondModel.equals(canonical)) return new Point3(offset.x(), -offset.y(), offset.z());
        throw new IllegalArgumentException("Adapter does not match its mounting interface");
    }

    private static Point3 offsetOf(String baseModel, List<CouplerAdapter> layers) {
        var result = new Point3(0, 0, 0);
        String model = canonicalizeModel(baseModel);
        for (var layer : layers) {
            result = result.plus(layer.offsetFrom(model));
            model = layer.otherModel(model);
        }
        return result;
    }

    /** Returns the exposed model when mounted on either compatible side, otherwise null. */
    public String otherModel(String model) {
        String canonical = canonicalizeModel(model);
        if (canonical == null) return null;
        if (firstModel.equals(canonical)) return secondModel;
        if (secondModel.equals(canonical)) return firstModel;
        return null;
    }

    /** Canonicalizes legacy {@code "railways:knuckle"} alias to {@code "hexie:knuckle"}. */
    public static String canonicalizeModel(String model) {
        if (model == null) return null;
        String trimmed = model.trim();
        return LEGACY_KNUCKLE_MODEL.equals(trimmed) ? CANONICAL_KNUCKLE_MODEL : trimmed;
    }

    public static void requireIdentifier(String value, String label) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + label);
    }
}
