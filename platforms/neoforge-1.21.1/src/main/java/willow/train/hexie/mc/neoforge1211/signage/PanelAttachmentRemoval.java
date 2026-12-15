package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.PanelConversionCatalog.RevertPlan;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.SignageToolService.ActionKind;
import willow.train.hexie.signage.SignageToolService.InteractionDecision;
import willow.train.hexie.signage.SignageToolService.SignageTool;
import willow.train.hexie.signage.SignageToolService;

/**
 * Selective White Brush removal of one clicked attachment, as an atomic transaction.
 * Enforces {@code :core} {@link SignageToolService} remove-only policy (never copies, pastes,
 * converts, or opens editors) and preserves {@link StickerRemoveHook} cleanly for Z9-B.
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID)
public final class PanelAttachmentRemoval {
    @FunctionalInterface
    public interface StickerRemoveHook {
        boolean tryRemove(Level level, BlockPos pos, Direction face);
    }

    private static volatile StickerRemoveHook stickerHook;

    private PanelAttachmentRemoval() {}

    /** Decoupled hook registered by Z9 FreeSticker so Z8 never imports Z9. */
    public static void setStickerRemoveHook(StickerRemoveHook hook) {
        stickerHook = hook;
    }

    public static boolean tryRemoveSticker(Level level, BlockPos pos, Direction face) {
        StickerRemoveHook hook = stickerHook;
        return hook != null && hook.tryRemove(level, pos, face);
    }

    // Old sign blocks consume item interactions before Item.useOn can run.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        var player = event.getEntity();
        InteractionHand hand = event.getHand();
        if (!isWhiteBrush(event.getItemStack())) {
            // A legacy sign's empty-hand flip would otherwise consume the main-hand click
            // before Minecraft gets a chance to use a white brush in the offhand.
            if (hand != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty()
                    || !isWhiteBrush(player.getOffhandItem())) {
                return;
            }
            hand = InteractionHand.OFF_HAND;
        }
        if (event.getLevel() != player.level()) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
            return;
        }
        InteractionResult result = remove(new UseOnContext(player, hand, event.getHitVec()));
        if (result == InteractionResult.PASS) return;
        event.setCanceled(true);
        event.setCancellationResult(result);
    }

    public static InteractionResult remove(UseOnContext context) {
        var player = context.getPlayer();
        Level level = context.getLevel();
        if (player == null || player.level() != level || player.isSpectator() || !player.mayBuild()) {
            return InteractionResult.FAIL;
        }
        BlockHitResult hit = new BlockHitResult(context.getClickLocation(),
                context.getClickedFace(), context.getClickedPos(), false);
        PanelAttachmentHit.Target target = PanelAttachmentHit.resolve(level, context.getClickedPos(), hit);
        if (target.kind() == PanelAttachmentHit.Kind.NONE && NeoForgeRayPickBridge.currentPick(context.getClickedPos()) == null) {
            var eye = player.getEyePosition();
            var look = player.getLookAngle();
            var overhang = PanelAttachmentSurface.pickNearbyOverhang(
                    level, context.getClickedPos(), eye, eye.add(look.scale(6.0)));
            if (overhang != null) {
                BlockState ownerState = level.getBlockState(overhang.owner());
                PanelAttachmentHit.Kind k = overhang.control() == PanelAttachmentSurface.Control.NUMBER
                        ? PanelAttachmentHit.Kind.NUMBER : PanelAttachmentHit.Kind.SIGN;
                target = new PanelAttachmentHit.Target(overhang.owner(), ownerState, k, 0);
            }
        }
        if (target.kind() == PanelAttachmentHit.Kind.NONE) {
            if (tryRemoveSticker(level, context.getClickedPos(), context.getClickedFace())) {
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return InteractionResult.PASS;
        }

        final PanelAttachmentHit.Target resolved = target;
        BlockPos pos = resolved.pos();
        BlockState state = resolved.state();
        BlockId blockId = PanelConversionRegistry.blockId(state.getBlock());
        PanelAttachmentPicker.HitResult coreHit = new PanelAttachmentPicker.HitResult(
                NeoForgeLevelBlockSpace.toCell(pos), resolved.kind().core(), resolved.slot());
        InteractionDecision decision = SignageToolService.resolveInteraction(
                blockId == null ? BlockId.AIR : blockId,
                SignageTool.WHITE_BRUSH,
                SignageTool.fromItemId(PanelConversion.itemId(player.getItemInHand(
                        context.getHand() == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND))),
                player.isShiftKeyDown(),
                false,
                player.mayBuild(),
                player.isSpectator(),
                false,
                false,
                coreHit,
                -1,
                false,
                state.getBlock() instanceof VehicleMarkingSurface);
        if (decision.action() == ActionKind.FAIL) return InteractionResult.FAIL;
        if (decision.action() != ActionKind.REMOVE_ATTACHMENT) return InteractionResult.PASS;

        PartStructures.Root root = PartStructures.resolve(level, pos);
        VehicleMarkingSurface.VehicleMarkings markings = level.getBlockEntity(pos) instanceof VehicleMarkingSurface.VehicleMarkings content ? content : null;
        BlockState next = state;
        ItemStack recovered = ItemStack.EMPTY;

        switch (resolved.kind()) {
            case SIGN, NUMBER -> {
                boolean number = resolved.kind() == PanelAttachmentHit.Kind.NUMBER;
                PanelDisplayMount currentMount = PanelDisplayMount.get(state);
                PanelDisplayMount mount = currentMount.remove(number);
                if (mount == currentMount) return InteractionResult.PASS;
                next = state.setValue(PanelDisplayMount.PROPERTY, mount);
                if (mount == PanelDisplayMount.NONE) {
                    next = next.setValue(PanelDisplayColumn.PROPERTY, PanelDisplayColumn.ROOT);
                }
                recovered = itemFromId(number
                        ? PanelConversionCatalog.CRH2A_CARRIAGE_NUMBER_DISPLAY
                        : PanelConversionCatalog.CRH2A_ELECTRONIC_SIGNAGE);
            }
            case LEGACY -> {
                Optional<RevertPlan> revertPlan = PanelConversionCatalog.planRevert(PanelConversion.toStateData(state));
                next = plainPanel(state, revertPlan.orElse(null));
                if (next.equals(state)) return InteractionResult.PASS;
                recovered = revertPlan.flatMap(RevertPlan::recoveredItem)
                        .map(PanelAttachmentRemoval::itemFromId)
                        .orElseGet(() -> fallbackLegacyRecovered(state));
            }
            case PANEL_TEXT -> {
                if (markings == null) return InteractionResult.PASS;
                recovered = itemFromId(PanelConversionCatalog.ITEM_PANEL_TEXT);
            }
            case HARMONY -> {
                if (markings == null) return InteractionResult.PASS;
                recovered = itemFromId(PanelConversionCatalog.ITEM_CRH_LOGO);
            }
            case MARKING_FIELDS -> {
                if (markings == null) return InteractionResult.PASS;
            }
            default -> {
                return InteractionResult.PASS;
            }
        }

        Map<BlockPos, BlockState> previousCells = root == null ? Map.of(pos, state)
                : root.structure().partCells(level, pos, state);
        Map<BlockPos, BlockState> nextCells = next.getBlock() instanceof PartStructure part
                ? part.partCells(level, pos, next) : Map.of(pos, next);
        boolean changed = PartInstallation.replace(level, previousCells, nextCells, at -> false,
                at -> level.mayInteract(player, at)
                        && player.mayUseItemAt(at, context.getClickedFace(), context.getItemInHand()),
                () -> {
                    switch (resolved.kind()) {
                        case NUMBER -> {
                            if (level.getBlockEntity(pos) instanceof PassengerDisplayPanel.PassengerDisplayHost host) {
                                host.setCarriageNumber("");
                            }
                        }
                        case PANEL_TEXT -> markings.setPanelText(resolved.slot(), PanelText.EMPTY);
                        case HARMONY -> markings.setHarmony(resolved.slot(), 0);
                        case MARKING_FIELDS -> markings.clearMarkingText();
                        default -> {}
                    }
                });
        if (!changed) return InteractionResult.FAIL;
        if (!level.isClientSide) {
            if (!player.isCreative() && !recovered.isEmpty() && !player.addItem(recovered)) {
                player.drop(recovered, false);
            }
            level.playSound(null, pos, SoundEvents.ITEM_FRAME_REMOVE_ITEM, SoundSource.BLOCKS, 0.6f, 1f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static boolean isWhiteBrush(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.is(NeoForgeSignageRegistries.BRUSH.get())
                || SignageTool.fromItemId(PanelConversion.itemId(stack)) == SignageTool.WHITE_BRUSH;
    }

    private static BlockState plainPanel(BlockState state, RevertPlan plan) {
        Block block = state.getBlock();
        Block plain = plan != null ? PanelConversionRegistry.resolveBlock(plan.plainState().blockId()) : null;
        if (plain == null) {
            plain = block;
            if (block instanceof TrainPanelBlock) {
                plain = PanelConversionRegistry.matchBottomType(state.getValue(TrainPanelBlock.TYPE), block);
            } else if (block instanceof LacqueredBoardBlock) {
                plain = PanelConversionRegistry.matchBottomType(state.getValue(LacqueredBoardBlock.TYPE), block);
            } else if (block instanceof TrainNoBlock) {
                plain = PanelConversionRegistry.matchUpperType(state.getValue(TrainNoBlock.TYPE), block);
            } else if (block instanceof TrainSpeedSignBlock) {
                plain = PanelConversionRegistry.matchSlabType(state.getValue(TrainSpeedSignBlock.TYPE), block);
            }
        }
        return PanelConversion.preservePlacement(state, plain.defaultBlockState());
    }

    private static ItemStack fallbackLegacyRecovered(BlockState state) {
        if (state.getBlock() instanceof LacqueredBoardBlock) {
            return NeoForgeSignageRegistries.LACQUERED_BOARD_ITEM.get().getDefaultInstance();
        }
        if (state.getBlock() instanceof TrainNoBlock) {
            return NeoForgeSignageRegistries.STICKER_ITEM.get().getDefaultInstance();
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack itemFromId(BlockId id) {
        if (id == null) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
        if (BuiltInRegistries.ITEM.containsKey(rl)) {
            return BuiltInRegistries.ITEM.get(rl).getDefaultInstance();
        }
        return ItemStack.EMPTY;
    }
}
