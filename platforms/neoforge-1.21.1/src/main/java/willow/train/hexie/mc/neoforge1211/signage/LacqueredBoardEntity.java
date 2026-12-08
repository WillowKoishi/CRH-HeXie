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

/** Thin MC 1.21.1 BlockEntity for {@link LacqueredBoardBlock} ({@code laquered_board}). */
public class LacqueredBoardEntity extends HexieBlockEntity implements MenuProvider {
    public static final float WIDTH = 1.0f;
    public static final float HEIGHT = 0.2f;
    public static final Component BELT = Component.literal("■");
    public static final int SLOT_COUNT = SignDataModels.LacqueredBoard.SLOT_COUNT;
    public static final int NUMBER_OF_TYPES = SignDataModels.LacqueredBoard.NUMBER_OF_TYPES;

    private SignDataModels.LacqueredBoard data = SignDataModels.LacqueredBoard.DEFAULT;

    public LacqueredBoardEntity(BlockPos pos, BlockState state) {
        super(NeoForgeSignageRegistries.LAQUERED_BOARD_BE.get(), pos, state);
    }

    public SignDataModels.LacqueredBoard data() {
        return data;
    }

    public double getXOffset() {
        return data.xOffset();
    }

    public void setXOffset(double offset) {
        data = new SignDataModels.LacqueredBoard(
                data.boardType(), data.messages(),
                data.beltColorRgb(), data.textColorRgb(), data.pinyinColorRgb(), offset);
    }

    public void setMessages(String[] values) {
        if (values == null) return;
        int len = Math.min(values.length, SLOT_COUNT);
        String[] next = data.toMessages16();
        for (int i = 0; i < len; i++) {
            next[i] = values[i] == null ? "" : values[i];
        }
        data = SignDataModels.LacqueredBoard.ofMessages(
                data.boardType(), next,
                data.beltColorRgb(), data.textColorRgb(), data.pinyinColorRgb(), data.xOffset());
    }

    public void setColors(int beltRgb, int textRgb, int pinyinRgb) {
        data = new SignDataModels.LacqueredBoard(
                data.boardType(), data.messages(), beltRgb, textRgb, pinyinRgb, data.xOffset());
    }

    public Component getMessage(int index) {
        return index >= 0 && index < SLOT_COUNT ? Component.literal(data.message(index)) : Component.empty();
    }

    public String[] getMessageStrings() {
        return data.toMessages16();
    }

    public int getBackGroundColor() {
        return data.beltColorRgb();
    }

    public int getForGroundColor() {
        return data.textColorRgb();
    }

    public int getBeltForGroundColor() {
        return data.pinyinColorRgb();
    }

    public int getBoardType() {
        return data.boardType();
    }

    public FormattedCharSequence[] getRenderMessages(Function<Component, FormattedCharSequence> transformer, int count) {
        int clamped = Math.max(0, Math.min(count, SLOT_COUNT));
        FormattedCharSequence[] out = new FormattedCharSequence[clamped + 1];
        out[0] = transformer.apply(BELT);
        for (int i = 1; i <= clamped; i++) {
            out[i] = transformer.apply(Component.literal(data.message(i - 1)));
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
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        SignageNbtCodec.writeLacqueredBoard(tag, data);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        SignageNbtCodec.writeLacqueredBoard(tag, data);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        data = SignageNbtCodec.readLacqueredBoard(tag);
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
