package willow.train.hexie.sync.c2s.signs;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.ui.MenuBridge.CarriageMarkingMenuView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingsView;
import willow.train.hexie.core.api.panel.PanelMarkingColors;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.sync.c2s.HexiePacket;

public final class CarriageMarkingUpdatePacket implements HexiePacket {
    private final BlockPos pos;
    private final PanelMarkingStyle style;
    private final String[] fields;
    private final int color;
    private final boolean left;
    private final int menuId;
    private final boolean extended;

    public CarriageMarkingUpdatePacket(BlockPos pos, String number, String chinese, String english, boolean left) {
        this(pos, number, chinese, english, left, -1);
    }

    public CarriageMarkingUpdatePacket(BlockPos pos, String number, String chinese, String english, boolean left, int menuId) {
        this.pos = pos;
        this.style = PanelMarkingStyle.EMU_3;
        this.fields = new String[] {safe(number), safe(chinese), safe(english)};
        this.color = PanelMarkingColors.EMU_DARK;
        this.left = left;
        this.menuId = menuId;
        this.extended = false;
    }

    public CarriageMarkingUpdatePacket(BlockPos pos, PanelMarkingStyle style, String[] fields, int color, boolean left, int menuId) {
        this.pos = pos;
        this.style = style == null ? PanelMarkingStyle.EMU_3 : style;
        int expected = this.style.fieldCount();
        String[] copy = new String[expected];
        for (int i = 0; i < expected; i++) {
            copy[i] = fields != null && i < fields.length ? safe(fields[i]) : "";
        }
        this.fields = copy;
        this.color = color & 0xFFFFFF;
        this.left = left;
        this.menuId = menuId;
        this.extended = true;
    }

    public CarriageMarkingUpdatePacket withMenuId(int id) {
        return extended
                ? new CarriageMarkingUpdatePacket(pos, style, fields, color, left, id)
                : new CarriageMarkingUpdatePacket(pos, fields[0], fields[1], fields[2], left, id);
    }

    public BlockPos pos() { return pos; }
    public String number() { return fields.length > 0 ? fields[0] : ""; }
    public String chinese() { return fields.length > 1 ? fields[1] : ""; }
    public String english() { return fields.length > 2 ? fields[2] : ""; }
    public PanelMarkingStyle style() { return style; }
    public String[] fields() { return fields.clone(); }
    public int color() { return color; }
    public boolean left() { return left; }
    public int menuId() { return menuId; }

    public CarriageMarkingUpdatePacket(FriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
        String f0 = buf.readUtf(128);
        String f1 = buf.readUtf(128);
        String f2 = buf.readUtf(128);
        this.left = buf.readBoolean();
        this.menuId = buf.isReadable() ? buf.readVarInt() : -1;
        if (buf.isReadable() && buf.readBoolean()) {
            this.extended = true;
            this.style = PanelMarkingStyle.fromName(buf.readUtf(32), PanelMarkingStyle.EMU_3);
            this.color = buf.readInt() & 0xFFFFFF;
            int count = Math.clamp(buf.readVarInt(), 0, 5);
            String[] parsed = new String[this.style.fieldCount()];
            for (int i = 0; i < count; i++) {
                String val = buf.readUtf(128);
                if (i < parsed.length) parsed[i] = val;
            }
            for (int i = count; i < parsed.length; i++) parsed[i] = "";
            this.fields = parsed;
        } else {
            this.extended = false;
            this.style = PanelMarkingStyle.EMU_3;
            this.color = PanelMarkingColors.EMU_DARK;
            this.fields = new String[] {f0, f1, f2};
        }
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeUtf(fields.length > 0 ? fields[0] : "", 128);
        buf.writeUtf(fields.length > 1 ? fields[1] : "", 128);
        buf.writeUtf(fields.length > 2 ? fields[2] : "", 128);
        buf.writeBoolean(left);
        buf.writeVarInt(menuId);
        buf.writeBoolean(extended);
        if (extended) {
            buf.writeUtf(style.serializedName(), 32);
            buf.writeInt(color & 0xFFFFFF);
            buf.writeVarInt(fields.length);
            for (String field : fields) {
                buf.writeUtf(field, 128);
            }
        }
    }

    @Override
    public boolean handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player().containerMenu instanceof CarriageMarkingMenuView)) return;
            SignEditSubmission.commit(context.player(), pos, menuId, VehicleMarkingsView.class, panel -> {
                if (extended) {
                    panel.updateFull(style, fields, color, left);
                } else {
                    panel.update(new String[] {fields[0], fields[1], fields[2]}, left);
                }
            });
        });
        return true;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
