package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.client.event.InputEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.DecalBatch;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.custom.protocol.DecalPlacement;
import willow.train.hexie.custom.sticker.DecalMeshes;
import willow.train.hexie.custom.sticker.DecalProjection;
import willow.train.hexie.custom.sticker.DecalProjection.Plane;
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
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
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
    private record Preview(DecalScene.Exposure exposure, boolean snap, String texture, long textureRevision) {}
    private Preview displayed;
    private final ProjectionIndex index = new ProjectionIndex();
    private long lastSample;
    private long retryDelay;
    private Request last;
    private record Request(SurfaceRay ray, DecalParams image, boolean snap, long assets, long windows) {}

    DecalTool(HexieV3NeoForgeRenderConsumer renderer, long group, String grid) {
        this.renderer = renderer;
        this.textures = new ProjectionTextures(renderer);
        this.group = group;
        this.grid = grid;
    }

    void clear() {
        dismiss();
        textures.clear();
        index.clear();
    }

    void invalidate(BlockPos pos) {
        if (last == null) return;
        var p = last.ray().origin();
        if (pos == null || pos.distToCenterSqr(p.x(), p.y(), p.z()) < 48 * 48) last = null;
    }

    void dismiss() {
        last = null;
        displayed = null;
    }

    boolean visible() { return displayed != null; }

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

    private DecalScene aim(Minecraft mc, SurfaceRay ray, float pt, DecalParams image, boolean snap) {
        if (ray == null) return null;
        double radius = Math.hypot(.5 * Math.hypot(image.width(), image.height()), DecalProjection.MAX_DEPTH);
        var scene = new DecalScene(mc.level, renderer, textures, index, ray, pt, radius);
        return scene.aim(image, snap) != null ? scene : null;
    }

    boolean confirm(Minecraft mc) {
        if (mc.level == null || mc.player == null || mc.getConnection() == null) return false;
        var state = StickerClientController.toolState();
        var image = state.localDecalParams();
        float pt = ClientRayPicker.partialTick(mc);
        try {
            var scene = mc.player.isShiftKeyDown() ? null :
                    aim(mc, ray(mc, pt), pt, image == null ? DecalParams.DEFAULT : image, Screen.hasControlDown());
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
                mc.player.displayClientMessage(Component.translatable("gui.hexie.sticker.no_opaque_surface"), true);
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
        var image = StickerClientController.toolState().localDecalParams();
        if (image == null || mc.player == null || mc.player.isShiftKeyDown()) {
            dismiss();
            return false;
        }
        float pt = ClientRayPicker.partialTick(mc);
        var request = new Request(ray(mc, pt), image, Screen.hasControlDown(),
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
            var scene = aim(mc, request.ray(), pt, image, request.snap());
            if (scene == null) return false;
            exposure = scene.expose();
            if (!scene.animated()) retryDelay = 500_000_000L;
        } catch (IllegalArgumentException tooComplex) {
            retryDelay = 1_000_000_000L;
            return false;
        }
        if (exposure.pieces().isEmpty()) return false;
        var next = new Preview(exposure, request.snap(), texture, spec.revision());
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
        pb.addGizmoOverlay(new GizmoOverlaySubmission(grid, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY,
                request.snap() ? precisionGrid(plane, image.rotationDegrees()) : List.of()));
        HexieCore.renderer().submit(pb.build());
        displayed = next;
        return true;
    }

    private static List<GizmoPrimitive> precisionGrid(Plane plane, double angle) {
        double c = Math.cos(Math.toRadians(angle)), s = Math.sin(Math.toRadians(angle));
        var x = plane.right().scale(c).subtract(plane.up().scale(s));
        var y = plane.right().scale(s).add(plane.up().scale(c));
        var center = plane.center().add(plane.normal().scale(.009));
        var lines = new ArrayList<GizmoPrimitive>(34);
        for (int i = -8; i <= 8; i++) {
            int color = i % 8 == 0 ? 0xCC66D9FF : 0x55FFFFFF;
            var a = center.add(x.scale(i / 16.0));
            var b = center.add(y.scale(i / 16.0));
            lines.add(GizmoPrimitive.line(a.subtract(y.scale(.5)), a.add(y.scale(.5)), color, 1.5f, true));
            lines.add(GizmoPrimitive.line(b.subtract(x.scale(.5)), b.add(x.scale(.5)), color, 1.5f, true));
        }
        return lines;
    }
}
