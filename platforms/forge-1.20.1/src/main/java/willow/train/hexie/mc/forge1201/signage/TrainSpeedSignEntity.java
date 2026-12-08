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

/** BlockEntity for {@link TrainSpeedSignBlock} ({@code carriage_speed_level_sign}). */
public class TrainSpeedSignEntity extends HexieBlockEntity implements MenuProvider {
    private float xOffset = 0f;
    private float yOffset = 0f;
    private int color = SignTypography.RED;
    private Component content = Component.literal("xx km/h");
    private boolean xRevert = false;
    private boolean yRevert = false;

    public TrainSpeedSignEntity(BlockPos pos, BlockState state) {
        super(ForgeSignageRegistries.TRAIN_SPEED_SIGN_BE.get(), pos, state);
    }

    public FormattedCharSequence getRenderMessages(Function<Component, FormattedCharSequence> transformer) {
        return transformer.apply(this.content);
    }

    public Component getContent() {
        return content;
    }

    public void setContent(Component content) {
        this.content = content == null ? Component.empty() : content;
    }

    public int getColor() {
        return color;
    }

    public void setColor(int rgb) {
        this.color = rgb & 0xFFFFFF;
    }

    public float getXOffset() {
        return xOffset;
    }

    public void setXOffset(float xOffset) {
        this.xOffset = Float.isFinite(xOffset) ? xOffset : 0f;
    }

    public float getYOffset() {
        return yOffset;
    }

    public void setYOffset(float yOffset) {
        this.yOffset = Float.isFinite(yOffset) ? yOffset : 0f;
    }

    public boolean isXRevert() {
        return xRevert;
    }

    public void setXRevert(boolean xRevert) {
        this.xRevert = xRevert;
    }

    public boolean isYRevert() {
        return yRevert;
    }

    public void setYRevert(boolean yRevert) {
        this.yRevert = yRevert;
    }

    public boolean toggleXRevert() {
        this.xRevert = !this.xRevert;
        return this.xRevert;
    }

    public boolean toggleYRevert() {
        this.yRevert = !this.yRevert;
        return this.yRevert;
    }

    public void applyAndSync(String text, int rgb, float xOff, float yOff, boolean xRev, boolean yRev) {
        this.content = Component.literal(SignTypography.clean(text, 32));
        this.color = rgb & 0xFFFFFF;
        setXOffset(xOff);
        setYOffset(yOff);
        this.xRevert = xRev;
        this.yRevert = yRev;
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
        tag.putString("content", content.getString());
        tag.putInt("color", color);
        tag.putFloat("x_offset", xOffset);
        tag.putFloat("y_offset", yOffset);
        tag.putBoolean("x_revert", xRevert);
        tag.putBoolean("y_revert", yRevert);
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        if (tag.contains("content")) this.content = Component.literal(tag.getString("content"));
        if (tag.contains("color")) this.color = tag.getInt("color") & 0xFFFFFF;
        if (tag.contains("x_offset")) this.xOffset = tag.getFloat("x_offset");
        if (tag.contains("y_offset")) this.yOffset = tag.getFloat("y_offset");
        if (tag.contains("x_revert")) this.xRevert = tag.getBoolean("x_revert");
        if (tag.contains("y_revert")) this.yRevert = tag.getBoolean("y_revert");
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
