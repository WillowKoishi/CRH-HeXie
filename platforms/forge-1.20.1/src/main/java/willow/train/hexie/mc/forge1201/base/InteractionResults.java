package willow.train.hexie.mc.forge1201.base;

import net.minecraft.world.InteractionResult;

/** MC 1.20.1 helper mirroring NeoForge 1.21.1 {@code InteractionResults}. */
public final class InteractionResults {
    private InteractionResults() {}

    public static InteractionResult toItemResult(InteractionResult result) {
        return result == null ? InteractionResult.PASS : result;
    }
}
