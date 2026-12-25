package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.Half;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Model Workbench ("忘了") tool item: edits existing anchor/collider or places a new/copied anchor. */
public class ModelWorkbenchItem extends BlockItem {
    public static final String COPIED_SCENE_KEY = "WorkbenchCopy";
    public static final String SRC_FACING_KEY = "wb_src_facing";
    public static final String SRC_HALF_KEY = "wb_src_half";
    private static final String SRC_FLAGS_KEY = "wb_src_flags";

    public ModelWorkbenchItem(Block block, Properties properties) {
        super(block, properties);
    }

    public static ItemStack withConfig(Item item, SceneConfig config, Direction srcFacing, Half srcHalf) {
        return withConfig(item, config, sourceOrientation(srcFacing, srcHalf == Half.TOP, 0));
    }

    public static ItemStack withConfig(Item item, SceneConfig config, AnchorOrientation source) {
        ItemStack stack = new ItemStack(item);
        if (config != null && !config.isEmpty()) {
            CompoundTag copyTag = new CompoundTag();
            WorkbenchNbtCodec.writeScene(copyTag, config);
            copyTag.putString(SRC_FACING_KEY, NeoForgeLevelBlockSpace.toDirection(source.facing()).getName());
            copyTag.putBoolean(SRC_HALF_KEY, source.topHalf());
            int flags = source.flags();
            if (flags != 0) copyTag.putByte(SRC_FLAGS_KEY, (byte) flags);
            ItemData.setTagElement(stack, COPIED_SCENE_KEY, copyTag);
        }
        return stack;
    }

    /** Returns the immutable {@link CustomData} component when {@link #COPIED_SCENE_KEY} is present, or {@code null}. */
    public static @Nullable CustomData copiedSceneData(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return (data != null && data.contains(COPIED_SCENE_KEY)) ? data : null;
    }

    static @Nullable CompoundTag copiedSceneTag(ItemStack stack) {
        if (copiedSceneData(stack) == null) return null;
        CompoundTag tag = ItemData.getTagElement(stack, COPIED_SCENE_KEY);
        return tag == null || tag.isEmpty() ? null : tag;
    }

    public static boolean hasCopiedScene(ItemStack stack) {
        return copiedSceneTag(stack) != null;
    }

    public static SceneConfig readCopiedScene(ItemStack stack) {
        CompoundTag tag = copiedSceneTag(stack);
        return tag == null ? SceneConfig.EMPTY : WorkbenchNbtCodec.readScene(tag);
    }

    public static AnchorOrientation readSourceOrientation(ItemStack stack) {
        return readSourceOrientation(copiedSceneTag(stack));
    }

    public static AnchorOrientation readSourceOrientation(@Nullable CompoundTag tag) {
        if (tag == null) return AnchorOrientation.DEFAULT;
        return sourceOrientation(Direction.byName(tag.getString(SRC_FACING_KEY)), tag.getBoolean(SRC_HALF_KEY),
                tag.getByte(SRC_FLAGS_KEY));
    }

    private static AnchorOrientation sourceOrientation(@Nullable Direction direction, boolean topHalf, int flags) {
        Direction facing = direction != null && direction.getAxis().isHorizontal() ? direction : Direction.NORTH;
        return AnchorOrientation.fromFlags(NeoForgeLevelBlockSpace.toFace(facing), topHalf, flags);
    }

    public static Direction readSourceFacing(ItemStack stack) {
        return NeoForgeLevelBlockSpace.toDirection(readSourceOrientation(stack).facing());
    }

    public static Half readSourceHalf(ItemStack stack) {
        return readSourceOrientation(stack).topHalf() ? Half.TOP : Half.BOTTOM;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        ItemStack stack = ctx.getItemInHand();
        if (hasCopiedScene(stack)) {
            return super.useOn(ctx);
        }
        Level level = ctx.getLevel();
        BlockPos clicked = ctx.getClickedPos();
        BlockEntity be = level.getBlockEntity(clicked);
        if (be instanceof ModelWorkbenchBlockEntity) {
            if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(clicked);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (be instanceof ModelWorkbenchColliderBlockEntity proxy) {
            BlockPos anchor = proxy.anchorPos();
            if (anchor != null) {
                if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(anchor);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        // Compute placedPos BEFORE super.useOn(ctx) so replaceable blocks (grass/snow/water) resolve to exact placed cell!
        BlockPos placedPos = new BlockPlaceContext(ctx).getClickedPos().immutable();
        InteractionResult placed = super.useOn(ctx);
        if (placed.consumesAction() && level.isClientSide) {
            CustomClientHooks.openWorkbenchEditor(placedPos);
        }
        return placed;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        if (hasCopiedScene(stack)) {
            SceneConfig cfg = readCopiedScene(stack);
            tooltip.add(Component.literal("已复制模型 (" + cfg.roots().size() + " 根分组)").withStyle(ChatFormatting.AQUA));
        }
        tooltip.add(Component.translatable("tooltip.hexie.model_workbench.line1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.model_workbench.line2").withStyle(ChatFormatting.DARK_GRAY));
    }
}
