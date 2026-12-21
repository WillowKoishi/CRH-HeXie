package willow.train.hexie.mc.neoforge1211.signage;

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
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.PanelConversionCatalog.RevertPlan;
import willow.train.hexie.signage.SignageToolService.ActionKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;
import willow.train.hexie.signage.SignageToolService;

/** Removes one clicked attachment. Only successful server edits return items. */
@EventBusSubscriber(modid = HexieCore.MOD_ID)
public final class PanelAttachmentRemoval {
    @FunctionalInterface
    public interface StickerRemoveHook {
        boolean tryRemove(Level level, BlockPos pos, Direction face);
    }

    private static volatile StickerRemoveHook stickerHook;

    private PanelAttachmentRemoval() {}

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
        if (!PanelEdits.permitted(context, context.getClickedPos())) return InteractionResult.FAIL;
        Level level = context.getLevel();
        var target = resolve(context);
        if (target.kind() == PanelAttachmentHit.Kind.NONE) {
            return tryRemoveSticker(level, context.getClickedPos(), context.getClickedFace())
                    ? InteractionResult.sidedSuccess(level.isClientSide) : InteractionResult.PASS;
        }

        var hit = new PanelAttachmentPicker.HitResult(
                NeoForgeLevelBlockSpace.toCell(target.pos()), target.kind().core(), target.slot());
        var action = PanelEdits.action(context, target.state(), SignageTool.WHITE_BRUSH, hit);
        if (action == ActionKind.FAIL) return InteractionResult.FAIL;
        if (action != ActionKind.REMOVE_ATTACHMENT) return InteractionResult.PASS;

        var edit = plan(level, target, hit);
        if (edit == null) return InteractionResult.PASS;
        if (!PanelEdits.replace(context, target.pos(), target.state(), edit.state(), edit.clear())) {
            return InteractionResult.FAIL;
        }
        if (!level.isClientSide) {
            var player = context.getPlayer();
            var recovered = edit.recovered();
            if (!player.isCreative() && !recovered.isEmpty() && !player.addItem(recovered)) {
                player.drop(recovered, false);
            }
            level.playSound(null, target.pos(), SoundEvents.ITEM_FRAME_REMOVE_ITEM, SoundSource.BLOCKS, 0.6f, 1f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static PanelAttachmentHit.Target resolve(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos clicked = context.getClickedPos();
        var hit = new BlockHitResult(context.getClickLocation(), context.getClickedFace(), clicked, false);
        var target = PanelAttachmentHit.resolve(level, clicked, hit);
        if (target.kind() != PanelAttachmentHit.Kind.NONE) return target;

        var overhang = PanelAttachmentSurface.overhang(context.getPlayer(), clicked);
        if (overhang == null) return target;
        var kind = overhang.control() == PanelAttachmentSurface.Control.NUMBER
                ? PanelAttachmentHit.Kind.NUMBER : PanelAttachmentHit.Kind.SIGN;
        return new PanelAttachmentHit.Target(overhang.owner(), level.getBlockState(overhang.owner()), kind, 0);
    }

    private record Edit(BlockState state, ItemStack recovered, Runnable clear) {}

    private static Edit plan(Level level, PanelAttachmentHit.Target target, PanelAttachmentPicker.HitResult hit) {
        BlockState state = target.state();
        var data = PanelConversion.toStateData(state);
        var entity = level.getBlockEntity(target.pos());
        var markings = entity instanceof VehicleMarkingSurface.VehicleMarkings content ? content : null;
        boolean paint = switch (target.kind()) {
            case PANEL_TEXT, HARMONY, MARKING_FIELDS -> true;
            default -> false;
        };
        if (paint) {
            if (markings == null) return null;
            data = data.withPayload(SignageToolService.toCellData(PanelAttachmentHit.toCoreMarkings(markings)));
        }
        var plan = SignageToolService.planPanelRemoval(data, hit, null).orElse(null);
        if (target.kind() == PanelAttachmentHit.Kind.LEGACY) return legacy(state, plan);
        if (plan == null) return null;
        var next = paint ? state : BlockStateCodec.resolve(plan.plainState());
        if (next == null) return null;
        var recovered = plan.recoveredItem().map(PanelAttachmentRemoval::itemFromId).orElse(ItemStack.EMPTY);
        // Only touch the selected field. Other block-entity data can belong to an extension.
        return new Edit(next, recovered, () -> {
            switch (target.kind()) {
                case NUMBER -> {
                    if (level.getBlockEntity(target.pos()) instanceof PassengerDisplayPanel.PassengerDisplayHost host) {
                        host.setCarriageNumber("");
                    }
                }
                case PANEL_TEXT -> markings.setPanelText(target.slot(), PanelText.EMPTY);
                case HARMONY -> markings.setHarmony(target.slot(), 0);
                case MARKING_FIELDS -> markings.clearMarkingText();
                default -> {}
            }
        });
    }

    private static Edit legacy(BlockState state, RevertPlan plan) {
        var next = plainPanel(state, plan);
        if (next.equals(state)) return null;
        ItemStack item = plan == null ? fallbackLegacyRecovered(state)
                : plan.recoveredItem().map(PanelAttachmentRemoval::itemFromId).orElse(ItemStack.EMPTY);
        return new Edit(next, item, () -> {});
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
