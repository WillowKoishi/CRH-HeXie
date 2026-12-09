package willow.train.hexie.compat.create.shadow;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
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
public final class ShadowCarriageEntity extends CarriageContraptionEntity {
    private static final EntityDataAccessor<Optional<UUID>> HEXIE_CARRIAGE_ID =
            SynchedEntityData.defineId(ShadowCarriageEntity.class, EntityDataSerializers.OPTIONAL_UUID);

    private Pose lastServerPose;

    public ShadowCarriageEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        this.validForRender = true;
        this.firstPositionUpdate = false;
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
        entity.trainId = trainId;
        entity.carriageIndex = carriageIndex;
        entity.setHexieCarriageId(carriageId);
        entity.setCarriage(carriage);
        entity.validForRender = true;
        entity.firstPositionUpdate = false;
        return entity;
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
        // Keep base entity prevPos/xo/yo/zo updated without running Create's carriage movement solver.
        this.xo = this.getX();
        this.yo = this.getY();
        this.zo = this.getZ();
        this.xOld = this.getX();
        this.yOld = this.getY();
        this.zOld = this.getZ();
        this.prevYaw = this.yaw;
        this.prevPitch = this.pitch;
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
            boolean poseChanged = !pose.equals(this.lastServerPose);
            if (poseChanged) {
                this.lastServerPose = pose;
                Vec p = pose.position();
                if (Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z())) {
                    setPos(p.x(), p.y(), p.z());
                    Vec fwd = pose.rotation().rotate(new Vec(0, 0, 1));
                    this.yaw = (float) Math.toDegrees(Math.atan2(-fwd.x(), fwd.z()));
                    this.pitch = (float) Math.toDegrees(Math.asin(Mth.clamp(fwd.y(), -1.0, 1.0)));
                    setYRot(this.yaw);
                    setXRot(this.pitch);
                }
                updateBoundingBox();
            }
            Contraption c = getContraption();
            if (c != null) {
                c.entity = this;
                if (!c.getActors().isEmpty()) {
                    // Tick all Create & addon MovementBehaviours (PSI/PFI, CEE/PAW pantographs, sliding doors, etc.).
                    tickActors();
                }
            }
        } else {
            // Client: mirror latest V3 client pose so entity frustum/tracking & client actors stay aligned.
            hexieCarriageId().flatMap(id -> NeoForgeConsistClientBridge.interpolatedRenderPose(id, 1.0f))
                    .ifPresent(rp -> {
                        Vec p = rp.translation();
                        if (Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z())) {
                            if (Math.abs(p.x() - getX()) > 1e-5 || Math.abs(p.y() - getY()) > 1e-5 || Math.abs(p.z() - getZ()) > 1e-5) {
                                setPos(p.x(), p.y(), p.z());
                                updateBoundingBox();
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
            Optional<RenderPose> rpOpt = hexieCarriageId()
                    .flatMap(id -> NeoForgeConsistClientBridge.interpolatedRenderPose(id, partialTicks));
            if (rpOpt.isPresent()) {
                RenderPose rp = rpOpt.get();
                Quat q = new Quat(rp.rotation().x(), rp.rotation().y(), rp.rotation().z(), rp.rotation().w());
                Vec w = rp.translation().add(q.rotate(new Vec(localVec.x, localVec.y, localVec.z)));
                return new Vec3(w.x(), w.y(), w.z());
            }
        } else if (lastServerPose != null) {
            Vec w = lastServerPose.transform(new Vec(localVec.x, localVec.y, localVec.z));
            return new Vec3(w.x(), w.y(), w.z());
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
            Optional<RenderPose> rpOpt = hexieCarriageId()
                    .flatMap(id -> NeoForgeConsistClientBridge.interpolatedRenderPose(id, partialTicks));
            if (rpOpt.isPresent()) {
                RenderPose rp = rpOpt.get();
                Quat inv = new Quat(-rp.rotation().x(), -rp.rotation().y(), -rp.rotation().z(), rp.rotation().w());
                Vec local = inv.rotate(new Vec(globalVec.x, globalVec.y, globalVec.z).subtract(rp.translation()));
                return new Vec3(local.x(), local.y(), local.z());
            }
        } else if (lastServerPose != null) {
            Quat q = lastServerPose.rotation();
            Quat inv = new Quat(-q.x(), -q.y(), -q.z(), q.w());
            Vec local = inv.rotate(new Vec(globalVec.x, globalVec.y, globalVec.z).subtract(lastServerPose.position()));
            return new Vec3(local.x(), local.y(), local.z());
        }
        return super.toLocalVector(globalVec, partialTicks, prevAnchor);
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
        this.validForRender = true;
        this.firstPositionUpdate = false;
    }
}
