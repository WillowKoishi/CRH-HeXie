package willow.train.hexie.consist.sync;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Shared canonical immutable DTOs and contracts for carriage-body and consist composition synchronization,
 * preserving full {@code VehicleSyncData} parity over strong-typed Z0 {@link Cell} and {@link BlockStateData}.
 */
public final class VehicleSyncTypes {
    private VehicleSyncTypes() {}

    /** A saved snapshot can defer converting cells until a tracking client needs geometry. */
    public interface CarriageContent {
        long contentRevision();
        Map<Cell, BlockStateData> cells();
    }

    /** Standalone immutable carriage snapshot implementing {@link CarriageContent}. */
    public record CarriageRecord(
            UUID carriageId,
            long contentRevision,
            Map<Cell, BlockStateData> cells
    ) implements CarriageContent {
        public CarriageRecord {
            Objects.requireNonNull(carriageId, "carriageId");
            cells = Map.copyOf(Objects.requireNonNull(cells, "cells"));
        }
    }

    public interface Membership {
        UUID trainId();
        int index();
        boolean reversed();
        long contentRevision();
    }

    public record TrainRecord(UUID trainId, List<Member> members) {
        public record Member(UUID carriageId, boolean reversed) {
            public Member {
                Objects.requireNonNull(carriageId, "carriageId");
            }
        }

        public TrainRecord {
            Objects.requireNonNull(trainId, "trainId");
            members = List.copyOf(Objects.requireNonNull(members, "members"));
        }
    }
}
