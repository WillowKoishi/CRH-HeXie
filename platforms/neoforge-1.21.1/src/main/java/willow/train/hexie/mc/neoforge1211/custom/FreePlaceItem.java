package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 adapter for the Free Place (随心放) BlockItem implementing {@link FreePlaceBlockType}
 * 1:1 with reference: fixed seat/AC model identity, canonical {@code Item.BY_BLOCK} registration,
 * {@code onItemUseFirst}, overhanging roof hit delegation to {@link FreePlacePlacementController},
 * and localized tooltips.
 */
public class FreePlaceItem extends BlockItem implements FreePlaceBlockType {
    private static final FreePlacePlacementController PLACEMENT_CONTROLLER = new FreePlacePlacementController();
    private final FreePlaceModel model;

    public FreePlaceItem(Block block, FreePlaceModel model, Properties properties) {
        super(block, properties);
        this.model = model;
    }

    public String fixedModelId() {
        return defaultModelId();
    }

    public static Component displayComponent(FreePlaceModel model) {
        FreePlaceModel safe = model == null ? FreePlaceModel.HARD_SEAT : model;
        return Component.translatableWithFallback(safe.translationKey(), safe.displayName());
    }

    @Override
    public String getDescriptionId() {
        if (model == null || model.itemId().equals(model.blockId())) {
            return super.getDescriptionId();
        }
        return "item." + model.itemId().namespace() + "." + model.itemId().path();
    }

    @Override
    public void registerBlocks(Map<Block, Item> blockToItemMap, Item item) {
        // Keep the hard-seat item as the shared block's canonical Item.BY_BLOCK entry; dedicated pack blocks register themselves.
        if (model == null || model == FreePlaceModel.HARD_SEAT || model.itemId().equals(model.blockId())) {
            super.registerBlocks(blockToItemMap, item);
        }
    }

    @Override
    public String defaultModelId() {
        if (model != null) {
            return model.id();
        }
        return getBlock() instanceof FreePlaceBlockType type ? type.defaultModelId() : FreePlaceModel.HARD_SEAT.id();
    }

    @Override
    public FreePlaceModel[] placementModels() {
        if (model != null) {
            return new FreePlaceModel[]{model};
        }
        return getBlock() instanceof FreePlaceBlockType type
                ? type.placementModels()
                : FreePlaceBlockType.super.placementModels();
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Player player = context.getPlayer();
        Block clickedBlock = context.getLevel().getBlockState(context.getClickedPos()).getBlock();
        // Clicking an already-placed FreePlace block without sneaking opens its editor via FreePlaceBlock.useItemOn
        if ((player == null || !player.isShiftKeyDown()) && clickedBlock instanceof FreePlaceBlockType) {
            return InteractionResult.PASS;
        }
        return handlePlaceUse(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return handlePlaceUse(context);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide && CustomClientHooks.handleFreePlaceAir(hand)) {
            return InteractionResultHolder.success(stack);
        }
        return super.use(level, player, hand);
    }

    private InteractionResult handlePlaceUse(UseOnContext context) {
        if (context.getLevel().isClientSide) {
            boolean handled = CustomClientHooks.handleFreePlaceBlock(
                    context.getClickedPos(), context.getClickedFace(), context.getClickLocation(), context.getHand());
            return handled ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        FreePlaceModel placedModel = FreePlaceModel.fromId(FreePlaceNbtCodec.readItemModelId(stack));
        tooltip.add(Component.translatable("tooltip.hexie.free_place.model", displayComponent(placedModel))
                .withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("tooltip.hexie.free_place.place_hint").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.free_place.edit_hint").withStyle(ChatFormatting.GRAY));
    }

    /**
     * Delegates overhanging {@link FreePaintRoofBlock} collision ray-sweep to {@code :core}
     * {@link FreePlacePlacementController#findOverhangingRoofHit}.
     */
    public static BlockHitResult findOverhangingRoofHit(Level level, Player player) {
        return findOverhangingRoofHit(level, player, 1.0f);
    }

    public static BlockHitResult findOverhangingRoofHit(Level level, Player player, float partialTick) {
        if (level == null || player == null) {
            return null;
        }
        double reach = player.blockInteractionRange();
        Vec3 eye = player.getEyePosition(partialTick);
        Vec3 view = player.getViewVector(partialTick);
        Block roofBlock = NeoForgeCustomRegistries.FREE_PAINT_ROOF.get();
        CollisionContext ctx = CollisionContext.of(player);
        return PLACEMENT_CONTROLLER.findOverhangingRoofHit(
                        new Vec(eye.x, eye.y, eye.z),
                        new Vec(view.x, view.y, view.z),
                        reach,
                        cell -> roofCollisionBoxes(level, roofBlock, ctx, cell))
                .map(hit -> new BlockHitResult(
                        new Vec3(hit.hitPos().x(), hit.hitPos().y(), hit.hitPos().z()),
                        NeoForgeLevelBlockSpace.toDirection(hit.face()),
                        NeoForgeLevelBlockSpace.toBlockPos(hit.cell()),
                        false))
                .orElse(null);
    }

    private static List<willow.train.hexie.base.spatial.model.AABB> roofCollisionBoxes(
            Level level, Block roofBlock, CollisionContext ctx, Cell cell) {
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
        if (!level.hasChunkAt(pos)) {
            return List.of();
        }
        BlockState state = level.getBlockState(pos);
        if (!state.is(roofBlock)) {
            return List.of();
        }
        VoxelShape shape = state.getCollisionShape(level, pos, ctx);
        if (shape.isEmpty()) {
            return List.of();
        }
        List<AABB> mcBoxes = shape.toAabbs();
        List<willow.train.hexie.base.spatial.model.AABB> out = new ArrayList<>(mcBoxes.size());
        for (AABB box : mcBoxes) {
            out.add(new willow.train.hexie.base.spatial.model.AABB(
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
        }
        return out;
    }
}
