package willow.train.hexie.base.panel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * API-4: Pure-Z0 ({@code base}) strong-typed coordinator for registered {@link PanelFacet}
 * extensions across both static worlds and running carriage {@link BlockSpace}s.
 *
 * <p>Replaces the legacy opaque-{@code byte[]} framework with pure strong-typed
 * {@link PanelFacet.CellView} scanning and {@link PanelFacet.CellMutation} planning/application.
 * Has zero dependencies outside {@code java.*} and {@code willow.train.hexie.base.*}.
 */
public final class PanelFramework {
    private final PanelFacet.Registry registry;

    public PanelFramework() {
        this(new PanelFacet.Registry());
    }

    public PanelFramework(PanelFacet.Registry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    public PanelFacet.Registry registry() {
        return registry;
    }

    public void register(PanelFacet facet) {
        registry.register(facet);
    }

    public boolean unregister(String facetId) {
        return registry.unregister(facetId);
    }

    public boolean hasRegisteredFacets() {
        return !registry.isEmpty();
    }

    // =========================================================================
    // Strong-Typed Pure-Z0 Reports & Plans
    // =========================================================================

    /** Physical bounding dimensions of a scanned carriage cell set. */
    public record Dimensions(
            int scannedBlocks,
            int lengthBlocks,
            int widthBlocks,
            int heightBlocks,
            boolean alongX
    ) {
        public static final Dimensions ZERO = new Dimensions(0, 0, 0, 0, false);

        public Dimensions {
            scannedBlocks = Math.max(0, scannedBlocks);
            lengthBlocks = Math.max(0, lengthBlocks);
            widthBlocks = Math.max(0, widthBlocks);
            heightBlocks = Math.max(0, heightBlocks);
        }

        public double conversionLength() {
            return lengthBlocks <= 0 ? 0.0 : lengthBlocks / ITrainsPresets.CONVERSION_LENGTH_UNIT_METERS;
        }

        public static Dimensions measure(Collection<Cell> cells) {
            if (cells == null || cells.isEmpty()) {
                return ZERO;
            }
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            Set<Cell> unique = new LinkedHashSet<>(cells.size());
            for (Cell cell : cells) {
                if (cell == null || !unique.add(cell)) continue;
                if (cell.x() < minX) minX = cell.x();
                if (cell.x() > maxX) maxX = cell.x();
                if (cell.y() < minY) minY = cell.y();
                if (cell.y() > maxY) maxY = cell.y();
                if (cell.z() < minZ) minZ = cell.z();
                if (cell.z() > maxZ) maxZ = cell.z();
            }
            if (unique.isEmpty()) {
                return ZERO;
            }
            int dx = maxX - minX + 1;
            int dy = maxY - minY + 1;
            int dz = maxZ - minZ + 1;
            return new Dimensions(unique.size(), Math.max(dx, dz), Math.min(dx, dz), dy, dx >= dz);
        }
    }

    /** Result of scanning a {@link BlockSpace} across all registered {@link PanelFacet}s. */
    public record ScanReport(
            boolean carriageSpace,
            Dimensions dimensions,
            List<PanelFacet.FacetScan> facets,
            int totalHits
    ) {
        public ScanReport {
            dimensions = dimensions == null ? Dimensions.ZERO : dimensions;
            facets = (facets == null || facets.isEmpty()) ? List.of() : List.copyOf(facets);
            totalHits = Math.max(0, totalHits);
        }

        public boolean isEmpty() {
            return facets.isEmpty();
        }

        public Optional<PanelFacet.FacetScan> facet(String facetId) {
            if (facetId == null) return Optional.empty();
            for (PanelFacet.FacetScan scan : facets) {
                if (scan.facetId().equals(facetId)) {
                    return Optional.of(scan);
                }
            }
            return Optional.empty();
        }

        public Map<String, Map<String, String>> valuesByFacet() {
            if (facets.isEmpty()) {
                return Map.of();
            }
            Map<String, Map<String, String>> out = new LinkedHashMap<>(facets.size());
            for (PanelFacet.FacetScan scan : facets) {
                out.put(scan.facetId(), scan.values());
            }
            return Collections.unmodifiableMap(out);
        }
    }

    /** Pure planned mutations produced by registered {@link PanelFacet}s before committing to any space. */
    public record ApplyPlan(
            List<PanelFacet.CellMutation> mutations,
            int appliedFacets,
            int affectedCells,
            boolean attachmentsMutated
    ) {
        public static final ApplyPlan EMPTY = new ApplyPlan(List.of(), 0, 0, false);

        public ApplyPlan {
            mutations = (mutations == null || mutations.isEmpty()) ? List.of() : List.copyOf(mutations);
            appliedFacets = Math.max(0, appliedFacets);
            affectedCells = Math.max(0, affectedCells);
        }

        public boolean isEmpty() {
            return mutations.isEmpty();
        }
    }

    /** Execution report after applying a {@link PanelFramework} draft batch onto a {@link BlockSpace}. */
    public record ApplyReport(
            int appliedFacets,
            int affectedCells,
            boolean blockMutated,
            boolean attachmentsMutated
    ) {
        public static final ApplyReport NOOP = new ApplyReport(0, 0, false, false);

        public ApplyReport {
            appliedFacets = Math.max(0, appliedFacets);
            affectedCells = Math.max(0, affectedCells);
        }

        public boolean anyMutated() {
            return blockMutated || attachmentsMutated;
        }
    }

    // =========================================================================
    // Pure CellView Scan & Apply Planning (Bridged by itrains Zone)
    // =========================================================================

    /**
     * Scans all registered {@link PanelFacet}s against immutable {@link PanelFacet.CellView}s.
     * Facets reporting {@code scanCount <= 0} are omitted so unused addon facets remain hidden.
     */
    public List<PanelFacet.FacetScan> scanFacets(List<PanelFacet.CellView> cells) {
        if (registry.isEmpty() || cells == null || cells.isEmpty()) {
            return List.of();
        }
        List<PanelFacet.CellView> immutableCells = List.copyOf(cells);
        List<PanelFacet.FacetScan> results = new ArrayList<>();
        for (PanelFacet facet : registry.all()) {
            int hits = facet.scanCount(immutableCells);
            if (hits <= 0) {
                continue;
            }
            Map<String, String> values = facet.scanExtra(immutableCells);
            results.add(new PanelFacet.FacetScan(facet.facetId(), facet.displayKey(), hits, values));
        }
        return results.isEmpty() ? List.of() : List.copyOf(results);
    }

    /**
     * Plans strong-typed {@link PanelFacet.CellMutation}s for every registered facet present in
     * {@code drafts} whose {@link PanelFacet#scanCount(List)} is positive on {@code cells}.
     */
    public ApplyPlan planApply(List<PanelFacet.CellView> cells, Map<String, Map<String, String>> drafts) {
        if (registry.isEmpty() || cells == null || cells.isEmpty() || drafts == null || drafts.isEmpty()) {
            return ApplyPlan.EMPTY;
        }
        List<PanelFacet.CellView> immutableCells = List.copyOf(cells);
        Map<Cell, PanelFacet.CellView> cellsByPos = new LinkedHashMap<>(immutableCells.size());
        for (PanelFacet.CellView view : immutableCells) {
            cellsByPos.put(view.cell(), view);
        }

        List<PanelFacet.CellMutation> allMutations = new ArrayList<>();
        Set<Cell> affected = new LinkedHashSet<>();
        int appliedFacets = 0;
        boolean attachmentsMutated = false;

        for (PanelFacet facet : registry.all()) {
            Map<String, String> rawDraft = drafts.get(facet.facetId());
            if (rawDraft == null) {
                continue;
            }
            if (facet.scanCount(immutableCells) <= 0) {
                continue;
            }
            Map<String, String> cleanDraft = PanelFacet.FacetScan.sanitizeValues(rawDraft);
            List<PanelFacet.CellMutation> planned = facet.applyExtra(immutableCells, cleanDraft);
            if (planned == null || planned.isEmpty()) {
                continue;
            }
            boolean facetEmitted = false;
            for (PanelFacet.CellMutation mutation : planned) {
                if (mutation == null || mutation.isEmpty()) {
                    continue;
                }
                PanelFacet.CellView target = cellsByPos.get(mutation.cell());
                if (target == null) {
                    continue;
                }
                allMutations.add(mutation);
                affected.add(mutation.cell());
                facetEmitted = true;
                if (!attachmentsMutated && mutatesAttachments(mutation, target)) {
                    attachmentsMutated = true;
                }
            }
            if (facetEmitted) {
                appliedFacets++;
            }
        }

        if (allMutations.isEmpty()) {
            return ApplyPlan.EMPTY;
        }
        return new ApplyPlan(List.copyOf(allMutations), appliedFacets, affected.size(), attachmentsMutated);
    }

    private static boolean mutatesAttachments(PanelFacet.CellMutation mutation, PanelFacet.CellView target) {
        if (mutation.clearNonStickerAttachments() && target.hasNonStickerAttachments()) {
            return true;
        }
        if (mutation.attachmentRemovals().isEmpty() && mutation.attachmentUpserts().isEmpty()) {
            return false;
        }
        List<AttachmentData> existing = target.attachments();
        if (existing.isEmpty()) {
            return !mutation.attachmentUpserts().isEmpty();
        }
        Map<UUID, AttachmentData> existingById = new LinkedHashMap<>(existing.size());
        for (AttachmentData att : existing) {
            existingById.put(att.attachmentId(), att);
        }
        for (UUID id : mutation.attachmentRemovals()) {
            if (existingById.containsKey(id)) {
                return true;
            }
        }
        for (AttachmentData att : mutation.attachmentUpserts()) {
            if (!att.equals(existingById.get(att.attachmentId()))) {
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // Direct Unified BlockSpace / ScopedBlockSpace Convenience Operations
    // =========================================================================

    /** Scans all non-air cells enumerated by {@code space}. */
    public ScanReport scan(BlockSpace space) {
        Objects.requireNonNull(space, "space");
        return scan(space, space.enumeratedCells());
    }

    /** Scans the requested {@code cells} inside {@code space} (respecting {@link BlockSpace#inBounds(Cell)}). */
    public ScanReport scan(BlockSpace space, Collection<Cell> cells) {
        Objects.requireNonNull(space, "space");
        List<PanelFacet.CellView> views = PanelFacet.CellView.captureNonAir(space, cells);
        List<Cell> scannedCells = new ArrayList<>(views.size());
        for (PanelFacet.CellView v : views) {
            scannedCells.add(v.cell());
        }
        Dimensions dims = Dimensions.measure(scannedCells);
        List<PanelFacet.FacetScan> facetScans = scanFacets(views);
        int totalHits = 0;
        for (PanelFacet.FacetScan fs : facetScans) {
            totalHits += fs.hitCount();
        }
        return new ScanReport(space.isCarriageSpace(), dims, facetScans, totalHits);
    }

    /** Applies extra-facet drafts to all cells enumerated by {@code space}. */
    public ApplyReport applyDrafts(BlockSpace space, Map<String, Map<String, String>> drafts) {
        Objects.requireNonNull(space, "space");
        return applyDrafts(space, space.enumeratedCells(), drafts);
    }

    /**
     * Plans and applies extra-facet drafts onto {@code space} strictly within {@code cells}
     * using an atomic rollback-capable {@link BlockSpaceOps.Transaction}.
     */
    public ApplyReport applyDrafts(
            BlockSpace space,
            Collection<Cell> cells,
            Map<String, Map<String, String>> drafts) {
        Objects.requireNonNull(space, "space");
        if (registry.isEmpty() || cells == null || cells.isEmpty() || drafts == null || drafts.isEmpty()) {
            return ApplyReport.NOOP;
        }
        List<PanelFacet.CellView> views = PanelFacet.CellView.captureNonAir(space, cells);
        ApplyPlan plan = planApply(views, drafts);
        if (plan.isEmpty()) {
            return ApplyReport.NOOP;
        }
        PanelFacet.ApplyOutcome total = PanelFacet.ApplyOutcome.NOOP;
        Set<Cell> mutatedCells = new LinkedHashSet<>();
        try (BlockSpaceOps.Transaction tx = BlockSpaceOps.beginTransaction(space, BlockSpace.WriteMode.NORMAL)) {
            for (PanelFacet.CellMutation mutation : plan.mutations()) {
                PanelFacet.ApplyOutcome outcome = mutation.applyTo(tx);
                if (outcome.anyMutated()) {
                    mutatedCells.add(mutation.cell());
                    total = total.combine(outcome);
                }
            }
            tx.commit();
        }
        if (!total.anyMutated()) {
            return ApplyReport.NOOP;
        }
        return new ApplyReport(plan.appliedFacets(), mutatedCells.size(),
                total.blockMutated(), total.attachmentsMutated());
    }
}
