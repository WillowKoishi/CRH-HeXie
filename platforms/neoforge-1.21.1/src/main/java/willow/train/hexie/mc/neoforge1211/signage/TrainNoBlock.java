package willow.train.hexie.mc.neoforge1211.signage;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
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
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;

/** Editable upper-panel carriage number plate block ({@code train_no_block}). */
public class TrainNoBlock extends EditableSignBlock<CarriageNoSignEntity> {
    public static final MapCodec<TrainNoBlock> CODEC = simpleCodec(TrainNoBlock::new);
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    public static final EnumProperty<UpperPanelTypes> TYPE = EnumProperty.create("type", UpperPanelTypes.class);
    private static final Random DROP_RANDOM = new Random();

    public TrainNoBlock(BlockBehaviour.Properties properties) {
        super(properties, SignageEditorKind.CARRIAGE_NO_SIGN, CarriageNoSignEntity.class,
                CarriageNoSignEditMenu::openStatic, true);
        this.registerDefaultState(this.defaultBlockState()
                .setValue(HINGE, DoorHingeSide.LEFT)
                .setValue(TYPE, UpperPanelTypes.P25BA));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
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

    @Override
    public InteractionResult interact(BlockState state, Level level, BlockPos pos,
                                      Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof CarriageNoSignEntity entity)) return InteractionResult.PASS;
        if (!player.getItemInHand(hand).isEmpty()) return super.interact(state, level, pos, player, hand, hit);
        entity.mirror();
        entity.setChanged();
        if (!level.isClientSide) entity.sendData();
        return InteractionResult.sidedSuccess(level.isClientSide);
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
