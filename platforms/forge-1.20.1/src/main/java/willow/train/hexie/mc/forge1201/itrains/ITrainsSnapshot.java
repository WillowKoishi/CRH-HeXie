package willow.train.hexie.mc.forge1201.itrains;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Complete scan snapshot &amp; batch edit draft for Z0 {@code iTrains} across Z8 Signage targets
 * plus extensible `:core` {@code ITrainsService} {@code PanelFacet} payloads for Step 4/5 bogey/head/appearance packs.
 */
public record ITrainsSnapshot(
        BlockPos originPos,
        int scannedBlocks,
        int lengthBlocks,
        int widthBlocks,
        int heightBlocks,
        int carriageTypeCount,
        int lacqueredBoardCount,
        int carriageNoCount,
        int trainSpeedCount,
        int modernMarkingCount,
        int panelTextCount,
        int electronicNumberCount,
        // Editable Signage fields
        String[] carriageTypeFields, // 5
        int carriageTypeColor,
        String[] lacqueredFields,    // 6
        int lacqueredBgColor,
        int lacqueredFgColor,
        int lacqueredBeltFgColor,
        String carriageNoText,
        int carriageNoColor,
        String trainSpeedText,
        int trainSpeedColor,
        boolean markingSeries25,
        String[] markingSeries25Fields, // 5
        String[] markingEmuFields,      // 3
        int markingColor,
        boolean markingDescLeft,
        String panelText,
        float panelTextSize,
        String electronicCarriageNumber,
        Map<String, byte[]> extraFacetPayloads
) {
    public static final int MASK_CARRIAGE_TYPE = 1 << 0;
    public static final int MASK_LACQUERED_BOARD = 1 << 1;
    public static final int MASK_CARRIAGE_NO = 1 << 2;
    public static final int MASK_TRAIN_SPEED = 1 << 3;
    public static final int MASK_MODERN_MARKING = 1 << 4;
    public static final int MASK_PANEL_TEXT = 1 << 5;
    public static final int MASK_ELECTRONIC_NUMBER = 1 << 6;

    public double conversionLength() {
        return lengthBlocks <= 0 ? 0.0 : lengthBlocks / 11.0;
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeBlockPos(originPos);
        buf.writeVarInt(scannedBlocks);
        buf.writeVarInt(lengthBlocks);
        buf.writeVarInt(widthBlocks);
        buf.writeVarInt(heightBlocks);
        buf.writeVarInt(carriageTypeCount);
        buf.writeVarInt(lacqueredBoardCount);
        buf.writeVarInt(carriageNoCount);
        buf.writeVarInt(trainSpeedCount);
        buf.writeVarInt(modernMarkingCount);
        buf.writeVarInt(panelTextCount);
        buf.writeVarInt(electronicNumberCount);
        writeFixedStrings(buf, carriageTypeFields, 5);
        buf.writeInt(carriageTypeColor);
        writeFixedStrings(buf, lacqueredFields, 6);
        buf.writeInt(lacqueredBgColor);
        buf.writeInt(lacqueredFgColor);
        buf.writeInt(lacqueredBeltFgColor);
        buf.writeUtf(safe(carriageNoText), 64);
        buf.writeInt(carriageNoColor);
        buf.writeUtf(safe(trainSpeedText), 32);
        buf.writeInt(trainSpeedColor);
        buf.writeBoolean(markingSeries25);
        writeFixedStrings(buf, markingSeries25Fields, 5);
        writeFixedStrings(buf, markingEmuFields, 3);
        buf.writeInt(markingColor);
        buf.writeBoolean(markingDescLeft);
        buf.writeUtf(safe(panelText), 64);
        buf.writeFloat(panelTextSize);
        buf.writeUtf(safe(electronicCarriageNumber), 16);
        buf.writeVarInt(extraFacetPayloads.size());
        for (var e : extraFacetPayloads.entrySet()) {
            buf.writeUtf(e.getKey(), 64);
            buf.writeByteArray(e.getValue());
        }
    }

    public static ITrainsSnapshot readBuf(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        int scanned = buf.readVarInt(), len = buf.readVarInt(), wid = buf.readVarInt(), hei = buf.readVarInt();
        int ctC = buf.readVarInt(), lbC = buf.readVarInt(), cnC = buf.readVarInt(), tsC = buf.readVarInt();
        int mmC = buf.readVarInt(), ptC = buf.readVarInt(), enC = buf.readVarInt();
        String[] ct = readFixedStrings(buf, 5);
        int ctCol = buf.readInt();
        String[] lb = readFixedStrings(buf, 6);
        int lbBg = buf.readInt(), lbFg = buf.readInt(), lbBelt = buf.readInt();
        String cn = buf.readUtf(64);
        int cnCol = buf.readInt();
        String ts = buf.readUtf(32);
        int tsCol = buf.readInt();
        boolean s25 = buf.readBoolean();
        String[] mm25 = readFixedStrings(buf, 5);
        String[] mmEmu = readFixedStrings(buf, 3);
        int mmCol = buf.readInt();
        boolean mmLeft = buf.readBoolean();
        String pt = buf.readUtf(64);
        float ptSize = buf.readFloat();
        String en = buf.readUtf(16);
        int extraCount = Math.max(0, Math.min(32, buf.readVarInt()));
        Map<String, byte[]> extras = new LinkedHashMap<>();
        for (int i = 0; i < extraCount; i++) {
            extras.put(buf.readUtf(64), buf.readByteArray(65536));
        }
        return new ITrainsSnapshot(pos, scanned, len, wid, hei, ctC, lbC, cnC, tsC, mmC, ptC, enC,
                ct, ctCol, lb, lbBg, lbFg, lbBelt, cn, cnCol, ts, tsCol, s25, mm25, mmEmu, mmCol, mmLeft,
                pt, ptSize, en, extras);
    }

    private static void writeFixedStrings(FriendlyByteBuf buf, String[] arr, int count) {
        for (int i = 0; i < count; i++) {
            buf.writeUtf(arr != null && i < arr.length && arr[i] != null ? arr[i] : "", 64);
        }
    }

    private static String[] readFixedStrings(FriendlyByteBuf buf, int count) {
        String[] out = new String[count];
        for (int i = 0; i < count; i++) out[i] = buf.readUtf(64);
        return out;
    }

    private static String safe(String s) { return s == null ? "" : s; }
}
