package willow.train.hexie.compat.aeronautics.bogey;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.simibubi.create.content.trains.bogey.BogeyRenderer;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Create {@link BogeyRenderer} and Flywheel {@link BogeyVisual} driven directly by {@code :core}
 * {@link BogeyRenderEmitter}, pulling all models from the main project's {@code hexie:block/bogey/...} assets.
 */
public final class CoreBackedCreateBogeyRenderer implements BogeyRenderer {
    public static final String PHYSICS_BOGEY_KEY = "HexiePhysicsBogey";
    public static final String TRAIN_SPEED_KEY = "HexieTrainSpeed";
    public static final String REVERSED_KEY = "HexieBogeyReversed";
    public static final String LONGITUDINAL_KEY = "HexieBogeyLongitudinal";

    private static final Map<String, PartialModel> PARTIAL_MODELS = new ConcurrentHashMap<>();

    private final String bogeyModelKey;
    private final boolean isQj;

    public CoreBackedCreateBogeyRenderer(String bogeyModelKey) {
        this.bogeyModelKey = bogeyModelKey;
        this.isQj = "qj".equals(bogeyModelKey) || "qj_backward".equals(bogeyModelKey);
    }

    /** Pre-registers all authored HeXie bogey PartialModels before model baking. */
    public static void initPartialModels() {
        for (String path : BogeyRenderEmitter.allRequiredModelPaths()) {
            partialOf(path);
        }
    }

    private static PartialModel partialOf(String geometryId) {
        return PARTIAL_MODELS.computeIfAbsent(geometryId, id -> PartialModel.of(ResourceLocation.parse(id)));
    }

    private record PartKey(PartialModel model, boolean reversed) {}

    private List<ModelPartRef> evaluateParts(CompoundTag bogeyData, float wheelAngle, boolean inContraption) {
        boolean reversed = bogeyData != null && bogeyData.getBoolean(REVERSED_KEY);
        Mat4 bodyInBogey = BogeySuspensionPose.currentAsMat4();
        double speedBpt = 0.0;
        if (isQj && bogeyData != null && bogeyData.contains(TRAIN_SPEED_KEY)) {
            speedBpt = bogeyData.getFloat(TRAIN_SPEED_KEY);
            if ("qj_backward".equals(bogeyModelKey)) {
                speedBpt = -speedBpt;
            }
        }
        return BogeyRenderEmitter.emitParts(
                bogeyModelKey, wheelAngle, reversed, bodyInBogey, inContraption,
                speedBpt, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
    }

    private static void applyLongitudinalPreview(CompoundTag data, PoseStack pose, boolean inContraption) {
        if (!inContraption && data != null && data.contains(LONGITUDINAL_KEY)) {
            int ticks = data.getInt(LONGITUDINAL_KEY);
            if (ticks != 0 && BogeyTuning.validLongitudinal(ticks)) {
                pose.translate(0.0, 0.0, BogeyTuning.LONGITUDINAL_SETTING.blocks(ticks));
            }
        }
    }

    /**
     * Converts a {@link RenderPose} into a {@link Matrix4f}. When {@code mirroredZ} is true, the
     * geometry is already pre-reflected along Z via {@link BogeyMirror}, so we omit the trailing Z flip.
     */
    private static Matrix4f toLocalMatrix(RenderPose rp, boolean mirroredZ, Matrix4f dest) {
        if (rp.affineMatrix() != null) {
            double[] c = rp.affineMatrix().toColumnMajor();
            dest.set(
                    (float) c[0], (float) c[1], (float) c[2], (float) c[3],
                    (float) c[4], (float) c[5], (float) c[6], (float) c[7],
                    (float) c[8], (float) c[9], (float) c[10], (float) c[11],
                    (float) c[12], (float) c[13], (float) c[14], (float) c[15]);
            if (mirroredZ) {
                dest.scale(1.0f, 1.0f, -1.0f);
            }
            return dest;
        }
        Vec t = rp.translation();
        Quat q = rp.rotation();
        Vec s = rp.scale();
        dest.translation((float) t.x(), (float) t.y(), (float) t.z())
                .rotate(new Quaternionf((float) q.x(), (float) q.y(), (float) q.z(), (float) q.w()));
        float sx = (float) (rp.mirrorX() ? -s.x() : s.x());
        float sy = (float) (rp.mirrorY() ? -s.y() : s.y());
        float sz = (float) (mirroredZ ? Math.abs(s.z()) : (rp.mirrorZ() ? -s.z() : s.z()));
        if (sx != 1.0f || sy != 1.0f || sz != 1.0f) {
            dest.scale(sx, sy, sz);
        }
        return dest;
    }

    @Override
    public void render(CompoundTag bogeyData, float wheelAngle, float partialTick,
                       PoseStack poseStack, MultiBufferSource buffers, int light, int overlay,
                       boolean inContraption) {
        poseStack.pushPose();
        try {
            applyLongitudinalPreview(bogeyData, poseStack, inContraption);
            VertexConsumer buffer = buffers.getBuffer(RenderType.cutoutMipped());
            List<ModelPartRef> parts = evaluateParts(bogeyData, wheelAngle, inContraption);
            Matrix4f local = new Matrix4f();
            Matrix3f normalMat = new Matrix3f();
            for (int i = 0, n = parts.size(); i < n; i++) {
                ModelPartRef ref = parts.get(i);
                PartialModel model = partialOf(ref.geometryId());
                boolean mirrored = ref.localPose().mirrorZ() || ref.localPose().scale().z() < 0.0;
                toLocalMatrix(ref.localPose(), mirrored, local);
                poseStack.pushPose();
                poseStack.last().pose().mul(local);
                normalMat.set(local).invert().transpose();
                poseStack.last().normal().mul(normalMat);
                (mirrored ? BogeyMirror.BUFFERS.get(model) : CachedBuffers.partial(model, Blocks.AIR.defaultBlockState()))
                        .light(light).overlay(overlay).renderInto(poseStack, buffer);
                poseStack.popPose();
            }
        } finally {
            poseStack.popPose();
        }
    }

    public BogeyVisual createVisual(VisualizationContext context, float partialTick, boolean inContraption) {
        return new Visual(context, inContraption);
    }

    private static final class ModelInstances {
        final List<TransformedInstance> instances = new ArrayList<>();
        int used;
    }

    private final class Visual implements BogeyVisual {
        private final VisualizationContext context;
        private final boolean inContraption;
        private final Map<PartKey, ModelInstances> instances = new HashMap<>();
        private final Matrix4f scratchLocal = new Matrix4f();
        private final Matrix4f scratchWorld = new Matrix4f();
        private int packedLight;
        private boolean hidden;

        private Visual(VisualizationContext context, boolean inContraption) {
            this.context = context;
            this.inContraption = inContraption;
        }

        @Override
        public void update(CompoundTag bogeyData, float wheelAngle, PoseStack poseStack) {
            hidden = false;
            for (ModelInstances group : instances.values()) {
                group.used = 0;
            }
            poseStack.pushPose();
            try {
                applyLongitudinalPreview(bogeyData, poseStack, inContraption);
                Matrix4f basePose = poseStack.last().pose();
                List<ModelPartRef> parts = evaluateParts(bogeyData, wheelAngle, inContraption);
                for (int i = 0, n = parts.size(); i < n; i++) {
                    ModelPartRef ref = parts.get(i);
                    PartialModel model = partialOf(ref.geometryId());
                    boolean mirrored = ref.localPose().mirrorZ() || ref.localPose().scale().z() < 0.0;
                    toLocalMatrix(ref.localPose(), mirrored, scratchLocal);
                    scratchWorld.set(basePose).mul(scratchLocal);
                    emit(new PartKey(model, mirrored), scratchWorld);
                }
            } finally {
                poseStack.popPose();
            }
            for (ModelInstances group : instances.values()) {
                for (int i = group.used; i < group.instances.size(); i++) {
                    TransformedInstance inst = group.instances.get(i);
                    if (inst.pose.m00() != 0f || inst.pose.m11() != 0f || inst.pose.m22() != 0f || inst.pose.m33() != 0f) {
                        inst.setZeroTransform().setChanged();
                    }
                }
            }
        }

        private void emit(PartKey key, Matrix4f transform) {
            ModelInstances group = instances.computeIfAbsent(key, ignored -> new ModelInstances());
            int index = group.used++;
            boolean created = false;
            if (index == group.instances.size()) {
                TransformedInstance instance = context.instancerProvider()
                        .instancer(InstanceTypes.TRANSFORMED,
                                key.reversed() ? BogeyMirror.MODELS.get(key.model()) : SpecialModels.smoothLit(key.model()))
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
            forEach(inst -> inst.setZeroTransform().setChanged());
        }

        @Override
        public void updateLight(int packedLight) {
            if (this.packedLight == packedLight) return;
            this.packedLight = packedLight;
            if (!hidden) {
                forEach(inst -> inst.light(packedLight).setChanged());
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
            for (ModelInstances group : instances.values()) {
                for (TransformedInstance inst : group.instances) {
                    action.accept(inst);
                }
            }
        }
    }
}
