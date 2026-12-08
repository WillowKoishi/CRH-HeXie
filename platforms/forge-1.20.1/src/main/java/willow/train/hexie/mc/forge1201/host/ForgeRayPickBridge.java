package willow.train.hexie.mc.forge1201.host;

import java.util.Optional;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Unified server/client Z0 {@link willow.train.hexie.base.picking.RayPickService} bridge for MC 1.20.1 Forge.
 * Mirror-symmetric with {@code NeoForgeRayPickBridge}.
 */
public final class ForgeRayPickBridge {
    private ForgeRayPickBridge() {}

    public static Optional<PickableTarget.Hit> pick(Player player, double reachMeters, int categoryMask) {
        if (player == null) return Optional.empty();
        Vec3 eye = player.getEyePosition(1.0f);
        Vec3 look = player.getViewVector(1.0f);
        return HexieCore.rayPicker().pick(
                new Vec(eye.x, eye.y, eye.z),
                new Vec(look.x, look.y, look.z),
                reachMeters,
                categoryMask);
    }

    public static Optional<PickableTarget.Hit> pickAll(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.allCategoriesMask());
    }

    public static Optional<PickableTarget.Hit> pickCarriageBody(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.maskOf(PickableTarget.Category.CARRIAGE_BODY));
    }

    public static Optional<PickableTarget.Hit> pickFloatingRail(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.maskOf(PickableTarget.Category.TRACK_PLACEMENT));
    }
}
