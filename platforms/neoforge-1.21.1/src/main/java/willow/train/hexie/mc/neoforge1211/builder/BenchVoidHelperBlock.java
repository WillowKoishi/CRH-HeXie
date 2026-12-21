package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Stateless, invisible, replaceable void-helper block placed across layer {@code ly = 1} of an
 * Assembly Bench capture area whenever that layer has no real blocks yet, allowing players to place
 * their first carriage block directly in mid-air with any vanilla, HeXie, or modded {@link BlockItem}.
 */
public final class BenchVoidHelperBlock extends Block {
    private static final ThreadLocal<Boolean> SUPPRESS_ON_REMOVE = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public BenchVoidHelperBlock() {
        super(BlockBehaviour.Properties.of()
                .noCollission()
                .noOcclusion()
                .replaceable()
                .noLootTable()
                .pushReaction(PushReaction.DESTROY)
                .strength(-1.0f, 3600000.0f));
    }

    static void runSuppressingOnRemove(Runnable action) {
        suppressingOnRemove(() -> {
            action.run();
            return null;
        });
    }

    @FunctionalInterface
    interface Edit<T, E extends Exception> {
        T run() throws E;
    }

    static <T, E extends Exception> T suppressingOnRemove(Edit<T, E> edit) throws E {
        Boolean previous = SUPPRESS_ON_REMOVE.get();
        SUPPRESS_ON_REMOVE.set(Boolean.TRUE);
        try {
            return edit.run();
        } finally {
            if (Boolean.TRUE.equals(previous)) {
                SUPPRESS_ON_REMOVE.set(Boolean.TRUE);
            } else {
                SUPPRESS_ON_REMOVE.remove();
            }
        }
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.empty();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (context instanceof EntityCollisionContext entityCtx
                && entityCtx.getEntity() instanceof LivingEntity living
                && (living.getMainHandItem().getItem() instanceof BlockItem
                        || living.getOffhandItem().getItem() instanceof BlockItem)) {
            return Shapes.block();
        }
        return Shapes.empty();
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1.0f;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        super.onRemove(state, level, pos, newState, movedByPiston);
        if (level.isClientSide || Boolean.TRUE.equals(SUPPRESS_ON_REMOVE.get()) || newState.is(this)) {
            return;
        }
        if (!newState.isAir()) {
            CarriageAssemblyBenchBlockEntity.onRealBlockPlaced(level, pos);
        } else if (level instanceof ServerLevel sl) {
            BlockPos immutable = pos.immutable();
            sl.getServer().execute(() -> CarriageAssemblyBenchBlockEntity.reconcileBenchesAt(sl, immutable));
        }
    }
}
