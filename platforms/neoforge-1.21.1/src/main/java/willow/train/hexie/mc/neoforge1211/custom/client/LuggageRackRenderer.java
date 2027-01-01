package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Quaternionf;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.render.RenderPose;

/** Retained items are part of the scene. Only native overrides, previews and HUD use this adapter. */
public final class LuggageRackRenderer implements BlockEntityRenderer<FreePlaceBlockEntity> {
    private static final Cell ORIGIN = new Cell(0, 0, 0);
    private static final int RANGE = 32;

    public static void install() {
        NeoForge.EVENT_BUS.addListener(LuggageRackRenderer::renderMoving);
        NeoForge.EVENT_BUS.addListener(LuggageRackRenderer::renderHud);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> clear());
    }

    public static void clear() {
        RackCargoAssets.clear();
    }

    /** Per-instance check, including mixed native and retained slots. Never cache by BE type. */
    public static boolean needsNative(FreePlaceBlockEntity be) {
        return needsNative(be.rackData(), be.getLevel());
    }

    private static boolean needsNative(FreePlaceCellData data, Level level) {
        return level != null && (nativeSlot(level, data.leftCargo()) || nativeSlot(level, data.rightCargo()));
    }

    private static boolean nativeSlot(Level level, String value) {
        return !value.isEmpty() && RackCargoAssets.get(level, value).visual().display() == null;
    }

    @Override
    public int getViewDistance() {
        return RANGE;
    }

    @Override
    public boolean shouldRender(FreePlaceBlockEntity be, Vec3 eye) {
        return BlockEntityRenderer.super.shouldRender(be, eye) && needsNative(be);
    }

    @Override
    public AABB getRenderBoundingBox(FreePlaceBlockEntity be) {
        return new AABB(be.getBlockPos()).inflate(FreePlaceConfig.MAX_OFFSET + .5);
    }

    @Override
    public void render(FreePlaceBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers,
                       int light, int overlay) {
        if (!be.rackData().hasCargo() || be.getLevel() == null) return;
        pose.pushPose();
        try {
            apply(pose, CustomSceneEmitter.computeFreePlacePose(ORIGIN, be.config()), Vec3.ZERO);
            renderContents(be.rackData(), pose, buffers, light, be.getLevel(), false);
        } finally {
            pose.popPose();
        }
    }

    /** Preview buffers are independent of the retained world and need both types of item. */
    public static void renderContents(FreePlaceCellData data, PoseStack pose, MultiBufferSource buffers,
                                      int light, Level level) {
        renderContents(data, pose, buffers, light, level, true);
    }

    private static void renderContents(FreePlaceCellData data, PoseStack pose, MultiBufferSource buffers,
                                       int light, Level level, boolean preview) {
        if (level == null || !data.hasCargo()) return;
        var slot = LuggageRack.slot(data.rackProfile());
        renderSlot(data.leftCargo(), true, slot, pose, buffers, light, level, preview);
        renderSlot(data.rightCargo(), false, slot, pose, buffers, light, level, preview);
    }

    private static void renderSlot(String value, boolean left, LuggageRack.Slot slot, PoseStack pose,
                                   MultiBufferSource buffers, int light, Level level, boolean preview) {
        if (value.isEmpty()) return;
        var entry = RackCargoAssets.get(level, value);
        var item = entry.stack();
        var display = entry.visual().display();
        if (item.isEmpty() || (!preview && display != null)) return;
        if (display != null && display.isSuitcaseModel()) return;
        pose.pushPose();
        try {
            var local = entry.visual().fit().pose(slot, left);
            apply(pose, local, Vec3.ZERO);
            float scale = (float) local.scale().x();
            pose.scale(scale, scale, scale);
            if (display != null) {
                LuggageRackVisual.drawItem(display.mesh().triangles(), pose, buffers, light);
                return;
            }
            var renderer = Minecraft.getInstance().getItemRenderer();
            boolean inventory = item.is(Items.TRIDENT) || item.is(Items.SPYGLASS);
            renderer.render(item, inventory ? ItemDisplayContext.FIXED : ItemDisplayContext.NONE,
                    false, pose, buffers, light, OverlayTexture.NO_OVERLAY, renderer.getModel(item, level, null, 0));
        } finally {
            pose.popPose();
        }
    }

    private static RenderPose localPose(Cell cell, FreePlaceCellData data) {
        return CustomSceneEmitter.computeFreePlacePose(cell, FreePlaceConfig.fromCellData(FreePlaceModel.LUGGAGE_RACK.blockId(), data));
    }

    private static void apply(PoseStack stack, RenderPose transform, Vec3 camera) {
        var t = transform.translation();
        var q = transform.rotation();
        stack.translate(t.x() - camera.x, t.y() - camera.y, t.z() - camera.z);
        stack.mulPose(new Quaternionf((float) q.x(), (float) q.y(), (float) q.z(), (float) q.w()));
    }

    private static void renderMoving(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        var eye = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        for (var car : NeoForgeConsistClientBridge.allCurrentPoses()) {
            var id = car.carriageId();
            var racks = NeoForgeConsistClientBridge.rackCells(id);
            if (racks.isEmpty()) continue;
            var body = NeoForgeConsistClientBridge.clientBody(id).orElse(null);
            if (body == null) continue;
            var world = NeoForgeConsistClientBridge.interpolatedRenderPose(id, partial).orElse(null);
            if (world == null) continue;
            double radius = RANGE + NeoForgeConsistClientBridge.carriageRadius(id);
            var origin = world.translation();
            if (eye.distanceToSqr(origin.x(), origin.y(), origin.z()) > radius * radius) continue;
            for (var cell : racks) {
                var state = body.cells().get(cell);
                if (state == null || !(state.payload().orElse(null) instanceof FreePlaceCellData data) || !data.hasCargo()) continue;
                if (!needsNative(data, mc.level)) continue;
                var rack = world.compose(localPose(cell, data));
                Vec p = rack.transformPoint(new Vec(.5, .65, 1 - data.rackProfile().depth() * .5));
                if (eye.distanceToSqr(p.x(), p.y(), p.z()) > RANGE * RANGE
                        || !event.getFrustum().isVisible(new AABB(p.x() - .6, p.y() - .6, p.z() - .6,
                                                                 p.x() + .6, p.y() + .6, p.z() + .6))) continue;
                pose.pushPose();
                try {
                    apply(pose, rack, eye);
                    int light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(p.x(), p.y(), p.z()));
                    renderContents(data, pose, buffers, light, mc.level, false);
                } finally {
                    pose.popPose();
                }
            }
        }
        Target target = target(mc, partial);
        if (target != null) {
            pose.pushPose();
            try {
                apply(pose, target.pose(), eye);
                double x = LuggageRack.centerX(target.left());
                var bounds = target.profile().bounds();
                double top = target.contents().isEmpty() ? bounds.maxY()
                        : LuggageRack.slot(target.profile()).box(target.left()).maxY();
                LevelRenderer.renderLineBox(pose, buffers.getBuffer(RenderType.lines()),
                        x - .235, bounds.minY(), bounds.minZ(), x + .235, top, .995, .58f, .9f, 1f, .8f);
            } finally {
                pose.popPose();
            }
        }
    }

    private record Target(RenderPose pose, boolean left, String contents, RackProfile profile) {}

    private static Target target(Minecraft mc, float partial) {
        if (mc.level == null || mc.player == null || mc.player.isSpectator() || mc.player.isShiftKeyDown()
                || mc.screen != null || mc.options.hideGui || FreePlaceBlock.reservedTool(mc.player.getMainHandItem())) return null;
        var pick = ClientRayPicker.current(mc);
        var car = pick.carriageHit();
        FreePlaceCellData data;
        RenderPose world;
        Vec relative;
        if (car != null) {
            var body = NeoForgeConsistClientBridge.clientBody(car.carriageId()).orElse(null);
            var cell = car.localCell();
            var state = body == null ? null : body.cells().get(cell);
            if (state == null || !FreePlaceModel.LUGGAGE_RACK.blockId().equals(state.blockId())) return null;
            data = state.payloadAs(FreePlaceCellData.class).orElse(FreePlaceCellData.DEFAULT);
            var frame = NeoForgeConsistClientBridge.interpolatedRenderPose(car.carriageId(), partial).orElse(null);
            if (frame == null) return null;
            world = frame.compose(localPose(cell, data));
            relative = car.localPoint().subtract(new Vec(cell.x(), cell.y(), cell.z()));
        } else {
            var hit = pick.worldBlock();
            if (hit == null) return null;
            var pos = hit.getBlockPos();
            if (!(mc.level.getBlockState(pos).getBlock() instanceof FreePlaceBlock fp) || !fp.isLuggageRack()
                    || !(mc.level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)) return null;
            data = be.rackData();
            world = SableCompatHooks.render(mc.level, pos, partial).poseAt(pos).compose(localPose(ORIGIN, data));
            var point = hit.getLocation().subtract(Vec3.atLowerCornerOf(pos));
            relative = new Vec(point.x, point.y, point.z);
        }
        boolean left = LuggageRack.leftAt(FreePlaceConfig.fromCellData(data), relative);
        return new Target(world, left, LuggageRack.contents(data, left), data.rackProfile());
    }

    private static void renderHud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        Target target = target(mc, event.getPartialTick().getGameTimeDeltaPartialTick(false));
        if (target == null) return;
        var side = Component.translatable(target.left() ? "hud.hexie.rack.left" : "hud.hexie.rack.right");
        var held = mc.player.getMainHandItem();
        var stored = RackCargoAssets.get(mc.level, target.contents()).stack();
        if (held.isEmpty() && stored.isEmpty()
                && willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents.isSuitcase(mc.player.getOffhandItem())) {
            held = mc.player.getOffhandItem();
        }
        Component text;
        if (!target.contents().isEmpty() && stored.isEmpty()) text = Component.translatable("hud.hexie.rack.failed");
        else if (held.isEmpty()) text = stored.isEmpty() ? side
                : Component.translatable("hud.hexie.rack.take", side, stored.getHoverName(), stored.getCount());
        else if (!stored.isEmpty() && !ItemStack.isSameItemSameComponents(held, stored))
            text = Component.translatable("hud.hexie.rack.occupied");
        else if (!stored.isEmpty() && stored.getCount() >= stored.getMaxStackSize())
            text = Component.translatable("hud.hexie.rack.full");
        else text = Component.translatable("hud.hexie.rack.put", side, held.getHoverName());
        CustomToolHud.draw(mc, event.getGuiGraphics(), 0xaa102333, 0xffdceffd, text);
    }
}
