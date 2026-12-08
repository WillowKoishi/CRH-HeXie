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
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.SignageNbtCodec;
import willow.train.hexie.signage.SignDataModels;

/** Thin MC 1.21.1 BlockEntity for {@link TrainPanelBlock} ({@code carriage_type_sign}). */
public class CarriageTypeSignEntity extends HexieBlockEntity implements MenuProvider {
    private SignDataModels.CarriageTypeSign data;

    public CarriageTypeSignEntity(BlockPos pos, BlockState state) {
        super(NeoForgeSignageRegistries.CARRIAGE_TYPE_SIGN_BE.get(), pos, state);
        this.data = SignDataModels.CarriageTypeSign.fromFields(
                SignDataModels.CarriageTypeSign.DEFAULT.toFields(),
                SignageNbtCodec.defaultCarriageTypeColor(state),
                isMirrored(state));
    }

    private static boolean isMirrored(BlockState state) {
        return state != null && state.hasProperty(TrainPanelBlock.MIRROR) && state.getValue(TrainPanelBlock.MIRROR);
    }

    public SignDataModels.CarriageTypeSign data() {
        return SignDataModels.CarriageTypeSign.fromFields(
                data.toFields(), data.colorRgb(), isMirrored(getBlockState()));
    }

    public boolean setMessages(String[] values) {
        if (values == null || values.length != 5) return false;
        data = SignDataModels.CarriageTypeSign.fromFields(values, data.colorRgb(), isMirrored(getBlockState()));
        return true;
    }

    public Component getMessage(int index) {
        String[] fields = data.toFields();
        return index >= 0 && index < fields.length ? Component.literal(fields[index]) : Component.empty();
    }

    public String[] getMessageStrings() {
        return data.toFields();
    }

    public FormattedCharSequence[] getRenderMessages(Function<Component, FormattedCharSequence> transformer) {
        String[] fields = data.toFields();
        FormattedCharSequence[] out = new FormattedCharSequence[fields.length];
        for (int i = 0; i < fields.length; i++) {
            out[i] = transformer.apply(Component.literal(fields[i]));
        }
        return out;
    }

    public int getColor() {
        return data.colorRgb();
    }

    public boolean setColor(int rgb) {
        int masked = rgb & 0xFFFFFF;
        if (masked == data.colorRgb()) return false;
        data = SignDataModels.CarriageTypeSign.fromFields(data.toFields(), masked, isMirrored(getBlockState()));
        return true;
    }

    public void applyAndSync(String[] values, int rgb) {
        setMessages(values);
        setColor(rgb);
        setChanged();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        SignageNbtCodec.writeCarriageTypeSign(tag, data);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        SignageNbtCodec.writeCarriageTypeSign(tag, data);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        data = SignageNbtCodec.readCarriageTypeSign(tag, getBlockState());
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("container." + HexieCore.MOD_ID + "carriage_type_sign");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new CarriageTypeSignEditMenu(id, inventory, this);
    }
}
