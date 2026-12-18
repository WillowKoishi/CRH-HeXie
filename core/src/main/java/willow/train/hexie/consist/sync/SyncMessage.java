package willow.train.hexie.consist.sync;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;

public sealed interface SyncMessage {
    record Interest(UUID carriageId, long interestSeq, boolean tracking) implements SyncMessage {
        public Interest {
            Objects.requireNonNull(carriageId, "carriageId");
        }
    }

    /** Each changed train is its complete new membership. removed contains train IDs. */
    record Composition(long compositionRevision, List<TrainComposition> changed,
                       List<UUID> removed) implements SyncMessage {
        public Composition {
            changed = List.copyOf(changed);
            removed = List.copyOf(removed);
        }
    }

    /** Zero also denotes an empty cache: revision-zero bodies must be returned for such a request. */
    record GetBody(UUID carriageId, long interestSeq, long haveContentRevision) implements SyncMessage {
        public GetBody {
            Objects.requireNonNull(carriageId, "carriageId");
        }
    }

    record Body(UUID carriageId, long interestSeq, long contentRevision, byte[] cells) implements SyncMessage {
        public Body {
            Objects.requireNonNull(carriageId, "carriageId");
            cells = cells.clone();
        }
        @Override public byte[] cells() { return cells.clone(); }
    }

    record CellChange(Cell cell, Optional<BlockStateData> block) {
        public CellChange {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(block, "block");
        }
    }

    record CellPatch(UUID carriageId, long interestSeq, long baseRevision,
                     long newRevision, List<CellChange> changes) implements SyncMessage {
        // Revisions of stored carriages are non-negative. A negative base also triggers the existing
        // revision-mismatch recovery on older clients without adding another packet type.
        private static final long FULL_BODY_REQUIRED = -1L;

        static CellPatch requestFullBody(UUID carriageId, long interestSeq, long newRevision) {
            return new CellPatch(carriageId, interestSeq, FULL_BODY_REQUIRED, newRevision, List.of());
        }

        public boolean requiresFullBody() {
            return baseRevision == FULL_BODY_REQUIRED && changes.isEmpty();
        }

        public CellPatch {
            Objects.requireNonNull(carriageId, "carriageId");
            if (newRevision <= baseRevision) throw new IllegalArgumentException("Content revision must advance");
            changes = List.copyOf(changes);
        }
    }
}
