package willow.train.hexie.mc.forge1201.signage;

import java.util.Map;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.carbody.PartInstallation;
import willow.train.hexie.mc.forge1201.carbody.PartStructure;
import willow.train.hexie.mc.forge1201.carbody.PartStructures;

/** Selective White Brush removal of one clicked attachment, as an atomic transaction. */
@Mod.EventBusSubscriber(modid = HexieCore.MOD_ID)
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

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        var player = event.getEntity();
        InteractionHand hand = event.getHand();
        if (!event.getItemStack().is(ForgeSignageRegistries.BRUSH.get())) {
            if (hand != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty()
                    || !player.getOffhandItem().is(ForgeSignageRegistries.BRUSH.get())) {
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
        if (tryRemoveSticker(level, context.getClickedPos(), context.getClickedFace())) {
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        BlockHitResult hit = new BlockHitResult(context.getClickLocation(),
                context.getClickedFace(), context.getClickedPos(), false);
        PanelAttachmentHit.Target target = PanelAttachmentHit.resolve(level, context.getClickedPos(), hit);
        if (target.kind() == PanelAttachmentHit.Kind.NONE) return InteractionResult.PASS;

        BlockPos pos = target.pos();
        BlockState state = target.state();
        PartStructures.Root root = PartStructures.resolve(level, pos);
        VehicleMarkings markings = level.getBlockEntity(pos) instanceof VehicleMarkings content ? content : null;
        BlockState next = state;
        ItemStack recovered = ItemStack.EMPTY;

        switch (target.kind()) {
            case SIGN, NUMBER -> {
                boolean number = target.kind() == PanelAttachmentHit.Kind.NUMBER;
                PanelDisplayMount mount = PanelDisplayMount.get(state).remove(number);
                next = state.setValue(PanelDisplayMount.PROPERTY, mount);
                if (mount == PanelDisplayMount.NONE) {
                    next = next.setValue(PanelDisplayColumn.PROPERTY, PanelDisplayColumn.ROOT);
                }
                recovered = (number ? ForgeSignageRegistries.CRH2A_CARRIAGE_NUMBER_DISPLAY
                        : ForgeSignageRegistries.CRH2A_ELECTRONIC_SIGNAGE)
                        .get().asItem().getDefaultInstance();
            }
            case LEGACY -> {
                next = plainPanel(state);
                if (next.equals(state)) return InteractionResult.PASS;
                if (state.getBlock() instanceof LacqueredBoardBlock) {
                    recovered = ForgeSignageRegistries.LACQUERED_BOARD_ITEM.get().getDefaultInstance();
                } else if (state.getBlock() instanceof TrainNoBlock) {
                    recovered = ForgeSignageRegistries.STICKER_ITEM.get().getDefaultInstance();
                }
            }
            case PANEL_TEXT -> {
                if (markings == null) return InteractionResult.PASS;
                recovered = ForgeSignageRegistries.PANEL_TEXT.get().getDefaultInstance();
            }
            case HARMONY -> {
                if (markings == null) return InteractionResult.PASS;
                recovered = ForgeSignageRegistries.CRH_LOGO.get().getDefaultInstance();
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
                    switch (target.kind()) {
                        case NUMBER -> {
                            if (level.getBlockEntity(pos) instanceof PassengerDisplayHost host) {
                                host.setCarriageNumber("");
                            }
                        }
                        case PANEL_TEXT -> markings.setPanelText(target.slot(), PanelText.EMPTY);
                        case HARMONY -> markings.setHarmony(target.slot(), 0);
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

    private static BlockState plainPanel(BlockState state) {
        Block block = state.getBlock();
        Block plain = block;
        if (block instanceof TrainPanelBlock) {
            plain = PanelConversionRegistry.matchBottomType(state.getValue(TrainPanelBlock.TYPE), block);
        } else if (block instanceof LacqueredBoardBlock) {
            plain = PanelConversionRegistry.matchBottomType(state.getValue(LacqueredBoardBlock.TYPE), block);
        } else if (block instanceof TrainNoBlock) {
            plain = PanelConversionRegistry.matchUpperType(state.getValue(TrainNoBlock.TYPE), block);
        } else if (block instanceof TrainSpeedSignBlock) {
            plain = PanelConversionRegistry.matchSlabType(state.getValue(TrainSpeedSignBlock.TYPE), block);
        }
        return PanelConversion.preservePlacement(state, plain.defaultBlockState());
    }
}
