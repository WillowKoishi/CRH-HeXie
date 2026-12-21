package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.signage.SignageToolService.ActionKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/** Installs or swaps passenger displays on the owning panel. */
@EventBusSubscriber(modid = HexieCore.MOD_ID)
public final class PassengerDisplayInstallation {
    private PassengerDisplayInstallation() {}

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        var player = event.getEntity();
        if (event.getLevel() != player.level()) return;
        if (event.getItemStack().getItem() instanceof PassengerDisplayItem item) {
            PartStructures.Root root = PartStructures.resolve(event.getLevel(), event.getPos());
            if (root == null || !PassengerDisplayPanel.supports(root.state().getBlock())) return;
            event.setCanceled(true);
            event.setCancellationResult(install(new UseOnContext(player, event.getHand(), event.getHitVec()), item.isNumber()));
            return;
        }
        if (event.getHand() != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty()
                || !player.getOffhandItem().isEmpty() || player.isSpectator() || !player.mayBuild()) {
            return;
        }
        PartStructures.Root root = PartStructures.resolve(event.getLevel(), event.getPos());
        if (root == null || !PassengerDisplayPanel.supports(root.state().getBlock())
                || !PanelAttachmentHit.displayRegion(event.getLevel(), root, event.getHitVec())) {
            return;
        }
        var context = new UseOnContext(player, event.getHand(), event.getHitVec());
        if (PanelEdits.action(context, root.state(), SignageTool.EMPTY_HAND, null) != ActionKind.SWAP_DISPLAY) return;

        event.setCanceled(true);
        BlockState swapped = root.state().setValue(PanelDisplayMount.PROPERTY,
                PanelDisplayMount.get(root.state()).swap());
        boolean changed = change(event.getLevel(), root, swapped, context);
        event.setCancellationResult(changed
                ? InteractionResult.sidedSuccess(event.getLevel().isClientSide)
                : InteractionResult.FAIL);
    }

    public static InteractionResult install(UseOnContext context, boolean number) {
        var player = context.getPlayer();
        if (!PanelEdits.permitted(context, context.getClickedPos())) return InteractionResult.FAIL;
        Level level = context.getLevel();
        PartStructures.Root root = PartStructures.resolve(level, context.getClickedPos());
        if (root == null || !PassengerDisplayPanel.supports(root.state().getBlock())) {
            return InteractionResult.PASS;
        }
        SignageTool tool = number ? SignageTool.CARRIAGE_NUMBER_DISPLAY_ITEM : SignageTool.ELECTRONIC_SIGNAGE_ITEM;
        ActionKind action = PanelEdits.action(context, root.state(), tool, null);
        if (action == ActionKind.FAIL) return InteractionResult.FAIL;
        if (action != ActionKind.INSTALL_DISPLAY) return InteractionResult.PASS;

        PanelDisplayMount current = PanelDisplayMount.get(root.state());
        PanelDisplayMount next = current.add(number);
        PanelDisplayColumn column = PanelDisplayColumn.fromClick(root.state(), root.pos(), context.getClickedPos());
        if (column == null) return InteractionResult.FAIL;
        if (current == next && PanelDisplayColumn.get(root.state()) == column) return InteractionResult.FAIL;
        BlockState installed = root.state()
                .setValue(PanelDisplayMount.PROPERTY, next)
                .setValue(PanelDisplayColumn.PROPERTY, column);
        if (!change(level, root, installed, context)) return InteractionResult.FAIL;
        if (current != next && !level.isClientSide && !player.isCreative()) {
            context.getItemInHand().shrink(1);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    public static boolean isRoot(BlockState state) {
        if (state == null) return false;
        if (!PassengerDisplayPanel.isRoot(state)) return false;
        if (state.getBlock() instanceof PartStructure part) {
            return part.partRoot(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, state).equals(BlockPos.ZERO);
        }
        return true;
    }

    private static boolean change(Level level, PartStructures.Root root, BlockState next, UseOnContext context) {
        boolean changed = PanelEdits.replace(context, root.pos(), root.state(), next, () -> {});
        if (changed && !level.isClientSide) {
            level.playSound(null, root.pos(), SoundEvents.METAL_PLACE, SoundSource.BLOCKS, 0.6f, 1.1f);
        }
        return changed;
    }
}
