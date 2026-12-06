package willow.train.hexie.render.rendererbridge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlockEntity;
import com.simibubi.create.content.trains.bogey.BogeySizes;
import com.simibubi.create.content.trains.bogey.BogeyStyle;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntityRenderer;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.createmod.catnip.animation.LerpedFloat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.SnapshotCarriageView;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView;
import willow.train.hexie.render.bogey.BogeyMirror;
import willow.train.hexie.render.bogey.BogeyRenderData;
import willow.train.hexie.render.bogey.BogeySuspensionPose;
import willow.train.hexie.render.bogey.CreateBogeySuspensionPose;
import willow.train.hexie.render.bogey.SimpleBogeyRenderer;
import willow.train.hexie.render.carriage.SnapshotBogeyRenderInputs;
import willow.train.hexie.render.carriage.SnapshotBogeyTransforms;

/**
 * Unified HeXieRenderer group manager for ALL HeXie bogeys (world bogeys, head bogeys, assembled Create
 * train bogeys, and assembled Snapshot/Simurail train bogeys):
 * <ul>
 *   <li>Compiles each bogey {@link PartialModel} (normal &amp; mirrored) ONCE into globally shared
 *       {@link CompiledMesh} instances. Rigid parts share GPU geometry; stretching rods use instance-local
 *       vertex deformation while retaining the same shared rest mesh.</li>
 *   <li>Static world bogeys bake into ONE {@link StructureRevision} per bogey block (zero per-frame pose math).</li>
 *   <li>Assembled moving bogeys reuse {@link SimpleBogeyRenderer#collectParts} to emit lightweight per-part
 *       {@link GroupPose}s every frame with ZERO {@link StructureRevision} rebuilds and ZERO Flywheel/CPU
 *       duplicate drawing.</li>
 * </ul>
 */
final class BogeyGroups {
    private static final long WORLD_BOGEY_PREFIX      = 0x48584700_00000000L; // "HXG\0"
    private static final long CONTRAPTION_BOGEY_PREFIX = 0x48584B00_00000000L; // "HXK\0"
    private static final double BOGEY_MODEL_Y_OFFSET  = -1.5 - 1.0 / 128.0;

    private static final AtomicLong NEXT_WORLD_BOGEY_ID = new AtomicLong(WORLD_BOGEY_PREFIX + 1L);
    private static final AtomicLong NEXT_CONTRAPTION_BOGEY_ID = new AtomicLong(CONTRAPTION_BOGEY_PREFIX + 1L);

    private record PartKey(String modelId, boolean reversed) {
        String geomId() {
            return reversed ? ("hexie:bogey_part:" + modelId + ":rev") : ("hexie:bogey_part:" + modelId);
        }
    }

    private record CollectedPart(String geomId, CompiledMesh mesh, Pose pose, BogeyPartTransform.Linear deformation) {}

    private static final Map<PartKey, CompiledMesh> PART_MESH_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, CompiledMesh> GEOM_MESH_CACHE = new ConcurrentHashMap<>();

    private static final Field BOGEY_STYLE_RENDERERS_FIELD;
    private static final Field CARRIAGE_BOGEY_WHEEL_ANGLE_FIELD;
    static {
        Field fRenderers = null;
        try {
            fRenderers = BogeyStyle.class.getDeclaredField("sizeRenderers");
            fRenderers.setAccessible(true);
        } catch (Throwable ignored) {}
        BOGEY_STYLE_RENDERERS_FIELD = fRenderers;

        Field fWheel = null;
        try {
            fWheel = CarriageBogey.class.getDeclaredField("wheelAngle");
            fWheel.setAccessible(true);
        } catch (Throwable ignored) {}
        CARRIAGE_BOGEY_WHEEL_ANGLE_FIELD = fWheel;
    }

    private static final class WorldBogeyEntry {
        final BlockPos pos;
        AbstractBogeyBlockEntity cachedEntity;
        BlockState lastState;
        BogeyStyle lastStyle;
        int lastDataHash = Integer.MIN_VALUE;
        float lastAngle = Float.NaN;
        long groupId;
        long registeredClearGen = Long.MIN_VALUE;
        GroupPose cachedPose;
        StructureRevision revision;
        List<String> geomIds = List.of();

        WorldBogeyEntry(BlockPos pos) {
            this.pos = pos;
        }
    }

    private static final class WorldHeadBogeyEntry {
        final BlockPos headPos;
        CRH2HeadEntityView cachedHead;
        BlockState lastState;
        BogeyStyle lastStyle;
        int lastDataHash = Integer.MIN_VALUE;
        long groupId;
        long registeredClearGen = Long.MIN_VALUE;
        GroupPose cachedPose;
        StructureRevision revision;
        List<String> geomIds = List.of();

        String bolsterGeomId;
        CompiledMesh bolsterMesh;

        WorldHeadBogeyEntry(BlockPos headPos) {
            this.headPos = headPos;
        }
    }

    private static final class LiveBogeyParts {
        final List<Long> groupIds = new ArrayList<>(8);
        final List<String> geomIds = new ArrayList<>(8);
        final List<StructureRevision> revisions = new ArrayList<>(8);
        long registeredClearGen = Long.MIN_VALUE;
        boolean emittedOnce;
        GroupPose[] cachedPoses;
        List<ProceduralDeform> cachedDeforms = List.of();
        final List<BogeyPartDeformation> deformationCaches = new ArrayList<>();

        // Cached snapshot bogey inputs so stationary carriages skip resolve + evaluateParts + PoseStack completely!
        BogeyRenderData cachedBogey;
        SimpleBogeyRenderer cachedSbr;
        int lastClientStructVer = Integer.MIN_VALUE;
        BlockPos lastBogeyPos;
        float lastFx = Float.NaN, lastFy, lastFz, lastQx, lastQy, lastQz, lastQw;
        double lastWheelAngle = Double.NaN, lastSpeed = Double.NaN;
        long lastParentGroupId = Long.MIN_VALUE;
        Pose lastWorldPose;
    }

    private static final Map<BlockPos, WorldBogeyEntry> TRACKED_WORLD = new ConcurrentHashMap<>();
    private static final Map<BlockPos, WorldHeadBogeyEntry> TRACKED_HEADS = new ConcurrentHashMap<>();
    private static final IdentityHashMap<BlockEntity, Boolean> FAST_SKIP_BOGEYS = new IdentityHashMap<>(256);
    private static long fastSkipClearGen = Long.MIN_VALUE;
    private static ClientLevel fastSkipLevel;
    private static final Map<CarriageBogey, LiveBogeyParts> ACTIVE_CREATE_BOGEYS = new IdentityHashMap<>();
    private static final Map<CarriageContraptionEntity, List<LiveBogeyParts>> ACTIVE_SNAPSHOT_BOGEYS = new IdentityHashMap<>();

    private static ClientLevel lastWorldLevel;
    private static long lastWorldCheckTick = Long.MIN_VALUE;
    private static int worldValidatePhase;

    private BogeyGroups() {}

    static boolean isActive() {
        return ClientRenderState.demo != null;
    }

    @SuppressWarnings("unchecked")
    static SimpleBogeyRenderer resolveSimpleRenderer(BogeyStyle style, BogeySizes.BogeySize size) {
        if (style == null || size == null || BOGEY_STYLE_RENDERERS_FIELD == null) return null;
        try {
            var map = (Map<BogeySizes.BogeySize, BogeyStyle.SizeRenderer>) BOGEY_STYLE_RENDERERS_FIELD.get(style);
            if (map == null) return null;
            BogeyStyle.SizeRenderer sr = map.get(size);
            if (sr != null && sr.renderer() instanceof SimpleBogeyRenderer sbr) {
                return sbr;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static float readWheelAngle(CarriageBogey bogey, float partialTick) {
        if (bogey == null || CARRIAGE_BOGEY_WHEEL_ANGLE_FIELD == null) return 0f;
        try {
            LerpedFloat lf = (LerpedFloat) CARRIAGE_BOGEY_WHEEL_ANGLE_FIELD.get(bogey);
            return lf != null ? lf.getValue(partialTick) : 0f;
        } catch (Throwable ignored) {
            return 0f;
        }
    }

    private static CompiledMesh compileBogeyPart(PartialModel model, boolean reversed) {
        if (model == null) return CompiledMesh.EMPTY;
        String id = model.modelLocation() != null
                ? model.modelLocation().toString()
                : Integer.toHexString(System.identityHashCode(model));
        PartKey key = new PartKey(id, reversed);
        CompiledMesh cached = PART_MESH_CACHE.get(key);
        if (cached != null) return cached;
        BakedModel baked = reversed ? BogeyMirror.mirroredBakedModel(model) : model.get();
        if (baked == null) return CompiledMesh.EMPTY;
        CompiledMesh built = BakedModelMeshCompiler.compilePartialModel(baked, RenderType.cutoutMipped());
        if (!built.isEmpty()) {
            PART_MESH_CACHE.put(key, built);
            GEOM_MESH_CACHE.put(key.geomId(), built);
        }
        return built;
    }

    private static String geomIdFor(PartialModel model, boolean reversed) {
        String id = model.modelLocation() != null
                ? model.modelLocation().toString()
                : Integer.toHexString(System.identityHashCode(model));
        return reversed ? ("hexie:bogey_part:" + id + ":rev") : ("hexie:bogey_part:" + id);
    }

    private static List<CollectedPart> evaluateParts(SimpleBogeyRenderer renderer, CompoundTag data,
                                                     float wheelAngle, PoseStack basePose, boolean inContraption) {
        var out = new ArrayList<CollectedPart>(8);
        renderer.collectParts(data, wheelAngle, basePose, inContraption, (part, matrix) -> {
            if (part == null || part.model() == null) return;
            CompiledMesh mesh = compileBogeyPart(part.model(), part.reversed());
            if (mesh.isEmpty()) return;
            var transform = BogeyPartTransform.capture(matrix);
            out.add(new CollectedPart(geomIdFor(part.model(), part.reversed()), mesh, transform.pose(), transform.deformation()));
        });
        return out;
    }

    /** Called by {@link SimpleBogeyRenderer}'s Flywheel visual when updating a non-contraption world bogey. */
    static boolean handleWorldBogeyVisual(Vec3i renderOrigin, PoseStack poseStack) {
        if (!isActive() || renderOrigin == null || poseStack == null) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;
        Matrix4f m = poseStack.last().pose();
        BlockPos pos = BlockPos.containing(
                renderOrigin.getX() + m.m30(),
                renderOrigin.getY() + m.m31() - BOGEY_MODEL_Y_OFFSET,
                renderOrigin.getZ() + m.m32());
        BlockEntity be = mc.level.getBlockEntity(pos);
        if (!(be instanceof AbstractBogeyBlockEntity bogey) || be.isRemoved()) return false;
        return handleWorldBogeyRender(bogey);
    }

    /** Called by world bogey BlockEntityRenderer / Visual; returns true once HeXieRenderer owns &amp; draws it. */
    static boolean handleWorldBogeyRender(AbstractBogeyBlockEntity be) {
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        if (engine == null || be == null || be.isRemoved()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;
        long clearGen = engine.clearGeneration();
        if (fastSkipClearGen != clearGen || fastSkipLevel != mc.level) {
            FAST_SKIP_BOGEYS.clear();
            fastSkipClearGen = clearGen;
            fastSkipLevel = mc.level;
        }
        if (FAST_SKIP_BOGEYS.containsKey(be)) {
            return true;
        }
        Level level = be.getLevel();
        if (level != mc.level || mc.level.getBlockEntity(be.getBlockPos()) != be) return false;
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof AbstractBogeyBlock<?> block)) return false;
        if (resolveSimpleRenderer(be.getStyle(), block.getSize()) == null) return false;

        BlockPos pos = be.getBlockPos().immutable();
        WorldBogeyEntry entry = TRACKED_WORLD.computeIfAbsent(pos, WorldBogeyEntry::new);
        entry.cachedEntity = be;
        if (entry.groupId == 0L) return false;
        var snap = engine.snapshot();
        if (snap != null && snap.sections().containsKey(entry.groupId) && snap.world().containsKey(entry.groupId)) {
            FAST_SKIP_BOGEYS.put(be, Boolean.TRUE);
            return true;
        }
        return false;
    }

    /** Called by HeadBogeyRenderer for static world head bogeys; returns true once HeXieRenderer owns the wheel/frame parts. */
    static boolean handleHeadBogeyRender(CRH2HeadEntityView head) {
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        if (engine == null || head == null || head.isCarriageView()) return false;
        BlockEntity be = head.asBlockEntity();
        if (be == null || be.isRemoved()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;
        if (be.getLevel() != mc.level || mc.level.getBlockEntity(be.getBlockPos()) != be) return false;
        BogeyRenderData data = BogeyRenderData.head(head);
        if (data == null || resolveSimpleRenderer(data.style(), data.block().getSize()) == null) return false;

        BlockPos pos = be.getBlockPos().immutable();
        WorldHeadBogeyEntry entry = TRACKED_HEADS.computeIfAbsent(pos, WorldHeadBogeyEntry::new);
        entry.cachedHead = head;
        if (entry.groupId == 0L) return false;
        var snap = engine.snapshot();
        return snap != null && snap.sections().containsKey(entry.groupId) && snap.world().containsKey(entry.groupId);
    }

    /** Returns true once HeXieRenderer owns &amp; draws this Create train bogey (suppressing Flywheel/CPU duplicate draw). */
    static boolean isContraptionBogeyManaged(CarriageContraptionEntity entity, CarriageBogey bogey) {
        if (entity == null || bogey == null || ClientRenderState.demo == null) return false;
        LiveBogeyParts live = ACTIVE_CREATE_BOGEYS.get(bogey);
        if (live == null || !live.emittedOnce || live.groupIds.isEmpty()) return false;
        HexieRenderEngine engine = ClientRenderState.engine();
        return engine != null && engine.snapshot() != null && live.registeredClearGen == engine.clearGeneration();
    }

    /** Returns true once HeXieRenderer owns &amp; draws this Snapshot carriage bogey index. */
    static boolean isSnapshotBogeyManaged(CarriageContraptionEntity entity, int bogeyIndex) {
        if (entity == null || bogeyIndex < 0 || ClientRenderState.demo == null) return false;
        List<LiveBogeyParts> list = ACTIVE_SNAPSHOT_BOGEYS.get(entity);
        if (list == null || bogeyIndex >= list.size()) return false;
        LiveBogeyParts live = list.get(bogeyIndex);
        if (live == null || !live.emittedOnce || live.groupIds.isEmpty()) return false;
        HexieRenderEngine engine = ClientRenderState.engine();
        return engine != null && engine.snapshot() != null && live.registeredClearGen == engine.clearGeneration();
    }

    /** Collects poses for static world bogeys &amp; head bogeys. */
    static void collectWorldHostFrame(ClientLevel level, HexieRenderEngine engine, float partialTick, List<GroupPose> poses) {
        if (level == null || engine == null) return;
        if (TRACKED_WORLD.isEmpty() && TRACKED_HEADS.isEmpty()) return;

        String dim = level.dimension().location().toString();
        long tick = level.getGameTime();
        long clearGen = engine.clearGeneration();
        boolean validateWorld = (level != lastWorldLevel) || (tick != lastWorldCheckTick);
        if (validateWorld) {
            lastWorldLevel = level;
            lastWorldCheckTick = tick;
            worldValidatePhase = (worldValidatePhase + 1) & 15;
        }

        // 1. Static world AbstractBogeyBlockEntity instances (1/16 validation slice + zero getStyle/NBT-hash when settled!)
        int bIdx = 0;
        var it = TRACKED_WORLD.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            BlockPos pos = e.getKey();
            WorldBogeyEntry entry = e.getValue();
            AbstractBogeyBlockEntity be = entry.cachedEntity;
            boolean inSlice = validateWorld && ((bIdx & 15) == worldValidatePhase);
            bIdx++;
            if (inSlice || be == null || be.isRemoved()) {
                if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                    evictWorldEntry(engine, entry);
                    it.remove();
                    continue;
                }
                BlockEntity liveBe = level.getBlockEntity(pos);
                if (!(liveBe instanceof AbstractBogeyBlockEntity liveBogey) || liveBe.isRemoved()) {
                    evictWorldEntry(engine, entry);
                    it.remove();
                    continue;
                }
                be = liveBogey;
                entry.cachedEntity = liveBogey;
            }
            BlockState state = be.getBlockState();
            // Ultra-fast settled world-bogey path: skips be.getStyle() (NBTHelper.readResourceLocation) & CompoundTag.hashCode()!
            if (!inSlice && entry.groupId != 0L && entry.revision != null
                    && entry.registeredClearGen == clearGen
                    && entry.lastState == state
                    && entry.cachedPose != null
                    && Math.abs(entry.lastAngle - be.getVirtualAngle(partialTick)) <= 1e-4f) {
                poses.add(entry.cachedPose);
                continue;
            }
            if (!(state.getBlock() instanceof AbstractBogeyBlock<?> block)) {
                evictWorldEntry(engine, entry);
                it.remove();
                continue;
            }
            BogeyStyle style = be.getStyle();
            SimpleBogeyRenderer sbr = resolveSimpleRenderer(style, block.getSize());
            if (sbr == null) {
                evictWorldEntry(engine, entry);
                it.remove();
                continue;
            }
            CompoundTag data = be.getBogeyData();
            int dataHash = data != null ? data.hashCode() : 0;
            float angle = be.getVirtualAngle(partialTick);
            boolean changed = entry.groupId == 0L
                    || entry.lastState != state
                    || entry.lastStyle != style
                    || entry.lastDataHash != dataHash
                    || Math.abs(entry.lastAngle - angle) > 1e-4f;
            if (changed) {
                PoseStack ps = new PoseStack();
                ps.translate(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                if (state.getValue(AbstractBogeyBlock.AXIS) == Direction.Axis.X) {
                    ps.mulPose(Axis.YP.rotationDegrees(90f));
                }
                ps.translate(0.0, BOGEY_MODEL_Y_OFFSET, 0.0);
                List<CollectedPart> parts = evaluateParts(sbr, data != null ? data : new CompoundTag(), angle, ps, false);
                publishStaticBogeyGroup(engine, dim, pos, entry, parts);
                entry.lastState = state;
                entry.lastStyle = style;
                entry.lastDataHash = dataHash;
                entry.lastAngle = angle;
                entry.registeredClearGen = clearGen;
            }
            if (entry.groupId != 0L && entry.revision != null) {
                if (entry.registeredClearGen != clearGen) {
                    ensureWorldGroupRegistered(engine, entry.groupId, entry.geomIds, entry.revision);
                    entry.registeredClearGen = clearGen;
                }
                if (entry.cachedPose == null || entry.cachedPose.groupId() != entry.groupId) {
                    entry.cachedPose = new GroupPose(entry.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty());
                }
                poses.add(entry.cachedPose);
            }
        }

        // 2. Static world CRH2HeadEntityView head bogeys
        var hit = TRACKED_HEADS.entrySet().iterator();
        while (hit.hasNext()) {
            var e = hit.next();
            BlockPos pos = e.getKey();
            WorldHeadBogeyEntry entry = e.getValue();
            CRH2HeadEntityView head = entry.cachedHead;
            if (validateWorld || head == null || head.asBlockEntity().isRemoved()) {
                if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                    evictHeadEntry(engine, entry);
                    hit.remove();
                    continue;
                }
                BlockEntity liveBe = level.getBlockEntity(pos);
                if (!(liveBe instanceof CRH2HeadEntityView liveHead) || liveBe.isRemoved() || liveHead.isCarriageView()) {
                    evictHeadEntry(engine, entry);
                    hit.remove();
                    continue;
                }
                head = liveHead;
                entry.cachedHead = liveHead;
            }
            BogeyRenderData bogey = BogeyRenderData.head(head);
            if (bogey == null) {
                evictHeadEntry(engine, entry);
                hit.remove();
                continue;
            }
            SimpleBogeyRenderer sbr = resolveSimpleRenderer(bogey.style(), bogey.block().getSize());
            if (sbr == null) {
                evictHeadEntry(engine, entry);
                hit.remove();
                continue;
            }
            BlockState state = bogey.state();
            int dataHash = bogey.data() != null ? bogey.data().hashCode() : 0;
            boolean changed = entry.groupId == 0L
                    || entry.lastState != state
                    || entry.lastStyle != bogey.style()
                    || entry.lastDataHash != dataHash;
            if (changed) {
                BlockPos bp = bogey.position();
                PoseStack ps = new PoseStack();
                ps.translate(bp.getX() + 0.5, bp.getY() + 0.5, bp.getZ() + 0.5);
                if (state.getValue(BlockStateProperties.HORIZONTAL_AXIS) == Direction.Axis.X) {
                    ps.mulPose(Axis.YP.rotationDegrees(90f));
                }
                ps.translate(0.0, BOGEY_MODEL_Y_OFFSET, 0.0);
                List<CollectedPart> parts = evaluateParts(sbr, bogey.data(), 0f, ps, false);
                publishStaticHeadGroup(engine, dim, bp, entry, bogey, parts);
                entry.lastState = state;
                entry.lastStyle = bogey.style();
                entry.lastDataHash = dataHash;
            }
            if (entry.groupId != 0L && entry.revision != null) {
                if (entry.registeredClearGen != clearGen) {
                    if (!engine.hasGroup(entry.groupId)) {
                        if (entry.bolsterGeomId != null && entry.bolsterMesh != null) {
                            engine.registerCompiledModel(entry.bolsterGeomId, entry.bolsterMesh);
                        }
                        ensureWorldGroupRegistered(engine, entry.groupId, entry.geomIds, entry.revision);
                    }
                    entry.registeredClearGen = clearGen;
                }
                if (entry.cachedPose == null || entry.cachedPose.groupId() != entry.groupId) {
                    entry.cachedPose = new GroupPose(entry.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty());
                }
                poses.add(entry.cachedPose);
            }
        }
    }

    /** Collects poses for all assembled Create train &amp; Snapshot/Simurail train bogeys. */
    static void collectContraptionBogeys(ClientLevel level, HexieRenderEngine engine, float partialTick,
                                         List<GroupPose> poses,
                                         List<ProceduralDeform> deforms,
                                         Map<CarriageContraptionEntity, Long> carriageGroupIds) {
        if (level == null || engine == null) return;
        var seenCreate = Collections.newSetFromMap(new IdentityHashMap<CarriageBogey, Boolean>());
        var seenSnapshot = Collections.newSetFromMap(new IdentityHashMap<CarriageContraptionEntity, Boolean>());
        long clearGen = engine.clearGeneration();

        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof CarriageContraptionEntity cce) || !cce.isAlive()) continue;
            if (cce.getContraption() == null) continue;

            if (cce instanceof SnapshotCarriageView snapshot) {
                var client = cce.getContraption().getOrCreateClientContraptionLazy();
                if (client == null) continue;
                var animation = snapshot.bogeyAnimation();
                int frameCount = animation.frames().size();
                if (frameCount <= 0) continue;

                seenSnapshot.add(cce);
                List<LiveBogeyParts> liveList = ACTIVE_SNAPSHOT_BOGEYS.computeIfAbsent(cce, k -> new ArrayList<>(frameCount));
                while (liveList.size() < frameCount) liveList.add(new LiveBogeyParts());
                while (liveList.size() > frameCount) evictLiveParts(engine, liveList.removeLast());

                Long parentGroupObj = carriageGroupIds != null ? carriageGroupIds.get(cce) : null;
                long parentGroupId = parentGroupObj != null ? parentGroupObj : GroupPose.ROOT;
                Pose worldFallbackPose = parentGroupId == GroupPose.ROOT
                        ? CreateContraptionGroups.computeLivePose(cce, partialTick) : null;
                int clientStructVer = client.structureVersion();

                for (int i = 0; i < frameCount; i++) {
                    var frame = snapshot.presentationBogeyFrame(i, partialTick);
                    var rot = frame.rotation();
                    LiveBogeyParts live = liveList.get(i);
                    float fx = frame.x(), fy = frame.y(), fz = frame.z();
                    double wa = frame.wheelAngle(), spd = frame.speed();
                    BlockPos fPos = frame.position();

                    // Stationary fast-path: ZERO BogeyRenderData.resolve, ZERO evaluateParts, ZERO allocations!
                    if (live.cachedPoses != null && live.registeredClearGen == clearGen
                            && live.lastParentGroupId == parentGroupId
                            && Objects.equals(live.lastWorldPose, worldFallbackPose)
                            && live.lastClientStructVer == clientStructVer
                            && Objects.equals(live.lastBogeyPos, fPos)
                            && live.lastFx == fx && live.lastFy == fy && live.lastFz == fz
                            && live.lastQx == rot.x && live.lastQy == rot.y && live.lastQz == rot.z && live.lastQw == rot.w
                            && live.lastWheelAngle == wa && live.lastSpeed == spd) {
                        for (GroupPose gp : live.cachedPoses) poses.add(gp);
                        deforms.addAll(live.cachedDeforms);
                        continue;
                    }

                    BogeyRenderData bogey;
                    SimpleBogeyRenderer sbr;
                    if (live.cachedBogey != null && live.cachedSbr != null
                            && live.lastClientStructVer == clientStructVer
                            && Objects.equals(live.lastBogeyPos, fPos)) {
                        bogey = live.cachedBogey;
                        sbr = live.cachedSbr;
                    } else {
                        bogey = BogeyRenderData.resolve(client.getRenderLevel(), fPos);
                        sbr = bogey != null ? resolveSimpleRenderer(bogey.style(), bogey.block().getSize()) : null;
                        live.cachedBogey = bogey;
                        live.cachedSbr = sbr;
                        live.lastClientStructVer = clientStructVer;
                        live.lastBogeyPos = fPos;
                    }
                    if (sbr == null) {
                        evictLiveParts(engine, live);
                        continue;
                    }

                    PoseStack ps = new PoseStack();
                    SnapshotBogeyTransforms.transform(ps, frame);
                    ps.translate(0.0, BOGEY_MODEL_Y_OFFSET, 0.0);
                    List<CollectedPart> parts;
                    try (var suspension = SnapshotBogeyTransforms.suspensionPose(bogey, frame);
                         var sample = HexieBridges.Client.createTrainClient().createAddonBogeyRenderer().snapshotSample(
                                 wa, spd, partialTick)) {
                        parts = evaluateParts(sbr, SnapshotBogeyRenderInputs.data(bogey, frame),
                                (float) (wa % 360.0), ps, true);
                    }
                    syncAndEmitLiveParts(engine, clearGen, cce.getUUID(), live, parts, parentGroupId, worldFallbackPose, poses, deforms);
                    live.lastFx = fx; live.lastFy = fy; live.lastFz = fz;
                    live.lastQx = rot.x; live.lastQy = rot.y; live.lastQz = rot.z; live.lastQw = rot.w;
                    live.lastWheelAngle = wa;
                    live.lastSpeed = spd;
                    live.lastParentGroupId = parentGroupId;
                    live.lastWorldPose = worldFallbackPose;
                }
                continue;
            }

            // Ordinary Create CarriageContraptionEntity
            if (!cce.validForRender || cce.firstPositionUpdate) continue;
            Carriage carriage = cce.getCarriage();
            if (carriage == null) continue;

            Pose entityWorldRoot = computeEntityWorldPose(cce, partialTick);
            float viewYRot = cce.getViewYRot(partialTick);
            float viewXRot = cce.getViewXRot(partialTick);

            for (CarriageBogey bogey : carriage.bogeys) {
                if (bogey == null) continue;
                SimpleBogeyRenderer sbr = resolveSimpleRenderer(bogey.getStyle(), bogey.getSize());
                if (sbr == null) continue;

                seenCreate.add(bogey);
                LiveBogeyParts live = ACTIVE_CREATE_BOGEYS.computeIfAbsent(bogey, k -> new LiveBogeyParts());

                PoseStack ps = new PoseStack();
                CarriageContraptionEntityRenderer.translateBogey(ps, bogey, carriage.bogeySpacing,
                        viewYRot, viewXRot, partialTick);
                ps.translate(0.0, BOGEY_MODEL_Y_OFFSET, 0.0);
                float wheelAngle = readWheelAngle(bogey, partialTick);

                List<CollectedPart> parts;
                try (var scope = BogeySuspensionPose.push(CreateBogeySuspensionPose.relative(cce, bogey, partialTick))) {
                    parts = evaluateParts(sbr, bogey.bogeyData != null ? bogey.bogeyData : new CompoundTag(),
                            wheelAngle, ps, true);
                }
                syncAndEmitLiveParts(engine, clearGen, cce.getUUID(), live, parts, GroupPose.ROOT, entityWorldRoot, poses, deforms);
            }
        }

        // Evict stale Create bogeys
        if (!ACTIVE_CREATE_BOGEYS.isEmpty()) {
            var it = ACTIVE_CREATE_BOGEYS.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (!seenCreate.contains(e.getKey())) {
                    evictLiveParts(engine, e.getValue());
                    it.remove();
                }
            }
        }
        // Evict stale Snapshot carriage bogeys
        if (!ACTIVE_SNAPSHOT_BOGEYS.isEmpty()) {
            var it = ACTIVE_SNAPSHOT_BOGEYS.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (!seenSnapshot.contains(e.getKey())) {
                    for (var live : e.getValue()) evictLiveParts(engine, live);
                    it.remove();
                }
            }
        }
    }

    private static Pose computeEntityWorldPose(CarriageContraptionEntity entity, float partialTick) {
        Vec3 base = entity.getPosition(partialTick);
        var sable = HexieBridges.sable().render(entity.level(), entity.blockPosition(), partialTick);
        Vec3 o = sable.toWorld(base);
        Vec3 ux = sable.toWorld(base.add(1.0, 0.0, 0.0)).subtract(o);
        Vec3 uy = sable.toWorld(base.add(0.0, 1.0, 0.0)).subtract(o);
        Vec3 uz = sable.toWorld(base.add(0.0, 0.0, 1.0)).subtract(o);
        // Fast path: ordinary world (no Sable rotation)
        if (Math.abs(ux.x - 1.0) < 1e-6 && Math.abs(uy.y - 1.0) < 1e-6 && Math.abs(uz.z - 1.0) < 1e-6
                && Math.abs(ux.y) < 1e-6 && Math.abs(ux.z) < 1e-6 && Math.abs(uy.z) < 1e-6) {
            return new Pose(new Vec(o.x, o.y, o.z), 0.0, 0.0, 0.0, 1.0);
        }
        Matrix3d rot = new Matrix3d(
                ux.x, ux.y, ux.z,
                uy.x, uy.y, uy.z,
                uz.x, uz.y, uz.z);
        Quaterniond q = new Quaterniond().setFromUnnormalized(rot).normalize();
        return new Pose(new Vec(o.x, o.y, o.z), q.x, q.y, q.z, q.w);
    }

    private static void syncAndEmitLiveParts(HexieRenderEngine engine, long clearGen, UUID carriageUuid,
                                             LiveBogeyParts live, List<CollectedPart> parts,
                                             long parentGroupId, Pose worldComposePose,
                                             List<GroupPose> poses, List<ProceduralDeform> deforms) {
        if (parts.isEmpty()) {
            evictLiveParts(engine, live);
            return;
        }
        boolean sameStructure = live.groupIds.size() == parts.size();
        if (sameStructure) {
            for (int i = 0; i < parts.size(); i++) {
                if (!live.geomIds.get(i).equals(parts.get(i).geomId())) {
                    sameStructure = false;
                    break;
                }
            }
        }
        if (!sameStructure) {
            evictLiveParts(engine, live);
            var hostId = new SurfaceHostId.Carriage(carriageUuid, new Cell(0, 0, 0));
            for (int i = 0; i < parts.size(); i++) {
                CollectedPart p = parts.get(i);
                long gid = NEXT_CONTRAPTION_BOGEY_ID.getAndIncrement();
                engine.registerCompiledModel(p.geomId(), p.mesh());
                StructureRevision rev = new StructureRevision(
                        gid, HexieRendererAdapter.nextRevision(),
                        hostId,
                        List.of(new ModelRef(p.geomId(), "atlas:blocks", Pose.IDENTITY)),
                        List.of());
                engine.structure(rev);
                live.groupIds.add(gid);
                live.geomIds.add(p.geomId());
                live.revisions.add(rev);
            }
            live.registeredClearGen = clearGen;
        } else if (live.registeredClearGen != clearGen) {
            for (int i = 0, sz = live.groupIds.size(); i < sz; i++) {
                long gid = live.groupIds.get(i);
                if (!engine.hasGroup(gid)) {
                    String geomId = live.geomIds.get(i);
                    CompiledMesh cm = GEOM_MESH_CACHE.get(geomId);
                    if (cm != null) engine.registerCompiledModel(geomId, cm);
                    engine.structure(live.revisions.get(i));
                }
            }
            live.registeredClearGen = clearGen;
        }

        int sz = live.groupIds.size();
        GroupPose[] out = (live.cachedPoses != null && live.cachedPoses.length == sz)
                ? live.cachedPoses : new GroupPose[sz];
        while (live.deformationCaches.size() < sz) live.deformationCaches.add(new BogeyPartDeformation());
        var currentDeforms = new ArrayList<ProceduralDeform>();
        for (int i = 0; i < sz; i++) {
            long gid = live.groupIds.get(i);
            Pose partPose = parts.get(i).pose();
            Pose emitPose = (parentGroupId == GroupPose.ROOT && worldComposePose != null)
                    ? worldComposePose.compose(partPose) : partPose;
            GroupPose gp = new GroupPose(gid, parentGroupId, emitPose, Optional.empty());
            out[i] = gp;
            poses.add(gp);
            var part = parts.get(i);
            var deformation = live.deformationCaches.get(i).update(gid, part.mesh(), part.deformation());
            if (deformation != null) currentDeforms.add(deformation);
        }
        live.cachedPoses = out;
        live.cachedDeforms = List.copyOf(currentDeforms);
        deforms.addAll(live.cachedDeforms);
        live.emittedOnce = true;
    }

    private static void publishStaticBogeyGroup(HexieRenderEngine engine, String dim, BlockPos pos,
                                                WorldBogeyEntry entry, List<CollectedPart> parts) {
        if (parts.isEmpty()) {
            evictWorldEntry(engine, entry);
            return;
        }
        if (entry.groupId == 0L) entry.groupId = NEXT_WORLD_BOGEY_ID.getAndIncrement();
        var refs = new ArrayList<ModelRef>(parts.size());
        var gIds = new ArrayList<String>(parts.size());
        for (CollectedPart p : parts) {
            engine.registerCompiledModel(p.geomId(), p.mesh());
            refs.add(new ModelRef(p.geomId(), "atlas:blocks", p.pose()));
            gIds.add(p.geomId());
        }
        var hostId = new SurfaceHostId.World(dim, new Cell(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
        StructureRevision rev = new StructureRevision(
                entry.groupId, HexieRendererAdapter.nextRevision(), hostId, List.copyOf(refs), List.of());
        engine.structure(rev);
        entry.revision = rev;
        entry.geomIds = List.copyOf(gIds);
    }

    private static void publishStaticHeadGroup(HexieRenderEngine engine, String dim, BlockPos pos,
                                               WorldHeadBogeyEntry entry, BogeyRenderData bogey, List<CollectedPart> parts) {
        if (entry.groupId == 0L) entry.groupId = NEXT_WORLD_BOGEY_ID.getAndIncrement();
        var refs = new ArrayList<ModelRef>(parts.size() + 1);
        var gIds = new ArrayList<String>(parts.size());
        for (CollectedPart p : parts) {
            engine.registerCompiledModel(p.geomId(), p.mesh());
            refs.add(new ModelRef(p.geomId(), "atlas:blocks", p.pose()));
            gIds.add(p.geomId());
        }
        var mc = Minecraft.getInstance();
        CompiledMesh bolster = CompiledMesh.EMPTY;
        if (mc != null && mc.getBlockRenderer() != null && bogey != null) {
            var modelData = willow.train.hexie.render.bogey.BogeyTopModel.withBogeyData(
                    net.neoforged.neoforge.client.model.data.ModelData.EMPTY, bogey.state(), bogey.data(), false);
            var model = mc.getBlockRenderer().getBlockModel(bogey.state());
            bolster = BakedModelMeshCompiler.compileBlockStateModel(model, bogey.state(), modelData);
        }
        if (!bolster.isEmpty()) {
            String bGeomId = "hexie:world_head_bolster_" + Long.toUnsignedString(entry.groupId, 16);
            engine.registerCompiledModel(bGeomId, bolster);
            refs.add(new ModelRef(bGeomId, "atlas:blocks", new Pose(new Vec(pos.getX(), pos.getY(), pos.getZ()), 0, 0, 0, 1)));
            entry.bolsterGeomId = bGeomId;
            entry.bolsterMesh = bolster;
        } else if (entry.bolsterGeomId != null) {
            engine.unregisterModel(entry.bolsterGeomId);
            entry.bolsterGeomId = null;
            entry.bolsterMesh = null;
        }
        if (refs.isEmpty()) {
            evictHeadEntry(engine, entry);
            return;
        }
        var hostId = new SurfaceHostId.World(dim, new Cell(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
        StructureRevision rev = new StructureRevision(
                entry.groupId, HexieRendererAdapter.nextRevision(), hostId, List.copyOf(refs), List.of());
        engine.structure(rev);
        entry.revision = rev;
        entry.geomIds = List.copyOf(gIds);
    }

    private static void ensureWorldGroupRegistered(HexieRenderEngine engine, long gid,
                                                   List<String> geomIds, StructureRevision rev) {
        if (engine.hasGroup(gid)) return;
        for (String geomId : geomIds) {
            CompiledMesh cm = GEOM_MESH_CACHE.get(geomId);
            if (cm != null) engine.registerCompiledModel(geomId, cm);
        }
        engine.structure(rev);
    }

    private static void evictWorldEntry(HexieRenderEngine engine, WorldBogeyEntry entry) {
        if (entry.cachedEntity != null) FAST_SKIP_BOGEYS.remove(entry.cachedEntity);
        if (entry.groupId != 0L && engine != null) engine.removeGroup(entry.groupId);
        entry.groupId = 0L;
        entry.registeredClearGen = Long.MIN_VALUE;
        entry.cachedPose = null;
        entry.revision = null;
        entry.geomIds = List.of();
        entry.cachedEntity = null;
    }

    private static void evictHeadEntry(HexieRenderEngine engine, WorldHeadBogeyEntry entry) {
        if (entry.groupId != 0L && engine != null) engine.removeGroup(entry.groupId);
        if (entry.bolsterGeomId != null && engine != null) engine.unregisterModel(entry.bolsterGeomId);
        entry.groupId = 0L;
        entry.registeredClearGen = Long.MIN_VALUE;
        entry.cachedPose = null;
        entry.revision = null;
        entry.geomIds = List.of();
        entry.bolsterGeomId = null;
        entry.bolsterMesh = null;
        entry.cachedHead = null;
    }

    private static void evictLiveParts(HexieRenderEngine engine, LiveBogeyParts live) {
        if (engine != null) {
            for (int i = 0, sz = live.groupIds.size(); i < sz; i++) {
                engine.removeGroup(live.groupIds.get(i));
            }
        }
        live.groupIds.clear();
        live.geomIds.clear();
        live.revisions.clear();
        live.registeredClearGen = Long.MIN_VALUE;
        live.emittedOnce = false;
        live.cachedPoses = null;
        live.cachedDeforms = List.of();
        live.deformationCaches.clear();
        live.cachedBogey = null;
        live.cachedSbr = null;
        live.lastClientStructVer = Integer.MIN_VALUE;
        live.lastBogeyPos = null;
        live.lastFx = Float.NaN;
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        for (var e : TRACKED_WORLD.values()) evictWorldEntry(engine, e);
        TRACKED_WORLD.clear();
        FAST_SKIP_BOGEYS.clear();
        fastSkipLevel = null;
        fastSkipClearGen = Long.MIN_VALUE;
        for (var e : TRACKED_HEADS.values()) evictHeadEntry(engine, e);
        TRACKED_HEADS.clear();
        for (var live : ACTIVE_CREATE_BOGEYS.values()) evictLiveParts(engine, live);
        ACTIVE_CREATE_BOGEYS.clear();
        for (var list : ACTIVE_SNAPSHOT_BOGEYS.values()) {
            for (var live : list) evictLiveParts(engine, live);
        }
        ACTIVE_SNAPSHOT_BOGEYS.clear();
        lastWorldLevel = null;
        lastWorldCheckTick = Long.MIN_VALUE;
    }

    static void clearModelCaches() {
        PART_MESH_CACHE.clear();
        GEOM_MESH_CACHE.clear();
        // Reloaded assets may have new topology under the same geometry id. Drop both live poses and deforms.
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        for (var live : ACTIVE_CREATE_BOGEYS.values()) evictLiveParts(engine, live);
        for (var list : ACTIVE_SNAPSHOT_BOGEYS.values()) for (var live : list) evictLiveParts(engine, live);
        for (var e : TRACKED_WORLD.values()) {
            e.lastState = null;
            e.lastStyle = null;
            e.lastAngle = Float.NaN;
        }
        for (var e : TRACKED_HEADS.values()) {
            e.lastState = null;
            e.lastStyle = null;
        }
    }
}
