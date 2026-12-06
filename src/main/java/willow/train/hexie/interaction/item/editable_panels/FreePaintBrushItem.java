package willow.train.hexie.interaction.item.editable_panels;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintRoofConfig;

/**
 * Free Paint Brush (随心画笔):
 * - Right-click a FreePaint panel: opens the pixel editor & saved livery switcher.
 * - Shift + Right-click a FreePaint panel: quickly stamps the active livery config onto it.
 * - Right-click air: opens the Free Paint studio to design/manage Creative Mode presets.
 */
public class FreePaintBrushItem extends Item {
    public FreePaintBrushItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Player player = ctx.getPlayer();
        if (player == null) return InteractionResult.PASS;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof FreePaintRoofBlockEntityView roofView) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) {
                    if (player.isShiftKeyDown()) {
                        FreePaintRoofConfig active = client.activeRoofStampConfig();
                        if (active != null && (active.hasAnyTexture()
                                || active.wallHeight() != FreePaintRoofConfig.DEFAULT_WALL_HEIGHT
                                || active.verticalOffset() != 0)) {
                            java.util.Map<String, byte[]> blobs = new java.util.LinkedHashMap<>();
                            for (String h : active.allReferencedHashes()) {
                                if (!client.serverKnowsHash(h)) {
                                    byte[] data = client.getCachedBlob(h);
                                    if (data != null && data.length > 0) blobs.put(h, data);
                                }
                            }
                            HexieBridges.sync().sendFreePaintRoofApply(pos, active, blobs);
                            player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                        } else {
                            client.setActiveRoofStampConfig(roofView.config());
                            player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                        }
                    } else {
                        client.openWorldRoofEditor(pos);
                    }
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        if (be instanceof FreePaintOmniBlockEntityView omniView) {
            if (level.isClientSide()) {
                var client = HexieBridges.Client.freePaintClient();
                if (client != null) {
                    if (player.isShiftKeyDown()) {
                        FreePaintOmniConfig active = client.activeOmniStampConfig();
                        if (active != null && !active.equals(FreePaintOmniConfig.DEFAULT)) {
                            java.util.Map<String, byte[]> blobs = new java.util.LinkedHashMap<>();
                            for (String h : active.allReferencedHashes()) {
                                if (!client.serverKnowsHash(h)) {
                                    byte[] data = client.getCachedBlob(h);
                                    if (data != null && data.length > 0) blobs.put(h, data);
                                }
                            }
                            HexieBridges.sync().sendFreePaintOmniApply(pos, active, blobs);
                            player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                        } else {
                            client.setActiveOmniStampConfig(omniView.config());
                            player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                        }
                    } else {
                        client.openWorldOmniEditor(pos);
                    }
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        if (!(be instanceof FreePaintPanelBlockEntityView view)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                if (player.isShiftKeyDown()) {
                    FreePaintConfig active = client.activeStampConfig();
                    if (active != null && active.hasAnyTexture()) {
                        java.util.Map<String, byte[]> blobs = new java.util.LinkedHashMap<>();
                        for (String h : active.allReferencedHashes()) {
                            if (!client.serverKnowsHash(h)) {
                                byte[] data = client.getCachedBlob(h);
                                if (data != null && data.length > 0) blobs.put(h, data);
                            }
                        }
                        HexieBridges.sync().sendFreePaintApply(pos, active, blobs);
                        player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                    } else {
                        client.setActiveStampConfig(view.config());
                        player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                    }
                } else {
                    client.openWorldEditor(pos);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                client.openStudioEditor();
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.hexie.free_paint_brush.use").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.hexie.free_paint_brush.stamp").withStyle(ChatFormatting.DARK_GRAY));
    }
}
