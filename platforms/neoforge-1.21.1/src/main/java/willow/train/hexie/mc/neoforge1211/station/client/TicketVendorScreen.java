package willow.train.hexie.mc.neoforge1211.station.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.HashMap;
import java.util.Map;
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
import willow.train.hexie.mc.neoforge1211.base.GuiText;
import willow.train.hexie.mc.neoforge1211.station.TicketVendorMenu;
import willow.train.hexie.station.ticketing.TicketVendorMapController;

/**
 * Thin MC 1.21.1 read-only Ticket Vending Machine map screen delegating all layout, pan/zoom,
 * line filtering, chamfered connection quads, and hit/visibility semantics to {@link TicketVendorMapController}.
 */
public class TicketVendorScreen extends AbstractContainerScreen<TicketVendorMenu> {
    public static final ResourceLocation BG_MAIN = ResourceLocation.parse(TicketVendorMapController.TEX_BG_MAIN);
    public static final ResourceLocation BG_MASK_DOWN = ResourceLocation.parse(TicketVendorMapController.TEX_BG_MASK_DOWN);
    public static final ResourceLocation BG_MASK_UP = ResourceLocation.parse(TicketVendorMapController.TEX_BG_MASK_UP);
    public static final ResourceLocation BG_FRAME = ResourceLocation.parse(TicketVendorMapController.TEX_BG_FRAME);
    public static final ResourceLocation TVM_BUTTON_UP = ResourceLocation.parse(TicketVendorMapController.TEX_TVM_BUTTON_UP);
    public static final ResourceLocation LINE_BTN_UP = ResourceLocation.parse(TicketVendorMapController.TEX_LINE_BUTTON_UP);
    public static final ResourceLocation LINE_BTN_DOWN = ResourceLocation.parse(TicketVendorMapController.TEX_LINE_BUTTON_DOWN);
    public static final ResourceLocation RESET_BTN_UP = ResourceLocation.parse(TicketVendorMapController.TEX_RESET_BUTTON_UP);
    public static final ResourceLocation RESET_BTN_DOWN = ResourceLocation.parse(TicketVendorMapController.TEX_RESET_BUTTON_DOWN);
    public static final ResourceLocation STATION_ICON = ResourceLocation.parse(TicketVendorMapController.TEX_STATION_BUTTON);
    public static final ResourceLocation TRANSFER_ICON = ResourceLocation.parse(TicketVendorMapController.TEX_TRANSFER_STATION_BUTTON);
    public static final ResourceLocation STICKER_TEX = ResourceLocation.parse(TicketVendorMapController.TEX_CONNECTION_STICK);

    private final TicketVendorMapController controller = new TicketVendorMapController();
    private final Map<String, ItemStack> logoCache = new HashMap<>();

    public TicketVendorScreen(TicketVendorMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
    }

    @Override
    protected void init() {
        super.init();
        controller.initLayout(this.width, this.height);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        TicketVendorMapController.ScreenLayout layout = controller.layout();
        int guiLeft = layout.guiLeft();
        int guiTop = layout.guiTop();
        int guiWidth = layout.guiWidth();
        int guiHeight = layout.guiHeight();

        RenderSystem.enableBlend();
        drawTintedTexture(graphics, BG_MASK_DOWN, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);

        controller.updatePointer(mouseX, mouseY);
        for (TicketVendorMapController.TintedRect q : controller.visibleConnectionQuads()) {
            drawTintedTexture(graphics, STICKER_TEX, q.x(), q.y(), q.width(), q.height(), q.rgb());
        }
        for (TicketVendorMapController.VisibleStation st : controller.visibleStations()) {
            ResourceLocation marker = st.interchange() ? TRANSFER_ICON : STATION_ICON;
            if (st.markerSize() > 0) {
                graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
                graphics.blit(marker, st.markerX(), st.markerY(), 0.0f, 0.0f,
                        st.markerSize(), st.markerSize(), st.markerSize(), st.markerSize());
            }
            if (st.itemWidth() > 0 && st.itemHeight() > 0) {
                graphics.pose().pushPose();
                graphics.pose().translate(st.itemX(), st.itemY(), 0.0f);
                graphics.pose().scale(st.itemWidth() / 16.0f, st.itemHeight() / 16.0f, 1.0f);
                graphics.renderItem(resolveLogoItem(st.logoItemId()), 0, 0);
                graphics.pose().popPose();
            }
            drawCenteredScaled(graphics, font, st.name(), st.labelX(), st.labelY(),
                    st.width(), st.labelScale(), st.themeColor());
        }

        RenderSystem.enableBlend();
        for (TicketVendorMapController.LineButtonView lb : controller.lineButtons()) {
            drawTintedTexture(graphics, lb.pressed() ? LINE_BTN_DOWN : LINE_BTN_UP,
                    lb.x(), lb.y(), lb.width(), lb.height(), lb.themeColor());
            drawCenteredScaled(graphics, font, lb.lineName(), lb.x(), lb.y() + lb.height() / 2,
                    lb.width(), TicketVendorMapController.LINE_BUTTON_LABEL_SCALE, lb.textColor());
        }
        drawTintedTexture(graphics, controller.isResetPressed() ? RESET_BTN_DOWN : RESET_BTN_UP,
                layout.resetX(), layout.resetY(), layout.resetW(), layout.resetH(), 0xFFFFFF);

        drawTintedTexture(graphics, BG_MASK_UP, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);
        drawTintedTexture(graphics, BG_MAIN, guiLeft, guiTop, guiWidth, layout.mainBgHeight(), 0xFFFFFF);
        drawTintedTexture(graphics, BG_FRAME, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);
        drawTintedTexture(graphics, TVM_BUTTON_UP, guiLeft, guiTop, guiWidth, guiHeight, 0xFFFFFF);
        RenderSystem.disableBlend();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {}

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        controller.mouseScrolled(mouseX, mouseY, deltaY);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        controller.mouseClicked(mouseX, mouseY);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (controller.isDragging()) {
            controller.updatePointer((int) mouseX, (int) mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        controller.mouseReleased();
        return true;
    }

    private ItemStack resolveLogoItem(String itemId) {
        return logoCache.computeIfAbsent(itemId, key -> {
            ResourceLocation loc = ResourceLocation.tryParse(key);
            if (loc != null && BuiltInRegistries.ITEM.containsKey(loc)) {
                Item item = BuiltInRegistries.ITEM.get(loc);
                if (item != Items.AIR) return item.getDefaultInstance();
            }
            return Items.IRON_INGOT.getDefaultInstance();
        });
    }

    private static void drawTintedTexture(GuiGraphics graphics, ResourceLocation tex,
                                          int x, int y, int width, int height, int rgb) {
        if (width <= 0 || height <= 0) return;
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        graphics.setColor(r, g, b, 1.0f);
        graphics.blit(tex, x, y, 0.0f, 0.0f, width, height, width, height);
        graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    private static void drawCenteredScaled(GuiGraphics graphics, Font font, String text,
                                           int x, int y, int boxWidth, float scale, int color) {
        if (scale <= 0.0f) return;
        int origW = font.width(text);
        int origH = font.lineHeight;
        graphics.pose().pushPose();
        graphics.pose().translate(x + (boxWidth - origW * scale) * 0.5f, y - origH * scale * 0.5f, 0.0f);
        graphics.pose().scale(scale, scale, 1.0f);
        GuiText.draw(graphics, font, text, 0, 0, color);
        graphics.pose().popPose();
    }
}
