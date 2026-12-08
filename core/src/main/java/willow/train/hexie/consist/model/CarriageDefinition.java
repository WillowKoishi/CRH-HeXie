package willow.train.hexie.consist.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.BogeyCellData;

/**
 * One frozen canonical carriage structure. Its UUID is also the corresponding archive/carriage identity.
 *
 * <h3>Single-Source-of-Truth Invariants</h3>
 * <ul>
 *   <li>{@link #baseBogeys()} and {@link #baseCouplings()} always hold canonical unshifted, un-flipped
 *       local geometry ({@code -Z} = canonical front, {@code +Z} = canonical rear).</li>
 *   <li>{@link #floorHeight()} is the canonical integer floor height in {@code [10, 30]} preserving exact
 *       {@code BogeyFloorData} / {@link BogeyCellData} semantics ({@link #DEFAULT_FLOOR_HEIGHT} = 20,
 *       {@link #ORIGINAL_FLOOR_HEIGHT} = 24, {@link #RAIL_HEIGHT_INCREASE} = 0.4074,
 *       {@code floorOffset() = floorHeight == 24 ? 0.4074 : (floorHeight - 20) / 10.0}).</li>
 *   <li>Shifted solver geometry ({@link #effectiveBogeyMounts()}, {@link #effectiveBogeys()},
 *       {@link #effectiveCouplings()}, and {@link #bogeys()} / {@link #couplings()}) is derived purely
 *       on read from canonical base geometry minus {@link #floorOffset()}, eliminating cumulative
 *       vertical drift across repeated floor-height adjustments and deploy/pickup cycles.</li>
 * </ul>
 */
public record CarriageDefinition(
        UUID id,
        List<BogeyDefinition> baseBogeys,
        List<CouplingEndpoint> baseCouplings,
        double rearExtent,
        double frontExtent,
        int floorHeight
) {
    public static final int MIN_FLOOR_HEIGHT = BogeyCellData.MIN_HEIGHT;
    public static final int DEFAULT_FLOOR_HEIGHT = BogeyCellData.DEFAULT_HEIGHT;
    public static final int ORIGINAL_FLOOR_HEIGHT = BogeyCellData.ORIGINAL_HEIGHT;
    public static final int MAX_FLOOR_HEIGHT = BogeyCellData.MAX_HEIGHT;
    public static final double RAIL_HEIGHT_INCREASE = BogeyCellData.RAIL_HEIGHT_INCREASE;

    /** Canonical unshifted carriage with {@link #DEFAULT_FLOOR_HEIGHT} ({@code 20}, zero floor offset). */
    public CarriageDefinition(UUID id, List<BogeyDefinition> baseBogeys, List<CouplingEndpoint> baseCouplings,
                              double rearExtent, double frontExtent) {
        this(id, baseBogeys, baseCouplings, rearExtent, frontExtent, DEFAULT_FLOOR_HEIGHT);
    }

    /**
     * Backward-compatible constructor accepting already floor-shifted solver bogeys/couplings and a
     * {@code double floorOffset}. Un-shifts attachments back into canonical unshifted
     * {@link #baseBogeys()} / {@link #baseCouplings()} and locks {@link #floorHeight()} via
     * {@link BogeyCellData#heightFromOffset(double)}, preventing double-shift across edits and reloads.
     */
    public CarriageDefinition(UUID id, List<BogeyDefinition> shiftedBogeys, List<CouplingEndpoint> shiftedCouplings,
                              double rearExtent, double frontExtent, double floorOffset) {
        this(id,
                unshiftBogeys(shiftedBogeys, floorOffset),
                unshiftCouplings(shiftedCouplings, floorOffset),
                rearExtent,
                frontExtent,
                floorHeightFromOffset(floorOffset));
    }

    public CarriageDefinition {
        Objects.requireNonNull(id, "id");
        baseBogeys = List.copyOf(baseBogeys);
        baseCouplings = List.copyOf(baseCouplings);
        if (baseBogeys.isEmpty()) {
            throw new IllegalArgumentException("A carriage requires registered bogeys");
        }
        if (!Double.isFinite(rearExtent) || !Double.isFinite(frontExtent)
                || rearExtent < 0 || frontExtent < 0 || rearExtent + frontExtent <= 0) {
            throw new IllegalArgumentException("Invalid carriage extents");
        }
        if (!BogeyCellData.validHeight(floorHeight)) {
            throw new IllegalArgumentException("Floor height must be between 10 and 30: " + floorHeight);
        }
        var ids = new HashSet<UUID>();
        for (BogeyDefinition bogey : baseBogeys) {
            if (!ids.add(bogey.id())) {
                throw new IllegalArgumentException("Duplicate bogey UUID");
            }
        }
        for (CouplingEndpoint endpoint : baseCouplings) {
            if (!ids.add(endpoint.id())) {
                throw new IllegalArgumentException("Duplicate endpoint UUID");
            }
        }
        if (!Double.isFinite(baseBogeys.stream().mapToDouble(b -> b.parameters().loadKg()).sum())) {
            throw new IllegalArgumentException("Carriage mass overflow");
        }
    }

    /** Exact {@code BogeyFloorData} / {@link BogeyCellData} height-to-offset formula. */
    public static double floorOffsetForHeight(int floorHeight) {
        return BogeyCellData.heightOffset(floorHeight);
    }

    /** Exact inverse {@code BogeyFloorData} / {@link BogeyCellData} offset-to-height conversion. */
    public static int floorHeightFromOffset(double floorOffset) {
        if (!Double.isFinite(floorOffset)) {
            throw new IllegalArgumentException("Non-finite carriage floor offset");
        }
        return BogeyCellData.heightFromOffset(floorOffset);
    }

    public static boolean validFloorHeight(int floorHeight) {
        return BogeyCellData.validHeight(floorHeight);
    }

    /** Exact physical floor offset in blocks derived from canonical {@link #floorHeight()}. */
    public double floorOffset() {
        return BogeyCellData.heightOffset(floorHeight);
    }

    /** Canonical unshifted bogey mounts matching {@link #baseBogeys()} order. */
    public List<BogeyMount> baseBogeyMounts() {
        return baseBogeys.stream().map(BogeyDefinition::mount).toList();
    }

    /**
     * Solver-space bogey mounts derived cleanly on read by subtracting {@link #floorOffset()} from
     * each canonical {@link #baseBogeyMounts()} {@code bodyPoint.y()}; {@code trackPivot} stays fixed.
     */
    public List<BogeyMount> effectiveBogeyMounts() {
        double offset = floorOffset();
        if (offset == 0.0) {
            return baseBogeyMounts();
        }
        Point3 shift = new Point3(0.0, -offset, 0.0);
        return baseBogeys.stream()
                .map(b -> {
                    BogeyMount m = b.mount();
                    return new BogeyMount(m.bodyPoint().plus(shift), m.trackPivot(), m.type(), m.lateralLimit());
                })
                .toList();
    }

    /** Effective bogey definitions with {@link #floorOffset()} applied purely on read. */
    public List<BogeyDefinition> effectiveBogeys() {
        double offset = floorOffset();
        if (offset == 0.0) {
            return baseBogeys;
        }
        Point3 shift = new Point3(0.0, -offset, 0.0);
        return baseBogeys.stream().map(b -> shiftBogey(b, shift)).toList();
    }

    /** Effective coupling endpoints with {@link #floorOffset()} applied to {@code start}/{@code complete} on read. */
    public List<CouplingEndpoint> effectiveCouplings() {
        double offset = floorOffset();
        if (offset == 0.0) {
            return baseCouplings;
        }
        Point3 shift = new Point3(0.0, -offset, 0.0);
        return baseCouplings.stream().map(e -> shiftCoupling(e, shift)).toList();
    }

    /** Solver-space view of bogey definitions (alias for {@link #effectiveBogeys()}). */
    public List<BogeyDefinition> bogeys() {
        return effectiveBogeys();
    }

    /** Solver-space view of coupling endpoints (alias for {@link #effectiveCouplings()}). */
    public List<CouplingEndpoint> couplings() {
        return effectiveCouplings();
    }

    public double massKg() {
        return baseBogeys.stream().mapToDouble(b -> b.parameters().loadKg()).sum();
    }

    /** Updates canonical {@link #floorHeight()} without mutating {@link #baseBogeys()} or {@link #baseCouplings()}. */
    public CarriageDefinition withFloorHeight(int nextFloorHeight) {
        if (!BogeyCellData.validHeight(nextFloorHeight)) {
            throw new IllegalArgumentException("Floor height must be between 10 and 30: " + nextFloorHeight);
        }
        if (nextFloorHeight == floorHeight) {
            return this;
        }
        return new CarriageDefinition(id, baseBogeys, baseCouplings, rearExtent, frontExtent, nextFloorHeight);
    }

    /**
     * Updates floor height from a physical offset in blocks without mutating canonical
     * {@link #baseBogeys()} or {@link #baseCouplings()}.
     */
    public CarriageDefinition withFloorOffset(double nextFloorOffset) {
        return withFloorHeight(floorHeightFromOffset(nextFloorOffset));
    }

    public CarriageDefinition withBaseBogeys(List<BogeyDefinition> nextBaseBogeys) {
        return new CarriageDefinition(id, nextBaseBogeys, baseCouplings, rearExtent, frontExtent, floorHeight);
    }

    public CarriageDefinition withBaseCouplings(List<CouplingEndpoint> nextBaseCouplings) {
        return new CarriageDefinition(id, baseBogeys, nextBaseCouplings, rearExtent, frontExtent, floorHeight);
    }

    /** Updates one canonical bogey's {@code reversed} flag without disturbing floor height or mounts. */
    public CarriageDefinition withBogeyReversed(int bogeyIndex, boolean nextReversed) {
        if (bogeyIndex < 0 || bogeyIndex >= baseBogeys.size()) {
            throw new IndexOutOfBoundsException("Invalid bogey index: " + bogeyIndex);
        }
        BogeyDefinition prev = baseBogeys.get(bogeyIndex);
        if (prev.reversed() == nextReversed) {
            return this;
        }
        var updated = new ArrayList<>(baseBogeys);
        updated.set(bogeyIndex, new BogeyDefinition(
                prev.id(), prev.modelId(), prev.offset(),
                prev.geometry(), prev.parameters(), prev.mount(), nextReversed));
        return new CarriageDefinition(id, updated, baseCouplings, rearExtent, frontExtent, floorHeight);
    }

    /** Shifts one canonical base bogey mount by {@code delta} and updates its signed forward offset. */
    public CarriageDefinition withShiftedBogeyMount(int bogeyIndex, Point3 delta) {
        if (bogeyIndex < 0 || bogeyIndex >= baseBogeys.size()) {
            throw new IndexOutOfBoundsException("Invalid bogey index: " + bogeyIndex);
        }
        Objects.requireNonNull(delta, "delta");
        BogeyDefinition prev = baseBogeys.get(bogeyIndex);
        BogeyMount mount = prev.mount();
        Point3 nextPoint = mount.bodyPoint().plus(delta);
        var updated = new ArrayList<>(baseBogeys);
        updated.set(bogeyIndex, new BogeyDefinition(
                prev.id(), prev.modelId(), -nextPoint.z(),
                prev.geometry(), prev.parameters(),
                new BogeyMount(nextPoint, mount.trackPivot(), mount.type(), mount.lateralLimit()),
                prev.reversed()));
        return new CarriageDefinition(id, updated, baseCouplings, rearExtent, frontExtent, floorHeight);
    }

    /** Updates one canonical coupling endpoint's installed adapter without disturbing floor height. */
    public CarriageDefinition withCouplingAdapter(UUID endpointId, CouplerAdapter nextAdapter) {
        Objects.requireNonNull(endpointId, "endpointId");
        var updated = baseCouplings.stream()
                .map(e -> e.id().equals(endpointId) ? e.withAdapter(nextAdapter) : e)
                .toList();
        if (updated.equals(baseCouplings)) {
            return this;
        }
        return new CarriageDefinition(id, baseBogeys, updated, rearExtent, frontExtent, floorHeight);
    }

    /** Keep one geometric end as the rail anchor, independently of scan/list order or velocity. */
    public BogeyDefinition referenceBogey() {
        return effectiveBogeys().stream().min(Comparator.comparingDouble(BogeyDefinition::offset)).orElseThrow();
    }

    private static List<BogeyDefinition> unshiftBogeys(List<BogeyDefinition> bogeys, double floorOffset) {
        Objects.requireNonNull(bogeys, "bogeys");
        double canonicalOffset = BogeyCellData.heightOffset(floorHeightFromOffset(floorOffset));
        if (canonicalOffset == 0.0) {
            return bogeys;
        }
        Point3 shift = new Point3(0.0, canonicalOffset, 0.0);
        return bogeys.stream().map(b -> {
            Objects.requireNonNull(b, "bogey");
            return shiftBogey(b, shift);
        }).toList();
    }

    private static List<CouplingEndpoint> unshiftCouplings(List<CouplingEndpoint> couplings, double floorOffset) {
        Objects.requireNonNull(couplings, "couplings");
        double canonicalOffset = BogeyCellData.heightOffset(floorHeightFromOffset(floorOffset));
        if (canonicalOffset == 0.0) {
            return couplings;
        }
        Point3 shift = new Point3(0.0, canonicalOffset, 0.0);
        return couplings.stream().map(e -> {
            Objects.requireNonNull(e, "coupling");
            return shiftCoupling(e, shift);
        }).toList();
    }

    private static BogeyDefinition shiftBogey(BogeyDefinition b, Point3 shift) {
        BogeyMount m = b.mount();
        return new BogeyDefinition(
                b.id(),
                b.modelId(),
                b.offset(),
                b.geometry(),
                b.parameters(),
                new BogeyMount(m.bodyPoint().plus(shift), m.trackPivot(), m.type(), m.lateralLimit()),
                b.reversed());
    }

    private static CouplingEndpoint shiftCoupling(CouplingEndpoint e, Point3 shift) {
        return new CouplingEndpoint(
                e.id(),
                e.blockCenter(),
                e.facing(),
                e.axis(),
                e.start().plus(shift),
                e.complete().plus(shift),
                e.kind(),
                e.maxExtension(),
                e.model(),
                e.adapter(),
                e.visual());
    }
}
