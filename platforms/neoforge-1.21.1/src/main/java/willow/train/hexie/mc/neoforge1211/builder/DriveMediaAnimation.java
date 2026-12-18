package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.carrier.MediaMotion;

/** One drive per screen. The moving tray, status preview and slot share one sampled frame. */
final class DriveMediaAnimation {
    private static final ResourceLocation ATLAS =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/media_tray.png");
    private static final long ERROR_DURATION_MS = 3800L;

    enum Style {
        CLASSIC(30, 28, 22, 14, 96, 76),
        OS_7(26, 24, 18, 12, 82, 114);

        final int insertOffset, ejectOffset, rejectOffset, bounce, rejectU, rejectV;

        Style(int insertOffset, int ejectOffset, int rejectOffset, int bounce, int rejectU, int rejectV) {
            this.insertOffset = insertOffset;
            this.ejectOffset = ejectOffset;
            this.rejectOffset = rejectOffset;
            this.bounce = bounce;
            this.rejectU = rejectU;
            this.rejectV = rejectV;
        }
    }

    enum Mode {
        IDLE(0), INSERTING(460), EJECTING(460), REJECTING(380);
        final int durationMs;
        Mode(int durationMs) { this.durationMs = durationMs; }
    }

    record Tray(int width, int height, int xOffset, float yOffset, float alpha) {}

    private final Style style;
    private final LongSupplier clock;
    private final Consumer<Mode> sound;
    private Mode mode = Mode.IDLE;
    private long now, startedAt;
    private boolean initialized;
    private int variant = -1;
    private boolean present;
    private long insertedAt, ejectedAt;
    private float travelAtEject;
    private int frame, step;
    private long sadStart;
    private long sadUntil = Long.MIN_VALUE;
    private String sadHexCode = "0F0003";
    private Component sadMessage = Component.empty();

    DriveMediaAnimation(Style style) {
        this(style, Util::getMillis, DriveMediaAnimation::play);
    }

    DriveMediaAnimation(Style style, LongSupplier clock, Consumer<Mode> sound) {
        this.style = style;
        this.clock = clock;
        this.sound = sound;
    }

    boolean present() { return present; }
    boolean isInserting() { return mode == Mode.INSERTING; }
    boolean isEjecting() { return mode == Mode.EJECTING; }
    boolean hasPreview() { return present || isEjecting(); }
    boolean isSadActive() { return now < sadUntil; }
    String sadHexCode() { return sadHexCode; }
    Component sadMessage() { return sadMessage; }

    void observe(ItemStack stack) {
        observeVariant(stack == null || stack.isEmpty() ? -1 : NeoForgeMediaItemCodec.variant(stack));
    }

    void observeVariant(int next) {
        now = clock.getAsLong();
        boolean wasPresent = present;
        present = next >= 0;
        if (present) {
            if (!wasPresent || (next >= 128) != (variant >= 128)) insertedAt = now;
            variant = next;
        } else if (wasPresent) {
            // Retain the last colours and partial travel on immediate removal.
            ejectedAt = now;
            travelAtEject = MediaMotion.slide(now - insertedAt);
        }
        if (!initialized) {
            initialized = true;
        } else if (wasPresent != present) {
            if (present) {
                sadUntil = Long.MIN_VALUE;
                sadMessage = Component.empty();
            }
            begin(present ? Mode.INSERTING : Mode.EJECTING);
        }
    }

    private void begin(Mode next) {
        mode = next;
        startedAt = now;
        // The OS 7 drive already emits mechanical sounds in the world.
        if (style == Style.CLASSIC || next == Mode.REJECTING) sound.accept(next);
    }

    void triggerUnsupportedReject(Component message) {
        triggerErrorSadMac(message, "0F0003");
        begin(Mode.REJECTING);
    }

    void triggerErrorSadMac(Component message, String hexCode) {
        now = clock.getAsLong();
        sadStart = now;
        sadUntil = now + ERROR_DURATION_MS;
        sadHexCode = hexCode == null ? "0F0001" : hexCode;
        sadMessage = message == null ? Component.empty() : message;
    }

    void sample() {
        now = clock.getAsLong();
        if (now - startedAt >= mode.durationMs) mode = Mode.IDLE;
        if (!hasPreview()) return;
        frame = MediaMotion.tableFrame(now - insertedAt);
        float travel = present ? MediaMotion.slide(now - insertedAt)
                : travelAtEject * (1 - MediaMotion.slide(now - ejectedAt));
        step = Math.round(2 * travel);
    }

    boolean showQuestion() {
        return ((now / 650L) & 1L) == 0;
    }

    int ledRow(boolean sad, boolean hasMedia) {
        if (sad || mode == Mode.REJECTING) return ((now / 120L) & 1L) == 0 ? 3 : 0;
        if (isInserting()) return ((now / 80L) & 1L) == 0 ? 1 : 0;
        if (isEjecting()) return ((now / 90L) & 1L) == 0 ? 2 : 0;
        return hasMedia ? 1 : 0;
    }

    int shakeOffset() {
        long elapsed = now - sadStart;
        if (!isSadActive() || elapsed < 0 || elapsed >= 360L) return 0;
        return ((elapsed / 45L) & 1L) == 0 ? -2 : 2;
    }

    Tray tray() {
        if (mode == Mode.IDLE) return null;
        float progress = Math.clamp((float) (now - startedAt) / mode.durationMs, 0f, 1f);
        if (isInserting()) {
            float move = Math.min(1f, progress / 0.80f);
            float eased = move * move * (3f - 2f * move);
            float y = progress > 0.80f ? -34f : style.insertOffset - eased * (style.insertOffset + 32f);
            return new Tray(32, 32, 0, y, 1f);
        }
        if (isEjecting()) {
            float inv = 1f - Math.max(0f, (progress - 0.10f) / 0.90f);
            float y = -32f + (1f - inv * inv * inv) * (32f + style.ejectOffset);
            float alpha = Math.clamp(1f - (progress - 0.82f) / 0.18f, 0f, 1f);
            return new Tray(32, 32, 0, y, alpha);
        }
        int rattle = ((int) (progress * 14f) & 1) == 0 ? -2 : 2;
        float y = style.rejectOffset - (float) Math.sin(progress * Math.PI) * style.bounce;
        float alpha = Math.clamp(1f - (progress - 0.75f) / 0.25f, 0f, 1f);
        return new Tray(46, 40, rattle, y, alpha);
    }

    void drawTray(GuiGraphics gui, int centerX, int slitY, ResourceLocation widgets, int texW, int texH) {
        Tray tray = tray();
        if (tray == null || tray.alpha <= 0.02f) return;
        int x = centerX - tray.width / 2 + tray.xOffset;
        int y = Math.round(slitY + tray.yOffset);
        var window = Minecraft.getInstance().getWindow();
        gui.enableScissor(0, slitY, window.getGuiScaledWidth(), window.getGuiScaledHeight());
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, tray.alpha);
        try {
            if (mode == Mode.REJECTING) {
                gui.blit(widgets, x, y, style.rejectU, style.rejectV, tray.width, tray.height, texW, texH);
            } else {
                draw(gui, x, y, tray.width);
            }
        } finally {
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            gui.disableScissor();
        }
    }

    private static void play(Mode mode) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        var sounds = mc.getSoundManager();
        switch (mode) {
            case INSERTING -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.LEVER_CLICK, 1.45f, 0.45f));
            case EJECTING -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.LEVER_CLICK, 0.85f, 0.50f));
            case REJECTING -> sounds.play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BIT.value(), 0.52f, 0.55f));
            case IDLE -> {}
        }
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
