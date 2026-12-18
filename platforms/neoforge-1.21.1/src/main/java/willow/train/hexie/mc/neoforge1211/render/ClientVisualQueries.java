package willow.train.hexie.mc.neoforge1211.render;

import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.MountedDisplayLayout;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels;

/** Read the same client state for world blocks and moving carriages. */
public final class ClientVisualQueries {
    private ClientVisualQueries() {}

    public static Vec cameraPosition(Minecraft mc) {
        if (mc == null) return Vec.ZERO;
        if (mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
            return vector(mc.gameRenderer.getMainCamera().getPosition());
        }
        return mc.player == null ? Vec.ZERO : vector(mc.player.position());
    }

    public static boolean isRainingAt(Vec pos) {
        Minecraft mc = Minecraft.getInstance();
        return pos != null && mc != null && mc.level != null
                && mc.level.isRainingAt(BlockPos.containing(pos.x(), pos.y(), pos.z()));
    }

    public static Optional<MountedDisplayLayout> mountedDisplay(BlockLightInspector inspector, BlockStateData data) {
        if (data == null || data.isAir() || !(inspector instanceof NeoForgeBlockLightInspector neo)) {
            return Optional.empty();
        }
        var state = neo.resolveBlockState(data);
        if (state == null || state.isAir()) return Optional.empty();
        var layout = PassengerPanelModels.layout(state);
        if (layout == null) return Optional.empty();
        return Optional.of(new MountedDisplayLayout(
                vector(layout.signOrigin()), vector(layout.numberOrigin()),
                vector(layout.right()), vector(layout.up()), vector(layout.normal())));
    }

    private static Vec vector(Vec3 v) {
        return v == null ? null : new Vec(v.x, v.y, v.z);
    }
}
