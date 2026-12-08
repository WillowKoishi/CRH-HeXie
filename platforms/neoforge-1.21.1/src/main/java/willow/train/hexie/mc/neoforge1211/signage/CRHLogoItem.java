package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;

/** CRH Harmony ("和谐号") side emblem item ({@code crh_logo}). */
public final class CRHLogoItem extends Item {
    public CRHLogoItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        var player = context.getPlayer();
        BlockState state = level.getBlockState(context.getClickedPos());
        PartStructures.Root resolved = PartStructures.resolve(level, context.getClickedPos());
        if (resolved != null) state = resolved.state();
        if (!(state.getBlock() instanceof VehicleMarkingSurface panel) || player == null) {
            return InteractionResult.PASS;
        }
        if (level != player.level() || !player.mayBuild() || player.isSpectator()) {
            return InteractionResult.FAIL;
        }
        BlockPos root = resolved != null ? resolved.pos() : panel.markingRoot(level, context.getClickedPos(), state);
        if (!(level.getBlockEntity(root) instanceof VehicleMarkingSurface.VehicleMarkings entity)) return InteractionResult.FAIL;
        int slot = panel.markingSlot(state, root, context.getClickLocation());
        if (entity.harmony(slot) != 0) return InteractionResult.PASS;
        if (!level.isClientSide) {
            entity.attachHarmony(slot);
            if (!player.getAbilities().instabuild) context.getItemInHand().shrink(1);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
