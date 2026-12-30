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
import net.minecraft.world.InteractionResult;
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
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController;
import willow.train.hexie.custom.freeplace.FreePlaceSurfaceMath;
import willow.train.hexie.custom.freeplace.RackMount;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockType;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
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
        if (FreePlaceItem.isLuggageRack(mc.player.getItemInHand(hand))) {
            return place(mc, null, null, null, hand, partial);
        }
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

    /** Shifted racks can be in front of a wall while the native block hit still targets the wall. */
    private static BlockHitResult pickedRack(Minecraft mc) {
        var hit = ClientRayPicker.current(mc).worldHit();
        return hit != null && "luggage_rack".equals(hit.kind()) ? hit.toBlockHitResult() : null;
    }

    public static InteractionResult usePickedRack(Minecraft mc, InteractionHand hand) {
        if (!mc.player.mayBuild() || !FreePlaceItem.isLuggageRack(mc.player.getItemInHand(hand)))
            return InteractionResult.PASS;
        var hit = pickedRack(mc);
        if (hit == null) {
            // An overhanging model can be in front of a vanilla MISS.
            return place(mc, null, null, null, hand, ClientRayPicker.partialTick(mc))
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        if (!mc.player.isShiftKeyDown()) {
            openEditScreen(hit.getBlockPos());
            return InteractionResult.SUCCESS;
        }
        return handlePlaceBlock(hit.getBlockPos(), hit.getDirection(), hit.getLocation(), hand)
                ? InteractionResult.SUCCESS : InteractionResult.FAIL;
    }

    public static PlacementPreview activePreview() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.screen != null || mc.level == null || mc.player == null || !mc.player.mayBuild()) {
            return null;
        }
        ItemStack held = heldFreePlaceStack(mc.player);
        if (held.isEmpty()) return null;
        float partial = ClientRayPicker.partialTick(mc);
        HitResult target = mc.hitResult;
        if (FreePlaceItem.isLuggageRack(held)) {
            var rack = pickedRack(mc);
            if (rack == null) return rackPreview(mc, held, partial);
            target = rack;
        }
        if (!(target instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) {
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
        if (mc.level == null || mc.player == null) return null;
        String modelId = FreePlaceNbtCodec.readItemModelId(stack);
        if (FreePlaceModel.ID_LUGGAGE_RACK.equals(modelId)) {
            if (clickedPos == null || hitLocation == null || !mc.player.isShiftKeyDown()
                    || !(mc.level.getBlockEntity(clickedPos) instanceof FreePlaceBlockEntity rack)
                    || rack.config().model() != FreePlaceModel.LUGGAGE_RACK) return rackPreview(mc, stack, partial);
            return CORE_CONTROLLER.extendRack(NeoForgeLevelBlockSpace.toCell(clickedPos), rack.config(),
                    fallbackFace == null ? null : NeoForgeLevelBlockSpace.toFace(fallbackFace),
                    new Vec(hitLocation.x, hitLocation.y, hitLocation.z),
                    cell -> mc.level.getBlockState(NeoForgeLevelBlockSpace.toBlockPos(cell)).canBeReplaced())
                    .map(p -> {
                        var owner = NeoForgeLevelBlockSpace.toBlockPos(p.placeCell());
                        var front = Direction.fromYRot(p.config().yaw() + 180);
                        var face = NeoForgeLevelBlockSpace.toFace(front);
                        var fitted = RackMount.fit(p.placeCell(), face, p.config(),
                                rackFaces(mc, owner.relative(front.getOpposite()), face));
                        return new PlacementPreview(clickedPos.immutable(), fallbackFace, owner, withPose(p, fitted));
                    })
                    .orElse(null);
        }
        if (clickedPos == null || hitLocation == null) return null;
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
        var effective = withPose(corePreview, config);
        return new PlacementPreview(
                clickedPos.immutable(),
                NeoForgeLevelBlockSpace.toDirection(effective.surfaceFace()),
                placePos,
                effective);
    }

    private static FreePlacePlacementController.PlacementPreview withPose(
            FreePlacePlacementController.PlacementPreview p, FreePlaceConfig pose) {
        return pose == p.config() ? p : new FreePlacePlacementController.PlacementPreview(
                p.placeCell(), p.surfaceFace(), p.hitPos(), p.surfacePatch(), pose, p.fineGrid());
    }

    private static List<SurfaceQuad> rackFaces(Minecraft mc, BlockPos support, Face front) {
        var renderer = HexieNeoForgeClientInit.renderConsumer();
        if (renderer == null || !mc.level.isLoaded(support)) return List.of();
        var root = PartStructures.resolve(mc.level, support);
        var pos = root == null || root.pos() == null ? support : root.pos();
        var faces = new ArrayList<SurfaceQuad>();
        var wall = NeoForgeLevelBlockSpace.toCell(support);
        var compiler = renderer.compiler();
        RackSurfaceSampler.collect(compiler.resolveWorldBlockMesh(mc.level, pos, mc.level.getBlockState(pos)),
                NeoForgeLevelBlockSpace.toCell(pos), wall, front, faces);
        var above = support.above().relative(NeoForgeLevelBlockSpace.toDirection(front));
        if (mc.level.isLoaded(above) && PanelExtensionBridge.definitionOf(mc.level.getBlockState(above))
                .extension() == PartCatalog.Extension.ROOF) {
            RackSurfaceSampler.collect(compiler.resolveWorldBlockMesh(mc.level, above, mc.level.getBlockState(above)),
                    NeoForgeLevelBlockSpace.toCell(above), wall, front, faces);
        }
        return faces;
    }

    /** The ghost, HUD and right click all use the same visible triangle as image stickers. */
    private static PlacementPreview rackPreview(Minecraft mc, ItemStack held, float partial) {
        var hit = NeoForgeWorldRenderBridge.pickRackSurface(mc, partial);
        if (hit == null) return null;
        var pos = hit.getBlockPos();
        var face = NeoForgeLevelBlockSpace.toFace(hit.getDirection());
        var v = hit.getLocation();
        boolean ctrl = Screen.hasControlDown();
        var faces = ctrl ? rackFaces(mc, pos, face) : List.<SurfaceQuad>of();
        var p = RackMount.place(NeoForgeLevelBlockSpace.toCell(pos), face, new Vec(v.x, v.y, v.z),
                ctrl, faces, true).orElse(null);
        if (p == null) return null;
        var owner = NeoForgeLevelBlockSpace.toBlockPos(p.placeCell());
        if (!mc.level.isLoaded(owner)) return null;
        if (!mc.level.getBlockState(owner).canBeReplaced()) {
            if (PanelExtensionBridge.definitionOf(mc.level.getBlockState(pos)).extension() != PartCatalog.Extension.ROOF)
                return null;
            p = RackMount.belowRoof(p,
                    c -> mc.level.getBlockState(NeoForgeLevelBlockSpace.toBlockPos(c)).canBeReplaced(),
                    c -> PanelExtensionBridge.definitionOf(mc.level.getBlockState(NeoForgeLevelBlockSpace.toBlockPos(c)))
                            .extension() == PartCatalog.Extension.SIDE).orElse(null);
            if (p == null) return null;
            owner = NeoForgeLevelBlockSpace.toBlockPos(p.placeCell());
        }
        var copy = FreePlaceNbtCodec.readCopiedConfig(held);
        var cfg = p.config();
        if (copy.isPresent()) {
            cfg = FreePlaceNbtCodec.applyCopiedPoseForPlacement(copy.get().withModel(cfg.modelId()),
                    cfg.yaw(), cfg.offsetX(), cfg.offsetY(), cfg.offsetZ(), ctrl);
        } else {
            cfg = CORE_CONTROLLER.snapToAdjacentRack(p, cell ->
                    mc.level.getBlockEntity(NeoForgeLevelBlockSpace.toBlockPos(cell)) instanceof FreePlaceBlockEntity be
                            ? be.config() : null);
        }
        if (cfg != p.config()) cfg = RackMount.fit(p.placeCell(), face, cfg, ctrl ? faces : rackFaces(mc, pos, face));
        return new PlacementPreview(pos, hit.getDirection(), owner, withPose(p, cfg));
    }

    /** Delegates Channel E 16×16 fine-grid + perimeter + yellow crosshair emission directly to {@code :core}. */
    public static GizmoOverlaySubmission buildGrid16Gizmo(String channelId, PlacementPreview preview) {
        return CORE_CONTROLLER.buildGridOverlay(channelId, preview == null ? null : preview.corePreview());
    }

    private static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || StickerClientController.isHoldingCustomSticker(mc.player)) return;
        // Occupancy and copied item data can change without a new tick or camera movement.
        PlacementPreview preview = activePreview();
        if (preview == null) {
            lastLabel = null;
            return;
        }
        if (lastLabel == null || !lastLabel.preview().equals(preview.corePreview())) {
            lastLabel = hudLabel(preview.corePreview());
        }
        CustomToolHud.draw(mc, event.getGuiGraphics(), lastLabel.background(), lastLabel.color(), lastLabel.text());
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
