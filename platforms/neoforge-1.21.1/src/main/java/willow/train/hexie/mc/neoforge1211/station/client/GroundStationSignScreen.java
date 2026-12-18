package willow.train.hexie.mc.neoforge1211.station.client;

import java.util.concurrent.atomic.AtomicLong;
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
    // All windows share the same renderer surface ID, so revisions must outlive the window.
    private static final AtomicLong PREVIEW_REVISION = new AtomicLong();
    private Viewport3DRequest preview;
    private int previewFontStyle;

    public GroundStationSignScreen(GroundStationSignMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 340;
        imageHeight = 160;
    }

    private String[] fieldValues() {
        String[] values = new String[fields.length];
        for (int i = 0; i < fields.length; i++) {
            values[i] = fields[i] == null ? menu.initialFields[i] : fields[i].getValue();
        }
        return values;
    }

    @Override
    protected void init() {
        String[] values = fieldValues();
        preview = null;
        imageWidth = Math.min(360, width - 16);
        fieldWidth = Math.min(200, imageWidth - 130);
        super.init();

        for (int i = 0; i < 4; i++) {
            fields[i] = new EditBox(font, leftPos, topPos + 18 + i * 30, fieldWidth, 15,
                    Component.translatable("gui.hexie.ground_station_sign." + LABELS[i]));
            fields[i].setMaxLength(GroundStationSignService.MAX_TEXT);
            fields[i].setValue(values[i]);
            fields[i].setResponder(value -> preview = null);
            addRenderableWidget(fields[i]);
        }

        addRenderableWidget(new HexieGuiButton(leftPos + 2, topPos + 138, fieldWidth / 3 - 4, 15,
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"), button -> {
            StationNetworkHandlers.sendGroundStationSignUpdate(menu.pos, fieldValues());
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

        int style = (minecraft.level != null && minecraft.level.getBlockEntity(menu.pos) instanceof GroundStationSignEntity sign)
                ? sign.fontStyle() : 0;
        if (preview == null || previewFontStyle != style) {
            preview = buildPreview(fieldValues(), style, available, imageHeight);
            previewFontStyle = style;
        }
        graphics.flush();
        HexieCore.renderer().renderGuiViewport(preview, x, topPos, available, imageHeight);
    }

    static Viewport3DRequest buildPreview(String[] values, int style, int width, int height) {
        var content = GroundStationSignService.SignContent.fromFields(values, style);
        return GroundStationSignService.buildPreviewViewport(
                "gss_gui_preview", content, PREVIEW_REVISION.incrementAndGet(), width, height);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        for (int i = 0; i < 4; i++) {
            Component label = Component.translatable("gui.hexie.ground_station_sign." + LABELS[i]);
            GuiText.draw(graphics, font, label, fieldWidth / 2f - font.width(label) / 2f, 6 + i * 30, 0xFFFFFF);
        }
    }
}
