package willow.train.hexie.core.itrains;

import net.minecraft.network.FriendlyByteBuf;

/** Per-category discovery counts and physical dimensions for one scanned carriage. */
public record iTrainsSummary(
        boolean contraption,
        boolean usedSuperGlue,
        int scannedBlocks,
        int lengthBlocks,
        int widthBlocks,
        int heightBlocks,
        int carriageTypeCount,
        int lacqueredBoardCount,
        int carriageNoCount,
        int trainSpeedCount,
        int modernMarkingCount,
        int panelTextSlotCount,
        int electronicNumberCount,
        int crh2HeadCount,
        int ss7dHeadCount,
        int endFace25gCount,
        int mid25zCount,
        int window25zCount,
        int ss7dCarportCount,
        int bogeyCount) {

    public static final iTrainsSummary EMPTY = new iTrainsSummary(
            false, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    public iTrainsSummary(
            boolean contraption,
            boolean usedSuperGlue,
            int scannedBlocks,
            int carriageTypeCount,
            int lacqueredBoardCount,
            int carriageNoCount,
            int trainSpeedCount,
            int modernMarkingCount,
            int panelTextSlotCount,
            int electronicNumberCount,
            int crh2HeadCount,
            int ss7dHeadCount,
            int endFace25gCount,
            int mid25zCount,
            int window25zCount,
            int ss7dCarportCount,
            int bogeyCount) {
        this(contraption, usedSuperGlue, scannedBlocks, 0, 0, 0,
                carriageTypeCount, lacqueredBoardCount, carriageNoCount, trainSpeedCount,
                modernMarkingCount, panelTextSlotCount, electronicNumberCount,
                crh2HeadCount, ss7dHeadCount, endFace25gCount,
                mid25zCount, window25zCount, ss7dCarportCount, bogeyCount);
    }

    public int headTotal() {
        return crh2HeadCount + ss7dHeadCount;
    }

    public int appearanceTotal() {
        return mid25zCount + window25zCount + ss7dCarportCount;
    }

    public int totalEditableTargets() {
        return carriageTypeCount + lacqueredBoardCount + carriageNoCount + trainSpeedCount
                + modernMarkingCount + panelTextSlotCount + electronicNumberCount
                + headTotal() + endFace25gCount + appearanceTotal() + bogeyCount;
    }

    public double computedConversionLength() {
        return lengthBlocks <= 0 ? 0.0 : lengthBlocks / iTrainsPresets.CONVERSION_LENGTH_UNIT_METERS;
    }

    public int countFor(iTrainsCategory category) {
        return switch (category) {
            case CARRIAGE_TYPE -> carriageTypeCount;
            case LACQUERED_BOARD -> lacqueredBoardCount;
            case CARRIAGE_NO -> carriageNoCount;
            case TRAIN_SPEED -> trainSpeedCount;
            case MODERN_MARKING -> modernMarkingCount;
            case PANEL_TEXT -> panelTextSlotCount;
            case ELECTRONIC_NUMBER -> electronicNumberCount;
            case HEAD_NUMBER -> headTotal();
            case ENDFACE_25G -> endFace25gCount;
            case APPEARANCE -> appearanceTotal();
            case BOGEY -> bogeyCount;
        };
    }

    public int defaultApplyMask() {
        int mask = 0;
        for (iTrainsCategory category : iTrainsCategory.values()) {
            if (category == iTrainsCategory.APPEARANCE
                    || category == iTrainsCategory.BOGEY) continue;
            if (countFor(category) > 0) {
                mask |= category.bit();
            }
        }
        if (mask == 0 && bogeyCount > 0) {
            mask |= iTrainsCategory.BOGEY.bit();
        }
        return mask;
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeBoolean(contraption);
        buf.writeBoolean(usedSuperGlue);
        buf.writeVarInt(scannedBlocks);
        buf.writeVarInt(lengthBlocks);
        buf.writeVarInt(widthBlocks);
        buf.writeVarInt(heightBlocks);
        buf.writeVarInt(carriageTypeCount);
        buf.writeVarInt(lacqueredBoardCount);
        buf.writeVarInt(carriageNoCount);
        buf.writeVarInt(trainSpeedCount);
        buf.writeVarInt(modernMarkingCount);
        buf.writeVarInt(panelTextSlotCount);
        buf.writeVarInt(electronicNumberCount);
        buf.writeVarInt(crh2HeadCount);
        buf.writeVarInt(ss7dHeadCount);
        buf.writeVarInt(endFace25gCount);
        buf.writeVarInt(mid25zCount);
        buf.writeVarInt(window25zCount);
        buf.writeVarInt(ss7dCarportCount);
        buf.writeVarInt(bogeyCount);
    }

    public static iTrainsSummary readBuf(FriendlyByteBuf buf) {
        return new iTrainsSummary(
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt());
    }
}
