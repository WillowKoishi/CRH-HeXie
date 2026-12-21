package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.signage.PanelAttachmentPicker.HitResult;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.signage.SignageToolService.ActionKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/** Static panel edits validate the clicked face and every cell of both footprints. */
final class PanelEdits {
    private PanelEdits() {}

    static boolean permitted(UseOnContext context, BlockPos pos) {
        var player = context.getPlayer();
        Level level = context.getLevel();
        return player != null && player.level() == level && !player.isSpectator() && player.mayBuild()
                && level.isLoaded(pos) && level.mayInteract(player, pos)
                && player.mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand());
    }

    static ActionKind action(UseOnContext context, BlockState state, SignageTool tool, HitResult hit) {
        var player = context.getPlayer();
        if (player == null) return ActionKind.FAIL;
        BlockId id = PanelConversionRegistry.blockId(state.getBlock());
        // Empty hands reach this point only after a click inside the installed display column.
        return SignageToolService.resolveInteraction(
                id == null ? BlockId.AIR : id, tool, SignageTool.EMPTY_HAND,
                player.isShiftKeyDown(), false, player.mayBuild(), player.isSpectator(),
                PanelDisplayMount.get(state).hasNumber(), tool == SignageTool.EMPTY_HAND,
                hit, -1, false, state.getBlock() instanceof VehicleMarkingSurface).action();
    }

    static boolean replace(UseOnContext context, BlockPos root, BlockState before, BlockState after, Runnable update) {
        Level level = context.getLevel();
        if (!level.isLoaded(root) || !level.getBlockState(root).equals(before)) return false;
        var previous = cells(level, root, before);
        var next = before == after ? previous : cells(level, root, after);
        return PartInstallation.replace(level, previous, next, at -> false, at -> permitted(context, at), update);
    }

    private static Map<BlockPos, BlockState> cells(Level level, BlockPos root, BlockState state) {
        return state.getBlock() instanceof PartStructure part
                ? part.partCells(level, root, state) : Map.of(root, state);
    }
}
