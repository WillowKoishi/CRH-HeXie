package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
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
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.custom.freeplace.FreePlaceOccupancyPolicy;
import willow.train.hexie.custom.freeplace.FreePlaceOccupancyPolicy.InteractionAction;
import willow.train.hexie.custom.freeplace.FreePlaceOccupancyPolicy.SeatDecision;
import willow.train.hexie.custom.freeplace.FreePlaceOccupancyPolicy.SeatSlotState;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 adapter for the Free Place (随心放) block: delegates bounds, model catalog,
 * tool classification, and multi-spot seat occupancy policy directly to {@code :core}.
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

    public static final MapCodec<FreePlaceBlock> CODEC = simpleCodec(FreePlaceBlock::new);
    private final String fixedModelId;

    public FreePlaceBlock(Properties properties) {
        this(properties, null);
    }

    public FreePlaceBlock(Properties properties, String fixedModelId) {
        super(properties.noOcclusion().dynamicShape().forceSolidOn());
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
            String modelId = FreePlaceNbtCodec.readItemModelId(stack);
            float yaw = FreePlaceConfig.initialYawForPlacement(
                    Face.UP, NeoForgeLevelBlockSpace.toFace(SableCompatHooks.logicalFacing(placer, pos)));
            var copied = FreePlaceNbtCodec.readCopiedConfig(stack);
            if (copied.isPresent()) {
                be.setConfig(normalizeConfig(FreePlaceNbtCodec.applyCopiedPoseForPlacement(
                        copied.get().withModel(modelId), yaw, 0f, 0f, 0f, false)));
            } else {
                be.setConfig(normalizeConfig(new FreePlaceConfig(modelId, yaw, 0f, 0f, 0f, 0f, 0f)));
            }
        }
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!(level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)) {
            return Shapes.create(toMcAabb(normalizeConfig(null).selectionBounds()));
        }
        var cfg = be.config();
        VoxelShape shape = Shapes.create(toMcAabb(cfg.selectionBounds()));
        if (isLuggageRack()) {
            var data = be.rackData();
            if (!data.leftCargo().isEmpty()) shape = Shapes.or(shape, Shapes.create(toMcAabb(LuggageRack.itemBounds(cfg, true))));
            if (!data.rightCargo().isEmpty()) shape = Shapes.or(shape, Shapes.create(toMcAabb(LuggageRack.itemBounds(cfg, false))));
        }
        return shape;
    }

    public boolean isLuggageRack() {
        return FreePlaceModel.LUGGAGE_RACK.id().equals(fixedModelId);
    }

    public static boolean reservedTool(ItemStack stack) {
        return isEditTool(stack) || FreePlaceOccupancyPolicy.isCarriagePriorityToolId(itemIdOf(stack));
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        // Structure extraction removes the block entity before replacing the block.
        if (isLuggageRack() && !state.is(next.getBlock()) && !level.isClientSide && !moving
                && level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            LuggageRackInteraction.dropContents(level, pos, be);
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        FreePlaceConfig cfg = level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                ? be.config()
                : normalizeConfig(null);
        return Shapes.create(toMcAabb(cfg.collisionBounds()));
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target,
                                       LevelReader level, BlockPos pos, Player player) {
        if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            FreePlaceConfig cfg = be.config();
            ItemStack out = new ItemStack(BuiltInRegistries.ITEM.get(toResourceLocation(cfg.model().itemId())));
            FreePlaceNbtCodec.writeCopiedConfig(out, cfg);
            return out;
        }
        FreePlaceModel model = FreePlaceModel.fromId(defaultModelId());
        return new ItemStack(BuiltInRegistries.ITEM.get(toResourceLocation(model.itemId())));
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        FreePlaceModel model = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof FreePlaceBlockEntity be
                ? be.config().model()
                : FreePlaceModel.fromId(defaultModelId());
        return List.of(new ItemStack(BuiltInRegistries.ITEM.get(toResourceLocation(model.itemId()))));
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (isLuggageRack() && !reservedTool(stack)) {
            if (player.isShiftKeyDown()) {
                if (LuggageRackInteraction.tryOpenWorldRackSuitcase(player, pos, hit)) {
                    return ItemInteractionResult.sidedSuccess(level.isClientSide);
                }
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            LuggageRackInteraction.useWorld(player, hand, pos, hit);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        InteractionAction action = FreePlaceOccupancyPolicy.classifyStaticInteraction(
                itemIdOf(stack), FreePlaceBlockType.fromItem(stack) != null, player.isShiftKeyDown());
        return switch (action) {
            case OPEN_EDITOR -> {
                if (level.isClientSide) {
                    CustomClientHooks.openFreePlaceEditor(pos);
                }
                yield ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            case TRY_SIT -> {
                InteractionResult res = trySit(level, pos, player, hit);
                yield res.consumesAction()
                        ? ItemInteractionResult.sidedSuccess(level.isClientSide)
                        : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            case PASS, PASS_TO_CARRIAGE_TOOL -> ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        };
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (isLuggageRack()) {
            // Vanilla can call useWithoutItem after a tool returned PASS with a non-empty hand.
            if (!player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
            if (player.isShiftKeyDown()) {
                return LuggageRackInteraction.tryOpenWorldRackSuitcase(player, pos, hit)
                        ? InteractionResult.sidedSuccess(level.isClientSide) : InteractionResult.PASS;
            }
            LuggageRackInteraction.useWorld(player, InteractionHand.MAIN_HAND, pos, hit);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        InteractionAction action = FreePlaceOccupancyPolicy.classifyStaticInteraction(
                BlockId.AIR, false, player.isShiftKeyDown());
        return action == InteractionAction.TRY_SIT ? trySit(level, pos, player, hit) : InteractionResult.PASS;
    }

    private InteractionResult trySit(Level level, BlockPos pos, Player player, BlockHitResult hit) {
        SeatEntityHook hook = seatEntityHook;
        if (hook == null) {
            return InteractionResult.PASS;
        }
        FreePlaceConfig cfg = level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be
                ? be.config()
                : normalizeConfig(null);
        List<Vec> seatPoints = cfg.seatWorldPositions(NeoForgeLevelBlockSpace.toCell(pos));
        if (seatPoints.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }

        AABB searchBox = new AABB(pos).inflate(FreePlaceOccupancyPolicy.SEAT_SEARCH_RADIUS);
        List<Entity> nearbySeats = level.getEntities((Entity) null, searchBox,
                e -> EntitySelector.NO_SPECTATORS.test(e) && hook.isSeatEntity(e));

        int count = seatPoints.size();
        Entity[] matchedEntities = new Entity[count];
        List<SeatSlotState> slots = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Vec pt = seatPoints.get(i);
            Entity existing = findSeatNear(nearbySeats, pt);
            matchedEntities[i] = existing;
            if (existing == null || existing.getPassengers().isEmpty()) {
                slots.add(SeatSlotState.empty(i, pt));
            } else if (existing.hasPassenger(player)) {
                slots.add(SeatSlotState.player(i, pt, player.getUUID()));
            } else if (existing.getFirstPassenger() instanceof Player occupant) {
                slots.add(SeatSlotState.player(i, pt, occupant.getUUID()));
            } else {
                slots.add(SeatSlotState.nonPlayer(i, pt));
            }
        }

        Vec3 click = hit.getLocation();
        SeatDecision decision = FreePlaceOccupancyPolicy.decideSeat(
                slots, new Vec(click.x, click.y, click.z), player.getUUID());
        return switch (decision) {
            case SeatDecision.DismountOwn dismount -> {
                Entity preferredEntity = matchedEntities[dismount.slotIndex()];
                if (preferredEntity != null) {
                    preferredEntity.ejectPassengers();
                }
                yield InteractionResult.SUCCESS;
            }
            case SeatDecision.SitInSlot sit -> {
                Entity existing = matchedEntities[sit.slotIndex()];
                if (existing != null) {
                    if (sit.evictNonPlayer()) {
                        existing.ejectPassengers();
                    }
                    configureSeatEntity(existing, pos, sit.slotIndex());
                    yield player.startRiding(existing, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
                }
                Entity seat = hook.createSeatEntity(level);
                if (seat == null) {
                    yield InteractionResult.PASS;
                }
                Vec pt = seatPoints.get(sit.slotIndex());
                seat.setPos(pt.x(), pt.y(), pt.z());
                configureSeatEntity(seat, pos, sit.slotIndex());
                level.addFreshEntity(seat);
                yield player.startRiding(seat, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            case SeatDecision.NoAvailableSeat ignored -> InteractionResult.PASS;
        };
    }

    private static void configureSeatEntity(Entity seat, BlockPos pos, int slotIndex) {
        FreePlaceNbtCodec.tagSeatAnchor(seat, pos);
        if (seat instanceof HexieSeatEntity hse) {
            hse.setSeatAnchor(pos, HexieSeatEntity.DEFAULT_SEAT_EYE_HEIGHT, slotIndex);
        }
    }

    private static Entity findSeatNear(List<Entity> seats, Vec pt) {
        for (Entity e : seats) {
            if (FreePlaceOccupancyPolicy.isWithinSeatMatchDistance(pt, new Vec(e.getX(), e.getY(), e.getZ()))) {
                return e;
            }
        }
        return null;
    }

    public static boolean isEditTool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return FreePlaceOccupancyPolicy.isEditToolId(itemIdOf(stack), FreePlaceBlockType.fromItem(stack) != null);
    }

    private static BlockId itemIdOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return BlockId.AIR;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id == null ? BlockId.AIR : new BlockId(id.getNamespace(), id.getPath());
    }

    private static ResourceLocation toResourceLocation(BlockId id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    private static AABB toMcAabb(willow.train.hexie.base.spatial.model.AABB box) {
        return new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }
}
