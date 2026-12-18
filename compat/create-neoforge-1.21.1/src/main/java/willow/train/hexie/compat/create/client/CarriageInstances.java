package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.contraptions.render.ActorVisual;
import com.simibubi.create.content.fluids.FluidInstance;
import com.simibubi.create.content.kinetics.base.RotatingInstance;
import com.simibubi.create.content.processing.burner.ScrollInstance;
import com.simibubi.create.content.processing.burner.ScrollTransformedInstance;
import dev.engine_room.flywheel.api.instance.Instance;
import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.api.instance.InstanceType;
import dev.engine_room.flywheel.api.instance.Instancer;
import dev.engine_room.flywheel.api.instance.InstancerProvider;
import dev.engine_room.flywheel.api.model.Model;
import dev.engine_room.flywheel.api.task.Plan;
import dev.engine_room.flywheel.api.task.TaskExecutor;
import dev.engine_room.flywheel.api.visual.DistanceUpdateLimiter;
import dev.engine_room.flywheel.api.visual.DynamicVisual;
import dev.engine_room.flywheel.api.visual.SectionTrackedVisual;
import dev.engine_room.flywheel.api.visual.TickableVisual;
import dev.engine_room.flywheel.api.visual.Visual;
import dev.engine_room.flywheel.api.visualization.VisualEmbedding;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.lib.instance.ColoredLitInstance;
import dev.engine_room.flywheel.lib.instance.OrientedInstance;
import dev.engine_room.flywheel.lib.instance.PosedInstance;
import dev.engine_room.flywheel.lib.instance.TransformedInstance;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Vec3i;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import willow.train.hexie.animation.graph.ActionGroupId;

/**
 * Flywheel submission endpoint local to one shadow visual. Create still owns the visual,
 * its animation plans and its instances. Only the instance handles and drawing belong to V3.
 */
final class CarriageInstances implements VisualizationContext, InstancerProvider {
    private static final TaskExecutor SERIAL = new TaskExecutor() {
        @Override public int threadCount() { return 1; }
        @Override public void execute(Runnable task) { task.run(); }
    };
    private static final TickableVisual.Context TICK = new TickableVisual.Context() {};
    private static final DistanceUpdateLimiter ALWAYS = distance -> true;
    private static final class Frame implements DynamicVisual.Context {
        // Visuals operate in a local embedding. V3 culls after applying the body pose.
        private final FrustumIntersection local = new FrustumIntersection();
        float partialTick;
        @Override public Camera camera() { return Minecraft.getInstance().gameRenderer.getMainCamera(); }
        @Override public FrustumIntersection frustum() { return local; }
        @Override public float partialTick() { return partialTick; }
        @Override public DistanceUpdateLimiter limiter() { return ALWAYS; }
    }

    private static final Frame FRAME = new Frame();
    private final CarriageParts.Car car;
    private final List<Handle> handles = new ArrayList<>();
    private Visual visual;
    private Plan<DynamicVisual.Context> framePlan;
    private Plan<TickableVisual.Context> tickPlan;
    private int lastTick = Integer.MIN_VALUE;

    CarriageInstances(CarriageParts.Car car) { this.car = car; }

    boolean bind(Visual visual) {
        this.visual = visual;
        if (visual == null) return false;
        if (visual instanceof SectionTrackedVisual tracked) tracked.setSectionCollector(sections -> {});
        if (visual instanceof DynamicVisual dynamic) framePlan = dynamic.planFrame();
        if (visual instanceof TickableVisual tickable) tickPlan = tickable.planTick();
        return true;
    }

    @Override public Vec3i renderOrigin() { return Vec3i.ZERO; }
    @Override public InstancerProvider instancerProvider() { return this; }
    @Override public VisualEmbedding createEmbedding(Vec3i origin) {
        throw new UnsupportedOperationException("Nested embedding");
    }

    @Override
    public <I extends Instance> Instancer<I> instancer(InstanceType<I> type, Model model, int bias) {
        return new Instancer<>() {
            @Override
            public I createInstance() {
                Handle handle = new Handle();
                I instance = type.create(handle);
                handle.instance = instance;
                handle.use(model);
                handles.add(handle);
                return instance;
            }

            @Override
            public void stealInstance(I instance) {
                if (!(instance.handle() instanceof Handle handle) || !handles.contains(handle))
                    throw new UnsupportedOperationException("Instance from another visual");
                handle.use(model);
            }
        };
    }

    void animate(float partialTick, float renderTicks, boolean changed, List<GroupPose> poses) {
        int tick = car.entity.tickCount;
        if (changed) visual.update(partialTick);
        if (lastTick != tick) {
            if (lastTick != Integer.MIN_VALUE) {
                if (visual instanceof ActorVisual actor) actor.tick();
                if (tickPlan != null) tickPlan.execute(SERIAL, TICK);
            }
            lastTick = tick;
        }
        if (visual instanceof ActorVisual actor) actor.beginFrame();
        if (framePlan != null) {
            FRAME.partialTick = partialTick;
            framePlan.execute(SERIAL, FRAME);
        }
        for (int i = 0; i < handles.size(); i++) {
            Handle handle = handles.get(i);
            if (handle.deleted) {
                handles.remove(i--);
            } else if (handle.visible) {
                handle.submit(renderTicks, poses);
            }
        }
    }

    void close() {
        try {
            if (visual != null) visual.delete();
        } finally {
            for (int i = 0; i < handles.size(); i++) handles.get(i).setDeleted();
            handles.clear();
        }
    }

    private final class Handle implements InstanceHandle {
        private final long group = ActionGroupId.forMovingPart(car.id, "create/instance/" + car.nextInstance++);
        private CarriageModels.Entry entry;
        private Instance instance;
        private GroupPose pose;
        private boolean dirty = true;
        private boolean published;
        private boolean visible = true;
        private boolean deleted;

        void use(Model model) {
            if (deleted || (entry != null && entry.model == model)) return;
            var next = car.models.retain(model, instance instanceof FluidInstance);
            if (entry != null) entry.release();
            entry = next;
            dirty = true;
            published = false;
        }

        @Override public void setChanged() { dirty = true; }
        @Override public void setVisible(boolean value) { visible = value; }
        @Override public boolean isVisible() { return visible && !deleted; }
        @Override public void setDeleted() {
            if (deleted) return;
            deleted = true;
            car.models.engine.removeGroup(group);
            if (entry != null) entry.release();
        }

        void submit(float ticks, List<GroupPose> poses) {
            if (dirty || animated(instance)) {
                var transform = transform(instance, ticks);
                pose = new GroupPose(group, car.group, transform, Optional.empty(), style(instance, ticks));
                dirty = false;
            }
            if (!published) {
                var ref = new StructureRevision.ModelRef(entry.key, "", Pose.IDENTITY);
                car.models.engine.structure(new StructureRevision(group, car.models.nextRevision(),
                        car.host, List.of(ref), List.of()));
                published = true;
            }
            poses.add(pose);
        }
    }

    // Kinetic and scrolling shaders also move when the handle itself has not been dirtied.
    private static boolean animated(Instance i) {
        return i instanceof RotatingInstance r && r.rotationalSpeed != 0
                || i instanceof ScrollInstance s && (s.speedU != 0 || s.speedV != 0)
                || i instanceof ScrollTransformedInstance t && (t.speedU != 0 || t.speedV != 0);
    }

    private static Pose transform(Instance i, float ticks) {
        if (i instanceof RotatingInstance r) {
            float angle = r.rotationOffset + ticks * (r.rotationalSpeed / 20f);
            Quaternionf q = r.rotation;
            if (angle != 0 && (r.rotationAxisX | r.rotationAxisY | r.rotationAxisZ) != 0) {
                q = new Quaternionf().rotationAxis((float) Math.toRadians(angle % 360),
                        r.rotationAxisX, r.rotationAxisY, r.rotationAxisZ).mul(q);
            }
            return oriented(q, r.x, r.y, r.z, .5f, .5f, .5f);
        }
        if (i instanceof OrientedInstance o) {
            return oriented(o.rotation, o.posX, o.posY, o.posZ, o.pivotX, o.pivotY, o.pivotZ);
        }
        if (i instanceof ScrollInstance s) return oriented(s.rotation, s.x, s.y, s.z, .5f, .5f, .5f);
        if (i instanceof FluidInstance f) return affine(new Matrix4f(f.pose).scale(1, f.progress, 1));
        if (i instanceof TransformedInstance t) return affine(t.pose);
        if (i instanceof PosedInstance p) return affine(p.pose);
        throw new UnsupportedOperationException("Instance " + i.getClass().getName());
    }

    private static Pose oriented(Quaternionf q, float x, float y, float z, float px, float py, float pz) {
        var v = q.transform(px, py, pz, new org.joml.Vector3f());
        return new Pose(new Vec(x + px - v.x, y + py - v.y, z + pz - v.z), q.x, q.y, q.z, q.w);
    }

    static Pose affine(Matrix4f m) {
        return new Pose(new Vec(m.m30(), m.m31(), m.m32()), 0, 0, 0, 1, 1, 1, 1,
                new Pose.Matrix3(m.m00(), m.m01(), m.m02(), m.m10(), m.m11(), m.m12(),
                        m.m20(), m.m21(), m.m22()));
    }

    private static InstanceStyle style(Instance i, float ticks) {
        var style = InstanceStyle.DEFAULT;
        if (i instanceof ColoredLitInstance c) {
            int color = (c.alpha & 255) << 24 | (c.red & 255) << 16 | (c.green & 255) << 8 | (c.blue & 255);
            if (color != -1) style = style.withTint(color);
            if ((c.light & 0xffff) == 240) style = style.withLightOverrides(15, -1);
        }
        if (i instanceof FluidInstance f) return style.withUv(0, f.v0, 1, f.vScale * f.progress);
        if (i instanceof ScrollInstance s) {
            return style.withUv(scroll(ticks, s.speedU, s.offsetU, s.scaleU, s.diffU),
                    scroll(ticks, s.speedV, s.offsetV, s.scaleV, s.diffV), 1, 1);
        }
        if (i instanceof ScrollTransformedInstance s) {
            return style.withUv(scroll(ticks, s.speedU, s.offsetU, s.scaleU, s.diffU),
                    scroll(ticks, s.speedV, s.offsetV, s.scaleV, s.diffV), 1, 1);
        }
        return style;
    }

    private static float scroll(float ticks, float speed, float offset, float scale, float diff) {
        float value = speed * ticks + offset;
        return diff + (value - (float) Math.floor(value)) * scale;
    }
}
