package willow.train.hexie.mc.neoforge1211.flow;

import java.util.List;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.flow.CarriageFlowNavigationState;
import willow.train.hexie.flow.CarriageFlowPreviewEmitter;

import static willow.train.hexie.flow.CarriageFlowPanBounds.BOTTOM;
import static willow.train.hexie.flow.CarriageFlowPanBounds.LEFT;
import static willow.train.hexie.flow.CarriageFlowPanBounds.RIGHT;
import static willow.train.hexie.flow.CarriageFlowPanBounds.TOP;

/**
 * Thin NeoForge 1.21.1 pointer, scroll, consist-strip drag, and keyboard gesture controller
 * forwarding all navigation/pan state transitions to {@code :core} {@link CarriageFlowNavigationState}.
 */
final class CarriageFlowGestures {
    private final CarriageFlowView view;

    CarriageFlowGestures(CarriageFlowView view) {
        this.view = view;
    }

    private static final int STRIP_CLICK_SLOP = 3;

    @Nullable CarriagePress carriagePress;
    @Nullable StripPress stripPress;
    boolean draggingStrip;
    long stripSelection;

    private record CarriagePress(
            double mouseX,
            double mouseY,
            double pressedAt,
            long index,
            CarriageFlowPreviewEmitter.PickHit hit
    ) {}

    private record StripPress(
            double mouseX,
            double mouseY,
            double position,
            double clickSlopX,
            @Nullable CarriageFlowScene.StripEntry entry
    ) {
        boolean withinClickSlop(double x, double y) {
            return Math.abs(x - mouseX) <= clickSlopX && Math.abs(y - mouseY) <= STRIP_CLICK_SLOP;
        }
    }

    void resetPresses() {
        carriagePress = null;
        stripPress = null;
        draggingStrip = false;
    }

    private boolean overCarriage(double x, double y) {
        return view.scene.pickFocused(x, y) != null;
    }

    private static boolean overStrip(double x, double y) {
        return x >= 9 && x < 169 && y >= CarriageFlowScene.STRIP_Y
                && y <= CarriageFlowScene.STRIP_Y + CarriageFlowScene.STRIP_HEIGHT;
    }

    private void dragStrip(double x, double y) {
        if (stripPress == null || view.layout == null) {
            return;
        }
        if (!draggingStrip && stripPress.withinClickSlop(x, y)) {
            return;
        }
        draggingStrip = true;
        double nextPosition = stripPress.position() - (x - stripPress.mouseX()) / view.scene.stripScale;
        if (nextPosition != view.navigation.position()) {
            view.navigation.setStripDragPosition(nextPosition);
            stripSelection = view.layout.selectDuringDrag(stripSelection, view.navigation.position());
        }
        view.scene.hovered = null;
    }

    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (stripPress != null) {
            return true;
        }
        double delta = vertical != 0 ? vertical : horizontal;
        if (delta == 0) {
            return false;
        }
        int step = delta > 0 ? -1 : 1;
        if (overStrip(x, y)) {
            view.selectCarriage(view.navigation.selected() + step);
        } else if (x >= LEFT && x < RIGHT && y >= TOP && y < BOTTOM && view.layout != null) {
            // Use the same block shapes as hover picking; empty gaps belong to camera panning.
            if (overCarriage(x, y)) {
                view.cycleView(step);
            } else {
                view.scrollPan(step);
            }
        } else {
            return false;
        }
        return true;
    }

    public boolean mouseClicked(double x, double y, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            view.navigation.clearPanSnapCaptured();
        }
        int control = view.scene.controlAt(x, y);
        if (control >= 0) {
            if (button == 0) {
                view.activateControl(control);
            }
            return true;
        }
        if (x >= 9 && x < 169 && y >= 18 && y < BOTTOM && !view.host.getMenu().getCarried().isEmpty()) {
            view.host.getMenu().setCarried(ItemStack.EMPTY);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && view.layout != null && overStrip(x, y)) {
            CarriageFlowScene.StripEntry clicked = null;
            for (CarriageFlowScene.StripEntry entry : view.scene.stripEntries) {
                if (x >= entry.left() && x <= entry.right()) {
                    clicked = entry;
                    break;
                }
            }
            long selected = view.navigation.selected();
            double center = view.layout.center(selected);
            double spacing = Math.min(
                    center - view.layout.center(selected - 1),
                    view.layout.center(selected + 1) - center);
            double clickSlopX = Math.min(STRIP_CLICK_SLOP, spacing * view.scene.stripScale / 2.0);
            carriagePress = null;
            view.beginStripPress();
            stripPress = new StripPress(x, y, view.navigation.position(), clickSlopX, clicked);
            stripSelection = view.navigation.selected();
            draggingStrip = false;
            view.scene.hovered = null;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && view.layout != null
                && x >= LEFT && x < RIGHT && y >= TOP && y < BOTTOM) {
            view.navigation.setPanSnapPending(false);
            double pressedAt = CarriageFlowView.nowSeconds();
            if (view.scene.hovered != null) {
                CarriageFlowPreviewEmitter.PickHit hit = view.scene.hovered;
                view.animateNavigation();
                view.navigation.holdPan();
                carriagePress = new CarriagePress(x, y, pressedAt, view.navigation.selected(), hit);
            } else {
                carriagePress = null;
                view.startPan(x, y, pressedAt);
            }
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double x, double y, int button, double dragX, double dragY) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (view.navigation.panSnapCaptured()) {
            return true;
        }
        if (view.layout == null) {
            return false;
        }
        if (stripPress != null) {
            dragStrip(x, y);
            return true;
        }
        if (carriagePress != null) {
            double pressDeltaX = x - carriagePress.mouseX();
            double pressDeltaY = y - carriagePress.mouseY();
            if (!view.navigation.draggingPan()) {
                if (Math.abs(pressDeltaX) <= CarriageFlowNavigationState.PAN_DRAG_SLOP
                        && Math.abs(pressDeltaY) <= CarriageFlowNavigationState.PAN_DRAG_SLOP) {
                    return true;
                }
                view.startPan(carriagePress.mouseX(), carriagePress.mouseY(), carriagePress.pressedAt());
            }
            view.updatePanDrag(x, y);
            return true;
        }
        if (!view.navigation.draggingPan()) {
            return false;
        }
        view.updatePanDrag(x, y);
        return true;
    }

    public boolean mouseReleased(double x, double y, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (view.navigation.panSnapCaptured()) {
            view.navigation.clearPanSnapCaptured();
            return true;
        }
        if (stripPress != null) {
            if (draggingStrip) {
                view.selectCarriage(stripSelection);
            } else if (stripPress.entry() != null && overStrip(x, y) && stripPress.withinClickSlop(x, y)) {
                view.selectCarriage(stripPress.entry().index());
            }
            stripPress = null;
            draggingStrip = false;
            return true;
        }
        if (carriagePress != null) {
            CarriagePress press = carriagePress;
            carriagePress = null;
            if (view.navigation.draggingPan()) {
                view.navigation.releasePan();
            } else if (Math.abs(x - press.mouseX()) <= CarriageFlowNavigationState.PAN_DRAG_SLOP
                    && Math.abs(y - press.mouseY()) <= CarriageFlowNavigationState.PAN_DRAG_SLOP
                    && view.layout != null && !view.catalog.models().isEmpty()) {
                CarriageFlowCatalog.ModelSpec model = view.catalog.models().get(view.layout.model(press.index()));
                List<ItemStack> items = view.catalog.variants(model, press.hit().cell());
                if (!items.isEmpty()) {
                    view.openingPalette = true;
                    view.minecraft.setScreen(new CarriageFlowPaletteScreen(view, items,
                            (int) press.mouseX(), (int) press.mouseY()));
                }
            }
            return true;
        }
        if (!view.navigation.draggingPan()) {
            return false;
        }
        view.navigation.releasePan();
        return true;
    }

    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT) {
            if (stripPress == null) {
                view.selectCarriage(view.navigation.selected() + (key == GLFW.GLFW_KEY_LEFT ? -1 : 1));
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_SPACE) {
            view.cycleView(1);
            return true;
        }
        return false;
    }

    public boolean contains(double x, double y) {
        return x >= 8 && x < 188 && y >= 17 && y < 107;
    }
}
