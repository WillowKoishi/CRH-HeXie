package willow.train.hexie.mc.neoforge1211.signage;

import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/** Static signs edited with a colored brush. Extendable panels handle placement before editing. */
public abstract class EditableSignBlock<T extends BlockEntity> extends SignBlockBase implements HexieWrenchable {
    private final SignageEditorKind kind;
    private final Class<T> entityType;
    private final BiPredicate<ServerPlayer, T> openEditor;
    private final boolean extendable;

    protected EditableSignBlock(BlockBehaviour.Properties properties, SignageEditorKind kind, Class<T> entityType,
                                BiPredicate<ServerPlayer, T> openEditor, boolean extendable) {
        super(properties);
        this.kind = kind;
        this.entityType = entityType;
        this.openEditor = openEditor;
        this.extendable = extendable;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SignCollision.panelShape(state);
    }

    public InteractionResult interact(BlockState state, Level level, BlockPos pos,
                                      Player player, InteractionHand hand, BlockHitResult hit) {
        if (!player.getItemInHand(hand).is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) {
            return InteractionResult.PASS;
        }
        if (!SignageToolService.canOpenEditor(kind, SignageTool.COLORED_BRUSH, SignageTool.OTHER,
                player.isShiftKeyDown(), false, player.mayBuild(), player.isSpectator(), false)) {
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide && player instanceof ServerPlayer server) {
            BlockEntity entity = level.getBlockEntity(pos);
            if (!entityType.isInstance(entity) || !openEditor.test(server, entityType.cast(entity))) {
                return InteractionResult.FAIL;
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return interact(state, level, pos, player, InteractionHand.MAIN_HAND, hit);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (extendable) {
            var extension = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
            if (extension != null) return extension;
        }
        return InteractionResults.toItemResult(interact(state, level, pos, player, hand, hit));
    }
}
