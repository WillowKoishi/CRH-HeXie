package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.render.ContraptionMatrices;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.engine_room.flywheel.api.visualization.BlockEntityVisualizer;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.neoforge.AttachedText;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.MutablePair;
import willow.train.hexie.compat.create.HexieCreateCompatMod;

/** One live Create model source. Flywheel instances and additional renderer layers are independent. */
final class CarriagePartSource {
    private static final Set<Class<?>> warned = new HashSet<>();
    private static PoseStack local = new PoseStack();
    private static ContraptionMatrices matrices = new ContraptionMatrices();

    private final int index;
    private final BlockEntity be;
    private final BlockEntityRenderer<BlockEntity> renderer;
    private final BlockEntityVisualizer<BlockEntity> visualizer;
    private final MutablePair<StructureBlockInfo, MovementContext> actor;
    private final MovementBehaviour behaviour;
    private final Pose offset;
    private final boolean hasCallback;
    private final CarriageDoorGeometry door;
    private BlockState state;
    private float lastSpeed;
    private boolean initialized, capture, fallback;
    private boolean stableGeometry;
    private CarriageInstances instances;
    private CarriagePartials partials;
    private CarriageModels.Entry entry;
    private AttachedText text;
    StructureRevision.ModelRef ref;

    @SuppressWarnings("unchecked")
    CarriagePartSource(int index, BlockEntity be, BlockEntityRenderer<BlockEntity> renderer,
                       BlockEntityVisualizer<?> visualizer) {
        this.index = index;
        this.be = be;
        this.renderer = renderer;
        this.visualizer = (BlockEntityVisualizer<BlockEntity>) visualizer;
        this.actor = null;
        this.behaviour = null;
        this.offset = offset(be.getBlockPos());
        this.hasCallback = renderer != null;
        this.door = CarriageDoorGeometry.of(be);
    }

    CarriagePartSource(MutablePair<StructureBlockInfo, MovementContext> actor, MovementBehaviour behaviour) {
        this.index = -1;
        this.door = null;
        this.be = null;
        this.renderer = null;
        this.visualizer = null;
        this.actor = actor;
        this.behaviour = behaviour;
        this.offset = offset(actor.getLeft().pos());
        this.hasCallback = CarriageRenderActors.hasRenderer(behaviour);
    }

    private static Pose offset(BlockPos p) {
        return new Pose(new Vec(p.getX(), p.getY(), p.getZ()), 0, 0, 0, 1);
    }

    private void initialize(CarriageParts.Car car, float pt) {
        initialized = true;
        capture = hasCallback;
        if (actor != null && actor.getRight().world == null) actor.getRight().world = car.entity.level();
        if (visualizer == null && (behaviour == null || !CarriageRenderActors.hasVisual(behaviour))) return;
        instances = new CarriageInstances(car);
        var visual = visualizer != null ? visualizer.createVisual(instances, be, pt)
                : behaviour.createVisual(instances, car.client.getRenderLevel(), actor.getRight());
        if (!instances.bind(visual)) {
            releaseVisual();
            return;
        }
        // A non-exclusive block visual can have extra BER layers (e.g. objects on a belt).
        capture = hasCallback && visualizer != null && !visualizer.skipVanillaRender(be);
    }

    private boolean visualChanged() {
        if (be == null) return false;
        float speed = be instanceof KineticBlockEntity kinetic ? kinetic.getSpeed() : 0;
        boolean changed = state != null && (state != be.getBlockState() || speed != lastSpeed);
        state = be.getBlockState();
        lastSpeed = speed;
        return changed;
    }

    boolean update(CarriageParts.Car car, float pt, float ticks, List<GroupPose> poses) {
        if (fallback) return false;
        int start = poses.size();
        if (!initialized || instances != null) {
            try {
                if (!initialized) initialize(car, pt);
                if (instances != null) instances.animate(pt, ticks, visualChanged(), poses);
            } catch (RuntimeException | LinkageError failure) {
                while (poses.size() > start) poses.removeLast();
                warn(failure);
                releaseVisual();
                capture = hasCallback;
                if (!capture) {
                    ShadowCarriageEntityRenderer.keepCustomVisual(car.entity, be != null ? be : actor.getRight());
                    fallback = true;
                }
            }
        }
        if (!capture || (door != null && door.unchanged(pt))) return false;
        boolean hadGeometry = ref != null;
        try {
            return collectGeometry(car, pt, poses);
        } catch (RuntimeException | LinkageError failure) {
            // A special pass must neither drop the source nor duplicate its visual.
            while (poses.size() > start) poses.removeLast();
            warn(failure);
            close();
            fallback = true;
            if (be != null) car.nativeBlocks.set(index);
            else car.nativeActors.add(actor);
            return hadGeometry;
        }
    }

    private boolean collectGeometry(CarriageParts.Car car, float pt, List<GroupPose> poses) {
        // Identical animation inputs in this frame share the first completed model.
        var key = door == null ? null : door.key;
        if (key != null) {
            var same = car.models.currentDoors.get(key);
            if (same != null && same.acquire()) return replace(same);
        }
        var sink = car.models.capture;
        sink.begin(text, car, this, entry == null ? null : entry.shape, stableGeometry);
        CarriageMeshCapture.Shape shape;
        CarriageParts.enter(car, instances != null);
        try {
            if (be != null) {
                local.pushPose();
                try {
                    renderer.render(be, pt, local, sink, 0, OverlayTexture.NO_OVERLAY);
                } finally {
                    local.popPose();
                }
                if (!local.clear()) throw new IllegalStateException("Unbalanced block pose");
            } else {
                var model = matrices.getModel();
                model.pushPose();
                try {
                    behaviour.renderInContraption(actor.getRight(), car.client.getRenderLevel(), matrices, sink);
                } finally {
                    model.popPose();
                }
                if (!model.clear()) throw new IllegalStateException("Unbalanced actor pose");
            }
            text = sink.text();
            shape = sink.finish();
        } catch (RuntimeException | LinkageError failure) {
            local = new PoseStack();
            matrices = new ContraptionMatrices();
            throw failure;
        } finally {
            CarriageParts.leave();
            sink.end();
        }
        boolean changed = false;
        stableGeometry = entry != null && entry.shape.equals(shape);
        if (!stableGeometry && (entry != null || !shape.empty())) {
            var next = shape.empty() ? null : car.models.retain(shape);
            if (key != null && next != null) car.models.currentDoors.put(key, next);
            changed = replace(next);
        }
        if (partials != null) partials.finish(poses);
        if (text != null) car.hasText |= text.submit(car.group, offset.translation());
        return changed;
    }

    CarriagePartials partials(CarriageParts.Car car, boolean bone) {
        if (door != null || (!bone && actor == null)) return null;
        if (partials == null) partials = new CarriagePartials(car, offset.translation());
        return partials;
    }

    private boolean replace(CarriageModels.Entry next) {
        if (entry != null) entry.release();
        if (entry == next) return false;
        stableGeometry = false;
        entry = next;
        ref = next == null ? null : new StructureRevision.ModelRef(next.key, "", offset, next.style);
        return true;
    }

    private void warn(Throwable failure) {
        Class<?> type = (be == null ? behaviour : be).getClass();
        if (warned.add(type)) HexieCreateCompatMod.LOGGER.warn(
                "Using alternate carriage rendering for {} ({})", type.getName(), failure.toString());
    }

    private void releaseVisual() {
        if (instances == null) return;
        try {
            instances.close();
        } catch (RuntimeException | LinkageError failure) {
            warn(failure);
        } finally {
            instances = null;
        }
    }

    void close() {
        releaseVisual();
        if (partials != null) partials.close();
        partials = null;
        if (entry != null) entry.release();
        entry = null;
        text = null;
        ref = null;
    }
}
