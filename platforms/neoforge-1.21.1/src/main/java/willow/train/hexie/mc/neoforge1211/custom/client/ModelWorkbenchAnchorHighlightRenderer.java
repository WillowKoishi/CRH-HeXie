package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchItem;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/**
 * Highlights nearby placed Model Workbench ("忘了") root anchor blocks with a vanilla
 * {@link ParticleTypes#BLOCK_MARKER} particle icon (matching vanilla {@code minecraft:light} /
 * {@code minecraft:barrier} marker behavior) whenever the local player holds a
 * {@link ModelWorkbenchItem} in either hand.
 *
 * <p>Uses {@code models/block/model_workbench.json}'s {@code "particle"} sprite
 * ({@code hexie:item/free_tools/model_workbench}, stitched into {@code BLOCK_ATLAS}),
 * zero custom {@code VertexConsumer}/{@code Tesselator} calls, and zero chunk loading
 * (using the shared loaded workbench index).</p>
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID, value = Dist.CLIENT)
public final class ModelWorkbenchAnchorHighlightRenderer {

    private static final int SCAN_RADIUS_BLOCKS = 48;
    private static final double SCAN_RADIUS_SQ = SCAN_RADIUS_BLOCKS * (double) SCAN_RADIUS_BLOCKS;
    /** Vanilla {@code BlockMarker} lifetime is 80 ticks; respawn slightly ahead for seamless continuity. */
    private static final long RESPAWN_INTERVAL_TICKS = 76L;

    private static final Map<BlockPos, Long> LAST_SPAWN_TICK = new HashMap<>();
    private static ClientLevel lastLevel;
    private static long clientTick;

    private ModelWorkbenchAnchorHighlightRenderer() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.isPaused()) return;

        ClientLevel level = mc.level;
        Player player = mc.player;
        if (level == null || player == null) {
            clearState();
            return;
        }
        if (level != lastLevel) {
            clearState();
            lastLevel = level;
        }
        clientTick++;

        if (mc.screen instanceof ModelWorkbenchScreen || !isHoldingWorkbench(player)) {
            if (!LAST_SPAWN_TICK.isEmpty()) {
                LAST_SPAWN_TICK.clear();
            }
            return;
        }

        Vec3 eye = player.getEyePosition();
        Set<BlockPos> anchors = NeoForgeWorldRenderBridge.workbenchPositions();
        for (BlockPos pos : anchors) {
            Long lastSpawn = LAST_SPAWN_TICK.get(pos);
            if (lastSpawn != null && clientTick - lastSpawn < RESPAWN_INTERVAL_TICKS) continue;
            Vec3 centre = Vec3.atCenterOf(pos);
            if (SableCompatHooks.logicalWorld(level, centre).distanceToSqr(eye) > SCAN_RADIUS_SQ) continue;
            if (!level.isLoaded(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof ModelWorkbenchBlock)) continue;
            // Sable keeps BLOCK_MARKER particles attached when spawned in storage coordinates.
            level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK_MARKER, state),
                    true, centre.x, centre.y, centre.z, 0.0, 0.0, 0.0);
            LAST_SPAWN_TICK.put(pos, clientTick);
        }

        if (!LAST_SPAWN_TICK.isEmpty()) {
            LAST_SPAWN_TICK.keySet().retainAll(anchors);
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clearState();
    }

    static void clearState() {
        LAST_SPAWN_TICK.clear();
        lastLevel = null;
    }

    private static boolean isHoldingWorkbench(Player player) {
        return player.getMainHandItem().getItem() instanceof ModelWorkbenchItem
                || player.getOffhandItem().getItem() instanceof ModelWorkbenchItem;
    }
}
