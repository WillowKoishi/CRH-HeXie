package willow.train.hexie.mc.neoforge1211.running;

import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.builder.CarriageAssemblyBenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Utility tool for creating and configuring bogeys directly on ANY floor block:
 * <ul>
 *   <li>Right-click any block without a bogey -> creates a {@link BogeyAttachmentPayload} using
 *       that block itself as the floor (axis aligned with player horizontal facing, default height
 *       {@code 2.0} for non-locos / {@code 2.4} for locos);</li>
 *   <li>Right-click a block that already has a bogey (attached or standalone) -> opens
 *       {@link BogeySelectionMenu} / {@link BogeySelectionScreen} with bogey style selection,
 *       longitudinal offset box, and live 3D preview;</li>
 *   <li>Shift + right-click a block with an attached bogey -> removes the bogey without breaking
 *       the floor block.</li>
 * </ul>
 */
public final class BogeyToolItem extends Item {
    public BogeyToolItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return handleUse(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.PASS;
    }

    private static InteractionResult handleUse(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)) {
            return InteractionResult.FAIL;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return InteractionResult.PASS;
        }

        // CRH2A fish-head (root or any of its 44 HeadFloor45Block cells) -> target canonical part==17 mount cell
        BlockPos crh2aRoot = Crh2aHeadBlocks.owner(level, pos, state);
        if (crh2aRoot != null && level.hasChunkAt(crh2aRoot)) {
            BlockState rootState = level.getBlockState(crh2aRoot);
            if (rootState.getBlock() instanceof Crh2aHeadBlocks.Crh2aHeadBlock) {
                return handleCrh2aHeadUse(level, player, crh2aRoot, rootState);
            }
        }

        // Shift + right-click removes an attached bogey cleanly without breaking the floor block
        if (player.isShiftKeyDown()) {
            Optional<BogeyAttachmentPayload> existing = BogeyAttachmentStore.find(level, pos);
            if (existing.isEmpty()) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide && level instanceof ServerLevel sl) {
                BogeyAttachmentStore.remove(sl, pos);
                player.displayClientMessage(Component.translatable("gui.hexie.bogey_tool.removed"), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // Existing standalone bogey block (non-head-mounted) -> open selection GUI
        if (state.getBlock() instanceof StandaloneBogeyBlock) {
            if (state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                    && state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED)) {
                return InteractionResult.FAIL;
            }
            if (player instanceof ServerPlayer sp && level.getBlockEntity(pos) instanceof StandaloneBogeyBlockEntity) {
                openSelectionMenu(sp, pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // Existing arbitrary-block attached bogey -> open selection GUI
        Optional<BogeyAttachmentPayload> existing = BogeyAttachmentStore.find(level, pos);
        if (existing.isPresent()) {
            if (player instanceof ServerPlayer sp) {
                openSelectionMenu(sp, pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // No bogey yet -> create one using this block as the floor!
        if (!level.isClientSide && level instanceof ServerLevel sl) {
            boolean xAxis = CarriageAssemblyBenchBlockEntity
                    .findContainingBenchAxis(level, pos)
                    .map(a -> a == Direction.Axis.X)
                    .orElse(player.getDirection().getAxis() == Direction.Axis.X);
            BogeyAttachmentPayload created = BogeyAttachmentPayload.create(
                    NeoForgeLevelBlockSpace.toCell(pos), "hexie:cw2", xAxis);
            BogeyAttachmentStore.upsert(sl, created);
            HexieWrenchable.playRotateSound(level, pos);
            player.displayClientMessage(Component.translatable("gui.hexie.bogey_tool.created"), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static InteractionResult handleCrh2aHeadUse(
            Level level, Player player, BlockPos root, BlockState rootState) {
        Direction facing = rootState.getValue(Crh2aHeadBlocks.Crh2aHeadBlock.FACING);
        BlockPos mount = Crh2aHeadBlocks.bogeyMount(root, facing);
        if (!level.hasChunkAt(mount) || !level.mayInteract(player, mount)) {
            return InteractionResult.FAIL;
        }
        Optional<BogeyAttachmentPayload> existing = BogeyAttachmentStore.find(level, mount);
        Crh2aHeadBlocks.Crh2aHeadBlockEntity headBe =
                level.getBlockEntity(root) instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity be ? be : null;
        boolean hasLegacyHeadBogey = headBe != null && headBe.bogeyEnabled();

        if (player.isShiftKeyDown()) {
            if (existing.isEmpty() && !hasLegacyHeadBogey) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide && level instanceof ServerLevel sl) {
                BogeyAttachmentStore.remove(sl, mount);
                if (headBe != null && headBe.bogeyEnabled()) {
                    headBe.updateBogey(false, headBe.bogey());
                }
                player.displayClientMessage(Component.translatable("gui.hexie.bogey_tool.removed"), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (existing.isPresent()) {
            if (!level.isClientSide && headBe != null && headBe.bogeyEnabled()) {
                headBe.updateBogey(false, headBe.bogey());
            }
            if (player instanceof ServerPlayer sp) {
                openSelectionMenu(sp, mount);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (!level.isClientSide && level instanceof ServerLevel sl) {
            boolean xAxis = facing.getAxis() == Direction.Axis.X;
            boolean reversed = facing == Direction.SOUTH || facing == Direction.EAST;
            int defaultLongitudinal = 3 * facing.getAxisDirection().getStep();
            BogeyAttachmentPayload base = BogeyAttachmentPayload.create(
                    NeoForgeLevelBlockSpace.toCell(mount), "hexie:dt206", xAxis);
            BogeyAttachmentPayload created = base.withBogey(
                    base.bogey().withLongitudinal(defaultLongitudinal).withReversed(reversed));
            BogeyAttachmentStore.upsert(sl, created);
            if (headBe != null && headBe.bogeyEnabled()) {
                headBe.updateBogey(false, headBe.bogey());
            }
            HexieWrenchable.playRotateSound(level, mount);
            player.displayClientMessage(Component.translatable("gui.hexie.bogey_tool.created"), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static void openSelectionMenu(ServerPlayer sp, BlockPos pos) {
        sp.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new BogeySelectionMenu(id, inv, pos),
                Component.translatable("gui.hexie.bogey_selection.title")), pos);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, java.util.List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.hexie.bogey_tool.create").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.bogey_tool.configure").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.bogey_tool.remove").withStyle(ChatFormatting.DARK_GRAY));
    }
}
