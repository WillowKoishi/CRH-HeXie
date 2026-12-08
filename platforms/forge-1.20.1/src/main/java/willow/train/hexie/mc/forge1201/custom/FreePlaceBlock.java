package willow.train.hexie.mc.forge1201.custom;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * Free Place (随心放) block: renders arbitrary rotated/offset models, supports multi-spot clicking to sit
 * via a pluggable {@link SeatEntityHook} (wired by Step 4's {@code StandaloneHexieSeatEntity}),
 * and opens the live 3D transform screen when clicked with an edit tool.
 */
public class FreePlaceBlock extends BaseEntityBlock implements FreePlaceBlockType {
    public interface SeatEntityHook {
        boolean isSeatEntity(Entity entity);
        Entity createSeatEntity(Level level);
    }

    private static volatile SeatEntityHook seatEntityHook;

    public static void setSeatEntityHook(SeatEntityHook hook) {
        seatEntityHook = hook;
    }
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

    @Override
    public String defaultModelId() {
        return fixedModelId == null ? FreePlaceModel.HARD_SEAT.id() : fixedModelId;
    }

    @Override
    public FreePlaceModel[] placementModels() {
        return fixedModelId == null
                ? new FreePlaceModel[]{FreePlaceModel.HARD_SEAT, FreePlaceModel.SOFT_SEAT}
                : FreePlaceBlockType.super.placementModels();
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FreePlaceBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (placer == null) return;
        if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            String modelId = FreePlaceNbtCodec.readItemModelId(stack);
            float yaw = FreePlaceConfig.initialYawForPlacement(
                    Face.UP, ForgeLevelBlockSpace.toFace(placer.getDirection()));
            be.setConfig(new FreePlaceConfig(modelId, yaw, 0f, 0f, 0f, 0f, 0f));
        }
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            FreePlaceConfig cfg = be.config();
            FreePlaceModel model = FreePlaceModel.fromId(cfg.modelId());
            if (!model.seat()) return Shapes.create(FreePlaceNbtCodec.transformedBounds(cfg, model));
            return DEFAULT_OUTLINE.move(cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
        }
        return DEFAULT_OUTLINE;
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            FreePlaceConfig cfg = be.config();
            return LOW_COLLISION.move(cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
        }
        return LOW_COLLISION;
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
        FreePlaceModel model = level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                ? FreePlaceModel.fromId(be.config().modelId()) : FreePlaceModel.fromId(defaultModelId());
        return new ItemStack(BuiltInRegistries.ITEM.get(model.itemId()));
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        FreePlaceModel model = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof FreePlaceBlockEntity be
                ? FreePlaceModel.fromId(be.config().modelId()) : FreePlaceModel.fromId(defaultModelId());
        return List.of(new ItemStack(BuiltInRegistries.ITEM.get(model.itemId())));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        if (!stack.isEmpty() && isEditTool(stack)) {
            if (player.isShiftKeyDown()) return InteractionResult.PASS;
            if (level.isClientSide) CustomClientHooks.openFreePlaceEditor(pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (player.isShiftKeyDown()) return InteractionResult.PASS;
        return trySit(level, pos, player, hit);
    }

    private InteractionResult trySit(Level level, BlockPos pos, Player player, BlockHitResult hit) {
        SeatEntityHook hook = seatEntityHook;
        if (hook == null) return InteractionResult.PASS;
        FreePlaceConfig cfg = level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                ? be.config() : FreePlaceConfig.DEFAULT;
        List<Vec3> seatPoints = FreePlaceNbtCodec.seatWorldPositions(cfg, pos);
        if (seatPoints.isEmpty()) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        Vec3 click = hit.getLocation();
        int[] order = new int[seatPoints.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        for (int i = 0; i < order.length - 1; i++) {
            for (int j = i + 1; j < order.length; j++) {
                if (seatPoints.get(order[j]).distanceToSqr(click) < seatPoints.get(order[i]).distanceToSqr(click)) {
                    int tmp = order[i]; order[i] = order[j]; order[j] = tmp;
                }
            }
        }

        AABB searchBox = new AABB(pos).inflate(3.0);
        List<Entity> nearbySeats = level.getEntities((Entity) null, searchBox,
                e -> EntitySelector.NO_SPECTATORS.test(e) && hook.isSeatEntity(e));

        Vec3 preferred = seatPoints.get(order[0]);
        Entity preferredEntity = findSeatNear(nearbySeats, preferred);
        if (preferredEntity != null && preferredEntity.hasPassenger(player)) {
            preferredEntity.ejectPassengers();
            return InteractionResult.SUCCESS;
        }

        for (int idx : order) {
            Vec3 pt = seatPoints.get(idx);
            Entity existing = findSeatNear(nearbySeats, pt);
            if (existing != null) {
                if (!existing.getPassengers().isEmpty()) {
                    if (existing.getFirstPassenger() instanceof Player) continue;
                    existing.ejectPassengers();
                }
                FreePlaceNbtCodec.tagSeatAnchor(existing, pos);
                return player.startRiding(existing, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            Entity seat = hook.createSeatEntity(level);
            if (seat == null) return InteractionResult.PASS;
            seat.setPos(pt.x, pt.y, pt.z);
            FreePlaceNbtCodec.tagSeatAnchor(seat, pos);
            level.addFreshEntity(seat);
            return player.startRiding(seat, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return InteractionResult.PASS;
    }

    private static Entity findSeatNear(List<Entity> seats, Vec3 pt) {
        for (Entity e : seats) {
            if (e.distanceToSqr(pt.x, pt.y, pt.z) < 0.04) return e;
        }
        return null;
    }

    public static boolean isEditTool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (FreePlaceBlockType.fromItem(stack) != null) return true;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) return false;
        String path = id.getPath();
        if (HexieCore.MOD_ID.equals(id.getNamespace())) {
            return "free_place".equals(path) || "free_place_soft_seat".equals(path)
                    || "harmony_wrench".equals(path) || "floor_switcher".equals(path)
                    || "brush".equals(path) || "colored_brush".equals(path) || "green_brush".equals(path);
        }
        return "wrench".equals(path) || path.endsWith("_wrench");
    }
}
