package willow.train.hexie.mc.forge1201.signage;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;
import willow.train.hexie.signage.SignTypography;

/** BlockEntity for {@link TrainPanelBlock} ({@code carriage_type_sign}). */
public class CarriageTypeSignEntity extends HexieBlockEntity implements MenuProvider {
    private static final String[] FIELD_KEYS = {"a", "b", "c", "d", "e"};

    private int color;
    private final Component[] messages = {
            Component.literal("XXX"),
            Component.literal("XXXXXX"),
            Component.literal("XX"),
            Component.literal("XXX"),
            Component.literal("XXXXXX")
    };

    public CarriageTypeSignEntity(BlockPos pos, BlockState state) {
        super(ForgeSignageRegistries.CARRIAGE_TYPE_SIGN_BE.get(), pos, state);
        PanelTypes type = state.hasProperty(TrainPanelBlock.TYPE) ? state.getValue(TrainPanelBlock.TYPE) : PanelTypes.P25G;
        this.color = switch (type) {
            case P25B, P25BM -> SignTypography.YELLOW2;
            case P25G, P25GM -> SignTypography.RED;
            case P25ZA, P25ZB, P25ZC -> SignTypography.BLUE2;
            case P25TA, P25TB, P25TM -> SignTypography.BLUE3;
            case P25KA, P25KB, P25KC, P25KM -> SignTypography.BLUE;
            default -> SignTypography.YELLOW;
        };
    }

    public boolean setMessages(String[] values) {
        if (values == null || values.length != 5) return false;
        for (int i = 0; i < 5; i++) {
            this.messages[i] = Component.literal(SignTypography.clean(values[i], 64));
        }
        return true;
    }

    public Component getMessage(int index) {
        return this.messages[index];
    }

    public String[] getMessageStrings() {
        String[] out = new String[5];
        for (int i = 0; i < 5; i++) out[i] = this.messages[i].getString();
        return out;
    }

    public FormattedCharSequence[] getRenderMessages(Function<Component, FormattedCharSequence> transformer) {
        FormattedCharSequence[] out = new FormattedCharSequence[this.messages.length];
        for (int i = 0; i < this.messages.length; i++) {
            out[i] = transformer.apply(this.messages[i]);
        }
        return out;
    }

    public int getColor() {
        return this.color;
    }

    public boolean setColor(int rgb) {
        int masked = rgb & 0xFFFFFF;
        if (masked == this.color) return false;
        this.color = masked;
        return true;
    }

    public void applyAndSync(String[] values, int rgb) {
        setMessages(values);
        this.color = rgb & 0xFFFFFF;
        setChanged();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        writeSignData(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag) {
        super.writeSafe(tag);
        writeSignData(tag);
    }

    private void writeSignData(CompoundTag tag) {
        for (int i = 0; i < 5; i++) {
            tag.putString(FIELD_KEYS[i], this.messages[i].getString());
        }
        tag.putInt("Color", this.color);
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        if (tag.contains("Color")) this.color = tag.getInt("Color") & 0xFFFFFF;
        for (int i = 0; i < 5; i++) {
            if (tag.contains(FIELD_KEYS[i])) {
                this.messages[i] = Component.literal(tag.getString(FIELD_KEYS[i]));
            }
        }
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
