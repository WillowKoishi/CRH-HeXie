package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.carrier.MediaMotion;

/** One drive per screen. The moving tray, status preview and slot share one sampled frame. */
final class DriveMediaAnimation {
    private static final ResourceLocation ATLAS =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/media_tray.png");
    private int variant = -1;
    private boolean present;
    private long insertedAt, ejectedAt;
    private float travelAtEject;
    private int frame, step;

    boolean present() {
        return present;
    }

    void observe(ItemStack stack) {
        int next = stack == null || stack.isEmpty() ? -1 : NeoForgeMediaItemCodec.variant(stack);
        if (next >= 0) {
            if (!present || (next >= 128) != (variant >= 128)) insertedAt = Util.getMillis();
            variant = next;
        } else if (present) {
            // Keep the previous colours until ejection finishes, even on immediate removal.
            ejectedAt = Util.getMillis();
            travelAtEject = MediaMotion.slide(ejectedAt - insertedAt);
        }
        present = next >= 0;
    }

    void sample() {
        long now = Util.getMillis();
        frame = MediaMotion.tableFrame(now - insertedAt);
        float travel = present ? MediaMotion.slide(now - insertedAt)
                : travelAtEject * (1 - MediaMotion.slide(now - ejectedAt));
        step = Math.round(2 * travel);
    }

    void draw(GuiGraphics gui, int x, int y, int size) {
        if (variant < 0) return;
        boolean disc = variant >= 128;
        int accent = (variant >> 5) & 3;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        layer(gui, x, y, size, (disc ? 32 : 0) + (variant & 31));
        layer(gui, x, y, size, (disc ? 74 + accent * MediaMotion.FRAMES : 64) + frame);
        layer(gui, x, y, size, 114 + step * 12 + (disc ? 4 + (variant & 7) : accent));
    }

    private static void layer(GuiGraphics gui, int x, int y, int size, int tile) {
        gui.blit(ATLAS, x, y, size, size, tile % 16 * 16f, tile / 16 * 16f, 16, 16, 256, 160);
    }
}
