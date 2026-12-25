package willow.train.hexie.mc.neoforge1211.host;

import java.util.function.Consumer;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.animation.emitter.MovingPartRay;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.picking.ControlInputLayout;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.ControlStepRepeater;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.RayIndex;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh1aAndSs7dHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackEndFaceBlocks;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlock;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlockEntity;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlockEntity;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberMenu;
import willow.train.hexie.mc.neoforge1211.signage.PanelAttachmentSurface;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.traincontrol.cab.CabConsoleGeometry;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleCabHost;

/**
 * Client-side Z0 {@link PickableTarget} registered into {@code HexieCore.rayPicker()} providing exact geometric
 * picking for static world vehicle targets (replacing legacy {@code ClientGeometricPicker} / {@code NativeControlSurface}):
 * <ul>
 *   <li>Fine driving-console control picking delegated strictly to {@code :core} {@link CabConsoleGeometry} &amp; {@link ControlSurface};</li>
 *   <li>Held-control detent stepping delegated strictly to {@code :core} {@link ControlStepRepeater};</li>
 *   <li>Exact JSON coupler &amp; animated door/end-face shape clipping, oversized head shells, and display apertures;</li>
 *   <li>Verbatim {@link #winsAgainstVanilla} &amp; {@code StickerMode}/{@code FreePlaceBlockType} placement-tool guard;</li>
 *   <li>Pure API-6 Channel E {@link GizmoOverlaySubmission} outline generation.</li>
 * </ul>
 */
public final class StaticWorldGeometricPickTarget implements PickableTarget {
    /** Verbatim {@code ClientGeometricPicker.vertex} RGBA {@code (0, 0, 0, 102)}. */
    public static final int OUTLINE_COLOR_ARGB = 0x66000000;
    public static final String OUTLINE_CHANNEL_ID = "hexie:static_geometric_pick_outline";

    /** Live handle state &amp; animation source for static world driving consoles. */
    public record ConsolePoseState(ControlState controls, ControlSurface.Animation animation) {
        public static ConsolePoseState neutral(ConsoleKind kind) {
            return new ConsolePoseState(
                    HandleState.NEUTRAL.toControlState(kind),
                    HandleState.NEUTRAL.toAnimation());
        }
    }

    @FunctionalInterface
    public interface ConsoleStateProvider {
        ConsolePoseState resolve(ClientLevel level, BlockPos pos, BlockState state, ConsoleKind kind, float partialTick);
    }

    public record StaticHitPayload(
            BlockPos targetPos,
            Direction face,
            Vec3 hitLocation,
            String kind,
            CabConsoleGeometry.ControlHit consoleHit,
            PickSubPart part,
            CouplerAdapterRules.SurfacePart surface,
            int adapterIndex
    ) {
        public StaticHitPayload(BlockPos targetPos, Direction face, Vec3 hitLocation, String kind) {
            this(targetPos, face, hitLocation, kind, null, switch (kind) {
                case "door" -> PickSubPart.DOOR_LEAF;
                case "carriage25g_door" -> PickSubPart.ENDFACE_DOOR;
                case "carriage25g_floor", "endface_floor" -> PickSubPart.COUPLER_FLOOR;
                case "carriage25g_adapter" -> PickSubPart.COUPLER_ADAPTER;
                case "carriage25g_coupler", "ss7d_coupler", "endface_coupler" -> PickSubPart.COUPLER_HEAD;
                case "ss7d_plate", "crh2a_number", "display_panel" -> PickSubPart.SIGNAGE_SURFACE;
                default -> PickSubPart.DEFAULT;
            }, null, -1);
        }

        public BlockHitResult toBlockHitResult() {
            return new BlockHitResult(hitLocation, face, targetPos, false);
        }

        /** Verbatim {@code ClientGeometricPicker.Selection.outsideOwner}. */
        public boolean outsideOwner() {
            Vec3 local = hitLocation.subtract(Vec3.atLowerCornerOf(targetPos));
            return local.x < 0.0 || local.x > 1.0
                    || local.y < 0.0 || local.y > 1.0
                    || local.z < 0.0 || local.z > 1.0;
        }

        public boolean hasControlHit() {
            return consoleHit != null;
        }
    }

    private static final UUID STATIC_WORLD_UUID = new UUID(0x5354415449435752L, 0x4C4447454F4D0001L);
    private static volatile ConsoleStateProvider consoleStateProvider =
            (level, pos, state, kind, partialTick) -> ConsolePoseState.neutral(kind);

    private final ControlStepRepeater stepRepeater = new ControlStepRepeater();

    public static void setConsoleStateProvider(ConsoleStateProvider provider) {
        consoleStateProvider = provider != null
                ? provider
                : (level, pos, state, kind, partialTick) -> ConsolePoseState.neutral(kind);
    }

    /** Verbatim {@code ClientGeometricPicker.winsAgainstVanilla} (distance tie preserves vanilla selection). */
    public static boolean winsAgainstVanilla(Vec3 eye, Vec3 geometricPoint, HitResult vanilla) {
        if (eye == null || geometricPoint == null) return false;
        return eye.distanceToSqr(geometricPoint) < vanillaDistanceSquared(eye, vanilla);
    }

    private static double vanillaDistanceSquared(Vec3 eye, HitResult vanilla) {
        if (vanilla == null || vanilla.getType() == HitResult.Type.MISS) return Double.POSITIVE_INFINITY;
        Minecraft mc = Minecraft.getInstance();
        return eye.distanceToSqr(SableCompatHooks.renderHit(mc.level, vanilla, ClientRayPicker.partialTick(mc)));
    }

    /** Verbatim {@code ClientGeometricPicker.use} guard protecting {@code StickerMode} &amp; {@code FreePlaceBlockType}. */
    public static boolean isClientDrivenPlacementTool(ItemStack held) {
        return NeoForgeRayPickBridge.isClientDrivenPlacementTool(held);
    }

    /** True when the geometric hit is a door / door-bearing end-face that must always use client ray picking. */
    public static boolean isDoorHit(StaticHitPayload hit) {
        if (hit == null) return false;
        String k = hit.kind();
        return "door".equals(k) || "carriage25g_door".equals(k);
    }

    /**
     * Returns {@code true} when {@code hit} should take ownership over Minecraft's vanilla {@code HitResult}:
     * for all door hits, client geometric ray picking wins on exact distance ties and same-door hits (only yielding
     * if an unrelated solid block is strictly closer in front); an identified subpart also takes precedence over its own block outline.
     */
    public static boolean winsOrOwnsHit(Vec3 eye, StaticHitPayload hit, HitResult vanilla) {
        if (eye == null || hit == null) return false;
        if (vanilla == null || vanilla.getType() == HitResult.Type.MISS) return true;
        Minecraft mc = Minecraft.getInstance();
        var frame = SableCompatHooks.render(mc.level, hit.targetPos(), ClientRayPicker.partialTick(mc));
        return winsOrOwnsHit(hit, vanilla, eye.distanceToSqr(frame.toWorld(hit.hitLocation())),
                vanillaDistanceSquared(eye, vanilla));
    }

    static boolean winsOrOwnsHit(StaticHitPayload hit, HitResult vanilla, double hitSq, double vanillaSq) {
        if (isDoorHit(hit)) {
            if (vanilla instanceof BlockHitResult bhr && isSameDoorTarget(bhr.getBlockPos(), hit.targetPos())) {
                return true;
            }
            return hitSq <= vanillaSq + 1.0e-4;
        }
        if ((hit.part() != PickSubPart.DEFAULT || "coupler".equals(hit.kind()))
                && vanilla instanceof BlockHitResult bhr
                && bhr.getBlockPos().equals(hit.targetPos())) {
            return true;
        }
        return hitSq < vanillaSq;
    }

    private static boolean isSameDoorTarget(BlockPos vanillaPos, BlockPos doorPos) {
        if (vanillaPos == null || doorPos == null) return false;
        int dx = Math.abs(vanillaPos.getX() - doorPos.getX());
        int dy = Math.abs(vanillaPos.getY() - doorPos.getY());
        int dz = Math.abs(vanillaPos.getZ() - doorPos.getZ());
        if (dy > 1 || (dx + dz) > 1) return false;
        if (vanillaPos.equals(doorPos)) return true;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !NeoForgeRayPickBridge.isChunkLoaded(level, vanillaPos)) return false;
        Block b = level.getBlockState(vanillaPos).getBlock();
        return DoorPickRange.supports(b) || b instanceof PackEndFaceBlocks.Carriage25GEndFaceBlock;
    }

    /** Verbatim {@code ClientGeometricPicker.use} reroute predicate for right-click interaction hooks. */
    public static boolean shouldRerouteUse(Player player, InteractionHand hand, Vec3 eye,
                                           StaticHitPayload hit, HitResult vanilla) {
        if (player == null || hit == null || NeoForgeRayPickBridge.isClientDrivenPlacementTool(player, hand)) {
            return false;
        }
        return winsOrOwnsHit(eye, hit, vanilla);
    }

    /** Delegates held {@code STEP_HOLD} detent stepping directly to {@code :core} {@link ControlStepRepeater}. */
    public ControlStepRepeater stepRepeater() {
        return stepRepeater;
    }

    public List<ControlInputLayout.Binding> tickStepHold(
            List<ControlInputLayout.Binding> bindings,
            Predicate<ControlInputLayout.Binding> physicallyDown) {
        return stepRepeater.tick(bindings, physicallyDown);
    }

    public void resetStepHold() {
        stepRepeater.reset();
    }

    /** Delegates static world driving-console entry-region containment directly to {@code :core} {@link CabConsoleGeometry}. */
    public static boolean canEnterConsoleAt(BlockState state, BlockPos pos, Vec3 worldPoint) {
        if (pos == null || worldPoint == null) return false;
        ConsoleKind kind = NeoForgeRayPickBridge.resolveConsoleKind(state);
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) return false;
        Face facing = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
        return CabConsoleGeometry.canEnterWorld(kind, facing, NeoForgeLevelBlockSpace.toCell(pos),
                NeoForgeRayPickBridge.toVec(worldPoint));
    }

    /** Fine 3D static driving-console control pick delegating strictly to {@code :core} {@link CabConsoleGeometry}. */
    public static Optional<CabConsoleGeometry.ControlHit> pickConsoleControl(
            ClientLevel level, BlockPos pos, BlockState state,
            Vec3 eye, Vec3 unitDir, double maxDistance, float partialTick) {
        if (level == null || pos == null || state == null || maxDistance <= 0.0 || !Double.isFinite(maxDistance)) {
            return Optional.empty();
        }
        ConsoleKind kind = NeoForgeRayPickBridge.resolveConsoleKind(state);
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) return Optional.empty();
        SurfaceRay ray = NeoForgeRayPickBridge.toSurfaceRay(eye, unitDir);
        if (ray == null) return Optional.empty();
        Face face = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        ConsolePoseState pose = resolveConsolePose(level, pos, state, kind, partialTick);
        if (kind == ConsoleKind.CUSTOM) {
            var be = NeoForgeRayPickBridge.blockEntityIfLoaded(level, pos);
            var bsd = be instanceof willow.train.hexie.mc.neoforge1211.customconsole.CustomDrivingConsoleBlockEntity cbe
                    ? cbe.currentBlockStateData() : null;
            return CabConsoleGeometry.pickSurfaceLocal(
                    CustomConsoleCabHost.INSTANCE.surfaceGeometry(bsd),
                    face, cell, ray, maxDistance, pose.controls(), pose.animation());
        }
        return CabConsoleGeometry.pickWorld(kind, face, cell, ray, maxDistance, pose.controls(), pose.animation());
    }

    /**
     * Builds an API-6 Channel E {@link GizmoOverlaySubmission} selection outline for a winning geometric hit,
     * replacing legacy {@code ClientGeometricPicker.outline} via pure-Java wireframe primitives.
     */
    public static Optional<GizmoOverlaySubmission> buildOutlineSubmission(
            ClientLevel level, StaticHitPayload hit, HitResult vanilla, Vec3 eye) {
        if (level == null || hit == null || eye == null || !winsOrOwnsHit(eye, hit, vanilla)) {
            return Optional.empty();
        }
        return outlineForSelection(level, hit);
    }

    static Optional<GizmoOverlaySubmission> outlineForSelection(ClientLevel level, StaticHitPayload hit) {
        BlockPos pos = hit.targetPos();
        if (!NeoForgeRayPickBridge.isChunkLoaded(level, pos)) {
            return Optional.empty();
        }
        BlockState state = level.getBlockState(pos);
        List<GizmoOverlaySubmission.GizmoPrimitive> primitives = new ArrayList<>();
        if ("door".equals(hit.kind())) {
            DoorPickRange range = DoorPickRange.resolve(level, pos, state, true);
            if (range != null && !range.boxes().isEmpty()) {
                for (willow.train.hexie.base.spatial.model.AABB b : range.boxes()) {
                    if (b == null) continue;
                    primitives.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                            new Vec(range.origin().getX() + b.minX(),
                                    range.origin().getY() + b.minY(),
                                    range.origin().getZ() + b.minZ()),
                            new Vec(range.origin().getX() + b.maxX(),
                                    range.origin().getY() + b.maxY(),
                                    range.origin().getZ() + b.maxZ()),
                            OUTLINE_COLOR_ARGB, 1.0f, true));
                }
            }
        }
        if (primitives.isEmpty()) {
            AABB subPartBox = subPartOutlineBox(level, pos, state, hit.kind());
            if (subPartBox != null) {
                AABB worldBox = subPartBox.move(pos);
                primitives.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                        new Vec(worldBox.minX, worldBox.minY, worldBox.minZ),
                        new Vec(worldBox.maxX, worldBox.maxY, worldBox.maxZ),
                        OUTLINE_COLOR_ARGB, 1.0f, true));
            }
        }
        if (primitives.isEmpty()) {
            VoxelShape outline = state.getShape(level, pos, CollisionContext.empty());
            Vec3 local = hit.hitLocation().subtract(Vec3.atLowerCornerOf(pos));
            if (!outline.isEmpty() && ("bogey".equals(hit.kind()) || outline.bounds().inflate(1e-6).contains(local))) {
                appendShapeBoxes(primitives, outline, pos);
            } else {
                ConsoleKind kind = NeoForgeRayPickBridge.resolveConsoleKind(state);
                if (kind != null && kind != ConsoleKind.CRH2A_STANDARD) {
                    var bounds = CabConsoleGeometry.worldControlBounds(
                            kind,
                            NeoForgeLevelBlockSpace.toFace(horizontalFacing(state)),
                            NeoForgeLevelBlockSpace.toCell(pos));
                    if (bounds != null) {
                        primitives.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                                bounds.min(), bounds.max(), OUTLINE_COLOR_ARGB, 1.0f, true));
                    }
                } else {
                    TargetSpec spec = oversizedBoundsFor(state);
                    if (spec != null) {
                        AABB worldBox = spec.localBounds().move(pos);
                        primitives.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                                new Vec(worldBox.minX, worldBox.minY, worldBox.minZ),
                                new Vec(worldBox.maxX, worldBox.maxY, worldBox.maxZ),
                                OUTLINE_COLOR_ARGB, 1.0f, true));
                    } else if (!outline.isEmpty()) {
                        appendShapeBoxes(primitives, outline, pos);
                    }
                }
            }
        }
        if (primitives.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(NeoForgeWorldRenderBridge.blockFrame(pos).attach(
                new GizmoOverlaySubmission(OUTLINE_CHANNEL_ID, 0L, RenderPose.IDENTITY, primitives)));
    }

    @Override
    public Category category() {
        return Category.CARBODY_OPENING;
    }

    @Override
    public Optional<Hit> raycast(Query query, double maxDistance) {
        if (query == null || !Double.isFinite(maxDistance) || maxDistance <= 0.0) return Optional.empty();
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return Optional.empty();
        if (!query.dimensionId().isEmpty()
                && !level.dimension().location().toString().equals(query.dimensionId())) {
            return Optional.empty();
        }
        // Client-driven placement tools (随心贴 / 随心放) must not be hijacked by oversized geometric picking.
        if (mc.player != null && isClientDrivenPlacementTool(mc.player.getMainHandItem())) {
            return Optional.empty();
        }

        Vec3 eye = new Vec3(query.eye().x(), query.eye().y(), query.eye().z());
        Vec3 dir = new Vec3(query.unitDirection().x(), query.unitDirection().y(), query.unitDirection().z());
        float partialTick = ClientRayPicker.partialTick(mc);
        boolean bogeyTool = ClientRayPicker.targetsBogey(false);
        boolean attachments = bogeyTool && BogeyAttachmentStore.hasClientEntries();
        Hit world = TARGETS.bounds() == null && !attachments ? null
                : raycastRegion(level, eye, dir, maxDistance, partialTick, SableCompatHooks.WORLD_FRAME, bogeyTool);
        if (!SableCompatHooks.hasClientPlotProvider() || PLOT_TARGETS.bounds() == null && !attachments) {
            return Optional.ofNullable(world);
        }

        Vec3 end = eye.add(dir.scale(maxDistance));
        class Nearest implements Consumer<SableCompatHooks.Frame> {
            Hit best = world;

            @Override
            public void accept(SableCompatHooks.Frame frame) {
                Vec3 from = frame.toStorage(eye);
                Vec3 delta = frame.toStorage(end).subtract(from);
                double length = delta.length();
                if (length == 0) return;
                double limit = best == null ? length : length * (best.distance() / maxDistance);
                Hit hit = raycastRegion(level, from, delta.scale(1.0 / length), limit, partialTick, frame, bogeyTool);
                if (hit == null || !(hit.payload() instanceof StaticHitPayload target)) return;
                Vec3 point = frame.toWorld(target.hitLocation());
                double distance = point.distanceTo(eye);
                if (best == null || distance < best.distance()) {
                    best = new Hit(hit.category(), hit.targetId(), hit.partId(), distance,
                            NeoForgeRayPickBridge.toVec(point), hit.occludes(), target);
                }
            }
        }
        var nearest = new Nearest();
        SableCompatHooks.collectIntersectingPlots(level, eye, end, 8.5, partialTick, nearest);
        return Optional.ofNullable(nearest.best);
    }

    private Hit raycastRegion(ClientLevel level, Vec3 eye, Vec3 dir, double maxDistance,
                              float partialTick, SableCompatHooks.Frame frame, boolean bogeyTool) {
        var targets = frame == SableCompatHooks.WORLD_FRAME ? TARGETS : PLOT_TARGETS;
        SurfaceRay surfaceRay = new SurfaceRay(
                new Vec(eye.x, eye.y, eye.z), new Vec(dir.x, dir.y, dir.z));
        WorldRay ray = new WorldRay(level, eye, dir, surfaceRay, partialTick);
        Hit best = targets.nearest(surfaceRay, maxDistance, (cursor, limit) -> {
            if (!frame.contains(cursor)) return null;
            if (!NeoForgeRayPickBridge.isChunkLoaded(level, cursor)) return null;
            var state = level.getBlockState(cursor);
            if (state.getBlock() instanceof StandaloneBogeyBlock) {
                if (!bogeyTool || !(level.getBlockEntity(cursor) instanceof StandaloneBogeyBlockEntity be)) return null;
                return pickBogey(cursor, be.bogeyData(),
                        state.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS) == Direction.Axis.X, null, surfaceRay, limit);
            }
            if (bogeyTool && HeadNumberMenu.isCrh2aHeadBlock(state)
                    && level.getBlockEntity(cursor) instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity head
                    && head.bogeyEnabled()) {
                var facing = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
                var mount = BogeySupportResolver.crh2aHeadMountCell(NeoForgeLevelBlockSpace.toCell(cursor), facing);
                return pickBogey(NeoForgeLevelBlockSpace.toBlockPos(mount), head.bogey(), facing.dx() != 0,
                        facing, surfaceRay, limit);
            }
            return ray.intersect(cursor, state, limit);
        }, Hit::distance);
        if (!bogeyTool) return best;
        // Attachments may live on arbitrary vanilla blocks, outside the special-block index.
        double range = maxDistance + MovingPartRay.BOGEY_PICK_MARGIN;
        int maxChunkX = (int) Math.floor(eye.x + range) >> 4;
        int maxChunkZ = (int) Math.floor(eye.z + range) >> 4;
        for (int cx = (int) Math.floor(eye.x - range) >> 4; cx <= maxChunkX; cx++) {
            for (int cz = (int) Math.floor(eye.z - range) >> 4; cz <= maxChunkZ; cz++) {
                for (var bp : BogeyAttachmentStore.clientEntriesInChunk(cx, cz)) {
                    BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(bp.anchorCell());
                    if (!frame.contains(pos) || eye.distanceToSqr(Vec3.atCenterOf(pos)) > range * range
                            || !NeoForgeRayPickBridge.isChunkLoaded(level, pos) || level.isEmptyBlock(pos)) continue;
                    Hit hit = pickBogey(pos, bp.bogey(), bp.xAxis(), null, surfaceRay,
                            best == null ? maxDistance : best.distance());
                    if (hit != null) best = hit;
                }
            }
        }
        return best;
    }

    private static Hit pickBogey(BlockPos pos, BogeyCellData data, boolean xAxis, Face headFacing,
                                  SurfaceRay ray, double limit) {
        var gear = NeoForgeWorldRenderBridge.pickBogey(NeoForgeLevelBlockSpace.toCell(pos), data, xAxis, headFacing, ray, limit);
        if (gear == null) return null;
        var payload = new StaticHitPayload(pos, NeoForgeLevelBlockSpace.toDirection(gear.face()),
                NeoForgeRayPickBridge.toVec3(gear.point()), "bogey");
        return new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, "bogey", gear.distance(), gear.point(), false, payload);
    }

    private static RayIndex<BlockPos> TARGETS = new RayIndex<>();
    private static RayIndex<BlockPos> PLOT_TARGETS = new RayIndex<>();
    private static final java.util.Map<BlockPos, RayIndex<BlockPos>.Entry> ENTRIES = new java.util.HashMap<>();

    static List<BlockPos> consoles(ClientLevel level, SurfaceRay ray, double reach) {
        var result = new ArrayList<BlockPos>();
        TARGETS.query(ray, reach, pos -> {
            if (NeoForgeRayPickBridge.isChunkLoaded(level, pos)
                    && NeoForgeRayPickBridge.resolveConsoleKind(level.getBlockState(pos)) != null) result.add(pos);
        });
        return result;
    }

    static void clearTargets() {
        TARGETS = new RayIndex<>();
        PLOT_TARGETS = new RayIndex<>();
        ENTRIES.clear();
        ClientRayPicker.invalidate();
    }

    static void removeTarget(BlockPos pos) {
        var entry = ENTRIES.remove(pos);
        if (entry != null) {
            entry.remove();
            ClientRayPicker.invalidate();
        }
    }

    static void addTarget(BlockPos pos, BlockState state, boolean moving) {
        removeTarget(pos);
        // Cab controls belong to stationary consoles and HeXie carriages only.
        if (moving && NeoForgeRayPickBridge.resolveConsoleKind(state) != null) return;
        Block b = state.getBlock();
        double pad = b instanceof ModelWorkbenchBlock ? 24 : b instanceof StandaloneBogeyBlock ? MovingPartRay.BOGEY_PICK_MARGIN :
                b instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock || b instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock
                        || HeadNumberMenu.isCrh2aHeadBlock(state)
                        ? 8.5 : 3;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        var bounds = new willow.train.hexie.base.spatial.model.AABB(x - pad, y - pad, z - pad,
                x + 1 + pad, y + 1 + pad, z + 1 + pad);
        ENTRIES.put(pos, (moving ? PLOT_TARGETS : TARGETS).add(bounds, pos));
        ClientRayPicker.invalidate();
    }

    /** One per index query. Each candidate starts with the current distance limit from the index. */
    private static final class WorldRay {
        private final ClientLevel level;
        private final Vec3 eye;
        private final Vec3 dir;
        private final SurfaceRay surfaceRay;
        private final float partialTick;

        private BlockPos pos;
        private BlockState state;
        private Cell cell;
        private Hit best;
        private double limit;
        private Vec3 end;

        WorldRay(ClientLevel level, Vec3 eye, Vec3 dir, SurfaceRay surfaceRay, float partialTick) {
            this.level = level;
            this.eye = eye;
            this.dir = dir;
            this.surfaceRay = surfaceRay;
            this.partialTick = partialTick;
        }

        Hit intersect(BlockPos cursor, BlockState state, double maxDistance) {
            this.pos = cursor.immutable();
            this.state = state;
            cell = NeoForgeLevelBlockSpace.toCell(pos);
            best = null;
            limit = maxDistance;
            pickAnimatedDoor();
            end = eye.add(dir.scale(limit));

            ConsoleKind console = NeoForgeRayPickBridge.resolveConsoleKind(state);
            Block block = state.getBlock();
            if (console != null) {
                pickConsole(console);
            } else if (HeadNumberMenu.isCrh2aHeadBlock(state)) {
                pickHeadNumber();
            } else if (block instanceof UniversalCouplerBlock coupler) {
                pickCoupler(coupler);
            } else if (block instanceof PackEndFaceBlocks.EndFaceCouplerBlockBase) {
                pickEndFace(block);
            } else if (block instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock) {
                pickCrh1Nose();
            } else if (block instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock) {
                pickSs7dHead();
            } else if (DoorPickRange.supports(block)) {
                pickDoorRanges();
            } else if (block instanceof PassengerDisplayPanel panel && panel.isDisplayRoot(state)
                    && PanelDisplayMount.get(state) != PanelDisplayMount.NONE) {
                pickPanel();
            }
            return best;
        }

        private void accept(String id, double distance, Vec point, StaticHitPayload payload) {
            best = new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, id, distance, point, false, payload);
            limit = distance;
            end = payload.hitLocation();
        }

        private void accept(StaticHitPayload payload) {
            Vec3 point = payload.hitLocation();
            accept(payload.kind(), eye.distanceTo(point), NeoForgeRayPickBridge.toVec(point), payload);
        }

        // Only the targets that used position-qualified IDs participate in this convention.
        private void acceptAt(String id, double distance, StaticHitPayload payload) {
            BlockPos owner = payload.targetPos();
            String key = id + "@" + owner.getX() + "," + owner.getY() + "," + owner.getZ();
            accept(key, distance, NeoForgeRayPickBridge.toVec(payload.hitLocation()), payload);
            end = eye.add(dir.scale(distance));
        }

        private void pickAnimatedDoor() {
            var leaf = NeoForgeWorldRenderBridge.pickDoor(cell, surfaceRay, limit, partialTick);
            if (leaf == null) return;
            Vec3 point = NeoForgeRayPickBridge.toVec3(leaf.point());
            BlockPos owner = resolveDoorHitPos(state, pos, point);
            String kind = "carriage25g_endface_dc600".equals(leaf.path()) ? "carriage25g_door" : "door";
            var payload = new StaticHitPayload(owner, NeoForgeLevelBlockSpace.toDirection(leaf.face()), point, kind);
            accept(kind, leaf.distance(), leaf.point(), payload);
        }

        private void pickConsole(ConsoleKind kind) {
            if (kind == ConsoleKind.CRH2A_STANDARD) return;
            Face face = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
            var bounds = CabConsoleGeometry.worldControlBounds(kind, face, cell);
            if (bounds == null) return;
            AABB broadphase = toMcAabb(bounds).inflate(CabConsoleGeometry.ENTRY_BOUNDS_EPSILON);
            if (!broadphase.contains(eye) && broadphase.clip(eye, end).isEmpty()) return;

            ConsolePoseState pose = resolveConsolePose(level, pos, state, kind, partialTick);
            CabConsoleGeometry.ControlHit hit;
            if (kind == ConsoleKind.CUSTOM) {
                var be = NeoForgeRayPickBridge.blockEntityIfLoaded(level, pos);
                var bsd = be instanceof willow.train.hexie.mc.neoforge1211.customconsole.CustomDrivingConsoleBlockEntity cbe
                        ? cbe.currentBlockStateData() : null;
                hit = CabConsoleGeometry.pickSurfaceLocal(
                        CustomConsoleCabHost.INSTANCE.surfaceGeometry(bsd),
                        face, cell, surfaceRay, limit, pose.controls(), pose.animation()).orElse(null);
            } else {
                hit = CabConsoleGeometry.pickWorld(kind, face, cell, surfaceRay, limit, pose.controls(), pose.animation())
                        .orElse(null);
            }
            if (hit == null || hit.distance() >= limit) return;
            var payload = new StaticHitPayload(pos, NeoForgeLevelBlockSpace.toDirection(hit.face()),
                    NeoForgeRayPickBridge.toVec3(hit.point()), "driving_console", hit, PickSubPart.CONSOLE, null, -1);
            acceptAt("driving_console:" + hit.control().id(), hit.distance(), payload);
        }

        private void pickHeadNumber() {
            Player player = Minecraft.getInstance().player;
            if (player == null || !(player.getMainHandItem().getItem() instanceof ColoredBrushItem
                    || player.getOffhandItem().getItem() instanceof ColoredBrushItem)) return;
            Face facing = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
            for (var box : PackHeadGeometryCatalog.playerShellBoxes(PackHeadGeometryCatalog.HeadShellKind.CRH2A_HEAD, facing)) {
                AABB shell = toMcAabb(box).move(pos);
                Vec3 point = shell.clip(eye, end).orElse(null);
                if (point != null) accept(new StaticHitPayload(pos, nearestFace(shell, point), point, "crh2a_number"));
            }
        }

        private UniversalCouplerBlockEntity couplerEntity() {
            return level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity be ? be : null;
        }

        private void pickCoupler(UniversalCouplerBlock coupler) {
            Direction facing = horizontalFacing(state);
            var be = couplerEntity();
            var adapter = be != null ? be.adapter() : null;
            var mesh = coupler.couplerSurfaceMesh();
            boolean open = state.hasProperty(UniversalCouplerBlock.OPEN) && state.getValue(UniversalCouplerBlock.OPEN);
            if (mesh != null) {
                // The mesh already includes the whole adapter stack.
                float cover = be != null ? be.coverProgress(partialTick) : (open ? 1f : 0f);
                float rescue = be != null ? be.rescueKnuckleProgress(partialTick) : 0f;
                Vec base = new Vec(cell.x(), cell.y(), cell.z());
                var hit = CouplerAdapterRules.clipLocal(mesh, NeoForgeLevelBlockSpace.toFace(facing), cover,
                        coupler.defaultCouplerModelId(), adapter, rescue,
                        NeoForgeRayPickBridge.toVec(eye).subtract(base), NeoForgeRayPickBridge.toVec(end).subtract(base));
                if (hit == null) return;
                Vec3 point = NeoForgeRayPickBridge.toVec3(base.add(hit.point()));
                double distance = eye.distanceTo(point);
                if (distance < limit) {
                    var payload = new StaticHitPayload(pos, NeoForgeLevelBlockSpace.toDirection(hit.face()),
                            point, "coupler", null, hit.pickPart(mesh.hasCovers()), hit.part(), hit.adapterIndex());
                    acceptAt("coupler", distance, payload);
                }
                return;
            }

            if (coupler.geometry() != null) {
                BlockHitResult hit = coupler.geometry().shape(facing, open).clip(eye, end, pos);
                if (hit != null) acceptCoupler(hit.getDirection(), hit.getLocation());
            } else {
                clipCoupler(rotateBox(new AABB(0.05, 0.15, -0.55, 0.95, 1.05, 1.05), facing).move(pos));
            }
            if (adapter != null) {
                clipCoupler(mountedAdapterWorldBounds(coupler, adapter, facing, cell.x(), cell.y(), cell.z()));
            }
        }

        private void clipCoupler(AABB bounds) {
            Vec3 point = bounds.clip(eye, end).orElse(null);
            if (point != null) acceptCoupler(nearestFace(bounds, point), point);
        }

        private void acceptCoupler(Direction face, Vec3 point) {
            double distance = eye.distanceTo(point);
            if (distance < limit) acceptAt("coupler", distance, new StaticHitPayload(pos, face, point, "coupler"));
        }

        private void pickEndFace(Block block) {
            Direction facing = horizontalFacing(state);
            Face coreFacing = NeoForgeLevelBlockSpace.toFace(facing);
            boolean is25g = block instanceof PackEndFaceBlocks.Carriage25GEndFaceBlock;
            var be = couplerEntity();
            var adapter = be == null ? null : be.adapter();
            var arm = new MovingPartRay(surfaceRay, limit, partialTick, HexieNeoForgeClientInit.partTriangleSource());
            arm.testWorldEndFace(cell, BuiltInRegistries.BLOCK.getKey(block).getPath(), coreFacing, adapter,
                    be == null ? 1f : be.rescueKnuckleProgress(partialTick));
            var contact = arm.nearest();
            if (contact != null) {
                String kind = !is25g ? "endface_coupler" : contact.part() == PickSubPart.COUPLER_ADAPTER
                        ? "carriage25g_adapter" : "carriage25g_coupler";
                var payload = new StaticHitPayload(pos, NeoForgeLevelBlockSpace.toDirection(contact.face()),
                        NeoForgeRayPickBridge.toVec3(contact.point()), kind, null, contact.part(), null, -1);
                accept(kind, contact.distance(), contact.point(), payload);
            }

            if (is25g) {
                float progress = be != null ? be.coverProgress(partialTick)
                        : state.getValue(PackEndFaceBlocks.Carriage25GEndFaceBlock.OPEN) ? 1f : 0f;
                pickCarriage25End(coreFacing, progress, adapter != null, !arm.hasCouplerSurface());
                return;
            }

            // Both the moving arm and its fixed installation floor operate the coupler.
            clipEndFace(new AABB(pos), "endface_floor");
            if (!arm.hasCouplerSurface()) {
                clipEndFace(endFaceCouplerLocalBox(facing, adapter != null).move(pos), "endface_coupler");
            }
        }

        private void clipEndFace(AABB bounds, String kind) {
            Vec3 hit = bounds.clip(eye, end).orElse(null);
            if (hit != null) accept(new StaticHitPayload(pos, nearestFace(bounds, hit), hit, kind));
        }

        private void pickCarriage25End(Face facing, float progress, boolean adapter, boolean includeCoupler) {
            Vec base = new Vec(cell.x(), cell.y(), cell.z());
            var h = PackHeadGeometryCatalog.pickCarriage25gEndFace(facing, progress, adapter,
                    surfaceRay.origin().subtract(base), NeoForgeRayPickBridge.toVec(end).subtract(base),
                    includeCoupler).orElse(null);
            if (h == null || h.distanceSq() >= limit * limit) return;
            String kind = switch (h.partTag()) {
                case PackHeadGeometryCatalog.TAG_DOOR -> "carriage25g_door";
                case PackHeadGeometryCatalog.TAG_COUPLER_HEAD -> "carriage25g_coupler";
                case PackHeadGeometryCatalog.TAG_COUPLER_FLOOR -> "carriage25g_floor";
                case PackHeadGeometryCatalog.TAG_COUPLER_ADAPTER -> "carriage25g_adapter";
                default -> "carriage25g_wall";
            };
            Vec point = base.add(h.point());
            var payload = new StaticHitPayload(pos, NeoForgeLevelBlockSpace.toDirection(h.nearestFace()),
                    NeoForgeRayPickBridge.toVec3(point), kind);
            accept(kind, Math.sqrt(h.distanceSq()), point, payload);
        }

        private void pickCrh1Nose() {
            Direction facing = horizontalFacing(state);
            float progress = level.getBlockEntity(pos) instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlockEntity be
                    ? be.animationProgress(partialTick)
                    : (state.hasProperty(Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock.OPEN)
                    && state.getValue(Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock.OPEN) ? 1f : 0f);
            var hit = PackHeadCollisionGeometry.pickCrh1aHead(pos, facing, progress, eye, end);
            if (hit.kind() == PackHeadCollisionGeometry.Crh1aHeadPickKind.NONE) return;
            double distance = eye.distanceTo(hit.point());
            if (distance >= limit) return;
            Direction face = Direction.getNearest(hit.normal().x, hit.normal().y, hit.normal().z);
            PickSubPart part = hit.kind() == PackHeadCollisionGeometry.Crh1aHeadPickKind.COUPLER_HEAD
                    ? PickSubPart.COUPLER_HEAD : PickSubPart.COUPLER_COVER;
            var payload = new StaticHitPayload(pos, face, hit.point(), "crh1_nose", null, part, null, -1);
            acceptAt("crh1_nose", distance, payload);
        }

        private void pickSs7dHead() {
            Direction facing = horizontalFacing(state);
            boolean sidePlates = level.getBlockEntity(pos) instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlockEntity be
                    && be.hasSidePlates();
            float progress = NeoForgeWorldRenderBridge.ss7dKnuckleProgress(cell,
                    state.getValue(Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock.OPEN), partialTick);
            Vec base = new Vec(cell.x(), cell.y(), cell.z());
            var hit = PackHeadGeometryCatalog.pickSs7dHead(NeoForgeLevelBlockSpace.toFace(facing), sidePlates, progress,
                    surfaceRay.origin().subtract(base), NeoForgeRayPickBridge.toVec(end).subtract(base)).orElse(null);
            if (hit == null) return;
            Vec3 point = NeoForgeRayPickBridge.toVec3(base.add(hit.point()));
            double distance = eye.distanceTo(point);
            if (distance >= limit) return;
            Direction face = Direction.getNearest(hit.normal().x(), hit.normal().y(), hit.normal().z());
            String kind = PackHeadGeometryCatalog.TAG_COUPLER_HEAD.equals(hit.partTag()) ? "ss7d_coupler" : "ss7d_plate";
            acceptAt(kind, distance, new StaticHitPayload(pos, face, point, kind));
        }

        private void pickDoorRanges() {
            DoorPickRange range = DoorPickRange.resolve(level, pos, state, false);
            if (range == null) return;
            for (var box : range.boxes()) {
                if (box == null) continue;
                AABB bounds = toMcAabb(box).move(range.origin());
                Vec3 point = bounds.clip(eye, end).orElse(null);
                if (point == null) continue;
                double distance = eye.distanceTo(point);
                if (distance >= limit) continue;
                BlockPos owner = resolveDoorHitPos(range.rootState(), range.origin(), point);
                acceptAt("door", distance, new StaticHitPayload(owner, nearestFace(bounds, point), point, "door"));
            }
        }

        private void pickPanel() {
            var surface = PanelAttachmentSurface.pick(level, pos, state, eye, end);
            if (surface == null || surface.control() == PanelAttachmentSurface.Control.PANEL) return;
            var hit = surface.hit();
            accept(new StaticHitPayload(hit.getBlockPos(), hit.getDirection(), hit.getLocation(), "display_panel"));
        }
    }

    private static final java.util.Map<Block, Boolean> GEOMETRIC_CANDIDATE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    static boolean isGeometricPickCandidate(BlockState state) {
        if (state == null || state.isAir()) return false;
        return GEOMETRIC_CANDIDATE_CACHE.computeIfAbsent(state.getBlock(), block -> {
            if (block instanceof UniversalCouplerBlock
                    || block instanceof StandaloneBogeyBlock
                    || block instanceof PackEndFaceBlocks.EndFaceCouplerBlockBase
                    || block instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock
                    || block instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock
                    || DoorPickRange.supports(block)
                    || HeadNumberMenu.isCrh2aHeadBlock(block.defaultBlockState())
                    || PassengerDisplayPanel.supports(block)) {
                return true;
            }
            return NeoForgeRayPickBridge.resolveConsoleKind(block.defaultBlockState()) != null;
        });
    }

    private record TargetSpec(String kind, AABB localBounds) {}

    private static TargetSpec oversizedBoundsFor(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof PassengerDisplayPanel panel
                && panel.isDisplayRoot(state)
                && PanelDisplayMount.get(state) != PanelDisplayMount.NONE) {
            Direction facing = horizontalFacing(state);
            return new TargetSpec("display_panel",
                    rotateBox(new AABB(-0.05, 0.45, -0.15, 1.05, 1.05, 0.35), facing));
        }
        return null;
    }

    private static AABB endFaceCouplerLocalBox(Direction facing, boolean hasAdapter) {
        double minZ = hasAdapter ? -2.20 : -1.40;
        return rotateBox(new AABB(0.20, 0.30, minZ, 0.80, 0.95, 0.0), facing);
    }

    private static AABB subPartOutlineBox(ClientLevel level, BlockPos pos, BlockState state, String kind) {
        if (kind == null) return null;
        Direction facing = horizontalFacing(state);
        return switch (kind) {
            case "carriage25g_door" -> {
                boolean open = state.hasProperty(PackEndFaceBlocks.Carriage25GEndFaceBlock.OPEN)
                        && state.getValue(PackEndFaceBlocks.Carriage25GEndFaceBlock.OPEN);
                AABB local = open
                        ? new AABB(0.825, 1.0, -1.0640625, 0.95, 3.0, -0.1640625)
                        : toMcAabb(PackHeadGeometryCatalog.CARRIAGE25G_DOOR_LEAF_NORTH);
                yield rotateBox(local, facing);
            }
            case "endface_floor" -> new AABB(0, 0, 0, 1, 1, 1);
            case "carriage25g_floor" -> toMcAabb(PackHeadGeometryCatalog.CARRIAGE25G_FLOOR_BOX_NORTH);
            case "carriage25g_coupler" -> rotateBox(toMcAabb(PackHeadGeometryCatalog.CARRIAGE25G_COUPLER_BOX_NORTH), facing);
            case "carriage25g_adapter" -> rotateBox(toMcAabb(PackHeadGeometryCatalog.CARRIAGE25G_ADAPTER_BOX_NORTH), facing);
            case "endface_coupler" -> {
                boolean hasAdapter = level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity u
                        && u.adapter() != null;
                yield endFaceCouplerLocalBox(facing, hasAdapter);
            }
            case "crh1_nose" -> PackHeadCollisionGeometry.controlBounds(
                    PackHeadGeometryCatalog.HeadShellKind.CRH1A_HEAD, facing);
            case "ss7d_coupler" -> rotateBox(new AABB(0.20, 0.35, -1.85, 0.80, 0.76, -1.00), facing);
            default -> null;
        };
    }

    private static AABB mountedAdapterWorldBounds(
            UniversalCouplerBlock coupler,
            CouplerCellData.AdapterRecord adapter,
            Direction facing,
            int x, int y, int z) {
        double totalDepth = 0.0;
        for (CouplerCellData.AdapterRecord layer : adapter.items()) {
            totalDepth += Math.max(0.15, layer.thickness());
        }
        double contactZ = coupler.couplerSurfaceMesh() != null
                ? coupler.couplerSurfaceMesh().contact().z()
                : (CouplerAdapterRules.AUTO_MODEL.equals(coupler.defaultCouplerModelId()) ? -0.2140625 : 0.0);
        AABB local = new AABB(0.05, 0.15, contactZ - totalDepth - 0.15, 0.95, 1.05, contactZ + 0.15);
        return rotateBox(local, facing).move(x, y, z);
    }

    private static ConsolePoseState resolveConsolePose(
            ClientLevel level, BlockPos pos, BlockState state, ConsoleKind kind, float partialTick) {
        ConsolePoseState resolved = consoleStateProvider.resolve(level, pos, state, kind, partialTick);
        if (resolved == null || resolved.controls() == null) {
            return ConsolePoseState.neutral(kind);
        }
        return resolved.animation() != null
                ? resolved
                : new ConsolePoseState(resolved.controls(), ControlSurface.Animation.AT_TARGET);
    }

    private static BlockPos resolveDoorHitPos(BlockState state, BlockPos cursor, Vec3 hitPt) {
        if (state.getBlock() instanceof DoorBlock && state.hasProperty(DoorBlock.HALF)) {
            BlockPos root = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                    ? cursor.below()
                    : cursor.immutable();
            return hitPt.y >= root.getY() + 1.0 ? root.above() : root;
        }
        return cursor.immutable();
    }

    private static Direction horizontalFacing(BlockState state) {
        return state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? state.getValue(HorizontalDirectionalBlock.FACING)
                : Direction.NORTH;
    }

    private static void appendShapeBoxes(
            List<GizmoOverlaySubmission.GizmoPrimitive> out, VoxelShape shape, BlockPos pos) {
        for (AABB box : shape.toAabbs()) {
            AABB worldBox = box.move(pos);
            out.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                    new Vec(worldBox.minX, worldBox.minY, worldBox.minZ),
                    new Vec(worldBox.maxX, worldBox.maxY, worldBox.maxZ),
                    OUTLINE_COLOR_ARGB, 1.0f, true));
        }
    }

    private static AABB toMcAabb(willow.train.hexie.base.spatial.model.AABB b) {
        return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
    }

    private static AABB rotateBox(AABB box, Direction facing) {
        return switch (facing) {
            case SOUTH -> new AABB(1.0 - box.maxX, box.minY, 1.0 - box.maxZ, 1.0 - box.minX, box.maxY, 1.0 - box.minZ);
            case EAST -> new AABB(1.0 - box.maxZ, box.minY, box.minX, 1.0 - box.minZ, box.maxY, box.maxX);
            case WEST -> new AABB(box.minZ, box.minY, 1.0 - box.maxX, box.maxZ, box.maxY, 1.0 - box.minX);
            default -> box;
        };
    }

    private static Direction nearestFace(AABB box, Vec3 pt) {
        double dMinX = Math.abs(pt.x - box.minX), dMaxX = Math.abs(pt.x - box.maxX);
        double dMinY = Math.abs(pt.y - box.minY), dMaxY = Math.abs(pt.y - box.maxY);
        double dMinZ = Math.abs(pt.z - box.minZ), dMaxZ = Math.abs(pt.z - box.maxZ);
        double best = dMinX;
        Direction face = Direction.WEST;
        if (dMaxX < best) { best = dMaxX; face = Direction.EAST; }
        if (dMinY < best) { best = dMinY; face = Direction.DOWN; }
        if (dMaxY < best) { best = dMaxY; face = Direction.UP; }
        if (dMinZ < best) { best = dMinZ; face = Direction.NORTH; }
        if (dMaxZ < best) { face = Direction.SOUTH; }
        return face;
    }
}
