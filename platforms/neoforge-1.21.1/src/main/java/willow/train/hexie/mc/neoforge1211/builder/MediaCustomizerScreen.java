package willow.train.hexie.mc.neoforge1211.builder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.MediaAppearanceResolver;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;

/** Local draft: only Apply sends a transaction. The enlarged preview never owns an inventory slot. */
public final class MediaCustomizerScreen extends TextInputScreen<MediaCustomizerMenu> {
    private static final int INK = 0xff183144;
    private static final int[][] COLORS = {
            {0x387dc5, 0x35bdd0, 0x83c650, 0x976acb, 0xdd76a3, 0xf29d47, 0xaacbd9, 0x778696},
            {0xfff0cb, 0xd1ebff, 0xffdf82, 0xffcbdf},
            {0xcbd9dc, 0x667487, 0xe2bc79, 0x394052}
    };
    private static final int[] DISC_FACES = {0x95d7dd, 0xdae3ef, 0xf1c978, 0xcba5eb};
    private static final int[][] DISC_GLINTS = {
            {0x7be8ff, 0xf3a6ff, 0xfff2a6}, {0x57efc3, 0xaeff93, 0x7bccff},
            {0xff967d, 0xffcf68, 0xff8cb6}, {0x6ab6ff, 0x9df5ff, 0xe4f8ff}
    };
    private boolean disc;
    private final List<Swatch> colors = new ArrayList<>();
    private final int[] selection = {MediaAppearanceResolver.KEEP_SHELL, 0, 0};
    private byte savedStyle;
    private EditBox name, work, author;
    private Checkbox suffix;
    private Button apply, reset;
    private int revision = -1;
    private ItemStack input = ItemStack.EMPTY, preview = ItemStack.EMPTY;
    private StorageMediaRef ref;
    private String previewName = "";
    private Component status = Component.empty();
    private boolean ok;
    private final BuilderNetworkHandlers.ClientSink sink = new BuilderNetworkHandlers.ClientSink() {
        @Override public void onBlueprintList(List<BlueprintEntry> entries) {}
        @Override public void onStatusMessage(boolean success, Component message) {
            if (success && revision != menu.revision()) loadDraft();
            status = message;
            ok = success;
        }
    };

    public MediaCustomizerScreen(MediaCustomizerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 332;
        imageHeight = 250;
    }

    private static Component text(String key) { return Component.translatable("gui.hexie.media." + key); }

    private EditBox field(String key, int y, int w, int limit) {
        EditBox box = new EditBox(font, leftPos + 153, topPos + y, w, 15, text(key));
        box.setMaxLength(limit);
        box.setFilter(value -> value.getBytes(StandardCharsets.UTF_8).length <= limit);
        return addRenderableWidget(box);
    }

    @Override
    protected void init() {
        super.init();
        BuilderNetworkHandlers.setClientSink(sink);
        colors.clear();
        name = field("name", 24, 91, 256);
        work = field("title", 43, 164, CrhArchiveCodec.MAX_TITLE_BYTES);
        author = field("author", 62, 164, CrhArchiveCodec.MAX_AUTHOR_BYTES);
        author.setHint(text("nickname"));
        suffix = addRenderableWidget(Checkbox.builder(text("suffix"), font)
                .pos(leftPos + 249, topPos + 23).selected(true)
                .onValueChange((box, selected) -> updatePreviewName()).build());
        name.setResponder(value -> updatePreviewName());
        for (int row = 0; row < COLORS.length; row++) {
            for (int i = 0; i < COLORS[row].length; i++) {
                int x = 153 + 21 * i;
                colors.add(addRenderableWidget(new Swatch(leftPos + x, topPos + 81 + row * 18, row, i)));
            }
        }
        reset = addRenderableWidget(new IMacG3AquaUi.AquaButton(leftPos + 10, topPos + 138, 78, 16,
                text("reset"), btn -> {
                    selection[1] = selection[2] = 0;
                    select(0, MediaAppearanceResolver.fixed(savedStyle)
                            ? MediaAppearanceResolver.defaultShell(ref.mediaKind()) : MediaAppearanceResolver.KEEP_SHELL);
                }, false));
        addRenderableWidget(new IMacG3AquaUi.AquaButton(leftPos + 206, topPos + 138, 52, 16,
                Component.translatable("gui.cancel"), btn -> onClose(), false));
        apply = addRenderableWidget(new IMacG3AquaUi.AquaButton(leftPos + 263, topPos + 138, 55, 16,
                text("apply"), btn -> save(), true));
        loadDraft();
    }

    private void loadDraft() {
        revision = menu.revision();
        input = menu.mediaStack();
        boolean prefab = HarmonyMediaItem.hasPrefabSchematic(input);
        boolean editable = !input.isEmpty() && !prefab;
        var kind = input.getItem() instanceof HarmonyMediaItem m ? m.mediaKind() : StorageMediaRef.MediaKind.FLOPPY;
        disc = kind == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC;
        ref = NeoForgeMediaItemCodec.read(input, kind);
        name.setValue(MediaCustomizerMenu.baseName(input, kind));
        author.setValue(ref.author());
        work.setValue(ref.title());
        if (suffix.selected() != MediaCustomizerMenu.hasSuffix(input, kind)) suffix.onPress();
        name.active = author.active = work.active = suffix.active = apply.active = editable;
        for (Swatch color : colors) {
            color.active = editable;
            color.updateLabel();
        }
        reset.active = editable;
        savedStyle = editable ? NeoForgeMediaItemCodec.style(input) : 0;
        selection[0] = MediaAppearanceResolver.fixed(savedStyle) ? savedStyle & 7 : MediaAppearanceResolver.KEEP_SHELL;
        selection[1] = (savedStyle >> 3) & 3;
        selection[2] = (savedStyle >> 5) & 3;
        preview = input.copy();
        updatePreviewName();
        status = editable ? Component.empty() : text(prefab ? "prefab" : "insert");
        ok = true;
    }

    private void updatePreviewName() {
        if (input.isEmpty()) return;
        String raw = name.getValue().strip();
        Component display = raw.isEmpty() ? input.getItem().getDescription()
                : MediaCustomizerMenu.displayName(ref.mediaKind(), raw, suffix.selected());
        previewName = font.plainSubstrByWidth(display.getString(), 77);
    }

    private void select(int row, int value) {
        selection[row] = value;
        byte style = MediaAppearanceResolver.edit(ref.mediaKind(), savedStyle,
                selection[0], selection[1], selection[2]);
        NeoForgeMediaItemCodec.setStyle(preview, ref, style);
    }

    private void save() {
        if (input != menu.mediaStack() || revision != menu.revision() || input.isEmpty()) return;
        BuilderNetworkHandlers.sendMediaEdit(menu, new MediaCustomizerMenu.Edit(revision, name.getValue(),
                suffix.selected(), work.getValue(), author.getValue(), selection[0], selection[1], selection[2]));
    }

    @Override protected void containerTick() {
        super.containerTick();
        if (input != menu.mediaStack() || revision != menu.revision() || input.isEmpty() != preview.isEmpty()) loadDraft();
    }

    @Override public void removed() {
        BuilderNetworkHandlers.clearClientSink(sink);
        super.removed();
    }

    @Override protected void renderBg(GuiGraphics gui, float delta, int mx, int my) {
        int x = leftPos, y = topPos;
        gui.fill(x, y, x + imageWidth, y + imageHeight, 0xffd8e6ec);
        gui.renderOutline(x, y, imageWidth, imageHeight, 0xff142837);
        gui.fillGradient(x + 2, y + 2, x + 330, y + 18, 0xff5895ae, 0xff155676);
        gui.fill(x + 8, y + 21, x + 324, y + 134, 0xfff6fafb);
        gui.fill(x + 10, y + 24, x + 88, y + 104, 0xffc6dce4);
        gui.fill(x + 246, y + 22, x + 323, y + 41, 0xff254a60);
        gui.fill(x + 6, y + 159, x + 326, y + 160, 0xff81a0af);
        if (!preview.isEmpty()) {
            gui.pose().pushPose();
            gui.pose().translate(x + 17, y + 32, 0);
            gui.pose().scale(4, 4, 1);
            gui.renderItem(preview, 0, 0);
            gui.pose().popPose();
        }
        for (var slot : menu.slots) {
            int sx = x + slot.x, sy = y + slot.y;
            gui.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xff99aeba);
            gui.renderOutline(sx - 1, sy - 1, 18, 18, 0xff506d7c);
        }
    }

    @Override protected void renderLabels(GuiGraphics gui, int mx, int my) {
        gui.drawCenteredString(font, title, 166, 6, 0xffffffff);
        if (reset.active) {
            boolean pending = selection[0] == MediaAppearanceResolver.KEEP_SHELL;
            gui.drawString(font, text(pending ? "first_write" : "fixed"), 243, 112, 0xff356176, false);
        }
        gui.drawString(font, text("name"), 95, 28, INK, false);
        gui.drawString(font, text("title"), 95, 47, INK, false);
        gui.drawString(font, text("author"), 95, 66, INK, false);
        gui.drawString(font, text("shell"), 95, 85, INK, false);
        gui.drawString(font, text(disc ? "face" : "label"), 95, 103, INK, false);
        gui.drawString(font, text(disc ? "glint" : "shutter"), 95, 121, INK, false);
        if (!preview.isEmpty()) {
            gui.drawString(font, previewName, 49 - font.width(previewName) / 2, 113, INK, false);
        }
        gui.drawString(font, font.plainSubstrByWidth(status.getString(), 110), 92, 142,
                ok ? 0xff135876 : 0xffb02d31, false);
        gui.drawString(font, text("slot"), 11, 192, INK, false);
        gui.drawString(font, "HeXie", 270, 216, INK, false);
        gui.drawString(font, "MEDIA", 270, 228, 0xff487280, false);
    }

    @Override public void render(GuiGraphics gui, int mx, int my, float delta) {
        super.render(gui, mx, my, delta);
        renderTooltip(gui, mx, my);
    }

    private final class Swatch extends Button {
        private final int row, index;
        Swatch(int x, int y, int row, int index) {
            super(x, y, 18, 15, text("color." + row + "." + index),
                    btn -> select(row, index), DEFAULT_NARRATION);
            this.row = row;
            this.index = index;
        }
        void updateLabel() {
            String group = disc && row != 0 ? "disc_color." : "color.";
            setMessage(text(group + row + "." + index));
            setTooltip(Tooltip.create(getMessage()));
        }
        @Override protected void renderWidget(GuiGraphics gui, int mx, int my, float delta) {
            int x = getX(), y = getY();
            if (active && disc && row == 2) {
                int[] band = DISC_GLINTS[index];
                for (int i = 0; i < band.length; i++) {
                    gui.fill(x + width * i / band.length, y, x + width * (i + 1) / band.length, y + height,
                            0xff000000 | band[i]);
                }
            } else {
                int color = disc && row == 1 ? DISC_FACES[index] : COLORS[row][index];
                gui.fill(x, y, x + width, y + height, active ? 0xff000000 | color : 0xffd1d8dd);
            }
            gui.renderOutline(x, y, width, height, isHoveredOrFocused() ? 0xff1081ac : 0xff8a9ba4);
            if (active && selection[row] == index) {
                gui.renderOutline(x - 1, y - 1, width + 2, height + 2, INK);
                gui.renderOutline(x + 1, y + 1, width - 2, height - 2, 0xffffffff);
            }
        }
    }
}
