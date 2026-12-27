package willow.train.hexie.compat.create.dining;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.AllItems;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.station.DiningItems;

/** A single bamboo tray. Its contents remain visible and retrievable even without a basin. */
public final class SteamerBlock extends Block {
    static final EnumProperty<Contents> CONTENTS = EnumProperty.create("contents", Contents.class);
    private static final VoxelShape SHAPE = box(1, 0, 1, 15, 6, 15);

    public enum Contents implements StringRepresentable {
        EMPTY, DOUGH, RAW_BAOZI, MANTOU, BAOZI;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }

        ItemStack stack() {
            return switch (this) {
                case EMPTY -> ItemStack.EMPTY;
                case DOUGH -> AllItems.DOUGH.asStack();
                case RAW_BAOZI -> DiningItems.RAW_BAOZI.toStack();
                case MANTOU -> DiningItems.MANTOU.toStack();
                case BAOZI -> DiningItems.BAOZI.toStack();
            };
        }
    }

    SteamerBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(CONTENTS, Contents.EMPTY));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(SteamerBlock::new);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(CONTENTS);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
                                               Player player, InteractionHand hand, BlockHitResult hit) {
        Contents input = held.is(AllItems.DOUGH.get()) ? Contents.DOUGH
                : held.is(DiningItems.RAW_BAOZI.get()) ? Contents.RAW_BAOZI : Contents.EMPTY;
        if (input == Contents.EMPTY || state.getValue(CONTENTS) != Contents.EMPTY) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide && level.setBlockAndUpdate(pos, state.setValue(CONTENTS, input))) {
            held.consume(1, player);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                Player player, BlockHitResult hit) {
        Contents contents = state.getValue(CONTENTS);
        if (contents == Contents.EMPTY || !player.getMainHandItem().isEmpty()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide && level.setBlockAndUpdate(pos, state.setValue(CONTENTS, Contents.EMPTY))) {
            player.getInventory().placeItemBackInInventory(contents.stack());
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!level.isClientSide && !next.is(this) && !moving) {
            popResource(level, pos, state.getValue(CONTENTS).stack());
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("block.hexie.steamer.tooltip").withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("block.hexie.steamer.use").withStyle(ChatFormatting.GRAY));
    }
}
