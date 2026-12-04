package willow.train.hexie.render.bogey;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.simibubi.create.content.trains.bogey.BogeySizes;
import com.simibubi.create.content.trains.bogey.BogeyVisual;
import com.simibubi.create.foundation.render.SpecialModels;
import dev.engine_room.flywheel.api.instance.Instance;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.lib.instance.InstanceTypes;
import dev.engine_room.flywheel.lib.instance.TransformedInstance;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.railway.TrackRegistryBridge;
import willow.train.hexie.bridge.render.BogeyRenderBridge.SimpleBogeyRendererBogeyModelDataView;
import willow.train.hexie.bridge.render.BogeyRenderBridge.SimpleBogeyRendererView;
import willow.train.hexie.bridge.world.WorldBlockBridge;

/** Shares each bogey's animation transforms between Create's renderer and Flywheel visual. */
public abstract class SimpleBogeyRenderer implements SimpleBogeyRendererView {
    // Flywheel may update different visuals using the same renderer concurrently.
    private final ThreadLocal<BiConsumer<Part, Matrix4f>> instanceOutput = new ThreadLocal<>();
    private final ThreadLocal<Matrix4f> instanceTransform = ThreadLocal.withInitial(Matrix4f::new);
    public record Part(PartialModel model, boolean reversed) {}
    private final ThreadLocal<Boolean> reversedPass = new ThreadLocal<>();
    private int overlay;

    /** Evaluates animated part transforms without emitting Flywheel instances or CPU vertices. */
    public final void collectParts(CompoundTag bogeyData, float wheelAngle, PoseStack poseStack,
                                   boolean inContraption, BiConsumer<Part, Matrix4f> sink) {
        BiConsumer<Part, Matrix4f> previousOutput = instanceOutput.get();
        instanceOutput.set(sink);
        poseStack.pushPose();
        try {
            renderParts(bogeyData, wheelAngle, poseStack, 0, null, inContraption);
        } finally {
            poseStack.popPose();
            if (previousOutput == null) instanceOutput.remove();
            else instanceOutput.set(previousOutput);
        }
    }

    public abstract BogeySizes.BogeySize getSize();

    public abstract void render(CompoundTag bogeyData, float wheelAngle, PoseStack poseStack,
            int light, VertexConsumer buffer, boolean inContraption);

    @Override
    public final void render(CompoundTag bogeyData, float wheelAngle, float partialTick,
            PoseStack poseStack, MultiBufferSource buffers, int light, int overlay,
            boolean inContraption) {
        this.overlay = overlay;
        poseStack.pushPose();
        try {
            renderParts(bogeyData, wheelAngle, poseStack, light,
                    buffers.getBuffer(RenderType.cutoutMipped()), inContraption);
        } finally {
            poseStack.popPose();
        }
    }

    public final BogeyVisual createVisual(VisualizationContext context, float partialTick,
            boolean inContraption) {
        return new AnimatedVisual(context, inContraption);
    }

    private static void applyFloorPreview(CompoundTag data, PoseStack pose, boolean inContraption) {
        // Wheels keep their rail height; the separate top model follows height and longitudinal settings.
        // Assembled vehicles already apply longitudinal displacement through the real support pivot.
        if (!inContraption) pose.translate(0, 0, HexieBridges.worldBlock().bogeyFloorData().longitudinalSetting().blocks(HexieBridges.worldBlock().bogeyFloorData().longitudinal(data)));
    }

    private void renderParts(CompoundTag data, float angle, PoseStack pose, int light, VertexConsumer buffer, boolean moving) {
        applyFloorPreview(data, pose, moving);
        boolean reversed = data.getBoolean(WorldBlockBridge.BogeyFloorDataOperations.REVERSED);
        if (reversed) pose.scale(1, 1, -1);
        reversedPass.set(reversed);
        try {
            render(data, reversed ? -angle : angle, pose, light, buffer, moving);
        } finally {
            reversedPass.remove();
        }
    }

    public final BogeyModelData getTransform(PartialModel model, PoseStack poseStack,
            boolean instanced) {
        return new BogeyModelData(model);
    }

    protected final BogeyModelData[] getTransform(PartialModel model, PoseStack poseStack,
            boolean instanced, int count) {
        BogeyModelData[] result = new BogeyModelData[count];
        for (int i = 0; i < count; i++) result[i] = new BogeyModelData(model);
        return result;
    }

    public final class BogeyModelData implements SimpleBogeyRendererBogeyModelDataView {
        private final PartialModel model;
        private final Matrix4f transform = new Matrix4f();

        private BogeyModelData(PartialModel model) {
            this.model = model;
            // Raise frame and wheel parts once; the static top model keeps its original anchor.
            transform.translate(0, (float) TrackRegistryBridge.RAIL_HEIGHT_INCREASE, 0);
        }

        public BogeyModelData translate(double x, double y, double z) {
            transform.translate((float) x, (float) y, (float) z);
            return this;
        }

        public BogeyModelData rotateX(double degrees) {
            transform.rotateX((float) Math.toRadians(degrees));
            return this;
        }

        public BogeyModelData rotateY(double degrees) {
            transform.rotateY((float) Math.toRadians(degrees));
            return this;
        }

        public BogeyModelData transform(Matrix4fc matrix) {
            transform.mul(matrix);
            return this;
        }

        public void render(PoseStack poseStack, int light, VertexConsumer buffer) {
            boolean reversed = Boolean.TRUE.equals(reversedPass.get());
            // The geometry is already reflected. Cancel its local reflection after the animated transform.
            Matrix4f local = reversed ? new Matrix4f(transform).scale(1, 1, -1) : transform;
            BiConsumer<Part, Matrix4f> output = instanceOutput.get();
            if (output != null) {
                // The instance copies the transform immediately, so this thread-local scratch matrix is reusable.
                output.accept(new Part(model, reversed), instanceTransform.get().set(poseStack.last().pose()).mul(local));
                return;
            }
            poseStack.pushPose();
            poseStack.last().pose().mul(local);
            poseStack.last().normal().mul(new Matrix3f(local).invert().transpose());
            (reversed ? BogeyMirror.BUFFERS.get(model) : CachedBuffers.partial(model, Blocks.AIR.defaultBlockState()))
                    .light(light).overlay(overlay).renderInto(poseStack, buffer);
            poseStack.popPose();
        }
    }

    private static final class ModelInstances {
        private final List<TransformedInstance> instances = new ArrayList<>();
        private int used;
    }

    private final class AnimatedVisual implements BogeyVisual {
        private final VisualizationContext context;
        private final boolean inContraption;
        private final Map<Part, ModelInstances> instances = new HashMap<>();
        private final BiConsumer<Part, Matrix4f> output = this::emit;
        private int packedLight;

        private AnimatedVisual(VisualizationContext context, boolean inContraption) {
            this.context = context;
            this.inContraption = inContraption;
        }

        private boolean hidden;

        @Override
        public void update(CompoundTag bogeyData, float wheelAngle, PoseStack poseStack) {
            if (!inContraption
                    && willow.train.hexie.render.rendererbridge.HexieRendererBridge.handleWorldBogeyVisual(
                            context.renderOrigin(), poseStack)) {
                hide();
                return;
            }
            hidden = false;
            instances.values().forEach(group -> group.used = 0);
            BiConsumer<Part, Matrix4f> previousOutput = instanceOutput.get();
            instanceOutput.set(output);
            poseStack.pushPose();
            try {
                renderParts(bogeyData, wheelAngle, poseStack,
                        packedLight, null, inContraption);
            } finally {
                poseStack.popPose();
                if (previousOutput == null)
                    instanceOutput.remove();
                else
                    instanceOutput.set(previousOutput);
            }
            instances.values().forEach(group -> {
                for (int i = group.used; i < group.instances.size(); i++) {
                    TransformedInstance inst = group.instances.get(i);
                    if (inst.pose.m00() != 0f || inst.pose.m11() != 0f || inst.pose.m22() != 0f || inst.pose.m33() != 0f) {
                        inst.setZeroTransform().setChanged();
                    }
                }
            });
        }

        private void emit(Part model, Matrix4f transform) {
            ModelInstances group = instances.computeIfAbsent(model, ignored -> new ModelInstances());
            int index = group.used++;
            boolean created = false;
            if (index == group.instances.size()) {
                TransformedInstance instance = context.instancerProvider()
                        .instancer(InstanceTypes.TRANSFORMED, model.reversed() ? BogeyMirror.MODELS.get(model.model()) : SpecialModels.smoothLit(model.model()))
                        .createInstance();
                instance.light(packedLight);
                group.instances.add(instance);
                created = true;
            }
            TransformedInstance inst = group.instances.get(index);
            if (created || !inst.pose.equals(transform)) {
                inst.setTransform(transform).setChanged();
            }
        }

        @Override
        public void hide() {
            if (hidden) return;
            hidden = true;
            forEach(instance -> instance.setZeroTransform().setChanged());
        }

        @Override
        public void updateLight(int packedLight) {
            if (this.packedLight == packedLight) return;
            this.packedLight = packedLight;
            if (!hidden) {
                forEach(instance -> instance.light(packedLight).setChanged());
            }
        }

        @Override
        public void collectCrumblingInstances(Consumer<Instance> consumer) {
            forEach(consumer::accept);
        }

        @Override
        public void delete() {
            forEach(Instance::delete);
            instances.clear();
        }

        private void forEach(Consumer<TransformedInstance> action) {
            instances.values().forEach(group -> group.instances.forEach(action));
        }
    }
}
