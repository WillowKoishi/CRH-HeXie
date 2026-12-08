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

/** Thin MC 1.21.1 BlockEntity for {@link TrainSpeedSignBlock} ({@code carriage_speed_level_sign}). */
public class TrainSpeedSignEntity extends HexieBlockEntity implements MenuProvider {
    private SignDataModels.TrainSpeedSign data = SignDataModels.TrainSpeedSign.DEFAULT;

    public TrainSpeedSignEntity(BlockPos pos, BlockState state) {
        super(NeoForgeSignageRegistries.TRAIN_SPEED_SIGN_BE.get(), pos, state);
    }

    public SignDataModels.TrainSpeedSign data() {
        return data;
    }

    public FormattedCharSequence getRenderMessages(Function<Component, FormattedCharSequence> transformer) {
        return transformer.apply(getContent());
    }

    public Component getContent() {
        return Component.literal(data.speedText());
    }

    public void setContent(Component content) {
        String text = content == null ? "" : content.getString();
        data = new SignDataModels.TrainSpeedSign(
                text, data.colorRgb(), data.xOffset(), data.yOffset(), data.xRevert(), data.yRevert());
    }

    public int getColor() {
        return data.colorRgb();
    }

    public void setColor(int rgb) {
        data = new SignDataModels.TrainSpeedSign(
                data.speedText(), rgb, data.xOffset(), data.yOffset(), data.xRevert(), data.yRevert());
    }

    public float getXOffset() {
        return data.xOffset();
    }

    public void setXOffset(float xOffset) {
        data = new SignDataModels.TrainSpeedSign(
                data.speedText(), data.colorRgb(), xOffset, data.yOffset(), data.xRevert(), data.yRevert());
    }

    public float getYOffset() {
        return data.yOffset();
    }

    public void setYOffset(float yOffset) {
        data = new SignDataModels.TrainSpeedSign(
                data.speedText(), data.colorRgb(), data.xOffset(), yOffset, data.xRevert(), data.yRevert());
    }

    public boolean isXRevert() {
        return data.xRevert();
    }

    public void setXRevert(boolean xRevert) {
        data = new SignDataModels.TrainSpeedSign(
                data.speedText(), data.colorRgb(), data.xOffset(), data.yOffset(), xRevert, data.yRevert());
    }

    public boolean isYRevert() {
        return data.yRevert();
    }

    public void setYRevert(boolean yRevert) {
        data = new SignDataModels.TrainSpeedSign(
                data.speedText(), data.colorRgb(), data.xOffset(), data.yOffset(), data.xRevert(), yRevert);
    }

    public boolean toggleXRevert() {
        setXRevert(!data.xRevert());
        return data.xRevert();
    }

    public boolean toggleYRevert() {
        setYRevert(!data.yRevert());
        return data.yRevert();
    }

    public void applyAndSync(String text, int rgb, float xOff, float yOff, boolean xRev, boolean yRev) {
        data = new SignDataModels.TrainSpeedSign(text, rgb, xOff, yOff, xRev, yRev);
        setChanged();
        sendData();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        SignageNbtCodec.writeTrainSpeedSign(tag, data);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        SignageNbtCodec.writeTrainSpeedSign(tag, data);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        data = SignageNbtCodec.readTrainSpeedSign(tag);
    }

    @Override
    public Component getDisplayName() {
        return Component.empty();
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new TrainSpeedSignEditMenu(id, inventory, this);
    }
}
