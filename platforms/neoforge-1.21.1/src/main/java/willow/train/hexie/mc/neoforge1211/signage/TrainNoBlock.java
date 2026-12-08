package willow.train.hexie.mc.neoforge1211.signage;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageToolService;

/** Editable upper-panel carriage number plate block ({@code train_no_block}). */
public class TrainNoBlock extends SignBlockBase implements HexieWrenchable {
    public static final MapCodec<TrainNoBlock> CODEC = simpleCodec(TrainNoBlock::new);
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    public static final EnumProperty<UpperPanelTypes> TYPE = EnumProperty.create("type", UpperPanelTypes.class);
    private static final Random DROP_RANDOM = new Random();

    public TrainNoBlock(BlockBehaviour.Properties properties) {
        super(properties);
        this.registerDefaultState(this.defaultBlockState()
                .setValue(HINGE, DoorHingeSide.LEFT)
                .setValue(TYPE, UpperPanelTypes.P25BA));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SignCollision.panelShape(state);
    }

    public DoorHingeSide getHinge(BlockPlaceContext context) {
        return computeHinge(context);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return super.getStateForPlacement(context)
                .setValue(HINGE, getHinge(context))
                .setValue(TYPE, UpperPanelTypes.P25BA);
    }

    public BlockState getStateForPlacement(BlockPlaceContext context, DoorHingeSide hinge, UpperPanelTypes type) {
        return super.getStateForPlacement(context)
                .setValue(HINGE, hinge)
                .setValue(TYPE, type);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CarriageNoSignEntity(pos, state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(HINGE, TYPE);
    }

    public InteractionResult interact(BlockState state, Level level, BlockPos pos,
                                      Player player, InteractionHand hand, BlockHitResult hit) {
        BlockEntity be = level.getBlockEntity(pos);
        if (!(be instanceof CarriageNoSignEntity entity)) return InteractionResult.PASS;
        if (player.getItemInHand(hand).is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) {
            if (!SignageToolService.canOpenEditor(
                    SignageToolService.SignageEditorKind.CARRIAGE_NO_SIGN,
                    SignageToolService.SignageTool.COLORED_BRUSH,
                    SignageToolService.SignageTool.OTHER,
                    player.isShiftKeyDown(),
                    false,
                    player.mayBuild(),
                    player.isSpectator(),
                    false)) {
                return InteractionResult.FAIL;
            }
            if (!level.isClientSide && player instanceof ServerPlayer server
                    && !CarriageNoSignEditMenu.openStatic(server, entity)) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (player.getItemInHand(hand).isEmpty()) {
            entity.mirror();
            entity.setChanged();
            if (!level.isClientSide) entity.sendData();
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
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
        ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
        if (ext != null) return ext;
        return InteractionResults.toItemResult(interact(state, level, pos, player, hand, hit));
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        return PanelConversionRegistry.matchUpperType(state.getValue(TYPE), this).asItem().getDefaultInstance();
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        ItemStack base = PanelConversionRegistry.matchUpperType(state.getValue(TYPE), this).asItem().getDefaultInstance();
        int level = SignTypography.negativeBinomialTrials(0.8f, 2, DROP_RANDOM);
        return switch (level) {
            case 1 -> List.of(base, Items.PAPER.getDefaultInstance());
            case 2 -> List.of(base, NeoForgeSignageRegistries.STICKER_ITEM.get().getDefaultInstance());
            default -> List.of(base);
        };
    }
}
