package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.custom.freeplace.FreePlaceEditSession;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaEditBox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import static willow.train.hexie.custom.freeplace.FreePlaceEditSession.*;

/** Fits the normal free-place editor footprint even at the smallest GUI scale. */
final class RackEditPanel {
    private static final RackProfile[] PRESETS = {RackProfile.STANDARD, RackProfile.DUPLEX, RackProfile.FLAT};
    private static final String[] POSE = {KEY_YAW, KEY_PITCH, KEY_ROLL, KEY_OFFSET_X, KEY_OFFSET_Y, KEY_OFFSET_Z};
    private final FreePlaceEditSession session;
    private final EditBox[] fields = new EditBox[6];
    private final Runnable sync;
    private boolean pose;

    RackEditPanel(FreePlaceEditSession session, Runnable sync) {
        this.session = session;
        this.sync = sync;
    }

    private static Component label(String key) {
        return Component.translatable("gui.hexie.itrains.pro.joint." + key);
    }

    private Component fieldLabel(int i) {
        if (pose) return Component.translatable(POSE[i]);
        return label(i == 0 ? "depth" : i == 1 ? "angle" : "bend");
    }

    private int row(int i) { return session.panelY() + (pose ? 47 : 70) + 20 * i; }

    void build(Font font, Consumer<AbstractWidget> add, Runnable close) {
        int x = session.panelX() + 10, y = session.panelY();
        add.accept(AquaButton.toggle(x, y + 24, 120, 17, label("section"), !pose, b -> switchTo(false)));
        add.accept(AquaButton.toggle(x + 124, y + 24, 120, 17, label("pose"), pose, b -> switchTo(true)));
        if (!pose) {
            for (int i = 0; i < PRESETS.length; i++) {
                var p = PRESETS[i];
                add.accept(AquaButton.toggle(x + i * 82, y + 47, 80, 17, label("profile" + i),
                        session.current().rackProfile().equals(p), b -> {
                            session.setRackProfile(p);
                            sync.run();
                        }));
            }
        }
        var p = session.current().rackProfile();
        String[] values = pose ? new String[]{session.formattedYaw(), session.formattedPitch(), session.formattedRoll(),
                session.formattedOffsetX(), session.formattedOffsetY(), session.formattedOffsetZ()}
                : new String[]{Float.toString(p.depth()), Float.toString(p.angle()), percent(p.bend())};
        for (int i = 0; i < values.length; i++) {
            var row = i;
            var field = new AquaEditBox(font, x + 106, row(i), 94, 17, fieldLabel(i));
            field.setMaxLength(12);
            field.setValue(values[i]);
            if (!pose && i == 2) field.setTooltip(Tooltip.create(label("bendHint")));
            fields[i] = field;
            add.accept(field);
            for (int sign : new int[]{-1,1}) {
                add.accept(AquaButton.silver(x + (sign < 0 ? 62 : 204), row(i), 40, 17,
                        Component.literal(sign < 0 ? "−" : "+"), b -> step(row, sign, net.minecraft.client.gui.screens.Screen.hasShiftDown())));
            }
        }
        add.accept(AquaButton.silver(x, y + 175, 72, 19, Component.translatable(KEY_RESET), b -> {
            if (pose) session.resetPose(); else session.setRackProfile(RackProfile.STANDARD);
            sync.run();
        }));
        add.accept(AquaButton.silver(x + 76, y + 175, 78, 19, Component.translatable(KEY_APPLY), b -> {
            read();
            sync.run();
        }));
        add.accept(AquaButton.primary(x + 158, y + 175, 86, 19, Component.translatable(KEY_DONE), b -> close.run()));
    }

    private void switchTo(boolean next) {
        if (pose == next) return;
        read();
        pose = next;
        sync.run();
    }

    private static String percent(float value) {
        return Float.toString(Math.round(value * 10000f) / 100f);
    }

    private RackProfile profile() {
        var p = session.current().rackProfile();
        return new RackProfile(parseFloat(fields[0].getValue(), p.depth()),
                parseFloat(fields[1].getValue(), p.angle()),
                parseFloat(fields[2].getValue(), p.bend() * 100) / 100);
    }

    void read() {
        if (fields[0] == null) return;
        if (pose) session.applyTextInputs(fields[0].getValue(), fields[1].getValue(), fields[2].getValue(),
                fields[3].getValue(), fields[4].getValue(), fields[5].getValue());
        else session.setRackProfile(profile());
    }

    private void step(int index, int sign, boolean coarse) {
        read();
        if (pose) {
            if (index < 3) session.stepAngle(index, sign * (coarse ? ANGLE_COARSE_STEP : ANGLE_FINE_STEP));
            else session.stepOffset(index - 3, sign * (coarse ? OFFSET_COARSE_STEP : OFFSET_FINE_STEP));
        } else {
            var p = session.current().rackProfile();
            int delta = sign * (coarse ? 5 : 1);
            session.setRackProfile(switch (index) {
                case 0 -> new RackProfile(Math.round(p.depth() * 1000 + delta * 10) / 1000f, p.angle(), p.bend());
                case 1 -> new RackProfile(p.depth(), p.angle() + delta, p.bend());
                default -> new RackProfile(p.depth(), p.angle(), Math.round(p.bend() * 100 + delta) / 100f);
            });
        }
        sync.run();
    }

    void draw(GuiGraphics gui, Font font) {
        int x = session.panelX(), y = session.panelY();
        AquaTheme.drawWindowFrame(gui, x, y, PANEL_W, PANEL_H, TITLE_H, 0, 34);
        AquaTheme.drawTextCentered(gui, font, Component.translatable("block.hexie.free_place_luggage_rack").getString(),
                x + PANEL_W / 2, y + 6, AquaTheme.TEXT_PRIMARY);
        for (int i = 0; i < (pose ? 6 : 3); i++)
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, fieldLabel(i).getString(), 60), x + 10, row(i) + 4, AquaTheme.TEXT_PRIMARY);
        if (pose) return;
        var p = profile();
        int wall = x + 18, base = y + 160, scale = 108;
        gui.fill(wall - 4, y + 132, wall, base + 6, AquaTheme.BORDER_OUTER);
        for (int i = 0; i <= Math.round(p.depth() * scale); i++) {
            int top = base - (int)Math.round(scale * p.rise((double)i / scale));
            gui.fill(wall + i, top, wall + i + 1, top + 4, AquaTheme.TEXT_HEADER_NAVY);
            gui.fill(wall + i, top, wall + i + 1, top + 1, AquaTheme.AQUA_CYAN);
        }
        String height = "+" + Math.round(p.rise(p.depth()) * 1000) + " mm";
        AquaTheme.drawText(gui, font, Math.round(p.depth() * 1000) + " mm   " + height,
                x + 122, y + 145, AquaTheme.TEXT_HEADER_NAVY);
    }
}
