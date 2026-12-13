package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchItem;

/**
 * Highlights nearby placed Model Workbench ("忘了") root anchor blocks with a vanilla
 * {@link ParticleTypes#BLOCK_MARKER} particle icon (matching vanilla {@code minecraft:light} /
 * {@code minecraft:barrier} marker behavior) whenever the local player holds a
 * {@link ModelWorkbenchItem} in either hand.
 *
 * <p>Uses {@code models/block/model_workbench.json}'s {@code "particle"} sprite
 * ({@code hexie:item/free_tools/model_workbench}, stitched into {@code BLOCK_ATLAS}),
 * zero custom {@code VertexConsumer}/{@code Tesselator} calls, and zero chunk loading
 * ({@code getChunkNow} + loaded chunk {@code getBlockEntities()} iteration).</p>
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID, value = Dist.CLIENT)
public final class ModelWorkbenchAnchorHighlightRenderer {

    private static final int SCAN_RADIUS_BLOCKS = 48;
    private static final double SCAN_RADIUS_SQ = SCAN_RADIUS_BLOCKS * (double) SCAN_RADIUS_BLOCKS;
    /** Vanilla {@code BlockMarker} lifetime is 80 ticks; respawn slightly ahead for seamless continuity. */
    private static final long RESPAWN_INTERVAL_TICKS = 76L;

    private static final Map<BlockPos, Long> LAST_SPAWN_TICK = new HashMap<>();
    private static final Set<BlockPos> SEEN_SCRATCH = new HashSet<>();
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

        double px = player.getX();
        double py = player.getEyeY();
        double pz = player.getZ();
        int minCx = Mth.floor(px - SCAN_RADIUS_BLOCKS) >> 4;
        int maxCx = Mth.floor(px + SCAN_RADIUS_BLOCKS) >> 4;
        int minCz = Mth.floor(pz - SCAN_RADIUS_BLOCKS) >> 4;
        int maxCz = Mth.floor(pz + SCAN_RADIUS_BLOCKS) >> 4;

        SEEN_SCRATCH.clear();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                Map<BlockPos, BlockEntity> blockEntities = chunk.getBlockEntities();
                if (blockEntities.isEmpty()) continue;

                for (BlockEntity be : blockEntities.values()) {
                    if (!(be instanceof ModelWorkbenchBlockEntity) || be.isRemoved()) continue;
                    BlockPos pos = be.getBlockPos();
                    double wx = pos.getX() + 0.5;
                    double wy = pos.getY() + 0.5;
                    double wz = pos.getZ() + 0.5;
                    double dx = wx - px;
                    double dy = wy - py;
                    double dz = wz - pz;
                    if (dx * dx + dy * dy + dz * dz > SCAN_RADIUS_SQ) continue;

                    BlockState state = chunk.getBlockState(pos);
                    if (!(state.getBlock() instanceof ModelWorkbenchBlock)) continue;

                    BlockPos immutablePos = pos.immutable();
                    SEEN_SCRATCH.add(immutablePos);
                    Long lastSpawn = LAST_SPAWN_TICK.get(immutablePos);
                    if (lastSpawn == null || (clientTick - lastSpawn) >= RESPAWN_INTERVAL_TICKS) {
                        level.addParticle(
                                new BlockParticleOption(ParticleTypes.BLOCK_MARKER, state),
                                true,
                                wx, wy, wz,
                                0.0, 0.0, 0.0);
                        LAST_SPAWN_TICK.put(immutablePos, clientTick);
                    }
                }
            }
        }

        if (!LAST_SPAWN_TICK.isEmpty() && SEEN_SCRATCH.size() < LAST_SPAWN_TICK.size()) {
            LAST_SPAWN_TICK.keySet().retainAll(SEEN_SCRATCH);
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clearState();
    }

    static void clearState() {
        LAST_SPAWN_TICK.clear();
        SEEN_SCRATCH.clear();
        lastLevel = null;
    }

    private static boolean isHoldingWorkbench(Player player) {
        return player.getMainHandItem().getItem() instanceof ModelWorkbenchItem
                || player.getOffhandItem().getItem() instanceof ModelWorkbenchItem;
    }
}
