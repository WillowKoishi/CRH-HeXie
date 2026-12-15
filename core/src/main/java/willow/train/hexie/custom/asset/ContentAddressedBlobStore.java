package willow.train.hexie.custom.asset;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import willow.train.hexie.base.asset.AssetHash;

/**
 * Append-only SHA-256 content-addressed file store.
 *
 * <p>Reads verify file attributes, SHA-256 digest, size cap, and content validator before returning bytes.
 * Never deletes existing files on read failure; when valid bytes matching an expected SHA-256 arrive via
 * {@link #put(String, byte[])}, any missing, truncated, or corrupted file at that digest is repaired in place
 * using fsync + atomic temp-file replacement.
 */
public final class ContentAddressedBlobStore {
    private record Cached(Path file, byte[] bytes, BasicFileAttributes attributes) {}

    private final Path directory;
    private final Path[] readOnlyDirectories;
    private final String extension;
    private final int maxBytes;
    private final Predicate<byte[]> validator;
    private final Map<String, Cached> memory = new HashMap<>();

    public ContentAddressedBlobStore(Path directory, int maxBytes, Predicate<byte[]> validator) {
        this(directory, ".png", maxBytes, validator);
    }

    public ContentAddressedBlobStore(Path directory, String extension, int maxBytes, Predicate<byte[]> validator) {
        this(directory, extension, maxBytes, validator, new Path[0]);
    }

    /** Other locations share the digest, but must pass this store's limits and validator. */
    ContentAddressedBlobStore(Path directory, String extension, int maxBytes, Predicate<byte[]> validator,
                              Path... readOnlyDirectories) {
        Objects.requireNonNull(directory, "directory");
        Objects.requireNonNull(validator, "validator");
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be > 0: " + maxBytes);
        }
        this.directory = directory.toAbsolutePath().normalize();
        this.readOnlyDirectories = readOnlyDirectories.clone();
        for (int i = 0; i < this.readOnlyDirectories.length; i++) {
            this.readOnlyDirectories[i] = this.readOnlyDirectories[i].toAbsolutePath().normalize();
        }
        this.extension = (extension == null || extension.isEmpty()) ? ".png" : extension;
        this.maxBytes = maxBytes;
        this.validator = validator;
    }

    public Path directory() {
        return directory;
    }

    public int maxBytes() {
        return maxBytes;
    }

    public static boolean validHash(String hash) {
        return AssetHash.isValidHex(hash);
    }

    public static String sha256(byte[] bytes) {
        if (bytes == null) {
            return "";
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Fast read returning cached bytes if already loaded in memory, otherwise verifying from disk. */
    public synchronized byte[] get(String hash) {
        if (!validHash(hash)) {
            return null;
        }
        Cached cached = memory.get(hash);
        if (cached != null) {
            return cached.bytes.clone();
        }
        byte[] verified = getVerifiedInternal(hash);
        return verified == null ? null : verified.clone();
    }

    /** Verifies the backing file on disk (reusing memory bytes only when file attributes match). */
    public synchronized byte[] getVerified(String hash) {
        byte[] verified = getVerifiedInternal(hash);
        return verified == null ? null : verified.clone();
    }

    public synchronized boolean hasVerified(String hash) {
        return getVerifiedInternal(hash) != null;
    }

    private byte[] getVerifiedInternal(String hash) {
        if (!validHash(hash)) {
            return null;
        }
        byte[] bytes = readVerified(directory, hash);
        if (bytes != null) return bytes;
        for (Path other : readOnlyDirectories) {
            bytes = readVerified(other, hash);
            if (bytes != null) return bytes;
        }
        memory.remove(hash);
        return null;
    }

    private byte[] readVerified(Path source, String hash) {
        try {
            Path file = source.resolve(hash + extension).normalize();
            if (!file.startsWith(source) || !Files.isRegularFile(file)) {
                return null;
            }
            BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
            if (!attrs.isRegularFile() || attrs.size() <= 0L || attrs.size() > maxBytes) {
                return null;
            }
            Cached cached = memory.get(hash);
            if (cached != null
                    && cached.file.equals(file)
                    && cached.attributes.size() == attrs.size()
                    && cached.attributes.lastModifiedTime().equals(attrs.lastModifiedTime())
                    && Objects.equals(cached.attributes.fileKey(), attrs.fileKey())) {
                return cached.bytes;
            }
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length == 0 || bytes.length > maxBytes
                    || !hash.equals(sha256(bytes))
                    || !validator.test(bytes)) {
                return null;
            }
            memory.put(hash, new Cached(file, bytes, attrs));
            return bytes;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Validates and durably persists {@code bytes} under their SHA-256 digest.
     * Repairs a missing, truncated, or corrupted file at the same hash in place.
     *
     * @return verified 64-char lowercase SHA-256 hex digest, or {@code null} if validation fails
     */
    public synchronized String put(String expectedHash, byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > maxBytes || !validator.test(bytes)) {
            return null;
        }
        String hash = sha256(bytes);
        if (expectedHash != null && !expectedHash.isEmpty() && !expectedHash.equals(hash)) {
            return null;
        }
        // A copy in another category must not suppress a write or repair in this one.
        if (readVerified(directory, hash) != null) {
            return hash;
        }
        Files.createDirectories(directory);
        Path target = directory.resolve(hash + extension).normalize();
        if (!target.startsWith(directory)) {
            throw new IOException("Refusing to write outside blob directory: " + hash);
        }
        Path temporary = Files.createTempFile(directory, ".incoming-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            memory.remove(hash);
            if (readVerified(directory, hash) == null) {
                throw new IOException("Cannot verify stored blob " + hash);
            }
            return hash;
        } finally {
            Files.deleteIfExists(temporary); // Only cleans up our incomplete write, never a stored blob.
        }
    }

    public synchronized void clearMemory() {
        memory.clear();
    }
}
