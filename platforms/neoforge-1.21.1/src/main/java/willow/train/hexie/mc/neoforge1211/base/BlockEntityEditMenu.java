package willow.train.hexie.mc.neoforge1211.base;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.signage.SignageProtocol;

/**
 * Shared server-validated editor container menu ({@code D3-16}) supporting BOTH static world
 * targets ({@link SignageProtocol.StaticTarget}) and live moving-carriage targets
 * ({@link SignageProtocol.MovingTarget}) with real-time reach &amp; permission validation.
 *
 * <p>Zero {@code CompoundTag} / SNBT sync: subclasses carry strong-typed initial state over
 * {@link RegistryFriendlyByteBuf} via {@link SignageProtocol}.
 */
public abstract class BlockEntityEditMenu<T> extends AbstractContainerMenu {
    /** Standard 8-block squared reach threshold matching original {@code BlockEntityEditMenu.java:69}. */
    public static final double DEFAULT_REACH_SQR = 64.0;

    /** Optional hook for custom moving-carriage commit/validation callbacks. */
    public interface MovingEditTarget {
        BlockEntity entity();
        boolean stillValid(Player player);
        boolean commit(Player player);
    }

    /** Framed {@link SignageProtocol} sync read from {@link RegistryFriendlyByteBuf}. */
    public record DecodedSync(BlockPos pos, byte[] protocolPayload) {
        public boolean hasProtocolPayload() {
            return protocolPayload != null && protocolPayload.length > 0;
        }
    }

    protected T target;
    private MovingEditTarget movingTarget;
    protected SignageProtocol.EditTarget editTargetId;
    protected boolean contentOnly;

    protected BlockEntityEditMenu(MenuType<?> type, int id, BlockEntity target, Class<T> targetType) {
        super(type, id);
        this.target = targetType.isInstance(target) ? targetType.cast(target) : null;
        this.editTargetId = target != null
                ? staticTarget(target.getBlockPos())
                : new SignageProtocol.StaticTarget(0, 0, 0);
        this.contentOnly = false;
    }

    protected BlockEntityEditMenu(MenuType<?> type, int id, SignageProtocol.EditTarget editTargetId,
                                  BlockEntity target, Class<T> targetType) {
        super(type, id);
        this.editTargetId = Objects.requireNonNull(editTargetId, "editTargetId");
        this.contentOnly = editTargetId.isMoving();
        this.target = (!this.contentOnly && targetType.isInstance(target)) ? targetType.cast(target) : null;
    }

    protected BlockEntityEditMenu(MenuType<?> type, int id, Inventory inventory,
                                  RegistryFriendlyByteBuf buf, Class<T> targetType) {
        super(type, id);
        BlockPos pos = buf.readBlockPos();
        if (buf.isReadable() && buf.readBoolean()) {
            UUID carriageId = buf.readUUID();
            this.editTargetId = new SignageProtocol.MovingTarget(carriageId, toCell(pos));
            this.contentOnly = true;
            this.target = null;
        } else {
            this.editTargetId = staticTarget(pos);
            this.contentOnly = false;
            BlockEntity be = inventory != null && inventory.player != null
                    ? inventory.player.level().getBlockEntity(pos) : null;
            this.target = targetType.isInstance(be) ? targetType.cast(be) : null;
        }
    }

    public final BlockEntity editTarget() {
        return target instanceof BlockEntity be ? be : null;
    }

    public final SignageProtocol.EditTarget targetRef() {
        return editTargetId;
    }

    public final BlockPos targetPos() {
        return editTargetId != null ? toBlockPos(editTargetId.cell()) : BlockPos.ZERO;
    }

    public final boolean isMoving() {
        return editTargetId != null && editTargetId.isMoving();
    }

    public final Optional<SignageProtocol.MovingTarget> movingTargetRef() {
        return editTargetId instanceof SignageProtocol.MovingTarget mt ? Optional.of(mt) : Optional.empty();
    }

    public final Optional<SignageProtocol.StaticTarget> staticTargetRef() {
        return editTargetId instanceof SignageProtocol.StaticTarget st ? Optional.of(st) : Optional.empty();
    }

    public final boolean contentOnly() {
        return contentOnly;
    }

    /** Authoritative {@code D3-16} target equality check for C2S packet handlers. */
    public final boolean matchesTarget(SignageProtocol.EditTarget packetTarget) {
        return editTargetId != null && editTargetId.equals(packetTarget);
    }

    /**
     * Authoritative {@code D3-16} container-session check delegating directly to
     * {@link SignageProtocol#validateContainerSession}.
     */
    public final boolean validateSession(Player player, int packetContainerId,
                                         SignageProtocol.EditTarget packetTarget) {
        return SignageProtocol.validateContainerSession(
                packetContainerId, this.containerId, stillValid(player), this.editTargetId, packetTarget);
    }

    public final void attachTarget(MovingEditTarget moving) {
        Objects.requireNonNull(moving, "moving");
        if (target != null && moving.entity() != null && moving.entity() != target) {
            throw new IllegalArgumentException("Editor target must be its captured entity");
        }
        this.movingTarget = moving;
        this.contentOnly = true;
    }

    public final boolean commitEdit(Player player) {
        return movingTarget != null && movingTarget.commit(player);
    }

    public static void writeProtocolSync(RegistryFriendlyByteBuf buf, SignageProtocol.EditTarget target,
                                         byte[] protocolPayload) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(protocolPayload, "protocolPayload");
        buf.writeBlockPos(toBlockPos(target.cell()));
        buf.writeByteArray(protocolPayload);
    }

    public static DecodedSync readProtocolSync(RegistryFriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        BlockPos pos = buf.readBlockPos();
        if (!buf.isReadable()) {
            return new DecodedSync(pos, null);
        }
        return new DecodedSync(pos, buf.readByteArray(SignageProtocol.MAX_PAYLOAD_BYTES));
    }

    public static <E> E resolveClientEntity(Inventory inventory, SignageProtocol.EditTarget target,
                                            Class<E> targetType) {
        if (inventory == null || inventory.player == null || target == null || target.isMoving()) {
            return null;
        }
        BlockEntity be = inventory.player.level().getBlockEntity(toBlockPos(target.cell()));
        return targetType.isInstance(be) ? targetType.cast(be) : null;
    }

    public static SignageProtocol.StaticTarget staticTarget(BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        return new SignageProtocol.StaticTarget(pos.getX(), pos.getY(), pos.getZ());
    }

    public static BlockPos toBlockPos(Cell cell) {
        Objects.requireNonNull(cell, "cell");
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }

    public static Cell toCell(BlockPos pos) {
        Objects.requireNonNull(pos, "pos");
        return new Cell(pos.getX(), pos.getY(), pos.getZ());
    }

    /** Resolves the live server {@link CarriageBlockSpace} iff the carriage exists in the player's dimension. */
    public static Optional<CarriageBlockSpace> resolveMovingSpace(Player player,
                                                                  SignageProtocol.MovingTarget moving) {
        if (player == null || moving == null || player.level().isClientSide) {
            return Optional.empty();
        }
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) {
            return Optional.empty();
        }
        Optional<ConsistTopology> topoOpt = sim.consists().consistOfCarriage(moving.carriageId());
        if (topoOpt.isEmpty()) {
            return Optional.empty();
        }
        String playerDim = player.level().dimension().location().toString();
        if (!topoOpt.get().dimensionId().equals(playerDim)) {
            return Optional.empty();
        }
        return sim.consists().blockSpace(moving.carriageId());
    }

    public static Vec cellWorldCenter(Pose carriagePose, Cell cell) {
        return carriagePose.transform(new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));
    }

    /** Transforms a world-space point into carriage-local space using the inverse rigid pose. */
    public static Vec worldToCarriageLocal(Pose carriagePose, Vec3 worldPoint) {
        Vec delta = new Vec(
                worldPoint.x - carriagePose.position().x(),
                worldPoint.y - carriagePose.position().y(),
                worldPoint.z - carriagePose.position().z());
        Quat q = carriagePose.rotation().normalized();
        Quat inv = new Quat(-q.x(), -q.y(), -q.z(), q.w());
        return inv.rotate(delta);
    }

    /** Exact squared Euclidean distance from {@code point} to {@code box} (0 if inside). */
    public static double distanceSqToAabb(Vec point, AABB box) {
        double dx = Math.max(box.minX() - point.x(), Math.max(0.0, point.x() - box.maxX()));
        double dy = Math.max(box.minY() - point.y(), Math.max(0.0, point.y() - box.maxY()));
        double dz = Math.max(box.minZ() - point.z(), Math.max(0.0, point.z() - box.maxZ()));
        return dx * dx + dy * dy + dz * dz;
    }

    /** Reconstructs an MC {@link BlockState} purely from {@link BlockStateData} properties (zero SNBT). */
    public static BlockState resolveBlockState(BlockStateData data) {
        if (data == null || data.isAir()) {
            return Blocks.AIR.defaultBlockState();
        }
        ResourceLocation rl = ResourceLocation.tryBuild(data.blockId().namespace(), data.blockId().path());
        if (rl == null || !BuiltInRegistries.BLOCK.containsKey(rl)) {
            return Blocks.AIR.defaultBlockState();
        }
        Block block = BuiltInRegistries.BLOCK.get(rl);
        BlockState state = block.defaultBlockState();
        for (Map.Entry<String, String> entry : data.properties().entrySet()) {
            Property<?> prop = block.getStateDefinition().getProperty(entry.getKey());
            if (prop != null) {
                state = applyProperty(state, prop, entry.getValue());
            }
        }
        return state;
    }

    public static Face resolveHorizontalFace(BlockStateData state) {
        if (state == null) return Face.NORTH;
        return switch (state.propertyOrDefault("facing", "north").toLowerCase(Locale.ROOT)) {
            case "east" -> Face.EAST;
            case "south" -> Face.SOUTH;
            case "west" -> Face.WEST;
            default -> Face.NORTH;
        };
    }

    private static <P extends Comparable<P>> BlockState applyProperty(BlockState state, Property<P> prop, String raw) {
        return prop.getValue(raw).map(v -> state.setValue(prop, v)).orElse(state);
    }

    /** Hook for subclasses to verify block identity and payload invariants on a live moving carriage cell. */
    protected boolean isMovingCellValid(CarriageBlockSpace space, Cell cell, BlockStateData state) {
        return !state.isAir();
    }

    /** Hook for subclasses with extended multi-block reach bounds (e.g., curved panels or nose shells). */
    protected boolean isMovingWithinReach(Player player, CarriageBlockSpace space, Cell cell, BlockStateData state) {
        Vec worldCenter = cellWorldCenter(space.worldPose(), cell);
        return player.distanceToSqr(worldCenter.x(), worldCenter.y(), worldCenter.z()) <= DEFAULT_REACH_SQR;
    }

    protected final boolean stillValidMoving(Player player, SignageProtocol.MovingTarget moving) {
        if (player == null || !player.mayBuild() || player.isSpectator()) {
            return false;
        }
        if (movingTarget != null) {
            return movingTarget.stillValid(player);
        }
        if (player.level().isClientSide) {
            return true;
        }
        Optional<CarriageBlockSpace> spaceOpt = resolveMovingSpace(player, moving);
        if (spaceOpt.isEmpty()) {
            return false;
        }
        CarriageBlockSpace space = spaceOpt.get();
        BlockStateData state = space.getBlock(moving.cell());
        if (state.isAir() || !isMovingCellValid(space, moving.cell(), state)) {
            return false;
        }
        return isMovingWithinReach(player, space, moving.cell(), state);
    }

    protected final boolean stillValidStatic(Player player) {
        BlockEntity be = editTarget();
        return be != null && !be.isRemoved()
                && be.getLevel() == player.level()
                && player.level().hasChunkAt(be.getBlockPos())
                && player.level().mayInteract(player, be.getBlockPos())
                && player.level().getBlockEntity(be.getBlockPos()) == be
                && player.distanceToSqr(Vec3.atCenterOf(be.getBlockPos())) <= DEFAULT_REACH_SQR;
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null || !player.mayBuild() || player.isSpectator()) {
            return false;
        }
        if (editTargetId instanceof SignageProtocol.MovingTarget moving) {
            return stillValidMoving(player, moving);
        }
        if (contentOnly) {
            return movingTarget != null && movingTarget.stillValid(player);
        }
        return stillValidStatic(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
