package willow.train.hexie.ui.screens.itrains.pane;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.itrains.data.ElectronicNumberData;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/** Editing pane for PassengerDisplayHost electronic coach numbers (电子厢号). */
public final class ElectronicNumberPane implements iTrainsCategoryPane {
    private EditBox enNumber;

    @Override
    public void clearRefs() {
        enNumber = null;
    }

    @Override
    public void build(iTrainsPaneContext ctx, int x, int y, int w) {
        iTrainsDraftState draft = ctx.draft();
        enNumber = ctx.addBox(x, y + 14, 110, 18, draft.electronicNumber.carriageNumber(), PassengerCarriageNumber.MAX_DIGITS);
        enNumber.setFilter(s -> s.length() <= PassengerCarriageNumber.MAX_DIGITS
                && s.chars().allMatch(c -> c >= '0' && c <= '9'));
        ctx.addWidget(AquaButton.toolbar(x + 116, y + 14, 34, 18, Component.literal("-1"), b -> stepNumber(ctx, -1)));
        ctx.addWidget(AquaButton.toolbar(x + 154, y + 14, 34, 18, Component.literal("+1"), b -> stepNumber(ctx, 1)));
        ctx.addWidget(AquaButton.silver(x + 194, y + 14, 52, 18, Component.translatable("gui.hexie.itrains.clear"), b -> {
            enNumber.setValue("");
            draft.electronicNumber = new ElectronicNumberData("");
        }));
    }

    private void stepNumber(iTrainsPaneContext ctx, int delta) {
        int maxVal = 1;
        for (int i = 0; i < PassengerCarriageNumber.MAX_DIGITS; i++) {
            maxVal *= 10;
        }
        maxVal -= 1;
        int val = iTrainsPaneContext.parseIntSafe(enNumber.getValue(), 0);
        int next = Math.max(0, Math.min(maxVal, val + delta));
        String formatted = String.format(Locale.ROOT, "%0" + PassengerCarriageNumber.MAX_DIGITS + "d", next);
        enNumber.setValue(formatted);
        ctx.draft().electronicNumber = new ElectronicNumberData(formatted);
    }

    @Override
    public void flush(iTrainsDraftState draft) {
        if (enNumber != null) {
            draft.electronicNumber = new ElectronicNumberData(enNumber.getValue());
        }
    }

    @Override
    public void renderLabels(GuiGraphics gui, iTrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.carriage_number.title"), cx, cy + 2, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(gui, ctx.font(), Component.translatable("gui.hexie.itrains.electronic_hint"), cx, cy + 40, AquaTheme.TEXT_SECONDARY);
    }
}
