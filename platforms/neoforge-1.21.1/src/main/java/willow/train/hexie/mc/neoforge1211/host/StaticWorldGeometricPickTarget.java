package willow.train.hexie.mc.neoforge1211.host;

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
import net.minecraft.resources.ResourceLocation;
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
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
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
import willow.train.hexie.carbody.geometry.EmuDoorKinematics;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorEntity;
import willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartMemberBlock;
import willow.train.hexie.mc.neoforge1211.carbody.Train25EndFaceBlock;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlock;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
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
import willow.train.hexie.mc.neoforge1211.station.ElectricFenceDoor;
import willow.train.hexie.mc.neoforge1211.station.FacilityCollision;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.traincontrol.cab.CabConsoleGeometry;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;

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
        return NeoForgeRayPickBridge.winsAgainstVanilla(eye, geometricPoint, vanilla);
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
        ClientLevel level = Minecraft.getInstance().level;
        Vec3 hitWorld = (level != null && SableCompatHooks.contains(level, hit.targetPos()))
                ? SableCompatHooks.render(level, hit.targetPos(), 1.0f).toWorld(hit.hitLocation())
                : hit.hitLocation();
        if (isDoorHit(hit)) {
            if (vanilla instanceof BlockHitResult bhr && isSameDoorTarget(bhr.getBlockPos(), hit.targetPos())) {
                return true;
            }
            return eye.distanceToSqr(hitWorld) <= eye.distanceToSqr(vanilla.getLocation()) + 1.0e-4;
        }
        if ((hit.part() != PickSubPart.DEFAULT || "coupler".equals(hit.kind()))
                && vanilla instanceof BlockHitResult bhr
                && bhr.getBlockPos().equals(hit.targetPos())) {
            return true;
        }
        return winsAgainstVanilla(eye, hitWorld, vanilla);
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
        return isRangePickedDoor(b) || b instanceof PackEndFaceBlocks.Carriage25GEndFaceBlock;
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
        BlockPos pos = hit.targetPos();
        if (!NeoForgeRayPickBridge.isChunkLoaded(level, pos)) {
            return Optional.empty();
        }
        BlockState state = level.getBlockState(pos);
        List<GizmoOverlaySubmission.GizmoPrimitive> primitives = new ArrayList<>();
        if ("door".equals(hit.kind())) {
            DoorPickRange range = resolveDoorPickRange(level, pos, state, true);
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
        return Optional.of(new GizmoOverlaySubmission(OUTLINE_CHANNEL_ID, 0L, RenderPose.IDENTITY, primitives));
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
        Vec3 end = eye.add(dir.scale(maxDistance));
        float partialTick = ClientRayPicker.partialTick(mc);

        Hit best = raycastRegion(level, eye, dir, maxDistance, partialTick, null);
        double[] bestDistBox = new double[] { best != null ? best.distance() : maxDistance };
        Hit[] bestBox = new Hit[] { best };

        // Also test intersecting Sable physics sublevel plots in each plot's storage space.
        SableCompatHooks.collectIntersectingPlots(level, eye, end, 8.5, partialTick, (frame, bounds) -> {
            Vec3 localEye = frame.toStorage(eye);
            Vec3 localEnd = frame.toStorage(end);
            Vec3 localDelta = localEnd.subtract(localEye);
            double localLen = localDelta.length();
            if (!Double.isFinite(localLen) || localLen < 1.0e-6) return;
            Vec3 localDir = localDelta.scale(1.0 / localLen);
            Hit plotHit = raycastRegion(level, localEye, localDir, localLen, partialTick, bounds);
            if (plotHit == null || !(plotHit.payload() instanceof StaticHitPayload sp)) return;
            Vec3 worldHitPt = frame.toWorld(sp.hitLocation());
            double worldDist = worldHitPt.distanceTo(eye);
            if (worldDist < bestDistBox[0]) {
                bestDistBox[0] = worldDist;
                bestBox[0] = new Hit(
                        plotHit.category(),
                        plotHit.targetId(),
                        plotHit.partId(),
                        worldDist,
                        new Vec(worldHitPt.x, worldHitPt.y, worldHitPt.z),
                        plotHit.occludes(),
                        sp);
            }
        });
        return Optional.ofNullable(bestBox[0]);
    }

    private Hit raycastRegion(ClientLevel level, Vec3 eye, Vec3 dir, double maxDistance,
                              float partialTick, BlockPos[] plotBounds) {
        SurfaceRay surfaceRay = new SurfaceRay(
                new Vec(eye.x, eye.y, eye.z), new Vec(dir.x, dir.y, dir.z));
        boolean bogeyTool = ClientRayPicker.targetsBogey(false);
        Hit best = TARGETS.nearest(surfaceRay, maxDistance, (cursor, limit) -> {
            if (!insidePlot(cursor, plotBounds)) return null;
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
            return intersect(level, cursor, state, eye, dir, surfaceRay, limit, partialTick);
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
                    if (!insidePlot(pos, plotBounds) || eye.distanceToSqr(Vec3.atCenterOf(pos)) > range * range
                            || !NeoForgeRayPickBridge.isChunkLoaded(level, pos) || level.isEmptyBlock(pos)) continue;
                    Hit hit = pickBogey(pos, bp.bogey(), bp.xAxis(), null, surfaceRay,
                            best == null ? maxDistance : best.distance());
                    if (hit != null) best = hit;
                }
            }
        }
        return best;
    }

    private static boolean insidePlot(BlockPos pos, BlockPos[] bounds) {
        return bounds == null || bounds.length < 2
                || (pos.getX() >= bounds[0].getX() && pos.getX() <= bounds[1].getX()
                && pos.getY() >= bounds[0].getY() && pos.getY() <= bounds[1].getY()
                && pos.getZ() >= bounds[0].getZ() && pos.getZ() <= bounds[1].getZ());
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

    static void addTarget(BlockPos pos, BlockState state) {
        removeTarget(pos);
        Block b = state.getBlock();
        double pad = b instanceof ModelWorkbenchBlock ? 24 : b instanceof StandaloneBogeyBlock ? MovingPartRay.BOGEY_PICK_MARGIN :
                b instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock || b instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock
                        || HeadNumberMenu.isCrh2aHeadBlock(state)
                        ? 8.5 : 3;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        var bounds = new willow.train.hexie.base.spatial.model.AABB(x - pad, y - pad, z - pad,
                x + 1 + pad, y + 1 + pad, z + 1 + pad);
        ENTRIES.put(pos, TARGETS.add(bounds, pos));
        ClientRayPicker.invalidate();
    }

    private Hit intersect(ClientLevel level, BlockPos cursor, BlockState state, Vec3 eye, Vec3 dir,
                          SurfaceRay surfaceRay, double maxDistance, float partialTick) {
        int x = cursor.getX(), y = cursor.getY(), z = cursor.getZ();
        Hit best = null;
        double bestDist = maxDistance;
        var leaf = NeoForgeWorldRenderBridge.pickDoor(new Cell(x, y, z), surfaceRay, bestDist, partialTick);
        if (leaf != null) {
            Vec3 point = NeoForgeRayPickBridge.toVec3(leaf.point());
            BlockPos owner = resolveDoorHitPos(state, cursor, point);
            String kind = "carriage25g_endface_dc600".equals(leaf.path()) ? "carriage25g_door" : "door";
            var payload = new StaticHitPayload(owner, NeoForgeLevelBlockSpace.toDirection(leaf.face()), point, kind);
            bestDist = leaf.distance();
            best = new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, kind, bestDist, leaf.point(), false, payload);
        }
        Vec3 end = eye.add(dir.scale(bestDist));
        // 1. Fine 3D driving-console picking via :core CabConsoleGeometry & ControlSurface (Z4-C06).
        ConsoleKind consoleKind = NeoForgeRayPickBridge.resolveConsoleKind(state);
        if (consoleKind != null) {
            if (consoleKind != ConsoleKind.CRH2A_STANDARD) {
                Face face = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
                Cell cell = new Cell(x, y, z);
                var coreBounds = CabConsoleGeometry.worldControlBounds(consoleKind, face, cell);
                if (coreBounds != null) {
                    AABB broadphase = toMcAabb(coreBounds).inflate(CabConsoleGeometry.ENTRY_BOUNDS_EPSILON);
                    if (broadphase.contains(eye) || broadphase.clip(eye, end).isPresent()) {
                        BlockPos consolePos = cursor.immutable();
                        ConsolePoseState pose = resolveConsolePose(level, consolePos, state, consoleKind, partialTick);
                        Optional<CabConsoleGeometry.ControlHit> hitOpt = CabConsoleGeometry.pickWorld(
                                consoleKind, face, cell, surfaceRay, bestDist, pose.controls(), pose.animation());
                        if (hitOpt.isPresent() && hitOpt.get().distance() < bestDist) {
                            CabConsoleGeometry.ControlHit controlHit = hitOpt.get();
                            bestDist = controlHit.distance();
                            end = eye.add(dir.scale(bestDist));
                            Vec3 hitPt = NeoForgeRayPickBridge.toVec3(controlHit.point());
                            Direction hitFace = NeoForgeLevelBlockSpace.toDirection(controlHit.face());
                            StaticHitPayload payload = new StaticHitPayload(
                                    consolePos, hitFace, hitPt, "driving_console", controlHit, PickSubPart.CONSOLE, null, -1);
                            best = new Hit(
                                    Category.CARBODY_OPENING,
                                    STATIC_WORLD_UUID,
                                    "driving_console:" + controlHit.control().id()
                                            + "@" + consolePos.getX() + "," + consolePos.getY() + "," + consolePos.getZ(),
                                    bestDist,
                                    controlHit.point(),
                                    false,
                                    payload);
                        }
                    }
                }
            }
            return best;
        }

        Block block = state.getBlock();

        if (HeadNumberMenu.isCrh2aHeadBlock(state)) {
            Player player = Minecraft.getInstance().player;
            if (player == null || !(player.getMainHandItem().getItem() instanceof ColoredBrushItem
                    || player.getOffhandItem().getItem() instanceof ColoredBrushItem)) return best;
            Face facing = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
            for (var box : PackHeadGeometryCatalog.playerShellBoxes(PackHeadGeometryCatalog.HeadShellKind.CRH2A_HEAD, facing)) {
                AABB shell = toMcAabb(box).move(cursor);
                var point = shell.clip(eye, end).orElse(null);
                if (point == null) continue;
                end = point;
                var payload = new StaticHitPayload(cursor, nearestFace(shell, point), point, "crh2a_number");
                best = new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, "crh2a_number", eye.distanceTo(point),
                        NeoForgeRayPickBridge.toVec(point), false, payload);
            }
            return best;
        }

        // 2. Exact coupler triangle-mesh clipping (UniversalCouplerBlock authored surface mesh + full adapter stack).
        if (block instanceof UniversalCouplerBlock coupler) {
            Direction facing = horizontalFacing(state);
            UniversalCouplerBlockEntity couplerBe = level.getBlockEntity(cursor) instanceof UniversalCouplerBlockEntity be
                    ? be : null;
            CouplerAdapterRules.CouplerSurfaceMesh mesh = coupler.couplerSurfaceMesh();
            if (mesh != null) {
                float coverProgress = couplerBe != null
                        ? couplerBe.coverProgress(partialTick)
                        : (state.hasProperty(UniversalCouplerBlock.OPEN)
                                && state.getValue(UniversalCouplerBlock.OPEN) ? 1.0f : 0.0f);
                CouplerCellData.AdapterRecord adapterStack = couplerBe != null ? couplerBe.adapter() : null;
                float rescueProgress = couplerBe != null ? couplerBe.rescueKnuckleProgress(partialTick) : 0.0f;
                Vec localEye = new Vec(eye.x - x, eye.y - y, eye.z - z);
                Vec localEnd = new Vec(end.x - x, end.y - y, end.z - z);
                CouplerAdapterRules.HitClassification surfaceHit = CouplerAdapterRules.clipLocal(
                        mesh,
                        NeoForgeLevelBlockSpace.toFace(facing),
                        coverProgress,
                        coupler.defaultCouplerModelId(),
                        adapterStack,
                        rescueProgress,
                        localEye,
                        localEnd);
                if (surfaceHit != null) {
                    Vec3 hitPt = new Vec3(
                            x + surfaceHit.point().x(),
                            y + surfaceHit.point().y(),
                            z + surfaceHit.point().z());
                    double dist = hitPt.distanceTo(eye);
                    if (dist < bestDist) {
                        bestDist = dist;
                        end = eye.add(dir.scale(bestDist));
                        BlockPos pos = cursor.immutable();
                        Direction hitFace = NeoForgeLevelBlockSpace.toDirection(surfaceHit.face());
                        StaticHitPayload payload = new StaticHitPayload(pos, hitFace, hitPt, "coupler", null,
                                surfaceHit.pickPart(mesh.hasCovers()), surfaceHit.part(), surfaceHit.adapterIndex());
                        best = new Hit(
                                Category.CARBODY_OPENING,
                                STATIC_WORLD_UUID,
                                "coupler@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                                dist,
                                new Vec(hitPt.x, hitPt.y, hitPt.z),
                                false,
                                payload);
                    }
                }
                return best;
            }
            if (coupler.geometry() != null) {
                boolean open = state.hasProperty(UniversalCouplerBlock.OPEN)
                        && state.getValue(UniversalCouplerBlock.OPEN);
                VoxelShape shape = coupler.geometry().shape(facing, open);
                BlockHitResult clip = shape.clip(eye, end, cursor);
                if (clip != null) {
                    Vec3 hitPt = clip.getLocation();
                    double dist = hitPt.distanceTo(eye);
                    if (dist < bestDist) {
                        bestDist = dist;
                        end = eye.add(dir.scale(bestDist));
                        BlockPos pos = cursor.immutable();
                        StaticHitPayload payload = new StaticHitPayload(pos, clip.getDirection(), hitPt, "coupler");
                        best = new Hit(
                                Category.CARBODY_OPENING,
                                STATIC_WORLD_UUID,
                                "coupler@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                                dist,
                                new Vec(hitPt.x, hitPt.y, hitPt.z),
                                false,
                                payload);
                    }
                }
            } else {
                AABB worldBox = rotateBox(new AABB(0.05, 0.15, -0.55, 0.95, 1.05, 1.05), facing).move(x, y, z);
                Optional<Vec3> clip = worldBox.clip(eye, end);
                if (clip.isPresent()) {
                    Vec3 hitPt = clip.get();
                    double dist = hitPt.distanceTo(eye);
                    if (dist < bestDist) {
                        bestDist = dist;
                        end = eye.add(dir.scale(bestDist));
                        BlockPos pos = cursor.immutable();
                        StaticHitPayload payload = new StaticHitPayload(pos, nearestFace(worldBox, hitPt), hitPt, "coupler");
                        best = new Hit(
                                Category.CARBODY_OPENING,
                                STATIC_WORLD_UUID,
                                "coupler@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                                dist,
                                new Vec(hitPt.x, hitPt.y, hitPt.z),
                                false,
                                payload);
                    }
                }
            }
            if (couplerBe != null && couplerBe.adapter() != null) {
                AABB adapterWorldBox = mountedAdapterWorldBounds(coupler, couplerBe.adapter(), facing, x, y, z);
                Optional<Vec3> clip = adapterWorldBox.clip(eye, end);
                if (clip.isPresent()) {
                    Vec3 hitPt = clip.get();
                    double dist = hitPt.distanceTo(eye);
                    if (dist < bestDist) {
                        bestDist = dist;
                        end = eye.add(dir.scale(bestDist));
                        BlockPos pos = cursor.immutable();
                        StaticHitPayload payload = new StaticHitPayload(pos, nearestFace(adapterWorldBox, hitPt), hitPt, "coupler");
                        best = new Hit(
                                Category.CARBODY_OPENING,
                                STATIC_WORLD_UUID,
                                "coupler@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                                dist,
                                new Vec(hitPt.x, hitPt.y, hitPt.z),
                                false,
                                payload);
                    }
                }
            }
            return best;
        }

        // The arm and the fixed installation floor both operate the coupler.
        if (block instanceof PackEndFaceBlocks.EndFaceCouplerBlockBase) {
            Direction facing = horizontalFacing(state);
            Face coreFacing = NeoForgeLevelBlockSpace.toFace(facing);
            boolean is25g = block instanceof PackEndFaceBlocks.Carriage25GEndFaceBlock;
            var be = level.getBlockEntity(cursor) instanceof UniversalCouplerBlockEntity u ? u : null;
            var adapter = be == null ? null : be.adapter();
            Cell owner = new Cell(x, y, z);
            var arm = new MovingPartRay(surfaceRay, bestDist, partialTick, HexieNeoForgeClientInit.partTriangleSource());
            arm.testWorldEndFace(owner, BuiltInRegistries.BLOCK.getKey(block).getPath(), coreFacing, adapter,
                    be == null ? 1f : be.rescueKnuckleProgress(partialTick));
            var contact = arm.nearest();
            if (contact != null) {
                String kind = !is25g ? "endface_coupler" : contact.part() == PickSubPart.COUPLER_ADAPTER
                        ? "carriage25g_adapter" : "carriage25g_coupler";
                end = NeoForgeRayPickBridge.toVec3(contact.point());
                bestDist = contact.distance();
                var payload = new StaticHitPayload(cursor, NeoForgeLevelBlockSpace.toDirection(contact.face()), end,
                        kind, null, contact.part(), null, -1);
                best = new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, kind, bestDist, contact.point(), false, payload);
            }
            if (is25g) {
                float progress = be != null ? be.coverProgress(partialTick)
                        : state.getValue(PackEndFaceBlocks.Carriage25GEndFaceBlock.OPEN) ? 1f : 0f;
                Vec base = new Vec(x, y, z);
                var h = PackHeadGeometryCatalog.pickCarriage25gEndFace(coreFacing, progress, adapter != null,
                        surfaceRay.origin().subtract(base), NeoForgeRayPickBridge.toVec(end).subtract(base),
                        !arm.hasCouplerSurface()).orElse(null);
                if (h == null || h.distanceSq() >= bestDist * bestDist) return best;
                String kind = switch (h.partTag()) {
                    case PackHeadGeometryCatalog.TAG_DOOR -> "carriage25g_door";
                    case PackHeadGeometryCatalog.TAG_COUPLER_HEAD -> "carriage25g_coupler";
                    case PackHeadGeometryCatalog.TAG_COUPLER_FLOOR -> "carriage25g_floor";
                    case PackHeadGeometryCatalog.TAG_COUPLER_ADAPTER -> "carriage25g_adapter";
                    default -> "carriage25g_wall";
                };
                Vec point = base.add(h.point());
                var payload = new StaticHitPayload(cursor, NeoForgeLevelBlockSpace.toDirection(h.nearestFace()),
                        NeoForgeRayPickBridge.toVec3(point), kind);
                return new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, kind, Math.sqrt(h.distanceSq()), point, false, payload);
            }
            AABB floor = new AABB(cursor);
            var floorHit = floor.clip(eye, end).orElse(null);
            if (floorHit != null) {
                bestDist = eye.distanceTo(floorHit);
                end = floorHit;
                var payload = new StaticHitPayload(cursor, nearestFace(floor, floorHit), floorHit, "endface_floor");
                best = new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, "endface_floor", bestDist,
                        NeoForgeRayPickBridge.toVec(floorHit), false, payload);
            }
            if (arm.hasCouplerSurface()) return best;
            AABB box = endFaceCouplerLocalBox(facing, adapter != null).move(x, y, z);
            var pt = box.clip(eye, end).orElse(null);
            if (pt == null) return best;
            var payload = new StaticHitPayload(cursor, nearestFace(box, pt), pt, "endface_coupler");
            return new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, "endface_coupler", eye.distanceTo(pt),
                    NeoForgeRayPickBridge.toVec(pt), false, payload);
        }

        // 2d. Exact CRH1A nose cover & telescoping Scharfenberg coupler picking (never a giant cab box).
        if (block instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock) {
            Direction facing = horizontalFacing(state);
            float progress = level.getBlockEntity(cursor) instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlockEntity be
                    ? be.animationProgress(partialTick)
                    : (state.hasProperty(Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock.OPEN)
                            && state.getValue(Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock.OPEN) ? 1.0f : 0.0f);
            PackHeadCollisionGeometry.Crh1aPickHit noseHit =
                    PackHeadCollisionGeometry.pickCrh1aHead(cursor, facing, progress, eye, end);
            if (noseHit.kind() != PackHeadCollisionGeometry.Crh1aHeadPickKind.NONE) {
                Vec3 hitPt = noseHit.point();
                double dist = hitPt.distanceTo(eye);
                if (dist < bestDist) {
                    bestDist = dist;
                    end = eye.add(dir.scale(bestDist));
                    Direction hitFace = Direction.getNearest(
                            noseHit.normal().x, noseHit.normal().y, noseHit.normal().z);
                    BlockPos pos = cursor.immutable();
                    StaticHitPayload payload = new StaticHitPayload(pos, hitFace, hitPt, "crh1_nose", null,
                            noseHit.kind() == PackHeadCollisionGeometry.Crh1aHeadPickKind.COUPLER_HEAD
                                    ? PickSubPart.COUPLER_HEAD : PickSubPart.COUPLER_COVER, null, -1);
                    best = new Hit(
                            Category.CARBODY_OPENING,
                            STATIC_WORLD_UUID,
                            "crh1_nose@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                            dist,
                            new Vec(hitPt.x, hitPt.y, hitPt.z),
                            false,
                            payload);
                }
            }
            return best;
        }

        // 2e. Exact SS7D Janney coupler & number-plate picking (never a giant cab box).
        if (block instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock) {
            Direction facing = horizontalFacing(state);
            boolean sidePlates = level.getBlockEntity(cursor) instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlockEntity be
                    && be.hasSidePlates();
            float progress = NeoForgeWorldRenderBridge.ss7dKnuckleProgress(new Cell(x, y, z),
                    state.getValue(Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock.OPEN), partialTick);
            Vec base = new Vec(x, y, z);
            var ssHit = PackHeadGeometryCatalog.pickSs7dHead(NeoForgeLevelBlockSpace.toFace(facing),
                    sidePlates, progress, surfaceRay.origin().subtract(base), NeoForgeRayPickBridge.toVec(end).subtract(base));
            if (ssHit.isPresent()) {
                PackHeadGeometryCatalog.RayHit h = ssHit.get();
                Vec3 hitPt = new Vec3(x + h.point().x(), y + h.point().y(), z + h.point().z());
                double dist = hitPt.distanceTo(eye);
                if (dist < bestDist) {
                    bestDist = dist;
                    end = eye.add(dir.scale(bestDist));
                    Direction hitFace = Direction.getNearest(h.normal().x(), h.normal().y(), h.normal().z());
                    BlockPos pos = cursor.immutable();
                    String partKind = PackHeadGeometryCatalog.TAG_COUPLER_HEAD.equals(h.partTag())
                            ? "ss7d_coupler"
                            : "ss7d_plate";
                    StaticHitPayload payload = new StaticHitPayload(pos, hitFace, hitPt, partKind);
                    best = new Hit(
                            Category.CARBODY_OPENING,
                            STATIC_WORLD_UUID,
                            partKind + "@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                            dist,
                            new Vec(hitPt.x, hitPt.y, hitPt.z),
                            false,
                            payload);
                }
            }
            return best;
        }

        // 3. Pure range-based door & OBJ end-face picking (L15945: ZERO VoxelShape collision dependency;
        //    shared EmuDoorKinematics / PackShapeCatalog ranges cover protruding open CRH1/CRH2 leaves).
        if (isRangePickedDoor(block)) {
            DoorPickRange range = resolveDoorPickRange(level, cursor, state, false);
            if (range != null && !range.boxes().isEmpty()) {
                BlockPos origin = range.origin();
                for (willow.train.hexie.base.spatial.model.AABB box : range.boxes()) {
                    if (box == null) continue;
                    AABB worldBox = new AABB(
                            origin.getX() + box.minX(), origin.getY() + box.minY(), origin.getZ() + box.minZ(),
                            origin.getX() + box.maxX(), origin.getY() + box.maxY(), origin.getZ() + box.maxZ());
                    Optional<Vec3> clip = worldBox.clip(eye, end);
                    if (clip.isEmpty()) continue;
                    Vec3 hitPt = clip.get();
                    double dist = hitPt.distanceTo(eye);
                    if (dist < bestDist) {
                        bestDist = dist;
                        end = eye.add(dir.scale(bestDist));
                        BlockPos resolvedPos = resolveDoorHitPos(range.rootState(), origin, hitPt);
                        Direction hitFace = nearestFace(worldBox, hitPt);
                        StaticHitPayload payload = new StaticHitPayload(
                                resolvedPos, hitFace, hitPt, "door");
                        best = new Hit(
                                Category.CARBODY_OPENING,
                                STATIC_WORLD_UUID,
                                "door@" + resolvedPos.getX() + "," + resolvedPos.getY() + "," + resolvedPos.getZ(),
                                dist,
                                new Vec(hitPt.x, hitPt.y, hitPt.z),
                                false,
                                payload);
                    }
                }
            }
            return best;
        }

        if (block instanceof PassengerDisplayPanel panel && panel.isDisplayRoot(state)
                && PanelDisplayMount.get(state) != PanelDisplayMount.NONE) {
            var surface = PanelAttachmentSurface.pick(level, cursor, state, eye, end);
            if (surface != null && surface.control() != PanelAttachmentSurface.Control.PANEL) {
                var hit = surface.hit();
                var point = hit.getLocation();
                var payload = new StaticHitPayload(hit.getBlockPos(), hit.getDirection(), point, "display_panel");
                return new Hit(Category.CARBODY_OPENING, STATIC_WORLD_UUID, "display_panel", eye.distanceTo(point),
                        NeoForgeRayPickBridge.toVec(point), false, payload);
            }
        }
        return best;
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
                    || isRangePickedDoor(block)
                    || HeadNumberMenu.isCrh2aHeadBlock(block.defaultBlockState())
                    || PassengerDisplayPanel.supports(block)) {
                return true;
            }
            return NeoForgeRayPickBridge.resolveConsoleKind(block.defaultBlockState()) != null;
        });
    }

    private record DoorPickRange(BlockPos origin, BlockState rootState, List<willow.train.hexie.base.spatial.model.AABB> boxes) {}

    private static boolean isRangePickedDoor(Block block) {
        if (block instanceof CustomRenderedDoorBlock
                || block instanceof Crh1AndCrh2DoorBlocks.Crh1DoorMemberBlock
                || block instanceof OBJRenderableEndFaceBlock
                || block instanceof Train25EndFaceBlock
                || block instanceof ElectricFenceDoor
                || block instanceof ModelWorkbenchBlock
                || block instanceof ModelWorkbenchColliderBlock) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) {
            return false;
        }
        if (block instanceof DoorBlock) {
            return true;
        }
        String path = id.getPath();
        return "isolation_door_25bg".equals(path) || "hxd3d_cab_door".equals(path) || "df11g_equip_room_door".equals(path);
    }

    private static DoorPickRange resolveDoorPickRange(ClientLevel level, BlockPos pos, BlockState state, boolean allowUpper) {
        Block block = state.getBlock();
        if (block instanceof Crh1AndCrh2DoorBlocks.Crh1DoorMemberBlock) {
            BlockPos ownerPos = PartMemberBlock.owner(pos, state);
            if (!NeoForgeRayPickBridge.isChunkLoaded(level, ownerPos)) return null;
            BlockState ownerState = level.getBlockState(ownerPos);
            if (!(ownerState.getBlock() instanceof Crh1AndCrh2DoorBlocks.Crh1DoorBlock)) return null;
            return resolveDoorPickRange(level, ownerPos, ownerState, true);
        }
        if (block instanceof Crh1AndCrh2DoorBlocks.Crh1DoorBlock crh1) {
            if (state.hasProperty(DoorBlock.HALF) && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
                if (!allowUpper) return null;
                BlockPos lower = pos.below();
                if (!NeoForgeRayPickBridge.isChunkLoaded(level, lower)) return null;
                BlockState lowerState = level.getBlockState(lower);
                if (!(lowerState.getBlock() instanceof Crh1AndCrh2DoorBlocks.Crh1DoorBlock)) return null;
                pos = lower;
                state = lowerState;
            }
            BlockPos root = pos.immutable();
            Face facing = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
            boolean mirrored = state.hasProperty(DoorBlock.HINGE)
                    && state.getValue(DoorBlock.HINGE) == net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT;
            boolean open = crh1.fullyOpen(state, level, root);
            return new DoorPickRange(root, state, EmuDoorKinematics.crh1InteractionBoxes(facing, mirrored, open));
        }
        if (block instanceof Crh1AndCrh2DoorBlocks.Crh2DoorBlock crh2) {
            if (state.hasProperty(DoorBlock.HALF) && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
                if (!allowUpper) return null;
                BlockPos lower = pos.below();
                if (!NeoForgeRayPickBridge.isChunkLoaded(level, lower)) return null;
                BlockState lowerState = level.getBlockState(lower);
                if (!(lowerState.getBlock() instanceof Crh1AndCrh2DoorBlocks.Crh2DoorBlock)) return null;
                pos = lower;
                state = lowerState;
            }
            BlockPos root = pos.immutable();
            Face facing = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
            boolean mirrored = state.hasProperty(DoorBlock.HINGE)
                    && state.getValue(DoorBlock.HINGE) == net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT;
            boolean open;
            boolean reverse = false;
            if (level.getBlockEntity(root) instanceof CustomRenderedDoorEntity doorBe) {
                open = doorBe.interactionProgress() >= 1.0f;
                reverse = doorBe.hasReverseSlide() && crh2.doorType() == Crh1AndCrh2DoorBlocks.Crh2DoorBlock.Type.PASSENGER;
            } else {
                open = state.hasProperty(DoorBlock.OPEN) && state.getValue(DoorBlock.OPEN);
            }
            return new DoorPickRange(root, state,
                    EmuDoorKinematics.crh2InteractionBoxes(crh2.doorType().coreType(), facing, mirrored, open, reverse));
        }

        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        String path = id != null ? id.getPath() : "";
        Face facing = NeoForgeLevelBlockSpace.toFace(horizontalFacing(state));
        boolean open = state.hasProperty(DoorBlock.OPEN) && state.getValue(DoorBlock.OPEN);
        boolean mirrored = state.hasProperty(DoorBlock.HINGE)
                && state.getValue(DoorBlock.HINGE) == net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT;
        boolean upper = state.hasProperty(DoorBlock.HALF) && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER;

        if ("ss7d_door".equals(path)) {
            return new DoorPickRange(pos.immutable(), state, PackShapeCatalog.ss7dDoorShape(mirrored, open, upper, facing));
        }
        if ("hxd3d_cab_door".equals(path) || "df11g_equip_room_door".equals(path)) {
            return new DoorPickRange(pos.immutable(), state, PackShapeCatalog.builtin(
                    open ? BuiltinShape.HXD3D_CAB_DOOR_OPEN_OUTLINE : BuiltinShape.HXD3D_CAB_DOOR_CLOSED, facing));
        }
        if ("isolation_door_25bg".equals(path)) {
            return new DoorPickRange(pos.immutable(), state, PackShapeCatalog.builtin(
                    open ? BuiltinShape.ISOLATION_DOOR_25BG_OPEN : BuiltinShape.ISOLATION_DOOR_25BG, facing));
        }
        if ("carriage25g_folding_door".equals(path)) {
            if (!open) {
                return new DoorPickRange(pos.immutable(), state,
                        PackShapeCatalog.builtin(BuiltinShape.CARRIAGE25G_FOLDING_DOOR_PLATE, facing));
            }
            willow.train.hexie.base.spatial.model.AABB jamb = mirrored
                    ? new willow.train.hexie.base.spatial.model.AABB(13.5 / 16.0, 0.0, -1.0 / 16.0, 1.0, 1.0, 2.0 / 16.0)
                    : new willow.train.hexie.base.spatial.model.AABB(0.0, 0.0, -1.0 / 16.0, 2.5 / 16.0, 1.0, 2.0 / 16.0);
            return new DoorPickRange(pos.immutable(), state,
                    List.of(willow.train.hexie.base.math.BlockRotation.rotate(jamb, facing)));
        }
        if (block instanceof CustomRenderedDoorBlock custom && custom.isSlideDoor() && open) {
            return new DoorPickRange(pos.immutable(), state, PackShapeCatalog.builtin(
                    mirrored ? BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_RIGHT : BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_LEFT, facing));
        }
        if (block instanceof Train25EndFaceBlock endFace25) {
            BuiltinShape shape = endFace25.isSliding25kt()
                    ? (open ? BuiltinShape.ENDFACE_25KT_OPEN : BuiltinShape.ENDFACE_25KT_CLOSED)
                    : (open ? BuiltinShape.ENDFACE_25BG_OPEN : BuiltinShape.ENDFACE_25BG_CLOSED);
            return new DoorPickRange(pos.immutable(), state, PackShapeCatalog.builtin(shape, facing));
        }
        if (block instanceof ElectricFenceDoor) {
            VoxelShape vs = FacilityCollision.ForElectricFenceDoor.getShape(state, level, pos, CollisionContext.empty());
            List<willow.train.hexie.base.spatial.model.AABB> boxes = voxelShapeToCoreBoxes(vs);
            return boxes.isEmpty() ? null : new DoorPickRange(pos.immutable(), state, boxes);
        }
        if (block instanceof ModelWorkbenchBlock) {
            if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity wbBe)
                    || !wbBe.config().hasDoorRoots()) {
                return null;
            }
            float progress = wbBe.currentDoorProgress();
            List<willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox> dibs =
                    wbBe.config().doorInteractBoxes(progress);
            if (!dibs.isEmpty()) {
                List<willow.train.hexie.base.spatial.model.AABB> boxes = new ArrayList<>(dibs.size());
                for (var cb : dibs) {
                    boxes.add(cb.toLocalAabb());
                }
                return new DoorPickRange(pos.immutable(), state, boxes);
            }
            List<willow.train.hexie.base.spatial.model.AABB> boxes = voxelShapeToCoreBoxes(
                    state.getShape(level, pos, CollisionContext.empty()));
            return boxes.isEmpty() ? null : new DoorPickRange(pos.immutable(), state, boxes);
        }
        if (block instanceof ModelWorkbenchColliderBlock) {
            if (level.getBlockEntity(pos) instanceof willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlockEntity proxy) {
                BlockPos anchor = proxy.anchorPos();
                if (anchor != null && NeoForgeRayPickBridge.isChunkLoaded(level, anchor)
                        && level.getBlockEntity(anchor) instanceof ModelWorkbenchBlockEntity wbBe) {
                    if (!wbBe.config().hasDoorRoots()
                            || !wbBe.config().doorInteractBoxes(wbBe.currentDoorProgress()).isEmpty()) {
                        return null;
                    }
                } else if (!proxy.hasDoorBoxes()) {
                    return null;
                }
            }
            List<willow.train.hexie.base.spatial.model.AABB> boxes = voxelShapeToCoreBoxes(
                    state.getShape(level, pos, CollisionContext.empty()));
            return boxes.isEmpty() ? null : new DoorPickRange(pos.immutable(), state, boxes);
        }
        if (block instanceof OBJRenderableEndFaceBlock) {
            willow.train.hexie.base.spatial.model.AABB leaf = open
                    ? new willow.train.hexie.base.spatial.model.AABB(0.0, 0.0, 0.0, 0.25, 2.0, 1.0)
                    : new willow.train.hexie.base.spatial.model.AABB(0.0, 0.0, 0.0, 1.0, 2.0, 0.25);
            return new DoorPickRange(pos.immutable(), state,
                    List.of(willow.train.hexie.base.math.BlockRotation.rotate(leaf, facing)));
        }
        // Standard hinged DoorBlock exact MC leaf orientation (shared with CarriageCollisionShapeCatalog)
        return new DoorPickRange(pos.immutable(), state,
                CarriageCollisionShapeCatalog.vanillaDoorBoxes(facing, open, mirrored));
    }

    private static List<willow.train.hexie.base.spatial.model.AABB> voxelShapeToCoreBoxes(VoxelShape shape) {
        if (shape == null || shape.isEmpty()) return List.of();
        List<AABB> aabbs = shape.toAabbs();
        List<willow.train.hexie.base.spatial.model.AABB> out = new ArrayList<>(aabbs.size());
        for (int i = 0, n = aabbs.size(); i < n; i++) {
            AABB b = aabbs.get(i);
            out.add(new willow.train.hexie.base.spatial.model.AABB(
                    b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
        }
        return out;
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
