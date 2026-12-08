package willow.train.hexie.mc.neoforge1211.signage.client;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.mc.neoforge1211.base.GuiText;
import willow.train.hexie.mc.neoforge1211.base.HexieGuiButton;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.signage.PanelTextMenu;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.PanelTextData;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageProtocol;
import willow.train.hexie.signage.SignageSurfaceEmitter;

/** Live-preview custom exterior {@link PanelTextData} editor with size/X/Y/spacing steppers and 6 font profiles. */
public final class PanelTextScreen extends TextInputScreen<PanelTextMenu> {
    private static final List<String> FONTS = SignTypography.BUILTIN_FONTS;
    private static final String[] SETTINGS = {"size", "x", "y", "spacing"};
    private static final int CONTROL_WIDTH = 212;
    private static final AtomicLong NEXT_PREVIEW_REV = new AtomicLong(1L);

    private final EditBox[] fields = new EditBox[SETTINGS.length];
    private int fontIndex;
    private EditBox line;
    private HexieGuiButton confirm;
    private PanelTextData lastPreviewLabel;
    private long previewRev = NEXT_PREVIEW_REV.incrementAndGet();

    public PanelTextScreen(PanelTextMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.fontIndex = Math.max(0, FONTS.indexOf(menu.initialData.fontId()));
        this.imageWidth = 212;
        this.imageHeight = 170;
    }

    @Override
    protected void init() {
        String text = line == null ? menu.initialData.text() : line.getValue();
        imageWidth = Math.min(440, width - 12);
        super.init();
        line = new EditBox(font, leftPos, topPos + 14, CONTROL_WIDTH, 18, title);
        line.setMaxLength(128);
        line.setFilter(value -> value.codePointCount(0, value.length()) <= PanelTextData.MAX_TEXT_LENGTH);
        line.setValue(text);
        addRenderableWidget(line);

        for (int i = 0; i < SETTINGS.length; i++) {
            int row = i;
            int y = topPos + 38 + i * 21;
            boolean editable = !menu.contentOnly() || i == 0 || i == 3;
            addRenderableWidget(new HexieGuiButton(leftPos + 108, y, 20, 18, Component.literal("−"), b -> step(row, -1))).active = editable;
            addRenderableWidget(new HexieGuiButton(leftPos + CONTROL_WIDTH - 20, y, 20, 18, Component.literal("+"), b -> step(row, 1))).active = editable;
            String value = fields[i] == null ? initialValue(i) : fields[i].getValue();
            fields[i] = new EditBox(font, leftPos + 130, y, 60, 18,
                    Component.translatable("gui.hexie.panel_text." + SETTINGS[i]));
            fields[i].setValue(value);
            fields[i].setEditable(editable);
            fields[i].active = editable;
            addRenderableWidget(fields[i]);
        }

        addRenderableWidget(new HexieGuiButton(leftPos + 68, topPos + 123, CONTROL_WIDTH - 68, 18, fontName(), b -> {
            fontIndex = (fontIndex + 1) % FONTS.size();
            b.setMessage(fontName());
        }));
        confirm = addRenderableWidget(new HexieGuiButton(leftPos, topPos + 150, 100, 18,
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"), b -> {
                    PanelTextData label = draft();
                    if (label != null) {
                        SignageProtocol.sendPanelText(HexieCore.network(),
                                new SignageProtocol.PanelTextSubmit(menu.containerId, menu.targetRef(), menu.slot, label));
                        onClose();
                    }
                }));
        addRenderableWidget(new HexieGuiButton(leftPos + 112, topPos + 150, 100, 18,
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel"), b -> onClose()));

        for (EditBox field : fields) field.setResponder(value -> confirm.active = draft() != null);
        line.setResponder(value -> confirm.active = draft() != null);
        confirm.active = draft() != null;
        setInitialFocus(line);
    }

    private Component fontName() {
        return Component.translatable("gui.hexie.panel_text.font." + FONTS.get(fontIndex).split(":")[1]);
    }

    private String initialValue(int row) {
        return switch (row) {
            case 0 -> Float.toString(menu.initialData.size());
            case 1 -> Double.toString(menu.initialData.x() / 4d);
            case 2 -> Double.toString(menu.initialData.y() / 4d);
            default -> Integer.toString(menu.initialData.spacing());
        };
    }

    private void step(int row, int delta) {
        double value;
        try {
            value = Double.parseDouble(fields[row].getValue());
        } catch (NumberFormatException ignored) {
            value = Double.parseDouble(initialValue(row));
        }
        double next = value + delta * (row == 3 ? 1d : 0.25d);
        if (Double.isFinite(next) && (row != 0 || next > 0d)) {
            fields[row].setValue(BigDecimal.valueOf(next).stripTrailingZeros().toString());
        }
    }

    private PanelTextData draft() {
        try {
            if (menu.contentOnly() && line.getValue().isBlank()) return null;
            float size = Float.parseFloat(fields[0].getValue());
            if (!Float.isFinite(size) || size <= 0f) return null;
            int x = menu.contentOnly() ? menu.initialData.x() : quarterUnits(fields[1].getValue());
            int y = menu.contentOnly() ? menu.initialData.y() : quarterUnits(fields[2].getValue());
            int spacing = new BigDecimal(fields[3].getValue()).intValueExact();
            return new PanelTextData(line.getValue(), FONTS.get(fontIndex), size, menu.initialData.color(), x, y, spacing);
        } catch (NumberFormatException | ArithmeticException ignored) {
            return null;
        }
    }

    private static int quarterUnits(String value) {
        return new BigDecimal(value).multiply(BigDecimal.valueOf(4)).intValueExact();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float tick, int mouseX, int mouseY) {
        if (!(menu.panelState.getBlock() instanceof VehicleMarkingSurface panel)) return;
        var consumer = HexieNeoForgeClientInit.renderConsumer();
        if (consumer == null) return;
        var state = menu.panelState.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? menu.panelState.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                : menu.panelState;
        var bounds = panel.markingBounds(state);
        int left = leftPos + CONTROL_WIDTH + 8, right = leftPos + imageWidth;
        int top = topPos + 14, bottom = topPos + imageHeight;
        int vpW = right - left, vpH = bottom - top;
        if (vpW <= 4 || vpH <= 4) return;

        PanelTextData label = draft();
        if (!Objects.equals(label, lastPreviewLabel)) {
            lastPreviewLabel = label;
            previewRev = NEXT_PREVIEW_REV.incrementAndGet();
        }
        String geomKey = consumer.registerBlockStateGeometry(state);
        AABB coreBounds = new AABB(bounds.minX, bounds.minY, bounds.minZ, bounds.maxX, bounds.maxY, bounds.maxZ);
        PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(
                BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
        Viewport3DRequest req = SignageSurfaceEmitter.buildPanelTextPreviewViewport(
                "panel_text_preview", geomKey, coreBounds, menu.slot,
                profile, label, previewRev, vpW, vpH);
        graphics.flush();
        HexieCore.renderer().renderGuiViewport(req, left, top, vpW, vpH);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        GuiText.draw(graphics, font, title, 0, 1, 0xFFFFFF);
        for (int i = 0; i < SETTINGS.length; i++) {
            GuiText.draw(graphics, font, Component.translatable("gui.hexie.panel_text." + SETTINGS[i]), 0, 43 + i * 21, 0xFFFFFF);
        }
        GuiText.draw(graphics, font, Component.translatable("gui.hexie.panel_text.font"), 0, 128, 0xFFFFFF);
    }
}
