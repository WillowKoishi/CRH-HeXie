package willow.train.hexie.mc.forge1201.host;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import willow.train.hexie.base.collision.PlayerCarrySolver;
import willow.train.hexie.base.collision.CollisionProvider;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Thin MC 1.20.1 player physics hook delegating carriage standing, walking, gangway handoff, and
 * curve velocity rotation strictly to Z0 {@link PlayerCarrySolver}.
 */
public final class ForgePlayerCarryHook {
    private record ActiveCarry(UUID carriageId, Vec localPos) {}

    private final Supplier<TrainSimulationWorld> worldSupplier;
    private final Map<UUID, ActiveCarry> carriedByPlayer = new ConcurrentHashMap<>();

    public ForgePlayerCarryHook(Supplier<TrainSimulationWorld> worldSupplier) {
        this.worldSupplier = worldSupplier;
    }

    public void install() {
        MinecraftForge.EVENT_BUS.addListener(this::onPlayerTick);
    }

    public void clearAll() {
        carriedByPlayer.clear();
    }

    private void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Player player = event.player;
        if (player.level().isClientSide || player.isPassenger() || player.isSpectator()) {
            carriedByPlayer.remove(player.getUUID());
            return;
        }
        TrainSimulationWorld sim = worldSupplier.get();
        if (sim == null) return;

        UUID pid = player.getUUID();
        Vec feet = new Vec(player.getX(), player.getY(), player.getZ());
        Vec vel = new Vec(player.getDeltaMovement().x, player.getDeltaMovement().y, player.getDeltaMovement().z);
        var mcBox = player.getBoundingBox();
        AABB worldBounds = new AABB(mcBox.minX, mcBox.minY, mcBox.minZ, mcBox.maxX, mcBox.maxY, mcBox.maxZ);

        ActiveCarry prevCarry = carriedByPlayer.get(pid);
        if (prevCarry != null) {
            Optional<SupportFrame> prevFrame = sim.previousSupportFrame(prevCarry.carriageId());
            Optional<SupportFrame> currFrame = sim.currentSupportFrame(prevCarry.carriageId());
            if (prevFrame.isPresent() && currFrame.isPresent()) {
                PlayerCarrySolver.CarryStepResult step = PlayerCarrySolver.advanceCarriedPlayer(
                        prevFrame.get(), currFrame.get(), prevCarry.localPos(), feet, vel,
                        disp -> sweepWorldCollision(player, disp));
                if (!step.detachedByWorldHit()) {
                    player.setPos(step.newWorldPos().x(), step.newWorldPos().y(), step.newWorldPos().z());
                    player.setDeltaMovement(step.newVelocity().x(), step.newVelocity().y(), step.newVelocity().z());
                    player.setOnGround(true);
                    feet = step.newWorldPos();
                    mcBox = player.getBoundingBox();
                    worldBounds = new AABB(mcBox.minX, mcBox.minY, mcBox.minZ, mcBox.maxX, mcBox.maxY, mcBox.maxZ);
                } else {
                    carriedByPlayer.remove(pid);
                }
            } else {
                carriedByPlayer.remove(pid);
            }
        }

        UUID nextCarriage = null;
        SupportFrame nextFrame = null;
        for (ConsistTopology topo : sim.consists().allConsists()) {
            for (UUID cid : topo.orderedCarriages()) {
                SupportFrame frame = sim.currentSupportFrame(cid).orElse(null);
                if (frame == null) continue;
                CollisionProvider collider = sim.localCollisionProvider(cid);
                if (PlayerCarrySolver.touchesCarriage(worldBounds, frame, collider)
                        && PlayerCarrySolver.hasFloor(feet, player.getBbWidth(), frame, collider)) {
                    nextCarriage = cid;
                    nextFrame = frame;
                    break;
                }
            }
            if (nextCarriage != null) break;
        }

        if (nextCarriage != null && nextFrame != null) {
            carriedByPlayer.put(pid, new ActiveCarry(nextCarriage, nextFrame.local(feet)));
        } else {
            carriedByPlayer.remove(pid);
        }
    }

    private static Vec sweepWorldCollision(Player player, Vec disp) {
        Vec3 mcDisp = new Vec3(disp.x(), disp.y(), disp.z());
        Vec3 allowed = Entity.collideBoundingBox(player, mcDisp, player.getBoundingBox(),
                player.level(), java.util.List.of());
        return new Vec(allowed.x, allowed.y, allowed.z);
    }
}
