package willow.train.hexie.mc.neoforge1211.host;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.CarriageRayScene;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.host.StaticWorldGeometricPickTarget.StaticHitPayload;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsItem;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.running.BogeyToolItem;
import willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchItem;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.CabCaptureController.ConsoleDescriptor;
import willow.train.hexie.traincontrol.cab.CabConsoleGeometry;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshLibrary;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime;

/** One rendered ray and one visible target for use, cab input, hover and outline. */
public final class ClientRayPicker {
    public static final double REACH = 6.0;
    private static ClientRayPicker cached;
    private static final Map<ControlSurface, ControlSurface.Shape> IMPORTED_DESKS = new WeakHashMap<>();

    /** A bare desk has neither control nor seat. The point and face are host-local. */
    public record ConsoleHit(ConsoleDescriptor descriptor, Vec point, Face face, double distance,
                             ControlState state, BlockControl control, String seatUid) {
        public boolean isPart() { return control != null || seatUid != null; }
        public PickSubPart subPart() { return seatUid == null ? PickSubPart.CONSOLE : PickSubPart.SEAT; }
    }

    private final ClientLevel level;
    private final long tick;
    private final HitResult original;
    private final Item heldItem;
    private final SurfaceRay ray;
    private final float partial;
    private final boolean captured;
    private final HitResult nativeHit;
    private final double worldLimit;
    private final StaticHitPayload world;
    private final CarriageRayScene.Hit carriage;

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

    /** Free cursor and captured look use the adjusted camera. All modes share the same scene query. */
    public static ClientRayPicker current(Minecraft mc) {
        float partial = partialTick(mc);
        var controller = NeoForgeCabClientController.controller();
        boolean captured = controller.isCapturing();
        SurfaceRay ray;
        if (captured) {
            var camera = mc.gameRenderer.getMainCamera();
            var q = camera.rotation();
            var window = mc.getWindow();
            ray = CabCaptureController.pointerRay(NeoForgeRayPickBridge.toVec(camera.getPosition()),
                    new Quat(q.x, q.y, q.z, q.w), controller.pointerMode(), mc.mouseHandler.xpos(), mc.mouseHandler.ypos(),
                    window.getScreenWidth(), window.getScreenHeight(), window.getWidth(), window.getHeight(),
                    controller.renderedFovDegrees());
        } else {
            ray = NeoForgeRayPickBridge.toSurfaceRay(eye(mc, partial), mc.player.getViewVector(partial));
        }
        if (cached == null || cached.level != mc.level || cached.tick != mc.level.getGameTime()
                || cached.partial != partial || cached.original != mc.hitResult || cached.heldItem != heldItem(mc)
                || cached.captured != captured || !cached.ray.equals(ray)) {
            cached = new ClientRayPicker(mc, ray, partial, captured);
        }
        return cached;
    }

    private ClientRayPicker(Minecraft mc, SurfaceRay ray, float partial, boolean captured) {
        level = mc.level;
        tick = level.getGameTime();
        original = mc.hitResult;
        heldItem = heldItem(mc);
        this.ray = ray;
        this.partial = partial;
        this.captured = captured;
        Vec3 eye = NeoForgeRayPickBridge.toVec3(ray.origin());
        nativeHit = resolveNativeHit(mc, eye);
        double nativeDistance = nativeHit == null || nativeHit.getType() == HitResult.Type.MISS
                ? Double.POSITIVE_INFINITY : SableCompatHooks.renderHit(level, nativeHit, partial).distanceTo(eye);

        // Both indices refine consoles during their ordinary nearest-hit traversal.
        var hit = HexieCore.rayPicker().pick(ray.origin(), ray.direction(), REACH,
                PickableTarget.Query.maskOf(PickableTarget.Category.CARBODY_OPENING),
                level.dimension().location().toString()).orElse(null);
        var stationary = hit != null && hit.payload() instanceof StaticHitPayload sp
                && StaticWorldGeometricPickTarget.winsOrOwnsHit(sp, nativeHit,
                        hit.distance() * hit.distance(), nativeDistance * nativeDistance) ? sp : null;
        worldLimit = Math.min(REACH, Math.min(nativeDistance, stationary == null ? REACH : hit.distance()));
        var car = NeoForgeConsistClientBridge.pickCarriage(ray, worldLimit, partial, tick);
        carriage = car != null && car.distance() < worldLimit ? car : null;
        world = carriage == null ? stationary : null;
    }

    private HitResult resolveNativeHit(Minecraft mc, Vec3 eye) {
        if (!captured && original != null && original.getType() != HitResult.Type.MISS
                && (!(original instanceof BlockHitResult block)
                    || !StaticWorldGeometricPickTarget.hasConsole(block.getBlockPos()))) {
            return original;
        }
        // Vanilla reach can end before REACH. Replace indexed console outlines with their actual
        // geometry and keep the next real obstruction, including a wall between the desk and a seat.
        Vec3 end = eye.add(NeoForgeRayPickBridge.toVec3(ray.direction()).scale(REACH));
        var block = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player) {
            @Override
            public VoxelShape getBlockShape(BlockState state, BlockGetter getter, BlockPos pos) {
                return StaticWorldGeometricPickTarget.hasConsole(pos)
                        ? Shapes.empty() : super.getBlockShape(state, getter, pos);
            }
        });
        double limit = block.getType() == HitResult.Type.MISS ? REACH * REACH
                : eye.distanceToSqr(SableCompatHooks.renderHit(level, block, partial));
        var entity = ProjectileUtil.getEntityHitResult(mc.player, eye, end, new AABB(eye, end).inflate(1),
                e -> !e.isSpectator() && e.isPickable(), limit);
        return entity != null ? entity : block;
    }

    static ConsoleHit pickWorldConsole(ClientLevel level, BlockPos pos, BlockState state, SurfaceRay ray,
                                       float partial, double limit) {
        var kind = NeoForgeRayPickBridge.resolveConsoleKind(state);
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        Face face = state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? NeoForgeLevelBlockSpace.toFace(state.getValue(HorizontalDirectionalBlock.FACING)) : Face.NORTH;
        UUID trainId = CabServerSessionManager.ConsoleKey.benchTrainId(level.dimension().location().toString(), cell);
        var desc = new ConsoleDescriptor(false, trainId, CabCaptureController.NO_CARRIAGE, cell, face, kind, false);
        BlockStateData data = null;
        if (kind == ConsoleKind.OMNI) {
            if (!(NeoForgeRayPickBridge.blockEntityIfLoaded(level, pos) instanceof OmniConsoleBlockEntity be)) return null;
            data = be.currentBlockStateData();
        }
        return pickConsole(desc, data, ray, partial, limit);
    }

    /** Refine one indexed cell. Rigid transforms preserve the common distance bound. */
    public static ConsoleHit pickConsole(ConsoleDescriptor desc, BlockStateData data, SurfaceRay host,
                                         float partial, double limit) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || limit <= 0) return null;
        SurfaceRay north = OmniConsoleRuntime.worldRayToNorthLocal(desc.facing(), desc.cell(), host.origin(), host.direction());
        var omni = desc.kind() == ConsoleKind.OMNI ? OmniConsoleCabHost.INSTANCE.compiled(data) : null;
        var surface = omni == null ? CabConsoleGeometry.surface(desc.kind()) : omni.surface();
        var state = NeoForgeCabClientController.controlStateForConsole(mc, desc);
        var animation = NeoForgeCabClientController.controller().animationFor(desc.key(), mc.level.getGameTime() + partial);
        var body = omni != null && omni.config().hasCustomModel() ? importedDesk(omni) : surface.body();
        var contact = surface.contactNorth(north.origin(), north.direction(), limit, state, animation, body);
        double nearest = contact == null ? limit : contact.distance();
        String seatUid = null;
        if (omni != null && !omni.config().seats().isEmpty()) {
            int ownSlot = -1;
            if (mc.player.getVehicle() instanceof HexieSeatEntity seat && seat.isCabSeat()
                    && seat.cabCarriageId().orElse(CabCaptureController.NO_CARRIAGE).equals(desc.targetId())
                    && seat.consoleCellOptional().filter(desc.cell()::equals).isPresent()) {
                ownSlot = seat.seatSlot();
            }
            var picked = OmniConsoleRuntime.pickSeatLocalNorth(omni.config(), north.origin(), north.direction(),
                    nearest, ownSlot).orElse(null);
            if (picked != null) {
                nearest = picked.distance();
                seatUid = picked.seat().uid();
            }
        }
        if (nearest >= limit) return null;
        Vec dir = host.direction();
        Vec point = host.origin().add(dir.scale(nearest));
        Face face = NeoForgeLevelBlockSpace.toFace(Direction.getNearest(-dir.x(), -dir.y(), -dir.z()));
        BlockControl control = contact != null && seatUid == null ? contact.control() : null;
        return new ConsoleHit(desc, point, face, nearest, state, control, seatUid);
    }

    private static ControlSurface.Shape importedDesk(OmniConsoleCabHost.CompiledConsole omni) {
        var shape = IMPORTED_DESKS.get(omni.surface());
        if (shape != null) return shape;
        var ref = omni.config().customDesk();
        if (ref == null || !ref.isValid()) return omni.surface().body();
        var mesh = CustomClientAssetCache.meshForHash(ref.meshHash());
        // Use the same temporary box as the renderer, but don't cache it while the asset loads.
        if (mesh == null || mesh.isEmpty()) return omni.surface().body();
        shape = OmniConsoleCabHost.buildBodyShape(
                OmniConsoleMeshLibrary.visibleDeskTriangles(omni.config(), ignored -> mesh));
        IMPORTED_DESKS.put(omni.surface(), shape);
        return shape;
    }

    public ConsoleHit consoleHit() {
        return carriage != null ? carriage.console() : world != null ? world.console() : null;
    }

    public ConsistPickTarget.HitPayload carriageHit() {
        return carriage == null ? null : carriage.payload();
    }

    /** Only the wrench can look under decorative cladding. Other cars and world hits still occlude. */
    public ConsistPickTarget.HitPayload behindCopycat(UUID carriageId) {
        var hit = NeoForgeConsistClientBridge.pickCarriage(ray, worldLimit, partial, tick, carriageId);
        return hit != null && hit.distance() < worldLimit && carriageId.equals(hit.payload().carriageId())
                ? hit.payload() : null;
    }

    public StaticHitPayload worldHit() { return world; }

    /** Attachment hits refine the selected host surface, never a second ray behind an obstruction. */
    public BlockHitResult worldBlock() {
        if (carriage != null) return null;
        if (world != null) return world.toBlockHitResult();
        return nativeHit instanceof BlockHitResult block && block.getType() == HitResult.Type.BLOCK ? block : null;
    }

    boolean vanillaOwnsDesk() {
        return world != null && world.console() != null && original instanceof BlockHitResult block
                && block.getType() == HitResult.Type.BLOCK && block.getBlockPos().equals(world.targetPos());
    }

    /** An outline used as a broad phase must not consume a click through a gap in an indexed desk. */
    boolean missedVanillaConsole() {
        return !captured && world == null && carriage == null && original instanceof BlockHitResult block
                && block.getType() == HitResult.Type.BLOCK && nativeHit != original;
    }

    /** Vanilla still owns the click behind an empty part of the desk. Respect its own shorter reach. */
    void restoreNativeTarget(Minecraft mc) {
        double reach = nativeHit instanceof EntityHitResult
                ? mc.player.entityInteractionRange() : mc.player.blockInteractionRange();
        Vec3 from = NeoForgeRayPickBridge.toVec3(ray.origin());
        if (SableCompatHooks.renderHit(level, nativeHit, partial).distanceToSqr(from) <= reach * reach) {
            mc.hitResult = nativeHit;
        } else {
            Vec3 direction = NeoForgeRayPickBridge.toVec3(ray.direction());
            Vec3 end = from.add(direction.scale(reach));
            mc.hitResult = BlockHitResult.miss(end, Direction.getNearest(direction.x, direction.y, direction.z),
                    BlockPos.containing(end));
        }
        mc.crosshairPickEntity = mc.hitResult instanceof EntityHitResult entity ? entity.getEntity() : null;
    }
}
