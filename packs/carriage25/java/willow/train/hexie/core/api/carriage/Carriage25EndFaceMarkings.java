package willow.train.hexie.core.api.carriage;

import java.util.Arrays;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Editable 25G DC600V end-face markings: left carriage basic parameters, right A1-A5 overhaul record,
 * end number, and custom RGB tint for the railway emblem. Any blank customizable field renders as "xxx".
 */
public record Carriage25EndFaceMarkings(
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
    public static final String NBT_KEY = "EndFaceMarkings";
    public static final int DEFAULT_RED = 0xB82820;
    public static final int REPAIR_ROWS = 5;
    public static final int MAX_FIELD_LENGTH = 24;
    public static final String EMPTY_PLACEHOLDER = "xxx";

    public static final Carriage25EndFaceMarkings DEFAULT = new Carriage25EndFaceMarkings(
            "", "", "", "", "", "", "",
            List.of("", "", "", "", ""),
            List.of("", "", "", "", ""),
            DEFAULT_RED
    );

    public Carriage25EndFaceMarkings {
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
        if (raw == null) return "";
        String cleaned = raw.trim();
        return cleaned.length() > MAX_FIELD_LENGTH ? cleaned.substring(0, MAX_FIELD_LENGTH) : cleaned;
    }

    private static List<String> normalizeRows(List<String> rows) {
        String[] out = new String[REPAIR_ROWS];
        Arrays.fill(out, "");
        if (rows != null) {
            for (int i = 0; i < Math.min(REPAIR_ROWS, rows.size()); i++) {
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

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Depot", depot);
        tag.putString("Capacity", capacity);
        tag.putString("TareWeight", tareWeight);
        tag.putString("LoadWeight", loadWeight);
        tag.putString("TotalLength", totalLength);
        tag.putString("ConversionLength", conversionLength);
        tag.putString("EndNumber", endNumber);
        ListTag dates = new ListTag();
        for (String d : repairDates) dates.add(StringTag.valueOf(d));
        tag.put("RepairDates", dates);
        ListTag units = new ListTag();
        for (String u : repairUnits) units.add(StringTag.valueOf(u));
        tag.put("RepairUnits", units);
        tag.putInt("EmblemColor", emblemColor);
        return tag;
    }

    public static Carriage25EndFaceMarkings fromTag(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        String[] dates = new String[REPAIR_ROWS];
        String[] units = new String[REPAIR_ROWS];
        Arrays.fill(dates, "");
        Arrays.fill(units, "");
        ListTag dateList = tag.getList("RepairDates", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(REPAIR_ROWS, dateList.size()); i++) dates[i] = dateList.getString(i);
        ListTag unitList = tag.getList("RepairUnits", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(REPAIR_ROWS, unitList.size()); i++) units[i] = unitList.getString(i);
        int color = tag.contains("EmblemColor", Tag.TAG_INT) ? tag.getInt("EmblemColor") : DEFAULT_RED;
        return new Carriage25EndFaceMarkings(
                tag.getString("Depot"),
                tag.getString("Capacity"),
                tag.getString("TareWeight"),
                tag.getString("LoadWeight"),
                tag.getString("TotalLength"),
                tag.getString("ConversionLength"),
                tag.getString("EndNumber"),
                List.of(dates),
                List.of(units),
                color
        );
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(depot, MAX_FIELD_LENGTH);
        buf.writeUtf(capacity, MAX_FIELD_LENGTH);
        buf.writeUtf(tareWeight, MAX_FIELD_LENGTH);
        buf.writeUtf(loadWeight, MAX_FIELD_LENGTH);
        buf.writeUtf(totalLength, MAX_FIELD_LENGTH);
        buf.writeUtf(conversionLength, MAX_FIELD_LENGTH);
        buf.writeUtf(endNumber, MAX_FIELD_LENGTH);
        for (int i = 0; i < REPAIR_ROWS; i++) buf.writeUtf(repairDates.get(i), MAX_FIELD_LENGTH);
        for (int i = 0; i < REPAIR_ROWS; i++) buf.writeUtf(repairUnits.get(i), MAX_FIELD_LENGTH);
        buf.writeInt(emblemColor);
    }

    public static Carriage25EndFaceMarkings readBuf(FriendlyByteBuf buf) {
        String depot = buf.readUtf(MAX_FIELD_LENGTH);
        String capacity = buf.readUtf(MAX_FIELD_LENGTH);
        String tare = buf.readUtf(MAX_FIELD_LENGTH);
        String load = buf.readUtf(MAX_FIELD_LENGTH);
        String totalLen = buf.readUtf(MAX_FIELD_LENGTH);
        String convLen = buf.readUtf(MAX_FIELD_LENGTH);
        String endNum = buf.readUtf(MAX_FIELD_LENGTH);
        String[] dates = new String[REPAIR_ROWS];
        String[] units = new String[REPAIR_ROWS];
        for (int i = 0; i < REPAIR_ROWS; i++) dates[i] = buf.readUtf(MAX_FIELD_LENGTH);
        for (int i = 0; i < REPAIR_ROWS; i++) units[i] = buf.readUtf(MAX_FIELD_LENGTH);
        int color = buf.readInt();
        return new Carriage25EndFaceMarkings(
                depot, capacity, tare, load, totalLen, convLen, endNum,
                List.of(dates), List.of(units), color
        );
    }
}
