package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.ArrayList;
import java.util.List;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController;
import willow.train.hexie.custom.freeplace.FreePlaceSurfaceMath;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockType;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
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
    private static long lastHudPreviewTick = Long.MIN_VALUE;
    private static long lastHudPreviewKey = Long.MIN_VALUE;
    private static PlacementPreview cachedHudPreview;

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
        if (mc.level == null || mc.player == null) return false;
        ItemStack stack = mc.player.getItemInHand(hand);
        if (!isFreePlaceItem(stack)) return false;
        PlacementPreview preview = computePreview(mc, stack, clickedPos, clickedFace, hitLocation,
                mc.getTimer().getGameTimeDeltaPartialTick(true));
        if (preview == null) return false;
        CustomNetworkHandlers.sendFreePlacePlace(preview.placePos(), hand, preview.config());
        return true;
    }

    public static boolean handlePlaceAir(InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        ItemStack stack = mc.player.getItemInHand(hand);
        if (!isFreePlaceItem(stack)) return false;
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        BlockHitResult overhang = FreePlaceItem.findOverhangingRoofHit(mc.level, mc.player, partial);
        if (overhang == null) return false;
        PlacementPreview preview = computePreview(mc, stack, overhang.getBlockPos(),
                overhang.getDirection(), overhang.getLocation(), partial);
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
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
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
        List<willow.train.hexie.base.spatial.model.AABB> collisionBoxes =
                toCoreBoxes(targetState.getCollisionShape(mc.level, clickedPos, ctx));
        List<willow.train.hexie.base.spatial.model.AABB> outlineBoxes =
                toCoreBoxes(targetState.getShape(mc.level, clickedPos, ctx));

        Vec3 eye = mc.player.getEyePosition(partial);
        Vec3 view = mc.player.getViewVector(partial);
        String modelId = FreePlaceNbtCodec.readItemModelId(stack);

        Optional<FreePlacePlacementController.PlacementPreview> solved = CORE_CONTROLLER.solvePreviewWithRay(
                modelId,
                new Vec(eye.x, eye.y, eye.z),
                new Vec(view.x, view.y, view.z),
                mc.player.blockInteractionRange(),
                NeoForgeLevelBlockSpace.toCell(clickedPos),
                fallbackFace == null ? null : NeoForgeLevelBlockSpace.toFace(fallbackFace),
                new Vec(hitLocation.x, hitLocation.y, hitLocation.z),
                collisionBoxes,
                outlineBoxes,
                targetState.canBeReplaced(),
                cell -> mc.level.getBlockState(NeoForgeLevelBlockSpace.toBlockPos(cell)).canBeReplaced(),
                NeoForgeLevelBlockSpace.toFace(mc.player.getDirection()),
                Screen.hasControlDown());

        Optional<FreePlaceConfig> copiedOpt = FreePlaceNbtCodec.readCopiedConfig(stack);
        boolean ctrlDown = Screen.hasControlDown();
        return solved.map(corePreview -> {
            FreePlacePlacementController.PlacementPreview effective = corePreview;
            if (copiedOpt.isPresent()) {
                FreePlaceConfig baseCfg = corePreview.config();
                FreePlaceConfig merged = FreePlaceNbtCodec.applyCopiedPoseForPlacement(
                        copiedOpt.get().withModel(modelId),
                        baseCfg.yaw(),
                        baseCfg.offsetX(), baseCfg.offsetY(), baseCfg.offsetZ(),
                        ctrlDown);
                effective = new FreePlacePlacementController.PlacementPreview(
                        corePreview.placeCell(),
                        corePreview.surfaceFace(),
                        corePreview.hitPos(),
                        corePreview.surfacePatch(),
                        merged,
                        corePreview.fineGrid());
            }
            return new PlacementPreview(
                    clickedPos.immutable(),
                    NeoForgeLevelBlockSpace.toDirection(effective.surfaceFace()),
                    NeoForgeLevelBlockSpace.toBlockPos(effective.placeCell()),
                    effective);
        }).orElse(null);
    }

    /** Delegates Channel E 16×16 fine-grid + perimeter + yellow crosshair emission directly to {@code :core}. */
    public static GizmoOverlaySubmission buildGrid16Gizmo(String channelId, PlacementPreview preview) {
        return CORE_CONTROLLER.buildGridOverlay(channelId, preview == null ? null : preview.corePreview());
    }

    private static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || mc.level == null) return;
        ItemStack held = heldFreePlaceStack(mc.player);
        if (held.isEmpty()) {
            cachedHudPreview = null;
            return;
        }
        long gameTick = mc.level.getGameTime();
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 view = mc.player.getViewVector(1.0f);
        long hitKey = 0L;
        if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            Vec3 loc = bhr.getLocation();
            hitKey = bhr.getBlockPos().asLong() * 31L
                    + bhr.getDirection().ordinal() * 17L
                    + Math.round(loc.x * 32.0) * 131L
                    + Math.round(loc.y * 32.0) * 257L
                    + Math.round(loc.z * 32.0) * 521L;
        }
        long hudKey = hitKey
                ^ (Math.round(eye.x * 16.0) * 1009L)
                ^ (Math.round(eye.y * 16.0) * 2027L)
                ^ (Math.round(eye.z * 16.0) * 4057L)
                ^ (Math.round(view.x * 64.0) * 8111L)
                ^ (Math.round(view.y * 64.0) * 16223L)
                ^ (Math.round(view.z * 64.0) * 32441L)
                ^ (Screen.hasControlDown() ? 0x1111L : 0L)
                ^ (mc.player.isShiftKeyDown() ? 0x2222L : 0L)
                ^ ((long) System.identityHashCode(held.getItem()) << 16);
        PlacementPreview preview;
        if (lastHudPreviewTick == gameTick && lastHudPreviewKey == hudKey) {
            preview = cachedHudPreview;
        } else {
            preview = activePreview();
            lastHudPreviewTick = gameTick;
            lastHudPreviewKey = hudKey;
            cachedHudPreview = preview;
        }
        if (preview == null) return;
        Optional<FreePlacePlacementController.HudStatus> hudOpt = CORE_CONTROLLER.buildHudStatus(preview.corePreview());
        if (hudOpt.isEmpty()) return;

        FreePlacePlacementController.HudStatus hud = hudOpt.get();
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

        var gui = event.getGuiGraphics();
        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;
        int w = mc.font.width(text) + 12;
        gui.fill(cx - w / 2, cy + 16, cx + w / 2, cy + 32, hud.backgroundColorArgb());
        gui.drawCenteredString(mc.font, text, cx, cy + 20, hud.textColorArgb());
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

    private static List<willow.train.hexie.base.spatial.model.AABB> toCoreBoxes(VoxelShape shape) {
        if (shape == null || shape.isEmpty()) return List.of();
        List<AABB> mcBoxes = shape.toAabbs();
        List<willow.train.hexie.base.spatial.model.AABB> out = new ArrayList<>(mcBoxes.size());
        for (AABB b : mcBoxes) {
            out.add(new willow.train.hexie.base.spatial.model.AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
        }
        return out;
    }
}
