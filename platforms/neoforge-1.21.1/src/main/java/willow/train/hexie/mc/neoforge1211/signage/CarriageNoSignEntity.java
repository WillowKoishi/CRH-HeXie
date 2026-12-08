package willow.train.hexie.mc.neoforge1211.signage;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.SignageNbtCodec;
import willow.train.hexie.signage.SignDataModels;

/** Thin MC 1.21.1 BlockEntity for {@link TrainNoBlock} ({@code carriage_no_sign}). */
public class CarriageNoSignEntity extends HexieBlockEntity implements MenuProvider {
    private SignDataModels.CarriageNoSign data = SignDataModels.CarriageNoSign.DEFAULT;

    public CarriageNoSignEntity(BlockPos pos, BlockState state) {
        super(NeoForgeSignageRegistries.CARRIAGE_NO_SIGN_BE.get(), pos, state);
    }

    public SignDataModels.CarriageNoSign data() {
        return data;
    }

    public FormattedCharSequence getRenderMessages(Function<Component, FormattedCharSequence> transformer) {
        return transformer.apply(getMessage());
    }

    public boolean isLeftSide() {
        return data.leftSide();
    }

    public void setLeftSide(boolean leftSide) {
        data = new SignDataModels.CarriageNoSign(data.carriageNumber(), data.colorRgb(), leftSide);
    }

    public void mirror() {
        data = data.mirrored();
    }

    public int getColor() {
        return data.colorRgb();
    }

    public boolean setColor(int rgb) {
        int masked = rgb & 0xFFFFFF;
        if (masked == data.colorRgb()) return false;
        data = new SignDataModels.CarriageNoSign(data.carriageNumber(), masked, data.leftSide());
        return true;
    }

    public Component getMessage() {
        return Component.literal(data.carriageNumber());
    }

    public void setMessage(Component message) {
        String text = message == null ? "" : message.getString();
        data = new SignDataModels.CarriageNoSign(text, data.colorRgb(), data.leftSide());
    }

    public void applyAndSync(String text, int rgb, boolean left) {
        data = new SignDataModels.CarriageNoSign(text, rgb, left);
        setChanged();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        SignageNbtCodec.writeCarriageNoSign(tag, data);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        SignageNbtCodec.writeCarriageNoSign(tag, data);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        data = SignageNbtCodec.readCarriageNoSign(tag);
    }

    @Override
    public Component getDisplayName() {
        return Component.empty();
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new CarriageNoSignEditMenu(id, inventory, this);
    }
}
