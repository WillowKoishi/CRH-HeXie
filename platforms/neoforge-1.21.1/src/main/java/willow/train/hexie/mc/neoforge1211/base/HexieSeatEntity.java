package willow.train.hexie.mc.neoforge1211.base;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.player.ServerCarriagePlayerTracker;
import willow.train.hexie.consist.sync.CarriagePlayerProtocol;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Single native MC 1.21.1 seat entity delegating rider placement and dismount resolution to Z0
 * {@link SeatDismountSolver} and server carriage mount/dismount handoffs to
 * {@link ServerCarriagePlayerTracker}.
 *
 * <p>Always invisible, zero-gravity, and no-physics; spawns at {@code cell.y + 0.0} and positions
 * riders at {@code seatY + eyeHeightOffset - passenger.getEyeHeight()}. All synced seat/cab/carriage
 * fields are persisted cleanly across chunk reloads.</p>
 */
public final class HexieSeatEntity extends Entity {
    public static final double DEFAULT_SEAT_EYE_HEIGHT = SeatDismountSolver.EYE_HEIGHT;

    private static final String TAG_ANCHOR_X = "SeatAnchorX";
    private static final String TAG_ANCHOR_Y = "SeatAnchorY";
    private static final String TAG_ANCHOR_Z = "SeatAnchorZ";
    private static final String TAG_EYE_OFFSET = "SeatEyeOffset";
    private static final String TAG_CAB_MODE = "SeatCabMode";
    private static final String TAG_SIMPLE_MODE = "SeatSimpleMode";
    private static final String TAG_HAS_CONSOLE_POS = "SeatHasConsolePos";
    private static final String TAG_CONSOLE_POS = "SeatConsolePos";
    private static final String TAG_TRAIN_ID = "AttachedTrainId";
    private static final String TAG_CARRIAGE_ID = "AttachedCarriageId";
    private static final String TAG_LOCAL_X = "AttachedLocalX";
    private static final String TAG_LOCAL_Y = "AttachedLocalY";
    private static final String TAG_LOCAL_Z = "AttachedLocalZ";
    private static final String TAG_SEAT_SLOT = "SeatSlot";

    private static final EntityDataAccessor<Float> DATA_EYE_HEIGHT_OFFSET =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> DATA_CAB_MODE =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_SIMPLE_MODE =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_HAS_CONSOLE_POS =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<BlockPos> DATA_CONSOLE_POS =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<String> DATA_TRAIN_ID =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_CARRIAGE_ID =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> DATA_HAS_LOCAL_POS =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Vector3f> DATA_LOCAL_POS =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Integer> DATA_SEAT_SLOT =
            SynchedEntityData.defineId(HexieSeatEntity.class, EntityDataSerializers.INT);

    /**
     * Server-side carriage seat lifecycle hook installed by {@code ServerCarriagePlayerManager}
     * to forward mount/dismount transitions into {@link ServerCarriagePlayerTracker} and arm
     * {@code awaitingCarriageDismount} on seat exit.
     */
    public interface ServerSeatLifecycleHook {
        default void onPlayerMountedCarriageSeat(
                ServerPlayer player,
                HexieSeatEntity seat,
                ServerCarriagePlayerTracker.SeatedAttachment attachment) {}

        void onPlayerDismountedCarriageSeat(
                ServerPlayer player,
                HexieSeatEntity seat,
                UUID carriageId,
                UUID trainId,
                Vec safeLocalFeetHint);
    }

    private static final ServerSeatLifecycleHook NOOP_SERVER_HOOK =
            (player, seat, carriageId, trainId, safeLocalFeetHint) -> {};

    /** Dedicated-server-safe client resolvers installed by {@code ClientCarriagePhysicsController}. */
    private static volatile BiFunction<UUID, Float, Optional<Pose>> clientCarriagePoseResolver =
            (id, pt) -> Optional.empty();
    private static volatile Function<UUID, Optional<CarriageCollisionVolume>> clientCarriageVolumeResolver =
            id -> Optional.empty();
    private static volatile Function<UUID, Optional<BlockSpace>> clientCarriageSpaceResolver =
            id -> Optional.empty();
    private static volatile ServerSeatLifecycleHook serverSeatLifecycleHook = NOOP_SERVER_HOOK;

    public static void setClientCarriagePoseResolver(BiFunction<UUID, Float, Optional<Pose>> resolver) {
        clientCarriagePoseResolver = resolver == null ? (id, pt) -> Optional.empty() : resolver;
    }

    public static void setClientCarriageVolumeResolver(Function<UUID, Optional<CarriageCollisionVolume>> resolver) {
        clientCarriageVolumeResolver = resolver == null ? id -> Optional.empty() : resolver;
    }

    public static void setClientCarriageSpaceResolver(Function<UUID, Optional<BlockSpace>> resolver) {
        clientCarriageSpaceResolver = resolver == null ? id -> Optional.empty() : resolver;
    }

    public static void setServerSeatLifecycleHook(ServerSeatLifecycleHook hook) {
        serverSeatLifecycleHook = hook == null ? NOOP_SERVER_HOOK : hook;
    }

    /**
     * Directly binds a {@link ServerCarriagePlayerTracker} so server mount/dismount events detach
     * standing state and arm {@code awaitingCarriageDismount} without an intermediate custom hook.
     */
    public static void bindServerCarriagePlayerTracker(
            ServerCarriagePlayerTracker tracker, LongSupplier serverTickSupplier) {
        if (tracker == null) {
            serverSeatLifecycleHook = NOOP_SERVER_HOOK;
            return;
        }
        LongSupplier ticks = serverTickSupplier != null ? serverTickSupplier : () -> 0L;
        serverSeatLifecycleHook = new ServerSeatLifecycleHook() {
            @Override
            public void onPlayerMountedCarriageSeat(
                    ServerPlayer player,
                    HexieSeatEntity seat,
                    ServerCarriagePlayerTracker.SeatedAttachment attachment) {
                Vec worldPos = new Vec(player.getX(), player.getY(), player.getZ());
                ServerCarriagePlayerTracker.WorldPoseSnapshot pose =
                        CarriagePlayerProtocol.isFinite(worldPos)
                                && Float.isFinite(player.getYRot())
                                && Float.isFinite(player.getXRot())
                                ? new ServerCarriagePlayerTracker.WorldPoseSnapshot(
                                        worldPos, player.getYRot(), player.getXRot())
                                : null;
                tracker.onPlayerMountedSeat(player.getUUID(), attachment, pose, ticks.getAsLong());
            }

            @Override
            public void onPlayerDismountedCarriageSeat(
                    ServerPlayer player,
                    HexieSeatEntity seat,
                    UUID carriageId,
                    UUID trainId,
                    Vec safeLocalFeetHint) {
                tracker.onPlayerDismountedSeat(
                        player.getUUID(),
                        carriageId,
                        trainId,
                        player.serverLevel().dimension().location().toString(),
                        safeLocalFeetHint,
                        ticks.getAsLong());
            }
        };
    }

    // Server-precision backing fields synchronized with SynchedEntityData and persisted in NBT.
    private BlockPos anchorPos;
    private double eyeHeightOffset = DEFAULT_SEAT_EYE_HEIGHT;
    private boolean cabMode;
    private boolean simpleMode;
    private BlockPos consolePos;
    private UUID attachedTrainId;
    private UUID attachedCarriageId;
    private Vec attachedLocalPos;
    private int seatSlot;

    // Transient server-side cache passing removePassenger()'s SeatDismountSolver result to getDismountLocationForPassenger().
    private UUID pendingServerDismountPassengerId;
    private Vec pendingServerDismountLocalFeet;

    public HexieSeatEntity(EntityType<? extends HexieSeatEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        setNoGravity(true);
        setInvisible(true);
    }

    public HexieSeatEntity(Level level) {
        this(NeoForgeBaseRegistries.SEAT_ENTITY.get(), level);
    }

    /** Keep the occupied slot on its block when a structure is assembled or placed back in the world. */
    public void moveBlockAnchor(BlockPos anchor) {
        FreePlaceNbtCodec.moveSeatAnchor(this, anchor);
        setSeatAnchor(anchor, eyeHeightOffset);
    }

    public void moveCabConsole(BlockPos destination) {
        this.consolePos = destination.immutable();
        this.entityData.set(DATA_CONSOLE_POS, this.consolePos);
    }

    public void setSeatAnchor(BlockPos anchorPos, double eyeHeightOffset) {
        this.anchorPos = anchorPos == null ? null : anchorPos.immutable();
        double safeEye = Double.isFinite(eyeHeightOffset) ? eyeHeightOffset : DEFAULT_SEAT_EYE_HEIGHT;
        this.eyeHeightOffset = safeEye;
        this.entityData.set(DATA_EYE_HEIGHT_OFFSET, (float) safeEye);
    }

    public void setSeatAnchor(BlockPos anchorPos, double eyeHeightOffset, int seatSlot) {
        setSeatAnchor(anchorPos, eyeHeightOffset);
        this.seatSlot = Math.max(0, seatSlot);
        this.entityData.set(DATA_SEAT_SLOT, this.seatSlot);
    }

    public double eyeHeightOffset() {
        double value = level().isClientSide ? this.entityData.get(DATA_EYE_HEIGHT_OFFSET) : this.eyeHeightOffset;
        return Double.isFinite(value) ? value : DEFAULT_SEAT_EYE_HEIGHT;
    }

    public void bindCab(UUID trainId, UUID carriageId, BlockPos consolePos, boolean simple) {
        this.attachedTrainId = normalizeUuid(trainId);
        this.attachedCarriageId = normalizeUuid(carriageId);
        if (this.attachedCarriageId == null) {
            clearLocalPosSynced();
        }
        this.entityData.set(DATA_TRAIN_ID, this.attachedTrainId == null ? "" : this.attachedTrainId.toString());
        this.entityData.set(DATA_CARRIAGE_ID, this.attachedCarriageId == null ? "" : this.attachedCarriageId.toString());
        setConsoleBinding(true, consolePos, simple);
    }

    private void setConsoleBinding(boolean isCab, BlockPos consoleCell, boolean simple) {
        this.cabMode = isCab;
        this.simpleMode = isCab && simple;
        this.consolePos = (isCab && consoleCell != null) ? consoleCell.immutable() : null;
        this.entityData.set(DATA_CAB_MODE, this.cabMode);
        this.entityData.set(DATA_SIMPLE_MODE, this.simpleMode);
        this.entityData.set(DATA_HAS_CONSOLE_POS, this.consolePos != null);
        this.entityData.set(DATA_CONSOLE_POS, this.consolePos == null ? BlockPos.ZERO : this.consolePos);
    }

    /** Binds this seat (passenger or cab) to a carriage-local point so it tracks moving carriages. */
    public void bindToCarriage(UUID trainId, UUID carriageId, Vec localSeatPos,
                               boolean isCab, BlockPos consoleCell, boolean simple) {
        this.attachedTrainId = normalizeUuid(trainId);
        this.attachedCarriageId = normalizeUuid(carriageId);
        this.attachedLocalPos = CarriagePlayerProtocol.isFinite(localSeatPos) ? localSeatPos : null;
        this.entityData.set(DATA_TRAIN_ID, this.attachedTrainId == null ? "" : this.attachedTrainId.toString());
        this.entityData.set(DATA_CARRIAGE_ID, this.attachedCarriageId == null ? "" : this.attachedCarriageId.toString());
        setConsoleBinding(isCab, consoleCell, simple);
        if (this.attachedLocalPos != null) {
            this.entityData.set(DATA_HAS_LOCAL_POS, true);
            this.entityData.set(DATA_LOCAL_POS, new Vector3f(
                    (float) this.attachedLocalPos.x(),
                    (float) this.attachedLocalPos.y(),
                    (float) this.attachedLocalPos.z()));
        } else {
            this.entityData.set(DATA_HAS_LOCAL_POS, false);
            this.entityData.set(DATA_LOCAL_POS, new Vector3f());
        }
        if (!level().isClientSide && getFirstPassenger() instanceof ServerPlayer sp) {
            notifyServerMounted(sp);
        }
    }

    /** Applies a Z0 {@link SeatDismountSolver.SeatMountSpec} onto this static or running-carriage seat. */
    public void applyMountSpec(UUID trainId, UUID carriageId, BlockPos seatCell,
                               SeatDismountSolver.SeatMountSpec spec) {
        Objects.requireNonNull(spec, "spec");
        setSeatAnchor(seatCell, spec.eyeHeightOffset(), spec.slotIndex());
        BlockPos console = spec.consoleCellOptional().map(NeoForgeLevelBlockSpace::toBlockPos).orElse(null);
        UUID validCarriageId = normalizeUuid(carriageId);
        if (validCarriageId != null) {
            bindToCarriage(trainId, validCarriageId, spec.localEntityFeet(), spec.isCab(), console, spec.simpleMode());
        } else if (spec.isCab()) {
            bindCab(null, null, console, spec.simpleMode());
        }
    }

    public boolean isCabSeat() {
        return this.entityData.get(DATA_CAB_MODE);
    }

    public boolean isSimpleCab() {
        return this.entityData.get(DATA_SIMPLE_MODE);
    }

    public void setSimpleCab(boolean simple) {
        this.simpleMode = simple;
        this.entityData.set(DATA_SIMPLE_MODE, simple);
    }

    public BlockPos cabConsolePos() {
        return this.entityData.get(DATA_CONSOLE_POS);
    }

    public Optional<BlockPos> consolePosOptional() {
        if (!level().isClientSide && this.consolePos != null) {
            return Optional.of(this.consolePos);
        }
        return this.entityData.get(DATA_HAS_CONSOLE_POS)
                ? Optional.of(this.entityData.get(DATA_CONSOLE_POS))
                : Optional.empty();
    }

    public Optional<Cell> consoleCellOptional() {
        return consolePosOptional().map(NeoForgeLevelBlockSpace::toCell);
    }

    public int seatSlot() {
        return this.entityData.get(DATA_SEAT_SLOT);
    }

    public Optional<UUID> cabTrainId() {
        return attachedTrainId != null ? Optional.of(attachedTrainId) : parseUuid(this.entityData.get(DATA_TRAIN_ID));
    }

    public Optional<UUID> cabCarriageId() {
        return attachedCarriageId != null
                ? Optional.of(attachedCarriageId)
                : parseUuid(this.entityData.get(DATA_CARRIAGE_ID));
    }

    public Optional<UUID> attachedCarriageId() {
        return cabCarriageId();
    }

    public Optional<Vec> attachedLocalPos() {
        if (attachedLocalPos != null) {
            return Optional.of(attachedLocalPos);
        }
        if (this.entityData.get(DATA_HAS_LOCAL_POS)) {
            Vector3f v = this.entityData.get(DATA_LOCAL_POS);
            if (v != null && Float.isFinite(v.x) && Float.isFinite(v.y) && Float.isFinite(v.z)) {
                return Optional.of(new Vec(v.x, v.y, v.z));
            }
        }
        return Optional.empty();
    }

    /** Builds a pure-Java {@link ServerCarriagePlayerTracker.SeatedAttachment} snapshot for carriage persistence/sync. */
    public Optional<ServerCarriagePlayerTracker.SeatedAttachment> toSeatedAttachment(String dimensionId) {
        Optional<UUID> cidOpt = attachedCarriageId();
        Optional<Vec> localOpt = attachedLocalPos();
        if (cidOpt.isEmpty() || CarriagePlayerProtocol.isNilUuid(cidOpt.get())
                || localOpt.isEmpty() || !CarriagePlayerProtocol.isFinite(localOpt.get())) {
            return Optional.empty();
        }
        Vec local = localOpt.get();
        Cell seatCell = resolveCarriageSeatCell(local);
        if (seatCell == null) {
            seatCell = new Cell(
                    (int) Math.floor(local.x()),
                    (int) Math.floor(local.y() + 1.0e-4),
                    (int) Math.floor(local.z()));
        }
        return Optional.of(new ServerCarriagePlayerTracker.SeatedAttachment(
                cidOpt.get(),
                cabTrainId().orElse(null),
                dimensionId,
                local,
                seatCell,
                seatSlot(),
                consoleCellOptional(),
                isCabSeat(),
                isSimpleCab(),
                eyeHeightOffset()));
    }

    /** Computes exact sub-tick interpolated world seat position on the client. */
    public Optional<Vec3> interpolatedSeatWorldPos(float partialTick) {
        Optional<UUID> cidOpt = attachedCarriageId();
        Optional<Vec> localOpt = attachedLocalPos();
        if (cidOpt.isEmpty() || localOpt.isEmpty()) return Optional.empty();
        Optional<Pose> poseOpt = clientCarriagePoseResolver.apply(cidOpt.get(), partialTick);
        if (poseOpt.isEmpty()) return Optional.empty();
        Vec w = transformLocal(poseOpt.get(), localOpt.get());
        return CarriagePlayerProtocol.isFinite(w) ? Optional.of(new Vec3(w.x(), w.y(), w.z())) : Optional.empty();
    }

    /** Computes exact sub-tick interpolated world rider feet position for rendering and camera alignment. */
    public Optional<Vec3> interpolatedRiderFeetPos(Entity passenger, float partialTick) {
        if (passenger == null) return Optional.empty();
        return interpolatedSeatWorldPos(partialTick).map(seatPos -> {
            Vec feet = SeatDismountSolver.riderFeetPosition(
                    new Vec(seatPos.x, seatPos.y, seatPos.z), eyeHeightOffset(), passenger.getEyeHeight());
            return new Vec3(feet.x(), feet.y(), feet.z());
        });
    }

    public BlockPos seatAnchor() {
        if (anchorPos != null) return anchorPos;
        BlockPos tagged = FreePlaceNbtCodec.readSeatAnchor(this);
        if (tagged != null) {
            this.anchorPos = tagged.immutable();
            return this.anchorPos;
        }
        return blockPosition();
    }

    @Override
    protected void positionRider(Entity passenger, MoveFunction move) {
        if (!hasPassenger(passenger)) return;
        Vec seatPos = new Vec(getX(), getY(), getZ());
        if (!CarriagePlayerProtocol.isFinite(seatPos)) return;
        Vec feet = SeatDismountSolver.riderFeetPosition(seatPos, eyeHeightOffset(), passenger.getEyeHeight());
        move.accept(passenger, feet.x(), feet.y(), feet.z());
    }

    @Override
    protected void addPassenger(Entity passenger) {
        super.addPassenger(passenger);
        if (!level().isClientSide && passenger instanceof ServerPlayer sp) {
            notifyServerMounted(sp);
        }
    }

    @Override
    protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        if (level().isClientSide || !(passenger instanceof ServerPlayer player)) {
            return;
        }
        Optional<UUID> cidOpt = attachedCarriageId();
        if (cidOpt.isEmpty()) {
            return;
        }
        UUID carriageId = cidOpt.get();
        boolean eligible = player.isAlive()
                && !player.isRemoved()
                && player.connection != null
                && player.connection.isAcceptingMessages()
                && !player.hasDisconnected();
        if (!eligible) {
            clearPendingServerDismount();
            return;
        }
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) {
            clearPendingServerDismount();
            return;
        }
        var spaceOpt = sim.consists().blockSpace(carriageId);
        if (spaceOpt.isEmpty()) {
            clearPendingServerDismount();
            return;
        }
        Vec localSeatPos = resolveServerLocalSeatPos(sim, carriageId);
        if (localSeatPos == null) {
            clearPendingServerDismount();
            return;
        }
        // Server dismounts use the block space directly, without baking the carriage collision mesh.
        Vec safeLocalFeet = SeatDismountSolver.resolveSafeDismountLocalFeet(
                spaceOpt.get(),
                null,
                resolveCarriageSeatCell(localSeatPos),
                consoleCellOptional(),
                localSeatPos,
                player.getBbWidth(),
                player.getBbHeight());
        this.pendingServerDismountPassengerId = player.getUUID();
        this.pendingServerDismountLocalFeet = safeLocalFeet;
        UUID trainId = cabTrainId().orElseGet(() -> resolveLiveTrainId(sim, carriageId));
        serverSeatLifecycleHook.onPlayerDismountedCarriageSeat(
                player, this, carriageId, trainId, safeLocalFeet);
    }

    /**
     * Resolves the safe standing feet coordinates for {@code passenger} via {@link SeatDismountSolver}:
     * carriage-local coordinates when attached to a carriage, or world coordinates for static seats.
     */
    public Vec resolveSafeDismountLocalFeet(LivingEntity passenger) {
        double width = passenger != null ? passenger.getBbWidth() : SeatDismountSolver.DEFAULT_PLAYER_WIDTH;
        double height = passenger != null ? passenger.getBbHeight() : SeatDismountSolver.DEFAULT_PLAYER_HEIGHT;
        Optional<UUID> cidOpt = attachedCarriageId();
        if (cidOpt.isPresent()) {
            UUID cid = cidOpt.get();
            if (!level().isClientSide) {
                TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
                BlockSpace space = sim != null ? sim.consists().blockSpace(cid).orElse(null) : null;
                Vec localPos = resolveServerLocalSeatPos(sim, cid);
                if (localPos != null) {
                    return SeatDismountSolver.resolveSafeDismountLocalFeet(
                            space, null, resolveCarriageSeatCell(localPos),
                            consoleCellOptional(), localPos, width, height);
                }
            } else {
                Optional<Vec> localOpt = attachedLocalPos();
                if (localOpt.isPresent()) {
                    Vec localPos = localOpt.get();
                    BlockSpace clientSpace = clientCarriageSpaceResolver.apply(cid).orElse(null);
                    CarriageCollisionVolume clientVol = clientCarriageVolumeResolver.apply(cid).orElse(null);
                    return SeatDismountSolver.resolveSafeDismountLocalFeet(
                            clientSpace, clientVol, resolveCarriageSeatCell(localPos),
                            consoleCellOptional(), localPos, width, height);
                }
            }
        }
        BlockPos anchor = seatAnchor();
        Cell seatCell = NeoForgeLevelBlockSpace.toCell(anchor);
        Vec seatPos = new Vec(getX(), getY(), getZ());
        BlockSpace worldSpace = isDismountRegionLoaded(level(), anchor)
                ? new NeoForgeLevelBlockSpace(level()) : null;
        return SeatDismountSolver.resolveSafeDismountLocalFeet(
                worldSpace, null, seatCell, consoleCellOptional(), seatPos, width, height);
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        Optional<UUID> cidOpt = attachedCarriageId();
        if (cidOpt.isPresent()) {
            UUID cid = cidOpt.get();
            if (!level().isClientSide) {
                Vec safeLocal;
                if (passenger != null
                        && passenger.getUUID().equals(pendingServerDismountPassengerId)
                        && pendingServerDismountLocalFeet != null) {
                    safeLocal = pendingServerDismountLocalFeet;
                    clearPendingServerDismount();
                } else {
                    safeLocal = resolveSafeDismountLocalFeet(passenger);
                }
                TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
                if (sim != null) {
                    Optional<SupportFrame> frameOpt = sim.currentSupportFrame(cid);
                    if (frameOpt.isPresent()) {
                        Vec world = frameOpt.get().world(safeLocal);
                        if (CarriagePlayerProtocol.isFinite(world)) {
                            return new Vec3(world.x(), world.y(), world.z());
                        }
                    }
                    var spaceOpt = sim.consists().blockSpace(cid);
                    if (spaceOpt.isPresent()) {
                        Vec world = transformLocal(spaceOpt.get().worldPose(), safeLocal);
                        if (CarriagePlayerProtocol.isFinite(world)) {
                            return new Vec3(world.x(), world.y(), world.z());
                        }
                    }
                }
            } else if (attachedLocalPos().isPresent()) {
                Vec safeLocal = resolveSafeDismountLocalFeet(passenger);
                Optional<Pose> poseOpt = clientCarriagePoseResolver.apply(cid, 1.0f);
                if (poseOpt.isPresent()) {
                    Vec world = transformLocal(poseOpt.get(), safeLocal);
                    if (CarriagePlayerProtocol.isFinite(world)) {
                        return new Vec3(world.x(), world.y(), world.z());
                    }
                }
            }
            return new Vec3(getX(), getY() + SeatDismountSolver.PASSENGER_FALLBACK_Y_OFFSET, getZ());
        }
        Vec safeWorld = resolveSafeDismountLocalFeet(passenger);
        return new Vec3(safeWorld.x(), safeWorld.y(), safeWorld.z());
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            Optional<UUID> cidOpt = attachedCarriageId();
            Optional<Vec> localOpt = attachedLocalPos();
            if (cidOpt.isPresent() && localOpt.isPresent()) {
                Optional<Pose> prevPose = clientCarriagePoseResolver.apply(cidOpt.get(), 0.0f);
                Optional<Pose> currPose = clientCarriagePoseResolver.apply(cidOpt.get(), 1.0f);
                if (currPose.isPresent()) {
                    Vec w1 = transformLocal(currPose.get(), localOpt.get());
                    if (CarriagePlayerProtocol.isFinite(w1)) {
                        if (prevPose.isPresent()) {
                            Vec w0 = transformLocal(prevPose.get(), localOpt.get());
                            if (CarriagePlayerProtocol.isFinite(w0)) {
                                this.xo = this.xOld = w0.x();
                                this.yo = this.yOld = w0.y();
                                this.zo = this.zOld = w0.z();
                            }
                        }
                        setPos(w1.x(), w1.y(), w1.z());
                        for (Entity passenger : getPassengers()) {
                            positionRider(passenger);
                        }
                    }
                }
            }
            return;
        }
        if (!isVehicle()) {
            discard();
            return;
        }
        Optional<UUID> cidOpt = attachedCarriageId();
        Optional<Vec> localOpt = attachedLocalPos();
        if (cidOpt.isPresent()) {
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            if (sim == null) {
                discard();
                return;
            }
            var spaceOpt = sim.consists().blockSpace(cidOpt.get());
            if (spaceOpt.isEmpty()) {
                discard();
                return;
            }
            if (localOpt.isPresent()) {
                Vec worldPos = transformLocal(spaceOpt.get().worldPose(), localOpt.get());
                if (CarriagePlayerProtocol.isFinite(worldPos)) {
                    setPos(worldPos.x(), worldPos.y(), worldPos.z());
                }
            }
            return;
        }
        BlockPos fpAnchor = FreePlaceNbtCodec.readSeatAnchor(this);
        if (fpAnchor != null) {
            if (!(level().getBlockEntity(fpAnchor) instanceof FreePlaceBlockEntity)) {
                discard();
            }
            return;
        }
        BlockPos anchor = seatAnchor();
        if (level().isEmptyBlock(anchor)) {
            discard();
        }
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_EYE_HEIGHT_OFFSET, (float) DEFAULT_SEAT_EYE_HEIGHT);
        builder.define(DATA_CAB_MODE, false);
        builder.define(DATA_SIMPLE_MODE, false);
        builder.define(DATA_HAS_CONSOLE_POS, false);
        builder.define(DATA_CONSOLE_POS, BlockPos.ZERO);
        builder.define(DATA_TRAIN_ID, "");
        builder.define(DATA_CARRIAGE_ID, "");
        builder.define(DATA_HAS_LOCAL_POS, false);
        builder.define(DATA_LOCAL_POS, new Vector3f());
        builder.define(DATA_SEAT_SLOT, 0);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        if (tag.contains(TAG_ANCHOR_X) && tag.contains(TAG_ANCHOR_Y) && tag.contains(TAG_ANCHOR_Z)) {
            this.anchorPos = new BlockPos(tag.getInt(TAG_ANCHOR_X), tag.getInt(TAG_ANCHOR_Y), tag.getInt(TAG_ANCHOR_Z));
        } else {
            this.anchorPos = null;
        }

        double readEye = tag.contains(TAG_EYE_OFFSET) ? tag.getDouble(TAG_EYE_OFFSET) : DEFAULT_SEAT_EYE_HEIGHT;
        this.eyeHeightOffset = Double.isFinite(readEye) ? readEye : DEFAULT_SEAT_EYE_HEIGHT;
        this.entityData.set(DATA_EYE_HEIGHT_OFFSET, (float) this.eyeHeightOffset);

        this.cabMode = tag.getBoolean(TAG_CAB_MODE);
        this.simpleMode = this.cabMode && tag.getBoolean(TAG_SIMPLE_MODE);
        this.entityData.set(DATA_CAB_MODE, this.cabMode);
        this.entityData.set(DATA_SIMPLE_MODE, this.simpleMode);

        boolean hasConsole = tag.contains(TAG_HAS_CONSOLE_POS)
                ? (tag.getBoolean(TAG_HAS_CONSOLE_POS) && tag.contains(TAG_CONSOLE_POS))
                : (this.cabMode && tag.contains(TAG_CONSOLE_POS));
        if (hasConsole) {
            this.consolePos = BlockPos.of(tag.getLong(TAG_CONSOLE_POS));
            this.entityData.set(DATA_HAS_CONSOLE_POS, true);
            this.entityData.set(DATA_CONSOLE_POS, this.consolePos);
        } else {
            this.consolePos = null;
            this.entityData.set(DATA_HAS_CONSOLE_POS, false);
            this.entityData.set(DATA_CONSOLE_POS, BlockPos.ZERO);
        }

        this.attachedTrainId = tag.contains(TAG_TRAIN_ID) ? parseUuid(tag.getString(TAG_TRAIN_ID)).orElse(null) : null;
        this.entityData.set(DATA_TRAIN_ID, this.attachedTrainId == null ? "" : this.attachedTrainId.toString());

        this.attachedCarriageId = tag.contains(TAG_CARRIAGE_ID)
                ? parseUuid(tag.getString(TAG_CARRIAGE_ID)).orElse(null) : null;
        this.entityData.set(DATA_CARRIAGE_ID, this.attachedCarriageId == null ? "" : this.attachedCarriageId.toString());

        if (tag.contains(TAG_LOCAL_X) && tag.contains(TAG_LOCAL_Y) && tag.contains(TAG_LOCAL_Z)) {
            Vec readLocal = new Vec(tag.getDouble(TAG_LOCAL_X), tag.getDouble(TAG_LOCAL_Y), tag.getDouble(TAG_LOCAL_Z));
            if (CarriagePlayerProtocol.isFinite(readLocal)) {
                this.attachedLocalPos = readLocal;
                this.entityData.set(DATA_HAS_LOCAL_POS, true);
                this.entityData.set(DATA_LOCAL_POS, new Vector3f(
                        (float) readLocal.x(), (float) readLocal.y(), (float) readLocal.z()));
            } else {
                clearLocalPosSynced();
            }
        } else {
            clearLocalPosSynced();
        }

        this.seatSlot = Math.max(0, tag.getInt(TAG_SEAT_SLOT));
        this.entityData.set(DATA_SEAT_SLOT, this.seatSlot);

        this.noPhysics = true;
        setNoGravity(true);
        setInvisible(true);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (anchorPos != null) {
            tag.putInt(TAG_ANCHOR_X, anchorPos.getX());
            tag.putInt(TAG_ANCHOR_Y, anchorPos.getY());
            tag.putInt(TAG_ANCHOR_Z, anchorPos.getZ());
        }
        tag.putDouble(TAG_EYE_OFFSET, eyeHeightOffset());
        tag.putBoolean(TAG_CAB_MODE, isCabSeat());
        tag.putBoolean(TAG_SIMPLE_MODE, isSimpleCab());
        Optional<BlockPos> consoleOpt = consolePosOptional();
        tag.putBoolean(TAG_HAS_CONSOLE_POS, consoleOpt.isPresent());
        consoleOpt.ifPresent(pos -> tag.putLong(TAG_CONSOLE_POS, pos.asLong()));
        cabTrainId().ifPresent(id -> tag.putString(TAG_TRAIN_ID, id.toString()));
        attachedCarriageId().ifPresent(id -> tag.putString(TAG_CARRIAGE_ID, id.toString()));
        attachedLocalPos().ifPresent(local -> {
            tag.putDouble(TAG_LOCAL_X, local.x());
            tag.putDouble(TAG_LOCAL_Y, local.y());
            tag.putDouble(TAG_LOCAL_Z, local.z());
        });
        tag.putInt(TAG_SEAT_SLOT, seatSlot());
    }

    private void notifyServerMounted(ServerPlayer player) {
        toSeatedAttachment(player.serverLevel().dimension().location().toString())
                .ifPresent(att -> serverSeatLifecycleHook.onPlayerMountedCarriageSeat(player, this, att));
    }

    private void clearPendingServerDismount() {
        this.pendingServerDismountPassengerId = null;
        this.pendingServerDismountLocalFeet = null;
    }

    private void clearLocalPosSynced() {
        this.attachedLocalPos = null;
        this.entityData.set(DATA_HAS_LOCAL_POS, false);
        this.entityData.set(DATA_LOCAL_POS, new Vector3f());
    }

    private Vec resolveServerLocalSeatPos(TrainSimulationWorld sim, UUID carriageId) {
        Optional<Vec> localOpt = attachedLocalPos();
        if (localOpt.isPresent()) {
            return localOpt.get();
        }
        if (sim != null) {
            Optional<SupportFrame> frameOpt = sim.currentSupportFrame(carriageId);
            if (frameOpt.isPresent()) {
                Vec derived = frameOpt.get().local(new Vec(getX(), getY(), getZ()));
                if (CarriagePlayerProtocol.isFinite(derived)) {
                    return derived;
                }
            }
        }
        return null;
    }

    private Cell resolveCarriageSeatCell(Vec localPos) {
        if (anchorPos == null || localPos == null) {
            return null;
        }
        Cell candidate = NeoForgeLevelBlockSpace.toCell(anchorPos);
        if (consoleCellOptional().filter(candidate::equals).isPresent()) return null;
        // Free-place offsets apply independently on each axis. The rotated seat itself can
        // extend a little farther than the offset box. Still reject legacy world anchors.
        double dx = beyondOffset(candidate.x(), localPos.x());
        double dy = beyondOffset(candidate.y(), localPos.y());
        double dz = beyondOffset(candidate.z(), localPos.z());
        return dx * dx + dy * dy + dz * dz <= 0.5 ? candidate : null;
    }

    private static double beyondOffset(int coordinate, double position) {
        return Math.max(0, Math.abs(coordinate + 0.5 - position) - FreePlaceCellData.MAX_OFFSET);
    }

    private static UUID resolveLiveTrainId(TrainSimulationWorld sim, UUID carriageId) {
        return sim == null ? null : sim.consists().consistOfCarriage(carriageId).map(ConsistTopology::trainId).orElse(null);
    }

    private static Vec transformLocal(Pose pose, Vec local) {
        return pose.position().add(pose.rotation().rotate(local));
    }

    private static boolean isDismountRegionLoaded(Level level, BlockPos center) {
        if (level == null || center == null) return false;
        int minCx = (center.getX() - 1) >> 4;
        int maxCx = (center.getX() + 1) >> 4;
        int minCz = (center.getZ() - 1) >> 4;
        int maxCz = (center.getZ() + 1) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static UUID normalizeUuid(UUID id) {
        return (id == null || CarriagePlayerProtocol.isNilUuid(id)) ? null : id;
    }

    private static Optional<UUID> parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        try {
            UUID parsed = UUID.fromString(raw);
            return CarriagePlayerProtocol.isNilUuid(parsed) ? Optional.empty() : Optional.of(parsed);
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
