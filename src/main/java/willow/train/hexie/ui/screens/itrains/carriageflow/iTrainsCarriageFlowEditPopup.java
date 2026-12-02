package willow.train.hexie.ui.screens.itrains.carriageflow;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.pane.BogeyPane;
import willow.train.hexie.ui.screens.itrains.pane.OverviewPane;

/**
 * Anchored Mac OS X Aqua context menu shown when clicking an editable part in the
 * iTrains Overview 3D CarriageFlow viewport. Lists the part's editable categories with
 * live value summaries and jumps to the selected category editor on click.
 */
final class iTrainsCarriageFlowEditPopup {
    private static final int HEADER_H = 18;
    private static final int ROW_H = 17;
    private static final int PAD_X = 6;
    private static final int PAD_BOTTOM = 4;
    private static final int MIN_W = 132;
    private static final int MAX_W = 204;

    record Entry(iTrainsCategory category, Component title, String preview) {}

    private final ItemStack partIcon;
    private final Component partTitle;
    private final List<Entry> entries;
    private int boxX;
    private int boxY;
    private final int boxW;
    private final int boxH;

    iTrainsCarriageFlowEditPopup(
            Font font,
            iTrainsDraftState draft,
            BlockState rootState,
            List<iTrainsCategory> categories,
            int anchorX,
            int anchorY,
            int screenW,
            int screenH) {
        ItemStack stack = new ItemStack(rootState.getBlock());
        this.partIcon = stack.isEmpty() ? ItemStack.EMPTY : stack;
        this.partTitle = rootState.getBlock().getName();

        List<Entry> built = new ArrayList<>(categories.size());
        int measuredW = AquaTheme.textWidth(font, partTitle) + (partIcon.isEmpty() ? 14 : 28);
        for (iTrainsCategory cat : categories) {
            Component title = Component.translatable(OverviewPane.categoryKey(cat));
            String preview = summarizeCategoryValue(draft, cat);
            built.add(new Entry(cat, title, preview));
            int rowNeed = AquaTheme.textWidth(font, title)
                    + (preview.isEmpty() ? 0 : AquaTheme.textWidth(font, preview) + 10)
                    + 24;
            if (rowNeed > measuredW) measuredW = rowNeed;
        }
        this.entries = List.copyOf(built);
        this.boxW = Mth.clamp(measuredW, MIN_W, MAX_W);
        this.boxH = HEADER_H + 2 + entries.size() * ROW_H + PAD_BOTTOM;

        int maxX = Math.max(4, screenW - boxW - 4);
        int maxY = Math.max(4, screenH - boxH - 4);
        int preferX = anchorX + 8;
        if (preferX + boxW > screenW - 4) {
            preferX = anchorX - boxW - 6;
        }
        int preferY = anchorY + 6;
        if (preferY + boxH > screenH - 4) {
            preferY = anchorY - boxH - 4;
        }
        this.boxX = Mth.clamp(preferX, 4, maxX);
        this.boxY = Mth.clamp(preferY, 4, maxY);
    }

    void translate(int dx, int dy) {
        this.boxX += dx;
        this.boxY += dy;
    }

    boolean contains(double mouseX, double mouseY) {
        return mouseX >= boxX && mouseX < boxX + boxW && mouseY >= boxY && mouseY < boxY + boxH;
    }

    @Nullable iTrainsCategory clickAt(double mouseX, double mouseY) {
        if (!contains(mouseX, mouseY)) return null;
        int listTop = boxY + HEADER_H + 2;
        int relY = (int) Math.floor(mouseY - listTop);
        if (relY < 0) return null;
        int idx = relY / ROW_H;
        if (idx >= 0 && idx < entries.size()) {
            return entries.get(idx).category();
        }
        return null;
    }

    void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        gui.pose().pushPose();
        gui.pose().translate(0, 0, 420);

        gui.fill(boxX + 3, boxY + 4, boxX + boxW + 3, boxY + boxH + 4, 0x30000000);
        gui.fill(boxX + 1, boxY + 2, boxX + boxW + 2, boxY + boxH + 2, 0x26000000);

        gui.fillGradient(boxX, boxY, boxX + boxW, boxY + boxH, 0xF8FCFDFF, 0xF8EEF3FA);
        gui.renderOutline(boxX, boxY, boxW, boxH, 0xFF7B93B2);
        gui.hLine(boxX + 1, boxX + boxW - 2, boxY + 1, 0xEEFFFFFF);

        gui.fillGradient(boxX + 1, boxY + 1, boxX + boxW - 1, boxY + HEADER_H, 0xFFE8F0FA, 0xFFD9E5F4);
        gui.hLine(boxX + 1, boxX + boxW - 2, boxY + HEADER_H, 0xFFB8C7DC);

        int titleX = boxX + PAD_X;
        if (!partIcon.isEmpty()) {
            gui.pose().pushPose();
            gui.pose().translate(boxX + 4, boxY + 3, 0);
            gui.pose().scale(0.75f, 0.75f, 1.0f);
            gui.renderItem(partIcon, 0, 0);
            gui.pose().popPose();
            titleX = boxX + 19;
        }
        int maxTitleW = Math.max(24, boxX + boxW - titleX - 5);
        String trimmedTitle = AquaTheme.trimText(font, partTitle.getString(), maxTitleW);
        AquaTheme.drawText(gui, font, trimmedTitle, titleX, boxY + 5, AquaTheme.TEXT_HEADER_NAVY);

        int listTop = boxY + HEADER_H + 2;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            int rowY = listTop + i * ROW_H;
            boolean hovered = mouseX >= boxX + 2 && mouseX < boxX + boxW - 2
                    && mouseY >= rowY && mouseY < rowY + ROW_H;

            if (hovered) {
                gui.fillGradient(boxX + 2, rowY, boxX + boxW - 2, rowY + ROW_H, 0xFF54A3F7, 0xFF216FDB);
                gui.hLine(boxX + 2, boxX + boxW - 3, rowY, 0xFF7EC0FF);
            }

            int textColor = hovered ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY;
            int subColor = hovered ? 0xE6E8F4FF : AquaTheme.TEXT_SECONDARY;
            int arrowColor = hovered ? 0xFFFFFFFF : 0xFF7B95B5;

            AquaTheme.drawText(gui, font, "›", boxX + boxW - 9, rowY + 4, arrowColor);

            String labelStr = entry.title().getString();
            int availW = boxW - PAD_X - 14;
            if (!entry.preview().isEmpty()) {
                int labelW = AquaTheme.textWidth(font, labelStr);
                int maxPrevW = Math.max(0, availW - labelW - 8);
                if (maxPrevW >= 22) {
                    String prevStr = AquaTheme.trimText(font, entry.preview(), maxPrevW);
                    int prevW = AquaTheme.textWidth(font, prevStr);
                    AquaTheme.drawText(gui, font, prevStr, boxX + boxW - 12 - prevW, rowY + 4, subColor);
                    availW -= prevW + 6;
                }
            }
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, labelStr, Math.max(20, availW)),
                    boxX + PAD_X, rowY + 4, textColor);
        }

        gui.pose().popPose();
    }

    private static String summarizeCategoryValue(iTrainsDraftState draft, iTrainsCategory cat) {
        return switch (cat) {
            case CARRIAGE_TYPE -> {
                String s = (draft.carriageType.typeAbbr() + draft.carriageType.subType()
                        + (draft.carriageType.number().isBlank() ? "" : " " + draft.carriageType.number())).trim();
                yield s.isEmpty() ? draft.carriageType.typeChs() : s;
            }
            case LACQUERED_BOARD -> {
                String l = draft.lacqueredBoard.leftChs().trim();
                String r = draft.lacqueredBoard.rightChs().trim();
                if (!l.isEmpty() && !r.isEmpty()) yield l + "—" + r;
                yield draft.lacqueredBoard.trainNo().trim();
            }
            case CARRIAGE_NO -> draft.carriageNo.message().trim();
            case TRAIN_SPEED -> draft.trainSpeed.content().trim();
            case MODERN_MARKING -> draft.modernMarking.type25zMode()
                    ? (draft.modernMarking.typeAbbr() + draft.modernMarking.subType()).trim()
                    : draft.modernMarking.legacyNumber().trim();
            case PANEL_TEXT -> draft.panelText.text().trim();
            case ELECTRONIC_NUMBER -> draft.electronicNumber.carriageNumber().trim();
            case HEAD_NUMBER -> !draft.headNumber.crh2Number().isBlank()
                    ? draft.headNumber.crh2Number().trim()
                    : (draft.summary.ss7dHeadCount() > 0 ? "SS7D-" + draft.headNumber.ss7dDigits() : "");
            case ENDFACE_25G -> draft.endFace25g.depot().trim();
            case APPEARANCE -> "";
            case BOGEY -> BogeyPane.formatFloorHeight(draft.bogey.floorHeight()).getString();
        };
    }
}
