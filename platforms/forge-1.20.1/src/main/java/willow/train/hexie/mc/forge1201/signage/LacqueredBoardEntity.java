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
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;
import willow.train.hexie.signage.SignTypography;

/** BlockEntity for {@link LacqueredBoardBlock} ({@code laquered_board}). */
public class LacqueredBoardEntity extends HexieBlockEntity implements MenuProvider {
    public static final float WIDTH = 1.0f;
    public static final float HEIGHT = 0.2f;
    public static final Component BELT = Component.literal("■");
    public static final int SLOT_COUNT = 16;

    private final Component[] messages = new Component[SLOT_COUNT];
    private double xOffset = 0.0;
    private int backGroundColor = 15216648;
    private int forGroundColor = 0x000000;
    private int beltForGroundColor = 0xFFFFFF;
    private int type = 0;

    public LacqueredBoardEntity(BlockPos pos, BlockState state) {
        super(ForgeSignageRegistries.LAQUERED_BOARD_BE.get(), pos, state);
        for (int i = 0; i < SLOT_COUNT; i++) {
            messages[i] = Component.empty();
        }
    }

    public double getXOffset() {
        return xOffset;
    }

    public void setXOffset(double offset) {
        this.xOffset = Double.isFinite(offset) ? offset : 0.0;
    }

    public void setMessages(String[] values) {
        if (values == null) return;
        int len = Math.min(values.length, this.messages.length);
        for (int i = 0; i < len; i++) {
            this.messages[i] = Component.literal(SignTypography.clean(values[i], 64));
        }
    }

    public void setColors(int beltRgb, int textRgb, int pinyinRgb) {
        this.backGroundColor = beltRgb & 0xFFFFFF;
        this.forGroundColor = textRgb & 0xFFFFFF;
        this.beltForGroundColor = pinyinRgb & 0xFFFFFF;
    }

    public Component getMessage(int index) {
        return index >= 0 && index < messages.length ? messages[index] : Component.empty();
    }

    public String[] getMessageStrings() {
        String[] out = new String[messages.length];
        for (int i = 0; i < messages.length; i++) out[i] = messages[i].getString();
        return out;
    }

    public int getBackGroundColor() {
        return backGroundColor;
    }

    public int getForGroundColor() {
        return forGroundColor;
    }

    public int getBeltForGroundColor() {
        return beltForGroundColor;
    }

    public int getBoardType() {
        return type;
    }

    public FormattedCharSequence[] getRenderMessages(Function<Component, FormattedCharSequence> transformer, int count) {
        int clamped = Math.max(0, Math.min(count, messages.length));
        FormattedCharSequence[] out = new FormattedCharSequence[clamped + 1];
        out[0] = transformer.apply(BELT);
        for (int i = 1; i <= clamped; i++) {
            out[i] = transformer.apply(messages[i - 1]);
        }
        return out;
    }

    public void applyAndSync(String[] values, double xOffset, int beltRgb, int textRgb, int pinyinRgb) {
        setMessages(values);
        setXOffset(xOffset);
        setColors(beltRgb, textRgb, pinyinRgb);
        setChanged();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        writeBoardData(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag) {
        super.writeSafe(tag);
        writeBoardData(tag);
    }

    private void writeBoardData(CompoundTag tag) {
        tag.putInt("type", type);
        for (int i = 0; i < messages.length; i++) {
            tag.putString("content " + i, messages[i].getString());
        }
        tag.putInt("beltColor", backGroundColor);
        tag.putInt("textColor", forGroundColor);
        tag.putInt("pinyinColor", beltForGroundColor);
        tag.putDouble("x_offset", xOffset);
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        this.type = tag.getInt("type");
        for (int i = 0; i < messages.length; i++) {
            if (tag.contains("content " + i)) {
                messages[i] = Component.literal(tag.getString("content " + i));
            }
        }
        if (tag.contains("beltColor")) this.backGroundColor = tag.getInt("beltColor") & 0xFFFFFF;
        if (tag.contains("textColor")) this.forGroundColor = tag.getInt("textColor") & 0xFFFFFF;
        if (tag.contains("pinyinColor")) this.beltForGroundColor = tag.getInt("pinyinColor") & 0xFFFFFF;
        if (tag.contains("x_offset")) this.xOffset = tag.getDouble("x_offset");
    }

    @Override
    public Component getDisplayName() {
        return Component.empty();
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new LacqueredBoardEditMenu(id, inventory, this);
    }
}
