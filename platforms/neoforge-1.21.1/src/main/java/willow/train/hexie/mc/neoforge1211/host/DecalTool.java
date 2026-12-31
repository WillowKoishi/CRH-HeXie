package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.DecalBatch;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.protocol.DecalPlacement;
import willow.train.hexie.custom.sticker.DecalMeshes;
import willow.train.hexie.custom.sticker.DecalProjection.Plane;
import willow.train.hexie.custom.sticker.DecalProjection.Range;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.mc.neoforge1211.render.ProjectionTextures;
import willow.train.hexie.mc.neoforge1211.signage.PanelAttachmentRemoval;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/** Client-only tool. Resolve the whole exposure before enqueueing either the PNG or its fragments. */
final class DecalTool {
    private static final String PREVIEW = "hexie:projected/preview";
    private final HexieV3NeoForgeRenderConsumer renderer;
    private final ProjectionTextures textures;
    private final long group;
    private final String grid;
    private long revision;
    private boolean filterSurfaces = true;
    private record Preview(DecalScene.Exposure exposure, String texture, long textureRevision) {}
    private Preview displayed;
    private final ProjectionIndex index = new ProjectionIndex();
    private long lastSample;
    private long retryDelay;
    private Request last;
    private record Request(SurfaceRay ray, DecalParams image, Range range, boolean filterSurfaces, long assets, long windows) {}
    private record RackRay(SurfaceRay ray, double reach, long tick, long assets, BlockPos block, Vec3 hit) {}
    private RackRay lastRack;
    private BlockHitResult rackHit;
    private float rackPartial;

    DecalTool(HexieV3NeoForgeRenderConsumer renderer, long group, String grid) {
        this.renderer = renderer;
        this.textures = new ProjectionTextures(renderer);
        this.group = group;
        this.grid = grid;
    }

    void clear() {
        dismiss();
        lastRack = null;
        rackHit = null;
        filterSurfaces = true;
        textures.clear();
        index.clear();
    }

    void invalidate(BlockPos pos) {
        lastRack = null; // A Sable plot's storage position can be far from the camera.
        if (last == null) return;
        var p = last.ray().origin();
        if (pos == null || pos.distToCenterSqr(p.x(), p.y(), p.z()) < 48 * 48) last = null;
    }

    void dismiss() {
        last = null;
        displayed = null;
    }

    boolean visible() { return displayed != null; }

    boolean filterSurfaces() { return filterSurfaces; }

    // Consume the press before vanilla queues an attack. Releases still reach the input handlers.
    void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT || event.getAction() != GLFW.GLFW_PRESS
                || event.isCanceled()) return;
        Minecraft mc = Minecraft.getInstance();
        if (!NeoForgeRayPickClientHooks.isGameplayActive(mc) || NeoForgeRayPickClientHooks.isInputBlocked(mc)
                || !mc.mouseHandler.isMouseGrabbed() || !mc.player.mayBuild()
                || StickerClientController.heldMode(mc.player) != StickerMode.DECAL
                || StickerClientController.isFreeCamActive() || NeoForgeRayPickClientHooks.captureSession().isCapturing()) return;
        event.setCanceled(true);
        filterSurfaces = !filterSurfaces;
        last = null; // Bypass the sampling delay, but allow reuse of identical preview geometry.
        mc.player.displayClientMessage(Component.translatable(StickerClientController.imageFilterKey(filterSurfaces)), true);
    }

    void onUse(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || event.isCanceled()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.player.isSpectator()
                || !mc.player.mayBuild() || StickerClientController.isFreeCamActive()
                || NeoForgeRayPickClientHooks.captureSession().isCapturing()) return;
        var held = mc.player.getItemInHand(event.getHand());
        if (held.isEmpty() && event.getHand() == InteractionHand.MAIN_HAND) held = mc.player.getOffhandItem();
        if (held.getItem() instanceof CustomStickerItem item && item.mode() == StickerMode.DECAL) {
            event.setCanceled(true);
            event.setSwingHand(confirm(mc));
        } else if (PanelAttachmentRemoval.isWhiteBrush(held)) {
            float pt = ClientRayPicker.partialTick(mc);
            SurfaceRay ray = ray(mc, pt);
            if (ray == null) return;
            UUID id;
            try {
                id = new DecalScene(mc.level, renderer, textures, index, ray, pt, 0).brush();
            } catch (IllegalArgumentException tooComplex) {
                event.setCanceled(true);
                event.setSwingHand(false);
                mc.player.displayClientMessage(Component.translatable("gui.hexie.sticker.projection_too_complex"), true);
                return;
            }
            if (id == null) return; // Window, legacy sticker and sign handlers still get their normal click.
            event.setCanceled(true);
            event.setSwingHand(CustomNetworkHandlers.eraseProjection(id));
        }
    }

    private static SurfaceRay ray(Minecraft mc, float pt) {
        return NeoForgeRayPickBridge.toSurfaceRay(ClientRayPicker.eye(mc, pt), mc.player.getViewVector(pt));
    }

    /** The HUD, model preview and item use can query the same ray in one frame.
     * Reuse the projection index and texture masks without building an image exposure. */
    BlockHitResult pickRackSurface(Minecraft mc, float pt) {
        if (mc == null || mc.level == null || mc.player == null) return null;
        var ray = ray(mc, pt);
        double reach = Math.min(mc.player.blockInteractionRange(), Math.sqrt(CustomNetOps.REACH_FREE_PLACE_PLACE_SQ));
        if (ray == null || !(reach > 0)) return null;
        var nativeHit = mc.hitResult;
        var request = new RackRay(ray, reach, mc.level.getGameTime(), CustomClientAssetCache.generation(),
                nativeHit instanceof BlockHitResult block ? block.getBlockPos() : null,
                nativeHit == null || nativeHit.getType() == HitResult.Type.MISS ? null : nativeHit.getLocation());
        if (request.equals(lastRack) && (Float.isNaN(rackPartial) || rackPartial == pt)) return rackHit;
        try {
            var scene = new DecalScene(mc.level, renderer, textures, index, ray, pt, 0, reach);
            rackHit = scene.rackSurface(nativeHit);
            rackPartial = scene.animated() ? pt : Float.NaN;
        } catch (IllegalArgumentException tooComplex) {
            rackHit = null;
            rackPartial = pt;
        }
        lastRack = request;
        return rackHit;
    }

    private DecalScene aim(Minecraft mc, SurfaceRay ray, float pt, DecalParams image, Range range) {
        if (ray == null) return null;
        double radius = Math.hypot(.5 * Math.hypot(image.width(), image.height()), range.reach());
        var scene = new DecalScene(mc.level, renderer, textures, index, ray, pt, radius);
        return scene.aim(image, range, filterSurfaces) != null ? scene : null;
    }

    boolean confirm(Minecraft mc) {
        if (mc.level == null || mc.player == null || mc.getConnection() == null) return false;
        var state = StickerClientController.toolState();
        var image = state.localDecalParams();
        float pt = ClientRayPicker.partialTick(mc);
        try {
            var scene = mc.player.isShiftKeyDown() ? null :
                    aim(mc, ray(mc, pt), pt, image == null ? DecalParams.DEFAULT : image, state.projectionRange());
            if (scene == null) {
                StickerClientController.openSettingsScreen(StickerMode.DECAL);
                return false;
            }
            if (image == null) {
                mc.player.displayClientMessage(Component.translatable(StickerEditorController.KEY_SELECT_IMAGE_FIRST), true);
                return false;
            }
            var exposure = scene.expose();
            if (exposure.pieces().isEmpty()) {
                mc.player.displayClientMessage(Component.translatable(filterSurfaces
                        ? "gui.hexie.sticker.no_opaque_surface" : "gui.hexie.sticker.no_surface"), true);
                return false;
            }
            var edit = new DecalPlacement(UUID.randomUUID(), image,
                    exposure.pieces().stream().map(DecalScene.Piece::data).toList());
            if (!state.isHashUploaded(image.imageHash())) {
                var snapshot = state.snapshotLocalDecal().orElse(null);
                if (snapshot == null || !snapshot.decalParams().equals(image)) return false;
                if (!CustomNetworkHandlers.sendAssetUpload(AssetKind.STICKER_PNG, snapshot.hash(), snapshot.pngBytes())) return false;
            }
            if (CustomNetworkHandlers.sendProjection(edit)) return true;
        } catch (IllegalArgumentException tooComplex) {
            // An over-budget exposure is never truncated to a partial placement.
        }
        mc.player.displayClientMessage(Component.translatable("gui.hexie.sticker.projection_too_complex"), true);
        return false;
    }

    boolean preview(Minecraft mc, long tick) {
        var state = StickerClientController.toolState();
        var image = state.localDecalParams();
        if (image == null || mc.player == null || mc.player.isShiftKeyDown()) {
            dismiss();
            return false;
        }
        float pt = ClientRayPicker.partialTick(mc);
        var request = new Request(ray(mc, pt), image, state.projectionRange(), filterSurfaces,
                CustomClientAssetCache.generation(), StickerClientController.cutoutEpoch());
        long now = System.nanoTime();
        if (request.ray() == null) {
            dismiss();
            return false;
        }
        if (last != null && now - lastSample < (request.equals(last) ? retryDelay : 25_000_000L)) return visible();
        retryDelay = 50_000_000L;
        last = request;
        lastSample = now;
        Preview previous = displayed;
        displayed = null;
        String texture = "decal:" + image.imageHash();
        var spec = CustomClientAssetCache.textureForHash(texture, image.imageHash());
        if (spec == null) return false;
        DecalScene.Exposure exposure;
        try {
            var scene = aim(mc, request.ray(), pt, image, request.range());
            if (scene == null) return false;
            exposure = scene.expose();
            if (!scene.animated()) retryDelay = 500_000_000L;
        } catch (IllegalArgumentException tooComplex) {
            retryDelay = 1_000_000_000L;
            return false;
        }
        if (exposure.pieces().isEmpty()) return false;
        var next = new Preview(exposure, texture, spec.revision());
        if (next.equals(previous)) {
            displayed = previous;
            return true;
        }
        Plane plane = exposure.plane();
        var center = plane.center();
        Mat4 relative = Mat4.translation(-center.x(), -center.y(), -center.z());
        var triangles = new ArrayList<ProceduralMeshSpec.Tri>();
        String previewMaterial = DecalBatch.layeredMaterial(texture, Long.MAX_VALUE);
        for (var piece : exposure.pieces()) {
            DecalMeshes.append(triangles, piece.data().mesh(), relative.mul(piece.toWorld()), previewMaterial);
        }
        if (triangles.isEmpty()) return false;
        var pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tick, 0f);
        pb.addDynamicTexture(spec);
        pb.addProceduralMesh(ProceduralMeshSpec.temporary(PREVIEW, ++revision, triangles));
        var at = center.add(plane.normal().scale(.003));
        var ghost = new ModelPartRef(PREVIEW, "translucent", RenderPose.IDENTITY,
                InstanceParams.DEFAULT.withTint(0xCCFFFFFF));
        pb.addGroup(new ActionGroupFrame(group, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision, RenderPose.translated(at.x(), at.y(), at.z()), Optional.empty(), List.of(ghost), InstanceParams.DEFAULT));
        // Clear any grid left behind by the window or free placement tool.
        pb.addGizmoOverlay(new GizmoOverlaySubmission(grid, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(pb.build());
        displayed = next;
        return true;
    }
}
