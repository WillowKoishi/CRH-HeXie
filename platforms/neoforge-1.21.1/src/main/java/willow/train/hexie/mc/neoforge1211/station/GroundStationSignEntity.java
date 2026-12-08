package willow.train.hexie.mc.neoforge1211.station;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.StationNbtCodec;
import willow.train.hexie.station.sign.GroundStationSignService;

/**
 * 3x3 Ground Station Sign BlockEntity rooted at {@code part == 1} (bottom center),
 * storing the 4 text fields and 3-style font index sanitized via {@link GroundStationSignService}
 * and serialized through {@link StationNbtCodec}.
 */
public class GroundStationSignEntity extends HexieBlockEntity implements MenuProvider {
    private GroundStationSignService.SignContent content = GroundStationSignService.SignContent.DEFAULT;

    public GroundStationSignEntity(BlockPos pos, BlockState state) {
        super(NeoForgeStationRegistries.GROUND_STATION_SIGN_BE.get(), pos, state);
    }

    public GroundStationSignService.SignContent content() { return content; }
    public int fontStyle() { return content.fontStyle(); }
    public String[] fields() { return content.toFields(); }

    public void cycleFont() {
        update(content.cycleFont());
    }

    public void update(String[] values) {
        update(GroundStationSignService.SignContent.fromFields(values, content.fontStyle()));
    }

    public void update(GroundStationSignService.SignContent nextContent) {
        this.content = Objects.requireNonNull(nextContent, "nextContent");
        setChanged();
        sendData();
    }

    public void writeFields(FriendlyByteBuf buf) {
        for (String field : content.toFields()) {
            buf.writeUtf(field, GroundStationSignService.MAX_TEXT * 2);
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        StationNbtCodec.writeGroundStationSign(tag, content);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        content = StationNbtCodec.readGroundStationSign(tag);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.hexie.ground_station_sign");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new GroundStationSignMenu(id, inventory, worldPosition, fields());
    }
}
