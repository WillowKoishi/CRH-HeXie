package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import java.util.List;

/** Model Workbench ("忘了") tool item: edits existing anchor/collider or places a new anchor and opens studio. */
public class ModelWorkbenchItem extends BlockItem {
    public ModelWorkbenchItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos clicked = ctx.getClickedPos();
        BlockEntity be = level.getBlockEntity(clicked);
        if (be instanceof ModelWorkbenchBlockEntity) {
            if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(clicked);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (be instanceof ModelWorkbenchColliderBlockEntity proxy && proxy.anchorPos() != null) {
            if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(proxy.anchorPos());
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        InteractionResult placed = super.useOn(ctx);
        if (placed.consumesAction()) {
            BlockPos targetPos = ctx.getClickedPos().relative(ctx.getClickedFace());
            if (!level.isClientSide && level.getBlockEntity(targetPos) instanceof ModelWorkbenchBlockEntity wb
                    && wb.config().isEmpty()) {
                wb.setConfig(new SceneConfig(List.of(Node.createCube("模型")), SceneConfig.CURRENT_VERSION));
            }
            if (level.isClientSide) CustomClientHooks.openWorkbenchEditor(targetPos);
        }
        return placed;
    }
}
