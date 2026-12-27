package willow.train.hexie.itrains;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.base.panel.ITrainsCouplerEnd;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.panel.PanelFacet;
import willow.train.hexie.itrains.ITrainsTemplateModel.AppearanceData;
import willow.train.hexie.itrains.ITrainsTemplateModel.BogeyData;
import willow.train.hexie.itrains.ITrainsTemplateModel.CarriageNoData;
import willow.train.hexie.itrains.ITrainsTemplateModel.CarriageTypeData;
import willow.train.hexie.itrains.ITrainsTemplateModel.ElectronicNumberData;
import willow.train.hexie.itrains.ITrainsTemplateModel.EndFace25gData;
import willow.train.hexie.itrains.ITrainsTemplateModel.HeadNumberData;
import willow.train.hexie.itrains.ITrainsTemplateModel.LacqueredBoardData;
import willow.train.hexie.itrains.ITrainsTemplateModel.ModernMarkingData;
import willow.train.hexie.itrains.ITrainsTemplateModel.PanelTextData;
import willow.train.hexie.itrains.ITrainsTemplateModel.TrainSpeedData;

/**
 * Per-carriage mutable UI draft state inside an open iTrains session.
 *
 * <p>Keeps edit drafts for all 11 built-in categories plus Z0 addon extra facets,
 * per-category dirty tracking, slot-preserving template merging, scroll offsets,
 * sub-tabs, and consist coupler preview state isolated per carriage.
 */
public final class ITrainsDraftState {
    public final ITrainsSnapshot.CarriageSnapshot initial;
    public final ITrainsSnapshot.CarriageRole role;
    public final ITrainsSnapshot.CarriageStructure structure;
    public final ITrainsSnapshot.TargetCounts counts;
    public final List<ITrainsCategory> visibleCategories;
    public final int visibleCategoryMask;

    public int applyMask;
    /** {@code null} represents the always-available Carriage Overview page. */
    public ITrainsCategory activeCategory;
    public int sidebarScroll;
    public int bogeyScroll;
    public int overviewScroll;

    // Per-carriage UI sub-state (isolated across carriage switches)
    public int endFaceSubTab;
    public int endFaceOffset;
    public int randomCodeIndex;
    public String randomMinStr = "300000";
    public String randomMaxStr = "399999";

    // Mutable category drafts
    public CarriageTypeData carriageType;
    public LacqueredBoardData lacqueredBoard;
    public CarriageNoData carriageNo;
    public TrainSpeedData trainSpeed;
    public ModernMarkingData modernMarking;
    public PanelTextData panelText;
    public ElectronicNumberData electronicNumber;
    public HeadNumberData headNumber;
    public EndFace25gData endFace25g;
    public AppearanceData appearance;
    public BogeyData bogey;

    /** Mutable working values for Z0 {@code PanelFramework} addon facets ({@code facetId -> (key -> value)}). */
    public final Map<String, Map<String, String>> extraFacets;

    public ITrainsTemplateModel appliedSnapshot;
    private Map<String, Map<String, String>> appliedExtraFacets;

    public ITrainsCouplerEnd leftEnd;
    public ITrainsCouplerEnd rightEnd;
    public boolean flippedLocally;

    public ITrainsDraftState(ITrainsSnapshot.CarriageSnapshot carriage) {
        ITrainsSnapshot.CarriageSnapshot snap = carriage == null ? ITrainsSnapshot.CarriageSnapshot.EMPTY : carriage;
        this.initial = snap;
        this.role = snap.role();
        this.structure = snap.structure();
        this.counts = snap.counts();
        this.visibleCategories = snap.visibleCategories();
        this.visibleCategoryMask = snap.visibleCategoryMask();
        this.applyMask = snap.defaultApplyMask();
        // Always open on the Carriage Overview page regardless of carriage state.
        this.activeCategory = null;
        this.leftEnd = snap.leftEnd();
        this.rightEnd = snap.rightEnd();
        this.flippedLocally = false;

        ITrainsTemplateModel initialModel = snap.data().sanitized();
        loadFromData(initialModel, false);
        this.appliedSnapshot = toTemplateModel();

        this.appliedExtraFacets = snap.extraFacetValues();
        this.extraFacets = new LinkedHashMap<>();
        restoreExtraFacets();
    }

    /**
     * Loads category drafts from {@code data}. When {@code preserveCurrentSlots} is {@code true},
     * discovered 25G end-face slot counts and bogey slot metadata on this carriage are preserved.
     */
    public void loadFromData(ITrainsTemplateModel data, boolean preserveCurrentSlots) {
        ITrainsTemplateModel clean = data == null ? ITrainsTemplateModel.DEFAULT : data.sanitized();
        this.carriageType = clean.carriageType();
        this.lacqueredBoard = clean.lacqueredBoard();
        this.carriageNo = clean.carriageNo();
        this.trainSpeed = clean.trainSpeed();
        this.modernMarking = clean.modernMarking();
        this.panelText = clean.panelText();
        this.electronicNumber = clean.electronicNumber();
        this.headNumber = clean.headNumber();
        if (preserveCurrentSlots && this.endFace25g != null) {
            this.endFace25g = this.endFace25g.mergeTemplateOntoCurrent(clean.endFace25g());
        } else {
            this.endFace25g = clean.endFace25g();
        }
        this.appearance = clean.appearance();
        if (preserveCurrentSlots && this.bogey != null) {
            this.bogey = this.bogey.mergeTemplateOntoCurrent(clean.bogey());
        } else {
            this.bogey = clean.bogey();
        }
    }

    /** Merges a saved template onto this carriage's current slot structure (no-op if {@code template} is null). */
    public void loadFromTemplate(ITrainsTemplateModel template) {
        if (template == null) return;
        loadFromData(template, true);
    }

    /** Builds an immutable sanitized {@link ITrainsTemplateModel} from the current working drafts. */
    public ITrainsTemplateModel toTemplateModel() {
        return new ITrainsTemplateModel(
                carriageType, lacqueredBoard, carriageNo, trainSpeed,
                modernMarking, panelText, electronicNumber, headNumber,
                endFace25g, appearance, bogey).sanitized();
    }

    /** Alias for {@link #toTemplateModel()} matching original {@code iTrainsDraftState.toData()}. */
    public ITrainsTemplateModel toData() {
        return toTemplateModel();
    }

    /** Returns an immutable sanitized deep snapshot of current Z0 extra facet values. */
    public Map<String, Map<String, String>> extraFacetsSnapshot() {
        if (extraFacets.equals(appliedExtraFacets)) return appliedExtraFacets;
        Map<String, Map<String, String>> snapshot = new LinkedHashMap<>();
        extraFacets.forEach((rawId, values) -> {
            String id = ITrainsPresets.clean(rawId, PanelFacet.MAX_FACET_ID_LEN).trim();
            if (!id.isEmpty()) snapshot.put(id, PanelFacet.FacetScan.sanitizeValues(values));
        });
        return Collections.unmodifiableMap(snapshot);
    }

    public String extraFacetValue(String facetId, String key) {
        if (facetId == null || key == null) return "";
        Map<String, String> values = extraFacets.get(facetId);
        if (values == null) return "";
        String raw = values.get(key);
        return raw == null ? "" : raw;
    }

    public void setExtraFacetValue(String facetId, String key, String value) {
        if (facetId == null || key == null) return;
        String cleanFacet = ITrainsPresets.clean(facetId, PanelFacet.MAX_FACET_ID_LEN).trim();
        String cleanKey = ITrainsPresets.clean(key, PanelFacet.MAX_KEY_LEN).trim();
        if (cleanFacet.isEmpty() || cleanKey.isEmpty()) return;
        String cleanValue = ITrainsPresets.clean(value, ITrainsPresets.MAX_SIGN_TEXT);
        extraFacets.computeIfAbsent(cleanFacet, ignored -> new LinkedHashMap<>()).put(cleanKey, cleanValue);
    }

    public int selectedMask() {
        return applyMask;
    }

    public void setSelectedMask(int mask) {
        this.applyMask = mask & ITrainsCategory.ALL_MASK;
    }

    public int effectiveApplyMask() {
        return applyMask & visibleCategoryMask;
    }

    /** Returns {@code true} if the specified category differs from the last committed baseline. */
    public boolean isCategoryDirty(ITrainsCategory category) {
        if (category == null) return false;
        return switch (category) {
            case CARRIAGE_TYPE -> !Objects.equals(
                    carriageType == null ? CarriageTypeData.DEFAULT : carriageType.sanitized(),
                    appliedSnapshot.carriageType());
            case LACQUERED_BOARD -> !Objects.equals(
                    lacqueredBoard == null ? LacqueredBoardData.DEFAULT : lacqueredBoard.sanitized(),
                    appliedSnapshot.lacqueredBoard());
            case CARRIAGE_NO -> !Objects.equals(
                    carriageNo == null ? CarriageNoData.DEFAULT : carriageNo.sanitized(),
                    appliedSnapshot.carriageNo());
            case TRAIN_SPEED -> !Objects.equals(
                    trainSpeed == null ? TrainSpeedData.DEFAULT : trainSpeed.sanitized(),
                    appliedSnapshot.trainSpeed());
            case MODERN_MARKING -> !Objects.equals(
                    modernMarking == null ? ModernMarkingData.DEFAULT : modernMarking.sanitized(),
                    appliedSnapshot.modernMarking());
            case PANEL_TEXT -> !Objects.equals(
                    panelText == null ? PanelTextData.DEFAULT : panelText.sanitized(),
                    appliedSnapshot.panelText());
            case ELECTRONIC_NUMBER -> !Objects.equals(
                    electronicNumber == null ? ElectronicNumberData.DEFAULT : electronicNumber.sanitized(),
                    appliedSnapshot.electronicNumber());
            case HEAD_NUMBER -> !Objects.equals(
                    headNumber == null ? HeadNumberData.DEFAULT : headNumber.sanitized(),
                    appliedSnapshot.headNumber());
            case ENDFACE_25G -> !Objects.equals(
                    endFace25g == null ? EndFace25gData.DEFAULT : endFace25g.sanitized(),
                    appliedSnapshot.endFace25g());
            case APPEARANCE -> !Objects.equals(
                    appearance == null ? AppearanceData.DEFAULT : appearance.sanitized(),
                    appliedSnapshot.appearance());
            case BOGEY -> !Objects.equals(
                    bogey == null ? BogeyData.DEFAULT : bogey.sanitized(),
                    appliedSnapshot.bogey());
            case EXTRA_FACETS -> !extraFacetsSnapshot().equals(appliedExtraFacets);
        };
    }

    /** Computes the bitmask of all categories whose current draft differs from the applied baseline. */
    public int computeDirtyMask() {
        int mask = 0;
        for (ITrainsCategory category : ITrainsCategory.values()) {
            if (isCategoryDirty(category)) {
                mask |= category.bit();
            }
        }
        return mask;
    }

    public boolean isDirty() {
        return computeDirtyMask() != 0;
    }

    /**
     * Advances the applied baseline strictly for categories whose bit is present in {@code appliedMask},
     * leaving unapplied dirty categories flagged until explicitly applied or reset.
     */
    public void commitApplied(int appliedMask) {
        commitApplied(appliedMask, toTemplateModel(),
                ITrainsCategory.EXTRA_FACETS.inMask(appliedMask) ? extraFacetsSnapshot() : appliedExtraFacets);
    }

    /** Snapshot the exact values sent. A reply must not commit changes made while it was in flight. */
    public final class Submission {
        public final int mask = effectiveApplyMask();
        public final ITrainsTemplateModel data = toTemplateModel();
        public final Map<String, Map<String, String>> facets = extraFacetsSnapshot();

        private Submission() {}

        public void confirm(ITrainsService.ApplyResult result) {
            if (!result.success()) return;
            int accepted = result.isBogeyOffsetFailed() ? mask & ~ITrainsCategory.BOGEY.bit() : mask;
            commitApplied(accepted, data, facets);
        }
    }

    public Submission submission() { return new Submission(); }

    private void commitApplied(int appliedMask, ITrainsTemplateModel current, Map<String, Map<String, String>> facets) {
        this.appliedSnapshot = new ITrainsTemplateModel(
                ITrainsCategory.CARRIAGE_TYPE.inMask(appliedMask) ? current.carriageType() : appliedSnapshot.carriageType(),
                ITrainsCategory.LACQUERED_BOARD.inMask(appliedMask) ? current.lacqueredBoard() : appliedSnapshot.lacqueredBoard(),
                ITrainsCategory.CARRIAGE_NO.inMask(appliedMask) ? current.carriageNo() : appliedSnapshot.carriageNo(),
                ITrainsCategory.TRAIN_SPEED.inMask(appliedMask) ? current.trainSpeed() : appliedSnapshot.trainSpeed(),
                ITrainsCategory.MODERN_MARKING.inMask(appliedMask) ? current.modernMarking() : appliedSnapshot.modernMarking(),
                ITrainsCategory.PANEL_TEXT.inMask(appliedMask) ? current.panelText() : appliedSnapshot.panelText(),
                ITrainsCategory.ELECTRONIC_NUMBER.inMask(appliedMask) ? current.electronicNumber() : appliedSnapshot.electronicNumber(),
                ITrainsCategory.HEAD_NUMBER.inMask(appliedMask) ? current.headNumber() : appliedSnapshot.headNumber(),
                ITrainsCategory.ENDFACE_25G.inMask(appliedMask) ? current.endFace25g() : appliedSnapshot.endFace25g(),
                ITrainsCategory.APPEARANCE.inMask(appliedMask) ? current.appearance() : appliedSnapshot.appearance(),
                ITrainsCategory.BOGEY.inMask(appliedMask) ? current.bogey() : appliedSnapshot.bogey()
        ).sanitized();
        if (ITrainsCategory.EXTRA_FACETS.inMask(appliedMask)) {
            this.appliedExtraFacets = facets;
        }
    }

    /** Replaces the built-in applied baseline snapshot verbatim to original {@code iTrainsDraftState.markApplied}. */
    public void markApplied(ITrainsTemplateModel applied) {
        this.appliedSnapshot = applied == null ? toTemplateModel() : applied.sanitized();
    }

    /** Reverts a single category's working draft back to the last committed baseline. */
    public void resetCategory(ITrainsCategory category) {
        if (category == null) return;
        switch (category) {
            case CARRIAGE_TYPE -> this.carriageType = appliedSnapshot.carriageType();
            case LACQUERED_BOARD -> this.lacqueredBoard = appliedSnapshot.lacqueredBoard();
            case CARRIAGE_NO -> this.carriageNo = appliedSnapshot.carriageNo();
            case TRAIN_SPEED -> this.trainSpeed = appliedSnapshot.trainSpeed();
            case MODERN_MARKING -> this.modernMarking = appliedSnapshot.modernMarking();
            case PANEL_TEXT -> this.panelText = appliedSnapshot.panelText();
            case ELECTRONIC_NUMBER -> this.electronicNumber = appliedSnapshot.electronicNumber();
            case HEAD_NUMBER -> this.headNumber = appliedSnapshot.headNumber();
            case ENDFACE_25G -> this.endFace25g = appliedSnapshot.endFace25g();
            case APPEARANCE -> this.appearance = appliedSnapshot.appearance();
            case BOGEY -> this.bogey = appliedSnapshot.bogey();
            case EXTRA_FACETS -> restoreExtraFacets();
        }
    }

    /** Reverts all categories (built-in and extra facets) back to the last committed baseline. */
    public void resetAll() {
        loadFromData(appliedSnapshot, false);
        restoreExtraFacets();
    }

    public record Identity(String label, ITrainsCategory category) {}

    private static final List<ITrainsCategory> IDENTITY_PRIORITY = List.of(
            ITrainsCategory.HEAD_NUMBER, ITrainsCategory.CARRIAGE_TYPE, ITrainsCategory.MODERN_MARKING,
            ITrainsCategory.ELECTRONIC_NUMBER, ITrainsCategory.CARRIAGE_NO);

    /** The overview must open the editor that supplied its label, even if another sign is blank. */
    public Identity identity() {
        ITrainsCategory first = null;
        for (var category : IDENTITY_PRIORITY) {
            if (counts.countFor(category) == 0) continue;
            if (first == null) first = category;
            String label = switch (category) {
                case HEAD_NUMBER -> headLabel();
                case CARRIAGE_TYPE -> categoryPreviewSummary(category);
                case MODERN_MARKING -> modernMarking.type25zMode()
                        ? formatTypeAndNumber(modernMarking.typeAbbr(), modernMarking.subType(),
                                modernMarking.number(), modernMarking.typeChs())
                        : categoryPreviewSummary(category);
                case ELECTRONIC_NUMBER -> numberLabel(electronicNumber.carriageNumber());
                case CARRIAGE_NO -> numberLabel(carriageNo.message());
                default -> "";
            };
            if (!label.isEmpty()) return new Identity(label, category);
        }
        return new Identity("", first);
    }

    private String headLabel() {
        if (counts.crh2Head() > 0 && !headNumber.crh2Number().isBlank()) return headNumber.crh2Number();
        if (counts.ss7dHead() > 0 && !headNumber.ss7dDigits().isBlank()) return "SS7D-" + headNumber.ss7dDigits();
        return "";
    }

    private static String numberLabel(String value) { return value.isBlank() ? "" : "#" + value; }

    public String summarizeIdentity() { return identity().label(); }

    public ITrainsCategory primaryIdentityCategory() { return identity().category(); }

    /**
     * Returns a pure data preview string for the given category (zero hardcoded localized UI strings).
     * Empty string indicates the UI should fall back to a localized count or placeholder label.
     */
    public String categoryPreviewSummary(ITrainsCategory category) {
        if (category == null) return "";
        return switch (category) {
            case CARRIAGE_TYPE -> formatTypeAndNumber(
                    carriageType.typeAbbr(), carriageType.subType(), carriageType.number(), carriageType.typeChs());
            case LACQUERED_BOARD -> formatLacqueredSummary(lacqueredBoard);
            case CARRIAGE_NO -> carriageNo.message().trim();
            case TRAIN_SPEED -> trainSpeed.content().trim();
            case MODERN_MARKING -> modernMarking.type25zMode()
                    ? firstNonBlank(modernMarking.typeAbbr() + modernMarking.subType(), modernMarking.typeChs())
                    : firstNonBlank(modernMarking.legacyNumber(), modernMarking.legacyChinese());
            case PANEL_TEXT -> panelText.text().trim();
            case ELECTRONIC_NUMBER -> electronicNumber.carriageNumber().trim();
            case HEAD_NUMBER -> counts.headTotal() == 0 ? headNumber.crh2Number().trim() : headLabel().trim();
            case ENDFACE_25G -> firstNonBlank(endFace25g.depot(), endFace25g.capacity());
            case APPEARANCE -> "";
            case BOGEY -> ITrainsPresets.formatFloorHeightMeters(bogey.floorHeight());
            case EXTRA_FACETS -> firstExtraFacetPreview(extraFacets);
        };
    }

    private static String formatLacqueredSummary(LacqueredBoardData lb) {
        String left = lb.leftChs().trim();
        String right = lb.rightChs().trim();
        String route;
        if (!left.isEmpty() && !right.isEmpty()) {
            route = left + " - " + right;
        } else {
            route = firstNonBlank(left, right);
        }
        String trainNo = lb.trainNo().trim();
        if (!route.isEmpty() && !trainNo.isEmpty()) {
            return trainNo + " " + route;
        }
        return !route.isEmpty() ? route : trainNo;
    }

    private static String firstExtraFacetPreview(Map<String, Map<String, String>> facets) {
        for (Map<String, String> entries : facets.values()) {
            if (entries == null) continue;
            for (String v : entries.values()) {
                if (v != null && !v.isBlank()) {
                    return v.trim();
                }
            }
        }
        return "";
    }

    private static String formatTypeAndNumber(String abbr, String sub, String num, String chs) {
        StringBuilder sb = new StringBuilder();
        if (abbr != null && !abbr.isBlank()) sb.append(abbr.trim());
        if (sub != null && !sub.isBlank()) sb.append(sub.trim());
        if (num != null && !num.isBlank()) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(num.trim());
        }
        if (sb.length() == 0 && chs != null && !chs.isBlank()) {
            sb.append(chs.trim());
        }
        return sb.toString();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        return "";
    }

    /** Copy from the immutable baseline into the public editable maps. */
    private void restoreExtraFacets() {
        extraFacets.clear();
        appliedExtraFacets.forEach((id, values) -> extraFacets.put(id, new LinkedHashMap<>(values)));
    }
}
