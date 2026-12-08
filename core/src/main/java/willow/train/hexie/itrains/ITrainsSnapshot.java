package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.panel.ITrainsCouplerEnd;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java immutable iTrains session, carriage, target-count, extra-facet, and consist-summary snapshots
 * mirrored from original {@code iTrainsCarriage}, {@code iTrainsSummary}, and {@code iTrainsMenu}
 * with zero Minecraft/NBT/SNBT types.
 */
public final class ITrainsSnapshot {
    public static final int MAX_CARRIAGES = 32;
    public static final int MAX_TRAIN_NAME_LEN = 128;

    private ITrainsSnapshot() {}

    /** Logical carriage role in a consist (verbatim to {@code iTrainsCarriage.Role}). */
    public enum CarriageRole {
        COACH,
        HEAD,
        LOCOMOTIVE;

        public boolean isLeadCapable() {
            return this != COACH;
        }
    }

    /** Discovered physical dimensions and discovery metadata of a single carriage. */
    public record CarriageStructure(
            boolean running,
            boolean usedSuperGlue,
            int scannedBlocks,
            int lengthBlocks,
            int widthBlocks,
            int heightBlocks,
            boolean alongX
    ) {
        public static final CarriageStructure EMPTY = new CarriageStructure(false, false, 0, 0, 0, 0, false);

        public CarriageStructure {
            scannedBlocks = Math.max(0, scannedBlocks);
            lengthBlocks = Math.max(0, lengthBlocks);
            widthBlocks = Math.max(0, widthBlocks);
            heightBlocks = Math.max(0, heightBlocks);
        }

        public double computedConversionLength() {
            return lengthBlocks <= 0 ? 0.0 : lengthBlocks / ITrainsPresets.CONVERSION_LENGTH_UNIT_METERS;
        }

        public String formattedConversionLength() {
            return ITrainsPresets.formatConversionLength(lengthBlocks);
        }

        public CarriageStructure withRunning(boolean nextRunning) {
            return this.running == nextRunning
                    ? this
                    : new CarriageStructure(nextRunning, usedSuperGlue, scannedBlocks,
                            lengthBlocks, widthBlocks, heightBlocks, alongX);
        }
    }

    /**
     * Per-category editable target hit counts for one scanned carriage.
     * Mirrors original {@code iTrainsSummary} counts plus {@code extraFacets} for Z0 addon facets.
     */
    public record TargetCounts(
            int carriageType,
            int lacqueredBoard,
            int carriageNo,
            int trainSpeed,
            int modernMarking,
            int panelText,
            int electronicNumber,
            int crh2Head,
            int ss7dHead,
            int endFace25g,
            int mid25z,
            int window25z,
            int ss7dCarport,
            int bogey,
            int extraFacets
    ) {
        public static final TargetCounts EMPTY = new TargetCounts(
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

        public TargetCounts(
                int carriageType,
                int lacqueredBoard,
                int carriageNo,
                int trainSpeed,
                int modernMarking,
                int panelText,
                int electronicNumber,
                int crh2Head,
                int ss7dHead,
                int endFace25g,
                int mid25z,
                int window25z,
                int ss7dCarport,
                int bogey
        ) {
            this(carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking, panelText,
                    electronicNumber, crh2Head, ss7dHead, endFace25g, mid25z, window25z, ss7dCarport, bogey, 0);
        }

        public TargetCounts {
            carriageType = Math.max(0, carriageType);
            lacqueredBoard = Math.max(0, lacqueredBoard);
            carriageNo = Math.max(0, carriageNo);
            trainSpeed = Math.max(0, trainSpeed);
            modernMarking = Math.max(0, modernMarking);
            panelText = Math.max(0, panelText);
            electronicNumber = Math.max(0, electronicNumber);
            crh2Head = Math.max(0, crh2Head);
            ss7dHead = Math.max(0, ss7dHead);
            endFace25g = Math.max(0, endFace25g);
            mid25z = Math.max(0, mid25z);
            window25z = Math.max(0, window25z);
            ss7dCarport = Math.max(0, ss7dCarport);
            bogey = Math.max(0, bogey);
            extraFacets = Math.max(0, extraFacets);
        }

        public int headTotal() {
            return crh2Head + ss7dHead;
        }

        public int headNumber() {
            return headTotal();
        }

        public int appearanceTotal() {
            return mid25z + window25z + ss7dCarport;
        }

        public int totalBuiltinEditableTargets() {
            return carriageType + lacqueredBoard + carriageNo + trainSpeed
                    + modernMarking + panelText + electronicNumber
                    + headTotal() + endFace25g + appearanceTotal() + bogey;
        }

        public int totalEditableTargets() {
            return totalBuiltinEditableTargets() + extraFacets;
        }

        public int totalEditable() {
            return totalEditableTargets();
        }

        public int countFor(ITrainsCategory category) {
            if (category == null) return 0;
            return switch (category) {
                case CARRIAGE_TYPE -> carriageType;
                case LACQUERED_BOARD -> lacqueredBoard;
                case CARRIAGE_NO -> carriageNo;
                case TRAIN_SPEED -> trainSpeed;
                case MODERN_MARKING -> modernMarking;
                case PANEL_TEXT -> panelText;
                case ELECTRONIC_NUMBER -> electronicNumber;
                case HEAD_NUMBER -> headTotal();
                case ENDFACE_25G -> endFace25g;
                case APPEARANCE -> appearanceTotal();
                case BOGEY -> bogey;
                case EXTRA_FACETS -> extraFacets;
            };
        }

        public int defaultApplyMask() {
            return ITrainsCategory.defaultApplyMask(this::countFor);
        }

        public int visibleCategoryMask() {
            int mask = 0;
            for (ITrainsCategory cat : ITrainsCategory.values()) {
                if (countFor(cat) > 0) {
                    mask |= cat.bit();
                }
            }
            return mask;
        }

        public TargetCounts withExtraFacets(int nextExtraFacets) {
            int safe = Math.max(0, nextExtraFacets);
            if (safe == this.extraFacets) return this;
            return new TargetCounts(
                    carriageType, lacqueredBoard, carriageNo, trainSpeed, modernMarking, panelText,
                    electronicNumber, crh2Head, ss7dHead, endFace25g, mid25z, window25z, ss7dCarport, bogey, safe);
        }
    }

    /** Immutable snapshot of one Z0 {@code PanelFramework} addon facet discovered on a carriage. */
    public record ExtraFacetSnapshot(
            String facetId,
            String displayKey,
            int hitCount,
            Map<String, String> values
    ) {
        public ExtraFacetSnapshot {
            facetId = ITrainsPresets.clean(facetId, 128).trim();
            displayKey = ITrainsPresets.clean(displayKey, 128).trim();
            if (displayKey.isEmpty()) {
                displayKey = facetId;
            }
            hitCount = Math.max(0, hitCount);
            if (values == null || values.isEmpty()) {
                values = Map.of();
            } else {
                Map<String, String> copy = new LinkedHashMap<>(values.size());
                for (Map.Entry<String, String> e : values.entrySet()) {
                    if (e.getKey() == null) continue;
                    String k = ITrainsPresets.clean(e.getKey(), 128).trim();
                    if (k.isEmpty()) continue;
                    String v = e.getValue() == null ? "" : ITrainsPresets.clean(e.getValue(), ITrainsPresets.MAX_SIGN_TEXT);
                    copy.put(k, v);
                }
                values = Collections.unmodifiableMap(copy);
            }
        }
    }

    /** Complete pure-Java immutable snapshot of one editable carriage inside an iTrains session. */
    public record CarriageSnapshot(
            boolean running,
            UUID trainId,
            UUID carriageId,
            Cell staticOrigin,
            int consistIndex,
            CarriageRole role,
            CarriageStructure structure,
            ITrainsCouplerEnd leftEnd,
            ITrainsCouplerEnd rightEnd,
            TargetCounts counts,
            ITrainsTemplateModel data,
            List<ExtraFacetSnapshot> extraFacets
    ) {
        public static final CarriageSnapshot EMPTY = new CarriageSnapshot(
                false, null, null, null, 0, CarriageRole.COACH,
                CarriageStructure.EMPTY, ITrainsCouplerEnd.NONE, ITrainsCouplerEnd.NONE,
                TargetCounts.EMPTY, ITrainsTemplateModel.DEFAULT, List.of());

        public CarriageSnapshot {
            consistIndex = Math.max(0, consistIndex);
            role = role == null ? CarriageRole.COACH : role;
            structure = (structure == null ? CarriageStructure.EMPTY : structure).withRunning(running);
            leftEnd = leftEnd == null ? ITrainsCouplerEnd.NONE : leftEnd;
            rightEnd = rightEnd == null ? ITrainsCouplerEnd.NONE : rightEnd;
            data = data == null ? ITrainsTemplateModel.DEFAULT : data.sanitized();
            if (extraFacets == null || extraFacets.isEmpty()) {
                extraFacets = List.of();
            } else {
                List<ExtraFacetSnapshot> copy = new ArrayList<>(extraFacets.size());
                for (ExtraFacetSnapshot facet : extraFacets) {
                    if (facet != null && !facet.facetId().isEmpty()) {
                        copy.add(facet);
                    }
                }
                extraFacets = copy.isEmpty() ? List.of() : List.copyOf(copy);
            }
            counts = counts == null ? TargetCounts.EMPTY : counts;
            if (extraFacets.isEmpty()) {
                counts = counts.withExtraFacets(0);
            } else if (counts.extraFacets() == 0) {
                int hits = 0;
                for (ExtraFacetSnapshot facet : extraFacets) {
                    hits += Math.max(1, facet.hitCount());
                }
                counts = counts.withExtraFacets(hits);
            }
        }

        public static CarriageSnapshot forStatic(
                Cell staticOrigin,
                CarriageStructure structure,
                TargetCounts counts,
                ITrainsTemplateModel data,
                List<ExtraFacetSnapshot> extraFacets) {
            return new CarriageSnapshot(
                    false, null, null, staticOrigin, 0, CarriageRole.COACH,
                    structure, ITrainsCouplerEnd.NONE, ITrainsCouplerEnd.NONE,
                    counts, data, extraFacets);
        }

        public boolean contraption() {
            return running;
        }

        public boolean usedSuperGlue() {
            return structure.usedSuperGlue();
        }

        public int scannedBlocks() {
            return structure.scannedBlocks();
        }

        public int lengthBlocks() {
            return structure.lengthBlocks();
        }

        public int widthBlocks() {
            return structure.widthBlocks();
        }

        public int heightBlocks() {
            return structure.heightBlocks();
        }

        public boolean alongX() {
            return structure.alongX();
        }

        public double computedConversionLength() {
            return structure.computedConversionLength();
        }

        public boolean hasExtraFacets() {
            return !extraFacets.isEmpty();
        }

        /** Returns an immutable map of {@code facetId -> (key -> value)} for draft editing and facet apply. */
        public Map<String, Map<String, String>> extraFacetValues() {
            if (extraFacets.isEmpty()) return Map.of();
            Map<String, Map<String, String>> out = new LinkedHashMap<>(extraFacets.size());
            for (ExtraFacetSnapshot facet : extraFacets) {
                out.put(facet.facetId(), facet.values());
            }
            return Collections.unmodifiableMap(out);
        }

        /** Ordered categories with hit count &gt; 0 ({@link ITrainsCategory#EXTRA_FACETS} hidden when empty). */
        public List<ITrainsCategory> visibleCategories() {
            List<ITrainsCategory> visible = new ArrayList<>();
            for (ITrainsCategory cat : ITrainsCategory.values()) {
                if (cat == ITrainsCategory.EXTRA_FACETS && extraFacets.isEmpty()) continue;
                if (counts.countFor(cat) > 0) {
                    visible.add(cat);
                }
            }
            return List.copyOf(visible);
        }

        public int visibleCategoryMask() {
            return counts.visibleCategoryMask();
        }

        public int defaultApplyMask() {
            return counts.defaultApplyMask() & visibleCategoryMask();
        }
    }

    /** Consist-level metadata and 32-car windowing boundary descriptors for an open iTrains session. */
    public record ConsistSummary(
            UUID trainId,
            String trainName,
            int windowStart,
            int totalConsistSize,
            int activeIndex,
            int clickedIndex,
            boolean supportsConsistEdit,
            boolean trainStopped,
            boolean openedWithOffhand,
            boolean hasBoundaryBeforeFirst,
            ITrainsCouplerEnd boundaryBeforeFirst,
            boolean hasBoundaryAfterLast,
            ITrainsCouplerEnd boundaryAfterLast
    ) {
        public static final ConsistSummary STATIC_SINGLE = new ConsistSummary(
                null, "", 0, 1, 0, 0, false, true, false,
                false, ITrainsCouplerEnd.NONE, false, ITrainsCouplerEnd.NONE);

        public ConsistSummary {
            trainName = ITrainsPresets.clean(trainName, MAX_TRAIN_NAME_LEN).trim();
            windowStart = Math.max(0, windowStart);
            totalConsistSize = Math.max(1, totalConsistSize);
            activeIndex = Math.max(0, activeIndex);
            clickedIndex = Math.max(0, clickedIndex);
            boundaryBeforeFirst = hasBoundaryBeforeFirst && boundaryBeforeFirst != null
                    ? boundaryBeforeFirst : ITrainsCouplerEnd.NONE;
            boundaryAfterLast = hasBoundaryAfterLast && boundaryAfterLast != null
                    ? boundaryAfterLast : ITrainsCouplerEnd.NONE;
        }

        public ConsistSummary withClampedIndices(int windowSize) {
            int maxIdx = Math.max(0, windowSize - 1);
            int clampedActive = Math.min(activeIndex, maxIdx);
            int clampedClicked = Math.min(clickedIndex, maxIdx);
            int minTotal = Math.max(totalConsistSize, windowStart + windowSize);
            if (clampedActive == activeIndex && clampedClicked == clickedIndex && minTotal == totalConsistSize) {
                return this;
            }
            return new ConsistSummary(
                    trainId, trainName, windowStart, minTotal, clampedActive, clampedClicked,
                    supportsConsistEdit, trainStopped, openedWithOffhand,
                    hasBoundaryBeforeFirst, boundaryBeforeFirst, hasBoundaryAfterLast, boundaryAfterLast);
        }
    }

    /** Full pure-Java open-session payload handed from server/service to client iTrains screen. */
    public record SessionBundle(
            ConsistSummary consist,
            List<CarriageSnapshot> carriages,
            ITrainsTemplateModel itemTemplate
    ) {
        public SessionBundle {
            if (carriages == null || carriages.isEmpty()) {
                carriages = List.of(CarriageSnapshot.EMPTY);
            } else {
                int cap = Math.min(MAX_CARRIAGES, carriages.size());
                List<CarriageSnapshot> copy = new ArrayList<>(cap);
                for (int i = 0; i < cap; i++) {
                    CarriageSnapshot c = carriages.get(i);
                    copy.add(c == null ? CarriageSnapshot.EMPTY : c);
                }
                carriages = List.copyOf(copy);
            }
            consist = (consist == null ? ConsistSummary.STATIC_SINGLE : consist).withClampedIndices(carriages.size());
            itemTemplate = itemTemplate == null ? null : itemTemplate.sanitized();
        }

        public static SessionBundle forStatic(
                CarriageSnapshot carriage,
                boolean openedWithOffhand,
                ITrainsTemplateModel itemTemplate) {
            ConsistSummary summary = new ConsistSummary(
                    null, "", 0, 1, 0, 0, false, true, openedWithOffhand,
                    false, ITrainsCouplerEnd.NONE, false, ITrainsCouplerEnd.NONE);
            return new SessionBundle(summary, List.of(carriage == null ? CarriageSnapshot.EMPTY : carriage), itemTemplate);
        }

        public CarriageSnapshot activeCarriage() {
            return carriages.get(consist.activeIndex());
        }

        public CarriageSnapshot clickedCarriage() {
            return carriages.get(consist.clickedIndex());
        }

        public boolean isRunning() {
            return activeCarriage().running();
        }

        public boolean isAssembledTrain() {
            return isRunning();
        }

        public boolean hasItemTemplate() {
            return itemTemplate != null;
        }

        public Optional<ITrainsTemplateModel> itemTemplateOptional() {
            return Optional.ofNullable(itemTemplate);
        }

        public UUID trainId() {
            return consist.trainId();
        }

        public String trainName() {
            return consist.trainName();
        }

        public int windowStart() {
            return consist.windowStart();
        }

        public int totalConsistSize() {
            return consist.totalConsistSize();
        }

        public int activeIndex() {
            return consist.activeIndex();
        }

        public int clickedIndex() {
            return consist.clickedIndex();
        }

        public boolean supportsConsistEdit() {
            return consist.supportsConsistEdit();
        }

        public boolean trainStopped() {
            return consist.trainStopped();
        }

        public boolean openedWithOffhand() {
            return consist.openedWithOffhand();
        }

        public boolean hasBoundaryBeforeFirst() {
            return consist.hasBoundaryBeforeFirst();
        }

        public ITrainsCouplerEnd boundaryBeforeFirst() {
            return consist.boundaryBeforeFirst();
        }

        public boolean hasBoundaryAfterLast() {
            return consist.hasBoundaryAfterLast();
        }

        public ITrainsCouplerEnd boundaryAfterLast() {
            return consist.boundaryAfterLast();
        }
    }
}
