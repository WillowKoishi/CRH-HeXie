package willow.train.hexie.mc.neoforge1211.signage;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;

/** Editable carriage speed-limit slab sign ({@code train_speed_block}). */
public class TrainSpeedSignBlock extends EditableSignBlock<TrainSpeedSignEntity> {
    public static final MapCodec<TrainSpeedSignBlock> CODEC = simpleCodec(TrainSpeedSignBlock::new);
    public static final EnumProperty<SlabTypes> TYPE = EnumProperty.create("type", SlabTypes.class);

    public TrainSpeedSignBlock(BlockBehaviour.Properties properties) {
        super(properties, SignageEditorKind.TRAIN_SPEED_SIGN, TrainSpeedSignEntity.class,
                TrainSpeedSignEditMenu::openStatic, false);
        this.registerDefaultState(this.defaultBlockState().setValue(TYPE, SlabTypes.S25B));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SignCollision.speedSlabShape();
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TrainSpeedSignEntity(pos, state);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return super.getStateForPlacement(context).setValue(TYPE, SlabTypes.S25B);
    }

    public BlockState getStateForPlacement(BlockPlaceContext context, Direction direction, SlabTypes type) {
        return super.getStateForPlacement(context).setValue(TYPE, type).setValue(FACING, direction);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(TYPE);
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        return PanelConversionRegistry.matchSlabType(state.getValue(TYPE), this).asItem().getDefaultInstance();
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of(PanelConversionRegistry.matchSlabType(state.getValue(TYPE), this).asItem().getDefaultInstance());
    }
}
