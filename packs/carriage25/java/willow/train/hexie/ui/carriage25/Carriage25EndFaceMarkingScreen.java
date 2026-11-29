package willow.train.hexie.ui.carriage25;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceEditor;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;
import willow.train.hexie.core.api.panel.PanelMarkingColors;
import willow.train.hexie.ui.screens.base.TextInputScreen;

/**
 * Two-column editor for 25G DC600V end-face markings:
 * left column = 车厢基本参数, right column = 厂修记录 (A1-A5), bottom = 铁路路徽自定义颜色.
 */
@EventBusSubscriber(modid = HexieConstants.MOD_ID, value = Dist.CLIENT)
public final class Carriage25EndFaceMarkingScreen extends TextInputScreen<Carriage25EndFaceMenu> {
    private static final ResourceLocation EMBLEM_TEXTURE =
            HexieConstants.asResource("textures/block/carriage25/25g/endface/railway_emblem.png");
    private static final int[] COLOR_PRESETS = {
            Carriage25EndFaceMarkings.DEFAULT_RED,
            0xE83008,
            0xFFFF01,
            0xF5F5F5,
            0x0056CC,
            0x181818
    };
    private static final String[] REPAIR_ROW_LABELS = {"A1", "A2", "A3", "A4", "A5"};

    private EditBox depotBox;
    private EditBox capacityBox;
    private EditBox tareBox;
    private EditBox loadBox;
    private EditBox totalLengthBox;
    private EditBox convLengthBox;
    private EditBox endNumberBox;
    private final EditBox[] repairDateBoxes = new EditBox[Carriage25EndFaceMarkings.REPAIR_ROWS];
    private final EditBox[] repairUnitBoxes = new EditBox[Carriage25EndFaceMarkings.REPAIR_ROWS];
    private EditBox colorBox;
    private int currentColor;

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(Carriage25EndFaceMenu.TYPE.get(), Carriage25EndFaceMarkingScreen::new);
    }

    public Carriage25EndFaceMarkingScreen(Carriage25EndFaceMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 372;
        this.imageHeight = 238;
        this.currentColor = menu.initial.emblemColor();
    }

    @Override protected void init() {
        super.init();
        var init = menu.initial;

        // Left column: 车厢基本参数
        int lx = leftPos + 64;
        int lw = 104;
        int ly = topPos + 36;
        int step = 20;
        depotBox = addField(depotBox, init.depot(), lx, ly, lw, "gui.hexie.carriage25g_endface.depot");
        capacityBox = addField(capacityBox, init.capacity(), lx, ly + step, lw, "gui.hexie.carriage25g_endface.capacity");
        tareBox = addField(tareBox, init.tareWeight(), lx, ly + step * 2, lw, "gui.hexie.carriage25g_endface.tare");
        loadBox = addField(loadBox, init.loadWeight(), lx, ly + step * 3, lw, "gui.hexie.carriage25g_endface.load");
        totalLengthBox = addField(totalLengthBox, init.totalLength(), lx, ly + step * 4, lw, "gui.hexie.carriage25g_endface.total_length");
        convLengthBox = addField(convLengthBox, init.conversionLength(), lx, ly + step * 5, lw, "gui.hexie.carriage25g_endface.conv_length");
        endNumberBox = addField(endNumberBox, init.endNumber(), lx, ly + step * 6, lw, "gui.hexie.carriage25g_endface.end_number");

        // Right column: 厂修记录 (A1-A5)
        int rDateX = leftPos + 206;
        int rDateW = 90;
        int rUnitX = leftPos + 300;
        int rUnitW = 60;
        int ry = topPos + 46;
        for (int i = 0; i < Carriage25EndFaceMarkings.REPAIR_ROWS; i++) {
            repairDateBoxes[i] = addField(repairDateBoxes[i], init.repairDates().get(i),
                    rDateX, ry + i * step, rDateW, "gui.hexie.carriage25g_endface.repair_date", false);
            repairUnitBoxes[i] = addField(repairUnitBoxes[i], init.repairUnits().get(i),
                    rUnitX, ry + i * step, rUnitW, "gui.hexie.carriage25g_endface.repair_unit", false);
        }

        // Emblem color hex box + preset buttons
        int cy = topPos + 184;
        String colorInit = colorBox == null ? String.format("#%06X", currentColor) : colorBox.getValue();
        colorBox = new EditBox(font, leftPos + 104, cy, 72, 16,
                Component.translatable("gui.hexie.carriage25g_endface.emblem_color"));
        colorBox.setMaxLength(12);
        colorBox.setValue(colorInit);
        colorBox.setResponder(text -> {
            OptionalInt parsed = PanelMarkingColors.parseColor(text);
            if (parsed.isPresent()) currentColor = parsed.getAsInt();
        });
        addRenderableWidget(colorBox);

        int presetX = leftPos + 184;
        for (int i = 0; i < COLOR_PRESETS.length; i++) {
            final int preset = COLOR_PRESETS[i];
            addRenderableWidget(Button.builder(Component.empty(), b -> {
                currentColor = preset;
                colorBox.setValue(String.format("#%06X", preset));
            }).bounds(presetX + i * 20, cy, 16, 16).build());
        }

        // Bottom confirm / cancel
        int by = topPos + imageHeight - 28;
        addRenderableWidget(Button.builder(
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"),
                b -> {
                    Carriage25EndFaceEditor.sendUpdate(menu.containerId, buildMarkings());
                    onClose();
                }).bounds(leftPos + imageWidth - 156, by, 70, 20).build());
        addRenderableWidget(Button.builder(
                Component.translatable("gui.cancel"),
                b -> onClose()).bounds(leftPos + imageWidth - 80, by, 68, 20).build());

        setInitialFocus(depotBox);
    }

    private EditBox addField(EditBox previous, String initialValue, int x, int y, int width, String key) {
        return addField(previous, initialValue, x, y, width, key, true);
    }

    private EditBox addField(EditBox previous, String initialValue, int x, int y, int width, String key, boolean xxxHint) {
        String value = previous == null ? initialValue : previous.getValue();
        EditBox box = new EditBox(font, x, y, width, 16, Component.translatable(key));
        box.setMaxLength(Carriage25EndFaceMarkings.MAX_FIELD_LENGTH);
        if (xxxHint) box.setHint(Component.literal(Carriage25EndFaceMarkings.EMPTY_PLACEHOLDER));
        box.setValue(value);
        addRenderableWidget(box);
        return box;
    }

    private Carriage25EndFaceMarkings buildMarkings() {
        String[] dates = new String[Carriage25EndFaceMarkings.REPAIR_ROWS];
        String[] units = new String[Carriage25EndFaceMarkings.REPAIR_ROWS];
        for (int i = 0; i < Carriage25EndFaceMarkings.REPAIR_ROWS; i++) {
            dates[i] = repairDateBoxes[i].getValue();
            units[i] = repairUnitBoxes[i].getValue();
        }
        int color = PanelMarkingColors.parseColor(colorBox.getValue()).orElse(currentColor);
        return new Carriage25EndFaceMarkings(
                depotBox.getValue(),
                capacityBox.getValue(),
                tareBox.getValue(),
                loadBox.getValue(),
                totalLengthBox.getValue(),
                convLengthBox.getValue(),
                endNumberBox.getValue(),
                List.of(dates),
                List.of(units),
                color
        );
    }

    @Override protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xFF23252A);
        graphics.renderOutline(leftPos, topPos, imageWidth, imageHeight, 0xFF6B707B);
        // Divider between left and right columns
        graphics.fill(leftPos + 178, topPos + 24, leftPos + 179, topPos + 174, 0xFF454954);
        // Divider above emblem color bar
        graphics.fill(leftPos + 10, topPos + 176, leftPos + imageWidth - 10, topPos + 177, 0xFF454954);
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);

        // Draw colored swatches over preset buttons
        int cy = topPos + 184;
        int presetX = leftPos + 184;
        for (int i = 0; i < COLOR_PRESETS.length; i++) {
            int sx = presetX + i * 20;
            graphics.fill(sx + 2, cy + 2, sx + 14, cy + 14, 0xFF000000 | COLOR_PRESETS[i]);
            if (currentColor == COLOR_PRESETS[i]) {
                graphics.renderOutline(sx - 1, cy - 1, 18, 18, 0xFFFFFFFF);
            }
        }

        // Draw live tinted railway emblem preview
        int ex = leftPos + 318;
        int ey = topPos + 179;
        graphics.fill(ex - 2, ey - 2, ex + 24, ey + 27, 0xFF343840);
        graphics.renderOutline(ex - 2, ey - 2, 26, 29, 0xFF6B707B);
        float r = ((currentColor >> 16) & 0xFF) / 255f;
        float g = ((currentColor >> 8) & 0xFF) / 255f;
        float b = (currentColor & 0xFF) / 255f;
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(r, g, b, 1f);
        graphics.blit(EMBLEM_TEXTURE, ex, ey, 0f, 0f, 22, 25, 22, 25);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    @Override protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, 12, 9, 0xFFF2F4F8, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.section.params"), 12, 24, 0xFFE86A60, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.section.repairs"), 186, 24, 0xFFE86A60, false);

        int ly = 40;
        int step = 20;
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.depot"), 12, ly, 0xFFD2D6DE, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.capacity"), 12, ly + step, 0xFFD2D6DE, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.tare"), 12, ly + step * 2, 0xFFD2D6DE, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.load"), 12, ly + step * 3, 0xFFD2D6DE, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.total_length"), 12, ly + step * 4, 0xFFD2D6DE, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.conv_length"), 12, ly + step * 5, 0xFFD2D6DE, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.end_number"), 12, ly + step * 6, 0xFFD2D6DE, false);

        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.repair_date"), 206, 35, 0xFFAEB4C0, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.repair_unit"), 300, 35, 0xFFAEB4C0, false);
        for (int i = 0; i < Carriage25EndFaceMarkings.REPAIR_ROWS; i++) {
            graphics.drawString(font, REPAIR_ROW_LABELS[i], 186, 50 + i * step, 0xFFE86A60, false);
        }

        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.emblem_color"), 12, 188, 0xFFD2D6DE, false);
        graphics.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.empty_hint"), 12, 214, 0xFF9AA0AC, false);
    }
}
