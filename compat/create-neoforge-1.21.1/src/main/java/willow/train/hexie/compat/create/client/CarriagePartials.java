package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.createmod.catnip.render.SuperByteBuffer.SpriteShiftFunc;
import net.createmod.catnip.render.TemplateMesh;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.joml.Matrix4f;
import willow.train.hexie.animation.graph.ActionGroupId;

/** Models submitted with their own animation matrices share the same V3 slot lifecycle. */
public final class CarriagePartials implements SpriteShiftFunc.Output {
    public interface Receiver {
        boolean cubes(List<ModelPart.Cube> cubes, PoseStack.Pose pose, int light, int overlay, int color, TextureAtlasSprite sprite);
        void endCubes();
        boolean partial(TemplateMesh mesh, Matrix4f parent, Matrix4f local, SpriteShiftFunc shift, int light, int tint);
        boolean bone(List<?> cubes, Matrix4f transform, int light, int tint, Runnable emit);
    }

    private final CarriageParts.Car car;
    private final Vec offset;
    private final List<Slot> slots = new ArrayList<>();
    private final Matrix4f matrix = new Matrix4f();
    private float u, v;
    private int count;

    CarriagePartials(CarriageParts.Car car, Vec offset) {
        this.car = car;
        this.offset = offset;
    }

    @Override public void accept(float u, float v) {
        this.u = u;
        this.v = v;
    }

    private InstanceStyle style(SpriteShiftFunc shift, int light, int tint) {
        var style = InstanceStyle.DEFAULT;
        if (tint != -1) style = style.withTint(tint);
        if ((light & 0xffff) == 240) style = style.withLightOverrides(15, (light >>> 16) == 240 ? 15 : -1);
        if (shift == null) return style;
        // Catnip's sprite, scroll and sheet shifts are axis-aligned affine UV maps.
        // Leave any other mapping to the normal vertex consumer.
        shift.shift(0, 0, this);
        float x = u, y = v;
        shift.shift(1, 0, this);
        if (v != y) return null;
        float sx = u - x;
        shift.shift(0, 1, this);
        if (u != x) return null;
        float sy = v - y;
        shift.shift(.5f, .5f, this);
        if (Math.abs(u - (x + sx * .5f)) > 1e-5f || Math.abs(v - (y + sy * .5f)) > 1e-5f) return null;
        return style.withUv(x, y, sx, sy);
    }

    boolean draw(int layer, TemplateMesh mesh, Matrix4f parent, Matrix4f local,
                 SpriteShiftFunc shift, int light, int tint) {
        var style = style(shift, light, tint);
        if (style == null) return false;
        matrix.translation((float) offset.x(), (float) offset.y(), (float) offset.z()).mul(parent).mul(local);
        var slot = next(style);
        if (slot.mesh != mesh || slot.layer != layer)
            slot.bind(layer, mesh, CarriageMeshCapture.template(layer, mesh));
        return true;
    }

    boolean bone(int layer, List<?> cubes, Matrix4f transform, int light, int tint) {
        matrix.translation((float) offset.x(), (float) offset.y(), (float) offset.z()).mul(transform);
        var slot = next(style(null, light, tint));
        return slot.mesh == cubes && slot.layer == layer && slot.cubeCount == cubes.size();
    }

    void bindBone(int layer, List<?> cubes, CarriageMeshCapture.Shape shape) {
        var slot = slots.get(count - 1);
        slot.bind(layer, cubes, shape);
        slot.cubeCount = cubes.size();
    }

    private Slot next(InstanceStyle style) {
        if (count == slots.size()) slots.add(new Slot());
        var slot = slots.get(count++);
        slot.update(style);
        return slot;
    }

    void finish(List<GroupPose> poses) {
        while (slots.size() > count) slots.removeLast().close();
        for (int i = 0; i < count; i++) poses.add(slots.get(i).pose);
        count = 0;
    }

    void close() {
        while (!slots.isEmpty()) slots.removeLast().close();
    }

    private final class Slot {
        final long group = ActionGroupId.forMovingPart(car.id, "create/partial/" + car.nextInstance++);
        final Matrix4f previous = new Matrix4f();
        GroupPose pose;
        int layer, cubeCount;
        Object mesh;
        CarriageModels.Entry entry;

        void bind(int layer, Object mesh, CarriageMeshCapture.Shape shape) {
            var next = car.models.retain(shape);
            if (entry != null) entry.release();
            this.mesh = mesh;
            this.layer = layer;
            if (entry == next) return;
            entry = next;
            var ref = new StructureRevision.ModelRef(entry.key, "", Pose.IDENTITY, entry.style);
            car.models.engine.structure(new StructureRevision(group, car.models.nextRevision(),
                    car.host, List.of(ref), List.of()));
        }

        void update(InstanceStyle style) {
            if (pose == null || !previous.equals(matrix) || !style.equals(pose.style())) {
                pose = new GroupPose(group, car.group, CarriageInstances.affine(previous.set(matrix)),
                        Optional.empty(), style);
            }
        }

        void close() {
            car.models.engine.removeGroup(group);
            if (entry != null) entry.release();
        }
    }
}
