package willow.train.hexie.core.itrains;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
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
 * Pure L0 snapshot of all carriage lettering, color, electronic number, head plate,
 * appearance, end-face, and bogey settings managed by iTrains.
 */
public record iTrainsData(
        CarriageTypeData carriageType,
        LacqueredBoardData lacqueredBoard,
        CarriageNoData carriageNo,
        TrainSpeedData trainSpeed,
        ModernMarkingData modernMarking,
        PanelTextData panelText,
        ElectronicNumberData electronicNumber,
        HeadNumberData headNumber,
        EndFace25gData endFace25g,
        AppearanceData appearance,
        BogeyData bogey) {

    public static final String ITEM_TEMPLATE_KEY = iTrainsTemplateStorage.ITEM_TEMPLATE_KEY;
    public static final String LEGACY_ITEM_TEMPLATE_KEY = iTrainsTemplateStorage.LEGACY_ITEM_TEMPLATE_KEY;

    public static final iTrainsData DEFAULT = new iTrainsData(
            CarriageTypeData.DEFAULT,
            LacqueredBoardData.DEFAULT,
            CarriageNoData.DEFAULT,
            TrainSpeedData.DEFAULT,
            ModernMarkingData.DEFAULT,
            PanelTextData.DEFAULT,
            ElectronicNumberData.DEFAULT,
            HeadNumberData.DEFAULT,
            EndFace25gData.DEFAULT,
            AppearanceData.DEFAULT,
            BogeyData.DEFAULT);

    public iTrainsData {
        carriageType = carriageType == null ? CarriageTypeData.DEFAULT : carriageType.sanitized();
        lacqueredBoard = lacqueredBoard == null ? LacqueredBoardData.DEFAULT : lacqueredBoard.sanitized();
        carriageNo = carriageNo == null ? CarriageNoData.DEFAULT : carriageNo.sanitized();
        trainSpeed = trainSpeed == null ? TrainSpeedData.DEFAULT : trainSpeed.sanitized();
        modernMarking = modernMarking == null ? ModernMarkingData.DEFAULT : modernMarking.sanitized();
        panelText = panelText == null ? PanelTextData.DEFAULT : panelText.sanitized();
        electronicNumber = electronicNumber == null ? ElectronicNumberData.DEFAULT : electronicNumber.sanitized();
        headNumber = headNumber == null ? HeadNumberData.DEFAULT : headNumber.sanitized();
        endFace25g = endFace25g == null ? EndFace25gData.DEFAULT : endFace25g.sanitized();
        appearance = appearance == null ? AppearanceData.DEFAULT : appearance.sanitized();
        bogey = bogey == null ? BogeyData.DEFAULT : bogey.sanitized();
    }

    public iTrainsData sanitized() {
        return new iTrainsData(
                carriageType.sanitized(),
                lacqueredBoard.sanitized(),
                carriageNo.sanitized(),
                trainSpeed.sanitized(),
                modernMarking.sanitized(),
                panelText.sanitized(),
                electronicNumber.sanitized(),
                headNumber.sanitized(),
                endFace25g.sanitized(),
                appearance.sanitized(),
                bogey.sanitized());
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.put("CarriageType", carriageType.writeNbt());
        tag.put("LacqueredBoard", lacqueredBoard.writeNbt());
        tag.put("CarriageNo", carriageNo.writeNbt());
        tag.put("TrainSpeed", trainSpeed.writeNbt());
        tag.put("ModernMarking", modernMarking.writeNbt());
        tag.put("PanelText", panelText.writeNbt());
        tag.put("ElectronicNumber", electronicNumber.writeNbt());
        tag.put("HeadNumber", headNumber.writeNbt());
        tag.put("EndFace25g", endFace25g.writeNbt());
        tag.put("Appearance", appearance.writeNbt());
        tag.put("Bogey", bogey.writeNbt());
        return tag;
    }

    public static iTrainsData readNbt(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        return new iTrainsData(
                tag.contains("CarriageType", Tag.TAG_COMPOUND) ? CarriageTypeData.readNbt(tag.getCompound("CarriageType")) : CarriageTypeData.DEFAULT,
                tag.contains("LacqueredBoard", Tag.TAG_COMPOUND) ? LacqueredBoardData.readNbt(tag.getCompound("LacqueredBoard")) : LacqueredBoardData.DEFAULT,
                tag.contains("CarriageNo", Tag.TAG_COMPOUND) ? CarriageNoData.readNbt(tag.getCompound("CarriageNo")) : CarriageNoData.DEFAULT,
                tag.contains("TrainSpeed", Tag.TAG_COMPOUND) ? TrainSpeedData.readNbt(tag.getCompound("TrainSpeed")) : TrainSpeedData.DEFAULT,
                tag.contains("ModernMarking", Tag.TAG_COMPOUND) ? ModernMarkingData.readNbt(tag.getCompound("ModernMarking")) : ModernMarkingData.DEFAULT,
                tag.contains("PanelText", Tag.TAG_COMPOUND) ? PanelTextData.readNbt(tag.getCompound("PanelText")) : PanelTextData.DEFAULT,
                tag.contains("ElectronicNumber", Tag.TAG_COMPOUND) ? ElectronicNumberData.readNbt(tag.getCompound("ElectronicNumber")) : ElectronicNumberData.DEFAULT,
                tag.contains("HeadNumber", Tag.TAG_COMPOUND) ? HeadNumberData.readNbt(tag.getCompound("HeadNumber")) : HeadNumberData.DEFAULT,
                tag.contains("EndFace25g", Tag.TAG_COMPOUND) ? EndFace25gData.readNbt(tag.getCompound("EndFace25g")) : EndFace25gData.DEFAULT,
                tag.contains("Appearance", Tag.TAG_COMPOUND) ? AppearanceData.readNbt(tag.getCompound("Appearance")) : AppearanceData.DEFAULT,
                tag.contains("Bogey", Tag.TAG_COMPOUND) ? BogeyData.readNbt(tag.getCompound("Bogey")) : BogeyData.DEFAULT);
    }

    public void writeBuf(FriendlyByteBuf buf) {
        carriageType.writeBuf(buf);
        lacqueredBoard.writeBuf(buf);
        carriageNo.writeBuf(buf);
        trainSpeed.writeBuf(buf);
        modernMarking.writeBuf(buf);
        panelText.writeBuf(buf);
        electronicNumber.writeBuf(buf);
        headNumber.writeBuf(buf);
        endFace25g.writeBuf(buf);
        appearance.writeBuf(buf);
        bogey.writeBuf(buf);
    }

    public static iTrainsData readBuf(FriendlyByteBuf buf) {
        return new iTrainsData(
                CarriageTypeData.readBuf(buf),
                LacqueredBoardData.readBuf(buf),
                CarriageNoData.readBuf(buf),
                TrainSpeedData.readBuf(buf),
                ModernMarkingData.readBuf(buf),
                PanelTextData.readBuf(buf),
                ElectronicNumberData.readBuf(buf),
                HeadNumberData.readBuf(buf),
                EndFace25gData.readBuf(buf),
                AppearanceData.readBuf(buf),
                BogeyData.readBuf(buf));
    }

    public static boolean hasItemTemplate(ItemStack stack) {
        return iTrainsTemplateStorage.hasItemTemplate(stack);
    }

    public static @Nullable iTrainsData readItemTemplate(ItemStack stack) {
        return iTrainsTemplateStorage.readItemTemplate(stack);
    }

    public static void writeItemTemplate(ItemStack stack, iTrainsData data) {
        iTrainsTemplateStorage.writeItemTemplate(stack, data);
    }
}
