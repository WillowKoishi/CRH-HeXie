package willow.train.hexie.mc.neoforge1211.host;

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
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorEntity;
import willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartMemberBlock;
import willow.train.hexie.mc.neoforge1211.carbody.Train25EndFaceBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlock;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh1aAndSs7dHeadBlocks;
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackEndFaceBlocks;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlock;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlockEntity;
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
            CabConsoleGeometry.ControlHit consoleHit
    ) {
        public StaticHitPayload(BlockPos targetPos, Direction face, Vec3 hitLocation, String kind) {
            this(targetPos, face, hitLocation, kind, null);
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
     * if an unrelated solid block is strictly closer in front); for non-door targets, preserves strict distance comparison.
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
        if ("coupler".equals(hit.kind())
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
        if (dx == 0 && dz == 0) return true;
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
            if (!outline.isEmpty() && outline.bounds().inflate(1e-6).contains(local)) {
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
        float partialTick = mc.getTimer().getGameTimeDeltaPartialTick(true);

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
        Vec3 end = eye.add(dir.scale(maxDistance));

        // Inflate sweep to 8.5m horizontally so CRH2A's 8-block nose root is always discovered.
        AABB sweep = new AABB(eye, end).inflate(8.5, 4.5, 8.5);
        int minX = (int) Math.floor(sweep.minX), maxX = (int) Math.floor(sweep.maxX);
        int minY = Math.max(level.getMinBuildHeight(), (int) Math.floor(sweep.minY));
        int maxY = Math.min(level.getMaxBuildHeight() - 1, (int) Math.floor(sweep.maxY));
        int minZ = (int) Math.floor(sweep.minZ), maxZ = (int) Math.floor(sweep.maxZ);
        if (plotBounds != null && plotBounds.length >= 2) {
            minX = Math.max(minX, plotBounds[0].getX());
            maxX = Math.min(maxX, plotBounds[1].getX());
            minY = Math.max(minY, plotBounds[0].getY());
            maxY = Math.min(maxY, plotBounds[1].getY());
            minZ = Math.max(minZ, plotBounds[0].getZ());
            maxZ = Math.min(maxZ, plotBounds[1].getZ());
        }
        if (minX > maxX || minY > maxY || minZ > maxZ) return null;

        int minCx = minX >> 4, maxCx = maxX >> 4;
        int minCz = minZ >> 4, maxCz = maxZ >> 4;
        int minSy = level.getSectionIndex(minY);
        int maxSy = level.getSectionIndex(maxY);

        Hit best = null;
        double bestDist = maxDistance;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        // Chunk-section palette pre-filtering (matching H:\hexie WorldInteractionTargets):
        // skips 99.9% of vanilla/empty chunk sections in O(1) instead of scanning 6,776 blocks!
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                var sections = chunk.getSections();
                int x0 = Math.max(minX, cx << 4), x1 = Math.min(maxX, (cx << 4) + 15);
                int z0 = Math.max(minZ, cz << 4), z1 = Math.min(maxZ, (cz << 4) + 15);
                for (int sy = minSy; sy <= maxSy; sy++) {
                    if (sy < 0 || sy >= sections.length) continue;
                    var sec = sections[sy];
                    if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(StaticWorldGeometricPickTarget::isGeometricPickCandidate)) {
                        continue;
                    }
                    int secMinY = level.getSectionYFromSectionIndex(sy) << 4;
                    int y0 = Math.max(minY, secMinY), y1 = Math.min(maxY, secMinY + 15);
                    for (int y = y0; y <= y1; y++) {
                        int ly = y & 15;
                        for (int z = z0; z <= z1; z++) {
                            int lz = z & 15;
                            for (int x = x0; x <= x1; x++) {
                                BlockState state = sec.getBlockState(x & 15, ly, lz);
                                if (state.isAir() || !isGeometricPickCandidate(state)) continue;
                                cursor.set(x, y, z);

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
                                                consolePos, hitFace, hitPt, "driving_console", controlHit);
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
                        continue;
                    }

                    Block block = state.getBlock();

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
                                    StaticHitPayload payload = new StaticHitPayload(pos, hitFace, hitPt, "coupler");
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
                            continue;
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
                        continue;
                    }

                    // 2b. Exact 25G DC600V end-face picking (protruding coupler, mounted adapter, swinging door & wall).
                    if (block instanceof PackEndFaceBlocks.Carriage25GEndFaceBlock) {
                        Direction facing = horizontalFacing(state);
                        UniversalCouplerBlockEntity be = level.getBlockEntity(cursor) instanceof UniversalCouplerBlockEntity u
                                ? u : null;
                        float doorProgress = be != null
                                ? be.coverProgress(partialTick)
                                : (state.hasProperty(PackEndFaceBlocks.Carriage25GEndFaceBlock.OPEN)
                                        && state.getValue(PackEndFaceBlocks.Carriage25GEndFaceBlock.OPEN) ? 1.0f : 0.0f);
                        boolean hasAdapter = be != null && be.adapter() != null;
                        Optional<PackHeadGeometryCatalog.RayHit> hitOpt = PackHeadCollisionGeometry.pickCarriage25gEndFace(
                                cursor, facing, doorProgress, hasAdapter, eye, end);
                        if (hitOpt.isPresent()) {
                            PackHeadGeometryCatalog.RayHit h = hitOpt.get();
                            Vec3 hitPt = new Vec3(x + h.point().x(), y + h.point().y(), z + h.point().z());
                            double dist = hitPt.distanceTo(eye);
                            if (dist < bestDist) {
                                bestDist = dist;
                                end = eye.add(dir.scale(bestDist));
                                Direction hitFace = Direction.getNearest(h.normal().x(), h.normal().y(), h.normal().z());
                                BlockPos pos = cursor.immutable();
                                String partKind = PackHeadGeometryCatalog.TAG_DOOR.equals(h.partTag())
                                        ? "carriage25g_door"
                                        : (PackHeadGeometryCatalog.TAG_COUPLER_HEAD.equals(h.partTag())
                                                ? "carriage25g_coupler"
                                                : "carriage25g_wall");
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
                        continue;
                    }

                    // 2c. Compact protruding coupler/adapter picking for CRH1A/CRH2A end-faces (never a giant end-wall box).
                    if (block instanceof PackEndFaceBlocks.EndFaceCouplerBlockBase) {
                        Direction facing = horizontalFacing(state);
                        boolean hasAdapter = level.getBlockEntity(cursor) instanceof UniversalCouplerBlockEntity u
                                && u.adapter() != null;
                        AABB couplerWorld = endFaceCouplerLocalBox(facing, hasAdapter).move(x, y, z);
                        Optional<Vec3> clip = couplerWorld.clip(eye, end);
                        if (clip.isPresent()) {
                            Vec3 hitPt = clip.get();
                            double dist = hitPt.distanceTo(eye);
                            if (dist < bestDist) {
                                bestDist = dist;
                                end = eye.add(dir.scale(bestDist));
                                BlockPos pos = cursor.immutable();
                                StaticHitPayload payload = new StaticHitPayload(
                                        pos, nearestFace(couplerWorld, hitPt), hitPt, "endface_coupler");
                                best = new Hit(
                                        Category.CARBODY_OPENING,
                                        STATIC_WORLD_UUID,
                                        "endface_coupler@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                                        dist,
                                        new Vec(hitPt.x, hitPt.y, hitPt.z),
                                        false,
                                        payload);
                            }
                        }
                        continue;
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
                                StaticHitPayload payload = new StaticHitPayload(pos, hitFace, hitPt, "crh1_nose");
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
                        continue;
                    }

                    // 2e. Exact SS7D Janney coupler & number-plate picking (never a giant cab box).
                    if (block instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock) {
                        Direction facing = horizontalFacing(state);
                        boolean sidePlates = level.getBlockEntity(cursor) instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlockEntity be
                                && be.hasSidePlates();
                        Optional<PackHeadGeometryCatalog.RayHit> ssHit =
                                PackHeadCollisionGeometry.pickSs7dHead(cursor, facing, sidePlates, eye, end);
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
                        continue;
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
                        continue;
                    }

                    // 4. Mounted passenger display apertures (root panel only).
                    TargetSpec spec = oversizedBoundsFor(state);
                    if (spec == null) continue;

                    AABB worldBox = spec.localBounds().move(x, y, z);
                    Optional<Vec3> clip = worldBox.clip(eye, end);
                    if (clip.isEmpty()) continue;
                    Vec3 hitPt = clip.get();
                    double dist = hitPt.distanceTo(eye);
                    if (dist < bestDist) {
                        bestDist = dist;
                        end = eye.add(dir.scale(bestDist));
                        Direction hitFace = nearestFace(worldBox, hitPt);
                        BlockPos pos = cursor.immutable();
                        StaticHitPayload payload = new StaticHitPayload(pos, hitFace, hitPt, spec.kind());
                        best = new Hit(
                                Category.CARBODY_OPENING,
                                STATIC_WORLD_UUID,
                                spec.kind() + "@" + pos.getX() + "," + pos.getY() + "," + pos.getZ(),
                                dist,
                                new Vec(hitPt.x, hitPt.y, hitPt.z),
                                false,
                                payload);
                    }
                }
            }
        }
        }
        }
        }
        return best;
    }

    private static final java.util.Map<Block, Boolean> GEOMETRIC_CANDIDATE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean isGeometricPickCandidate(BlockState state) {
        if (state == null || state.isAir()) return false;
        return GEOMETRIC_CANDIDATE_CACHE.computeIfAbsent(state.getBlock(), block -> {
            if (block instanceof UniversalCouplerBlock
                    || block instanceof PackEndFaceBlocks.EndFaceCouplerBlockBase
                    || block instanceof Crh1aAndSs7dHeadBlocks.Crh1aHeadBlock
                    || block instanceof Crh1aAndSs7dHeadBlocks.Ss7dHeadBlock
                    || isRangePickedDoor(block)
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
            case "carriage25g_coupler" -> {
                boolean hasAdapter = level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity u
                        && u.adapter() != null;
                AABB local = toMcAabb(PackHeadGeometryCatalog.CARRIAGE25G_COUPLER_BOX_NORTH);
                if (hasAdapter) {
                    local = local.minmax(toMcAabb(PackHeadGeometryCatalog.CARRIAGE25G_ADAPTER_BOX_NORTH));
                }
                yield rotateBox(local, facing);
            }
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
