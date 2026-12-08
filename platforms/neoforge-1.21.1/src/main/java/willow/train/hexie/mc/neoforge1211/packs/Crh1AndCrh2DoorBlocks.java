package willow.train.hexie.mc.neoforge1211.packs;

import com.mojang.serialization.MapCodec;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorEntity;
import willow.train.hexie.mc.neoforge1211.carbody.DoorModelLocations;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartMemberBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.packs.crh1a.Crh1aPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchItem;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 adapters for CRH1A and CRH2A animated EMU door blocks delegating 100% of geometry,
 * kinematics, slide/plug offsets, and click-side hinge rules to pure-Java {@code :core}
 * {@link EmuDoorKinematics} via {@link PackCollisionShapes}.
 */
public final class Crh1AndCrh2DoorBlocks {
    private Crh1AndCrh2DoorBlocks() {}

    /**
     * Right-column member block for {@link Crh1DoorBlock} matching original {@code CRH1DoorMemberBlock}:
     * resolves exact column-1 outline/collision shapes via {@link EmuDoorKinematics} and forwards
     * redstone updates to the owning lower root door.
     */
    public static final class Crh1DoorMemberBlock extends PartMemberBlock implements PartStructure {
        public Crh1DoorMemberBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        public boolean isPartMember() {
            return true;
        }

        @Override
        public BlockPos partRoot(BlockGetter world, BlockPos pos, BlockState state) {
            return PartMemberBlock.owner(pos, state);
        }

        @Override
        public Map<BlockPos, BlockState> partCells(BlockGetter world, BlockPos root, BlockState state) {
            BlockState owner = world.getBlockState(root);
            return owner.getBlock() instanceof Crh1DoorBlock door ? door.partCells(world, root, owner) : Map.of();
        }

        private VoxelShape resolveMemberShape(BlockState state, BlockGetter world, BlockPos pos, boolean collision) {
            var owner = PartStructures.resolve(world, pos, state);
            if (owner == null) return Shapes.empty();
            BlockPos source = pos.getY() > owner.pos().getY() ? owner.pos().above() : owner.pos();
            BlockState sourceState = world.getBlockState(source);
            if (!(sourceState.getBlock() instanceof Crh1DoorBlock door)) return Shapes.empty();
            return door.memberShape(sourceState, world, source, collision);
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return resolveMemberShape(state, world, pos, false);
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return resolveMemberShape(state, world, pos, true);
        }

        @Override
        protected void neighborChanged(BlockState state, Level world, BlockPos pos,
                                       Block block, BlockPos from, boolean moving) {
            if (world.isClientSide || moving || PartInstallation.mutating()) return;
            var owner = PartStructures.resolve(world, pos, state);
            if (owner != null && owner.state().getBlock() instanceof Crh1DoorBlock door) {
                door.handleRedstone(owner.state(), world, owner.pos());
            } else {
                world.scheduleTick(pos, this, 1);
            }
        }
    }

    /** Thin MC 1.21.1 adapter for CRH1A 2-column plug-sliding passenger door backed by {@link EmuDoorKinematics}. */
    public static final class Crh1DoorBlock extends CustomRenderedDoorBlock implements PartStructure {
        public static final MapCodec<Crh1DoorBlock> CODEC = simpleCodec(Crh1DoorBlock::new);
        public static final int ANIMATION_TICKS = EmuDoorKinematics.CRH1_ANIM_TICKS;

        private final VoxelShape[] interactions = new VoxelShape[16];
        private final VoxelShape[] outlines = new VoxelShape[32];
        private final VoxelShape[] collisionCells = new VoxelShape[64];
        private final VoxelShape[] memberOutlines = new VoxelShape[32];
        private final VoxelShape[] memberCollisions = new VoxelShape[32];

        public Crh1DoorBlock(BlockBehaviour.Properties properties) {
            super(properties.dynamicShape(), models("left"), models("right"), RenderShape.ENTITYBLOCK_ANIMATED, true);
        }

        private static DoorModelLocations models(String side) {
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(
                    HexieCore.MOD_ID, "block/crh1a/doors/crh1a_psg_door_" + side);
            return new DoorModelLocations(loc, loc);
        }

        @Override
        public MapCodec<? extends DoorBlock> codec() {
            return CODEC;
        }

        @Override
        public int animationDurationTicks() {
            return ANIMATION_TICKS;
        }

        public static BlockPos root(BlockState state, BlockPos pos) {
            return state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState state = super.getStateForPlacement(context);
            if (state == null) return null;
            Direction face = context.getClickedFace();
            Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite();
            Vec3 hit = context.getClickLocation();
            BlockPos pos = context.getClickedPos();
            boolean rightHinge = EmuDoorKinematics.isRightHingeForClick(
                    NeoForgeLevelBlockSpace.toFace(facing),
                    hit.x - pos.getX(),
                    hit.z - pos.getZ(),
                    true);
            return state.setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, rightHinge ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
        }

        public boolean fullyOpen(BlockState state, BlockGetter world, BlockPos pos) {
            if (!state.getValue(OPEN)) return false;
            BlockPos lower = root(state, pos);
            return world.getBlockEntity(lower) instanceof CustomRenderedDoorEntity door && door.progress() >= 1.0f;
        }

        private static int shapeKey(BlockState state, boolean open) {
            return state.getValue(DoorBlock.FACING).get2DDataValue() * 4
                    + (state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT ? 2 : 0)
                    + (open ? 1 : 0);
        }

        public VoxelShape interactionShape(BlockState state, boolean open) {
            int key = shapeKey(state, open);
            if (interactions[key] == null) {
                Face face = NeoForgeLevelBlockSpace.toFace(state.getValue(DoorBlock.FACING));
                boolean mirrored = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
                interactions[key] = PackCollisionShapes.toVoxelShape(
                        EmuDoorKinematics.crh1InteractionBoxes(face, mirrored, open));
            }
            return interactions[key];
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            boolean open = fullyOpen(state, world, pos);
            boolean upper = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER;
            int key = shapeKey(state, open) * 2 + (upper ? 1 : 0);
            if (outlines[key] == null) {
                Face face = NeoForgeLevelBlockSpace.toFace(state.getValue(DoorBlock.FACING));
                boolean mirrored = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
                outlines[key] = PackCollisionShapes.toVoxelShape(
                        EmuDoorKinematics.crh1HalfOutlineBoxes(face, mirrored, upper, open));
            }
            return outlines[key];
        }

        @Override
        protected VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return collisionCellShape(state, world, pos, 0);
        }

        public VoxelShape collisionCellShape(BlockState state, BlockGetter world, BlockPos pos, int column) {
            boolean open = fullyOpen(state, world, pos);
            boolean upper = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER;
            int cell = (shapeKey(state, open) * 2 + (upper ? 1 : 0)) * 2 + column;
            if (collisionCells[cell] == null) {
                Face face = NeoForgeLevelBlockSpace.toFace(state.getValue(DoorBlock.FACING));
                boolean mirrored = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
                collisionCells[cell] = PackCollisionShapes.toVoxelShape(
                        EmuDoorKinematics.crh1CollisionCellBoxes(column, face, mirrored, upper, open));
            }
            return collisionCells[cell];
        }

        VoxelShape memberShape(BlockState state, BlockGetter world, BlockPos pos, boolean collision) {
            boolean open = fullyOpen(state, world, pos);
            boolean upper = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER;
            int key = shapeKey(state, open) * 2 + (upper ? 1 : 0);
            VoxelShape[] cache = collision ? memberCollisions : memberOutlines;
            if (cache[key] == null) {
                Face face = NeoForgeLevelBlockSpace.toFace(state.getValue(DoorBlock.FACING));
                boolean mirrored = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
                cache[key] = PackCollisionShapes.toVoxelShape(collision
                        ? EmuDoorKinematics.crh1MemberCollisionBoxes(face, mirrored, upper, open)
                        : EmuDoorKinematics.crh1MemberOutlineBoxes(face, mirrored, upper, open));
            }
            return cache[key];
        }

        public AABB modelRenderBounds(BlockState state) {
            willow.train.hexie.base.spatial.model.AABB b = EmuDoorKinematics.crh1RenderBounds(
                    NeoForgeLevelBlockSpace.toFace(state.getValue(FACING)),
                    state.getValue(HALF) == DoubleBlockHalf.UPPER);
            return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
        }

        public AABB controlBounds(BlockState state) {
            willow.train.hexie.base.spatial.model.AABB b = EmuDoorKinematics.crh1ControlBounds(
                    NeoForgeLevelBlockSpace.toFace(state.getValue(FACING)),
                    state.getValue(HINGE) == DoorHingeSide.RIGHT,
                    state.getValue(HALF) == DoubleBlockHalf.UPPER);
            return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
        }

        @Override
        public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
            return root(state, pos);
        }

        @Override
        public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState state) {
            Map<BlockPos, BlockState> cells = new LinkedHashMap<>();
            BlockState lower = state.setValue(HALF, DoubleBlockHalf.LOWER);
            cells.put(root, lower);
            cells.put(root.above(), lower.setValue(HALF, DoubleBlockHalf.UPPER));
            BlockPos right = root.relative(lower.getValue(FACING).getClockWise());
            BlockState memberBase = Crh1aPackRegistries.CRH1A_PSG_DOOR_MEMBER.get().defaultBlockState();
            for (BlockPos memberPos : new BlockPos[]{right, right.above()}) {
                cells.put(memberPos, PartMemberBlock.withOwnerOffset(memberBase, root.subtract(memberPos)));
            }
            return cells;
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!moving && !state.is(next.getBlock())) {
                PartInstallation.removeOtherCells(level, pos, partCells(level, root(state, pos), state));
            }
            super.onRemove(state, level, pos, next, moving);
        }

        void handleRedstone(BlockState state, Level world, BlockPos pos) {
            BlockPos root = root(state, pos);
            BlockState owner = world.getBlockState(root);
            if (!owner.is(this)) return;
            if (world instanceof ServerLevel server) {
                willow.train.hexie.mc.neoforge1211.packs.migration.Crh1DoorRepair.schedule(server, root);
            }
            Map<BlockPos, BlockState> cells = partCells(world, root, owner);
            boolean powered = cells.keySet().stream().anyMatch(world::hasNeighborSignal);
            if (powered == owner.getValue(POWERED)) return;
            BlockState next = owner.setValue(POWERED, powered).setValue(OPEN, powered);
            if (!PartInstallation.install(world, partCells(world, root, next),
                    at -> cells.get(at) == world.getBlockState(at), at -> true)) return;
            if (owner.getValue(OPEN) != powered) {
                world.playSound(null, root, powered ? SoundEvents.IRON_DOOR_OPEN
                        : SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1.0f, 0.9f);
                world.gameEvent(null, powered ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, root);
            }
        }

        @Override
        protected void neighborChanged(BlockState state, Level world, BlockPos pos,
                                       Block changed, BlockPos from, boolean moving) {
            if (world.isClientSide || moving || PartInstallation.mutating()) return;
            handleRedstone(state, world, pos);
        }

        @Override
        protected void tick(BlockState state, ServerLevel world, BlockPos pos, RandomSource random) {
            if (willow.train.hexie.mc.neoforge1211.packs.migration.Crh1DoorRepair.repair(world, pos)
                    == willow.train.hexie.mc.neoforge1211.packs.migration.Crh1DoorRepair.Result.DEFERRED) {
                world.scheduleTick(pos, this, 20);
            }
        }
    }

    /** Thin compatibility forwarder to {@link willow.train.hexie.mc.neoforge1211.packs.migration.Crh1DoorRepair}. */
    public static final class Crh1DoorRepair {
        public enum Result { COMPLETE, REPAIRED, DEFERRED, BLOCKED, NOT_APPLICABLE }

        private Crh1DoorRepair() {}

        public static void registerEvents() {
            willow.train.hexie.mc.neoforge1211.packs.migration.Crh1DoorRepair.registerEvents();
        }

        public static void schedule(ServerLevel world, BlockPos root) {
            willow.train.hexie.mc.neoforge1211.packs.migration.Crh1DoorRepair.schedule(world, root);
        }

        public static Result repair(ServerLevel world, BlockPos root) {
            return Result.valueOf(
                    willow.train.hexie.mc.neoforge1211.packs.migration.Crh1DoorRepair.repair(world, root).name());
        }
    }

    /** Thin MC 1.21.1 adapter for CRH2A sliding passenger &amp; hinged cab doors backed by {@link EmuDoorKinematics}. */
    public static final class Crh2DoorBlock extends CustomRenderedDoorBlock {
        public static final int ANIMATION_TICKS = EmuDoorKinematics.CRH2_ANIM_TICKS;
        public static final double PASSENGER_OPENING_WIDTH = EmuDoorKinematics.CRH2_PASSENGER_OPENING_WIDTH;
        public static final double SLIDE_TRAVEL = EmuDoorKinematics.CRH2_SLIDE_TRAVEL;
        public static final double PASSENGER_OPEN_TRIGGER_EXTENSION = EmuDoorKinematics.CRH2_PASSENGER_OPEN_TRIGGER_EXTENSION;
        public static final double PASSENGER_HEIGHT = EmuDoorKinematics.CRH2_PASSENGER_HEIGHT;

        public enum Type {
            PASSENGER(EmuDoorKinematics.Crh2DoorType.PASSENGER),
            WIDE_PASSENGER(EmuDoorKinematics.Crh2DoorType.WIDE_PASSENGER),
            CAB(EmuDoorKinematics.Crh2DoorType.CAB);

            private final EmuDoorKinematics.Crh2DoorType coreType;

            Type(EmuDoorKinematics.Crh2DoorType coreType) {
                this.coreType = coreType;
            }

            public EmuDoorKinematics.Crh2DoorType coreType() { return coreType; }
            public String modelName() { return coreType.modelName(); }
            public double slideTravel() { return coreType.slideTravel(); }
        }

        private final Type doorType;
        private final VoxelShape[] closedCollisions = new VoxelShape[4];
        private final VoxelShape[] interactionShapes = new VoxelShape[24];
        private final VoxelShape[] halfInteractionShapes = new VoxelShape[48];

        public Crh2DoorBlock(BlockBehaviour.Properties properties, boolean passenger) {
            this(properties, passenger ? Type.PASSENGER : Type.CAB);
        }

        public Crh2DoorBlock(BlockBehaviour.Properties properties, Type doorType) {
            super(properties.dynamicShape(),
                    models(Objects.requireNonNull(doorType, "doorType"), "left"),
                    models(doorType, "right"),
                    RenderShape.ENTITYBLOCK_ANIMATED,
                    doorType.coreType().isSlideDoor());
            this.doorType = doorType;
        }

        public Type doorType() {
            return doorType;
        }

        @Override
        public int animationDurationTicks() {
            return doorType.coreType().animationDurationTicks();
        }

        @Override
        public boolean supportsPassengerFrame() {
            return doorType.coreType().supportsPassengerFrame();
        }

        public double slideTravel() {
            return doorType.slideTravel();
        }

        public double slideOffset(boolean mirrored, boolean reverse, float progress) {
            return EmuDoorKinematics.crh2SlideOffset(doorType.coreType(), mirrored, reverse, progress);
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level,
                                                  BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
            if (supportsPassengerFrame() && stack.getItem() instanceof HarmonyWrenchItem && !player.isShiftKeyDown()) {
                if (player.isSpectator() || !player.mayBuild()) {
                    return ItemInteractionResult.FAIL;
                }
                BlockPos lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
                if (!level.hasChunkAt(lower) || !level.getBlockState(lower).is(this)
                        || !(level.getBlockEntity(lower) instanceof CustomRenderedDoorEntity door)) {
                    return ItemInteractionResult.FAIL;
                }
                HarmonyWrenchItem.beginUsingDoor(player, hand, door);
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            BlockState state = super.getStateForPlacement(context);
            if (state == null) return null;
            Direction face = context.getClickedFace();
            Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection().getOpposite();
            Vec3 hit = context.getClickLocation();
            BlockPos pos = context.getClickedPos();
            boolean mirrored = EmuDoorKinematics.isRightHingeForClick(
                    NeoForgeLevelBlockSpace.toFace(facing),
                    hit.x - pos.getX(),
                    hit.z - pos.getZ(),
                    isSlideDoor());
            return state.setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, mirrored ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT);
        }

        public boolean fullyOpen(BlockState state, BlockGetter level, BlockPos pos) {
            if (!state.getValue(OPEN)) return false;
            BlockPos lower = state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
            return level.getBlockEntity(lower) instanceof CustomRenderedDoorEntity door && door.progress() >= 1.0f;
        }

        private static int interactionKey(BlockState state, boolean open, boolean reverse) {
            int pose = !open ? 0 : (reverse ? 2 : 1);
            return state.getValue(DoorBlock.FACING).get2DDataValue() * 6
                    + (state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT ? 3 : 0)
                    + pose;
        }

        public VoxelShape interactionShape(BlockState state, float endpoint, boolean reverse) {
            boolean effectiveReverse = reverse && doorType == Type.PASSENGER;
            boolean open = endpoint >= 1.0f;
            int key = interactionKey(state, open, effectiveReverse);
            if (interactionShapes[key] == null) {
                Face face = NeoForgeLevelBlockSpace.toFace(state.getValue(DoorBlock.FACING));
                boolean mirrored = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
                interactionShapes[key] = PackCollisionShapes.toVoxelShape(
                        EmuDoorKinematics.crh2InteractionBoxes(doorType.coreType(), face, mirrored, open, effectiveReverse));
            }
            return interactionShapes[key];
        }

        @Override
        protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            if (fullyOpen(state, level, pos)) return Shapes.empty();
            Direction facing = state.getValue(DoorBlock.FACING);
            int idx = facing.get2DDataValue();
            if (closedCollisions[idx] == null) {
                closedCollisions[idx] = PackCollisionShapes.toVoxelShape(EmuDoorKinematics.crh2DoorBoxes(
                        doorType.coreType(), NeoForgeLevelBlockSpace.toFace(facing),
                        false, false, false, false, true));
            }
            return closedCollisions[idx];
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            boolean upper = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER;
            BlockPos lower = upper ? pos.below() : pos;
            var entity = level.getBlockEntity(lower);
            float progress = entity instanceof CustomRenderedDoorEntity door
                    ? door.interactionProgress() : (state.getValue(DoorBlock.OPEN) ? 1.0f : 0.0f);
            boolean open = progress >= 1.0f;
            boolean reverse = entity instanceof CustomRenderedDoorEntity door
                    && door.hasReverseSlide()
                    && doorType == Type.PASSENGER;
            int hkey = interactionKey(state, open, reverse) * 2 + (upper ? 1 : 0);
            if (halfInteractionShapes[hkey] == null) {
                Face face = NeoForgeLevelBlockSpace.toFace(state.getValue(DoorBlock.FACING));
                boolean mirrored = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
                halfInteractionShapes[hkey] = PackCollisionShapes.toVoxelShape(
                        EmuDoorKinematics.crh2DoorBoxes(doorType.coreType(), face, mirrored, upper, open, reverse, false));
            }
            return halfInteractionShapes[hkey];
        }

        private static DoorModelLocations models(Type doorType, String side) {
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(
                    HexieCore.MOD_ID, "block/crh2a/doors/" + doorType.modelName() + "_" + side);
            return new DoorModelLocations(loc, loc);
        }
    }
}
