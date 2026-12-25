package willow.train.hexie.builder.carrier;

import java.util.Objects;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Lightweight item metadata stored on Harmony Floppy ({@link MediaKind#FLOPPY}) and
 * Harmony Magneto-Optical Disc ({@link MediaKind#MAGNETO_OPTICAL_DISC}) stacks.
 *
 * <p><strong>Hard V3 invariant:</strong> Item NBT NEVER holds raw {@code .crh} bytes; it carries
 * ONLY this lightweight summary plus the SHA-256 {@link AssetHash} referencing {@code ContentAssetStore}.
 */
public record StorageMediaRef(
        MediaKind mediaKind,
        AssetHash archiveHash,
        String title,
        String author,
        String trainName,
        int carriageCount,
        int blockCount,
        double totalLengthMeters,
        int floorHeight,
        String ownerName,
        boolean hasNativeSchedule
) {
    public enum MediaKind {
        /** Harmony Floppy (和谐软盘): stores a single carriage (.crh CARRIAGE). */
        FLOPPY(CrhArchive.Kind.CARRIAGE),
        /** Harmony Magneto-Optical Disc (和谐磁光盘): stores a complete multi-carriage consist (.crh CONSIST). */
        MAGNETO_OPTICAL_DISC(CrhArchive.Kind.CONSIST);

        private final CrhArchive.Kind archiveKind;
        MediaKind(CrhArchive.Kind archiveKind) { this.archiveKind = archiveKind; }
        public CrhArchive.Kind archiveKind() { return archiveKind; }
    }

    public StorageMediaRef {
        Objects.requireNonNull(mediaKind, "mediaKind");
        title = title == null ? "" : title.trim();
        author = author == null ? "" : author.trim();
        trainName = TrainName.normalize(trainName);
        ownerName = TrainName.normalize(ownerName);
        if (carriageCount < 0 || blockCount < 0 || !Double.isFinite(totalLengthMeters) || totalLengthMeters < 0.0) {
            throw new IllegalArgumentException("Invalid StorageMediaRef metrics");
        }
        floorHeight = Math.max(BogeyTuning.MIN_HEIGHT, Math.min(BogeyTuning.MAX_HEIGHT, floorHeight));
        if (archiveHash != null && mediaKind == MediaKind.FLOPPY && carriageCount != 1) {
            throw new IllegalArgumentException("Loaded Harmony Floppy must contain exactly 1 carriage");
        }
        if (archiveHash != null && carriageCount < 1) {
            throw new IllegalArgumentException("Loaded media must contain at least 1 carriage");
        }
    }

    public static StorageMediaRef empty(MediaKind kind) {
        return draft(kind, "", "");
    }

    /** A blank disk can be labelled before the first pickup or packing operation. */
    public static StorageMediaRef draft(MediaKind kind, String title, String author) {
        return draft(kind, title, author, "");
    }

    public static StorageMediaRef draft(MediaKind kind, String title, String author, String trainName) {
        return new StorageMediaRef(kind, null, title, author, trainName, 0, 0, 0.0, BogeyTuning.DEFAULT_HEIGHT, "", false);
    }

    public StorageMediaRef(MediaKind kind, AssetHash hash, String title, String author, String trainName,
                           int cars, int blocks, double length, int floor) {
        this(kind, hash, title, author, trainName, cars, blocks, length, floor, "", false);
    }

    public StorageMediaRef(MediaKind kind, AssetHash hash, String title, String author,
                           int cars, int blocks, double length, int floor) {
        this(kind, hash, title, author, "", cars, blocks, length, floor, "", false);
    }

    public StorageMediaRef(MediaKind kind, AssetHash hash, String title, int cars, int blocks, double length, int floor) {
        this(kind, hash, title, "", "", cars, blocks, length, floor, "", false);
    }

    public static StorageMediaRef fromArchive(MediaKind kind, AssetHash archiveHash, CrhArchive archive) {
        Objects.requireNonNull(archiveHash, "archiveHash");
        Objects.requireNonNull(archive, "archive");
        if (kind == MediaKind.FLOPPY && archive.kind() != CrhArchive.Kind.CARRIAGE) {
            throw new IllegalArgumentException("Harmony Floppy only accepts CARRIAGE archives");
        }
        return new StorageMediaRef(
                kind,
                archiveHash,
                archive.title(),
                archive.author(),
                archive.trainName(),
                archive.carriages().size(),
                archive.totalBlockCount(),
                archive.totalLengthMeters(),
                archive.floorHeight(),
                archive.trainState().ownerName(),
                archive.trainState().hasNativeSchedule()
        );
    }

    public boolean isEmpty() {
        return archiveHash == null;
    }

    public boolean isLoaded() {
        return archiveHash != null;
    }
}
