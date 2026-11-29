package willow.train.hexie.world.blocks.freeplace;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import willow.train.hexie.world.blockentity.freeplace.FreePlaceBlockEntity;

/**
 * Free Place (随心放) block:
 * - Renders any selected model (initially 硬座 / 软座) with arbitrary rotation and offset via HexieRenderEngine.
 * - Right-clicking with the Free Place item or a wrench/brush tool opens the live transform & model editor.
 * - Right-clicking with an empty hand lets the player sit on the placed seat at its offset position.
 */
public class FreePlaceBlock extends BaseEntityBlock implements FreePlaceBlockType {
    public static final MapCodec<FreePlaceBlock> CODEC = simpleCodec(FreePlaceBlock::new);
    private static final VoxelShape DEFAULT_OUTLINE = box(2, 0, 2, 14, 12, 14);
    private static final VoxelShape LOW_COLLISION = box(2, 0, 2, 14, 4, 14);
    private final String fixedModelId;

    public FreePlaceBlock(Properties properties) {
        this(properties, null);
    }

    protected FreePlaceBlock(Properties properties, String fixedModelId) {
        super(properties.noOcclusion().dynamicShape());
        this.fixedModelId = fixedModelId;
    }

    @Override public String defaultModelId() { return fixedModelId == null ? FreePlaceModel.HARD_SEAT.id() : fixedModelId; }

    @Override public FreePlaceModel[] placementModels() {
        return fixedModelId == null ? new FreePlaceModel[] {FreePlaceModel.HARD_SEAT, FreePlaceModel.SOFT_SEAT}
                : FreePlaceBlockType.super.placementModels();
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FreePlaceBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        // Schematic / programmatic placement passes placer == null after loading BlockEntity NBT;
        // never overwrite the saved rotation, offset, or model config in that path.
        if (placer == null) return;
        if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            String modelId = FreePlaceConfig.readItemModelId(stack);
            float yaw = FreePlaceConfig.initialYawForPlacement(Direction.UP, placer.getDirection());
            be.setConfig(new FreePlaceConfig(modelId, yaw, 0f, 0f, 0f, 0f, 0f));
        }
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            FreePlaceConfig cfg = be.config();
            if (!cfg.model().seat()) return Shapes.create(cfg.transformedBounds(cfg.model().bounds()));
            return DEFAULT_OUTLINE.move(cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
        }
        return DEFAULT_OUTLINE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            FreePlaceConfig cfg = be.config();
            return LOW_COLLISION.move(cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
        }
        return LOW_COLLISION;
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, net.minecraft.world.phys.HitResult target,
                                       net.minecraft.world.level.LevelReader level, BlockPos pos, Player player) {
        FreePlaceModel model = level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                ? be.config().model() : FreePlaceModel.fromId(defaultModelId());
        return new ItemStack(BuiltInRegistries.ITEM.get(model.itemId()));
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        FreePlaceModel model = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof FreePlaceBlockEntity be
                ? be.config().model() : FreePlaceModel.fromId(defaultModelId());
        return List.of(new ItemStack(BuiltInRegistries.ITEM.get(model.itemId())));
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (isEditTool(stack)) {
            if (player.isShiftKeyDown()) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            if (level.isClientSide) {
                HexieBridges.Client.freePlaceClient().openEditScreen(pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        if (player.isShiftKeyDown()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        InteractionResult res = trySit(level, pos, player, hit);
        return res.consumesAction() ? ItemInteractionResult.sidedSuccess(level.isClientSide)
                : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (player.isShiftKeyDown()) return InteractionResult.PASS;
        return trySit(level, pos, player, hit);
    }

    private InteractionResult trySit(Level level, BlockPos pos, Player player, BlockHitResult hit) {
        FreePlaceConfig cfg = level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                ? be.config() : FreePlaceConfig.DEFAULT;
        List<net.minecraft.world.phys.Vec3> seatPoints = cfg.seatWorldPositions(pos);
        if (seatPoints.isEmpty()) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        // Sort candidate seats by distance to click location so hard seats pick the exact clicked spot
        net.minecraft.world.phys.Vec3 click = hit.getLocation();
        int[] order = new int[seatPoints.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        for (int i = 0; i < order.length - 1; i++) {
            for (int j = i + 1; j < order.length; j++) {
                if (seatPoints.get(order[j]).distanceToSqr(click) < seatPoints.get(order[i]).distanceToSqr(click)) {
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
        }

        AABB searchBox = new AABB(pos).inflate(3.0);
        List<Entity> nearbySeats = level.getEntities((Entity) null, searchBox,
                e -> EntitySelector.NO_SPECTATORS.test(e) && HexieBridges.playerCarriage().isHexieSeat(e));

        // 1. If the player clicked their own currently occupied seat, dismount cleanly
        net.minecraft.world.phys.Vec3 preferred = seatPoints.get(order[0]);
        Entity preferredEntity = findSeatNear(nearbySeats, preferred);
        if (preferredEntity != null && preferredEntity.hasPassenger(player)) {
            preferredEntity.ejectPassengers();
            return InteractionResult.SUCCESS;
        }

        // 2. Pick the closest available seat (reusing an existing unoccupied seat entity or spawning a new one)
        for (int idx : order) {
            net.minecraft.world.phys.Vec3 pt = seatPoints.get(idx);
            Entity existing = findSeatNear(nearbySeats, pt);
            if (existing != null) {
                if (!existing.getPassengers().isEmpty()) {
                    if (existing.getFirstPassenger() instanceof Player) continue;
                    existing.ejectPassengers();
                }
                FreePlaceConfig.tagSeatAnchor(existing, pos);
                return player.startRiding(existing, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            Entity seat = HexieBridges.playerCarriage().createHexieSeatEntity(level);
            seat.setPos(pt.x, pt.y, pt.z);
            FreePlaceConfig.tagSeatAnchor(seat, pos);
            level.addFreshEntity(seat);
            return player.startRiding(seat, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return InteractionResult.PASS;
    }

    private static Entity findSeatNear(List<Entity> seats, net.minecraft.world.phys.Vec3 pt) {
        for (Entity e : seats) {
            if (e.distanceToSqr(pt.x, pt.y, pt.z) < 0.04) {
                return e;
            }
        }
        return null;
    }

    public static boolean isEditTool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (FreePlaceBlockType.fromItem(stack) != null) return true;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) return false;
        String path = id.getPath();
        if (HexieConstants.MOD_ID.equals(id.getNamespace())) {
            return "free_place".equals(path)
                    || "harmony_wrench".equals(path)
                    || "brush".equals(path)
                    || "colored_brush".equals(path)
                    || "green_brush".equals(path);
        }
        return "wrench".equals(path) || path.endsWith("_wrench");
    }
}
