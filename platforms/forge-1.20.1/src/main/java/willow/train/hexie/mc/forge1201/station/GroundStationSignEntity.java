package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;
import willow.train.hexie.station.sign.GroundStationSignService;

/**
 * 3x3 Ground Station Sign BlockEntity rooted at {@code part == 1} (bottom center),
 * storing the 4 text fields and 3-style font index sanitized via {@link GroundStationSignService}.
 */
public class GroundStationSignEntity extends HexieBlockEntity implements MenuProvider {
    private static final String[] KEYS = {"StationName", "Pinyin", "PreviousStation", "NextStation"};

    private GroundStationSignService.SignContent content = GroundStationSignService.SignContent.DEFAULT;

    public GroundStationSignEntity(BlockPos pos, BlockState state) {
        super(ForgeStationRegistries.GROUND_STATION_SIGN_BE.get(), pos, state);
    }

    public GroundStationSignService.SignContent content() { return content; }
    public int fontStyle() { return content.fontStyle(); }
    public String[] fields() { return content.toFields(); }

    public void cycleFont() {
        content = content.cycleFont();
        setChanged();
        sendData();
    }

    public void update(String[] values) {
        content = GroundStationSignService.SignContent.fromFields(values, content.fontStyle());
        setChanged();
        sendData();
    }

    public void writeFields(FriendlyByteBuf buf) {
        for (String field : content.toFields()) {
            buf.writeUtf(field, GroundStationSignService.MAX_TEXT * 2);
        }
    }

    @Override
    protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        tag.putInt("FontStyle", content.fontStyle());
        String[] fields = content.toFields();
        for (int i = 0; i < KEYS.length; i++) {
            tag.putString(KEYS[i], fields[i]);
        }
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        int savedStyle = tag.getInt("FontStyle");
        String[] loaded = new String[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) {
            loaded[i] = tag.contains(KEYS[i])
                    ? GroundStationSignService.clean(tag.getString(KEYS[i]))
                    : GroundStationSignService.DEFAULT_TEXT;
        }
        content = GroundStationSignService.SignContent.fromFields(loaded, savedStyle);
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
