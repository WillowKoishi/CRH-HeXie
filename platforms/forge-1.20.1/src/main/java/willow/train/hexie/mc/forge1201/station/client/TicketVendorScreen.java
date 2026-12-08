package willow.train.hexie.mc.forge1201.station.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.GuiText;
import willow.train.hexie.mc.forge1201.station.TicketVendorMenu;
import willow.train.hexie.station.ticketing.TicketSystem;

/**
 * Ticket Vending Machine map screen strictly matching original {@code H:\hexie}
 * {@code TicketVendorScreen}: Guangzhou Metro Line 1 &amp; 2 map view with pan/zoom, line filter, and reset.
 */
public class TicketVendorScreen extends AbstractContainerScreen<TicketVendorMenu> {
    public static final ResourceLocation BG_MAIN = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/main.png");
    public static final ResourceLocation BG_MASK_DOWN = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/blank.png");
    public static final ResourceLocation BG_MASK_UP = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/upper_mask.png");
    public static final ResourceLocation BG_FRAME = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/edge.png");
    public static final ResourceLocation TVM_BUTTON_UP = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/button_up.png");
    public static final ResourceLocation LINE_BTN_UP = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/line_button_up.png");
    public static final ResourceLocation LINE_BTN_DOWN = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/line_button_down.png");
    public static final ResourceLocation RESET_BTN_UP = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/reset_button_up.png");
    public static final ResourceLocation RESET_BTN_DOWN = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/tvm/reset_button_down.png");
    public static final ResourceLocation STATION_ICON = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/station_button.png");
    public static final ResourceLocation TRANSFER_ICON = new ResourceLocation(HexieCore.MOD_ID, "textures/gui/transfer_station_button.png");
    public static final ResourceLocation STICKER_TEX = new ResourceLocation(HexieCore.MOD_ID, "textures/laquered_board/stick.png");

    private final TicketSystem.StationLineMap lineMap = TicketSystem.StationLineMap.defaultGuangzhouMap();
    private final List<LineButtonRect> lineButtons = new ArrayList<>();
    private final List<StationNode> stationNodes = new ArrayList<>();
    private final List<EdgeSegment> edges = new ArrayList<>();

    private int guiLeft, guiTop, guiWidth;
    private int mapX, mapY, mapW, mapH;
    private int resetX, resetY, resetW, resetH;
    private boolean resetPressed;
    private boolean dragging;
    private int dragLastX, dragLastY;
    private float panX, panY;
    private float zoom = 1.0f;

    private Long chosenLineId;

    private static final class LineButtonRect {
        final TicketSystem.StationLineMap.Line line;
        final int x, y, w, h;
        boolean pressed;

        LineButtonRect(TicketSystem.StationLineMap.Line line, int x, int y, int w, int h) {
            this.line = line;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        boolean hit(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private static final class StationNode {
        final TicketSystem.StationLineMap.Station station;
        final ItemStack icon;
        final int primaryColor;

        StationNode(TicketSystem.StationLineMap.Station station, ItemStack icon, int primaryColor) {
            this.station = station;
            this.icon = icon;
            this.primaryColor = primaryColor;
        }
    }

    private static final class EdgeSegment {
        final TicketSystem.StationLineMap.Station a;
        final TicketSystem.StationLineMap.Station b;
        final long lineId;
        final int colorRgb;
        final int lineWidth;
        int tactics;

        EdgeSegment(TicketSystem.StationLineMap.Station a, TicketSystem.StationLineMap.Station b,
                    long lineId, int colorRgb, int lineWidth, int tactics) {
            this.a = a;
            this.b = b;
            this.lineId = lineId;
            this.colorRgb = colorRgb;
            this.lineWidth = lineWidth;
            this.tactics = tactics;
        }
    }

    public TicketVendorScreen(TicketVendorMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
    }

    @Override
    protected void init() {
        super.init();
        float proportion = 0.5f;
        guiLeft = (int) (0.1 * this.width);
        guiTop = (int) (0.1 * this.height);
        guiWidth = (int) (0.8 * this.width);
        int guiHeight = (int) (proportion * guiWidth);

        mapX = guiLeft + (int) (0.0933 * guiWidth) - 10;
        mapY = guiTop + (int) (0.2067 * guiHeight) - 10;
        mapW = (int) (0.4233 * guiWidth) + 20;
        mapH = (int) (0.6733 * guiHeight) + 20;

        resetX = guiLeft + (int) (0.1067 * guiWidth);
        resetY = guiTop + (int) (0.81 * guiHeight);
        resetW = Math.max(12, (int) (0.03 * guiWidth));
        resetH = Math.max(12, (int) (0.03 * guiWidth * 10.0 / 9.0));

        lineButtons.clear();
        int counter = 0;
        for (TicketSystem.StationLineMap.Line line : lineMap.lines()) {
            lineButtons.add(new LineButtonRect(
                    line,
                    guiLeft + (int) (0.1067 * guiWidth),
                    guiTop + (int) (0.2667 * guiHeight) + counter * (int) (0.105 * guiWidth / 3.0),
                    Math.max(36, (int) (0.1 * guiWidth)),
                    Math.max(12, (int) (0.1 * guiWidth / 3.0))));
            counter++;
        }

        stationNodes.clear();
        for (TicketSystem.StationLineMap.Station s : lineMap.stations()) {
            int color = 0xFFFFFF;
            if (!s.lineIds().isEmpty()) {
                color = lineMap.line(s.lineIds().get(0)).map(TicketSystem.StationLineMap.Line::colorRgb).orElse(0xFFFFFF);
            }
            stationNodes.add(new StationNode(s, resolveLogoItem(s.logoItemId()), color));
        }

        edges.clear();
        for (TicketSystem.StationLineMap.Connection c : lineMap.connections()) {
            var sa = lineMap.station(c.fromStationId());
            var sb = lineMap.station(c.toStationId());
            if (sa.isEmpty() || sb.isEmpty()) continue;
            int color = lineMap.line(c.lineId()).map(TicketSystem.StationLineMap.Line::colorRgb).orElse(0xFFFFFF);
            edges.add(new EdgeSegment(sa.get(), sb.get(), c.lineId(), color, c.lineWidth(), c.tactics()));
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        float proportion = 0.5f;
        int guiHeight = (int) (proportion * guiWidth);

        RenderSystem.enableBlend();
        drawTintedTexture(graphics, BG_MASK_DOWN, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);

        // Clip map viewport cleanly
        graphics.flush();
        graphics.enableScissor(mapX, mapY, mapX + mapW, mapY + mapH);
        renderMapEdges(graphics);
        renderMapStations(graphics);
        graphics.flush();
        graphics.disableScissor();

        // Line filter buttons & reset button
        for (LineButtonRect lb : lineButtons) {
            drawTintedTexture(graphics, lb.pressed ? LINE_BTN_DOWN : LINE_BTN_UP, lb.x, lb.y, lb.w, lb.h, lb.line.colorRgb());
            int textColor = (chosenLineId != null && chosenLineId.equals(lb.line.lineId())) ? 0xFFFFFF : 0x1A1A1A;
            drawCenteredScaled(graphics, font, lb.line.name(), lb.x, lb.y + lb.h / 2, lb.w, 0.7f, textColor);
        }
        drawTintedTexture(graphics, resetPressed ? RESET_BTN_DOWN : RESET_BTN_UP, resetX, resetY, resetW, resetH, 0xFFFFFF);

        // TVM bezel overlays
        drawTintedTexture(graphics, BG_MASK_UP, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);
        drawTintedTexture(graphics, BG_MAIN, guiLeft, guiTop, guiWidth, (int) (guiHeight * 16.0 / 15.0), 0xFFFFFF);
        drawTintedTexture(graphics, BG_FRAME, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);
        drawTintedTexture(graphics, TVM_BUTTON_UP, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {}

    private int screenX(int worldX) {
        return mapX + Math.round((worldX + panX) * zoom) - Math.round((zoom - 1.0f) * (mapW * 0.5f));
    }

    private int screenY(int worldY) {
        return mapY + Math.round((worldY + panY) * zoom) - Math.round((zoom - 1.0f) * (mapH * 0.5f));
    }

    private void renderMapEdges(GuiGraphics graphics) {
        for (EdgeSegment edge : edges) {
            if (chosenLineId != null && edge.lineId != chosenLineId) continue;
            int x1 = screenX(edge.a.mapX());
            int y1 = screenY(edge.a.mapY());
            int x2 = screenX(edge.b.mapX());
            int y2 = screenY(edge.b.mapY());
            if (x1 == x2 && y1 == y2) continue;
            appendConnectionSegment(graphics, x1, y1, x2, y2, edge.lineWidth, edge.tactics, edge.colorRgb);
        }
    }

    private void renderMapStations(GuiGraphics graphics) {
        for (StationNode node : stationNodes) {
            if (chosenLineId != null && !node.station.lineIds().contains(chosenLineId)) continue;
            float s = node.station.scale() * zoom;
            int cx = screenX(node.station.mapX());
            int cy = screenY(node.station.mapY());
            int size = Math.max(8, Math.round(40 * s));
            int sx = cx - size / 2;
            int sy = cy - size / 2;

            ResourceLocation bg = node.station.interchange() ? TRANSFER_ICON : STATION_ICON;
            int markerSize = Math.max(4, size / 2);
            graphics.setColor(1f, 1f, 1f, 1f);
            graphics.blit(bg, sx + size / 4, sy + size / 4, 0f, 0f, markerSize, markerSize, markerSize, markerSize);

            float itemScale = node.station.interchange() ? 0.25f : 0.3f;
            float itemOffset = (1f - itemScale) / 2f;
            int iw = Math.max(4, Math.round(itemScale * size));
            graphics.pose().pushPose();
            graphics.pose().translate(sx + Math.round(itemOffset * size), sy + Math.round(itemOffset * size), 0);
            graphics.pose().scale(iw / 16.0f, iw / 16.0f, 1.0f);
            graphics.renderItem(node.icon, 0, 0);
            graphics.pose().popPose();

            drawCenteredScaled(graphics, font, node.station.name(), sx, sy + (int) Math.round(0.85 * size),
                    size, 0.8f * s, node.primaryColor);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaY) {
        if (inMap(mouseX, mouseY)) {
            zoom = Math.max(0.2f, Math.min(5.0f, zoom + (float) (0.05 * deltaY)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, deltaY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mouseX >= resetX && mouseX <= resetX + resetW && mouseY >= resetY && mouseY <= resetY + resetH) {
            resetPressed = true;
            chosenLineId = null;
            panX = 0f;
            panY = 0f;
            zoom = 1.0f;
            return true;
        }
        for (LineButtonRect lb : lineButtons) {
            if (lb.hit(mouseX, mouseY)) {
                lb.pressed = true;
                chosenLineId = lb.line.lineId();
                return true;
            }
        }
        if (inMap(mouseX, mouseY)) {
            dragging = true;
            dragLastX = (int) mouseX;
            dragLastY = (int) mouseY;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging && inMap(mouseX, mouseY)) {
            panX += (float) ((mouseX - dragLastX) / zoom);
            panY += (float) ((mouseY - dragLastY) / zoom);
            dragLastX = (int) mouseX;
            dragLastY = (int) mouseY;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragging = false;
        resetPressed = false;
        for (LineButtonRect lb : lineButtons) lb.pressed = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private boolean inMap(double mx, double my) {
        return mx >= mapX && mx <= mapX + mapW && my >= mapY && my <= mapY + mapH;
    }

    private static ItemStack resolveLogoItem(String itemId) {
        ResourceLocation loc = ResourceLocation.tryParse(itemId);
        if (loc != null && BuiltInRegistries.ITEM.containsKey(loc)) {
            Item item = BuiltInRegistries.ITEM.get(loc);
            if (item != Items.AIR) return item.getDefaultInstance();
        }
        return Items.IRON_INGOT.getDefaultInstance();
    }

    private static void drawTintedTexture(GuiGraphics graphics, ResourceLocation tex, int x, int y, int w, int h, int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        graphics.setColor(r, g, b, 1.0f);
        graphics.blit(tex, x, y, 0f, 0f, w, h, w, h);
        graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    private static void drawCenteredScaled(GuiGraphics graphics, Font font, String text, int x, int y,
                                           int boxWidth, float scale, int color) {
        if (scale <= 0.05f) return;
        int origW = font.width(text);
        int origH = font.lineHeight;
        graphics.pose().pushPose();
        graphics.pose().translate(x + (boxWidth - origW * scale) * 0.5f, y - origH * scale * 0.5f, 0);
        graphics.pose().scale(scale, scale, 1.0f);
        GuiText.draw(graphics, font, text, 0, 0, color);
        graphics.pose().popPose();
    }

    private static void appendConnectionSegment(GuiGraphics graphics, int x1, int y1, int x2, int y2,
                                                int lineWidth, int tactics, int rgb) {
        int dx = x2 - x1;
        int dy = y2 - y1;
        int half = Math.max(1, lineWidth / 2);
        int argb = 0xFF000000 | (rgb & 0xFFFFFF);
        if (dx != 0 && dy != 0) {
            int stepXY = (int) (Math.min(Math.abs(dx), Math.abs(dy)) * 0.2f);
            int sdx = Integer.signum(dx);
            int sdy = Integer.signum(dy);
            int ax1 = tactics == 1 ? x2 - sdx * stepXY : x1;
            int ay1 = tactics == 1 ? y1 : y2 - sdy * stepXY;
            int ax2 = tactics == 1 ? x2 : x1 + sdx * stepXY;
            int ay2 = tactics == 1 ? y1 + sdy * stepXY : y2;

            if (x1 == ax1) appendQuad(graphics, x1 - half, Math.min(y1, ay1), lineWidth, Math.abs(ay1 - y1), argb);
            if (y1 == ay1) appendQuad(graphics, Math.min(x1, ax1), y1 - half, Math.abs(ax1 - x1), lineWidth, argb);
            for (int i = 0; i <= stepXY; i++) {
                appendQuad(graphics, ax1 - half + i * sdx, ay1 - half + i * sdy, lineWidth, lineWidth, argb);
            }
            if (x2 == ax2) appendQuad(graphics, x2 - half, Math.min(y2, ay2), lineWidth, Math.abs(y2 - ay2), argb);
            if (y2 == ay2) appendQuad(graphics, Math.min(x2, ax2), y2 - half, Math.abs(x2 - ax2), lineWidth, argb);
        } else if (x1 == x2) {
            appendQuad(graphics, x1 - half, Math.min(y1, y2), lineWidth, Math.abs(y2 - y1), argb);
        } else if (y1 == y2) {
            appendQuad(graphics, Math.min(x1, x2), y1 - half, Math.abs(x1 - x2), lineWidth, argb);
        }
    }

    private static void appendQuad(GuiGraphics graphics, int x, int y, int w, int h, int argb) {
        if (w <= 0 || h <= 0) return;
        graphics.fill(x, y, x + w, y + h, argb);
    }
}
