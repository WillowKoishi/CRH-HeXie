package willow.train.hexie.track.spi;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.engine.RouteCursor;

/**
 * External station / depot in-place assembly, disassembly, and consist relocation port (SPI #8).
 */
public interface ExternalStationAssemblyPort {

    record AssemblyRequest(
            Id dimensionId,
            String stationId,
            RouteCursor targetCursor,
            String consistName,
            UUID requesterPlayerId,
            Map<String, String> metadata) {
        public AssemblyRequest {
            Objects.requireNonNull(dimensionId, "dimensionId");
            stationId = stationId == null ? "" : stationId;
            Objects.requireNonNull(targetCursor, "targetCursor");
            consistName = consistName == null ? "" : consistName;
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }

    record DisassemblyRequest(
            UUID trainId,
            Id dimensionId,
            String stationId,
            UUID requesterPlayerId,
            boolean preserveCargo) {
        public DisassemblyRequest {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(dimensionId, "dimensionId");
            stationId = stationId == null ? "" : stationId;
        }
    }

    record RelocationRequest(
            UUID trainId,
            Id targetDimensionId,
            RouteCursor targetCursor,
            UUID requesterPlayerId) {
        public RelocationRequest {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(targetDimensionId, "targetDimensionId");
            Objects.requireNonNull(targetCursor, "targetCursor");
        }
    }

    record AssemblyResult(
            boolean success,
            UUID trainId,
            String errorCode,
            String message) {
        public AssemblyResult {
            errorCode = errorCode == null ? "" : errorCode;
            message = message == null ? "" : message;
        }

        public static AssemblyResult ok(UUID trainId) {
            return new AssemblyResult(true, Objects.requireNonNull(trainId, "trainId"), "", "");
        }

        public static AssemblyResult fail(String errorCode, String message) {
            return new AssemblyResult(false, null, Objects.requireNonNull(errorCode, "errorCode"), message);
        }
    }

    AssemblyResult assembleAtStation(AssemblyRequest request);

    AssemblyResult disassembleAtStation(DisassemblyRequest request);

    AssemblyResult relocateConsist(RelocationRequest request);
}
