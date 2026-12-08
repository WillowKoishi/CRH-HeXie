package willow.train.hexie.mc.neoforge1211.signage;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.signage.SignageToolService;

/** Standalone editable carriage type &amp; serial sign block ({@code hexie:carriage_type_sign}). */
public final class CarriageTypeSignBlock extends SignBlockBase implements HexieWrenchable {
    public static final MapCodec<CarriageTypeSignBlock> CODEC = simpleCodec(CarriageTypeSignBlock::new);

    public CarriageTypeSignBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SignCollision.panelShape(state);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CarriageTypeSignEntity(pos, state);
    }

    private InteractionResult interact(Level level, BlockPos pos, Player player, InteractionHand hand) {
        if (!player.getItemInHand(hand).is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) {
            return InteractionResult.PASS;
        }
        if (!SignageToolService.canOpenEditor(
                SignageToolService.SignageEditorKind.CARRIAGE_TYPE_SIGN,
                SignageToolService.SignageTool.COLORED_BRUSH,
                SignageToolService.SignageTool.OTHER,
                player.isShiftKeyDown(),
                false,
                player.mayBuild(),
                player.isSpectator(),
                false)) {
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide && player instanceof ServerPlayer server) {
            if (!(level.getBlockEntity(pos) instanceof CarriageTypeSignEntity sign)
                    || !CarriageTypeSignEditMenu.openStatic(server, sign)) {
                return InteractionResult.FAIL;
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        return InteractionResults.toItemResult(interact(level, pos, player, hand));
    }
}
