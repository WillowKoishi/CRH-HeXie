package willow.train.hexie.mc.neoforge1211.custom;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.protocol.WindowProtocol;
import willow.train.hexie.custom.protocol.WindowProtocol.Drag;
import willow.train.hexie.custom.protocol.WindowProtocol.Opening;
import willow.train.hexie.custom.protocol.WindowProtocol.Target;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Server thread. Never accepts geometry, permissions, the other sash or player position from the client. */
final class WindowOperationServer {
    private record Sash(Target target, boolean outer) {}
    private record Lease(UUID player, int tick) {}
    private record Sender(long sequence, int tick, int count) {}
    private static final Map<Sash, Lease> LEASES = new HashMap<>();
    private static final Map<UUID, Sender> SENDERS = new HashMap<>();

    private WindowOperationServer() {}

    static void clear() { LEASES.clear(); SENDERS.clear(); }

    static void logout(UUID player) {
        SENDERS.remove(player);
        LEASES.values().removeIf(lease -> player.equals(lease.player()));
    }

    static void expire(int tick) {
        LEASES.values().removeIf(lease -> tick - lease.tick() > 20);
    }

    private static boolean accept(UUID sender, long sequence, int tick) {
        var old = SENDERS.get(sender);
        if (old != null && sequence <= old.sequence()) return false;
        int count = old != null && old.tick() == tick ? old.count() + 1 : 1;
        if (count > 5) return false;
        SENDERS.put(sender, new Sender(sequence, tick, count));
        return true;
    }

    static void handle(ServerPlayer player, Drag drag) {
        var level = player.serverLevel();
        Target t = drag.target();
        UUID sender = player.getUUID();
        int tick = level.getServer().getTickCount();
        if (!player.isAlive() || player.isSpectator() || !player.getMainHandItem().isEmpty()
                || !player.getOffhandItem().isEmpty() || !level.dimension().location().toString().equals(t.dimension())
                || !accept(sender, drag.sequence(), tick)) return;

        BlockPos anchor = NeoForgeLevelBlockSpace.toBlockPos(t.cell());
        StickerEntry entry;
        CarriageBlockSpace space = null;
        if (t.carriage() == null) {
            if (!level.isLoaded(anchor) || !level.mayInteract(player, anchor)) return;
            entry = StickerServerStore.findExact(level, anchor, NeoForgeLevelBlockSpace.toDirection(t.face())).orElse(null);
        } else {
            var sim = NeoForgeHexieServerState.simulationWorld();
            if (sim == null || !NeoForgeConsistRuntimeBridge.tracksCarriage(sender, t.carriage())) return;
            var topology = sim.consists().consistOfCarriage(t.carriage()).orElse(null);
            if (topology == null) return;
            String dim = sim.runtimeState(topology.trainId()).map(state -> state.dimensionId()).orElse(topology.dimensionId());
            if (dim != null && !dim.isBlank() && !dim.equals(t.dimension())) return;
            space = sim.consists().blockSpace(t.carriage()).orElse(null);
            if (space == null) return;
            var cell = space.attachmentCells().get(t.id());
            if (!t.cell().equals(cell)) return;
            entry = space.attachment(t.id()).flatMap(a -> a.payloadAs(StickerAttachmentPayload.class))
                    .map(StickerEntry::fromAttachmentPayload).map(e -> e.withAnchorCell(cell)).orElse(null);
        }
        if (entry == null || entry.mode() != StickerMode.WINDOW || entry.revision() != t.revision()
                || !entry.id().equals(t.id()) || entry.facing() != t.face() || !t.cell().equals(entry.anchorCell())
                || !WindowMechanics.contains(entry, drag.hit())) return;
        var m = entry.window().motion();
        if (m.style() == Style.SEALED || (drag.outer() && m.style() != Style.DOUBLE_LIFT)) return;
        double depth = drag.hit().sub(StickerPlaneMath.faceCenter(t.cell(), t.face())).dot(StickerPlaneMath.outward(t.face()));
        if (depth < -1.25 || depth > .25) return;
        var point = space == null ? drag.hit() : space.worldPose().transform(drag.hit());
        Vec3 end = new Vec3(point.x(), point.y(), point.z());
        Vec3 eye = player.getEyePosition();
        if (eye.distanceToSqr(end) > 36 || !level.mayInteract(player, BlockPos.containing(end))) return;
        BlockHitResult wall = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (wall.getType() == HitResult.Type.BLOCK && wall.getLocation().distanceToSqr(end) > .01
                && (space != null || !entry.footprint().contains(NeoForgeLevelBlockSpace.toCell(wall.getBlockPos())))) return;

        Sash key = new Sash(t, drag.outer());
        Lease held = LEASES.get(key);
        if (held != null && !held.player().equals(sender)) {
            send(sender, new Opening(t, m.inner(), m.outer(), drag.sequence(), true));
            return;
        }
        if (drag.release()) LEASES.remove(key);
        else LEASES.put(key, new Lease(sender, tick));
        var next = m.withOpening(drag.outer(), drag.value());
        var update = new Opening(t, next.inner(), next.outer(), drag.sequence(), false);
        if (m.equals(next)) {
            send(sender, update);
            return;
        }
        if (space == null) {
            var chunk = level.getChunkAt(anchor);
            var data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
            data.put(WindowMechanics.withMotion(entry, next));
            chunk.setUnsaved(true);
        } else {
            space.setWindowOpening(t.id(), next.inner(), next.outer());
            NeoForgeHexieServerState.markSavedDirty();
        }
        // The full, persisted attachment is also the initial state for a new observer.
        byte[] bytes = WindowProtocol.OPENING.encode(update);
        var players = space == null ? level.getChunkSource().chunkMap.getPlayers(level.getChunkAt(anchor).getPos(), false)
                : level.players();
        for (ServerPlayer watcher : players) {
            if (watcher == player || (space != null
                    && !NeoForgeConsistRuntimeBridge.tracksCarriage(watcher.getUUID(), t.carriage()))) continue;
            HexieCore.network().sendToPlayer(watcher.getUUID(), CustomNetOps.WINDOW_OPENING_S2C, bytes);
        }
        HexieCore.network().sendToPlayer(sender, CustomNetOps.WINDOW_OPENING_S2C, bytes);
    }

    private static void send(UUID player, Opening update) {
        HexieCore.network().sendToPlayer(player, CustomNetOps.WINDOW_OPENING_S2C, WindowProtocol.OPENING.encode(update));
    }
}
