package willow.train.hexie.ui.screens.itrains;

import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsCouplerEnd;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsSummary;
import willow.train.hexie.core.itrains.data.AppearanceData;
import willow.train.hexie.core.itrains.data.BogeyData;
import willow.train.hexie.core.itrains.data.CarriageNoData;
import willow.train.hexie.core.itrains.data.CarriageTypeData;
import willow.train.hexie.core.itrains.data.ElectronicNumberData;
import willow.train.hexie.core.itrains.data.EndFace25gData;
import willow.train.hexie.core.itrains.data.HeadNumberData;
import willow.train.hexie.core.itrains.data.LacqueredBoardData;
import willow.train.hexie.core.itrains.data.ModernMarkingData;
import willow.train.hexie.core.itrains.data.PanelTextData;
import willow.train.hexie.core.itrains.data.TrainSpeedData;

/**
 * Per-carriage mutable UI draft state inside an open iTrainsScreen session.
 * Keeps edit drafts, scroll offsets, sub-tabs, and random-number preferences isolated per carriage.
 */
public final class iTrainsDraftState {
    public final iTrainsCarriage.Role role;
    public final iTrainsSummary summary;
    public final int carrierEntityId;
    public final List<iTrainsCategory> visibleCategories;
    public final int visibleCategoryMask;

    public int applyMask;
    /** Null represents the always-available Carriage Overview ("总体状态") page. */
    public @Nullable iTrainsCategory activeCategory;
    public int sidebarScroll;
    public int bogeyScroll;
    public int overviewScroll;

    // Per-carriage UI sub-state (isolated across carriage switches)
    public int endFaceSubTab;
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

    public iTrainsData appliedSnapshot;
    public iTrainsCouplerEnd leftEnd;
    public iTrainsCouplerEnd rightEnd;
    public boolean flippedLocally;

    public iTrainsDraftState(iTrainsCarriage carriage) {
        this.role = carriage.role();
        this.summary = carriage.summary();
        this.carrierEntityId = carriage.carrierEntityId();
        this.visibleCategories = computeVisibleCategories(this.summary);
        int mask = 0;
        for (iTrainsCategory cat : this.visibleCategories) {
            mask |= cat.bit();
        }
        this.visibleCategoryMask = mask;
        this.applyMask = this.summary.defaultApplyMask() & this.visibleCategoryMask;
        // Always open on the Carriage Overview ("总体状态") page regardless of carriage state.
        this.activeCategory = null;
        this.leftEnd = carriage.leftEnd();
        this.rightEnd = carriage.rightEnd();

        iTrainsData initial = carriage.initialData().sanitized();
        loadFromData(initial, false);
        this.appliedSnapshot = initial;
    }

    public void loadFromData(iTrainsData data, boolean preserveCurrentSlots) {
        iTrainsData clean = data == null ? iTrainsData.DEFAULT : data.sanitized();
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

    public iTrainsData toData() {
        return new iTrainsData(
                carriageType, lacqueredBoard, carriageNo, trainSpeed,
                modernMarking, panelText, electronicNumber, headNumber,
                endFace25g, appearance, bogey).sanitized();
    }

    public boolean isDirty() {
        return !toData().equals(appliedSnapshot);
    }

    public void markApplied(iTrainsData applied) {
        this.appliedSnapshot = applied;
    }

    /** Short identity string used in consist tooltips and overview headers. */
    public String summarizeIdentity() {
        if (summary.crh2HeadCount() > 0 && !headNumber.crh2Number().isBlank()) {
            return headNumber.crh2Number();
        }
        if (summary.ss7dHeadCount() > 0 && !headNumber.ss7dDigits().isBlank()) {
            return "SS7D-" + headNumber.ss7dDigits();
        }
        if (summary.carriageTypeCount() > 0) {
            String full = formatTypeAndNumber(carriageType.typeAbbr(), carriageType.subType(), carriageType.number(), carriageType.typeChs());
            if (!full.isEmpty()) return full;
        }
        if (summary.modernMarkingCount() > 0) {
            String full = modernMarking.type25zMode()
                    ? formatTypeAndNumber(modernMarking.typeAbbr(), modernMarking.subType(), modernMarking.number(), modernMarking.typeChs())
                    : (!modernMarking.legacyNumber().isBlank() ? modernMarking.legacyNumber() : modernMarking.legacyChinese());
            if (!full.isEmpty()) return full;
        }
        if (summary.electronicNumberCount() > 0 && !electronicNumber.carriageNumber().isBlank()) {
            return "#" + electronicNumber.carriageNumber();
        }
        if (summary.carriageNoCount() > 0 && !carriageNo.message().isBlank()) {
            return "#" + carriageNo.message();
        }
        return "";
    }

    /** Returns the most relevant editable category representing this carriage's identity, or null if none. */
    public @Nullable iTrainsCategory primaryIdentityCategory() {
        if (summary.crh2HeadCount() > 0 || summary.ss7dHeadCount() > 0) return iTrainsCategory.HEAD_NUMBER;
        if (summary.carriageTypeCount() > 0) return iTrainsCategory.CARRIAGE_TYPE;
        if (summary.modernMarkingCount() > 0) return iTrainsCategory.MODERN_MARKING;
        if (summary.electronicNumberCount() > 0) return iTrainsCategory.ELECTRONIC_NUMBER;
        if (summary.carriageNoCount() > 0) return iTrainsCategory.CARRIAGE_NO;
        return null;
    }

    private static String formatTypeAndNumber(String abbr, String sub, String num, String chs) {
        StringBuilder sb = new StringBuilder();
        if (!abbr.isBlank()) sb.append(abbr.trim());
        if (!sub.isBlank()) sb.append(sub.trim());
        if (!num.isBlank()) {
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(num.trim());
        }
        if (sb.isEmpty() && !chs.isBlank()) {
            sb.append(chs.trim());
        }
        return sb.toString();
    }

    private static List<iTrainsCategory> computeVisibleCategories(iTrainsSummary summary) {
        List<iTrainsCategory> list = new ArrayList<>();
        for (iTrainsCategory cat : iTrainsCategory.values()) {
            if (summary.countFor(cat) > 0) {
                list.add(cat);
            }
        }
        return List.copyOf(list);
    }
}
