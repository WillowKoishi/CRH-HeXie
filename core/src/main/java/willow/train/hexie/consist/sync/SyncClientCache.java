package willow.train.hexie.consist.sync;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.SyncMessage.Body;
import willow.train.hexie.consist.sync.SyncMessage.CellPatch;
import willow.train.hexie.consist.sync.SyncMessage.Composition;
import willow.train.hexie.consist.sync.SyncMessage.GetBody;
import willow.train.hexie.consist.sync.SyncMessage.Interest;

/**
 * Keeps the first body and its initial bake across reconnects. Membership, subscriptions,
 * live cell patches and replacement bakes belong to a single session.
 */
public final class SyncClientCache<B> {
    private long latestCompositionRevision = -1;
    private final Map<UUID, MemberView> membership = new HashMap<>();
    private final Map<UUID, Subscription> subscriptions = new HashMap<>();
    private final Map<UUID, CarriageBody<B>> sessionOverlays = new HashMap<>();
    // Lowest acceptable reply for each outstanding request. Several edits can be in flight at once.
    private final Map<UUID, Long> pendingOverlayResync = new HashMap<>();

    // Both maps are append-only. The baked view shares cells and layout with the original.
    private final Map<UUID, CarriageBody<B>> persistentBodies = new HashMap<>();
    private final Map<UUID, CarriageBody<B>> persistentBakedBodies = new HashMap<>();

    private static final class Subscription {
        final Interest notice;
        boolean ready;

        Subscription(Interest notice) {
            this.notice = notice;
        }
    }

    public synchronized Map<UUID, MemberView> membership() { return Map.copyOf(membership); }
    public synchronized Optional<MemberView> member(UUID id) { return Optional.ofNullable(membership.get(id)); }
    public synchronized long latestCompositionRevision() { return latestCompositionRevision; }
    public synchronized boolean hasPersistentBody(UUID id) { return id != null && persistentBodies.containsKey(id); }
    public synchronized int persistentBodyCount() { return persistentBodies.size(); }

    /** Returns the active content revision, or zero if no body is cached. */
    public synchronized long currentContentRevision(UUID id) {
        var current = currentBody(id);
        return current != null ? current.contentRevision() : 0L;
    }

    /**
     * Returns {@code true} when {@code id} has no Tier-1 persistent body yet OR its active body
     * revision lags behind the latest known server {@link MemberView#contentRevision()}.
     */
    public synchronized boolean needsBodyDownload(UUID id) {
        if (id == null) return false;
        if (!persistentBodies.containsKey(id) || pendingOverlayResync.containsKey(id)) return true;
        MemberView member = membership.get(id);
        if (member == null) return false;
        return currentContentRevision(id) < member.contentRevision();
    }

    /** Returns the active carriage body view (temporary session overlay if patched online, else persistent base). */
    public synchronized Optional<CarriageBody<B>> body(UUID id) {
        return Optional.ofNullable(currentBody(id));
    }

    private CarriageBody<B> currentBody(UUID id) {
        var overlay = sessionOverlays.get(id);
        return overlay != null ? overlay : baseBody(id);
    }

    private CarriageBody<B> baseBody(UUID id) {
        var baked = persistentBakedBodies.get(id);
        return baked != null ? baked : persistentBodies.get(id);
    }

    /** The original cached body, including its first bake when available. */
    public synchronized Optional<CarriageBody<B>> persistentBody(UUID id) {
        return Optional.ofNullable(baseBody(id));
    }

    /**
     * Seeds a carriage block snapshot loaded from persistent local disk storage strictly via {@code putIfAbsent}
     * without overwriting any already-cached entry. Contains strictly static block data (never motion).
     */
    public synchronized boolean seedPersistentBody(UUID id, CarriageBody<B> persisted) {
        if (id == null || persisted == null) return false;
        if (persistentBodies.putIfAbsent(id, persisted) != null) return false;
        // A disk read can arrive after the composition requested this very revision.
        clearSatisfiedRequest(id, persisted.contentRevision());
        return true;
    }

    /** Drops live state on disconnect. The persistent bodies and their first bakes survive. */
    public synchronized void resetSession() {
        latestCompositionRevision = -1;
        membership.clear();
        subscriptions.clear();
        sessionOverlays.clear();
        pendingOverlayResync.clear();
    }

    /** Acknowledge an interest change immediately when no disk lookup is needed. */
    public synchronized Optional<GetBody> receive(Interest interest) {
        return beginInterest(interest) ? completeInterest(interest) : Optional.empty();
    }

    /**
     * Reserves the sequence before an asynchronous disk lookup. Untracking closes that
     * sequence permanently, so a late task cannot subscribe the same carriage again.
     */
    public synchronized boolean beginInterest(Interest interest) {
        Objects.requireNonNull(interest, "interest");
        UUID id = interest.carriageId();
        Subscription current = subscriptions.get(id);
        if (interest.interestSeq() < 0) return false;
        if (current != null) {
            long previous = current.notice.interestSeq();
            if (interest.interestSeq() < previous) return false;
            if (interest.interestSeq() == previous && (interest.tracking() || !current.notice.tracking())) return false;
        }
        subscriptions.put(id, new Subscription(interest));
        if (!interest.tracking()) pendingOverlayResync.remove(id);
        return true;
    }

    /** Pass the original notice. A delayed completion must not match a reused sequence after reconnect. */
    public synchronized Optional<GetBody> completeInterest(Interest interest) {
        UUID id = interest.carriageId();
        Subscription current = subscriptions.get(id);
        if (current == null || current.notice != interest || current.ready || !interest.tracking()) {
            return Optional.empty();
        }
        current.ready = true;
        MemberView member = membership.get(id);
        return member == null ? Optional.empty() : requestIfBehind(id, interest.interestSeq(), member.contentRevision());
    }

    /** The current subscription, including any pending disk lookup, or -1 when untracked. */
    public synchronized long trackedSequence(UUID id) {
        Subscription current = subscriptions.get(id);
        return current != null && current.notice.tracking() ? current.notice.interestSeq() : -1L;
    }

    private Optional<GetBody> requestIfBehind(UUID id, long sequence, long requiredRevision) {
        var current = currentBody(id);
        if (current != null && current.contentRevision() >= requiredRevision) return Optional.empty();
        pendingOverlayResync.merge(id, requiredRevision, Math::max);
        return Optional.of(new GetBody(id, sequence, current == null ? 0L : current.contentRevision()));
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
            Subscription current = subscriptions.get(id);
            if (current != null && current.ready) {
                requestIfBehind(id, current.notice.interestSeq(), member.contentRevision()).ifPresent(requests::add);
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
        long revision = packet.contentRevision();
        Long requested = pendingOverlayResync.get(id);
        if (requested != null && revision < requested) return false;
        var member = membership.get(id);
        if (member != null && revision < member.contentRevision()) return false;

        var current = currentBody(id);
        if (current == null) {
            var fresh = new CarriageBody<B>(revision, BodyCells.decode(packet.cells()), Optional.empty());
            if (persistentBodies.putIfAbsent(id, fresh) != null) return false;
        } else {
            if (requested == null || revision <= current.contentRevision()) return false;
            var overlay = new CarriageBody<B>(revision, BodyCells.decode(packet.cells()), current.baked());
            sessionOverlays.put(id, overlay);
        }
        appliedRevision(id, revision);
        return true;
    }

    private void clearSatisfiedRequest(UUID id, long revision) {
        Long requested = pendingOverlayResync.get(id);
        if (requested != null && requested <= revision) pendingOverlayResync.remove(id);
    }

    private void appliedRevision(UUID id, long revision) {
        clearSatisfiedRequest(id, revision);
        membership.computeIfPresent(id, (key, member) -> new MemberView(member.trainId(), member.index(),
                member.reversed(), Math.max(member.contentRevision(), revision)));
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
        var current = currentBody(id);
        if (current != null && patch.newRevision() <= current.contentRevision()) return Optional.empty();
        if (patch.requiresFullBody() || current == null || current.contentRevision() != patch.baseRevision()) {
            return requestIfBehind(id, patch.interestSeq(), patch.newRevision());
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
        Optional<B> retainedBaked = current.baked();
        var layout = impact == PatchImpact.STRUCTURE ? null : current.layout();
        long collisionRevision = impact == PatchImpact.ANIMATION ? current.collisionRevision() : patch.newRevision();
        sessionOverlays.put(id, new CarriageBody<>(patch.newRevision(), cells, retainedBaked, layout, collisionRevision));
        appliedRevision(id, patch.newRevision());
        return Optional.empty();
    }

    /** An intervening control input can advance network content without changing collision geometry. */
    public synchronized boolean installCollision(UUID id, long seq, long collisionRevision, B baked) {
        if (seq >= 0 && !tracking(id, seq)) return false;
        var current = currentBody(id);
        return current != null && current.collisionRevision() == collisionRevision
                && installBaked(id, current.contentRevision(), baked);
    }

    /** The worker captures both versions at submission. Calling this method is the install callback. */
    public synchronized boolean installBaked(UUID id, long seq, long contentRevision, B baked) {
        if (id == null || baked == null || !tracking(id, seq)) return false;
        return installBaked(id, contentRevision, baked);
    }

    /** Seal the first persistent bake. Subsequent bakes are visible only until disconnect. */
    public synchronized boolean installBaked(UUID id, long contentRevision, B baked) {
        if (id == null || baked == null) return false;
        CarriageBody<B> current = currentBody(id);
        if (current == null || current.contentRevision() != contentRevision) return false;
        var updated = current.withBaked(baked);
        if (current.baked().isEmpty() && !sessionOverlays.containsKey(id)) {
            persistentBakedBodies.putIfAbsent(id, updated);
        } else {
            sessionOverlays.put(id, updated);
        }
        return true;
    }

    private boolean tracking(UUID id, long seq) {
        Subscription current = subscriptions.get(id);
        return current != null && current.ready && current.notice.interestSeq() == seq;
    }
}
