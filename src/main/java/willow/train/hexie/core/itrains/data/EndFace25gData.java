package willow.train.hexie.core.itrains.data;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/**
 * 25G DC600V end-face markings managed across all 25G end faces on a carriage:
 * shared left basic parameters, A1-A5 repair record, custom railway emblem RGB color,
 * and per-end-face end numbers (位端号) so 1位端 and 2位端 can be edited independently.
 */
public record EndFace25gData(
        String depot,
        String capacity,
        String tareWeight,
        String loadWeight,
        String totalLength,
        String conversionLength,
        List<String> repairDates,
        List<String> repairUnits,
        int emblemColor,
        List<String> endNumbers) {

    public static final int DEFAULT_RED = 0xB82820;
    public static final int REPAIR_ROWS = 5;
    public static final int MAX_FIELD_LEN = 24;
    public static final int MAX_END_FACES = 8;

    public static final EndFace25gData DEFAULT = new EndFace25gData(
            "", "", "", "", "", "",
            List.of("", "", "", "", ""),
            List.of("", "", "", "", ""),
            DEFAULT_RED,
            List.of());

    public EndFace25gData {
        depot = cleanField(depot);
        capacity = cleanField(capacity);
        tareWeight = cleanField(tareWeight);
        loadWeight = cleanField(loadWeight);
        totalLength = cleanField(totalLength);
        conversionLength = cleanField(conversionLength);
        repairDates = normalizeRepairRows(repairDates);
        repairUnits = normalizeRepairRows(repairUnits);
        emblemColor = emblemColor & 0xFFFFFF;
        endNumbers = normalizeEndNumbers(endNumbers);
    }

    private static String cleanField(String raw) {
        if (raw == null) return "";
        String cleaned = iTrainsPresets.clean(raw, MAX_FIELD_LEN).trim();
        return cleaned.length() > MAX_FIELD_LEN ? cleaned.substring(0, MAX_FIELD_LEN) : cleaned;
    }

    private static List<String> normalizeRepairRows(List<String> rows) {
        String[] out = new String[REPAIR_ROWS];
        Arrays.fill(out, "");
        if (rows != null) {
            for (int i = 0; i < Math.min(REPAIR_ROWS, rows.size()); i++) {
                out[i] = cleanField(rows.get(i));
            }
        }
        return List.of(out);
    }

    private static List<String> normalizeEndNumbers(List<String> nums) {
        if (nums == null || nums.isEmpty()) return List.of();
        int cap = Math.min(MAX_END_FACES, nums.size());
        List<String> copy = new ArrayList<>(cap);
        for (int i = 0; i < cap; i++) {
            copy.add(cleanField(nums.get(i)));
        }
        return List.copyOf(copy);
    }

    public EndFace25gData sanitized() {
        return new EndFace25gData(
                depot, capacity, tareWeight, loadWeight, totalLength, conversionLength,
                repairDates, repairUnits, emblemColor, endNumbers);
    }

    public String endNumberFor(int index) {
        return index >= 0 && index < endNumbers.size() ? endNumbers.get(index) : "";
    }

    /** Merges a saved template onto the current carriage's discovered end-face count. */
    public EndFace25gData mergeTemplateOntoCurrent(EndFace25gData template) {
        if (template == null) return this;
        List<String> mergedEnds;
        if (this.endNumbers.isEmpty()) {
            mergedEnds = template.endNumbers;
        } else {
            List<String> next = new ArrayList<>(this.endNumbers.size());
            for (int i = 0; i < this.endNumbers.size(); i++) {
                next.add(i < template.endNumbers.size() ? template.endNumbers.get(i) : this.endNumbers.get(i));
            }
            mergedEnds = next;
        }
        return new EndFace25gData(
                template.depot, template.capacity, template.tareWeight, template.loadWeight,
                template.totalLength, template.conversionLength,
                template.repairDates, template.repairUnits, template.emblemColor, mergedEnds);
    }

    /** Builds the exact EndFaceMarkings NBT payload consumed by Carriage25EndFaceMarkings.fromTag. */
    public CompoundTag toMarkingsTag(int endIndex) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Depot", depot);
        tag.putString("Capacity", capacity);
        tag.putString("TareWeight", tareWeight);
        tag.putString("LoadWeight", loadWeight);
        tag.putString("TotalLength", totalLength);
        tag.putString("ConversionLength", conversionLength);
        tag.putString("EndNumber", endNumberFor(endIndex));
        ListTag dates = new ListTag();
        for (String d : repairDates) dates.add(StringTag.valueOf(d));
        tag.put("RepairDates", dates);
        ListTag units = new ListTag();
        for (String u : repairUnits) units.add(StringTag.valueOf(u));
        tag.put("RepairUnits", units);
        tag.putInt("EmblemColor", emblemColor);
        return tag;
    }

    /** Reconstructs EndFace25gData from the ordered per-endface EndFaceMarkings NBT tags on a carriage. */
    public static EndFace25gData fromMarkingsTags(List<CompoundTag> tags) {
        if (tags == null || tags.isEmpty()) return DEFAULT;
        CompoundTag primary = null;
        List<String> ends = new ArrayList<>(Math.min(MAX_END_FACES, tags.size()));
        for (int i = 0; i < Math.min(MAX_END_FACES, tags.size()); i++) {
            CompoundTag t = tags.get(i);
            if (primary == null && t != null && !t.isEmpty()) {
                primary = t;
            }
            ends.add(t != null ? t.getString("EndNumber") : "");
        }
        if (primary == null) {
            return new EndFace25gData(
                    "", "", "", "", "", "",
                    List.of("", "", "", "", ""),
                    List.of("", "", "", "", ""),
                    DEFAULT_RED, ends);
        }
        String[] dates = new String[REPAIR_ROWS];
        String[] units = new String[REPAIR_ROWS];
        Arrays.fill(dates, "");
        Arrays.fill(units, "");
        ListTag dateList = primary.getList("RepairDates", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(REPAIR_ROWS, dateList.size()); i++) dates[i] = dateList.getString(i);
        ListTag unitList = primary.getList("RepairUnits", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(REPAIR_ROWS, unitList.size()); i++) units[i] = unitList.getString(i);
        int color = primary.contains("EmblemColor", Tag.TAG_ANY_NUMERIC)
                ? primary.getInt("EmblemColor") : DEFAULT_RED;
        return new EndFace25gData(
                primary.getString("Depot"),
                primary.getString("Capacity"),
                primary.getString("TareWeight"),
                primary.getString("LoadWeight"),
                primary.getString("TotalLength"),
                primary.getString("ConversionLength"),
                List.of(dates),
                List.of(units),
                color,
                ends);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Depot", depot);
        tag.putString("Capacity", capacity);
        tag.putString("TareWeight", tareWeight);
        tag.putString("LoadWeight", loadWeight);
        tag.putString("TotalLength", totalLength);
        tag.putString("ConversionLength", conversionLength);
        ListTag dates = new ListTag();
        for (String d : repairDates) dates.add(StringTag.valueOf(d));
        tag.put("RepairDates", dates);
        ListTag units = new ListTag();
        for (String u : repairUnits) units.add(StringTag.valueOf(u));
        tag.put("RepairUnits", units);
        tag.putInt("EmblemColor", emblemColor);
        ListTag ends = new ListTag();
        for (String e : endNumbers) ends.add(StringTag.valueOf(e));
        tag.put("EndNumbers", ends);
        return tag;
    }

    public static EndFace25gData readNbt(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        String[] dates = new String[REPAIR_ROWS];
        String[] units = new String[REPAIR_ROWS];
        Arrays.fill(dates, "");
        Arrays.fill(units, "");
        ListTag dateList = tag.getList("RepairDates", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(REPAIR_ROWS, dateList.size()); i++) dates[i] = dateList.getString(i);
        ListTag unitList = tag.getList("RepairUnits", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(REPAIR_ROWS, unitList.size()); i++) units[i] = unitList.getString(i);
        int color = tag.contains("EmblemColor", Tag.TAG_ANY_NUMERIC)
                ? tag.getInt("EmblemColor") : DEFAULT_RED;
        List<String> ends = new ArrayList<>();
        ListTag endList = tag.getList("EndNumbers", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(MAX_END_FACES, endList.size()); i++) ends.add(endList.getString(i));
        return new EndFace25gData(
                tag.getString("Depot"),
                tag.getString("Capacity"),
                tag.getString("TareWeight"),
                tag.getString("LoadWeight"),
                tag.getString("TotalLength"),
                tag.getString("ConversionLength"),
                List.of(dates),
                List.of(units),
                color,
                ends);
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(depot, MAX_FIELD_LEN);
        buf.writeUtf(capacity, MAX_FIELD_LEN);
        buf.writeUtf(tareWeight, MAX_FIELD_LEN);
        buf.writeUtf(loadWeight, MAX_FIELD_LEN);
        buf.writeUtf(totalLength, MAX_FIELD_LEN);
        buf.writeUtf(conversionLength, MAX_FIELD_LEN);
        for (int i = 0; i < REPAIR_ROWS; i++) buf.writeUtf(repairDates.get(i), MAX_FIELD_LEN);
        for (int i = 0; i < REPAIR_ROWS; i++) buf.writeUtf(repairUnits.get(i), MAX_FIELD_LEN);
        buf.writeInt(emblemColor);
        buf.writeVarInt(endNumbers.size());
        for (String e : endNumbers) buf.writeUtf(e, MAX_FIELD_LEN);
    }

    public static EndFace25gData readBuf(FriendlyByteBuf buf) {
        String depot = buf.readUtf(MAX_FIELD_LEN);
        String capacity = buf.readUtf(MAX_FIELD_LEN);
        String tare = buf.readUtf(MAX_FIELD_LEN);
        String load = buf.readUtf(MAX_FIELD_LEN);
        String totalLen = buf.readUtf(MAX_FIELD_LEN);
        String convLen = buf.readUtf(MAX_FIELD_LEN);
        String[] dates = new String[REPAIR_ROWS];
        String[] units = new String[REPAIR_ROWS];
        for (int i = 0; i < REPAIR_ROWS; i++) dates[i] = buf.readUtf(MAX_FIELD_LEN);
        for (int i = 0; i < REPAIR_ROWS; i++) units[i] = buf.readUtf(MAX_FIELD_LEN);
        int color = buf.readInt();
        int endCount = Math.max(0, Math.min(MAX_END_FACES, buf.readVarInt()));
        List<String> ends = new ArrayList<>(endCount);
        for (int i = 0; i < endCount; i++) ends.add(buf.readUtf(MAX_FIELD_LEN));
        return new EndFace25gData(
                depot, capacity, tare, load, totalLen, convLen,
                List.of(dates), List.of(units), color, ends);
    }
}
