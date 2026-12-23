package willow.train.hexie.mc.neoforge1211.host;

import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.CarriageRayScene;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.host.StaticWorldGeometricPickTarget.StaticHitPayload;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsItem;
import willow.train.hexie.mc.neoforge1211.running.BogeyToolItem;
import willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchItem;

/** One rendered ray shared by use, pointed controls and outline. Native selection remains a candidate. */
public final class ClientRayPicker {
    public static final double REACH = 6.0;
    private static ClientRayPicker cached;
    private final ClientLevel level;
    private final long tick;
    private final HitResult original;
    private final Item heldItem;
    private final SurfaceRay ray;
    private final float partial;
    private final double nativeDistance;
    private final StaticHitPayload world;
    private final double worldDistance;
    private CarriageRayScene.Hit carriage;
    private boolean resolved;
    private List<CarriageRayScene.Console> carConsoles;
    private List<BlockPos> worldConsoles;

    public static void invalidate() { cached = null; }

    private static Item heldItem(Minecraft mc) {
        var player = mc.player;
        if (player == null) return null;
        var main = player.getMainHandItem();
        return (main.isEmpty() ? player.getOffhandItem() : main).getItem();
    }

    /** Don't obstruct normal placement and unrelated interactions with running gear. */
    public static boolean targetsBogey(boolean running) {
        var item = heldItem(Minecraft.getInstance());
        return item instanceof HarmonyWrenchItem
                || (!running && (item instanceof BogeyToolItem || item instanceof ITrainsItem));
    }

    public static float partialTick(Minecraft mc) {
        var camera = mc.gameRenderer.getMainCamera();
        return camera.getEntity() == null ? mc.getTimer().getGameTimeDeltaPartialTick(true) : camera.getPartialTickTime();
    }

    public static Vec3 eye(Minecraft mc, float partial) {
        return SableCompatHooks.renderEye(mc.player, partial)
                .add(ClientCarriagePhysicsController.renderOffset(mc.player, partial));
    }

    public static ClientRayPicker current(Minecraft mc) {
        float partial = partialTick(mc);
        return query(mc, NeoForgeRayPickBridge.toSurfaceRay(eye(mc, partial), mc.player.getViewVector(partial)), partial);
    }

    public static ClientRayPicker query(Minecraft mc, SurfaceRay ray, float partial) {
        if (cached == null || cached.level != mc.level || cached.tick != mc.level.getGameTime()
                || cached.partial != partial || cached.original != mc.hitResult || cached.heldItem != heldItem(mc)
                || !cached.ray.equals(ray)) {
            cached = new ClientRayPicker(mc, ray, partial);
        }
        return cached;
    }

    private ClientRayPicker(Minecraft mc, SurfaceRay ray, float partial) {
        level = mc.level;
        tick = level.getGameTime();
        original = mc.hitResult;
        heldItem = heldItem(mc);
        this.ray = ray;
        this.partial = partial;
        var eye = NeoForgeRayPickBridge.toVec3(ray.origin());
        nativeDistance = original != null && original.getType() != HitResult.Type.MISS
                ? SableCompatHooks.renderHit(level, original, partial).distanceTo(eye) : Double.POSITIVE_INFINITY;
        // The global CARRIAGE_BODY target belongs to the server. Only use the displayed client pose here.
        var hit = HexieCore.rayPicker().pick(ray.origin(), ray.direction(), REACH,
                PickableTarget.Query.maskOf(PickableTarget.Category.CARBODY_OPENING),
                level.dimension().location().toString()).orElse(null);
        world = hit != null && hit.payload() instanceof StaticHitPayload sp
                && StaticWorldGeometricPickTarget.winsOrOwnsHit(sp, original, hit.distance() * hit.distance(), nativeDistance * nativeDistance) ? sp : null;
        worldDistance = world == null ? Double.POSITIVE_INFINITY : hit.distance();
    }

    private void resolveCarriage() {
        if (resolved) return;
        carriage = NeoForgeConsistClientBridge.pickCarriage(ray,
                Math.min(REACH, Math.min(worldDistance, nativeDistance)), partial, tick);
        resolved = true;
    }

    public ConsistPickTarget.HitPayload carriageHit() {
        resolveCarriage();
        return carriage != null && carriage.distance() < Math.min(nativeDistance, worldDistance)
                ? carriage.payload() : null;
    }

    /** Only the wrench can look under decorative cladding. Other cars and world hits still occlude. */
    public ConsistPickTarget.HitPayload behindCopycat(UUID carriageId) {
        double limit = Math.min(nativeDistance, worldDistance);
        var hit = NeoForgeConsistClientBridge.pickCarriage(ray, Math.min(REACH, limit), partial, tick, carriageId);
        return hit != null && hit.distance() < limit && carriageId.equals(hit.payload().carriageId())
                ? hit.payload() : null;
    }

    public StaticHitPayload worldHit() { return world != null && carriageHit() == null ? world : null; }

    public List<CarriageRayScene.Console> carriageConsoles() {
        if (carConsoles == null) carConsoles = NeoForgeConsistClientBridge.consoles(ray, REACH, partial);
        return carConsoles;
    }

    public List<BlockPos> worldConsoles() {
        if (worldConsoles == null) worldConsoles = StaticWorldGeometricPickTarget.consoles(level, ray, REACH);
        return worldConsoles;
    }

    public boolean blocksControl(UUID car, Cell cell, double distance) {
        BlockPos pos = car == null ? new BlockPos(cell.x(), cell.y(), cell.z()) : null;
        double limit = distance - 1e-4;
        if (nativeDistance < limit && (!(original instanceof BlockHitResult b) || !b.getBlockPos().equals(pos))) return true;
        if (worldDistance < limit && !world.targetPos().equals(pos)) return true;
        resolveCarriage();
        if (carriage == null || carriage.distance() >= limit) return false;
        var hit = carriage.payload();
        return !hit.carriageId().equals(car) || (!hit.localCell().equals(cell)
                && hit.subPart() != PickSubPart.CONSOLE && hit.subPart() != PickSubPart.SEAT);
    }
}
