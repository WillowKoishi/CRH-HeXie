package willow.train.hexie.core.util.general;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Predicate;

/** Add-only storage. Saves and existence checks verify the file in this store's directory. */
public final class ContentAddressedBlobStore {
    private record Cached(byte[] bytes, BasicFileAttributes attributes) {}
    private final Path directory;
    private final int maxBytes;
    private final Predicate<byte[]> validator;
    private final Map<String, Cached> memory = new HashMap<>();

    public ContentAddressedBlobStore(Path directory, int maxBytes, Predicate<byte[]> validator) {
        this.directory = directory.toAbsolutePath().normalize();
        this.maxBytes = maxBytes;
        this.validator = validator;
    }

    public static boolean validHash(String hash) {
        return hash != null && hash.matches("[0-9a-f]{64}");
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public synchronized byte[] get(String hash) {
        Cached cached = memory.get(hash);
        return cached != null ? cached.bytes : getVerified(hash);
    }

    public synchronized byte[] getVerified(String hash) {
        if (!validHash(hash)) return null;
        try {
            Path file = directory.resolve(hash + ".png");
            BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
            if (!attrs.isRegularFile() || attrs.size() <= 0 || attrs.size() > maxBytes) return null;
            Cached cached = memory.get(hash);
            if (cached != null && cached.attributes.size() == attrs.size()
                    && cached.attributes.lastModifiedTime().equals(attrs.lastModifiedTime())
                    && java.util.Objects.equals(cached.attributes.fileKey(), attrs.fileKey())) return cached.bytes;
            byte[] bytes = Files.readAllBytes(file);
            if (!hash.equals(sha256(bytes)) || !validator.test(bytes)) return null;
            memory.put(hash, new Cached(bytes, attrs));
            return bytes;
        } catch (IOException | RuntimeException e) {
            memory.remove(hash);
            return null;
        }
    }

    /** Returns only after a verified file exists; repairs a truncated/corrupt file at the same hash. */
    public synchronized String put(String expectedHash, byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > maxBytes || !validator.test(bytes)) return null;
        String hash = sha256(bytes);
        if (expectedHash != null && !expectedHash.equals(hash)) return null;
        if (getVerified(hash) != null) return hash;
        Files.createDirectories(directory);
        Path target = directory.resolve(hash + ".png");
        Path temporary = Files.createTempFile(directory, ".incoming-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            memory.remove(hash);
            if (getVerified(hash) == null) throw new IOException("Cannot verify stored image " + hash);
            return hash;
        } finally {
            Files.deleteIfExists(temporary); // Only our incomplete write, never a cached image.
        }
    }

    public synchronized void clearMemory() { memory.clear(); }
}
