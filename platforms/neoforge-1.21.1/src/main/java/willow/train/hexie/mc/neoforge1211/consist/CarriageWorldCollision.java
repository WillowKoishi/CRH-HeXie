package willow.train.hexie.mc.neoforge1211.consist;

import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.shapes.Shapes;
import willow.train.hexie.base.collision.BlockMotionSweep;
import willow.train.hexie.base.collision.CarriageEntityCollision;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;

/** Client movement thread only. Query the original shapes with the player as the collision context. */
final class CarriageWorldCollision {
    private final BlockMotionSweep sweep = new BlockMotionSweep();
    private final Shapes.DoubleLineConsumer collect = sweep::add;

    Vec clip(LocalPlayer player, Vec start, Vec motion) {
        if (motion.lengthSquared() < 1e-14) return motion;
        // Bound the volume of diagonal block queries on large pose corrections.
        double span = Math.max(Math.abs(motion.x()), Math.max(Math.abs(motion.y()), Math.abs(motion.z())));
        if (span <= 8) return segment(player, start, motion);
        Vec pos = start;
        int parts = (int) Math.ceil(span / 8);
        Vec step = motion.scale(1.0 / parts);
        boolean blocked = false;
        for (int i = 0; i < parts; i++) {
            Vec actual = segment(player, pos, step);
            if (actual != step) blocked = true;
            pos = pos.add(actual);
            if (actual.lengthSquared() == 0) break;
        }
        return blocked ? pos.subtract(start) : motion;
    }

    private Vec segment(LocalPlayer player, Vec start, Vec motion) {
        ClientLevel level = (ClientLevel) player.level();
        var box = player.getBoundingBox().move(start.x() - player.getX(), start.y() - player.getY(), start.z() - player.getZ());
        var path = box.expandTowards(motion.x(), motion.y(), motion.z());
        sweep.reset(new AABB(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
        var border = level.getWorldBorder();
        if (border.isInsideCloseToBorder(player, path)) border.getCollisionShape().forAllBoxes(collect);
        for (var shape : level.getBlockCollisions(player, path)) {
            shape.forAllBoxes(collect);
        }
        // Head and end-face shells extend beyond their owning block. Their player hull intentionally
        // has different dimensions from ordinary getCollisionShape() (including HeXie block shapes).
        List<AABB> shells = ClientCarriagePhysicsController.staticShellBoxes(level,
                new AABB(path.minX, path.minY, path.minZ, path.maxX, path.maxY, path.maxZ),
                CarriageEntityCollision.BROAD_PHASE_MARGIN + player.maxUpStep() + 0.4);
        if (!shells.isEmpty()) {
            double half = ClientCarriagePhysicsController.effectivePlayerCarriageWidth(player.getBbWidth()) * .5;
            double height = ClientCarriagePhysicsController.effectivePlayerCarriageHeight(player.getBbHeight());
            sweep.useBody(new AABB(start.x() - half, start.y(), start.z() - half,
                    start.x() + half, start.y() + height, start.z() + half));
            for (AABB b : shells) sweep.add(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
        }
        return sweep.resolve(motion);
    }
}
