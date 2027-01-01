package willow.train.hexie.mc.neoforge1211.luggage;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.payload.SuitcaseCellData;
import willow.train.hexie.luggage.SuitcaseCatalog;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlock;

/**
 * Rolling suitcase item ({@code hexie:suitcase}).
 *
 * <ul>
 *   <li>Right-clicking air NEVER opens the container — must be placed on the floor or a luggage rack first;</li>
 *   <li>Right-clicking a luggage rack places it flat onto the rack slot with random 4-way orientation;</li>
 *   <li>Shift + Right-clicking a floor surface places it standing upright (world &amp; assembled carriages).</li>
 * </ul>
 */
public final class SuitcaseItem extends BlockItem {
    private final String defaultStyleId;

    public SuitcaseItem(Block block, Properties properties) {
        this(block, SuitcaseCatalog.STANDARD_NAVY_ID, properties);
    }

    public SuitcaseItem(Block block, String defaultStyleId, Properties properties) {
        super(block, properties.stacksTo(1));
        this.defaultStyleId = defaultStyleId != null ? defaultStyleId : SuitcaseCatalog.STANDARD_NAVY_ID;
    }

    public String defaultStyleId() {
        return defaultStyleId;
    }

    @Override
    public boolean canFitInsideContainerItems() {
        return false;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        // Must be placed down before opening; never open while rolling in hand.
        return InteractionResultHolder.pass(player.getItemInHand(hand));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        Level level = context.getLevel();
        BlockPos clickedPos = context.getClickedPos();
        BlockState clickedState = level.getBlockState(clickedPos);
        if (clickedState.getBlock() instanceof FreePlaceBlock fp && fp.isLuggageRack() && !player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        if (!player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }
        BlockPlaceContext placeCtx = new BlockPlaceContext(context);
        if (!placeCtx.canPlace()) {
            return InteractionResult.FAIL;
        }
        BlockPos placePos = placeCtx.getClickedPos();
        ItemStack stackSnapshot = context.getItemInHand().copyWithCount(1);
        InteractionResult placed = super.place(placeCtx);
        if (placed.consumesAction() && !level.isClientSide
                && level.getBlockEntity(placePos) instanceof SuitcaseBlockEntity be) {
            Vec3 loc = context.getClickLocation();
            float ox = (float) MathClamp.clamp(loc.x - placePos.getX() - 0.5, -SuitcaseCellData.MAX_OFFSET, SuitcaseCellData.MAX_OFFSET);
            float oz = (float) MathClamp.clamp(loc.z - placePos.getZ() - 0.5, -SuitcaseCellData.MAX_OFFSET, SuitcaseCellData.MAX_OFFSET);
            float yaw = player.getYRot();
            be.loadFromPlacedStack(stackSnapshot, yaw, ox, oz, level.registryAccess());
            level.playSound(null, placePos, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 0.7f, 1.15f);
        }
        return placed;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        int used = SuitcaseDataComponents.occupiedSlotCount(stack);
        int total = SuitcaseDataComponents.style(stack).containerSlots();
        tooltip.add(Component.translatable("tooltip.hexie.suitcase.slots", used, total)
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.suitcase.hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
