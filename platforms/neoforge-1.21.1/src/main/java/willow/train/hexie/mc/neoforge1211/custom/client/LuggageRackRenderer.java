package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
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
import willow.train.hexie.mc.neoforge1211.custom.LuggageRackStorage;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.render.RenderPose;

/** Only the cargo is dynamic. The rack mesh stays in the normal rigid free-place batch. */
public final class LuggageRackRenderer implements BlockEntityRenderer<FreePlaceBlockEntity> {
    private static final Cell ORIGIN = new Cell(0, 0, 0);
    private static final int RANGE = 32;
    private static final LinkedHashMap<String, ItemStack> STACKS = new LinkedHashMap<>(64, .75f, true);
    private static final IdentityHashMap<BakedModel, Fit> FITS = new IdentityHashMap<>();
    private static Level cacheLevel;

    public static void install() {
        NeoForge.EVENT_BUS.addListener(LuggageRackRenderer::renderMoving);
        NeoForge.EVENT_BUS.addListener(LuggageRackRenderer::renderHud);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> clear());
    }

    public static void clear() {
        STACKS.clear();
        FITS.clear();
        cacheLevel = null;
    }

    private static ItemStack stack(Level level, String value) {
        if (value.isEmpty()) return ItemStack.EMPTY;
        if (cacheLevel != level) {
            clear();
            cacheLevel = level;
        }
        var stack = STACKS.get(value);
        if (stack != null) return stack;
        try {
            stack = LuggageRackStorage.decode(value, level.registryAccess());
        } catch (IllegalArgumentException unavailable) {
            // Missing registry entry on this client. Never modify the server's original slot.
            stack = ItemStack.EMPTY;
        }
        if (STACKS.size() >= 256) STACKS.pollFirstEntry();
        STACKS.put(value, stack);
        return stack;
    }

    @Override
    public int getViewDistance() {
        return RANGE;
    }

    @Override
    public boolean shouldRender(FreePlaceBlockEntity be, Vec3 eye) {
        return be.rackData().hasCargo() && BlockEntityRenderer.super.shouldRender(be, eye);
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
            renderContents(be.rackData(), pose, buffers, light, be.getLevel());
        } finally {
            pose.popPose();
        }
    }

    /** Shared by the world, moving carriages, and the iTrains stage. Pose already includes the rack. */
    public static void renderContents(FreePlaceCellData data, PoseStack pose, MultiBufferSource buffers,
                                      int light, Level level) {
        if (level == null || !data.hasCargo()) return;
        var slot = LuggageRack.slot(data.rackProfile());
        renderSlot(stack(level, data.leftCargo()), true, slot, pose, buffers, light, level);
        renderSlot(stack(level, data.rightCargo()), false, slot, pose, buffers, light, level);
    }

    private static void renderSlot(ItemStack item, boolean left, LuggageRack.Slot slot, PoseStack pose, MultiBufferSource buffers,
                                   int light, Level level) {
        if (item.isEmpty()) return;
        var renderer = Minecraft.getInstance().getItemRenderer();
        var model = renderer.getModel(item, level, null, 0);
        // FIXED selects the inventory geometry for tools with a separate in-hand model.
        boolean inventory = item.is(Items.TRIDENT) || item.is(Items.SPYGLASS);
        if (FITS.size() >= 512) FITS.clear();
        Fit fit = inventory ? Fit.SPRITE : FITS.computeIfAbsent(model, Fit::measure);
        pose.pushPose();
        try {
            pose.translate(LuggageRack.centerX(left), slot.y(), slot.z());
            pose.mulPose(Axis.XP.rotation((float) slot.tilt()));
            float scale = (float)(fit.size * slot.size() / LuggageRack.SIZE);
            pose.scale(scale, scale, scale);
            pose.translate(-fit.centerX, -fit.bottom, -fit.centerZ);
            if (fit.flat) pose.mulPose(Axis.XP.rotationDegrees(Fit.TILT));
            renderer.render(item, inventory ? ItemDisplayContext.FIXED : ItemDisplayContext.NONE,
                    false, pose, buffers, light, OverlayTexture.NO_OVERLAY, model);
        } finally {
            pose.popPose();
        }
    }

    /** Align the lowest vertex with the net, including inset blocks, slabs and irregular sprites.
     * Use the same quad seed as ItemRenderer and measure each baked model only once per reload. */
    private record Fit(float size, boolean flat, double centerX, double bottom, double centerZ) {
        static final float TILT = 78;
        static final Fit SPRITE = new Fit((float) LuggageRack.SIZE, true, 0, -.135, 0);
        static final Fit CUBE = new Fit((float) LuggageRack.SIZE, false, 0, -.5, 0);

        static Fit measure(BakedModel model) {
            if (model.isCustomRenderer()) return CUBE;
            boolean flat = !model.isGui3d();
            double c = flat ? Math.cos(Math.toRadians(TILT)) : 1;
            double s = flat ? Math.sin(Math.toRadians(TILT)) : 0;
            double x0 = Double.POSITIVE_INFINITY, y0 = x0, z0 = x0;
            double x1 = -x0, y1 = -x0, z1 = -x0;
            var random = RandomSource.create(42);
            var faces = Direction.values();
            for (int i = 0; i <= faces.length; i++) {
                random.setSeed(42);
                for (var quad : model.getQuads(null, i == faces.length ? null : faces[i], random)) {
                    int[] vertices = quad.getVertices();
                    int stride = vertices.length / 4;
                    if (stride < 3) continue;
                    for (int v = 0; v < 4; v++) {
                        int at = v * stride;
                        double x = Float.intBitsToFloat(vertices[at]) - .5;
                        double sourceY = Float.intBitsToFloat(vertices[at + 1]) - .5;
                        double sourceZ = Float.intBitsToFloat(vertices[at + 2]) - .5;
                        double y = c * sourceY - s * sourceZ, z = s * sourceY + c * sourceZ;
                        x0 = Math.min(x0, x); x1 = Math.max(x1, x);
                        y0 = Math.min(y0, y); y1 = Math.max(y1, y);
                        z0 = Math.min(z0, z); z1 = Math.max(z1, z);
                    }
                }
            }
            double extent = Math.max(x1 - x0, Math.max(y1 - y0, z1 - z0));
            if (!(extent > 0) || !Double.isFinite(extent)) return flat ? SPRITE : CUBE;
            return new Fit((float) (LuggageRack.SIZE / Math.max(1, extent)), flat, (x0 + x1) / 2, y0, (z0 + z1) / 2);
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
                var rack = world.compose(localPose(cell, data));
                Vec p = rack.transformPoint(new Vec(.5, .65, 1 - data.rackProfile().depth() * .5));
                if (eye.distanceToSqr(p.x(), p.y(), p.z()) > RANGE * RANGE
                        || !event.getFrustum().isVisible(new AABB(p.x() - .6, p.y() - .6, p.z() - .6,
                                                                 p.x() + .6, p.y() + .6, p.z() + .6))) continue;
                pose.pushPose();
                try {
                    apply(pose, rack, eye);
                    int light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(p.x(), p.y(), p.z()));
                    renderContents(data, pose, buffers, light, mc.level);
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
        var stored = stack(mc.level, target.contents());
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
