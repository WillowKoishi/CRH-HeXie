package willow.train.hexie.mc.forge1201.signage.client;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import willow.train.hexie.HexieCore;
import willow.train.hexie.signage.SignDataModels;

/** Client-thread cache shared by every electronic passenger display on a tracked carriage. */
@Mod.EventBusSubscriber(modid = HexieCore.MOD_ID, value = Dist.CLIENT)
public final class PassengerDisplayCache {
    private static final Map<UUID, SignDataModels.PassengerDisplayInfo> STATES = new HashMap<>();
    private static Level owner;

    private PassengerDisplayCache() {}

    public static void accept(Level level, UUID carriage, SignDataModels.PassengerDisplayInfo state) {
        if (!level.isClientSide) return;
        if (owner != level) {
            STATES.clear();
            owner = level;
        }
        STATES.put(carriage, state == null ? SignDataModels.PassengerDisplayInfo.EMPTY : state);
    }

    public static SignDataModels.PassengerDisplayInfo read(Level level, UUID carriage) {
        return owner == level
                ? STATES.getOrDefault(carriage, SignDataModels.PassengerDisplayInfo.EMPTY)
                : SignDataModels.PassengerDisplayInfo.EMPTY;
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (event.getLevel() == owner) STATES.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onUnload(LevelEvent.Unload event) {
        if (event.getLevel() != owner) return;
        STATES.clear();
        owner = null;
    }
}
