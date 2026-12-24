package willow.train.hexie.consist.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.coupler.ArticulatedCouplers;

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
 *       on read from canonical base geometry minus {@link #floorOffset()} for rail-height parts.
 *       The seat and plate stay on their mounting faces. This eliminates cumulative
 *       vertical drift across repeated floor-height adjustments and deploy/pickup cycles.</li>
 * </ul>
 */
public final class CarriageDefinition {
    public static final int MIN_FLOOR_HEIGHT = BogeyCellData.MIN_HEIGHT;
    public static final int DEFAULT_FLOOR_HEIGHT = BogeyCellData.DEFAULT_HEIGHT;
    public static final int ORIGINAL_FLOOR_HEIGHT = BogeyCellData.ORIGINAL_HEIGHT;
    public static final int MAX_FLOOR_HEIGHT = BogeyCellData.MAX_HEIGHT;
    public static final double RAIL_HEIGHT_INCREASE = BogeyCellData.RAIL_HEIGHT_INCREASE;

    // A suspended car with only articulation plates still needs body inertia when uncoupled.
    // Use one standard passenger support's load per such car, independent of plate count.
    private static final double SUSPENDED_BODY_MASS_KG = 24_000;

    private final UUID id;
    private final List<BogeyDefinition> baseBogeys;
    private final List<CouplingEndpoint> baseCouplings;
    private final double rearExtent;
    private final double frontExtent;
    private final int floorHeight;

    // Precomputed derived views so hot solver/sync/render paths incur zero stream/list allocations.
    private final double cachedFloorOffset;
    private final List<BogeyMount> cachedBaseBogeyMounts;
    private final List<BogeyMount> cachedEffectiveBogeyMounts;
    private final List<BogeyDefinition> cachedEffectiveBogeys;
    private final List<CouplingEndpoint> cachedEffectiveCouplings;
    private final double cachedMassKg;
    private final BogeyDefinition cachedReferenceBogey;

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

    public CarriageDefinition(UUID id, List<BogeyDefinition> baseBogeys, List<CouplingEndpoint> baseCouplings,
                              double rearExtent, double frontExtent, int floorHeight) {
        this.id = Objects.requireNonNull(id, "id");
        this.baseBogeys = List.copyOf(baseBogeys);
        this.baseCouplings = List.copyOf(baseCouplings);
        this.rearExtent = rearExtent;
        this.frontExtent = frontExtent;
        this.floorHeight = floorHeight;
        if (this.baseBogeys.isEmpty()) {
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
        double massSum = 0.0;
        for (BogeyDefinition bogey : this.baseBogeys) {
            if (!ids.add(bogey.id())) {
                throw new IllegalArgumentException("Duplicate bogey UUID");
            }
            massSum += bogey.parameters().loadKg();
        }
        for (CouplingEndpoint endpoint : this.baseCouplings) {
            if (!ids.add(endpoint.id())) {
                throw new IllegalArgumentException("Duplicate endpoint UUID");
            }
        }
        if (!Double.isFinite(massSum)) {
            throw new IllegalArgumentException("Carriage mass overflow");
        }
        this.cachedMassKg = massSum == 0 ? SUSPENDED_BODY_MASS_KG : massSum;
        this.cachedFloorOffset = BogeyCellData.heightOffset(floorHeight);

        List<BogeyMount> baseMounts = new ArrayList<>(this.baseBogeys.size());
        for (BogeyDefinition b : this.baseBogeys) {
            baseMounts.add(b.mount());
        }
        this.cachedBaseBogeyMounts = List.copyOf(baseMounts);

        if (this.cachedFloorOffset == 0.0) {
            this.cachedEffectiveBogeyMounts = this.cachedBaseBogeyMounts;
            this.cachedEffectiveBogeys = this.baseBogeys;
            this.cachedEffectiveCouplings = this.baseCouplings;
        } else {
            Point3 shift = new Point3(0.0, -this.cachedFloorOffset, 0.0);
            List<BogeyMount> effMounts = new ArrayList<>(this.baseBogeys.size());
            List<BogeyDefinition> effBogeys = new ArrayList<>(this.baseBogeys.size());
            for (BogeyDefinition b : this.baseBogeys) {
                BogeyDefinition sb = shiftBogey(b, shift);
                effBogeys.add(sb);
                effMounts.add(sb.mount());
            }
            this.cachedEffectiveBogeyMounts = List.copyOf(effMounts);
            this.cachedEffectiveBogeys = List.copyOf(effBogeys);

            List<CouplingEndpoint> effCouplings = new ArrayList<>(this.baseCouplings.size());
            for (CouplingEndpoint e : this.baseCouplings) {
                effCouplings.add(shiftCoupling(e, shift));
            }
            this.cachedEffectiveCouplings = List.copyOf(effCouplings);
        }

        BogeyDefinition ref = this.cachedEffectiveBogeys.get(0);
        for (int i = 1; i < this.cachedEffectiveBogeys.size(); i++) {
            BogeyDefinition cand = this.cachedEffectiveBogeys.get(i);
            if (Double.compare(cand.offset(), ref.offset()) < 0) {
                ref = cand;
            }
        }
        this.cachedReferenceBogey = ref;
    }

    public UUID id() { return id; }
    public List<BogeyDefinition> baseBogeys() { return baseBogeys; }
    public List<CouplingEndpoint> baseCouplings() { return baseCouplings; }
    public double rearExtent() { return rearExtent; }
    public double frontExtent() { return frontExtent; }
    public int floorHeight() { return floorHeight; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CarriageDefinition other)) return false;
        return Double.compare(other.rearExtent, rearExtent) == 0
                && Double.compare(other.frontExtent, frontExtent) == 0
                && floorHeight == other.floorHeight
                && id.equals(other.id)
                && baseBogeys.equals(other.baseBogeys)
                && baseCouplings.equals(other.baseCouplings);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, baseBogeys, baseCouplings, rearExtent, frontExtent, floorHeight);
    }

    @Override
    public String toString() {
        return "CarriageDefinition[id=" + id
                + ", baseBogeys=" + baseBogeys
                + ", baseCouplings=" + baseCouplings
                + ", rearExtent=" + rearExtent
                + ", frontExtent=" + frontExtent
                + ", floorHeight=" + floorHeight + "]";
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
        return cachedFloorOffset;
    }

    /** Canonical unshifted bogey mounts matching {@link #baseBogeys()} order. */
    public List<BogeyMount> baseBogeyMounts() {
        return cachedBaseBogeyMounts;
    }

    /**
     * Solver-space bogey mounts derived cleanly on read by subtracting {@link #floorOffset()} from
     * each canonical {@link #baseBogeyMounts()} {@code bodyPoint.y()}; {@code trackPivot} stays fixed.
     */
    public List<BogeyMount> effectiveBogeyMounts() {
        return cachedEffectiveBogeyMounts;
    }

    /** Effective bogey definitions with {@link #floorOffset()} applied purely on read. */
    public List<BogeyDefinition> effectiveBogeys() {
        return cachedEffectiveBogeys;
    }

    /** Ordinary couplers retain their rail height. Articulated faces follow the floor. */
    public List<CouplingEndpoint> effectiveCouplings() {
        return cachedEffectiveCouplings;
    }

    /** Solver-space view of bogey definitions (alias for {@link #effectiveBogeys()}). */
    public List<BogeyDefinition> bogeys() {
        return cachedEffectiveBogeys;
    }

    /** Solver-space view of coupling endpoints (alias for {@link #effectiveCouplings()}). */
    public List<CouplingEndpoint> couplings() {
        return cachedEffectiveCouplings;
    }

    /** Solver-space endpoint, or null if this carriage no longer owns it. */
    public CouplingEndpoint coupling(UUID endpointId) {
        for (CouplingEndpoint endpoint : cachedEffectiveCouplings) {
            if (endpoint.id().equals(endpointId)) return endpoint;
        }
        return null;
    }

    /** Match in unshifted body coordinates, including longitudinal tuning and carriage reversal. */
    public BogeyDefinition plateMount(CouplingEndpoint endpoint) {
        if (!CouplingRules.isPlate(endpoint)) return null;
        Point3 center = endpoint.localPivot().minus(ArticulatedCouplers.PLATE.complete());
        for (int i = 0; i < baseBogeys.size(); i++) {
            var mount = baseBogeys.get(i);
            if (BuiltinBogeyModel.byId(mount.modelId()) == BuiltinBogeyModel.ARTICULATED_PLATE
                    && mount.mount().bodyPoint().minus(center).lengthSquared() < 1e-12) {
                return cachedEffectiveBogeys.get(i);
            }
        }
        return null;
    }

    /** Only engaged plates lose their independent track support. Approaching plates stay on track. */
    public static Set<UUID> linkedPlateIds(List<CarriageDefinition> cars, List<CouplingConnection> links) {
        if (links.isEmpty()) return Set.of();
        Set<UUID> linked = new HashSet<>();
        for (var link : links) {
            linked.add(link.first());
            linked.add(link.second());
        }
        Set<UUID> plates = new HashSet<>();
        for (var car : cars) {
            for (var ep : car.couplings()) {
                if (!linked.contains(ep.id()) || !CouplingRules.isPlate(ep)) continue;
                var mount = car.plateMount(ep);
                if (mount == null) throw new IllegalArgumentException("Missing articulation plate mount");
                plates.add(mount.id());
            }
        }
        return plates;
    }

    public double massKg() {
        return cachedMassKg;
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
        List<CouplingEndpoint> endpoints = baseCouplings;
        if (BuiltinBogeyModel.byId(prev.modelId()) == BuiltinBogeyModel.ARTICULATED_PLATE) {
            Point3 pin = mount.bodyPoint().plus(ArticulatedCouplers.PLATE.complete());
            endpoints = baseCouplings.stream().map(ep -> {
                if (!CouplingRules.isPlate(ep) || ep.localPivot().minus(pin).lengthSquared() > 1e-12) return ep;
                Point3 contact = ep.complete().plus(ep.rotated(delta));
                return new CouplingEndpoint(ep.id(), ep.blockCenter(), ep.facing(),
                        new CouplingEndpoint.Axis(contact.x(), contact.z()), contact, contact,
                        ep.kind(), ep.maxExtension(), ep.model(), ep.adapter(), ep.visual());
            }).toList();
        }
        return new CarriageDefinition(id, updated, endpoints, rearExtent, frontExtent, floorHeight);
    }

    /** Updates one canonical coupling endpoint's installed adapter without disturbing floor height. */
    public CarriageDefinition withCouplingAdapter(UUID endpointId, CouplerAdapter nextAdapter) {
        return updateCoupling(endpointId, endpoint -> endpoint.withAdapter(nextAdapter));
    }

    /** Changing a visual must not round-trip the bogeys or coupling geometry through solver space. */
    public CarriageDefinition withCouplingVisual(UUID endpointId, CouplingEndpoint.Visual visual) {
        return updateCoupling(endpointId, endpoint -> new CouplingEndpoint(endpoint.id(), endpoint.blockCenter(),
                endpoint.facing(), endpoint.axis(), endpoint.start(), endpoint.complete(), endpoint.kind(),
                endpoint.maxExtension(), endpoint.model(), endpoint.adapter(), visual));
    }

    private CarriageDefinition updateCoupling(UUID endpointId, UnaryOperator<CouplingEndpoint> change) {
        Objects.requireNonNull(endpointId, "endpointId");
        for (int i = 0; i < baseCouplings.size(); i++) {
            CouplingEndpoint endpoint = baseCouplings.get(i);
            if (!endpoint.id().equals(endpointId)) continue;
            CouplingEndpoint next = change.apply(endpoint);
            if (endpoint.equals(next)) return this;

            var updated = new ArrayList<>(baseCouplings);
            updated.set(i, next);
            return withBaseCouplings(updated);
        }
        return this;
    }

    /** Keep one geometric end as the rail anchor, independently of scan/list order or velocity. */
    public BogeyDefinition referenceBogey() {
        return cachedReferenceBogey;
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
        if (CouplingRules.isSeat(e) || CouplingRules.isPlate(e)) return e;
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
