package willow.train.hexie.compat.create.shadow;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsBlock;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsServerHandler;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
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
import willow.train.hexie.compat.create.cee.PantographMounting;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.compat.create.client.CreateCompatClientInit;
import willow.train.hexie.mc.neoforge1211.traincontrol.ManualCabInput;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.consist.model.DerailState;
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

    private static final EntityDataAccessor<Optional<BlockPos>> CONTROLS_POS =
            SynchedEntityData.defineId(ShadowCarriageEntity.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private ManualCabInput manual;
    private BlockPos remoteControls;
    private boolean switchVisible;
    private boolean localAssembly;
    private int lastControlsTick;

    private Basis<Pose> previousServer, currentServer;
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
        // A derailed shadow is still registered and has a real client-side train.
        entity.localAssembly = CreateShadowTrainManager.shadowTrain(trainId).orElse(null) != carriage.train;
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
            bind(c);
            if (!this.boundsInitialized) {
                updateBoundingBox();
                this.boundsInitialized = true;
            }
        }
        this.validForRender = true;
        this.firstPositionUpdate = false;
        if (!level().isClientSide() || trainId == null || !(c instanceof CarriageContraption cc)) return;

        Carriage carriage;
        if (localAssembly) {
            if (getCarriage() != null) return;
            // No railway packet exists for a local assembly.
            var bogey = new CarriageBogey(AllBlocks.SMALL_BOGEY.get(), false, new CompoundTag());
            carriage = new Carriage(bogey, null, 0);
            new Train(trainId, null, null, List.of(carriage), List.of(), true, 0);
        } else {
            Train train = Create.RAILWAYS.sided(level()).trains.get(trainId);
            if (train == null || carriageIndex < 0 || carriageIndex >= train.carriages.size()) return;
            carriage = train.carriages.get(carriageIndex);
            if (carriage == null) return;
        }

        // Create can bind the carriage through synced entity data before it binds the storage proxy.
        var storage = cc.getStorage();
        if (getCarriage() == carriage && storage == carriage.storage) return;

        // AddTrainPacket creates an uninitialized cargo manager. Null lets Create take the spawn
        // inventory on first bind. On subsequent train updates keep the live, synchronized proxy.
        carriage.storage = storage instanceof TrainCargoManager cargo ? cargo : null;
        setCarriage(carriage);
        // Create reads the contraption's own storage directly for client-side inventory clicks.
        cc.returnStorageForDisassembly(carriage.storage);
        carriage.getDimensional(level()).entity = new WeakReference<>(this);
        CeeCompat.bindCarriage(cc, carriage);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(HEXIE_CARRIAGE_ID, Optional.empty());
        builder.define(CONTROLS_POS, Optional.empty());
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

    // Only HeXie runs traction and braking. Create supplies the controls block and key events.
    @Override
    public boolean startControlling(BlockPos pos, Player player) {
        if (!(player instanceof ServerPlayer driver) || manual != null || trainId == null || isRemoved()) return false;
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        UUID carriageId = hexieCarriageId().orElse(null);
        if (sim == null || carriageId == null) return false;
        var topo = sim.consists().consist(trainId).orElse(null);
        var space = sim.consists().blockSpace(carriageId).orElse(null);
        if (topo == null || !topo.containsCarriage(carriageId) || !canOperate(driver, space, pos)) return false;
        var info = getContraption().getBlocks().get(pos);
        if (info == null || !AllBlocks.TRAIN_CONTROLS.has(info.state())) return false;
        int direction = CreateControlKeys.direction(info.state().getValue(ControlsBlock.FACING),
                topo.isCarriageReversed(carriageId));
        if (direction == 0) return false;

        var input = new ManualCabInput(driver.getUUID(), direction);
        if (!NeoForgeCabBridge.claimManualInput(sim, topo, input)) return false;
        // Delegate schedule pause, route cancellation and owner chat to Create, after claiming the cab.
        if (!localAssembly && !super.startControlling(pos, player)) {
            NeoForgeCabBridge.releaseManualInput(sim, trainId, input);
            return false;
        }
        // Create retains the old position until its key timeout, even when the player switches ends.
        ControlsServerHandler.receivedInputs.get(level()).remove(driver.getUUID());
        manual = input;
        lastControlsTick = driver.server.getTickCount();
        setControllingPlayer(driver.getUUID());
        entityData.set(CONTROLS_POS, Optional.of(pos.immutable()));
        return true;
    }

    private boolean canOperate(ServerPlayer player, CarriageBlockSpace space, BlockPos pos) {
        if (space == null || player == null || player.level() != level() || !player.isAlive()
                || player.isSpectator() || player.isRemoved()) return false;
        Pose pose = space.worldPose();
        var basis = currentServer != null && pose.equals(currentServer.pose())
                ? currentServer : Basis.of(pose, pose.position(), pose.rotation());
        if (basis == null) return false;
        return player.getEyePosition().distanceToSqr(basis.transform(Vec3.atCenterOf(pos), false, true)) <= 64;
    }

    @Override
    public boolean control(BlockPos pos, Collection<Integer> heldControls, Player player) {
        if (player instanceof ServerPlayer driver && getControllingPlayer().isEmpty()) {
            var remote = RailwaysCompat.remote(driver, this, pos);
            if (remote != null) return controlRemotely(remote, heldControls, driver);
        }
        // A late key release from a previous driver must not end the new driver's session.
        if (manual == null || !manual.driver().equals(player.getUUID())
                || !pos.equals(entityData.get(CONTROLS_POS).orElse(null))) return true;
        if (!(player instanceof ServerPlayer driver) || heldControls.contains(5)
                || NeoForgeCabBridge.manualInput(trainId) != manual) return false;
        lastControlsTick = driver.server.getTickCount();
        int mask = CreateControlKeys.mask(heldControls);
        manual.update(mask);
        if (getCarriage() != null) {
            switchVisible = RailwaysCompat.updateSwitch(driver, getCarriage().train, mask,
                    manual.desk().directionRelativeToTrain(), switchVisible);
        }
        return true;
    }

    // Railways drives controls every tick using a fake player shared by conductors.
    // Claim by seated conductor UUID. Never mark the fake player as a human driver.
    private boolean controlRemotely(RailwaysCompat.Remote remote, Collection<Integer> keys, ServerPlayer driver) {
        var sim = NeoForgeHexieServerState.simulationWorld();
        var id = hexieCarriageId().orElse(null);
        if (sim == null || id == null || trainId == null || isRemoved() || getCarriage() == null) return false;
        var runtime = getCarriage().train.runtime;
        if (runtime.getSchedule() != null && !runtime.paused && !runtime.completed) return false;
        if (manual != null && (remoteControls == null || !manual.driver().equals(remote.id()))) return false;
        if (remoteControls != null && !remoteControls.equals(remote.controls())) releaseRemote();
        if (manual == null) {
            var topo = sim.consists().consist(trainId).orElse(null);
            var info = getContraption().getBlocks().get(remote.controls());
            if (topo == null || !topo.containsCarriage(id) || info == null
                    || !AllBlocks.TRAIN_CONTROLS.has(info.state())) return false;
            int direction = CreateControlKeys.direction(info.state().getValue(ControlsBlock.FACING),
                    topo.isCarriageReversed(id));
            if (direction == 0) return false;
            var input = new ManualCabInput(remote.id(), direction);
            if (!NeoForgeCabBridge.claimManualInput(sim, topo, input)) return false;
            manual = input;
            remoteControls = remote.controls();
        }
        lastControlsTick = driver.server.getTickCount();
        manual.update(CreateControlKeys.mask(keys), remote.strength());
        return true;
    }

    private void releaseRemote() {
        if (remoteControls == null) return;
        NeoForgeCabBridge.releaseManualInput(NeoForgeHexieServerState.simulationWorld(), trainId, manual);
        remoteControls = null;
        manual = null;
    }

    @Override
    public void stopControlling(BlockPos pos) {
        if (manual == null || !pos.equals(entityData.get(CONTROLS_POS).orElse(null))) return;
        NeoForgeCabBridge.releaseManualInput(NeoForgeHexieServerState.simulationWorld(), trainId, manual);
        if (switchVisible && level() instanceof ServerLevel server) {
            var driver = server.getServer().getPlayerList().getPlayer(manual.driver());
            if (driver != null) RailwaysCompat.updateSwitch(driver, null, 0, 1, true);
        }
        switchVisible = false;
        manual = null;
        setControllingPlayer(null);
        entityData.set(CONTROLS_POS, Optional.empty());
    }

    @Override
    public void onSyncedDataUpdated(List<SynchedEntityData.DataValue<?>> changes) {
        super.onSyncedDataUpdated(changes);
        if (!level().isClientSide) return;
        for (var value : changes) {
            if (value.id() == CONTROLS_POS.id()) {
                CreateCompatClientInit.syncControls(this, entityData.get(CONTROLS_POS).orElse(null));
                return;
            }
        }
    }

    @Override
    public boolean handlePlayerInteraction(Player player, BlockPos pos, net.minecraft.core.Direction face,
                                           InteractionHand hand) {
        // Both the HeXie picker and Create's own interaction packet arrive here.
        var info = getContraption().getBlocks().get(pos);
        // ContraptionControlsBlock also extends ControlsBlock. Its own interactor toggles equipment.
        if (info != null && AllBlocks.TRAIN_CONTROLS.has(info.state())) {
            if (AllItems.WRENCH.isIn(player.getItemInHand(hand))) return false;
            if (level().isClientSide()) return true; // Wait for the server to confirm ownership.
            releaseRemote();
            if (manual == null) return startControlling(pos, player);
            if (!manual.driver().equals(player.getUUID())) return false;
            entityData.get(CONTROLS_POS).ifPresent(this::stopControlling);
            return true;
        }
        var previousMenu = player.containerMenu;
        boolean handled = super.handlePlayerInteraction(player, pos, face, hand);
        if (handled && player instanceof ServerPlayer && getContraption() instanceof ShadowCarriageContraption shadow) {
            shadow.captureSwitches(pos);
        }
        if (player instanceof ServerPlayer viewer && player.containerMenu != previousMenu
                && getContraption() instanceof ShadowCarriageContraption shadow
                && shadow.getStorage().getAllItemStorages().containsKey(pos)) {
            shadow.watchStorageMenu(viewer);
        }
        return handled;
    }

    @Override
    public void disassemble() {
        // Z2 owns lifecycle; Create must never disassemble a shadow carriage.
    }

    @Override
    public void tick() {
        // Level already advanced tickCount and saved the vanilla position and rotation.
        // Only Create's own angles need a history here.
        prevYaw = yaw;
        prevPitch = pitch;
        validForRender = true;
        firstPositionUpdate = false;
        if (level().isClientSide()) tickClient();
        else tickServer();
        if (!isRemoved() && isVehicle()) alignConductors();
    }

    private void tickServer() {
        var sim = NeoForgeHexieServerState.simulationWorld();
        UUID id = hexieCarriageId().orElse(null);
        var space = sim == null || id == null ? null : sim.consists().blockSpace(id).orElse(null);
        if (space == null || sim.consists().consistOfCarriage(id).isEmpty()) {
            discard();
            return;
        }

        Pose pose = space.worldPose();
        previousServer = currentServer;
        boolean changed = currentServer == null || !pose.equals(currentServer.pose());
        var next = changed ? Basis.of(pose, pose.position(), pose.rotation()) : currentServer;
        if (next == null) {
            // Retain the last usable transform without letting a stale driver keep accelerating.
            releaseControls();
            return;
        }
        Vec p = next.position();
        if (level() instanceof ServerLevel server) {
            checkControls(server, space);
            if (!server.hasChunk(Mth.floor(p.x()) >> 4, Mth.floor(p.z()) >> 4)) {
                discard();
                return;
            }
        }

        Contraption contraption = getContraption();
        if (contraption != null) {
            bind(contraption);
            contraption.tickStorage(this);
        }
        currentServer = next;
        if (previousServer == null) previousServer = next;
        boolean move = changed || !boundsInitialized;
        boolean actors = contraption != null && !contraption.getActors().isEmpty();
        if (!move && !actors) return;
        Level previous = CarriageChunkAccess.enter(this);
        try {
            if (move) applyPose(next, true);
            if (actors) tickActors();
        } finally {
            CarriageChunkAccess.exit(previous);
        }
    }

    private void checkControls(ServerLevel level, CarriageBlockSpace space) {
        if (manual == null) return;
        var server = level.getServer();
        boolean released = NeoForgeCabBridge.manualInput(trainId) != manual;
        int age = server.getTickCount() - lastControlsTick;
        if (remoteControls != null) {
            var contraption = getContraption();
            if (released || age > 1 || contraption == null || contraption.getSeatOf(manual.driver()) == null) {
                releaseRemote();
            }
            return;
        }
        BlockPos pos = entityData.get(CONTROLS_POS).orElseThrow();
        if (released || age > 40 || !canOperate(server.getPlayerList().getPlayer(manual.driver()), space, pos)) {
            stopControlling(pos);
        }
    }

    private void bind(Contraption contraption) {
        contraption.entity = this;
        initialized = true;
        prevPosInvalid = false;
    }

    private void tickClient() {
        ensureInitializedAndBound();
        Carriage carriage = getCarriage();
        if (!localAssembly && carriage != null) {
            // AddTrainPacket omits derailment. Use HeXie's authoritative pose even after a
            // rename rebinds the entity or Create's old TRACK_GRAPH arrives late.
            var pose = hexieCarriageId().flatMap(NeoForgeConsistClientBridge::latestCarriagePose).orElse(null);
            if (pose != null && pose.trainId().equals(trainId)) {
                carriage.train.derailed = pose.derailStatus() == DerailState.Status.DERAILED;
                if (carriage.train.derailed) carriage.train.graph = null;
            }
        }
        var pose = clientBasis(1);
        if (pose != null) {
            Vec p = pose.position();
            boolean moved = !boundsInitialized || Math.abs(p.x() - getX()) > 1e-5
                    || Math.abs(p.y() - getY()) > 1e-5 || Math.abs(p.z() - getZ()) > 1e-5;
            Vec3 forward = applyPose(pose, moved);
            if (carriage != null) {
                var anchor = new Vec3(p.x(), p.y(), p.z());
                var dce = carriage.getDimensional(level());
                dce.positionAnchor = anchor;
                dce.rotationAnchors = Couple.create(anchor, anchor.subtract(forward));
            }
        }
        var contraption = getContraption();
        if (contraption == null) return;
        contraption.tickStorage(this);
        if (carriage != null && !contraption.getActors().isEmpty()) {
            syncActorSettings(contraption);
            tickActors();
        }
    }

    private static final Vec3 FORWARD = new Vec3(0, 0, 1);

    private Vec3 applyPose(Basis<?> pose, boolean move) {
        if (move) {
            var p = pose.position();
            setPos(p.x(), p.y(), p.z());
        }
        Vec3 fwd = pose.transform(FORWARD, false, false);
        yaw = (float) Math.toDegrees(Math.atan2(-fwd.x, fwd.z));
        pitch = (float) Math.toDegrees(Math.asin(Mth.clamp(fwd.y, -1.0, 1.0)));
        setYRot(yaw);
        setXRot(pitch);
        if (move) {
            updateBoundingBox();
            boundsInitialized = true;
        }
        return fwd;
    }

    private void alignConductors() {
        if (!(getContraption() instanceof CarriageContraption carriage)) return;
        for (var passenger : getPassengers()) {
            if (passenger instanceof Player) continue;
            BlockPos seat = carriage.getSeatOf(passenger.getUUID());
            if (seat != null && carriage.conductorSeats.containsKey(seat)) alignPassenger(passenger);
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
    public AABB getBoundingBoxForCulling() {
        Contraption c = getContraption();
        if (!level().isClientSide() || c == null || c.bounds == null) return super.getBoundingBoxForCulling();

        // Use the same two playback poses as applyLocalTransforms, even before the entity ticks.
        AABB actors = ShadowRenderBounds.forActors(c.bounds);
        UUID id = hexieCarriageId().orElse(null);
        var current = NeoForgeConsistClientBridge.currentSupportFrame(id).orElse(null);
        if (current == null) {
            // Until the first pose arrives, allow any orientation around the spawn position.
            return new AABB(xOld, yOld, zOld, getX(), getY(), getZ()).inflate(ShadowRenderBounds.radius(actors));
        }
        var previous = NeoForgeConsistClientBridge.previousSupportFrame(id).orElse(current);
        return ShadowRenderBounds.swept(actors, previous, current);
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

    private long lastActorRevision = Long.MIN_VALUE;

    private void syncActorSettings(Contraption contraption) {
        var body = hexieCarriageId().flatMap(NeoForgeConsistClientBridge::clientBody).orElse(null);
        if (body == null || lastActorRevision == body.contentRevision()) return;
        boolean ready = true;
        boolean displaysChanged = false;
        for (var actor : contraption.getActors()) {
            var ctx = actor.getRight();
            if (ctx == null || ctx.blockEntityData == null
                    || !(ctx.blockEntityData.contains(PantographMounting.EXPANDABLE)
                    || ctx.blockEntityData.contains("ExtensionState")
                    || ctx.blockEntityData.contains("DisplaySettings"))) continue;
            BlockPos pos = ctx.localPos;
            var data = body.cells().get(new Cell(pos.getX(), pos.getY(), pos.getZ()));
            if (data == null || data.payload().isEmpty()) continue;
            if (NavigatorDisplay.isDisplay(data.blockId())) {
                displaysChanged |= NavigatorDisplay.applySettings(actor, data);
                continue;
            }
            if (PantographMounting.isCee(data.blockId())) {
                var tag = BlockEntityPayloadCodec.toCompoundTag(data.blockId(), data.payload().get(), ctx.state, pos);
                PantographMounting.copyCeeSwitch(tag, ctx.blockEntityData);
                continue;
            }
            if (!PantographMounting.isPaw(data.blockId())) continue;
            var be = contraption.getBlockEntityClientSide(pos);
            if (be == null) {
                ready = false;
                continue;
            }
            if (!(be instanceof PantographMounting.PawMount mount)) continue;
            var tag = BlockEntityPayloadCodec.toCompoundTag(data.blockId(), data.payload().get(), ctx.state, pos);
            boolean expanded = tag.getBoolean(PantographMounting.EXPANDABLE);
            ctx.blockEntityData.putBoolean(PantographMounting.EXPANDABLE, expanded);
            mount.hexie$setExpandable(expanded);
        }
        if (displaysChanged) contraption.resetClientContraption();
        if (ready) lastActorRevision = body.contentRevision();
    }

    // The same immutable car pose is queried by many actors. Keep both endpoints so alternating
    // previous/current samples do not evict one another. Always ask playback for the live sample.
    private Basis<RenderPose> previousBasis, currentBasis, frameBasis;

    private record Basis<T>(T pose, Vec position, Quat rotation) {
        static <T> Basis<T> of(T pose, Vec p, Quat q) {
            if (p == null || q == null || !Double.isFinite(p.x()) || !Double.isFinite(p.y())
                    || !Double.isFinite(p.z())) return null;
            try {
                return new Basis<>(pose, p, q.normalized());
            } catch (IllegalArgumentException invalidRotation) {
                return null;
            }
        }

        // Quat.rotate with an already normalized rotation, preserving its arithmetic order.
        Vec3 transform(Vec3 v, boolean inverse, boolean point) {
            Vec p = position;
            double x = v.x, y = v.y, z = v.z;
            if (point && inverse) {
                x -= p.x();
                y -= p.y();
                z -= p.z();
            }
            double a = inverse ? -rotation.x() : rotation.x();
            double b = inverse ? -rotation.y() : rotation.y();
            double c = inverse ? -rotation.z() : rotation.z();
            double tx = (b * z - c * y) * 2;
            double ty = (c * x - a * z) * 2;
            double tz = (a * y - b * x) * 2;
            x = x + tx * rotation.w() + (b * tz - c * ty);
            y = y + ty * rotation.w() + (c * tx - a * tz);
            z = z + tz * rotation.w() + (a * ty - b * tx);
            if (point && !inverse) return new Vec3(p.x() + x, p.y() + y, p.z() + z);
            return new Vec3(x, y, z);
        }
    }

    private Basis<RenderPose> clientBasis(float fraction) {
        UUID id = hexieCarriageId().orElse(null);
        if (id == null) return null;
        RenderPose pose = NeoForgeConsistClientBridge.interpolatedRenderPose(id, fraction).orElse(null);
        if (pose == null) return null;
        Basis<RenderPose> basis = fraction == 0 ? previousBasis : fraction == 1 ? currentBasis : frameBasis;
        if (basis != null && basis.pose() == pose) return basis;
        var q = pose.rotation();
        basis = Basis.of(pose, pose.translation(), new Quat(q.x(), q.y(), q.z(), q.w()));
        if (fraction == 0) previousBasis = basis;
        else if (fraction == 1) currentBasis = basis;
        else frameBasis = basis;
        return basis;
    }

    private Basis<?> basis(float partialTicks, boolean previous) {
        if (level().isClientSide()) return clientBasis(previous ? 0 : partialTicks);
        return previous ? previousServer : currentServer;
    }

    @Override
    public Vec3 applyRotation(Vec3 direction, float partialTicks) {
        var pose = basis(partialTicks, false);
        return pose == null ? super.applyRotation(direction, partialTicks) : pose.transform(direction, false, false);
    }

    @Override
    public Vec3 reverseRotation(Vec3 direction, float partialTicks) {
        var pose = basis(partialTicks, false);
        return pose == null ? super.reverseRotation(direction, partialTicks) : pose.transform(direction, true, false);
    }

    @Override
    public Vec3 toGlobalVector(Vec3 localVec, float partialTicks) {
        return toGlobalVector(localVec, partialTicks, false);
    }

    @Override
    public Vec3 toGlobalVector(Vec3 localVec, float partialTicks, boolean prevAnchor) {
        var pose = basis(partialTicks, prevAnchor);
        return pose == null ? super.toGlobalVector(localVec, partialTicks, prevAnchor)
                : pose.transform(localVec, false, true);
    }

    @Override
    public Vec3 toLocalVector(Vec3 globalVec, float partialTicks) {
        return toLocalVector(globalVec, partialTicks, false);
    }

    @Override
    public Vec3 toLocalVector(Vec3 globalVec, float partialTicks, boolean prevAnchor) {
        var pose = basis(partialTicks, prevAnchor);
        return pose == null ? super.toLocalVector(globalVec, partialTicks, prevAnchor)
                : pose.transform(globalVec, true, true);
    }

    @Override
    public void setBlock(BlockPos pos, StructureBlockInfo info) {
        super.setBlock(pos, info);
        if (!level().isClientSide && getContraption() instanceof ShadowCarriageContraption shadow) {
            shadow.recordChange(pos, info);
        }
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

    private void releaseControls() {
        entityData.get(CONTROLS_POS).ifPresent(this::stopControlling);
        releaseRemote();
    }

    @Override
    public void remove(RemovalReason reason) {
        if (!isRemoved() && level() instanceof ServerLevel) releaseControls();
        if (isRemoved() || !(level() instanceof ServerLevel server)
                || !(getContraption() instanceof ShadowCarriageContraption shadow)) {
            super.remove(reason);
            return;
        }
        // A menu bound to an old handler must not survive a rebind of the same contraption.
        shadow.closeStorageMenus();
        super.remove(reason); // Create runs stopMoving here. Flush after the actors have stopped.
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || getCarriage() == null || getCarriage().storage == null) return;
        hexieCarriageId().flatMap(sim.consists()::blockSpace).ifPresent(space -> {
            if (shadow.syncChangedBlocks(space)) NeoForgeHexieServerState.markSavedDirty();
            shadow.syncCargoBackToBlockSpace(server, space, getCarriage().storage, true);
        });
    }

    @Override
    protected void writeAdditional(CompoundTag compound, net.minecraft.core.HolderLookup.Provider registries, boolean spawnPacket) {
        super.writeAdditional(compound, registries, spawnPacket);
        hexieCarriageId().ifPresent(id -> compound.putUUID("HeXieCarriageId", id));
        if (localAssembly) compound.putBoolean("HeXieLocalAssembly", true);
    }

    @Override
    protected void readAdditional(CompoundTag compound, boolean spawnData) {
        localAssembly = compound.getBoolean("HeXieLocalAssembly");
        super.readAdditional(compound, spawnData);
        // Servers predating the bounds fix still send the unpadded subset of managed blocks.
        Contraption loaded = getContraption();
        if (level().isClientSide() && loaded != null && loaded.bounds != null) {
            loaded.bounds = ShadowRenderBounds.forCreate(loaded.bounds);
        }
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
