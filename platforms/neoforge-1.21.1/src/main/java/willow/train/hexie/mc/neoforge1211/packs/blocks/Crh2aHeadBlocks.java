package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog.HeadShellKind;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgePacksRegistries;
import willow.train.hexie.mc.neoforge1211.packs.crh2a.Crh2aPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberInteraction;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberMenu;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 45-part CRH2A EMU head block, BlockEntity, and integrated DT206 head-bogey
 * synergy helpers, delegating all layout math, bogey data normalization, head-number cleaning,
 * and NBT persistence to {@code :core} ({@link HeadLayoutMath}, {@link HeadCellData.Crh2Head},
 * {@link BogeyCellData}) and {@link BlockEntityPayloadCodec}.
 */
public final class Crh2aHeadBlocks {
    public static final String BOGEY_ENABLED_KEY = BlockEntityPayloadCodec.KEY_HEAD_BOGEY_ENABLED;
    public static final String BOGEY_DATA_KEY = BlockEntityPayloadCodec.KEY_BOGEY_DATA;
    public static final String PHYSICAL_BOGEY_DATA_KEY = "PhysicalBogeyData";

    /** Zero-dependency port implemented by SimuRail's {@code PhysicalHeadBogeyBlockEntity}. */
    public interface HeadController {
        BlockEntity asBlockEntity();
        void syncFromHead(Crh2aHeadBlockEntity head);
        CompoundTag safeSettings();
        default void beforeMove(BlockPos nextPos) {}
        default void afterMove() {}
    }

    private Crh2aHeadBlocks() {}

    /** Returns {@code true} if {@code state} is a {@link StandaloneBogeyBlock} flagged {@code head_mounted=true}. */
    public static boolean isHeadMountedBogey(BlockState state) {
        return state != null
                && state.getBlock() instanceof StandaloneBogeyBlock
                && state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                && state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED);
    }

    /** Exact integrated DT206 bogey mount cell ({@code part == 17}) for a CRH2A head root. */
    public static BlockPos bogeyMount(BlockPos root, Direction facing) {
        return root.offset(PackHeadCollisionGeometry.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, facing));
    }

    /** Logical DT206 head-mounted bogey blockstate for assembly/migration (never placed in world directly). */
    public static BlockState logicalHeadBogeyState(Direction facing) {
        Direction dir = facing != null && facing.getAxis().isHorizontal() ? facing : Direction.NORTH;
        return Crh2aPackRegistries.DT206_BOGEY.get().defaultBlockState()
                .setValue(StandaloneBogeyBlock.HORIZONTAL_AXIS, dir.getAxis())
                .setValue(StandaloneBogeyBlock.HEAD_MOUNTED, true);
    }

    /** Resolves a CRH2A head root, {@link HeadFloor45Block}, or {@code HEAD_MOUNTED} bogey at {@code part == 17}. */
    public static BlockPos owner(BlockGetter world, BlockPos pos) {
        if (world == null || pos == null) return null;
        if (world instanceof Level level && !level.hasChunkAt(pos)) return null;
        return owner(world, pos, world.getBlockState(pos));
    }

    /**
     * State-explicit owner resolver matching {@code PartStructures.OwnerResolver} for
     * {@link Crh2aHeadBlock}, {@link HeadFloor45Block}, and {@code HEAD_MOUNTED}
     * {@link StandaloneBogeyBlock} at {@link HeadLayoutMath#CRH2A_BOGEY_PART} ({@code P1-23}).
     */
    public static BlockPos owner(BlockGetter world, BlockPos pos, BlockState state) {
        if (world == null || pos == null || state == null) return null;
        if (state.getBlock() instanceof Crh2aHeadBlock) {
            return pos;
        }
        if (state.getBlock() instanceof HeadFloor45Block) {
            Direction facing = state.getValue(HeadFloor45Block.FACING);
            BlockPos root = pos.subtract(PackHeadCollisionGeometry.offset45(
                    state.getValue(HeadFloor45Block.PART), facing));
            if (world instanceof Level level && !level.hasChunkAt(root)) return null;
            BlockState rootState = world.getBlockState(root);
            return rootState.getBlock() instanceof Crh2aHeadBlock
                    && rootState.getValue(Crh2aHeadBlock.FACING) == facing ? root : null;
        }
        if (isHeadMountedBogey(state)) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos neighbour = pos.relative(dir);
                if (world instanceof Level level && !level.hasChunkAt(neighbour)) continue;
                BlockState part = world.getBlockState(neighbour);
                if (!(part.getBlock() instanceof HeadFloor45Block)) continue;
                BlockPos root = owner(world, neighbour, part);
                if (root != null && bogeyMount(root, part.getValue(HeadFloor45Block.FACING)).equals(pos)) {
                    return root;
                }
            }
        }
        return null;
    }

    /**
     * Synchronizes integrated head bogey availability when {@code part == 17} floor is checked.
     * Never auto-enables a default bogey on placement; disables any legacy integrated bogey if the
     * mount floor is missing or if a {@link BogeyAttachmentStore} attachment is bound at {@code mount}.
     */
    public static void refreshHeadBogey(Level level, BlockPos root) {
        refreshHeadBogey(level, root, true);
    }

    /** Ensures newly placed CRH2A heads start with no integrated default bogey enabled (physical heads enable theirs). */
    public static void placedHeadBogey(Level level, BlockPos root) {
        if (!(level instanceof ServerLevel) || !level.hasChunkAt(root)) return;
        BlockState rootState = level.getBlockState(root);
        if (!(rootState.getBlock() instanceof Crh2aHeadBlock headBlock)
                || !(level.getBlockEntity(root) instanceof Crh2aHeadBlockEntity head)
                || head.isCarriageView()) {
            return;
        }
        if (headBlock.hasPhysicalBogey()) {
            refreshHeadBogey(level, root, false);
            return;
        }
        if (head.bogeyEnabled()) {
            head.updateBogey(false, head.bogey());
        }
    }

    public static void refreshHeadBogey(Level level, BlockPos root, boolean preserveMovingState) {
        if (!(level instanceof ServerLevel) || !level.hasChunkAt(root)) return;
        BlockState rootState = level.getBlockState(root);
        if (!(rootState.getBlock() instanceof Crh2aHeadBlock headBlock)
                || !(level.getBlockEntity(root) instanceof Crh2aHeadBlockEntity head)
                || head.isCarriageView()) {
            return;
        }
        Direction facing = rootState.getValue(Crh2aHeadBlock.FACING);
        BlockPos mount = bogeyMount(root, facing);
        if (!level.hasChunkAt(mount)) return;
        BlockState floor = level.getBlockState(mount);
        boolean installed = floor.getBlock() instanceof HeadFloor45Block
                && floor.getValue(HeadFloor45Block.PART) == HeadLayoutMath.CRH2A_BOGEY_PART
                && floor.getValue(HeadFloor45Block.FACING) == facing;
        if (headBlock.hasPhysicalBogey()) {
            if (head.bogeyEnabled() != installed) {
                head.updateBogey(installed, head.bogey());
            } else {
                headBlock.bogeyChanged(head);
            }
            return;
        }
        if (head.bogeyEnabled() && (!installed || BogeyAttachmentStore.find(level, mount).isPresent())) {
            head.updateBogey(false, head.bogey());
        }
    }

    /**
     * Complete 45-part CRH2A EMU head root block (1:1 to original {@code CRH2HeadBlock}):
     * <ul>
     *   <li>Implements {@link StaticPlayerShellBlock} ({@link HeadShellKind#CRH2A_HEAD}, {@code P1-21});</li>
     *   <li>Overrides {@link #ownsCell} to accept a {@code HEAD_MOUNTED} {@link StandaloneBogeyBlock}
     *       at {@code part == 17} and removes it on head teardown ({@code P1-23});</li>
     *   <li>Strictly ColoredBrush-only head number editing (zero bare-hand shortcuts, Batch 4 Dir #8).</li>
     * </ul>
     */
    @EventBusSubscriber(modid = HexieCore.MOD_ID)
    public static class Crh2aHeadBlock extends Block
            implements EntityBlock, PartStructure, StaticPlayerShellBlock {
        public static final DirectionProperty FACING = PackBlockProperties.FACING;
        public static final int PARTS = HeadLayoutMath.HEAD45_PARTS;
        public static final int ROOT_PART = HeadLayoutMath.HEAD45_ROOT_PART;
        public static final int BOGEY_PART = HeadLayoutMath.CRH2A_BOGEY_PART;

        private record RemovedHead(BlockState state, Map<BlockPos, BlockState> cells) {}

        private static final Map<ServerLevel, Map<BlockPos, RemovedHead>> MOVED_HEADS = new WeakHashMap<>();

        public Crh2aHeadBlock(BlockBehaviour.Properties properties) {
            super(properties.dynamicShape());
            registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING);
        }

        public BlockPlaceContext placementContext(BlockPlaceContext context) {
            return context;
        }

        public boolean hasPhysicalBogey() {
            return false;
        }

        public boolean requiresTrackForBogey() {
            return true;
        }

        public void bogeyChanged(Crh2aHeadBlockEntity head) {}

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            Direction face = context.getClickedFace();
            Direction facing = face.getAxis().isHorizontal() ? face : context.getHorizontalDirection();
            return defaultBlockState().setValue(FACING, facing);
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return rotate(state, mirror.getRotation(state.getValue(FACING)));
        }

        @Override
        public RenderShape getRenderShape(BlockState state) {
            return RenderShape.MODEL;
        }

        public static BlockPos offset(int part, Direction facing) {
            return PackHeadCollisionGeometry.offset45(part, facing);
        }

        public Block floorBlock() {
            return Crh2aPackRegistries.CRH2A_HEAD_FLOOR.get();
        }

        @Override
        public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
            return pos;
        }

        @Override
        public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState state) {
            Direction facing = state.getValue(FACING);
            BlockState floorBase = floorBlock().defaultBlockState().setValue(HeadFloor45Block.FACING, facing);
            Map<BlockPos, BlockState> cells = new LinkedHashMap<>(PARTS);
            cells.put(root, state);
            for (int i = 0; i < PARTS; i++) {
                if (i == ROOT_PART) continue;
                BlockPos cellPos = root.offset(offset(i, facing));
                cells.put(cellPos, floorBase.setValue(HeadFloor45Block.PART, i));
            }
            return cells;
        }

        /** P1-23: Accepts either the expected floor cell or a {@code HEAD_MOUNTED} bogey at {@code part == 17}. */
        @Override
        public boolean ownsCell(BlockGetter level, BlockPos root, BlockState rootState,
                                BlockPos pos, BlockState expected) {
            BlockState actual = level.getBlockState(pos);
            if (actual.equals(expected)) {
                return true;
            }
            return pos.equals(bogeyMount(root, rootState.getValue(FACING)))
                    && isHeadMountedBogey(actual);
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return PackHeadCollisionGeometry.crh2aHeadFloor(ROOT_PART, state.getValue(FACING));
        }

        @Override
        public VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return getShape(state, world, pos, context);
        }

        @Override
        public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            return List.of(asItem().getDefaultInstance());
        }

        /** Batch 4 Dir #8: CRH2A head plate editing is strictly ColoredBrush-only (zero bare-hand shortcuts). */
        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            if (stack.getItem() instanceof ColoredBrushItem) {
                InteractionResult result = HeadNumberInteraction.open(level, player, pos, hand);
                if (result.consumesAction()) {
                    return ItemInteractionResult.sidedSuccess(level.isClientSide);
                }
                if (result == InteractionResult.FAIL) {
                    return ItemInteractionResult.FAIL;
                }
            }
            return super.useItemOn(stack, state, level, pos, player, hand, hit);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new Crh2aHeadBlockEntity(pos, state);
        }

        @Override
        public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
            super.setPlacedBy(level, pos, state, placer, stack);
            if (!level.isClientSide) {
                placedHeadBogey(level, pos);
                level.scheduleTick(pos, this, 1);
            }
        }

        @Override
        public void onBlockStateChange(LevelReader world, BlockPos pos, BlockState before, BlockState after) {
            if (world instanceof Level level) {
                PartInstallation.stateChanged(level, pos, before, after);
                if (level instanceof ServerLevel && before.is(this) && after.is(this)
                        && before.getValue(FACING) != after.getValue(FACING)) {
                    if (level.getBlockEntity(pos) instanceof Crh2aHeadBlockEntity head) {
                        head.reorientBogey(before.getValue(FACING), after.getValue(FACING));
                    }
                    level.scheduleTick(pos, this, 1);
                }
            }
        }

        @Override
        protected void neighborChanged(BlockState state, Level level, BlockPos pos,
                                       Block block, BlockPos from, boolean moving) {
            if (!level.isClientSide) {
                level.scheduleTick(pos, this, 1);
            }
        }

        @Override
        protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            refreshHeadBogey(level, pos);
            Map<BlockPos, BlockState> cells = partCells(level, pos, state);
            for (Map.Entry<BlockPos, BlockState> cell : cells.entrySet()) {
                BlockPos at = cell.getKey();
                if (!level.hasChunkAt(at)) return;
                if (!ownsCell(level, pos, state, at, cell.getValue())) {
                    PartInstallation.install(level, cells, ignored -> false, ignored -> true,
                            () -> refreshHeadBogey(level, pos));
                    return;
                }
            }
            placeBogey(level, pos, state.getValue(FACING));
        }

        public static void placeBogey(Level level, BlockPos root, Direction facing) {
            refreshHeadBogey(level, root);
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState replacement, boolean moved) {
            if (!level.isClientSide && !state.is(replacement.getBlock()) && !PartInstallation.mutating()) {
                Map<BlockPos, BlockState> cells = partCells(level, pos, state);
                if (moved && level instanceof ServerLevel server) {
                    MOVED_HEADS.computeIfAbsent(server, ignored -> new HashMap<>())
                            .put(pos.immutable(), new RemovedHead(state, cells));
                } else if (!moved) {
                    removeRemainingParts(level, pos, state, cells);
                }
            }
            super.onRemove(state, level, pos, replacement, moved);
        }

        @SubscribeEvent
        public static void cleanMovedHeadRemainders(LevelTickEvent.Post event) {
            if (!(event.getLevel() instanceof ServerLevel world)) return;
            Map<BlockPos, RemovedHead> pending = MOVED_HEADS.remove(world);
            if (pending == null) return;
            pending.forEach((root, removed) -> {
                if (!(world.getBlockState(root).getBlock() instanceof Crh2aHeadBlock)) {
                    removeRemainingParts(world, root, removed.state(), removed.cells());
                }
            });
        }

        /** P1-23: Removes every owned floor cell and any {@code HEAD_MOUNTED} bogey at {@code part == 17}. */
        public static void removeRemainingParts(Level level, BlockPos root, BlockState state,
                                                Map<BlockPos, BlockState> cells) {
            removeOtherParts(level, root, root, state, cells);
        }

        public static void removeOtherParts(Level level, BlockPos removedPos, BlockPos root,
                                            BlockState state, Map<BlockPos, BlockState> cells) {
            Direction facing = state.getValue(FACING);
            if (level instanceof ServerLevel sl) {
                BogeyAttachmentStore.remove(sl, bogeyMount(root, facing));
                BogeyAttachmentStore.remove(sl, root);
            }
            PartInstallation.removeOtherCells(level, removedPos, cells);
            for (int i = 0; i < PARTS; i++) {
                if (i == ROOT_PART) continue;
                BlockPos at = root.offset(offset(i, facing));
                if (at.equals(removedPos) || !level.hasChunkAt(at)) continue;
                if (level instanceof ServerLevel sl) {
                    BogeyAttachmentStore.remove(sl, at);
                }
                BlockState part = level.getBlockState(at);
                boolean floor = part.getBlock() instanceof HeadFloor45Block
                        && part.getValue(HeadFloor45Block.PART) == i
                        && part.getValue(HeadFloor45Block.FACING) == facing;
                boolean support = i == BOGEY_PART && isHeadMountedBogey(part);
                if (floor || support) {
                    level.removeBlock(at, false);
                }
            }
        }

        @Override
        public HeadShellKind headShellKind() {
            return HeadShellKind.CRH2A_HEAD;
        }
    }

    /**
     * CRH2A head BlockEntity ({@code hexie:crh2a_head}) persisting head number, integrated DT206
     * head bogey state, and opaque legacy data strictly via {@link HeadCellData.Crh2Head} and
     * {@link BlockEntityPayloadCodec} (1:1 to original {@code CRH2HeadEntity}).
     */
    public static final class Crh2aHeadBlockEntity extends HexieBlockEntity implements MenuProvider {
        public static final String BLOCK_ENTITY_ID = "crh2a_head";
        public static final int MAX_LENGTH = HeadCellData.Crh2Head.MAX_LENGTH;
        public static final String HEAD_NUMBER_TAG = BlockEntityPayloadCodec.KEY_HEAD_NUMBER;
        public static final String BOGEY_ENABLED_TAG = BlockEntityPayloadCodec.KEY_HEAD_BOGEY_ENABLED;
        public static final String BOGEY_DATA_TAG = BlockEntityPayloadCodec.KEY_BOGEY_DATA;

        private HeadCellData.Crh2Head cellData;
        private CompoundTag physicalBogeyData = new CompoundTag();
        private boolean carriageView;

        public Crh2aHeadBlockEntity(BlockPos pos, BlockState state) {
            super(NeoForgePacksRegistries.CRH2A_HEAD_BE.get(), pos, state);
            Direction facing = state != null && state.hasProperty(Crh2aHeadBlock.FACING)
                    ? state.getValue(Crh2aHeadBlock.FACING)
                    : Direction.NORTH;
            this.cellData = new HeadCellData.Crh2Head(
                    "", false, BogeyCellData.defaultHeadBogey(NeoForgeLevelBlockSpace.toFace(facing)), new byte[0]);
        }

        public static String clean(String text) {
            return HeadCellData.Crh2Head.clean(text);
        }

        public void markCarriageView() {
            this.carriageView = true;
        }

        public boolean isCarriageView() {
            return carriageView;
        }

        public HeadCellData.Crh2Head cellData() {
            return cellData;
        }

        public void setCellData(HeadCellData.Crh2Head next) {
            Direction facing = getBlockState() != null && getBlockState().hasProperty(Crh2aHeadBlock.FACING)
                    ? getBlockState().getValue(Crh2aHeadBlock.FACING)
                    : Direction.NORTH;
            this.cellData = next != null
                    ? next
                    : new HeadCellData.Crh2Head(
                            "", false, BogeyCellData.defaultHeadBogey(NeoForgeLevelBlockSpace.toFace(facing)), new byte[0]);
            notifyUpdate();
        }

        public String number() {
            return cellData.number();
        }

        public String headNumber() {
            return cellData.number();
        }

        public void updateNumber(String text) {
            this.cellData = this.cellData.withNumber(text);
            setChanged();
            sendData();
        }

        public boolean bogeyEnabled() {
            return cellData.bogeyEnabled();
        }

        public BogeyCellData bogey() {
            return cellData.bogey();
        }

        /** Exports a defensive copy of the normalized nested {@code BogeyData} compound via {@link BlockEntityPayloadCodec}. */
        public CompoundTag bogeyData() {
            CompoundTag root = new CompoundTag();
            BlockEntityPayloadCodec.writeCrh2Head(root, cellData, getBlockState());
            return root.getCompound(BOGEY_DATA_TAG).copy();
        }

        public CompoundTag physicalBogeyData() {
            return physicalBogeyData.copy();
        }

        public void updatePhysicalBogeyData(CompoundTag data) {
            CompoundTag copy = data == null ? new CompoundTag() : data.copy();
            if (copy.equals(this.physicalBogeyData)) return;
            this.physicalBogeyData = copy;
            setChanged();
            if (level instanceof ServerLevel && level.getBlockEntity(worldPosition) == this) {
                sendData();
            }
        }

        public void updateBogey(boolean enabled, BogeyCellData nextBogey) {
            HeadCellData.Crh2Head next = this.cellData.withBogey(enabled, nextBogey);
            if (Objects.equals(next, this.cellData)) return;
            this.cellData = next;
            setChanged();
            if (level instanceof ServerLevel && level.getBlockEntity(worldPosition) == this) {
                sendData();
                if (getBlockState().getBlock() instanceof Crh2aHeadBlock headBlock) {
                    headBlock.bogeyChanged(this);
                }
            }
        }

        public void reorientBogey(Direction before, Direction after) {
            HeadCellData.Crh2Head next = this.cellData.reorientBogey(
                    NeoForgeLevelBlockSpace.toFace(before),
                    NeoForgeLevelBlockSpace.toFace(after));
            if (Objects.equals(next, this.cellData)) return;
            this.cellData = next;
            setChanged();
            if (level instanceof ServerLevel && level.getBlockEntity(worldPosition) == this) {
                sendData();
                if (getBlockState().getBlock() instanceof Crh2aHeadBlock headBlock) {
                    headBlock.bogeyChanged(this);
                }
            }
        }

        @Override
        public void onLoad() {
            super.onLoad();
            if (level instanceof ServerLevel && !carriageView
                    && level.getBlockEntity(worldPosition) == this) {
                level.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
            }
        }

        @Override
        protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
            super.write(tag, registries, clientPacket);
            BlockEntityPayloadCodec.writeCrh2Head(tag, cellData, getBlockState());
            if (!physicalBogeyData.isEmpty()) {
                tag.put(PHYSICAL_BOGEY_DATA_KEY, physicalBogeyData.copy());
            }
        }

        @Override
        public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
            super.writeSafe(tag, registries);
            BlockEntityPayloadCodec.writeCrh2Head(tag, cellData, getBlockState());
            if (!physicalBogeyData.isEmpty()) {
                tag.put(PHYSICAL_BOGEY_DATA_KEY, physicalBogeyData.copy());
            }
        }

        @Override
        protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
            super.read(tag, registries, clientPacket);
            this.cellData = BlockEntityPayloadCodec.readCrh2Head(tag, getBlockState());
            this.physicalBogeyData = tag.contains(PHYSICAL_BOGEY_DATA_KEY)
                    ? tag.getCompound(PHYSICAL_BOGEY_DATA_KEY).copy()
                    : new CompoundTag();
        }

        @Override
        public Component getDisplayName() {
            return Component.translatable("gui.hexie.head_number.title");
        }

        @Override
        public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
            return new HeadNumberMenu(id, inventory, this, number());
        }
    }
}
