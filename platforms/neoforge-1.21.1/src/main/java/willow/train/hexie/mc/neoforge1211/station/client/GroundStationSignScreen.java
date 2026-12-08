package willow.train.hexie.mc.neoforge1211.station.client;

import java.util.Objects;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.GuiText;
import willow.train.hexie.mc.neoforge1211.base.HexieGuiButton;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.station.GroundStationSignEntity;
import willow.train.hexie.mc.neoforge1211.station.GroundStationSignMenu;
import willow.train.hexie.mc.neoforge1211.station.StationNetworkHandlers;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.station.sign.GroundStationSignService;

/** Editor screen for the 3x3 Ground Station Sign with live head-on Channel D + Channel B preview via API-6. */
public class GroundStationSignScreen extends TextInputScreen<GroundStationSignMenu> {
    private static final String[] LABELS = {"station_name", "pinyin", "previous", "next"};
    private int fieldWidth = 200;
    private final EditBox[] fields = new EditBox[4];
    private GroundStationSignService.SignContent lastPreviewContent;
    private long previewRev = 1L;

    public GroundStationSignScreen(GroundStationSignMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 340;
        imageHeight = 160;
    }

    @Override
    protected void init() {
        String[] values = new String[4];
        for (int i = 0; i < 4; i++) {
            values[i] = fields[i] == null ? menu.initialFields[i] : fields[i].getValue();
        }
        imageWidth = Math.min(360, width - 16);
        fieldWidth = Math.min(200, imageWidth - 130);
        super.init();

        for (int i = 0; i < 4; i++) {
            fields[i] = new EditBox(font, leftPos, topPos + 18 + i * 30, fieldWidth, 15,
                    Component.translatable("gui.hexie.ground_station_sign." + LABELS[i]));
            fields[i].setMaxLength(GroundStationSignService.MAX_TEXT);
            fields[i].setValue(values[i]);
            addRenderableWidget(fields[i]);
        }

        addRenderableWidget(new HexieGuiButton(leftPos + 2, topPos + 138, fieldWidth / 3 - 4, 15,
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"), button -> {
            String[] edited = new String[4];
            for (int i = 0; i < 4; i++) edited[i] = fields[i].getValue();
            StationNetworkHandlers.sendGroundStationSignUpdate(menu.pos, edited);
            onClose();
        }));
        addRenderableWidget(new HexieGuiButton(leftPos + fieldWidth / 3 + 2, topPos + 138, fieldWidth / 3 - 4, 15,
                Component.translatable("gui.hexie.ground_station_sign.switch_font"), button -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 0);
            }
        }));
        addRenderableWidget(new HexieGuiButton(leftPos + fieldWidth * 2 / 3 + 2, topPos + 138, fieldWidth / 3 - 4, 15,
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel"), button -> onClose()));

        setInitialFocus(fields[0]);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        if (minecraft == null) return;
        int x = leftPos + fieldWidth + 16;
        int available = imageWidth - fieldWidth - 16;
        if (available <= 4) return;

        String[] values = new String[4];
        for (int i = 0; i < 4; i++) {
            values[i] = fields[i] == null ? menu.initialFields[i] : fields[i].getValue();
        }
        int style = (minecraft.level != null && minecraft.level.getBlockEntity(menu.pos) instanceof GroundStationSignEntity sign)
                ? sign.fontStyle() : 0;
        var content = GroundStationSignService.SignContent.fromFields(values, style);
        if (!Objects.equals(content, lastPreviewContent)) {
            lastPreviewContent = content;
            previewRev++;
        }
        Viewport3DRequest req = GroundStationSignService.buildPreviewViewport(
                "gss_gui_preview", content, previewRev, available, imageHeight);
        graphics.flush();
        HexieCore.renderer().renderGuiViewport(req, x, topPos, available, imageHeight);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        for (int i = 0; i < 4; i++) {
            Component label = Component.translatable("gui.hexie.ground_station_sign." + LABELS[i]);
            GuiText.draw(graphics, font, label, fieldWidth / 2f - font.width(label) / 2f, 6 + i * 30, 0xFFFFFF);
        }
    }
}
