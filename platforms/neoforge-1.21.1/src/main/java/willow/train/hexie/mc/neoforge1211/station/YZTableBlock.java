package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import willow.train.hexie.base.space.payload.TableMealData;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;

/** Hard-seat passenger compartment table ({@code hexie:yz_table}). */
public class YZTableBlock extends HorizontalBlockBase implements HexieWrenchable, EntityBlock {
    public YZTableBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        var shape = getCollisionShape(state,level,pos,context);
        if (level.getBlockEntity(pos) instanceof MealTableEntity table) {
            double r = TableMealData.RADIUS;
            for (var cup : table.meals().cups())
                shape = Shapes.or(shape, Block.box(cup.x()-r,15,cup.z()-r,cup.x()+r,18,cup.z()+r));
        }
        return shape;
    }

    @Override public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FacilityCollision.ForYZTableBlock.getShape(state, level, pos, context);
    }

    @Override public void animateTick(BlockState state, Level level, BlockPos pos, net.minecraft.util.RandomSource random) {
        if (level.getBlockEntity(pos) instanceof MealTableEntity table) {
            for (var cup : table.meals().cups()) {
                if (cup.bites() != TableMealData.EMPTY_CUP)
                    level.addParticle(net.minecraft.core.particles.ParticleTypes.WHITE_SMOKE,
                            pos.getX()+cup.x()/16,pos.getY()+1.14,pos.getZ()+cup.z()/16,0,.015,0);
            }
        }
    }

    @Override public MealTableEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new MealTableEntity(pos, state);
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                        Player player, InteractionHand hand, BlockHitResult hit) {
        var v = hit.getLocation();
        if (NoodleDining.table(player, hand, NoodleDining.Target.world(pos),
                (v.x-pos.getX())*16, (v.z-pos.getZ())*16, hit.getDirection().getStepY() == 1))
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        return super.useItemOn(stack,state,level,pos,player,hand,hit);
    }

    @Override public void onBlockStateChange(net.minecraft.world.level.LevelReader world, BlockPos pos,
                                             BlockState before, BlockState after) {
        super.onBlockStateChange(world,pos,before,after);
        if (world instanceof Level level && !level.isClientSide && before.is(this) && after.is(this)
                && before.getValue(FACING) != after.getValue(FACING)
                && level.getBlockEntity(pos) instanceof MealTableEntity table) {
            int turns = after.getValue(FACING).get2DDataValue() - before.getValue(FACING).get2DDataValue();
            table.update(table.meals().rotateCW(turns));
        }
    }

    @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!level.isClientSide && !moving && !state.is(next.getBlock())
                && level.getBlockEntity(pos) instanceof MealTableEntity table) {
            for (var cup : table.meals().cups()) Block.popResource(level,pos,NoodleDining.take(cup,level));
        }
        super.onRemove(state,level,pos,next,moving);
    }
}
