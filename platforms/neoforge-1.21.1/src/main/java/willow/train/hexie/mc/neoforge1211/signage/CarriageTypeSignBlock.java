package willow.train.hexie.mc.neoforge1211.signage;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;

/** Standalone editable carriage type &amp; serial sign block ({@code hexie:carriage_type_sign}). */
public final class CarriageTypeSignBlock extends EditableSignBlock<CarriageTypeSignEntity> {
    public static final MapCodec<CarriageTypeSignBlock> CODEC = simpleCodec(CarriageTypeSignBlock::new);

    public CarriageTypeSignBlock(BlockBehaviour.Properties properties) {
        super(properties, SignageEditorKind.CARRIAGE_TYPE_SIGN, CarriageTypeSignEntity.class,
                CarriageTypeSignEditMenu::openStatic, false);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CarriageTypeSignEntity(pos, state);
    }
}
