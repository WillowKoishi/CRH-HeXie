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

/** BlockEntity for {@link TrainNoBlock} ({@code carriage_no_sign}). */
public class CarriageNoSignEntity extends HexieBlockEntity implements MenuProvider {
    private int color = SignTypography.RED;
    private boolean leftSide = true;
    private Component message = Component.literal("0");

    public CarriageNoSignEntity(BlockPos pos, BlockState state) {
        super(ForgeSignageRegistries.CARRIAGE_NO_SIGN_BE.get(), pos, state);
    }

    public FormattedCharSequence getRenderMessages(Function<Component, FormattedCharSequence> transformer) {
        return transformer.apply(this.message);
    }

    public boolean isLeftSide() {
        return leftSide;
    }

    public void setLeftSide(boolean leftSide) {
        this.leftSide = leftSide;
    }

    public void mirror() {
        this.leftSide = !this.leftSide;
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

    public Component getMessage() {
        return this.message;
    }

    public void setMessage(Component message) {
        this.message = message == null ? Component.empty() : message;
    }

    public void applyAndSync(String text, int rgb, boolean left) {
        this.message = Component.literal(SignTypography.clean(text, 32));
        this.color = rgb & 0xFFFFFF;
        this.leftSide = left;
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
        tag.putString("message", this.message.getString());
        tag.putBoolean("left", this.leftSide);
        tag.putInt("color", this.color);
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        if (tag.contains("message")) this.message = Component.literal(tag.getString("message"));
        if (tag.contains("left")) this.leftSide = tag.getBoolean("left");
        if (tag.contains("color")) this.color = tag.getInt("color") & 0xFFFFFF;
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
