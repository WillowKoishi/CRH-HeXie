package willow.train.hexie.mc.neoforge1211.packs.blocks;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.part.WiperAndPartKinematics;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog.HeadShellKind;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgePacksRegistries;
import willow.train.hexie.mc.neoforge1211.packs.crh1a.Crh1aPackRegistries;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackHeadCollisionGeometry;
import willow.train.hexie.mc.neoforge1211.packs.ss7d.Ss7dPackRegistries;
import willow.train.hexie.mc.neoforge1211.signage.ColoredBrushItem;
import willow.train.hexie.mc.neoforge1211.signage.HeadNumberInteraction;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.packs.ss7d.Ss7dPack;

/**
 * Thin MC 1.21.1 6-part locomotive/EMU head blocks and BlockEntities for CRH1A and SS7D,
 * delegating all layout math, animation timelines, rain-sensing wiper kinematics, plate validation,
 * and NBT serialization to {@code :core} ({@link HeadLayoutMath}, {@link HeadCellData},
 * {@link WiperAndPartKinematics}) and {@link BlockEntityPayloadCodec}.
 */
public final class Crh1aAndSs7dHeadBlocks {
    private Crh1aAndSs7dHeadBlocks() {}

    /**
     * Complete 6-part CRH1A EMU head with animated nose covers and telescoping Scharfenberg
     * coupling point (1:1 to original {@code CRH1HeadBlock}).
     */
    @EventBusSubscriber(modid = HexieCore.MOD_ID)
    public static final class Crh1aHeadBlock extends Block
            implements EntityBlock, PartStructure, StaticPlayerShellBlock {
        public static final DirectionProperty FACING = PackBlockProperties.FACING;
        public static final BooleanProperty OPEN = PackBlockProperties.OPEN;
        public static final String COUPLER_MODEL = CouplerAdapterRules.SCHARFENBERG_MODEL;
        public static final int ROOT_PART = HeadLayoutMath.HEAD6_ROOT_PART;
        public static final int LEGACY_BOGEY_PART = HeadLayoutMath.CRH1A_LEGACY_BOGEY_PART;

        private static final Map<ServerLevel, Map<BlockPos, Map<BlockPos, BlockState>>> MOVED = new WeakHashMap<>();

        public Crh1aHeadBlock(BlockBehaviour.Properties properties) {
            super(properties.dynamicShape());
            registerDefaultState(stateDefinition.any()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(OPEN, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, OPEN);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            Direction face = context.getClickedFace();
            return defaultBlockState().setValue(FACING,
                    face.getAxis().isHorizontal() ? face : context.getHorizontalDirection());
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return rotate(state, mirror.getRotation(state.getValue(FACING)));
        }

        public static BlockPos offset(int part, Direction facing) {
            return PackHeadCollisionGeometry.offset6(part, facing);
        }

        public Block floorBlock() {
            return Crh1aPackRegistries.CRH1A_HEAD_FLOOR.get();
        }

        @Override
        public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
            return pos;
        }

        @Override
        public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState state) {
            Direction facing = state.getValue(FACING);
            BlockState floorBase = floorBlock().defaultBlockState().setValue(HeadFloor6Block.FACING, facing);
            Map<BlockPos, BlockState> cells = new LinkedHashMap<>(HeadLayoutMath.HEAD6_PARTS);
            for (int i = 0; i < HeadLayoutMath.HEAD6_PARTS; i++) {
                BlockPos pos = root.offset(offset(i, facing));
                cells.put(pos, i == ROOT_PART ? state : floorBase.setValue(HeadFloor6Block.PART, i));
            }
            return cells;
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new Crh1aHeadBlockEntity(pos, state);
        }

        @Override
        public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
            super.setPlacedBy(level, pos, state, placer, stack);
            if (!level.isClientSide) {
                level.scheduleTick(pos, this, 1);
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
            Map<BlockPos, BlockState> cells = partCells(level, pos, state);
            for (Map.Entry<BlockPos, BlockState> cell : cells.entrySet()) {
                if (!level.hasChunkAt(cell.getKey())) return;
                if (!level.getBlockState(cell.getKey()).equals(cell.getValue())) {
                    PartInstallation.install(level, cells, ignored -> false, ignored -> true);
                    break;
                }
            }
        }

        @Override
        public void onBlockStateChange(LevelReader world, BlockPos pos, BlockState before, BlockState after) {
            if (world instanceof Level level) {
                PartInstallation.stateChanged(level, pos, before, after);
                if (!level.isClientSide && before.is(this) && after.is(this)
                        && before.getValue(FACING) != after.getValue(FACING)) {
                    level.scheduleTick(pos, this, 1);
                }
            }
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!level.isClientSide && !state.is(next.getBlock()) && !PartInstallation.mutating()) {
                Map<BlockPos, BlockState> cells = partCells(level, pos, state);
                if (moving && level instanceof ServerLevel server) {
                    MOVED.computeIfAbsent(server, ignored -> new HashMap<>()).put(pos.immutable(), cells);
                } else if (!moving) {
                    PartInstallation.removeOtherCells(level, pos, cells);
                }
            }
            super.onRemove(state, level, pos, next, moving);
        }

        @SubscribeEvent
        public static void cleanMovedRemainders(LevelTickEvent.Post event) {
            if (!(event.getLevel() instanceof ServerLevel world)) return;
            Map<BlockPos, Map<BlockPos, BlockState>> removed = MOVED.remove(world);
            if (removed == null) return;
            removed.forEach((root, cells) -> {
                if (!(world.getBlockState(root).getBlock() instanceof Crh1aHeadBlock)) {
                    PartInstallation.removeOtherCells(world, root, cells);
                }
            });
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                   Player player, BlockHitResult hit) {
            if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)) {
                return InteractionResult.FAIL;
            }
            var clientPick = NeoForgeRayPickBridge.currentPick(pos);
            if (clientPick != null) {
                if (clientPick.part() != PickSubPart.COUPLER_COVER) return InteractionResult.PASS;
            } else {
                float progress = level.getBlockEntity(pos) instanceof Crh1aHeadBlockEntity head
                        ? head.animationProgress(0.0f)
                        : (state.getValue(OPEN) ? 1.0f : 0.0f);
                Vec3 eye = player.getEyePosition();
                Vec3 end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
                PackHeadCollisionGeometry.Crh1aPickHit pick = PackHeadCollisionGeometry.pickCrh1aHead(
                        pos, state.getValue(FACING), progress, eye, end);
                if (pick.kind() == PackHeadCollisionGeometry.Crh1aHeadPickKind.COUPLER_HEAD) {
                    return InteractionResult.PASS;
                }
                if (pick.kind() == PackHeadCollisionGeometry.Crh1aHeadPickKind.NONE
                        && (!player.getMainHandItem().isEmpty() || player.isShiftKeyDown())) {
                    return InteractionResult.PASS;
                }
            }
            if (level.isClientSide) {
                return InteractionResult.SUCCESS;
            }
            return toggleNoseCover(state, level, pos, player);
        }

        /** Toggles the static world CRH1A nose cover and starts the authoritative 32-tick timeline. */
        public InteractionResult toggleNoseCover(BlockState state, Level level, BlockPos pos, Player player) {
            if (player == null || player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)) {
                return InteractionResult.FAIL;
            }
            if (!(level.getBlockEntity(pos) instanceof Crh1aHeadBlockEntity head)) {
                return InteractionResult.FAIL;
            }
            head.beginAnimation(level.getGameTime());
            if (!level.setBlock(pos, state.cycle(OPEN), Block.UPDATE_ALL)) {
                return InteractionResult.FAIL;
            }
            head.syncAnimation();
            return InteractionResult.SUCCESS;
        }

        @Override
        public HeadShellKind headShellKind() {
            return HeadShellKind.CRH1A_HEAD;
        }

        public AABB controlBounds(BlockState state) {
            return PackHeadCollisionGeometry.controlBounds(HeadShellKind.CRH1A_HEAD, state.getValue(FACING));
        }

        public Direction facing(BlockState state) {
            return state.getValue(FACING);
        }

        public String couplerModel() {
            return COUPLER_MODEL;
        }

        public boolean allowsAdapters() {
            return Crh1aPack.HEAD_COUPLER_POLICY.allowsAdapters();
        }

        public boolean requiresReadyState() {
            return Crh1aPack.HEAD_COUPLER_POLICY.requiresReadyState();
        }

        public boolean hasStateDrivenRelease() {
            return Crh1aPack.HEAD_COUPLER_POLICY.hasStateDrivenRelease();
        }

        public double maxExtension() {
            return Crh1aPack.HEAD_COUPLER_POLICY.maxExtension();
        }
    }

    /**
     * CRH1A head BlockEntity persisting the 32-tick cover/coupler timeline exclusively via
     * {@link HeadCellData.Crh1Head} and {@link BlockEntityPayloadCodec} (1:1 to original {@code CRH1HeadEntity}).
     */
    public static final class Crh1aHeadBlockEntity extends HexieBlockEntity {
        private HeadCellData.Crh1Head cellData;
        private boolean carriageView;

        public Crh1aHeadBlockEntity(BlockPos pos, BlockState state) {
            super(NeoForgePacksRegistries.CRH1A_HEAD_BE.get(), pos, state);
            boolean open = state != null && state.hasProperty(PackBlockProperties.OPEN)
                    && state.getValue(PackBlockProperties.OPEN);
            this.cellData = new HeadCellData.Crh1Head(false, 0.0f, 0L, open);
        }

        public void markCarriageView() {
            this.carriageView = true;
        }

        public boolean isCarriageView() {
            return carriageView;
        }

        public HeadCellData.Crh1Head cellData() {
            return cellData;
        }

        public void setCellData(HeadCellData.Crh1Head next) {
            this.cellData = next != null ? next : HeadCellData.Crh1Head.DEFAULT;
            notifyUpdate();
        }

        public float animationProgress(float partialTick) {
            double time = level == null ? 0.0 : level.getGameTime() + (double) partialTick;
            return cellData.progress(isStateOpen(), time);
        }

        public boolean isReadyForCoupling(double time) {
            return cellData.ready(isStateOpen(), time);
        }

        public void beginAnimation(long time) {
            this.cellData = this.cellData.beginAnimation(isStateOpen(), time);
            setChanged();
        }

        public void syncAnimation() {
            setChanged();
            sendData();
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
            BlockEntityPayloadCodec.writeCrh1Head(tag, cellData);
        }

        @Override
        public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
            super.writeSafe(tag, registries);
            BlockEntityPayloadCodec.writeCrh1Head(tag, cellData);
        }

        @Override
        protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
            super.read(tag, registries, clientPacket);
            this.cellData = BlockEntityPayloadCodec.readCrh1Head(tag, getBlockState());
        }

        private boolean isStateOpen() {
            BlockState state = getBlockState();
            return state != null && state.hasProperty(PackBlockProperties.OPEN)
                    && state.getValue(PackBlockProperties.OPEN);
        }
    }

    /**
     * Complete 6-part SS7D electric locomotive cab head with integrated Janney knuckle coupler,
     * rain-sensing wipers, and ColoredBrush-only number/depot plate editing (1:1 to original
     * {@code SS7DHeadBlock}; ZERO bare-hand plate editing, ZERO dead {@code neighborChanged} tick).
     */
    public static final class Ss7dHeadBlock extends Block
            implements EntityBlock, PartStructure, StaticPlayerShellBlock {
        public static final DirectionProperty FACING = PackBlockProperties.FACING;
        public static final BooleanProperty OPEN = PackBlockProperties.OPEN;
        public static final int ROOT = HeadLayoutMath.HEAD6_ROOT_PART;

        public Ss7dHeadBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState()
                    .setValue(FACING, Direction.NORTH)
                    .setValue(OPEN, true));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING, OPEN);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            Direction side = context.getClickedFace();
            return defaultBlockState().setValue(FACING,
                    side.getAxis().isHorizontal() ? side : context.getHorizontalDirection());
        }

        @Override
        public BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(FACING, rotation.rotate(facing(state)));
        }

        @Override
        public BlockState mirror(BlockState state, Mirror mirror) {
            return rotate(state, mirror.getRotation(facing(state)));
        }

        public static BlockPos offset(int part, Direction facing) {
            return PackHeadCollisionGeometry.offset6(part, facing);
        }

        public Block floorBlock() {
            return Ss7dPackRegistries.SS7D_HEAD_FLOOR.get();
        }

        @Override
        public BlockPos partRoot(BlockGetter level, BlockPos pos, BlockState state) {
            return pos;
        }

        @Override
        public Map<BlockPos, BlockState> partCells(BlockGetter level, BlockPos root, BlockState state) {
            Direction facing = facing(state);
            BlockState floorBase = floorBlock().defaultBlockState().setValue(HeadFloor6Block.FACING, facing);
            Map<BlockPos, BlockState> cells = new LinkedHashMap<>(HeadLayoutMath.HEAD6_PARTS);
            for (int i = 0; i < HeadLayoutMath.HEAD6_PARTS; i++) {
                BlockPos position = root.offset(offset(i, facing));
                cells.put(position, i == ROOT ? state : floorBase.setValue(HeadFloor6Block.PART, i));
            }
            return cells;
        }

        @Override
        public void onBlockStateChange(LevelReader world, BlockPos pos, BlockState before, BlockState after) {
            if (world instanceof Level level) {
                PartInstallation.stateChanged(level, pos, before, after);
            }
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!level.isClientSide && !moving && !state.is(next.getBlock()) && !PartInstallation.mutating()) {
                PartInstallation.removeOtherCells(level, pos, partCells(level, pos, state));
            }
            super.onRemove(state, level, pos, next, moving);
        }

        @Override
        public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return Shapes.block();
        }

        /** P1-21 &amp; Batch 4 Dir #8: Plate editing is strictly ColoredBrush-only (zero bare-hand shortcuts). */
        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
            var picked = NeoForgeRayPickBridge.currentPick(pos);
            if (stack.getItem() instanceof ColoredBrushItem
                    && (picked == null || picked.part() == PickSubPart.SIGNAGE_SURFACE)) {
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
            return new Ss7dHeadBlockEntity(pos, state);
        }

        @Override
        public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
                Level level, BlockState state, BlockEntityType<T> type) {
            return level.isClientSide && type == NeoForgePacksRegistries.SS7D_HEAD_BE.get()
                    ? (world, pos, blockState, entity) -> {
                        if (entity instanceof Ss7dHeadBlockEntity head) {
                            head.tick();
                        }
                    }
                    : null;
        }

        @Override
        public HeadShellKind headShellKind() {
            return HeadShellKind.SS7D_HEAD;
        }

        public AABB controlBounds(BlockState state) {
            return PackHeadCollisionGeometry.controlBounds(HeadShellKind.SS7D_HEAD, facing(state));
        }

        public Direction facing(BlockState state) {
            return state.getValue(FACING);
        }

        public String couplerModel() {
            return Ss7dPack.HEAD_COUPLER_MODEL;
        }

        public boolean allowsAdapters() {
            return Ss7dPack.HEAD_ALLOWS_ADAPTERS;
        }

        public double maxExtension() {
            return Ss7dPack.HEAD_MAX_EXTENSION;
        }
    }

    /**
     * SS7D head BlockEntity delegating all 5 independent plate fields ({@code digits}, {@code bureau},
     * {@code depot}, {@code depotVisible}, {@code secondEnd}), rain-sensing dual-blade wiper sweep,
     * and NBT serialization to {@link HeadCellData.Ss7dHead}, {@link WiperAndPartKinematics.Ss7dWiperController},
     * and {@link BlockEntityPayloadCodec} (1:1 to original {@code SS7DHeadEntity}).
     */
    public static final class Ss7dHeadBlockEntity extends HexieBlockEntity {
        public static final String NUMBER_TAG = BlockEntityPayloadCodec.KEY_SS7D_NUMBER;
        public static final String BUREAU_TAG = BlockEntityPayloadCodec.KEY_SS7D_BUREAU;
        public static final String DEPOT_TAG = BlockEntityPayloadCodec.KEY_SS7D_DEPOT;
        public static final String DEPOT_VISIBLE_TAG = BlockEntityPayloadCodec.KEY_SS7D_DEPOT_VISIBLE;
        public static final String SECOND_END_TAG = BlockEntityPayloadCodec.KEY_SS7D_SECOND_END;
        public static final int MAX_UNIT_LENGTH = HeadCellData.Ss7dHead.MAX_UNIT_LENGTH;
        public static final Vec3 RAIN_PROBE = new Vec3(
                WiperAndPartKinematics.SS7D_RAIN_PROBE.x(),
                WiperAndPartKinematics.SS7D_RAIN_PROBE.y(),
                WiperAndPartKinematics.SS7D_RAIN_PROBE.z());

        private final WiperAndPartKinematics.Ss7dWiperController wipers =
                new WiperAndPartKinematics.Ss7dWiperController();
        private HeadCellData.Ss7dHead cellData = HeadCellData.Ss7dHead.DEFAULT;
        private boolean carriageView;

        public Ss7dHeadBlockEntity(BlockPos pos, BlockState state) {
            super(NeoForgePacksRegistries.SS7D_HEAD_BE.get(), pos, state);
        }

        public void markCarriageView() {
            this.carriageView = true;
        }

        public boolean isCarriageView() {
            return carriageView;
        }

        public HeadCellData.Ss7dHead cellData() {
            return cellData;
        }

        public void setCellData(HeadCellData.Ss7dHead next) {
            this.cellData = next != null ? next : HeadCellData.Ss7dHead.DEFAULT;
            notifyUpdate();
        }

        public String digits() {
            return cellData.digits();
        }

        public String bureau() {
            return cellData.bureau();
        }

        public String depot() {
            return cellData.depot();
        }

        public boolean depotVisible() {
            return cellData.depotVisible();
        }

        public boolean secondEnd() {
            return cellData.secondEnd();
        }

        public String endLabel() {
            return cellData.endLabel();
        }

        public String depotLabel() {
            return cellData.depotLabel();
        }

        public boolean hasSidePlates() {
            return cellData.hasSidePlates();
        }

        public static boolean hasSidePlates(String value) {
            return HeadCellData.Ss7dHead.hasSidePlates(value);
        }

        public static boolean validDigits(String value) {
            return HeadCellData.Ss7dHead.validDigits(value);
        }

        public static boolean validUnit(String value) {
            return HeadCellData.Ss7dHead.validUnit(value);
        }

        public void updateDigits(String value) {
            this.cellData = this.cellData.withDigits(value);
        }

        public void updateSecondEnd(boolean value) {
            this.cellData = this.cellData.withSecondEnd(value);
        }

        public void updateDepot(String bureau, String depot, boolean visible) {
            this.cellData = this.cellData.withDepot(bureau, depot, visible);
        }

        public void applyPlate(String digits, String bureau, String depot, boolean depotVisible, boolean secondEnd) {
            HeadCellData.Ss7dHead next = this.cellData
                    .withDigits(digits)
                    .withDepot(bureau, depot, depotVisible)
                    .withSecondEnd(secondEnd);
            this.cellData = next;
            notifyUpdate();
        }

        public float wiperAngle(int side, float partialTick) {
            return wipers.angleDegrees(side, partialTick);
        }

        public static Vec3 rainProbe(BlockState state) {
            Direction facing = state != null && state.hasProperty(Ss7dHeadBlock.FACING)
                    ? state.getValue(Ss7dHeadBlock.FACING)
                    : Direction.NORTH;
            Vec local = WiperAndPartKinematics.ss7dRainProbeLocal(NeoForgeLevelBlockSpace.toFace(facing));
            return new Vec3(local.x(), local.y(), local.z());
        }

        @Override
        public void tick() {
            // Schematic/preview levels may implement ServerLevelAccessor even on the client.
            if (level != null && level.isClientSide && !carriageView && !(level instanceof ServerLevelAccessor)) {
                Vec3 probe = rainProbe(getBlockState());
                BlockPos windshield = BlockPos.containing(
                        worldPosition.getX() + probe.x,
                        worldPosition.getY() + probe.y,
                        worldPosition.getZ() + probe.z);
                wipers.tick(level.getGameTime(), () -> level.hasChunkAt(windshield) && level.isRainingAt(windshield));
            }
        }

        @Override
        protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
            super.read(tag, registries, clientPacket);
            this.cellData = BlockEntityPayloadCodec.readSs7dHead(tag);
        }

        @Override
        protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
            super.write(tag, registries, clientPacket);
            BlockEntityPayloadCodec.writeSs7dHead(tag, cellData);
        }

        @Override
        public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
            super.writeSafe(tag, registries);
            BlockEntityPayloadCodec.writeSs7dHead(tag, cellData);
        }
    }
}
