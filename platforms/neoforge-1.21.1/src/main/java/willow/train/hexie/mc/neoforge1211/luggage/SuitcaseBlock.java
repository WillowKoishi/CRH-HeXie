package willow.train.hexie.mc.neoforge1211.luggage;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.SuitcaseCellData;
import willow.train.hexie.base.spatial.model.AABB;

/**
 * Standing floor suitcase block ({@code hexie:suitcase}).
 *
 * <ul>
 *   <li>Renders exclusively via HeXieRenderEngine ({@link RenderShape#INVISIBLE}, zero BER);</li>
 *   <li>Zero collision shape ({@link Shapes#empty()}) so passengers never snag in narrow aisles;</li>
 *   <li>Right-click opens the 18-slot container (must be placed down to open);</li>
 *   <li>Empty-hand Shift + Right-click picks up the entire suitcase with contents preserved.</li>
 * </ul>
 */
public final class SuitcaseBlock extends BaseEntityBlock {
    public static final MapCodec<SuitcaseBlock> CODEC = simpleCodec(SuitcaseBlock::new);

    public SuitcaseBlock(BlockBehaviour.Properties properties) {
        super(properties);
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
        return new SuitcaseBlockEntity(pos, state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        SuitcaseCellData data = (level.getBlockEntity(pos) instanceof SuitcaseBlockEntity be)
                ? be.cellData() : SuitcaseCellData.DEFAULT;
        AABB b = data.selectionBounds();
        return Shapes.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.isSpectator()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (player.isShiftKeyDown()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        return openMenu(level, pos, player)
                ? ItemInteractionResult.sidedSuccess(level.isClientSide)
                : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (player.isSpectator()) return InteractionResult.PASS;
        if (player.isShiftKeyDown()) {
            if (!player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof SuitcaseBlockEntity be) {
                ItemStack picked = be.toItemStack();
                level.removeBlock(pos, false);
                player.setItemInHand(InteractionHand.MAIN_HAND, picked);
                player.inventoryMenu.broadcastChanges();
                level.playSound(null, pos, SoundEvents.ARMOR_EQUIP_GENERIC.value(), SoundSource.BLOCKS, 0.7f, 1.15f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return openMenu(level, pos, player) ? InteractionResult.sidedSuccess(level.isClientSide) : InteractionResult.PASS;
    }

    private static boolean openMenu(Level level, BlockPos pos, Player player) {
        if (!(level.getBlockEntity(pos) instanceof SuitcaseBlockEntity be)) return false;
        if (!level.isClientSide && player instanceof ServerPlayer sp) {
            sp.openMenu(be);
            level.playSound(null, pos, SoundEvents.BARREL_OPEN, SoundSource.BLOCKS, 0.45f, 1.35f);
        }
        return true;
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof SuitcaseBlockEntity be) {
            return List.of(be.toItemStack());
        }
        return List.of(new ItemStack(this));
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target,
                                       LevelReader level, BlockPos pos, Player player) {
        if (level.getBlockEntity(pos) instanceof SuitcaseBlockEntity be) {
            return be.toItemStack();
        }
        return new ItemStack(this);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && player.isCreative()
                && level.getBlockEntity(pos) instanceof SuitcaseBlockEntity be && !be.isEmpty()) {
            Block.popResource(level, pos, be.toItemStack());
        }
        return super.playerWillDestroy(level, pos, state, player);
    }
}
