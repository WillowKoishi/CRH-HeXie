package willow.train.hexie.ui.screens.widget;

import com.mojang.blaze3d.systems.RenderSystem;
import java.time.Duration;
import javax.annotation.Nullable;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.core.HexieConstants;

/**
 * 18x18 creative sidebar icon button matching vanilla inventory slot dimensions while using
 * HeXie's own custom button asset and custom 16x16 pixel-art icons (with item fallback).
 * Supports two visual modes:
 * <ul>
 *   <li>Standard sidebar button: HeXie custom 18x18 beveled tile with hover tooltip &amp; selection highlight.</li>
 *   <li>Raised/sunken toggle switch ({@link #setSwitchStyle(boolean)}): 3D beveled switch that
 *       floats up with a gentle breathing highlight when collapsed (parts list/sidebar hidden)
 *       and sinks into a lit recess when expanded.</li>
 * </ul>
 */
public class ItemIconButton extends Button {
    public static final int SLOT_SIZE = 18;
    public static final ResourceLocation BUTTON_ICON =
            ResourceLocation.fromNamespaceAndPath(HexieConstants.MOD_ID, "textures/gui/button_background.png");

    private boolean toggled = false;
    private boolean switchStyle = false;
    private boolean tooltipSuppressed = false;
    private float animOffsetX = 0.0F;
    private float animScale = 1.0F;
    private int clipRightX = -1;
    private Component label = Component.empty();
    @Nullable
    private ResourceLocation iconTexture;
    private ItemStack icon = ItemStack.EMPTY;

    public ItemIconButton(
            int pX,
            int pY,
            Component message,
            ItemStack icon,
            OnPress pOnPress) {
        super(pX, pY, SLOT_SIZE, SLOT_SIZE, message, pOnPress);
        setTooltipDelay(Duration.ZERO);
        setEntry(message, null, icon);
    }

    public ItemIconButton(
            int pX,
            int pY,
            Component message,
            ItemStack icon,
            OnPress pOnPress,
            int ignoredXOffset,
            int ignoredYOffset) {
        this(pX, pY, message, icon, pOnPress);
    }

    public void setSwitchStyle(boolean switchStyle) {
        this.switchStyle = switchStyle;
    }

    public void setEntry(Component message, ItemStack icon) {
        setEntry(message, null, icon);
    }

    public void setEntry(Component message, @Nullable ResourceLocation iconTexture, ItemStack fallbackIcon) {
        Component safeMsg = message == null ? Component.empty() : message;
        if (!safeMsg.equals(this.label)) {
            this.label = safeMsg;
            setMessage(safeMsg);
            updateTooltipState();
        }
        this.iconTexture = iconTexture;
        this.icon = fallbackIcon == null ? ItemStack.EMPTY : fallbackIcon;
    }

    public void setTooltipSuppressed(boolean suppressed) {
        if (this.tooltipSuppressed != suppressed) {
            this.tooltipSuppressed = suppressed;
            updateTooltipState();
        }
    }

    private void updateTooltipState() {
        setTooltip(this.tooltipSuppressed || this.label.getString().isEmpty()
                ? null
                : Tooltip.create(this.label));
    }

    /**
     * Configures optional pop-out/collapse animation transform and horizontal scissor clip.
     * Pass {@code clipRightX < 0} (or call {@link #clearAnimationState()}) in steady state so
     * no scissor is applied and the 1px left selection accent bar renders unclipped.
     */
    public void setAnimationState(float offsetX, float scale, float alpha, int clipRightX) {
        this.animOffsetX = offsetX;
        this.animScale = scale;
        this.alpha = Mth.clamp(alpha, 0.0F, 1.0F);
        this.clipRightX = clipRightX;
    }

    public void clearAnimationState() {
        this.animOffsetX = 0.0F;
        this.animScale = 1.0F;
        this.alpha = 1.0F;
        this.clipRightX = -1;
    }

    public void setToggled(boolean toggled) {
        this.toggled = toggled;
    }

    public void toggle() {
        this.toggled = true;
    }

    public void reset() {
        this.toggled = false;
    }

    @Override
    public void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTicks) {
        if (!visible || this.alpha <= 0.01F) {
            return;
        }
        int x = getX();
        int y = getY();
        boolean hovered = this.active && isHovered();
        boolean clipped = this.clipRightX >= 0;
        if (clipped) {
            if (this.clipRightX <= 0) {
                return;
            }
            int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
            gui.enableScissor(0, 0, this.clipRightX, screenH);
        }

        boolean transformed = Math.abs(this.animOffsetX) > 1.0E-3F || Math.abs(this.animScale - 1.0F) > 1.0E-4F;
        if (transformed) {
            gui.pose().pushPose();
            float centerX = x + SLOT_SIZE * 0.5F;
            float centerY = y + SLOT_SIZE * 0.5F;
            gui.pose().translate(centerX + this.animOffsetX, centerY, 0.0F);
            gui.pose().scale(this.animScale, this.animScale, this.animScale);
            gui.pose().translate(-centerX, -centerY, 0.0F);
        }

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, this.alpha);

        if (switchStyle) {
            renderSwitchButton(gui, x, y, hovered);
        } else {
            renderSlotButton(gui, x, y, hovered);
        }

        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        if (transformed) {
            gui.flush();
            gui.pose().popPose();
        }
        if (clipped) {
            gui.disableScissor();
        }
    }

    private void renderSlotButton(GuiGraphics gui, int x, int y, boolean hovered) {
        // Render HeXie's own custom button_background.png scaled cleanly to vanilla 18x18 slot size.
        if (toggled) {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, this.alpha);
        } else if (hovered) {
            RenderSystem.setShaderColor(0.92F, 0.94F, 0.98F, this.alpha);
        } else {
            RenderSystem.setShaderColor(0.74F, 0.76F, 0.80F, this.alpha);
        }
        gui.blit(BUTTON_ICON, x, y, 0.0F, 0.0F, SLOT_SIZE, SLOT_SIZE, SLOT_SIZE, SLOT_SIZE);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, this.alpha);

        if (toggled) {
            // Crisp selection highlight: translucent blue glow + bright frame + left accent bar
            gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, withAlpha(0x484699FF));
            drawOutline(gui, x, y, SLOT_SIZE, SLOT_SIZE, withAlpha(0xFF5EB8FF));
            gui.fill(x - 1, y + 1, x + 1, y + SLOT_SIZE - 1, withAlpha(0xFFAEE2FF));
        } else {
            drawOutline(gui, x, y, SLOT_SIZE, SLOT_SIZE, withAlpha(hovered ? 0xFFAAD6FF : 0x88323842));
        }

        // Flush buffered gui.fill layers before immediate gui.blit icon so the icon stays on top.
        gui.flush();
        renderIcon(gui, x + 1, y + 1, 1.0F);

        if (hovered) {
            gui.pose().pushPose();
            gui.pose().translate(0.0F, 0.0F, 200.0F);
            gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, withAlpha(toggled ? 0x2EFFFFFF : 0x4CFFFFFF));
            gui.pose().popPose();
        }
    }

    private int withAlpha(int argb) {
        if (this.alpha >= 0.999F) {
            return argb;
        }
        int a = Mth.clamp(Math.round(((argb >>> 24) & 0xFF) * this.alpha), 0, 255);
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    private void renderSwitchButton(GuiGraphics gui, int x, int y, boolean hovered) {
        if (toggled) {
            // Sunken / pressed-in state: expanded (steady, no breathing)
            gui.fill(x, y, x + SLOT_SIZE, y + SLOT_SIZE, 0xFF18212C);
            gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, 0xFF283A4E);
            // Recessed top/left inner shadow
            gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + 2, 0xFF141D28);
            gui.fill(x + 1, y + 1, x + 2, y + SLOT_SIZE - 1, 0xFF141D28);
            // Subtle inner bottom/right rim light
            gui.fill(x + 1, y + SLOT_SIZE - 2, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, 0xFF547292);
            gui.fill(x + SLOT_SIZE - 2, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, 0xFF45607D);

            // Flush recessed housing before immediate icon blit so the icon renders cleanly on top.
            gui.flush();
            renderIcon(gui, x + 1, y + 1, 0.94F);

            // Steady active cyan indicator bar on the main-panel side (right edge) of recessed switch
            gui.fill(x + SLOT_SIZE - 1, y + 3, x + SLOT_SIZE + 1, y + SLOT_SIZE - 3, 0xFF5AD2FF);

            if (hovered) {
                gui.pose().pushPose();
                gui.pose().translate(0.0F, 0.0F, 200.0F);
                gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, 0x28FFFFFF);
                gui.pose().popPose();
            }
            return;
        }

        // Raised / floating state: collapsed -> smooth breathing float, glow & icon pulse
        double phase = (Util.getMillis() / 1000.0) * (Math.PI * 2.0 / 2.2);
        float rawBreath = (float) (0.5 - 0.5 * Math.cos(phase));
        float breath = rawBreath * rawBreath * (3.0F - 2.0F * rawBreath);
        float lift = -0.5F - 1.0F * breath;

        // Grounded cast shadow beneath the floating button (softens slightly as button floats higher)
        int shadowAlpha = Mth.clamp(Math.round(108.0F - 36.0F * breath), 0, 255);
        gui.fill(x + 2, y + SLOT_SIZE - 1, x + SLOT_SIZE - 2, y + SLOT_SIZE + 1, shadowAlpha << 24);

        gui.pose().pushPose();
        gui.pose().translate(0.0F, lift, 0.0F);

        // Rounded 1px breathing cyan outer halo (omits outer corners, stays clear of guiLeft)
        int haloAlpha = Mth.clamp(Math.round(24.0F + 200.0F * breath), 0, 255);
        int haloColor = (haloAlpha << 24) | 0x5CE0FF;
        gui.fill(x + 1, y - 1, x + SLOT_SIZE - 1, y, haloColor);
        gui.fill(x + 1, y + SLOT_SIZE, x + SLOT_SIZE - 1, y + SLOT_SIZE + 1, haloColor);
        gui.fill(x - 1, y + 1, x, y + SLOT_SIZE - 1, haloColor);
        gui.fill(x + SLOT_SIZE, y + 1, x + SLOT_SIZE + 1, y + SLOT_SIZE - 1, haloColor);

        // Raised 3D beveled cap with high-contrast slate-blue face so the cyan/white icon pops
        int borderColor = hovered ? 0xFF9BEBFF : lerpArgb(0xFF2B3B4E, 0xFF6CE0FF, breath);
        gui.fill(x, y, x + SLOT_SIZE, y + SLOT_SIZE, borderColor);

        int faceColor = hovered ? 0xFF537494 : lerpArgb(0xFF394D65, 0xFF4B6E91, breath);
        gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, faceColor);

        // Raised top/left specular bevel
        int topBevel = lerpArgb(0xFF8BB0D2, 0xFFCFF6FF, breath);
        int leftBevel = lerpArgb(0xFF799EC0, 0xFFAEE8FF, breath);
        gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + 2, topBevel);
        gui.fill(x + 1, y + 1, x + 2, y + SLOT_SIZE - 1, leftBevel);

        // Raised bottom/right bevel shadow
        int bottomBevel = lerpArgb(0xFF1F2D3D, 0xFF2A5476, breath);
        int rightBevel = lerpArgb(0xFF263648, 0xFF346286, breath);
        gui.fill(x + 1, y + SLOT_SIZE - 2, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, bottomBevel);
        gui.fill(x + SLOT_SIZE - 2, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, rightBevel);

        // Flush shadow, halo, and raised cap BEFORE immediate icon blit so icon renders on top!
        gui.flush();

        // Breathing 16x16 icon: gentle scale pulse + smooth brightness breath
        float iconScale = 0.95F + 0.10F * breath;
        float iconBrightness = 0.78F + 0.22F * breath;
        gui.pose().pushPose();
        gui.pose().translate(x + SLOT_SIZE * 0.5F, y + SLOT_SIZE * 0.5F, 0.0F);
        gui.pose().scale(iconScale, iconScale, iconScale);
        gui.pose().translate(-8.0F, -8.0F, 0.0F);
        renderIcon(gui, 0, 0, iconBrightness);
        gui.pose().popPose();

        if (hovered) {
            gui.pose().pushPose();
            gui.pose().translate(0.0F, 0.0F, 200.0F);
            gui.fill(x + 1, y + 1, x + SLOT_SIZE - 1, y + SLOT_SIZE - 1, 0x2EFFFFFF);
            gui.pose().popPose();
        }
        gui.pose().popPose();
    }

    private void renderIcon(GuiGraphics gui, int iconX, int iconY, float brightness) {
        if (iconTexture != null) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(brightness, brightness, Math.min(1.0F, brightness * 1.04F), this.alpha);
            gui.blit(iconTexture, iconX, iconY, 0.0F, 0.0F, 16, 16, 16, 16);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, this.alpha);
        } else if (!icon.isEmpty()) {
            gui.renderFakeItem(icon, iconX, iconY);
        }
    }

    private static int lerpArgb(int from, int to, float t) {
        int a = Mth.clamp(Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t), 0, 255);
        int r = Mth.clamp(Math.round(((from >>> 16) & 0xFF) + (((to >>> 16) & 0xFF) - ((from >>> 16) & 0xFF)) * t), 0, 255);
        int g = Mth.clamp(Math.round(((from >>> 8) & 0xFF) + (((to >>> 8) & 0xFF) - ((from >>> 8) & 0xFF)) * t), 0, 255);
        int b = Mth.clamp(Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t), 0, 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static void drawOutline(GuiGraphics gui, int x, int y, int w, int h, int color) {
        gui.fill(x, y, x + w, y + 1, color);
        gui.fill(x, y + h - 1, x + w, y + h, color);
        gui.fill(x, y + 1, x + 1, y + h - 1, color);
        gui.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }
}
