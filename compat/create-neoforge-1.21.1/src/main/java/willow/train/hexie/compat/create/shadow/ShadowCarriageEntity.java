package willow.train.hexie.compat.create.shadow;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import java.lang.ref.WeakReference;
import java.util.Optional;
import java.util.UUID;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.tuple.MutablePair;
import org.joml.Quaternionf;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.compat.create.cee.CeeCompat;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.consist.CarriageChunkAccess;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Passive, zero-collision, non-saved {@link CarriageContraptionEntity} hosting ONLY Create-managed
 * functional actors (PSI/PFI, CEE/PAW pantographs, Blaze Burners, Create sliding doors, etc.)
 * frame-locked to HeXie V3's authoritative carriage pose.
 *
 * <p>Never renders Create bogeys or static block meshes (preventing double rendering), never runs
 * Create contraption collision, never saves to chunk entities, and never disassembles.</p>
 */
public final class ShadowCarriageEntity extends CarriageContraptionEntity
        implements CarriageChunkAccess.ChunkIndependentEntity {
    private static final EntityDataAccessor<Optional<UUID>> HEXIE_CARRIAGE_ID =
            SynchedEntityData.defineId(ShadowCarriageEntity.class, EntityDataSerializers.OPTIONAL_UUID);

    private Pose prevServerPose;
    private Pose currServerPose;
    private boolean boundsInitialized;

    public ShadowCarriageEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        this.validForRender = true;
        this.firstPositionUpdate = false;
        this.setInitialOrientation(net.minecraft.core.Direction.NORTH);
    }

    @Override
    public net.minecraft.core.Direction getInitialOrientation() {
        net.minecraft.core.Direction d = super.getInitialOrientation();
        return (d == null || d.getAxis().isVertical()) ? net.minecraft.core.Direction.NORTH : d;
    }

    public static ShadowCarriageEntity create(
            EntityType<ShadowCarriageEntity> type,
            Level level,
            UUID trainId,
            UUID carriageId,
            int carriageIndex,
            Carriage carriage,
            ShadowCarriageContraption contraption) {
        ShadowCarriageEntity entity = new ShadowCarriageEntity(type, level);
        entity.setContraption(contraption);
        entity.setInitialOrientation(net.minecraft.core.Direction.NORTH);
        entity.trainId = trainId;
        entity.carriageIndex = carriageIndex;
        entity.setHexieCarriageId(carriageId);
        entity.setCarriage(carriage);
        entity.initialized = true;
        entity.prevPosInvalid = false;
        entity.validForRender = true;
        entity.firstPositionUpdate = false;
        entity.updateBoundingBox();
        entity.boundsInitialized = true;
        return entity;
    }

    /**
     * Idempotent, retryable client/server initialization completing Create's render-ready lifecycle
     * ({@code initialized = true}, {@code prevPosInvalid = false}, {@code contraption.entity = this},
     * full contraption culling AABB, and client {@link Carriage} + CEE binding even if {@link Train}
     * arrives after the entity spawn packet).
     */
    private void ensureInitializedAndBound() {
        Contraption c = getContraption();
        if (c != null) {
            c.entity = this;
            if (!this.initialized) {
                this.initialized = true;
            }
            if (this.prevPosInvalid) {
                this.prevPosInvalid = false;
            }
            if (!this.boundsInitialized) {
                updateBoundingBox();
                this.boundsInitialized = true;
            }
        }
        this.validForRender = true;
        this.firstPositionUpdate = false;
        if (level().isClientSide() && getCarriage() == null && this.trainId != null) {
            Train train = Create.RAILWAYS.sided(level()).trains.get(this.trainId);
            if (train != null && this.carriageIndex >= 0 && this.carriageIndex < train.carriages.size()) {
                Carriage found = train.carriages.get(this.carriageIndex);
                if (found != null) {
                    setCarriage(found);
                    var dce = found.getDimensional(level());
                    dce.entity = new WeakReference<>(this);
                    if (c != null) {
                        CeeCompat.bindCarriage(c, found);
                    }
                }
            }
        }
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(HEXIE_CARRIAGE_ID, Optional.empty());
    }

    public Optional<UUID> hexieCarriageId() {
        return this.entityData.get(HEXIE_CARRIAGE_ID);
    }

    public void setHexieCarriageId(UUID carriageId) {
        this.entityData.set(HEXIE_CARRIAGE_ID, Optional.ofNullable(carriageId));
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean canBeCollidedWith() {
        return false;
    }

    @Override
    public void disassemble() {
        // Z2 owns lifecycle; Create must never disassemble a shadow carriage.
    }

    @Override
    public void tick() {
        // Keep base entity tickCount & prevPos/xo/yo/zo updated without running Create's carriage movement solver.
        this.tickCount++;
        this.xo = this.getX();
        this.yo = this.getY();
        this.zo = this.getZ();
        this.xOld = this.getX();
        this.yOld = this.getY();
        this.zOld = this.getZ();
        this.prevYaw = this.yaw;
        this.prevPitch = this.pitch;
        this.yRotO = this.getYRot();
        this.xRotO = this.getXRot();
        this.validForRender = true;
        this.firstPositionUpdate = false;

        if (!level().isClientSide()) {
            Optional<UUID> cidOpt = hexieCarriageId();
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            if (cidOpt.isEmpty() || sim == null || sim.consists().consistOfCarriage(cidOpt.get()).isEmpty()) {
                discard();
                return;
            }
            CarriageBlockSpace space = sim.consists().blockSpace(cidOpt.get()).orElse(null);
            if (space == null) {
                discard();
                return;
            }
            Pose pose = space.worldPose();
            Vec p = pose.position();
            if (Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z())) {
                if (level() instanceof ServerLevel serverLevel
                        && !serverLevel.hasChunk(((int) Math.floor(p.x())) >> 4, ((int) Math.floor(p.z())) >> 4)) {
                    discard();
                    return;
                }
            }
            Contraption c = getContraption();
            if (c != null) {
                c.entity = this;
                this.initialized = true;
                this.prevPosInvalid = false;
            }
            boolean hasActors = c != null && !c.getActors().isEmpty();
            this.prevServerPose = (this.currServerPose != null) ? this.currServerPose : pose;
            boolean poseChanged = !pose.equals(this.currServerPose) || !this.boundsInitialized;
            this.currServerPose = pose;
            if (poseChanged) {
                if (Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z())) {
                    Level prevChunkAccess = CarriageChunkAccess.enter(this);
                    try {
                        setPos(p.x(), p.y(), p.z());
                        Vec fwd = pose.rotation().rotate(new Vec(0, 0, 1));
                        this.yaw = (float) Math.toDegrees(Math.atan2(-fwd.x(), fwd.z()));
                        this.pitch = (float) Math.toDegrees(Math.asin(Mth.clamp(fwd.y(), -1.0, 1.0)));
                        setYRot(this.yaw);
                        setXRot(this.pitch);
                        updateBoundingBox();
                        this.boundsInitialized = true;
                    } finally {
                        CarriageChunkAccess.exit(prevChunkAccess);
                    }
                }
            }
            if (c != null && hasActors) {
                // Tick all Create & addon MovementBehaviours under CarriageChunkAccess so unloaded edges never stall!
                Level prevChunkAccess = CarriageChunkAccess.enter(this);
                try {
                    tickActors();
                } finally {
                    CarriageChunkAccess.exit(prevChunkAccess);
                }
            }
        } else {
            ensureInitializedAndBound();
            // Client: mirror latest V3 client pose (position + yaw/pitch) so Flywheel ContraptionVisual,
            // entity frustum/tracking, and client actors stay 100% frame-locked to V3.
            hexieCarriageId().flatMap(id -> NeoForgeConsistClientBridge.interpolatedRenderPose(id, 1.0f))
                    .ifPresent(rp -> {
                        Vec p = rp.translation();
                        if (Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z())) {
                            if (Math.abs(p.x() - getX()) > 1e-5 || Math.abs(p.y() - getY()) > 1e-5 || Math.abs(p.z() - getZ()) > 1e-5
                                    || !this.boundsInitialized) {
                                setPos(p.x(), p.y(), p.z());
                                updateBoundingBox();
                                this.boundsInitialized = true;
                            }
                            Quat q = new Quat(rp.rotation().x(), rp.rotation().y(), rp.rotation().z(), rp.rotation().w());
                            Vec fwd = q.rotate(new Vec(0.0, 0.0, 1.0));
                            float nextYaw = (float) Math.toDegrees(Math.atan2(-fwd.x(), fwd.z()));
                            float nextPitch = (float) Math.toDegrees(Math.asin(Mth.clamp(fwd.y(), -1.0, 1.0)));
                            this.yaw = nextYaw;
                            this.pitch = nextPitch;
                            setYRot(nextYaw);
                            setXRot(nextPitch);
                            Carriage carriage = getCarriage();
                            if (carriage != null) {
                                Vec3 worldVec = new Vec3(p.x(), p.y(), p.z());
                                Vec3 backVec = new Vec3(p.x() - fwd.x(), p.y() - fwd.y(), p.z() - fwd.z());
                                var dce = carriage.getDimensional(level());
                                dce.positionAnchor = worldVec;
                                dce.rotationAnchors = Couple.create(worldVec, backVec);
                            }
                        }
                    });
            Contraption c = getContraption();
            if (c != null) {
                c.entity = this;
                if (!c.getActors().isEmpty()) {
                    tickActors();
                }
            }
        }
    }

    private void updateBoundingBox() {
        Contraption c = getContraption();
        AABB local = (c != null && c.bounds != null) ? c.bounds : new AABB(-2, -1, -2, 2, 4, 2);
        double rad = Math.max(4.0, Math.max(local.getXsize(), Math.max(local.getYsize(), local.getZsize())));
        setBoundingBox(new AABB(
                getX() - rad, getY() - rad, getZ() - rad,
                getX() + rad, getY() + rad, getZ() + rad));
    }

    @Override
    public void applyLocalTransforms(PoseStack matrixStack, float partialTicks) {
        if (level().isClientSide()) {
            Optional<RenderPose> rpOpt = hexieCarriageId()
                    .flatMap(id -> NeoForgeConsistClientBridge.interpolatedRenderPose(id, partialTicks));
            if (rpOpt.isPresent()) {
                RenderPose rp = rpOpt.get();
                double ex = Mth.lerp(partialTicks, this.xOld, this.getX());
                double ey = Mth.lerp(partialTicks, this.yOld, this.getY());
                double ez = Mth.lerp(partialTicks, this.zOld, this.getZ());
                Vec p = rp.translation();
                matrixStack.translate(p.x() - ex, p.y() - ey, p.z() - ez);
                var q = rp.rotation();
                matrixStack.mulPose(new Quaternionf((float) q.x(), (float) q.y(), (float) q.z(), (float) q.w()));
                return;
            }
        }
        super.applyLocalTransforms(matrixStack, partialTicks);
    }

    @Override
    public Vec3 toGlobalVector(Vec3 localVec, float partialTicks) {
        return toGlobalVector(localVec, partialTicks, false);
    }

    @Override
    public Vec3 toGlobalVector(Vec3 localVec, float partialTicks, boolean prevAnchor) {
        if (level().isClientSide()) {
            float samplePt = prevAnchor ? 0.0f : partialTicks;
            Optional<RenderPose> rpOpt = hexieCarriageId()
                    .flatMap(id -> NeoForgeConsistClientBridge.interpolatedRenderPose(id, samplePt));
            if (rpOpt.isPresent()) {
                RenderPose rp = rpOpt.get();
                Quat q = new Quat(rp.rotation().x(), rp.rotation().y(), rp.rotation().z(), rp.rotation().w());
                Vec w = rp.translation().add(q.rotate(new Vec(localVec.x, localVec.y, localVec.z)));
                return new Vec3(w.x(), w.y(), w.z());
            }
        } else {
            Pose p = prevAnchor
                    ? (prevServerPose != null ? prevServerPose : currServerPose)
                    : currServerPose;
            if (p != null) {
                Vec w = p.transform(new Vec(localVec.x, localVec.y, localVec.z));
                return new Vec3(w.x(), w.y(), w.z());
            }
        }
        return super.toGlobalVector(localVec, partialTicks, prevAnchor);
    }

    @Override
    public Vec3 toLocalVector(Vec3 globalVec, float partialTicks) {
        return toLocalVector(globalVec, partialTicks, false);
    }

    @Override
    public Vec3 toLocalVector(Vec3 globalVec, float partialTicks, boolean prevAnchor) {
        if (level().isClientSide()) {
            float samplePt = prevAnchor ? 0.0f : partialTicks;
            Optional<RenderPose> rpOpt = hexieCarriageId()
                    .flatMap(id -> NeoForgeConsistClientBridge.interpolatedRenderPose(id, samplePt));
            if (rpOpt.isPresent()) {
                RenderPose rp = rpOpt.get();
                Quat inv = new Quat(-rp.rotation().x(), -rp.rotation().y(), -rp.rotation().z(), rp.rotation().w());
                Vec local = inv.rotate(new Vec(globalVec.x, globalVec.y, globalVec.z).subtract(rp.translation()));
                return new Vec3(local.x(), local.y(), local.z());
            }
        } else {
            Pose p = prevAnchor
                    ? (prevServerPose != null ? prevServerPose : currServerPose)
                    : currServerPose;
            if (p != null) {
                Quat q = p.rotation();
                Quat inv = new Quat(-q.x(), -q.y(), -q.z(), q.w());
                Vec local = inv.rotate(new Vec(globalVec.x, globalVec.y, globalVec.z).subtract(p.position()));
                return new Vec3(local.x(), local.y(), local.z());
            }
        }
        return super.toLocalVector(globalVec, partialTicks, prevAnchor);
    }

    @Override
    public void handleBlockChange(BlockPos localPos, BlockState newState) {
        super.handleBlockChange(localPos, newState);
        Contraption c = getContraption();
        if (c == null || localPos == null || newState == null) {
            return;
        }
        StructureBlockInfo updated = c.getBlocks().get(localPos);
        if (updated == null) {
            return;
        }
        for (MutablePair<StructureBlockInfo, MovementContext> pair : c.getActors()) {
            StructureBlockInfo cur = pair.getLeft();
            if (cur != null && localPos.equals(cur.pos())) {
                pair.setLeft(updated);
                MovementContext ctx = pair.getRight();
                if (ctx != null) {
                    ctx.state = updated.state();
                }
            }
        }
    }

    @Override
    public void remove(RemovalReason reason) {
        if (!level().isClientSide() && level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            try {
                if (getContraption() instanceof ShadowCarriageContraption shadowContraption
                        && getCarriage() != null && getCarriage().storage != null) {
                    hexieCarriageId().ifPresent(cid -> {
                        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
                        if (sim != null) {
                            sim.consists().blockSpace(cid).ifPresent(space ->
                                    shadowContraption.syncCargoBackToBlockSpace(
                                            serverLevel, space, getCarriage().storage, true));
                        }
                    });
                }
            } catch (Throwable ignored) {
                // Never block entity cleanup on third-party storage unmount errors.
            }
        }
        super.remove(reason);
    }

    @Override
    protected void writeAdditional(CompoundTag compound, net.minecraft.core.HolderLookup.Provider registries, boolean spawnPacket) {
        super.writeAdditional(compound, registries, spawnPacket);
        hexieCarriageId().ifPresent(id -> compound.putUUID("HeXieCarriageId", id));
    }

    @Override
    protected void readAdditional(CompoundTag compound, boolean spawnData) {
        super.readAdditional(compound, spawnData);
        if (compound.hasUUID("HeXieCarriageId")) {
            setHexieCarriageId(compound.getUUID("HeXieCarriageId"));
        }
        if (spawnData) {
            this.xo = this.xOld = this.getX();
            this.yo = this.yOld = this.getY();
            this.zo = this.zOld = this.getZ();
        }
        this.boundsInitialized = false;
        ensureInitializedAndBound();
    }
}
