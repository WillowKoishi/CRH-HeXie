package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.carbody.PartInstallation;
import willow.train.hexie.mc.forge1201.carbody.PartStructures;

/** Installs or swaps electronic passenger display components directly in a panel's block state. */
@Mod.EventBusSubscriber(modid = HexieCore.MOD_ID)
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
        event.setCanceled(true);
        BlockState swapped = root.state().setValue(PanelDisplayMount.PROPERTY,
                PanelDisplayMount.get(root.state()).swap());
        boolean changed = change(event.getLevel(), root, swapped,
                new UseOnContext(player, event.getHand(), event.getHitVec()));
        event.setCancellationResult(changed
                ? InteractionResult.sidedSuccess(event.getLevel().isClientSide)
                : InteractionResult.FAIL);
    }

    public static InteractionResult install(UseOnContext context, boolean number) {
        var player = context.getPlayer();
        if (player == null || player.isSpectator() || !player.mayBuild()
                || context.getLevel() != player.level()) {
            return InteractionResult.FAIL;
        }
        Level level = context.getLevel();
        PartStructures.Root root = PartStructures.resolve(level, context.getClickedPos());
        if (root == null || !PassengerDisplayPanel.supports(root.state().getBlock())) {
            return InteractionResult.PASS;
        }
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

    private static boolean change(Level level, PartStructures.Root root, BlockState next, UseOnContext context) {
        boolean changed = PartInstallation.replace(level,
                root.structure().partCells(level, root.pos(), root.state()),
                root.structure().partCells(level, root.pos(), next),
                pos -> false,
                pos -> level.mayInteract(context.getPlayer(), pos)
                        && context.getPlayer().mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand()));
        if (changed && !level.isClientSide) {
            level.playSound(null, root.pos(), SoundEvents.METAL_PLACE, SoundSource.BLOCKS, 0.6f, 1.1f);
        }
        return changed;
    }
}
