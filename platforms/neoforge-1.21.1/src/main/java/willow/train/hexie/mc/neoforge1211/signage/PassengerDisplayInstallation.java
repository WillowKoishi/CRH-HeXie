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
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.signage.SignageToolService.ActionKind;
import willow.train.hexie.signage.SignageToolService.InteractionDecision;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/**
 * Installs or swaps electronic passenger display components directly in a panel's block state.
 * Thin MC shim delegating column resolution, mount layout transitions, and gesture authorization
 * to {@code :core} {@link PanelAttachmentPicker} and {@link SignageToolService}.
 */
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
        BlockId blockId = PanelConversionRegistry.blockId(root.state().getBlock());
        InteractionDecision decision = SignageToolService.resolveInteraction(
                blockId == null ? BlockId.AIR : blockId,
                SignageTool.EMPTY_HAND,
                SignageTool.EMPTY_HAND,
                player.isShiftKeyDown(),
                false,
                player.mayBuild(),
                player.isSpectator(),
                PanelDisplayMount.get(root.state()).hasNumber(),
                true,
                null,
                -1,
                false,
                root.state().getBlock() instanceof VehicleMarkingSurface);
        if (decision.action() != ActionKind.SWAP_DISPLAY) return;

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
        BlockId blockId = PanelConversionRegistry.blockId(root.state().getBlock());
        SignageTool tool = number ? SignageTool.CARRIAGE_NUMBER_DISPLAY_ITEM : SignageTool.ELECTRONIC_SIGNAGE_ITEM;
        InteractionDecision decision = SignageToolService.resolveInteraction(
                blockId == null ? BlockId.AIR : blockId,
                tool,
                SignageTool.EMPTY_HAND,
                player.isShiftKeyDown(),
                false,
                player.mayBuild(),
                player.isSpectator(),
                PanelDisplayMount.get(root.state()).hasNumber(),
                false,
                null,
                -1,
                false,
                root.state().getBlock() instanceof VehicleMarkingSurface);
        if (decision.action() == ActionKind.FAIL) return InteractionResult.FAIL;
        if (decision.action() != ActionKind.INSTALL_DISPLAY) return InteractionResult.PASS;

        PanelDisplayMount current = PanelDisplayMount.get(root.state());
        PanelDisplayMount next = current.add(number);
        PanelDisplayColumn column = resolveColumn(root.state(), root.pos(), context.getClickedPos());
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

    private static PanelDisplayColumn resolveColumn(BlockState state, BlockPos rootPos, BlockPos clickedPos) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return PanelAttachmentPicker.displayColumnFromClick(
                    NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING)),
                    NeoForgeLevelBlockSpace.toCell(rootPos),
                    NeoForgeLevelBlockSpace.toCell(clickedPos))
                    .map(PanelAttachmentHit::fromCoreColumn)
                    .orElse(null);
        }
        return PanelDisplayColumn.fromClick(state, rootPos, clickedPos);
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
