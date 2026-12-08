package willow.train.hexie.mc.forge1201.itrains;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/**
 * Z0 {@code iTrains} cross-cutting carriage manager item ({@code hexie:itrains}).
 * Right-clicking any static carriage block scans the full carriage and opens the batch editor.
 */
public class ITrainsItem extends Item {
    public ITrainsItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        if (ctx.getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (ctx.getPlayer() instanceof ServerPlayer player && ctx.getLevel() instanceof ServerLevel sl) {
            boolean ok = StaticITrainsService.scanAndOpen(player, sl, ctx.getClickedPos());
            if (!ok) {
                player.displayClientMessage(Component.literal("未检测到有效的静态车厢结构"), true);
                return InteractionResult.FAIL;
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }
}
