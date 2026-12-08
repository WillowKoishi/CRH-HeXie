package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;

/** Installs electronic destination signage or carriage-number display into a carriage panel. */
public final class PassengerDisplayItem extends BlockItem {
    private final boolean number;

    public PassengerDisplayItem(Block block, Properties properties, boolean number) {
        super(block, properties);
        this.number = number;
    }

    public boolean isNumber() {
        return number;
    }

    public boolean number() {
        return number;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return PassengerDisplayInstallation.install(context, number);
    }
}
