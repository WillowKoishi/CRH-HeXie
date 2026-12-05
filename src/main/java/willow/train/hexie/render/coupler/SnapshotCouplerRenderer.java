package willow.train.hexie.render.coupler;

// split from willow/train/hexie/client/render/SnapshotCouplerRenderer.java

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.lib.util.RendererReloadCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.CreateCarriageBridge.SnapshotCouplerAnimationParametersView;
import willow.train.hexie.bridge.compat.SnapshotCarriageView;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointRenderStateView;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointVisualView;
import willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView;
import willow.train.hexie.bridge.world.CouplerBlockBridge.CouplerBlockView;
import willow.train.hexie.render.blockentity.coupler.CouplerBlockEntityRenderer;
import willow.train.hexie.render.carriage.SnapshotBogeyRenderInputs;
import willow.train.hexie.render.carriage.SnapshotBogeyTransforms;

/** Dispatches coupler parts in carriage space, preserving extension renderers that supply their own buffers. */
public final class SnapshotCouplerRenderer {
    private static final java.util.Map<Block, Renderer> RENDERERS = new java.util.IdentityHashMap<>();

    private static final RendererReloadCache<CouplingEndpointRenderStateView, BlockState> MOVING_STATES =
            new RendererReloadCache<>(saved -> {
                try {
                    return HexieBridges.coupling().couplerDataRegistry().renderState(saved);
                } catch (IllegalArgumentException missingBlock) {
                    return Blocks.AIR.defaultBlockState();
                }
            });

    /** Arm origin is the registered pivot; angles and extension are available for custom animation. */
    @FunctionalInterface
    public interface Renderer {
        void renderArm(BlockState state, SnapshotCouplerAnimationParametersView parameters, float partialTick,
                       PoseStack stack, MultiBufferSource buffers, int light, int overlay);

        /** Local articulation, such as a knuckle, shares the solved arm's transform. */
        default void renderArm(BlockState state, net.minecraft.world.level.block.entity.BlockEntity blockEntity,
                SnapshotCouplerAnimationParametersView parameters, float partialTick, PoseStack stack,
                MultiBufferSource buffers, int light, int overlay) {
            renderArm(state, parameters, partialTick, stack, buffers, light, overlay);
        }

        /** Base origin is the block's lower corner, rotated to the registered facing. */
        default void renderBase(BlockState state, PoseStack stack, MultiBufferSource buffers, int light, int overlay) {}

        /** Parts attached to the body, before applying the independent arm's pivot transform. */
        default void renderAttachedParts(BlockState state, SnapshotCouplerAnimationParametersView parameters,
                float partialTick, PoseStack stack, MultiBufferSource buffers, int light, int overlay) {}

        /** The displayed block entity owns local animations independently of the solved coupler arm. */
        default void renderAttachedParts(BlockState state, net.minecraft.world.level.block.entity.BlockEntity blockEntity,
                SnapshotCouplerAnimationParametersView parameters, float partialTick, PoseStack stack,
                MultiBufferSource buffers, int light, int overlay) {
            renderAttachedParts(state, parameters, partialTick, stack, buffers, light, overlay);
        }

        /** Free state in the world, where no runtime endpoint or coupling payload exists. */
        default void renderUncoupledAttachedParts(BlockState state, PoseStack stack,
                MultiBufferSource buffers, int light, int overlay) {}

        default void renderUncoupledAttachedParts(BlockState state,
                net.minecraft.world.level.block.entity.BlockEntity blockEntity, float partialTick, PoseStack stack,
                MultiBufferSource buffers, int light, int overlay) {
            renderUncoupledAttachedParts(state, stack, buffers, light, overlay);
        }

        /** Whether this coupler has a buffered overlay (text/decals) that must run even when Flywheel instances geometry. */
        default boolean hasOverlay() { return false; }

        /** Buffered overlay (e.g. surface lettering or decals) drawn in both static world and assembled contraptions. */
        default void renderOverlay(BlockState state, net.minecraft.world.level.block.entity.BlockEntity blockEntity,
                float partialTick, PoseStack stack, MultiBufferSource buffers, int light, int overlay) {}

        /** Buffered overlay with optional contraption block NBT fallback when the client BE is not yet instantiated. */
        default void renderOverlay(BlockState state, net.minecraft.world.level.block.entity.BlockEntity blockEntity,
                CompoundTag blockNbt, float partialTick, PoseStack stack, MultiBufferSource buffers, int light, int overlay) {
            renderOverlay(state, blockEntity, partialTick, stack, buffers, light, overlay);
        }

        /** Local block-space bounds, with the block facing already applied; null means no extra bounds. */
        default net.minecraft.world.phys.AABB attachedBounds(BlockState state) { return null; }
    }

    private SnapshotCouplerRenderer() {}

    /** Register on the client during setup; no concrete test models are loaded by this renderer. */
    public static void register(Block block, Renderer renderer) {
        RENDERERS.put(java.util.Objects.requireNonNull(block), java.util.Objects.requireNonNull(renderer));
    }

    public static net.minecraft.world.phys.AABB attachedBounds(BlockState state) {
        var renderer = RENDERERS.get(state.getBlock());
        return renderer == null ? null : renderer.attachedBounds(state);
    }

    /** Collector for GPU-retained world coupler attached parts (exact parity with {@link #renderWorldAttachedParts}). */
    @FunctionalInterface
    public interface WorldPartConsumer {
        void accept(dev.engine_room.flywheel.lib.model.baked.PartialModel model,
                    PoseStack pose,
                    BellowsGeometry.BellowsDeformation deformation);
    }

    public static boolean hasWorldOverlay(BlockState state) {
        var renderer = RENDERERS.get(state.getBlock());
        return renderer != null && renderer.hasOverlay();
    }

    /**
     * Collects all world-space uncoupled attached parts for {@code state} into {@code out}.
     * Returns {@code true} if fully supported (including couplers with zero attached parts),
     * or {@code false} if a custom/deforming-cable renderer requires the legacy buffered path.
     */
    public static boolean collectWorldAttachedParts(BlockState state, BlockEntity blockEntity,
                                                    float partialTick, PoseStack stack,
                                                    WorldPartConsumer out) {
        var hook = HexieBridges.couplerBlock().couplerBlock().of(state);
        var renderer = RENDERERS.get(state.getBlock());
        if (hook == null || renderer == null || hook.assembled(state)) return true;
        if (!(renderer instanceof CouplerModelParts parts)) return false;
        boolean[] unsupported = {false};
        CouplerModelParts.Sink sink = new CouplerModelParts.Sink() {
            @Override public void draw(dev.engine_room.flywheel.lib.model.baked.PartialModel model,
                                       PoseStack pose, BellowsGeometry.BellowsDeformation deformation) {
                if (model != null) out.accept(model, pose, deformation);
            }
            @Override public void drawShell(dev.engine_room.flywheel.lib.model.baked.PartialModel model, PoseStack pose) {
                if (model != null) out.accept(model, pose, null);
            }
            @Override public void cable(dev.engine_room.flywheel.lib.model.baked.PartialModel model,
                                        PoseStack pose, CableDeformation deformation) {
                unsupported[0] = true;
            }
        };
        stack.pushPose();
        stack.translate(.5, .5, .5);
        float yaw = switch (hook.facing(state)) {
            case EAST -> -90; case SOUTH -> 180; case WEST -> 90; default -> 0;
        };
        stack.mulPose(Axis.YP.rotationDegrees(yaw));
        stack.translate(-.5, -.5, -.5);
        parts.attached(state, blockEntity, null, partialTick, true, stack, sink);
        stack.popPose();
        return !unsupported[0];
    }

    /** Uses the same registered parts in the world; does not draw the static arm a second time. */
    public static void renderWorldAttachedParts(BlockState state, PoseStack stack,
            MultiBufferSource buffers, int light, int overlay) {
        renderWorldAttachedParts(state, null, 1, stack, buffers, light, overlay);
    }

    public static void renderWorldAttachedParts(BlockState state,
            net.minecraft.world.level.block.entity.BlockEntity blockEntity, float partialTick, PoseStack stack,
            MultiBufferSource buffers, int light, int overlay) {
        var hook = HexieBridges.couplerBlock().couplerBlock().of(state);
        var renderer = RENDERERS.get(state.getBlock());
        if (hook == null || renderer == null || hook.assembled(state)) return;
        stack.pushPose();
        stack.translate(.5, .5, .5);
        float yaw = switch (hook.facing(state)) {
            case EAST -> -90; case SOUTH -> 180; case WEST -> 90; default -> 0;
        };
        stack.mulPose(Axis.YP.rotationDegrees(yaw));
        stack.translate(-.5, -.5, -.5);
        renderer.renderUncoupledAttachedParts(state, blockEntity, partialTick, stack, buffers, light, overlay);
        stack.popPose();
    }

    /** Renders buffered markings/overlays in both static world blocks and assembled Create contraptions. */
    public static void renderWorldOverlay(BlockState state,
            net.minecraft.world.level.block.entity.BlockEntity blockEntity, float partialTick, PoseStack stack,
            MultiBufferSource buffers, int light, int overlay) {
        var hook = HexieBridges.couplerBlock().couplerBlock().of(state);
        var renderer = RENDERERS.get(state.getBlock());
        if (hook == null || renderer == null) return;
        stack.pushPose();
        stack.translate(.5, .5, .5);
        float yaw = switch (hook.facing(state)) {
            case EAST -> -90; case SOUTH -> 180; case WEST -> 90; default -> 0;
        };
        stack.mulPose(Axis.YP.rotationDegrees(yaw));
        stack.translate(-.5, -.5, -.5);
        renderer.renderOverlay(state, blockEntity, partialTick, stack, buffers, light, overlay);
        stack.popPose();
    }

    private static void mount(PoseStack stack, BlockPos position, double floorOffset, String facing) {
        stack.translate(position.getX() + .5, position.getY() + .5 - floorOffset, position.getZ() + .5);
        float yaw = switch (facing) {
            case "EAST" -> -90; case "SOUTH" -> 180; case "WEST" -> 90; default -> 0;
        };
        stack.mulPose(Axis.YP.rotationDegrees(yaw));
        stack.translate(-.5, -.5, -.5);
    }

    private static void alignMovingModel(PoseStack stack, CouplingEndpointVisualView visual) {
        var pivot = visual.origin();
        var offset = visual.movingOffset();
        stack.translate(-.5 - pivot.x() + offset.x(), -.5 - pivot.y() + offset.y(), -.5 - pivot.z() + offset.z());
    }

    public static void render(SnapshotCarriageView entity, float partialTick, PoseStack stack,
                              MultiBufferSource buffers, int overlay) {
        var animation = entity.couplerAnimation();
        if (animation.frames().isEmpty()) return;
        // Fast path when Flywheel instancing owns couplers: skip PoseStack push/applyLocalTransforms/pop
        // unless at least one coupler on this carriage actually needs buffered geometry, overlay, or rescue adapter!
        if (VisualizationManager.supportsVisualization(entity.asEntity().level())) {
            var blocks = entity.asEntity().getContraption().getBlocks();
            boolean anyBuffered = false;
            boolean inShadow = willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass();
            var frames = animation.frames();
            var paramsList = animation.parameters();
            for (int i = 0, n = frames.size(); i < n; i++) {
                var block = blocks.get(frames.get(i).position());
                if (block == null) continue;
                var renderer = RENDERERS.get(block.state().getBlock());
                if (renderer != null && (!(renderer instanceof CouplerModelParts) || (!inShadow && renderer.hasOverlay()))) {
                    anyBuffered = true;
                    break;
                }
                if (i < paramsList.size()) {
                    var params = paramsList.get(i);
                    if (params != null) {
                        if (params.attachment() != null) {
                            anyBuffered = true;
                            break;
                        }
                        var vis = params.visual();
                        if (vis != null && vis.moving() != null) {
                            var ms = MOVING_STATES.get(vis.moving());
                            if (ms == null || ms.getRenderShape() != RenderShape.MODEL) {
                                anyBuffered = true;
                                break;
                            }
                        }
                    }
                }
            }
            if (!anyBuffered) return;
        }
        stack.pushPose();
        HexieBridges.Client.createCarriageClient().snapshotCarriageEntity().applyLocalTransforms(entity, stack, partialTick);
        renderParts(entity, partialTick, stack, buffers, overlay, null);
        stack.popPose();
    }

    /** The visual passes a carriage-local stack; the ordinary renderer supplies the same stack in world space. */
    static void renderParts(SnapshotCarriageView entity, float partialTick, PoseStack stack, MultiBufferSource buffers,
                            int overlay, SnapshotCouplerVisual instances) {
        var animation = entity.couplerAnimation();
        if (animation.frames().isEmpty()) return;
        var client = entity.asEntity().getContraption().getOrCreateClientContraptionLazy();
        boolean instanced = instances != null || VisualizationManager.supportsVisualization(entity.asEntity().level());
        for (int i = 0; i < animation.frames().size(); i++) {
            var frame = animation.frame(i, partialTick);
            var block = entity.asEntity().getContraption().getBlocks().get(frame.position());
            if (block == null) continue;
            var parameters = i < animation.parameters().size() ? animation.parameters(i, partialTick) : null;
            var visual = parameters == null ? null : parameters.visual();
            var hook = block.state().getBlock() instanceof CouplerBlockView registered ? registered : null;
            if (visual == null && hook == null) continue;
            String facing = visual != null ? visual.facing().name() : hook.facing(block.state()).name();
            var renderer = RENDERERS.get(block.state().getBlock());
            var parts = renderer instanceof CouplerModelParts p ? p : null;
            boolean drawRegistered = renderer != null && (instances != null ? parts != null : !instanced || parts == null);
            boolean drawOverlay = instances == null && renderer != null && renderer.hasOverlay()
                    && !willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass();
            boolean hasMoving = visual != null && visual.moving() != null;
            var movingState = hasMoving ? MOVING_STATES.get(visual.moving()) : null;
            boolean baked = hasMoving && movingState.getRenderShape() == RenderShape.MODEL;
            boolean drawMoving = hasMoving && (instances != null ? baked : !instanced || !baked);
            var attachment = parameters == null ? null : parameters.attachment();
            if (!drawRegistered && !drawOverlay && !drawMoving && (instances != null || attachment == null)) continue;
            int light = SnapshotBogeyRenderInputs.light(entity, frame, partialTick);
            if (instances != null) instances.light = light;
            var blockEntity = drawRegistered || drawOverlay || attachment != null ? client.getBlockEntity(frame.position()) : null;
            if (drawRegistered) {
                stack.pushPose();
                // Bellows remain attached to the body's floor. Unlike an independent coupler base,
                // their mount must not subtract floorOffset when the body height is adjusted.
                mount(stack, frame.position(), 0, facing);
                if (instances != null) parts.attached(block.state(), blockEntity, parameters, partialTick, false, stack, instances);
                else renderer.renderAttachedParts(block.state(), blockEntity, parameters, partialTick,
                        stack, buffers, light, overlay);
                stack.popPose();
            }
            if (drawOverlay) {
                stack.pushPose();
                mount(stack, frame.position(), 0, facing);
                renderer.renderOverlay(block.state(), blockEntity, block.nbt(), partialTick, stack, buffers, light, overlay);
                stack.popPose();
            }
            if (drawRegistered && animation.floorOffset() != 0) {
                // The body mesh moved with the floor; this fixed base follows the body's heading at its old height.
                stack.pushPose();
                mount(stack, frame.position(), animation.floorOffset(), facing);
                if (instances != null) parts.base(stack, instances);
                else renderer.renderBase(block.state(), stack, buffers, light, overlay);
                stack.popPose();
            }
            stack.pushPose();
            SnapshotBogeyTransforms.transform(stack, frame);
            if (drawMoving) {
                stack.pushPose();
                alignMovingModel(stack, visual);
                if (instances != null) {
                    instances.moving(client, frame.position(), movingState, stack);
                } else {
                    var dispatcher = Minecraft.getInstance().getBlockRenderer();
                    var world = client.getRenderLevel();
                    var model = dispatcher.getBlockModel(movingState);
                    var data = model.getModelData(world, frame.position(), movingState, world.getModelData(frame.position()));
                    dispatcher.renderSingleBlock(movingState, stack, buffers, light, overlay, data, null);
                }
                stack.popPose();
            } else if (drawRegistered && !hasMoving) {
                if (instances != null) parts.arm(block.state(), blockEntity, parameters, partialTick, stack, instances);
                else renderer.renderArm(block.state(), blockEntity, parameters, partialTick, stack, buffers, light, overlay);
            }
            if (attachment != null && instances == null) {
                var complete = attachment.complete();
                var pivot = attachment.pivot();
                stack.translate(complete.x() - pivot.x(), complete.y() - pivot.y(), complete.z() - pivot.z());
                float knuckleProgress = blockEntity instanceof CouplerBlockEntityView display
                        ? display.rescueKnuckleProgress(partialTick)
                        : HexieBridges.couplerBlock().rescueCouplerState().progress(
                                block.nbt(), entity.asEntity().level().getGameTime(), partialTick);
                CouplerBlockEntityRenderer.renderAdapter(attachment.adapter(), attachment.reversed(), knuckleProgress,
                        entity.asEntity().level(), stack, buffers, light, overlay);
            }
            stack.popPose();
        }
    }
}
