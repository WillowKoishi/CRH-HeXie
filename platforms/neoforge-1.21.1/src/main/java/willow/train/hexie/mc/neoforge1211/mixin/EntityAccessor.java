package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes private {@link Entity#onGroundNoBlocks} to {@link MixinServerCarriagePlayerConnection}. */
@Mixin(Entity.class)
public interface EntityAccessor {
    @Accessor("onGroundNoBlocks")
    void hexie$setOnGroundNoBlocks(boolean value);
}
