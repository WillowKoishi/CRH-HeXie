package willow.train.hexie.mc.forge1201.running;

import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.network.NetworkHooks;

/**
 * Harmony Wrench (和谐扳手) for MC 1.20.1 Forge.
 * Strictly obeys Negative Ban #4: NEVER interacts with or couples to {@code CarriageAssemblyBench} capture bounds.
 */
public final class HarmonyWrenchItem extends Item {
    public HarmonyWrenchItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        BlockState state = level.getBlockState(pos);

        if (level.getBlockEntity(pos) instanceof StandaloneBogeyBlockEntity bogeyBe) {
            if (!level.isClientSide && player instanceof ServerPlayer sp) {
                if (player.isShiftKeyDown()) {
                    NetworkHooks.openScreen(sp, new SimpleMenuProvider(
                            (id, inv, p) -> new BogeySelectionMenu(id, inv, pos),
                            Component.translatable("gui.hexie.bogey_selection.title")), pos);
                } else {
                    bogeyBe.cycleFloorHeight(1);
                    player.displayClientMessage(Component.literal(
                            "Bogey " + bogeyBe.bogeyTypeId()
                                    + " | floor=" + bogeyBe.floorHeight()
                                    + " | offset=" + bogeyBe.longitudinal()
                                    + (bogeyBe.reversed() ? " [REV]" : "")), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (state.getBlock() instanceof UniversalCouplerBlock) {
            if (!level.isClientSide) {
                level.setBlock(pos, state.cycle(UniversalCouplerBlock.OPEN), Block.UPDATE_ALL);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        return InteractionResult.PASS;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.hexie.harmony_wrench.edit").withStyle(ChatFormatting.GRAY));
    }
}
