package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController;
import willow.train.hexie.custom.freeplace.FreePlaceSurfaceMath;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockType;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.GizmoOverlaySubmission;

/**
 * Thin MC 1.21.1 client FreePlace controller &amp; crosshair HUD delegating ray-clipped surface solving,
 * 16×16 Ctrl fine-grid snap, edit suppression, API-6 Channel E gizmo emission, and HUD status formatting
 * directly to {@code :core} {@link FreePlacePlacementController}.
 */
public final class FreePlaceClientController {
    private static final FreePlacePlacementController CORE_CONTROLLER = new FreePlacePlacementController();
    private static boolean installed;
    private record HudLabel(FreePlacePlacementController.PlacementPreview preview, Component text, int color, int background) {}
    private static HudLabel lastLabel;

    public record PlacementPreview(
            BlockPos clickedPos,
            Direction clickedFace,
            BlockPos placePos,
            FreePlacePlacementController.PlacementPreview corePreview
    ) {
        public FreePlaceConfig config() {
            return corePreview.config();
        }

        public boolean gridSnap() {
            return corePreview.gridSnap();
        }

        public int gridU() {
            return corePreview.gridU();
        }

        public int gridV() {
            return corePreview.gridV();
        }

        public FreePlaceSurfaceMath surface() {
            return corePreview.surface();
        }
    }

    private FreePlaceClientController() {}

    public static void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(FreePlaceClientController::onRenderGui);
    }

    public static void openEditScreen(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || pos == null) return;
        FreePlaceConfig initial = mc.level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                ? be.config()
                : FreePlaceConfig.DEFAULT;
        mc.setScreen(new FreePlaceEditScreen(pos, initial));
    }

    public static boolean handlePlaceBlock(BlockPos clickedPos, Direction clickedFace, Vec3 hitLocation, InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        return place(mc, clickedPos, clickedFace, hitLocation, hand, ClientRayPicker.partialTick(mc));
    }

    public static boolean handlePlaceAir(InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !isFreePlaceItem(mc.player.getItemInHand(hand))) return false;
        float partial = ClientRayPicker.partialTick(mc);
        BlockHitResult hit = FreePlaceItem.findOverhangingRoofHit(mc.level, mc.player, partial);
        return hit != null && place(mc, hit.getBlockPos(), hit.getDirection(), hit.getLocation(), hand, partial);
    }

    private static boolean place(Minecraft mc, BlockPos pos, Direction face, Vec3 hit, InteractionHand hand, float partial) {
        if (mc.level == null || mc.player == null) return false;
        ItemStack stack = mc.player.getItemInHand(hand);
        if (!isFreePlaceItem(stack)) return false;
        PlacementPreview preview = computePreview(mc, stack, pos, face, hit, partial);
        if (preview == null) return false;
        CustomNetworkHandlers.sendFreePlacePlace(preview.placePos(), hand, preview.config());
        return true;
    }

    public static PlacementPreview activePreview() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.screen != null || mc.level == null || mc.player == null || !mc.player.mayBuild()) {
            return null;
        }
        ItemStack held = heldFreePlaceStack(mc.player);
        if (held.isEmpty()) return null;
        float partial = ClientRayPicker.partialTick(mc);
        if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) {
            BlockHitResult overhang = FreePlaceItem.findOverhangingRoofHit(mc.level, mc.player, partial);
            if (overhang == null) return null;
            return computePreview(mc, held, overhang.getBlockPos(), overhang.getDirection(), overhang.getLocation(), partial);
        }
        BlockPos clickedPos = bhr.getBlockPos();
        boolean targetIsFreePlace = mc.level.getBlockEntity(clickedPos) instanceof FreePlaceBlockEntity;
        if (CORE_CONTROLLER.shouldSuppressPreviewForEdit(mc.player.isShiftKeyDown(), targetIsFreePlace)) {
            return null;
        }
        return computePreview(mc, held, clickedPos, bhr.getDirection(), bhr.getLocation(), partial);
    }

    private static PlacementPreview computePreview(Minecraft mc, ItemStack stack, BlockPos clickedPos,
                                                   Direction fallbackFace, Vec3 hitLocation, float partial) {
        if (mc.level == null || mc.player == null || clickedPos == null || hitLocation == null) return null;
        var targetState = mc.level.getBlockState(clickedPos);
        var ctx = CollisionContext.of(mc.player);
        var collision = targetState.getCollisionShape(mc.level, clickedPos, ctx);
        var outline = targetState.getShape(mc.level, clickedPos, ctx);
        var collisionBoxes = NeoForgeLevelBlockSpace.toCoreBoxes(collision);
        var outlineBoxes = collision == outline ? collisionBoxes : NeoForgeLevelBlockSpace.toCoreBoxes(outline);

        Vec3 eye = SableCompatHooks.renderEye(mc.player, partial);
        Vec3 view = mc.player.getViewVector(partial);
        double reach = mc.player.blockInteractionRange();
        Direction facing = mc.player.getDirection();
        var frame = SableCompatHooks.render(mc.level, clickedPos, partial);
        if (frame != SableCompatHooks.WORLD_FRAME) {
            Vec3 end = frame.toStorage(eye.add(view.scale(reach)));
            eye = frame.toStorage(eye);
            Vec3 delta = end.subtract(eye);
            reach = delta.length();
            view = delta.normalize();
            facing = SableCompatHooks.horizontalFacing(view);
        }
        String modelId = FreePlaceNbtCodec.readItemModelId(stack);
        boolean ctrlDown = Screen.hasControlDown();

        Optional<FreePlacePlacementController.PlacementPreview> solved = CORE_CONTROLLER.solvePreviewWithRay(
                modelId,
                new Vec(eye.x, eye.y, eye.z),
                new Vec(view.x, view.y, view.z),
                reach,
                NeoForgeLevelBlockSpace.toCell(clickedPos),
                fallbackFace == null ? null : NeoForgeLevelBlockSpace.toFace(fallbackFace),
                new Vec(hitLocation.x, hitLocation.y, hitLocation.z),
                collisionBoxes,
                outlineBoxes,
                targetState.canBeReplaced(),
                cell -> mc.level.getBlockState(NeoForgeLevelBlockSpace.toBlockPos(cell)).canBeReplaced(),
                NeoForgeLevelBlockSpace.toFace(facing),
                ctrlDown);
        if (solved.isEmpty()) return null;
        var corePreview = solved.get();
        var copiedOpt = FreePlaceNbtCodec.readCopiedConfig(stack);
        FreePlaceConfig config = corePreview.config();
        if (copiedOpt.isPresent()) {
            config = FreePlaceNbtCodec.applyCopiedPoseForPlacement(
                    copiedOpt.get().withModel(modelId),
                    config.yaw(),
                    config.offsetX(), config.offsetY(), config.offsetZ(),
                    ctrlDown);
        }
        BlockPos placePos = NeoForgeLevelBlockSpace.toBlockPos(corePreview.placeCell());
        // An unsnapped clone explicitly preserves the user's offsets.
        if (corePreview.surfaceFace() == Face.UP && (copiedOpt.isEmpty() || ctrlDown)) {
            config = RoofVentSurface.fit(mc.level, placePos, config);
        }
        var effective = config == corePreview.config() ? corePreview : new FreePlacePlacementController.PlacementPreview(
                corePreview.placeCell(), corePreview.surfaceFace(), corePreview.hitPos(),
                corePreview.surfacePatch(), config, corePreview.fineGrid());
        return new PlacementPreview(
                clickedPos.immutable(),
                NeoForgeLevelBlockSpace.toDirection(effective.surfaceFace()),
                placePos,
                effective);
    }

    /** Delegates Channel E 16×16 fine-grid + perimeter + yellow crosshair emission directly to {@code :core}. */
    public static GizmoOverlaySubmission buildGrid16Gizmo(String channelId, PlacementPreview preview) {
        return CORE_CONTROLLER.buildGridOverlay(channelId, preview == null ? null : preview.corePreview());
    }

    private static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        // Occupancy and copied item data can change without a new tick or camera movement.
        PlacementPreview preview = activePreview();
        if (preview == null) {
            lastLabel = null;
            return;
        }
        if (lastLabel == null || !lastLabel.preview().equals(preview.corePreview())) {
            lastLabel = hudLabel(preview.corePreview());
        }
        var gui = event.getGuiGraphics();
        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;
        int w = mc.font.width(lastLabel.text()) + 12;
        gui.fill(cx - w / 2, cy + 16, cx + w / 2, cy + 32, lastLabel.background());
        gui.drawCenteredString(mc.font, lastLabel.text(), cx, cy + 20, lastLabel.color());
    }

    private static HudLabel hudLabel(FreePlacePlacementController.PlacementPreview preview) {
        var hud = CORE_CONTROLLER.buildHudStatus(preview).orElseThrow();
        FreePlaceConfig cfg = preview.config();
        FreePlaceModel model = cfg.model();
        Component text = hud.fineGrid()
                ? Component.translatableWithFallback(
                        hud.translationKey(),
                        hud.text(),
                        FreePlaceItem.displayComponent(model),
                        String.format(Locale.ROOT, "%.0f", cfg.yaw()),
                        hud.gridU(),
                        hud.gridV(),
                        String.format(Locale.ROOT, "%.3f", cfg.offsetX()),
                        String.format(Locale.ROOT, "%.3f", cfg.offsetY()),
                        String.format(Locale.ROOT, "%.3f", cfg.offsetZ()))
                : Component.translatableWithFallback(
                        hud.translationKey(),
                        hud.text(),
                        FreePlaceItem.displayComponent(model),
                        String.format(Locale.ROOT, "%.0f", cfg.yaw()));
        return new HudLabel(preview, text, hud.textColorArgb(), hud.backgroundColorArgb());
    }

    public static ItemStack heldFreePlaceStack(Player player) {
        if (player == null) return ItemStack.EMPTY;
        if (isFreePlaceItem(player.getMainHandItem())) return player.getMainHandItem();
        if (isFreePlaceItem(player.getOffhandItem())) return player.getOffhandItem();
        return ItemStack.EMPTY;
    }

    public static boolean isFreePlaceItem(ItemStack stack) {
        return FreePlaceBlockType.fromItem(stack) != null;
    }
}
