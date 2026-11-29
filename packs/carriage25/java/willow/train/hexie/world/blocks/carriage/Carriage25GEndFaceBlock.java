package willow.train.hexie.world.blocks.carriage;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.CarriageBoardItemView;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.ColoredBrushView;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.CouplerAdapterItemView;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;
import willow.train.hexie.bridge.vehicle.CouplingBridge;
import willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceEditor;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceView;
import willow.train.hexie.core.api.interaction.BlockControlContext;
import willow.train.hexie.core.api.interaction.BlockControlHit;
import willow.train.hexie.core.api.interaction.HexieWrenchable;
import willow.train.hexie.core.api.vehicle.Point3;
import willow.train.hexie.core.util.BlockRotation;
import willow.train.hexie.world.blocks.coupler.AbstractCouplerBlock;
import willow.train.hexie.world.blocks.parts.ModelRenderBounds;
import willow.train.hexie.world.collision.PlayerCollisionShell;
import willow.train.hexie.world.collision.PlayerCollisionShells;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/**
 * 25G passenger coach DC600V end face: central floor owner cell, switchable AC/non-AC
 * roof shroud & drain pipes, swingable outward end door, deformable bellows, Janney coupler,
 * and automatic coupled inter-car cables & brake air hose.
 */
public final class Carriage25GEndFaceBlock extends AbstractCouplerBlock
        implements HexieWrenchable, PlayerCollisionShell, ModelRenderBounds, Carriage25EndFaceView {
    public enum Variant implements StringRepresentable {
        AC("ac"),
        NO_AC("no_ac");

        private final String serialized;

        Variant(String serialized) { this.serialized = serialized; }

        @Override public String getSerializedName() { return serialized; }

        public Component displayName() {
            return Component.translatable("block.hexie.carriage25g_endface_dc600.variant." + serialized);
        }
    }

    public static final MapCodec<Carriage25GEndFaceBlock> CODEC = simpleCodec(Carriage25GEndFaceBlock::new);
    public static final EnumProperty<Variant> VARIANT = EnumProperty.create("variant", Variant.class);
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final String COUPLER_MODEL = "railways:knuckle";

    // Authoring coordinates in north-facing block space (x = 0.5 + x_bb/16, y = 1 + y_bb/16, z = 0.5 + z_bb/16).
    public static final double COUPLER_PIVOT_X = 0.5;
    public static final double COUPLER_PIVOT_Y = 0.6265625;
    public static final double COUPLER_PIVOT_Z = 0.0515625;
    public static final double BELLOWS_SIDE_BASE_Z = -0.3125;
    public static final double BELLOWS_BOTTOM_BASE_Z = -0.0625;
    public static final double BELLOWS_FRONT_Z = -0.540625;
    public static final double BELLOWS_TOP_FRONT_Z = -0.546875;
    public static final double BELLOWS_MAX_REACH_Z = -0.665625;
    public static final double BELLOWS_SIDE_MAX_THICKNESS = BELLOWS_SIDE_BASE_Z - BELLOWS_MAX_REACH_Z;
    public static final double BELLOWS_BOTTOM_MAX_THICKNESS = BELLOWS_BOTTOM_BASE_Z - BELLOWS_MAX_REACH_Z;
    public static final double DOOR_HINGE_X = 0.95;
    public static final double DOOR_HINGE_Z = -0.1640625;
    public static final float DOOR_OPEN_ANGLE = -90f;

    private static final CouplingBridge.CouplingEndpointAxisView AXIS =
            HexieBridges.coupling().createCouplingEndpointAxis(0, COUPLER_PIVOT_Z - 0.5);
    private static final Point3 CONTACT = new Point3(0, 0.62541 - 0.5, -1.10);
    private static final VoxelShape FLOOR_SHAPE = Block.box(0, 11, 0, 16, 16, 16);
    private static final AABB FLOOR_BOX_NORTH = new AABB(0, 0.6875, 0, 1, 1, 1);
    private static final AABB COUPLER_BOX_NORTH = new AABB(0.28, 0.48, -0.72, 0.72, 0.78, 0.14);
    private static final AABB DOOR_LEAF_NORTH = new AABB(0.05, 1.0, -0.1640625, 0.95, 3.0, -0.0390625);
    private static final AABB WALL_LEFT_NORTH = new AABB(0.95, 0.60, -0.18, 2.0525, 3.685, 0.072);
    private static final AABB WALL_RIGHT_NORTH = new AABB(-1.0525, 0.60, -0.10, 0.05, 3.685, 0.072);
    private static final AABB CONTROL_BOUNDS_NORTH = new AABB(-1.06, 0.45, -1.10, 2.06, 3.70, 1.0);
    private static final AABB RENDER_BOUNDS_NORTH = new AABB(-1.10, -0.10, -1.10, 2.10, 4.18, 1.05);

    private static final Map<Direction, List<AABB>> SHELL_CLOSED_AC = buildPlayerBoxes(false, true);
    private static final Map<Direction, List<AABB>> SHELL_OPEN_AC = buildPlayerBoxes(true, true);
    private static final Map<Direction, List<AABB>> SHELL_CLOSED_NO_AC = buildPlayerBoxes(false, false);
    private static final Map<Direction, List<AABB>> SHELL_OPEN_NO_AC = buildPlayerBoxes(true, false);

    static {
        PlayerCollisionShells.register(Carriage25GEndFaceBlock::worldPlayerCollisions);
    }

    public Carriage25GEndFaceBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState()
                .setValue(VARIANT, Variant.AC)
                .setValue(OPEN, false));
    }

    @Override protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(VARIANT, OPEN);
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection();
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override public VoxelShape couplerShape(BlockState state) { return FLOOR_SHAPE; }

    @Override public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return FLOOR_SHAPE;
    }

    @Override public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return FLOOR_SHAPE;
    }

    @Override public String model() { return COUPLER_MODEL; }
    @Override public CouplingBridge.CouplingEndpointAxisView axis() { return AXIS; }
    @Override public Point3 start() { return new Point3(0, CONTACT.y(), BELLOWS_MAX_REACH_Z - 0.5); }
    @Override public Point3 complete() { return CONTACT; }
    @Override public double maxExtension() { return 2 * (BELLOWS_FRONT_Z - BELLOWS_MAX_REACH_Z); }

    @Override public BlockState carriageRenderState(BlockState state, boolean shiftedBase) {
        return state.setValue(ASSEMBLED, true);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        if (type != BlockEntitiesInit.COUPLER.get()) return null;
        return (world, pos, blockState, entity) -> ((CouplerBlockEntityView) entity).tickCoverAnimation();
    }

    @Override public AABB modelRenderBounds(BlockState state) {
        return renderBounds(state.getValue(FACING));
    }

    public static AABB renderBounds(Direction facing) {
        return BlockRotation.rotate(RENDER_BOUNDS_NORTH, facing);
    }

    @Override public List<AABB> playerCollisionBoxes(BlockState state) {
        Direction facing = state.getValue(FACING);
        boolean open = state.getValue(OPEN);
        boolean ac = state.getValue(VARIANT) == Variant.AC;
        if (ac) return open ? SHELL_OPEN_AC.get(facing) : SHELL_CLOSED_AC.get(facing);
        return open ? SHELL_OPEN_NO_AC.get(facing) : SHELL_CLOSED_NO_AC.get(facing);
    }

    // --- Carriage25EndFaceView / CouplerInteractionFilter ---

    @Override public boolean showHarmonyWrenchTooltip() { return true; }

    @Override public BlockState toggleVariant(BlockState state) {
        return state.cycle(VARIANT);
    }

    @Override public void showVariant(Player player, BlockState state) {
        if (!player.level().isClientSide) {
            player.displayClientMessage(Component.translatable("block.hexie.carriage25g_endface_dc600.variant.changed",
                    state.getValue(VARIANT).displayName()), true);
        }
    }

    @Override public String variantPropertyName() { return VARIANT.getName(); }

    @Override public String variantSerializedName(BlockState state) {
        return state.getValue(VARIANT).getSerializedName();
    }

    @Override public BlockState toggleDoor(BlockState state) { return state.cycle(OPEN); }

    @Override public boolean isDoorOpen(BlockState state) { return state.getValue(OPEN); }

    @Override public boolean isDoorHit(BlockState state, float progress, Vec3 localFrom, Vec3 localTo, BlockPos pos) {
        Vec3 relFrom = localFrom.subtract(pos.getX(), pos.getY(), pos.getZ());
        Vec3 relTo = localTo.subtract(pos.getX(), pos.getY(), pos.getZ());
        Direction facing = state.getValue(FACING);
        var doorHit = clipDoorLocal(facing, progress, relFrom, relTo);
        if (doorHit == null) return false;
        var couplerHit = clipCouplerOrFloorLocal(facing, relFrom, relTo);
        return couplerHit == null || relFrom.distanceToSqr(doorHit.point) <= relFrom.distanceToSqr(couplerHit.point);
    }

    @Override public boolean bypassCouplerInteraction(BlockState state, boolean holdingHarmonyWrench,
                                                      boolean holdingBrush, boolean holdingAdapter, float coverProgress,
                                                      Vec3 localFrom, Vec3 localTo, BlockPos pos) {
        if (holdingHarmonyWrench || holdingBrush) return true;
        if (holdingAdapter) return false;
        if (isDoorHit(state, coverProgress, localFrom, localTo, pos)) return true;
        Vec3 relFrom = localFrom.subtract(pos.getX(), pos.getY(), pos.getZ());
        Vec3 relTo = localTo.subtract(pos.getX(), pos.getY(), pos.getZ());
        return clipCouplerOrFloorLocal(state.getValue(FACING), relFrom, relTo) == null;
    }

    // --- BlockControlHost / NativeControlSurfaceView overrides for extended door, wall & coupler picking ---

    @Override public AABB controlBounds(BlockState state) {
        return BlockRotation.rotate(CONTROL_BOUNDS_NORTH, state.getValue(FACING));
    }

    @Override public BlockControlHit pickControl(BlockControlContext target, Vec3 from, Vec3 to) {
        BlockState state = target.state();
        BlockPos pos = target.position();
        Direction facing = state.getValue(FACING);
        float progress = target.blocks().getBlockEntity(pos) instanceof CouplerBlockEntityView coupler
                ? coupler.coverProgress(target.partialTick())
                : (state.getValue(OPEN) ? 1f : 0f);
        Vec3 relFrom = from.subtract(pos.getX(), pos.getY(), pos.getZ());
        Vec3 relTo = to.subtract(pos.getX(), pos.getY(), pos.getZ());

        LocalHit doorHit = clipDoorLocal(facing, progress, relFrom, relTo);
        LocalHit couplerHit = clipCouplerOrFloorLocal(facing, relFrom, relTo);
        LocalHit wallHit = clipWallLocal(facing, relFrom, relTo);

        LocalHit best = null;
        var control = HexieBridges.interaction().nativeControlSurfaceControl().couplerHead();
        double bestDist = Double.POSITIVE_INFINITY;
        if (doorHit != null) {
            best = doorHit;
            bestDist = relFrom.distanceToSqr(doorHit.point);
            control = HexieBridges.interaction().nativeControlSurfaceControl().door();
        }
        if (couplerHit != null && relFrom.distanceToSqr(couplerHit.point) < bestDist) {
            best = couplerHit;
            bestDist = relFrom.distanceToSqr(couplerHit.point);
            control = HexieBridges.interaction().nativeControlSurfaceControl().couplerHead();
        }
        if (wallHit != null && relFrom.distanceToSqr(wallHit.point) < bestDist) {
            best = wallHit;
            control = HexieBridges.interaction().nativeControlSurfaceControl().couplerBody();
        }
        if (best == null) return null;
        Vec3 worldPoint = best.point.add(pos.getX(), pos.getY(), pos.getZ());
        return new BlockControlHit(control, new BlockHitResult(worldPoint, best.face, pos, false));
    }

    // --- World Interaction ---

    @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                                        BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.getItem() instanceof CarriageBoardItemView) {
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        ItemStack tool = stack;
        if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND) tool = player.getOffhandItem();
        if (tool.getItem() instanceof FloorSwitcherItemView && !player.isShiftKeyDown()) {
            if (!canEdit(player, level, pos, hit, tool)) return ItemInteractionResult.FAIL;
            BlockState next = toggleVariant(state);
            if (!level.isClientSide) {
                if (!level.setBlock(pos, next, Block.UPDATE_ALL)) return ItemInteractionResult.FAIL;
                showVariant(player, next);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if (tool.getItem() instanceof ColoredBrushView && !player.isShiftKeyDown()) {
            if (!canEdit(player, level, pos, hit, tool)) return ItemInteractionResult.FAIL;
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
                Carriage25EndFaceMarkings initial = level.getBlockEntity(pos) instanceof CouplerBlockEntityView coupler
                        ? Carriage25EndFaceMarkings.fromTag(coupler.endFaceMarkings())
                        : Carriage25EndFaceMarkings.DEFAULT;
                Carriage25EndFaceEditor.open(
                        serverPlayer,
                        initial,
                        p -> !p.isSpectator() && p.mayBuild() && p.level() == level
                                && level.getBlockState(pos).is(this)
                                && pos.distToCenterSqr(p.position()) <= 64.0,
                        (sp, updated) -> {
                            if (level.getBlockEntity(pos) instanceof CouplerBlockEntityView coupler) {
                                coupler.setEndFaceMarkings(updated.toTag());
                            }
                        });
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if (stack.getItem() instanceof CouplerAdapterItemView || player.isShiftKeyDown()) {
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }
        if (hit.getLocation().y - pos.getY() >= 0.98) {
            if (!canEdit(player, level, pos, hit, stack)) return ItemInteractionResult.FAIL;
            toggleDoorInWorld(state, level, pos, player);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        if (player.isShiftKeyDown()
                || player.getOffhandItem().getItem() instanceof FloorSwitcherItemView
                || player.getOffhandItem().getItem() instanceof ColoredBrushView) {
            return super.useWithoutItem(state, level, pos, player, hit);
        }
        if (!canEdit(player, level, pos, hit, ItemStack.EMPTY)) return InteractionResult.FAIL;
        toggleDoorInWorld(state, level, pos, player);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private void toggleDoorInWorld(BlockState state, Level level, BlockPos pos, Player player) {
        BlockState next = toggleDoor(state);
        if (!level.isClientSide && level.setBlock(pos, next, Block.UPDATE_ALL)) {
            boolean open = next.getValue(OPEN);
            level.playSound(null, pos, open ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                    SoundSource.BLOCKS, 1f, 1f);
            level.gameEvent(player, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        }
    }

    private static boolean canEdit(Player player, Level level, BlockPos pos, BlockHitResult hit, ItemStack stack) {
        return !player.isSpectator() && player.mayBuild() && player.level() == level
                && level.mayInteract(player, pos) && player.mayUseItemAt(pos, hit.getDirection(), stack);
    }

    // --- Raycasting helpers ---

    private record LocalHit(Vec3 point, Direction face) {}

    private static Direction inverseFacing(Direction facing) {
        return switch (facing) {
            case EAST -> Direction.WEST;
            case WEST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            default -> Direction.NORTH;
        };
    }

    private static Vec3 rotateY(Vec3 p, double hingeX, double hingeZ, double radians) {
        double dx = p.x - hingeX;
        double dz = p.z - hingeZ;
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        // Right-handed rotation around +Y: x' = dx*cos + dz*sin, z' = -dx*sin + dz*cos
        return new Vec3(hingeX + dx * cos + dz * sin, p.y, hingeZ - dx * sin + dz * cos);
    }

    private static Direction rotateFace(Direction face, Direction facing) {
        if (face.getAxis() == Direction.Axis.Y) return face;
        return switch (facing) {
            case EAST -> face.getClockWise();
            case SOUTH -> face.getOpposite();
            case WEST -> face.getCounterClockWise();
            default -> face;
        };
    }

    private static LocalHit clipDoorLocal(Direction facing, float progress, Vec3 relFrom, Vec3 relTo) {
        Direction inv = inverseFacing(facing);
        Vec3 northFrom = BlockRotation.rotate(relFrom, inv);
        Vec3 northTo = BlockRotation.rotate(relTo, inv);
        double rad = Math.toRadians(DOOR_OPEN_ANGLE * Mth.clamp(progress, 0f, 1f));
        // Transform ray into the door's unrotated (closed) frame by rotating by -rad.
        Vec3 doorFrom = rotateY(northFrom, DOOR_HINGE_X, DOOR_HINGE_Z, -rad);
        Vec3 doorTo = rotateY(northTo, DOOR_HINGE_X, DOOR_HINGE_Z, -rad);
        BlockHitResult hit = AABB.clip(List.of(DOOR_LEAF_NORTH), doorFrom, doorTo, BlockPos.ZERO);
        if (hit == null) return null;
        Vec3 northPoint = rotateY(hit.getLocation(), DOOR_HINGE_X, DOOR_HINGE_Z, rad);
        Vec3 localPoint = BlockRotation.rotate(northPoint, facing);
        return new LocalHit(localPoint, rotateFace(hit.getDirection(), facing));
    }

    private static LocalHit clipCouplerOrFloorLocal(Direction facing, Vec3 relFrom, Vec3 relTo) {
        Direction inv = inverseFacing(facing);
        Vec3 northFrom = BlockRotation.rotate(relFrom, inv);
        Vec3 northTo = BlockRotation.rotate(relTo, inv);
        BlockHitResult hit = AABB.clip(List.of(FLOOR_BOX_NORTH, COUPLER_BOX_NORTH), northFrom, northTo, BlockPos.ZERO);
        if (hit == null) return null;
        return new LocalHit(BlockRotation.rotate(hit.getLocation(), facing), rotateFace(hit.getDirection(), facing));
    }

    private static LocalHit clipWallLocal(Direction facing, Vec3 relFrom, Vec3 relTo) {
        Direction inv = inverseFacing(facing);
        Vec3 northFrom = BlockRotation.rotate(relFrom, inv);
        Vec3 northTo = BlockRotation.rotate(relTo, inv);
        BlockHitResult hit = AABB.clip(List.of(WALL_LEFT_NORTH, WALL_RIGHT_NORTH), northFrom, northTo, BlockPos.ZERO);
        if (hit == null) return null;
        return new LocalHit(BlockRotation.rotate(hit.getLocation(), facing), rotateFace(hit.getDirection(), facing));
    }

    // --- Collision shell generation & world provider ---

    private static Map<Direction, List<AABB>> buildPlayerBoxes(boolean doorOpen, boolean ac) {
        List<AABB> north = new ArrayList<>();
        // Left & right end-wall halves outside doorway [0.05, 0.95]
        north.add(new AABB(-1.0525, 0.60, -0.055, 0.05, 3.685, 0.072));
        north.add(new AABB(0.95, 0.60, -0.055, 2.0525, 3.685, 0.072));
        // Upper lintel above doorway [3.0, 3.685]
        north.add(new AABB(0.05, 3.0, -0.38, 0.95, 3.685, 0.072));
        // Gangway side posts flanking the doorway
        north.add(new AABB(-0.14, 0.96, -0.375, 0.05, 3.0, -0.05));
        north.add(new AABB(0.95, 1.0, -0.375, 1.14, 3.0, -0.05));
        // Gangway floor threshold so players walk across smoothly between coupled cars
        north.add(new AABB(-0.0625, 0.6875, -0.545, 1.0625, 1.0, 0.0));
        // Non-AC full roof cap
        if (!ac) {
            north.add(new AABB(-0.865, 3.685, -0.055, 1.865, 4.135, 0.0));
        }
        // Closed door leaf blocks the doorway
        if (!doorOpen) {
            north.add(DOOR_LEAF_NORTH);
        }
        Map<Direction, List<AABB>> result = new EnumMap<>(Direction.class);
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            result.put(dir, north.stream().map(b -> BlockRotation.rotate(b, dir)).toList());
        }
        return Map.copyOf(result);
    }

    private static List<VoxelShape> worldPlayerCollisions(BlockGetter world, AABB query) {
        List<VoxelShape> result = new ArrayList<>();
        int minX = Mth.floor(query.minX) - 2;
        int maxX = Mth.floor(query.maxX) + 2;
        int minY = Mth.floor(query.minY) - 4;
        int maxY = Mth.floor(query.maxY);
        int minZ = Mth.floor(query.minZ) - 2;
        int maxZ = Mth.floor(query.maxZ) + 2;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    BlockState state = world.getBlockState(cursor);
                    if (!(state.getBlock() instanceof Carriage25GEndFaceBlock endFace)) continue;
                    for (AABB local : endFace.playerCollisionBoxes(state)) {
                        AABB shifted = local.move(x, y, z);
                        if (shifted.intersects(query)) result.add(Shapes.create(shifted));
                    }
                }
            }
        }
        return result;
    }
}
