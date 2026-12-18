package dev.hexie.renderer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Strictly append-only persistent OpenGL 4.1+ shader program binary cache
 * ({@code .minecraft/hexie_cache/shaders/<sha256>.hxsh}).
 *
 * <ul>
 *   <li>Gated explicitly on {@code caps.OpenGL41 && GL11.glGetInteger(GL41.GL_NUM_PROGRAM_BINARY_FORMATS) > 0},
 *       cached per OpenGL context / driver fingerprint ({@code GL_VENDOR | GL_RENDERER | GL_VERSION}).</li>
 *   <li>Binary container {@code HXSB} validates magic, version, binary format, length, driver hash, and source hash
 *       before uploading to {@code glProgramBinary}.</li>
 *   <li>Strictly append-only on disk: writes via {@code CREATE_NEW} temp file + {@code ATOMIC_MOVE} without
 *       {@code REPLACE_EXISTING}, never overwrites and never deletes target cache files. Incompatible or corrupt
 *       entries fall back cleanly to compiling from GLSL source in memory.</li>
 * </ul>
 */
public final class ShaderBinaryCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-ShaderCache");
    private static final int MAGIC = 0x48585342; // "HXSB"
    private static final int FORMAT_VERSION = 2;
    private static final int HEADER_BYTES = 32; // magic(4) + version(4) + format(4) + len(4) + driverHash(8) + sourceHash(8)
    private static final int MAX_BINARY_BYTES = 32 * 1024 * 1024;
    private static final int[] EMPTY_FORMATS = new int[0];
    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    private static final ContextInfo UNSUPPORTED_CONTEXT =
            new ContextInfo(null, false, false, "?", 0L, EMPTY_FORMATS);

    private static volatile Path cacheDir;
    private static volatile ContextInfo cachedContext;
    private static final Set<String> WARMED_HASHES = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger TMP_SEQ = new AtomicInteger();

    private record ContextInfo(
            GLCapabilities caps,
            boolean binarySupported,
            boolean computeSupported,
            String driverKey,
            long driverHash,
            int[] supportedFormats) {
        boolean supportsFormat(int format) {
            if (supportedFormats == null) return true;
            for (int f : supportedFormats) {
                if (f == format) return true;
            }
            return false;
        }
    }

    private ShaderBinaryCache() {}

    public static void setCacheDir(Path dir) {
        if (dir != null) {
            cacheDir = dir;
        }
    }

    public static Path cacheDir() {
        return resolveCacheDir();
    }

    public static boolean isBinaryCacheSupported() {
        return resolveContextInfo().binarySupported;
    }

    public static int linkVertexFragment(String name, String vertexSrc, String fragmentSrc) {
        return linkStages(name,
                new int[]{GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER},
                new String[]{vertexSrc, fragmentSrc},
                false);
    }

    public static int linkCompute(String name, String computeSrc) {
        return linkStages(name,
                new int[]{GL43.GL_COMPUTE_SHADER},
                new String[]{computeSrc},
                false);
    }

    /**
     * Links a shader program from cached GPU binary when available and verified, or compiles from GLSL source
     * and persists the compiled binary into {@link #cacheDir()} on cache miss without overwriting existing files.
     */
    public static int linkStages(String name, int[] stageTypes, String[] stageSources, boolean throwOnError) {
        return linkStages(name, stageTypes, stageSources, throwOnError, true);
    }

    /** Link a program kept live by its owner. No binary readback, disk I/O or second link. */
    public static int linkResidentVertexFragment(String name, String vertexSrc, String fragmentSrc) {
        return linkStages(name,
                new int[]{GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER},
                new String[]{vertexSrc, fragmentSrc}, false, false);
    }

    private static int linkStages(String name, int[] stageTypes, String[] stageSources,
                                  boolean throwOnError, boolean cacheBinary) {
        if (stageTypes == null || stageSources == null || stageTypes.length == 0 || stageTypes.length != stageSources.length) {
            if (throwOnError) throw new IllegalArgumentException("Invalid shader stages for " + name);
            return 0;
        }
        for (int i = 0; i < stageSources.length; i++) {
            if (stageSources[i] == null) {
                if (throwOnError) throw new IllegalArgumentException("Null shader source at stage[" + i + "] for " + name);
                return 0;
            }
        }

        ContextInfo info = resolveContextInfo();
        if (info.caps == null) {
            if (throwOnError) throw new IllegalStateException("No active OpenGL context for " + name);
            return 0;
        }
        for (int type : stageTypes) {
            if (type == GL43.GL_COMPUTE_SHADER && !info.computeSupported) {
                if (throwOnError) throw new IllegalStateException(name + " requires OpenGL 4.3 compute shaders");
                return 0;
            }
        }

        boolean supportsBinary = cacheBinary && info.binarySupported;
        long sourceHash = 0L;
        String cacheHash = null;
        Path cacheFile = null;
        if (supportsBinary) {
            sourceHash = computeSourceHash(name, stageTypes, stageSources);
            cacheHash = computeCacheHash(info.driverKey, name, stageTypes, stageSources);
            cacheFile = resolveCacheDir().resolve(cacheHash + ".hxsh");
        }

        // 1. Fast path: load verified precompiled program binary from persistent shader cache
        boolean targetAlreadyExists = false;
        if (supportsBinary && cacheFile != null && Files.isRegularFile(cacheFile)) {
            targetAlreadyExists = true;
            int loaded = tryLoadBinaryProgram(cacheFile, info, info.driverHash, sourceHash);
            if (loaded != 0) {
                WARMED_HASHES.add(cacheHash);
                return loaded;
            }
            // Strictly append-only: never delete or overwrite an incompatible/corrupt target cache file.
            LOGGER.debug("Shader binary cache entry rejected for {}; compiling from GLSL source in memory", name);
        }

        // 2. Compile & link from GLSL source
        int[] compiledShaders = new int[stageTypes.length];
        int program = 0;
        try {
            for (int i = 0; i < stageTypes.length; i++) {
                int sh = GL20.glCreateShader(stageTypes[i]);
                GL20.glShaderSource(sh, stageSources[i]);
                GL20.glCompileShader(sh);
                if (GL20.glGetShaderi(sh, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                    String log = GL20.glGetShaderInfoLog(sh);
                    GL20.glDeleteShader(sh);
                    if (throwOnError) throw new IllegalStateException(name + " stage[" + i + "] " + log);
                    LOGGER.warn("Shader compile failed for {} stage[{}]: {}", name, i, log);
                    return 0;
                }
                compiledShaders[i] = sh;
            }

            program = GL20.glCreateProgram();
            for (int sh : compiledShaders) {
                GL20.glAttachShader(program, sh);
            }
            if (supportsBinary && !targetAlreadyExists) {
                GL41.glProgramParameteri(program, GL41.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL11.GL_TRUE);
            }
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                String log = GL20.glGetProgramInfoLog(program);
                GL20.glDeleteProgram(program);
                program = 0;
                if (throwOnError) throw new IllegalStateException(name + " link error: " + log);
                LOGGER.warn("Shader link failed for {}: {}", name, log);
                return 0;
            }

            // 3. Persist compiled program binary into cache dir (strictly append-only, never overwriting)
            if (supportsBinary && cacheFile != null && !targetAlreadyExists) {
                saveBinaryProgram(program, cacheFile, info.driverHash, sourceHash);
                WARMED_HASHES.add(cacheHash);
            }
            return program;
        } finally {
            for (int sh : compiledShaders) {
                if (sh != 0) {
                    if (program != 0) GL20.glDetachShader(program, sh);
                    GL20.glDeleteShader(sh);
                }
            }
        }
    }

    /**
     * Pre-compiles and persists a vertex+fragment shader binary if not already present on disk,
     * deleting the transient GL program immediately so zero GPU handles linger.
     */
    public static boolean prewarmVertexFragment(String name, String vertexSrc, String fragmentSrc) {
        return prewarmStages(name,
                new int[]{GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER},
                new String[]{vertexSrc, fragmentSrc});
    }

    /**
     * Pre-compiles and persists a compute shader binary if not already present on disk,
     * deleting the transient GL program immediately so zero GPU handles linger.
     */
    public static boolean prewarmCompute(String name, String computeSrc) {
        return prewarmStages(name,
                new int[]{GL43.GL_COMPUTE_SHADER},
                new String[]{computeSrc});
    }

    /**
     * Pre-compiles and caches a shader binary on disk during startup without keeping transient
     * GL handles alive for lazy pipelines.
     */
    public static boolean prewarmStages(String name, int[] stageTypes, String[] stageSources) {
        if (stageTypes == null || stageSources == null || stageTypes.length == 0 || stageTypes.length != stageSources.length) {
            return false;
        }
        for (String src : stageSources) {
            if (src == null) return false;
        }
        ContextInfo info = resolveContextInfo();
        if (!info.binarySupported) return false;
        for (int type : stageTypes) {
            if (type == GL43.GL_COMPUTE_SHADER && !info.computeSupported) return false;
        }
        String hash = computeCacheHash(info.driverKey, name, stageTypes, stageSources);
        if (WARMED_HASHES.contains(hash)) return true;
        Path cacheFile = resolveCacheDir().resolve(hash + ".hxsh");
        if (Files.isRegularFile(cacheFile)) {
            WARMED_HASHES.add(hash);
            return true;
        }
        int p = linkStages(name, stageTypes, stageSources, false);
        if (p != 0) {
            GL20.glDeleteProgram(p);
            return true;
        }
        return false;
    }

    private static Path resolveCacheDir() {
        Path d = cacheDir;
        if (d != null) return d;
        try {
            d = Path.of("").toAbsolutePath().resolve("hexie_cache").resolve("shaders");
        } catch (Exception e) {
            d = Path.of(System.getProperty("java.io.tmpdir"), "hexie_cache", "shaders");
        }
        cacheDir = d;
        return d;
    }

    private static ContextInfo resolveContextInfo() {
        try {
            GLCapabilities caps = GL.getCapabilities();
            if (caps == null) return UNSUPPORTED_CONTEXT;
            ContextInfo cached = cachedContext;
            if (cached != null && cached.caps == caps) {
                return cached;
            }
            String vendor = GL11.glGetString(GL11.GL_VENDOR);
            String renderer = GL11.glGetString(GL11.GL_RENDERER);
            String version = GL11.glGetString(GL11.GL_VERSION);
            String driverKey = (vendor != null ? vendor : "?") + "|"
                    + (renderer != null ? renderer : "?") + "|"
                    + (version != null ? version : "?");
            long driverHash = computeDriverHash(driverKey);
            boolean binarySupported = caps.OpenGL41 && GL11.glGetInteger(GL41.GL_NUM_PROGRAM_BINARY_FORMATS) > 0;
            int[] supportedFormats = EMPTY_FORMATS;
            if (binarySupported) {
                int numFormats = GL11.glGetInteger(GL41.GL_NUM_PROGRAM_BINARY_FORMATS);
                if (numFormats > 0 && numFormats <= 256) {
                    supportedFormats = new int[numFormats];
                    try (MemoryStack stack = MemoryStack.stackPush()) {
                        IntBuffer buf = stack.mallocInt(numFormats);
                        GL11.glGetIntegerv(GL41.GL_PROGRAM_BINARY_FORMATS, buf);
                        buf.get(supportedFormats);
                    }
                } else if (numFormats > 256) {
                    supportedFormats = null;
                } else {
                    binarySupported = false;
                }
            }
            ContextInfo info = new ContextInfo(
                    caps, binarySupported, caps.OpenGL43, driverKey, driverHash, supportedFormats);
            cachedContext = info;
            return info;
        } catch (Throwable t) {
            return UNSUPPORTED_CONTEXT;
        }
    }

    private static long computeDriverHash(String driverKey) {
        MessageDigest md = sha256();
        md.update(driverKey.getBytes(StandardCharsets.UTF_8));
        return first8BytesLE(md.digest());
    }

    private static long computeSourceHash(String name, int[] stageTypes, String[] stageSources) {
        MessageDigest md = sha256();
        md.update(((name != null ? name : "unnamed") + "\n").getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < stageTypes.length; i++) {
            md.update(Integer.toString(stageTypes[i]).getBytes(StandardCharsets.UTF_8));
            md.update((byte) ':');
            md.update(stageSources[i].getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
        }
        return first8BytesLE(md.digest());
    }

    private static String computeCacheHash(String driverKey, String name, int[] stageTypes, String[] stageSources) {
        MessageDigest md = sha256();
        md.update(("HXSB-v" + FORMAT_VERSION + "\n").getBytes(StandardCharsets.UTF_8));
        md.update((driverKey + "\n").getBytes(StandardCharsets.UTF_8));
        md.update(((name != null ? name : "unnamed") + "\n").getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < stageTypes.length; i++) {
            md.update(Integer.toString(stageTypes[i]).getBytes(StandardCharsets.UTF_8));
            md.update((byte) ':');
            md.update(stageSources[i].getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
        }
        byte[] digest = md.digest();
        char[] hex = new char[digest.length * 2];
        for (int i = 0; i < digest.length; i++) {
            int v = digest[i] & 0xFF;
            hex[i * 2] = HEX_DIGITS[v >>> 4];
            hex[i * 2 + 1] = HEX_DIGITS[v & 0x0F];
        }
        return new String(hex);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static long first8BytesLE(byte[] b) {
        return ((long) b[0] & 0xFFL)
                | (((long) b[1] & 0xFFL) << 8)
                | (((long) b[2] & 0xFFL) << 16)
                | (((long) b[3] & 0xFFL) << 24)
                | (((long) b[4] & 0xFFL) << 32)
                | (((long) b[5] & 0xFFL) << 40)
                | (((long) b[6] & 0xFFL) << 48)
                | (((long) b[7] & 0xFFL) << 56);
    }

    private static int tryLoadBinaryProgram(Path file, ContextInfo info, long expectedDriverHash, long expectedSourceHash) {
        ByteBuffer nativeBuf = null;
        int p = 0;
        try {
            long fileSize = Files.size(file);
            if (fileSize < HEADER_BYTES || fileSize > (long) HEADER_BYTES + MAX_BINARY_BYTES) return 0;
            byte[] raw = Files.readAllBytes(file);
            if (raw.length < HEADER_BYTES) return 0;
            ByteBuffer header = ByteBuffer.wrap(raw, 0, HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
            int magic = header.getInt();
            int version = header.getInt();
            int binaryFormat = header.getInt();
            int binaryLen = header.getInt();
            long driverHash = header.getLong();
            long sourceHash = header.getLong();
            if (magic != MAGIC || version != FORMAT_VERSION) return 0;
            if (!info.supportsFormat(binaryFormat)) return 0;
            if (binaryLen <= 0 || binaryLen > MAX_BINARY_BYTES || raw.length != HEADER_BYTES + binaryLen) return 0;
            if (driverHash != expectedDriverHash || sourceHash != expectedSourceHash) return 0;

            nativeBuf = MemoryUtil.memAlloc(binaryLen);
            nativeBuf.put(raw, HEADER_BYTES, binaryLen).flip();

            // Drain any pre-existing GL error so we inspect only our glProgramBinary call
            while (GL11.glGetError() != GL11.GL_NO_ERROR) { /* drain */ }

            p = GL20.glCreateProgram();
            GL41.glProgramBinary(p, binaryFormat, nativeBuf);
            int err = GL11.glGetError();
            if (err != GL11.GL_NO_ERROR || GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                GL20.glDeleteProgram(p);
                return 0;
            }
            return p;
        } catch (Throwable ignored) {
            if (p != 0) GL20.glDeleteProgram(p);
            return 0;
        } finally {
            if (nativeBuf != null) MemoryUtil.memFree(nativeBuf);
        }
    }

    private static void saveBinaryProgram(int program, Path target, long driverHash, long sourceHash) {
        if (Files.exists(target)) return;
        ByteBuffer binaryBuf = null;
        try {
            int len = GL20.glGetProgrami(program, GL41.GL_PROGRAM_BINARY_LENGTH);
            if (len <= 0 || len > MAX_BINARY_BYTES) return;
            binaryBuf = MemoryUtil.memAlloc(len);
            int writtenLen;
            int binaryFormat;
            while (GL11.glGetError() != GL11.GL_NO_ERROR) { /* drain */ }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer lenOut = stack.mallocInt(1);
                IntBuffer fmtOut = stack.mallocInt(1);
                GL41.glGetProgramBinary(program, lenOut, fmtOut, binaryBuf);
                writtenLen = lenOut.get(0);
                binaryFormat = fmtOut.get(0);
            }
            if (GL11.glGetError() != GL11.GL_NO_ERROR || writtenLen <= 0 || writtenLen > len) return;

            ByteBuffer out = ByteBuffer.allocate(HEADER_BYTES + writtenLen).order(ByteOrder.LITTLE_ENDIAN);
            out.putInt(MAGIC);
            out.putInt(FORMAT_VERSION);
            out.putInt(binaryFormat);
            out.putInt(writtenLen);
            out.putLong(driverHash);
            out.putLong(sourceHash);
            binaryBuf.position(0).limit(writtenLen);
            out.put(binaryBuf);
            out.flip();

            Path parent = target.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = target.resolveSibling(target.getFileName().toString()
                    + "." + Long.toUnsignedString(Thread.currentThread().threadId(), 36)
                    + "." + Long.toUnsignedString(System.nanoTime(), 36)
                    + "." + Integer.toUnsignedString(TMP_SEQ.getAndIncrement(), 36)
                    + ".tmp");
            boolean moved = false;
            try {
                try (FileChannel ch = FileChannel.open(tmp,
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    while (out.hasRemaining()) {
                        ch.write(out);
                    }
                }
                if (!Files.exists(target)) {
                    try {
                        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                        moved = true;
                    } catch (FileAlreadyExistsException ignored) {
                        // Strictly append-only: another writer already populated this cache entry.
                    } catch (AtomicMoveNotSupportedException ignored) {
                        try {
                            Files.move(tmp, target);
                            moved = true;
                        } catch (FileAlreadyExistsException ignored2) {
                            // Strictly append-only: keep existing file.
                        }
                    }
                }
            } finally {
                if (!moved) {
                    // Clean up ONLY our aborted transient temp file; never touches target cache files.
                    try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
                }
            }
        } catch (Throwable ignored) {
            // Disk shader cache is best-effort; never fail rendering on read-only filesystems.
        } finally {
            if (binaryBuf != null) MemoryUtil.memFree(binaryBuf);
        }
    }
}
