package willow.train.hexie.mc.neoforge1211.itrains;

import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;

/**
 * Handheld Carriage Management Board ({@code hexie:itrains}).
 * Operates uniformly over live running carriages (via Z0 {@link NeoForgeRayPickBridge#pickCarriageBody})
 * and static world carriage structures (via {@link #useOn}), delegating session opening strictly to
 * {@link NeoForgeITrainsBridge} with full tooltips, {@link ITrainsTemplateNbtCodec} template badge,
 * spectator/{@code mayBuild} checks, and exact {@link InteractionHand} Genie dock propagation.
 */
public class ITrainsItem extends Item {
    private static final double CARRIAGE_PICK_REACH_M = 12.0;

    public ITrainsItem(Properties properties) {
        super(properties);
    }

    public static @Nullable InteractionHand boardHand(
            @Nullable Player player, @Nullable InteractionHand requested) {
        if (player == null || requested == null) return null;
        if (player.getItemInHand(requested).getItem() instanceof ITrainsItem) return requested;
        if (requested == InteractionHand.MAIN_HAND
                && player.getMainHandItem().isEmpty()
                && player.getOffhandItem().getItem() instanceof ITrainsItem) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.itrains.tooltip_1").withStyle(ChatFormatting.AQUA));
        tooltips.add(Component.translatable("item.hexie.itrains.tooltip_2").withStyle(ChatFormatting.GRAY));
        if (ITrainsTemplateNbtCodec.hasItemTemplate(stack)) {
            tooltips.add(Component.translatable("item.hexie.itrains.tooltip_template").withStyle(ChatFormatting.GREEN));
        }
        super.appendHoverText(stack, ctx, tooltips, flag);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isSpectator() || !player.mayBuild()) {
            return InteractionResultHolder.pass(stack);
        }
        if (level.isClientSide()) {
            return InteractionResultHolder.pass(stack);
        }
        if (player instanceof ServerPlayer serverPlayer) {
            Optional<PickableTarget.Hit> hitOpt =
                    NeoForgeRayPickBridge.pickCarriageBody(serverPlayer, CARRIAGE_PICK_REACH_M);
            if (hitOpt.isPresent() && hitOpt.get().payload() instanceof ConsistPickTarget.HitPayload payload) {
                if (NeoForgeITrainsBridge.openRunning(
                        serverPlayer, payload.trainId(), payload.carriageId(), payload.localCell(), hand)) {
                    return InteractionResultHolder.success(stack);
                }
            }
        }
        return InteractionResultHolder.pass(stack);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext ctx) {
        return handleUseOn(ctx);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        return handleUseOn(ctx);
    }

    private InteractionResult handleUseOn(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        if (player == null || player.isSpectator() || !player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (ctx.getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer && ctx.getLevel() instanceof ServerLevel sl) {
            double blockDist = serverPlayer.getEyePosition().distanceTo(ctx.getClickLocation());
            double runningReach = Math.min(CARRIAGE_PICK_REACH_M, blockDist);
            if (runningReach > 0.0) {
                Optional<PickableTarget.Hit> hitOpt =
                        NeoForgeRayPickBridge.pickCarriageBody(serverPlayer, runningReach);
                if (hitOpt.isPresent() && hitOpt.get().payload() instanceof ConsistPickTarget.HitPayload payload) {
                    if (NeoForgeITrainsBridge.openRunning(
                            serverPlayer, payload.trainId(), payload.carriageId(), payload.localCell(), ctx.getHand())) {
                        return InteractionResult.CONSUME;
                    }
                }
            }
            boolean opened = NeoForgeITrainsBridge.openStatic(serverPlayer, sl, ctx.getClickedPos(), ctx.getHand());
            return opened ? InteractionResult.CONSUME : InteractionResult.FAIL;
        }
        return InteractionResult.PASS;
    }
}
