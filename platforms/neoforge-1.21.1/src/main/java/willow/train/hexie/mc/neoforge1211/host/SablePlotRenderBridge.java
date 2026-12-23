package willow.train.hexie.mc.neoforge1211.host;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.ClientPlot;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.scene.PoseBatch;
import willow.train.hexie.render.scene.SceneTxnQueue;

/**
 * Client plot ownership only. Storage chunks use the same incremental block index, window
 * cuts, asset invalidation and upload budget as other chunks. Only their roots move per frame.
 */
final class SablePlotRenderBridge {
    private static final String SOURCE = "sable_plots";
    private static final class ActivePlot {
        final ClientPlot plot;
        final BlockRenderFrame frame;
        final String animationSource;
        WorldVisualEmitter emitter;

        ActivePlot(ClientPlot plot, long groupId) {
            this.plot = plot;
            frame = new BlockRenderFrame(groupId, plot);
            animationSource = "sable_plot_anim_" + groupId;
        }

        void retire() {
            if (emitter == null) return;
            emitter.clear();
            HexieCore.renderer().submit(RenderSubmission.builder(animationSource, 0L, 1f).build());
        }
    }

    private final NeoForgeWorldRenderBridge owner;
    private final Long2ObjectLinkedOpenHashMap<ActivePlot> plots = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectOpenHashMap<ActivePlot> chunks = new Long2ObjectOpenHashMap<>();
    private final PoseBatch poses = new PoseBatch(0L, SOURCE, 0L, 16);
    private long nextRoot = 0x48585000_00000001L;

    SablePlotRenderBridge(NeoForgeWorldRenderBridge owner) {
        this.owner = owner;
    }

    BlockRenderFrame frameAt(ClientLevel level, long key) {
        if (!SableCompatHooks.hasClientPlotProvider()) return BlockRenderFrame.WORLD;
        ActivePlot cached = chunks.get(key);
        if (cached != null && !cached.plot.removed()) return cached.frame;
        var handle = SableCompatHooks.clientPlotAt(level, ChunkPos.getX(key), ChunkPos.getZ(key));
        if (handle == null) return BlockRenderFrame.WORLD;
        long id = handle.origin().asLong();
        ActivePlot plot = plots.get(id);
        if (plot == null || plot.plot.removed()) {
            if (plot != null) plot.retire();
            plot = new ActivePlot(handle, nextRoot++);
            plots.put(id, plot);
        }
        chunks.put(key, plot);
        return plot.frame;
    }

    WorldVisualEmitter emitter(long key, WorldVisualEmitter world) {
        ActivePlot plot = chunks.get(key);
        return plot == null || plot.emitter == null ? world : plot.emitter;
    }

    WorldVisualEmitter emitterForSubmission(long key, WorldVisualEmitter world) {
        ActivePlot plot = chunks.get(key);
        if (plot == null) return world;
        if (plot.emitter == null) plot.emitter = owner.createSubEmitter(plot.animationSource);
        return plot.emitter;
    }

    void chunkUnloaded(long key) {
        chunks.remove(key);
    }

    void clearState() {
        for (var plot : plots.values()) plot.retire();
        plots.clear();
        chunks.clear();
        SceneTxnQueue.clearSource(SOURCE);
    }

    void tick(long gameTime, long animationFrame) {
        if (plots.isEmpty()) return;
        boolean removed = false;
        var it = plots.values().iterator();
        while (it.hasNext()) {
            ActivePlot plot = it.next();
            if (plot.plot.removed()) {
                plot.retire();
                it.remove();
                removed = true;
            } else if (plot.emitter != null) {
                plot.emitter.tickAnimatedWorldBlocks(gameTime);
                var next = plot.emitter.emitAnimatedWorldTick(animationFrame, null);
                if (next.isPresent()) HexieCore.renderer().submit(plot.frame.attach(next.get()));
            }
        }
        if (removed) chunks.values().removeIf(value -> value.plot.removed());
        if (plots.isEmpty()) SceneTxnQueue.clearSource(SOURCE);
    }

    void onRenderFrame(ClientLevel level, long frameId, float partialTick) {
        if (plots.isEmpty()) return;
        poses.reset(frameId, level.getGameTime());
        for (var plot : plots.values()) {
            if (!plot.plot.removed()) {
                poses.addPose(plot.frame.parent(), ActionGroupFrame.ROOT_PARENT, plot.frame.worldPose(frameId, partialTick));
            }
        }
        SceneTxnQueue.submitPoseBatch(poses);
    }
}
