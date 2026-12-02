package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;

/** LED / electronic coach number data (PassengerDisplayHost). */
public record ElectronicNumberData(String carriageNumber) {
    public static final ElectronicNumberData DEFAULT = new ElectronicNumberData("");

    public ElectronicNumberData sanitized() {
        return new ElectronicNumberData(PassengerCarriageNumber.clean(carriageNumber));
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("CarriageNumber", carriageNumber);
        return tag;
    }

    public static ElectronicNumberData readNbt(CompoundTag tag) {
        return new ElectronicNumberData(tag.getString("CarriageNumber"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(carriageNumber, PassengerCarriageNumber.MAX_DIGITS);
    }

    public static ElectronicNumberData readBuf(FriendlyByteBuf buf) {
        return new ElectronicNumberData(buf.readUtf(PassengerCarriageNumber.MAX_DIGITS));
    }
}
