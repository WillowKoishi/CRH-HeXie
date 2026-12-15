package willow.train.hexie.consist.sync;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.SyncMessage.Body;
import willow.train.hexie.consist.sync.SyncMessage.CellPatch;
import willow.train.hexie.consist.sync.SyncMessage.Composition;
import willow.train.hexie.consist.sync.SyncMessage.GetBody;
import willow.train.hexie.consist.sync.SyncMessage.Interest;

/**
 * Strict two-tier append-only carriage block synchronization cache (pure Java 17, ZERO motion/pose state):
 * <ul>
 *   <li><strong>Tier 1 — Persistent block cache ({@code persistentBodies} &amp; {@code persistentBaked})</strong>:
 *       strictly <strong>append-only</strong> ({@code putIfAbsent} ONLY — write-once per {@code carriageId},
 *       NEVER overwritten and NEVER evicted on untrack, chunk unload, or server disconnect). Holds strictly
 *       static carriage block cells and their initial baked static render+collision artifacts ({@code B})
 *       for each newly seen vehicle.</li>
 *   <li><strong>Tier 2 — Temporary session state ({@code membership, trackingSeq, active, sessionOverlays,
 *       pendingOverlayResync, latestCompositionRevision})</strong>: holds active server sync state and live
 *       in-session cell delta / re-bake overlays without ever mutating {@code persistentBodies}; reclaimed
 *       ONLY on disconnect/logout via {@link #resetSession()}.</li>
 * </ul>
 */
public final class SyncClientCache<B> {
    // ---- Tier 2: Temporary session-scoped state (cleared ONLY on logout via resetSession) ----
    private long latestCompositionRevision = -1;
    private final Map<UUID, MemberView> membership = new HashMap<>();
    private final Map<UUID, Long> trackingSeq = new HashMap<>();
    private final Set<UUID> active = new HashSet<>();
    private final Map<UUID, CarriageBody<B>> sessionOverlays = new HashMap<>();
    private final Set<UUID> pendingOverlayResync = new HashSet<>();

    // ---- Tier 1: Persistent carriage block cache (ZERO motion; STRICTLY APPEND-ONLY via putIfAbsent ONLY) ----
    private final Map<UUID, CarriageBody<B>> persistentBodies = new HashMap<>();
    private final Map<UUID, B> persistentBaked = new HashMap<>();

    public synchronized Map<UUID, MemberView> membership() { return Map.copyOf(membership); }
    public synchronized long latestCompositionRevision() { return latestCompositionRevision; }
    public synchronized boolean hasPersistentBody(UUID id) { return id != null && persistentBodies.containsKey(id); }
    public synchronized int persistentBodyCount() { return persistentBodies.size(); }

    /** Returns the active carriage body's content revision (or {@code 0L} if not cached). */
    public synchronized long currentContentRevision(UUID id) {
        return body(id).map(CarriageBody::contentRevision).orElse(0L);
    }

    /**
     * Returns {@code true} when {@code id} has no Tier-1 persistent body yet OR its active body
     * revision lags behind the latest known server {@link MemberView#contentRevision()}.
     */
    public synchronized boolean needsBodyDownload(UUID id) {
        if (id == null) return false;
        if (!persistentBodies.containsKey(id)) return true;
        MemberView member = membership.get(id);
        if (member == null) return false;
        return currentContentRevision(id) < member.contentRevision();
    }

    /** Returns the active carriage body view (temporary session overlay if patched online, else persistent base). */
    public synchronized Optional<CarriageBody<B>> body(UUID id) {
        if (id == null) return Optional.empty();
        CarriageBody<B> overlay = sessionOverlays.get(id);
        if (overlay != null) return Optional.of(overlay);
        return persistentBody(id);
    }

    private final Map<UUID, CarriageBody<B>> persistentBakedBodies = new HashMap<>();

    /** Returns strictly the immutable persistent base carriage body (never overwritten by session overlays). */
    public synchronized Optional<CarriageBody<B>> persistentBody(UUID id) {
        if (id == null) return Optional.empty();
        CarriageBody<B> withBaked = persistentBakedBodies.get(id);
        if (withBaked != null) return Optional.of(withBaked);
        CarriageBody<B> base = persistentBodies.get(id);
        if (base == null) return Optional.empty();
        if (base.baked().isPresent()) return Optional.of(base);
        B baked = persistentBaked.get(id);
        if (baked == null) return Optional.of(base);
        CarriageBody<B> merged = base.withBaked(baked);
        persistentBakedBodies.put(id, merged);
        return Optional.of(merged);
    }

    /**
     * Seeds a carriage block snapshot loaded from persistent local disk storage strictly via {@code putIfAbsent}
     * without overwriting any already-cached entry. Contains strictly static block data (never motion).
     */
    public synchronized boolean seedPersistentBody(UUID id, CarriageBody<B> persisted) {
        if (id == null || persisted == null) return false;
        if (persistentBodies.putIfAbsent(id, persisted) != null) return false;
        persisted.baked().ifPresent(b -> persistentBaked.putIfAbsent(id, b));
        return true;
    }

    /**
     * Clears ONLY temporary session state and temporary overlays on server disconnect/logout while preserving
     * 100% of the append-only persistent carriage block cache ({@code persistentBodies} &amp; {@code persistentBaked}).
     */
    public synchronized void resetSession() {
        latestCompositionRevision = -1;
        membership.clear();
        trackingSeq.clear();
        active.clear();
        sessionOverlays.clear();
        pendingOverlayResync.clear();
    }

    public synchronized Optional<GetBody> receive(Interest interest) {
        Objects.requireNonNull(interest, "interest");
        UUID id = interest.carriageId();
        long seq = interest.interestSeq();
        long previous = trackingSeq.getOrDefault(id, -1L);
        if (seq < previous || interest.tracking() && seq == previous) return Optional.empty();
        trackingSeq.put(id, seq);
        if (!interest.tracking()) {
            // Untracking / chunk unload stops live patch delivery ONLY; persistent carriage block cache is NEVER evicted.
            active.remove(id);
            pendingOverlayResync.remove(id);
            return Optional.empty();
        }
        active.add(id);
        MemberView member = membership.get(id);
        if (member == null) return Optional.empty();
        // Tier-1 persistentBodies is strictly append-only (never overwritten); if an offline edit advanced
        // contentRevision on the server, request a Tier-2 sessionOverlay catch-up without mutating Tier-1.
        if (persistentBodies.containsKey(id)) {
            CarriageBody<B> current = sessionOverlays.getOrDefault(id, persistentBodies.get(id));
            if (current != null && member.contentRevision() > current.contentRevision()) {
                pendingOverlayResync.add(id);
                return Optional.of(new GetBody(id, seq, current.contentRevision()));
            }
            return Optional.empty();
        }
        return Optional.of(new GetBody(id, seq, 0L));
    }

    public synchronized List<GetBody> receive(Composition composition) {
        Objects.requireNonNull(composition, "composition");
        if (composition.compositionRevision() <= latestCompositionRevision) return List.of();
        var affectedTrains = new HashSet<>(composition.removed());
        var incoming = new LinkedHashMap<UUID, MemberView>();
        for (var train : composition.changed()) {
            affectedTrains.add(train.trainId());
            for (int i = 0; i < train.orderedCarriages().size(); i++) {
                var id = train.orderedCarriages().get(i);
                var old = membership.get(id);
                long revision = train.contentRevisions().get(i);
                if (old != null) revision = Math.max(revision, old.contentRevision());
                var member = new MemberView(train.trainId(), i, train.reversed().get(i), revision);
                if (incoming.put(id, member) != null) throw new IllegalArgumentException("Duplicate member " + id);
            }
        }
        membership.values().removeIf(member -> affectedTrains.contains(member.trainId()));
        membership.putAll(incoming);
        latestCompositionRevision = composition.compositionRevision();
        var requests = new ArrayList<GetBody>();
        incoming.forEach((id, member) -> {
            if (!active.contains(id)) return;
            Long seq = trackingSeq.get(id);
            if (seq == null) return;
            if (!persistentBodies.containsKey(id)) {
                requests.add(new GetBody(id, seq, 0L));
            } else {
                CarriageBody<B> current = sessionOverlays.getOrDefault(id, persistentBodies.get(id));
                if (current != null && member.contentRevision() > current.contentRevision()) {
                    pendingOverlayResync.add(id);
                    requests.add(new GetBody(id, seq, current.contentRevision()));
                }
            }
        });
        return List.copyOf(requests);
    }

    /**
     * Installs a newly fetched carriage {@link Body}.
     * <ul>
     *   <li>If {@code carriageId} is NEW (absent from {@code persistentBodies}), appends it strictly via
     *       {@code putIfAbsent} (write-once, never overwritten) and returns {@code true}.</li>
     *   <li>If {@code carriageId} already exists in {@code persistentBodies}, NEVER overwrites the persistent
     *       entry; only updates temporary {@code sessionOverlays} when explicitly requested by an in-session
     *       patch gap recovery.</li>
     * </ul>
     */
    public synchronized boolean receive(Body packet) {
        Objects.requireNonNull(packet, "packet");
        UUID id = packet.carriageId();
        if (!tracking(id, packet.interestSeq())) return false;
        if (!persistentBodies.containsKey(id)) {
            var member = membership.get(id);
            if (member != null && packet.contentRevision() < member.contentRevision()) return false;
            var fresh = new CarriageBody<B>(packet.contentRevision(), BodyCells.decode(packet.cells()), Optional.empty());
            if (persistentBodies.putIfAbsent(id, fresh) != null) return false;
            membership.computeIfPresent(id, (key, m) -> new MemberView(m.trainId(), m.index(),
                    m.reversed(), Math.max(m.contentRevision(), fresh.contentRevision())));
            pendingOverlayResync.remove(id);
            return true;
        }
        if (!pendingOverlayResync.contains(id)) {
            return false; // Persistent carriage already exists -> NEVER overwrite!
        }
        var current = sessionOverlays.getOrDefault(id, persistentBodies.get(id));
        if (current != null && current.contentRevision() >= packet.contentRevision()) return false;
        var member = membership.get(id);
        if (member != null && packet.contentRevision() < member.contentRevision()) return false;
        Optional<B> retainedBaked = current != null && current.baked().isPresent()
                ? current.baked()
                : Optional.ofNullable(persistentBaked.get(id));
        var overlay = new CarriageBody<B>(packet.contentRevision(), BodyCells.decode(packet.cells()), retainedBaked);
        sessionOverlays.put(id, overlay);
        pendingOverlayResync.remove(id);
        membership.computeIfPresent(id, (key, m) -> new MemberView(m.trainId(), m.index(),
                m.reversed(), Math.max(m.contentRevision(), overlay.contentRevision())));
        return true;
    }

    /**
     * Applies an incremental live {@link CellPatch} strictly into temporary {@code sessionOverlays}
     * without ever mutating or overwriting the append-only {@code persistentBodies}.
     */
    public Optional<GetBody> receive(CellPatch patch) {
        return receive(patch, PatchImpact.STRUCTURE);
    }

    public enum PatchImpact { ANIMATION, ANIMATION_AND_COLLISION, STRUCTURE }

    public synchronized Optional<GetBody> receive(CellPatch patch, PatchImpact impact) {
        Objects.requireNonNull(patch, "patch");
        UUID id = patch.carriageId();
        if (!tracking(id, patch.interestSeq())) return Optional.empty();
        var current = sessionOverlays.getOrDefault(id, persistentBodies.get(id));
        if (current != null && patch.newRevision() <= current.contentRevision()) return Optional.empty();
        if (current == null || current.contentRevision() != patch.baseRevision()) {
            pendingOverlayResync.add(id);
            return Optional.of(new GetBody(id, trackingSeq.get(id), current == null ? 0L : current.contentRevision()));
        }
        Map<Cell, BlockStateData> cells;
        if (impact == PatchImpact.STRUCTURE) {
            cells = new HashMap<>(current.cells());
            for (var change : patch.changes()) {
                if (change.block().isPresent()) cells.put(change.cell(), change.block().get());
                else cells.remove(change.cell());
            }
        } else {
            cells = current.withMotion(patch.changes());
        }
        Optional<B> retainedBaked = current.baked().isPresent()
                ? current.baked()
                : Optional.ofNullable(persistentBaked.get(id));
        var layout = impact == PatchImpact.STRUCTURE ? null : current.layout();
        long collisionRevision = impact == PatchImpact.ANIMATION ? current.collisionRevision() : patch.newRevision();
        sessionOverlays.put(id, new CarriageBody<>(patch.newRevision(), cells, retainedBaked, layout, collisionRevision));
        membership.computeIfPresent(id, (key, member) -> new MemberView(member.trainId(), member.index(),
                member.reversed(), Math.max(member.contentRevision(), patch.newRevision())));
        return Optional.empty();
    }

    /** An intervening control input can advance network content without changing collision geometry. */
    public synchronized boolean installCollision(UUID id, long seq, long collisionRevision, B baked) {
        if (seq >= 0 && !tracking(id, seq)) return false;
        var current = body(id).orElse(null);
        return current != null && current.collisionRevision() == collisionRevision
                && installBaked(id, current.contentRevision(), baked);
    }

    /** The worker captures both versions at submission. Calling this method is the install callback. */
    public synchronized boolean installBaked(UUID id, long seq, long contentRevision, B baked) {
        if (id == null || baked == null || !tracking(id, seq)) return false;
        return installBaked(id, contentRevision, baked);
    }

    /**
     * Installs a baked static artifact for {@code contentRevision}:
     * <ul>
     *   <li>If a temporary session overlay is active for {@code id}, updates the session overlay only;</li>
     *   <li>Else if {@code id} exists in {@code persistentBodies} at {@code contentRevision} and has not yet
     *       sealed its initial baked artifact, appends it once via {@code persistentBaked.putIfAbsent};</li>
     *   <li>If the persistent baked artifact is already sealed (e.g. a subsequent live attachment re-bake),
     *       stores the re-baked artifact in {@code sessionOverlays} so the persistent tier is NEVER overwritten.</li>
     * </ul>
     */
    public synchronized boolean installBaked(UUID id, long contentRevision, B baked) {
        if (id == null || baked == null) return false;
        CarriageBody<B> overlay = sessionOverlays.get(id);
        if (overlay != null) {
            if (overlay.contentRevision() != contentRevision) return false;
            sessionOverlays.put(id, overlay.withBaked(baked));
            return true;
        }
        CarriageBody<B> persistent = persistentBodies.get(id);
        if (persistent == null || persistent.contentRevision() != contentRevision) return false;
        if (persistent.baked().isEmpty() && persistentBaked.putIfAbsent(id, baked) == null) {
            persistentBakedBodies.putIfAbsent(
                    id, persistent.withBaked(baked));
            return true;
        }
        // Persistent tier is already sealed -> keep live session re-bake strictly in temporary sessionOverlays!
        sessionOverlays.put(id, persistent.withBaked(baked));
        return true;
    }

    private boolean tracking(UUID id, long seq) {
        return active.contains(id) && Long.valueOf(seq).equals(trackingSeq.get(id));
    }
}
