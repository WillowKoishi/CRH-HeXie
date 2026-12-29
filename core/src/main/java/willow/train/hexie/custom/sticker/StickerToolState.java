package willow.train.hexie.custom.sticker;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;

/**
 * Pure-Java client-side state for the Free Sticker (随心贴) tools ({@code window_sticker} and
 * {@code custom_sticker}) and active Free-Camera window edit session.
 *
 * <p>Migrated verbatim from the legacy implementation of {@code StickerToolState} (replacing platform
 * {@code StickerToolClientState}) with zero Minecraft, NeoForge, JOML, or LWJGL dependencies:
 * <ul>
 *   <li>Image import caps: {@link #MAX_DIMENSION} ({@code 1024}), {@link #MAX_BYTES} ({@code 768 KiB}),
 *       iterative downscale sequence {@code {1024, 768, 512, 384, 256, 192}} normalized to ARGB PNG;</li>
 *   <li>Client-only deferred image preview (zero server upload until right-click confirmation);</li>
 *   <li>Decal scroll adjustments: {@code 1.1x} aspect-locked scale and {@code ±5°} Ctrl+scroll rotation;</li>
 *   <li>Free-camera edit session pose, cursor unlock state, and 4-direction gizmo hover/drag axes.</li>
 * </ul>
 */
public final class StickerToolState {
    /** Maximum source dimension for imported decal images ({@code 1024}). */
    public static final int MAX_DIMENSION = 1024;

    /** Maximum encoded PNG byte budget kept safely below the 1 MiB C2S custom-payload limit ({@code 768 KiB}). */
    public static final int MAX_BYTES = 768 * 1024;

    /** Maximum pre-decode source image edge allowed before rejecting dimension bombs ({@code 16384}). */
    public static final int MAX_SOURCE_DIMENSION = 16_384;

    /** Maximum pre-decode source pixel count allowed before rejecting decompression bombs ({@code 64 MiPx}). */
    public static final long MAX_SOURCE_PIXELS = 64L * 1024L * 1024L;

    private static final int[] DOWNSCALE_CAPS_ARRAY = {MAX_DIMENSION, 768, 512, 384, 256, 192};

    /** Iterative downscale dimension caps verbatim to {@code StickerToolState.loadLocalImage}. */
    public static final List<Integer> DOWNSCALE_CAPS = List.of(MAX_DIMENSION, 768, 512, 384, 256, 192);

    /** Multiplicative decal scale factor per mouse scroll notch ({@code 1.1x} up, {@code 1/1.1x} down). */
    public static final float SCALE_SCROLL_FACTOR = 1.1f;

    /** Decal rotation increment in degrees per Ctrl+scroll notch ({@code ±5°}). */
    public static final float ROTATE_SCROLL_STEP_DEGREES = 5.0f;

    /** Initial decal height in blocks upon loading a local image ({@code 1.0}). */
    public static final float DEFAULT_DECAL_BASE_HEIGHT = 1.0f;

    /** Initial Free-Camera offset distance outward from the target window plane ({@code 2.5} blocks). */
    public static final double FREE_CAM_INITIAL_DISTANCE = 2.5;

    /** Minimum allowed Free-Camera pitch angle in degrees ({@code -89°}). */
    public static final float FREE_CAM_MIN_PITCH = -89.0f;

    /** Maximum allowed Free-Camera pitch angle in degrees ({@code +89°}). */
    public static final float FREE_CAM_MAX_PITCH = 89.0f;

    // Localization keys shared by the editor and tooltips.
    public static final String KEY_CHOOSE_PATH = "gui.hexie.sticker.choose_path";
    public static final String KEY_FILE_NOT_FOUND = "gui.hexie.sticker.file_not_found";
    public static final String KEY_INVALID_IMAGE_FORMAT = "gui.hexie.sticker.invalid_image_format";
    public static final String KEY_INVALID_IMAGE_SIZE = "gui.hexie.sticker.invalid_image_size";
    public static final String KEY_IMAGE_TOO_LARGE = "gui.hexie.sticker.image_too_large";
    public static final String KEY_READ_FAILED = "gui.hexie.sticker.read_failed";
    public static final String KEY_PREVIEW_LOADED = "gui.hexie.sticker.preview_loaded";

    /**
     * Interactive 4-direction arrow gizmo axis with exact legacy ordinals
     * ({@code 0=NONE, 1=UP, 2=DOWN, 3=LEFT, 4=RIGHT}).
     */
    public enum GizmoAxis {
        NONE,
        UP,
        DOWN,
        LEFT,
        RIGHT;

        public boolean isHorizontal() {
            return this == LEFT || this == RIGHT;
        }

        public boolean isVertical() {
            return this == UP || this == DOWN;
        }

        public static GizmoAxis fromOrdinal(int ordinal) {
            GizmoAxis[] all = values();
            return (ordinal >= 0 && ordinal < all.length) ? all[ordinal] : NONE;
        }
    }

    /** Pure-Java outcome of local decal image loading and ARGB PNG fitting. */
    public record ImageLoadResult(
            boolean success,
            String messageKey,
            String messageArg,
            String hash,
            byte[] pngBytes,
            int width,
            int height,
            String displayName
    ) {
        public ImageLoadResult {
            messageKey = messageKey == null ? "" : messageKey;
            messageArg = messageArg == null ? "" : messageArg;
            hash = hash == null ? "" : hash;
            pngBytes = pngBytes == null ? null : pngBytes.clone();
            displayName = displayName == null ? "" : displayName;
        }

        @Override
        public byte[] pngBytes() {
            return pngBytes == null ? null : pngBytes.clone();
        }

        public boolean failed() {
            return !success;
        }

        public static ImageLoadResult ok(String hash, byte[] pngBytes, int width, int height, String displayName) {
            return new ImageLoadResult(true, KEY_PREVIEW_LOADED, "", hash, pngBytes, width, height, displayName);
        }

        public static ImageLoadResult error(String messageKey) {
            return new ImageLoadResult(false, messageKey, "", "", null, 0, 0, "");
        }

        public static ImageLoadResult error(String messageKey, String messageArg) {
            return new ImageLoadResult(false, messageKey, messageArg, "", null, 0, 0, "");
        }
    }

    /** Atomic snapshot of the locally loaded decal image and current decal placement parameters. */
    public record LocalDecalSnapshot(
            DecalParams decalParams,
            byte[] pngBytes,
            String hash,
            boolean alreadyUploadedInSession
    ) {
        public LocalDecalSnapshot {
            Objects.requireNonNull(decalParams, "decalParams");
            Objects.requireNonNull(pngBytes, "pngBytes");
            pngBytes = pngBytes.clone();
            hash = hash == null ? "" : hash;
        }

        @Override
        public byte[] pngBytes() {
            return pngBytes.clone();
        }
    }

    private static final StickerToolState SHARED = new StickerToolState();

    /** Returns the default shared client-session instance. */
    public static StickerToolState shared() {
        return SHARED;
    }

    /** Returns a defensive copy of the iterative downscale dimension caps {@code {1024, 768, 512, 384, 256, 192}}. */
    public static int[] downscaleCaps() {
        return DOWNSCALE_CAPS_ARRAY.clone();
    }

    private WindowParams windowParams = WindowParams.DEFAULT;
    private DecalParams decalParams = DecalParams.DEFAULT;
    private DecalProjection.Range projectionRange = DecalProjection.Range.DEFAULT;

    // Locally loaded image (kept strictly client-only until user confirms placement with right-click)
    private byte[] localImageBytes;
    private String localImageHash = "";
    private String localImageName = "";
    private int localImageWidth;
    private int localImageHeight;
    private float localImageAspect = 1.0f;
    private String lastLoadedPath = "";
    private final Set<String> sessionUploadedHashes = new LinkedHashSet<>();

    // Free-camera window editing session
    private boolean freeCamActive;
    private StickerEntry editingEntry;
    private Vec camPos = Vec.ZERO;
    private float camYaw;
    private float camPitch;
    private boolean cursorUnlocked = true;
    private GizmoAxis hoveredAxis = GizmoAxis.NONE;
    private GizmoAxis draggingAxis = GizmoAxis.NONE;

    private Consumer<StickerEntry> liveOverrideListener;

    public StickerToolState() {}

    public synchronized WindowParams windowParams() {
        return windowParams;
    }

    public synchronized void setWindowParams(WindowParams next) {
        if (next != null) {
            windowParams = next;
        }
    }

    public synchronized DecalParams decalParams() {
        return decalParams;
    }

    public synchronized void setDecalParams(DecalParams next) {
        if (next != null) {
            decalParams = next;
        }
    }

    public synchronized DecalProjection.Range projectionRange() {
        return projectionRange;
    }

    public synchronized void setProjectionRange(DecalProjection.Range range) {
        projectionRange = Objects.requireNonNull(range);
    }

    public synchronized byte[] localImageBytes() {
        return localImageBytes == null ? null : localImageBytes.clone();
    }

    public synchronized String localImageHash() {
        return localImageHash;
    }

    public synchronized String localImageName() {
        return localImageName;
    }

    public synchronized int localImageWidth() {
        return localImageWidth;
    }

    public synchronized int localImageHeight() {
        return localImageHeight;
    }

    public synchronized float localImageAspect() {
        return localImageAspect;
    }

    public synchronized String lastLoadedPath() {
        return lastLoadedPath;
    }

    public synchronized boolean hasLocalImage() {
        return localImageBytes != null && localImageBytes.length > 0 && !localImageHash.isEmpty();
    }

    /** Preview only needs the immutable geometry and hash, even for a large PNG. */
    public synchronized DecalParams localDecalParams() {
        if (!hasLocalImage()) return null;
        if (localImageHash.equals(decalParams.imageHash())) return decalParams;
        return new DecalParams(localImageHash, decalParams.width(), decalParams.height(),
                decalParams.rotationDegrees(), decalParams.offsetU(), decalParams.offsetV());
    }

    /** Take the image and the matching parameters under one lock when placement is confirmed. */
    public synchronized Optional<LocalDecalSnapshot> snapshotLocalDecal() {
        DecalParams params = localDecalParams();
        if (params == null) return Optional.empty();
        return Optional.of(new LocalDecalSnapshot(params, localImageBytes, localImageHash,
                sessionUploadedHashes.contains(localImageHash)));
    }

    /**
     * Validates a raw path string (trimming whitespace and stripping surrounding quotes), verifies that it
     * points to an existing regular file, and loads the local decal image strictly client-side.
     */
    public ImageLoadResult loadLocalImagePath(String rawPath) {
        return loadLocalImagePath(rawPath, null);
    }

    public ImageLoadResult loadLocalImagePath(String rawPath, BiConsumer<String, byte[]> localCacheSink) {
        if (rawPath == null || rawPath.isBlank()) {
            return ImageLoadResult.error(KEY_CHOOSE_PATH);
        }
        String cleaned = rawPath.trim().replace("\"", "");
        if (cleaned.isEmpty()) {
            return ImageLoadResult.error(KEY_CHOOSE_PATH);
        }
        Path path;
        try {
            path = Path.of(cleaned);
        } catch (InvalidPathException e) {
            return ImageLoadResult.error(KEY_READ_FAILED, e.getMessage());
        }
        if (!Files.isRegularFile(path)) {
            Path fileName = path.getFileName();
            return ImageLoadResult.error(KEY_FILE_NOT_FOUND, fileName != null ? fileName.toString() : cleaned);
        }
        ImageLoadResult result = loadLocalImage(path, localCacheSink);
        if (result.success()) {
            synchronized (this) {
                lastLoadedPath = cleaned;
            }
        }
        return result;
    }

    /** Loads a local image file strictly client-side (no server upload until right-click confirm). */
    public ImageLoadResult loadLocalImage(Path file) {
        return loadLocalImage(file, null);
    }

    public ImageLoadResult loadLocalImage(Path file, BiConsumer<String, byte[]> localCacheSink) {
        if (file == null) {
            return ImageLoadResult.error(KEY_CHOOSE_PATH);
        }
        if (!Files.isRegularFile(file)) {
            Path fileName = file.getFileName();
            return ImageLoadResult.error(KEY_FILE_NOT_FOUND, fileName != null ? fileName.toString() : file.toString());
        }
        String baseName = file.getFileName() != null ? file.getFileName().toString() : file.toString();
        ImageLoadResult result = loadFromImageSource(file.toFile(), baseName, localCacheSink);
        if (result.success()) {
            synchronized (this) {
                lastLoadedPath = file.toString();
            }
        }
        return result;
    }

    /** Decodes raw image bytes (PNG/JPG/BMP) strictly client-side with pre-decode dimension bomb protection. */
    public ImageLoadResult loadLocalImageBytes(byte[] rawBytes, String fileName) {
        return loadLocalImageBytes(rawBytes, fileName, null);
    }

    public ImageLoadResult loadLocalImageBytes(byte[] rawBytes, String fileName, BiConsumer<String, byte[]> localCacheSink) {
        if (rawBytes == null || rawBytes.length == 0) {
            return ImageLoadResult.error(KEY_INVALID_IMAGE_FORMAT);
        }
        return loadFromImageSource(new ByteArrayInputStream(rawBytes), fileName, localCacheSink);
    }

    /**
     * Reads image header dimensions via {@link ImageReader} BEFORE decoding pixels to block image dimension
     * bombs ({@code > 16384} per axis or {@code > 64 MiPx}) from exhausting heap memory.
     */
    private ImageLoadResult loadFromImageSource(Object source, String fileName, BiConsumer<String, byte[]> localCacheSink) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(source)) {
            if (iis == null) {
                return ImageLoadResult.error(KEY_INVALID_IMAGE_FORMAT);
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                return ImageLoadResult.error(KEY_INVALID_IMAGE_FORMAT);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (w <= 0 || h <= 0) {
                    return ImageLoadResult.error(KEY_INVALID_IMAGE_SIZE);
                }
                if (w > MAX_SOURCE_DIMENSION || h > MAX_SOURCE_DIMENSION
                        || (long) w * (long) h > MAX_SOURCE_PIXELS) {
                    return ImageLoadResult.error(KEY_IMAGE_TOO_LARGE);
                }
                BufferedImage src = reader.read(0);
                return loadLocalImage(src, fileName, localCacheSink);
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            return ImageLoadResult.error(KEY_READ_FAILED, e.getMessage());
        }
    }

    /** Normalizes an in-memory {@link BufferedImage} to ARGB PNG under {@link #MAX_BYTES} and binds it client-side. */
    public ImageLoadResult loadLocalImage(BufferedImage src, String fileName, BiConsumer<String, byte[]> localCacheSink) {
        ImageLoadResult result = encodeAndFit(src, fileName, DOWNSCALE_CAPS_ARRAY, MAX_BYTES);
        if (result.failed()) {
            return result;
        }
        selectLoadedImage(result);
        if (localCacheSink != null) {
            localCacheSink.accept(result.hash(), result.pngBytes());
        }
        return result;
    }

    /** Select an imported image or a verified cache hit without re-encoding the content-addressed PNG. */
    public synchronized void selectLoadedImage(ImageLoadResult result) {
        if (!result.success() || result.width() <= 0 || result.height() <= 0
                || !AssetHash.isValidHex(result.hash()) || result.pngBytes == null || result.pngBytes.length == 0) {
            throw new IllegalArgumentException("Unloaded decal");
        }
        localImageBytes = result.pngBytes();
        localImageHash = result.hash();
        localImageName = result.displayName();
        localImageWidth = result.width();
        localImageHeight = result.height();
        localImageAspect = (float) result.width() / (float) result.height();
        lastLoadedPath = "";
        float baseH = DEFAULT_DECAL_BASE_HEIGHT;
        float baseW = Math.max(DecalParams.MIN_SIZE, Math.min(DecalParams.MAX_SIZE, baseH * localImageAspect));
        decalParams = new DecalParams(result.hash(), baseW, baseH, decalParams.rotationDegrees(), 0f, 0f);
    }

    /**
     * Pure-Java ARGB PNG normalization and iterative downscale routine verbatim to
     * the legacy implementation of {@code StickerToolState.loadLocalImage}.
     */
    public static ImageLoadResult encodeAndFit(BufferedImage src, String fileName, int[] caps, int maxBytes) {
        if (src == null) {
            return ImageLoadResult.error(KEY_INVALID_IMAGE_FORMAT);
        }
        int srcW = src.getWidth();
        int srcH = src.getHeight();
        if (srcW <= 0 || srcH <= 0) {
            return ImageLoadResult.error(KEY_INVALID_IMAGE_SIZE);
        }
        if (srcW > MAX_SOURCE_DIMENSION || srcH > MAX_SOURCE_DIMENSION
                || (long) srcW * (long) srcH > MAX_SOURCE_PIXELS) {
            return ImageLoadResult.error(KEY_IMAGE_TOO_LARGE);
        }
        int[] effectiveCaps = (caps == null || caps.length == 0) ? DOWNSCALE_CAPS_ARRAY : caps;
        int limitBytes = Math.max(1, maxBytes);
        try {
            byte[] bytes = null;
            int w = srcW;
            int h = srcH;
            for (int cap : effectiveCaps) {
                if (cap <= 0) continue;
                double s = (srcW > cap || srcH > cap)
                        ? Math.min((double) cap / srcW, (double) cap / srcH)
                        : 1.0;
                int nw = Math.max(1, (int) Math.round(srcW * s));
                int nh = Math.max(1, (int) Math.round(srcH * s));
                BufferedImage argb = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = argb.createGraphics();
                try {
                    g.drawImage(nw == srcW && nh == srcH ? src : src.getScaledInstance(nw, nh, Image.SCALE_SMOOTH), 0, 0, null);
                } finally {
                    g.dispose();
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(argb, "png", baos);
                byte[] encoded = baos.toByteArray();
                if (encoded.length <= limitBytes) {
                    bytes = encoded;
                    w = nw;
                    h = nh;
                    break;
                }
            }
            if (bytes == null) {
                return ImageLoadResult.error(KEY_IMAGE_TOO_LARGE);
            }
            String hash = AssetHash.ofBytes(bytes).hex();
            String label = (fileName == null || fileName.isBlank()) ? "image.png" : fileName;
            String displayName = label + " (" + w + "x" + h + ")";
            return ImageLoadResult.ok(hash, bytes, w, h, displayName);
        } catch (Exception e) {
            return ImageLoadResult.error(KEY_READ_FAILED, e.getMessage());
        }
    }

    /** Clears locally loaded decal preview bytes and hash (e.g. for tests or explicit user reset). */
    public synchronized void clearLocalImage() {
        localImageBytes = null;
        localImageHash = "";
        localImageName = "";
        localImageWidth = 0;
        localImageHeight = 0;
        localImageAspect = 1.0f;
        lastLoadedPath = "";
    }

    public synchronized void markHashUploaded(String hash) {
        if (hash != null && !hash.isBlank()) {
            sessionUploadedHashes.add(hash);
        }
    }

    public synchronized boolean isHashUploaded(String hash) {
        return hash != null && sessionUploadedHashes.contains(hash);
    }

    /** Clears per-server upload tracking on disconnect without discarding locally chosen decal preview. */
    public synchronized void clearSessionUploads() {
        sessionUploadedHashes.clear();
    }

    /**
     * Aspect-locked decal scaling per scroll notch ({@code 1.1x} on positive scroll, {@code 1/1.1x} on negative),
     * verbatim to {@code StickerToolState.scaleDecal}.
     */
    public synchronized DecalParams scaleDecal(double scrollDelta) {
        if (!Double.isFinite(scrollDelta) || scrollDelta == 0.0) {
            return decalParams;
        }
        float factor = scrollDelta > 0.0 ? SCALE_SCROLL_FACTOR : (1.0f / SCALE_SCROLL_FACTOR);
        float newH = Math.max(DecalParams.MIN_SIZE, Math.min(DecalParams.MAX_SIZE, decalParams.height() * factor));
        float newW = Math.max(DecalParams.MIN_SIZE, Math.min(DecalParams.MAX_SIZE, newH * localImageAspect));
        decalParams = new DecalParams(decalParams.imageHash(), newW, newH,
                decalParams.rotationDegrees(), decalParams.offsetU(), decalParams.offsetV());
        return decalParams;
    }

    /**
     * Decal rotation adjustment per Ctrl+scroll notch ({@code +5°} on positive scroll, {@code -5°} on negative),
     * verbatim to {@code StickerToolState.rotateDecal}.
     */
    public synchronized DecalParams rotateDecal(double scrollDelta) {
        if (!Double.isFinite(scrollDelta) || scrollDelta == 0.0) {
            return decalParams;
        }
        float step = scrollDelta > 0.0 ? ROTATE_SCROLL_STEP_DEGREES : -ROTATE_SCROLL_STEP_DEGREES;
        decalParams = decalParams.withRotation(decalParams.rotationDegrees() + step);
        return decalParams;
    }

    /** Applies either scale (plain scroll) or ±5° rotation (Ctrl+scroll); returns {@code true} if handled. */
    public synchronized boolean handleDecalScroll(double scrollDelta, boolean ctrlDown) {
        if (!Double.isFinite(scrollDelta) || scrollDelta == 0.0) {
            return false;
        }
        if (ctrlDown) {
            rotateDecal(scrollDelta);
        } else {
            scaleDecal(scrollDelta);
        }
        return true;
    }

    // ==================== Free-Camera Edit Session ====================

    public synchronized void setLiveOverrideListener(Consumer<StickerEntry> listener) {
        this.liveOverrideListener = listener;
    }

    public synchronized boolean isFreeCamActive() {
        return freeCamActive && editingEntry != null;
    }

    public synchronized StickerEntry editingEntry() {
        return editingEntry;
    }

    public synchronized Vec camPos() {
        return camPos;
    }

    public synchronized float camYaw() {
        return camYaw;
    }

    public synchronized float camPitch() {
        return camPitch;
    }

    public synchronized boolean isCursorUnlocked() {
        return cursorUnlocked;
    }

    public synchronized GizmoAxis hoveredAxis() {
        return hoveredAxis;
    }

    public synchronized GizmoAxis draggingAxis() {
        return draggingAxis;
    }

    /** Returns the currently dragged axis if dragging, otherwise the hovered axis. */
    public synchronized GizmoAxis activeGizmoAxis() {
        return draggingAxis != GizmoAxis.NONE ? draggingAxis : hoveredAxis;
    }

    /**
     * Begins a Free-Camera edit session positioned {@value #FREE_CAM_INITIAL_DISTANCE} blocks outward
     * from the target window center, facing inward toward the window plane verbatim to {@code StickerToolState.startFreeCam}.
     */
    public void startFreeCam(StickerEntry entry) {
        Objects.requireNonNull(entry, "entry");
        if (entry.mode() != StickerMode.WINDOW) {
            throw new IllegalArgumentException("Free-camera editor supports WINDOW stickers only: " + entry.mode());
        }
        Consumer<StickerEntry> listener;
        synchronized (this) {
            editingEntry = entry;
            freeCamActive = true;
            cursorUnlocked = true;
            hoveredAxis = GizmoAxis.NONE;
            draggingAxis = GizmoAxis.NONE;
            Cell pos = entry.anchorCell();
            Face face = entry.facing();
            Vec target = StickerPlaneMath.unproject(pos, face, entry.window().offsetU(), entry.window().offsetV(), 0.0);
            Vec out = StickerPlaneMath.outward(face);
            camPos = target.add(out.scale(FREE_CAM_INITIAL_DISTANCE));
            Vec rawLook = target.subtract(camPos);
            double len = rawLook.length();
            Vec look = len > 1e-12 ? rawLook.scale(1.0 / len) : out.scale(-1.0);
            camYaw = (float) Math.toDegrees(Math.atan2(-look.x(), look.z()));
            camPitch = (float) Math.toDegrees(Math.asin(-Math.max(-1.0, Math.min(1.0, look.y()))));
            listener = liveOverrideListener;
        }
        if (listener != null) {
            listener.accept(entry);
        }
    }

    /** Updates the actively edited window parameters and synchronizes {@link #windowParams()}. */
    public StickerEntry updateEditingEntry(WindowParams next) {
        if (next == null) {
            return editingEntry();
        }
        StickerEntry updated;
        Consumer<StickerEntry> listener;
        synchronized (this) {
            if (editingEntry == null) {
                return null;
            }
            editingEntry = editingEntry.withWindow(next);
            windowParams = next;
            updated = editingEntry;
            listener = liveOverrideListener;
        }
        if (listener != null) {
            listener.accept(updated);
        }
        return updated;
    }

    public synchronized void setCamPos(Vec pos) {
        if (pos != null && Double.isFinite(pos.x()) && Double.isFinite(pos.y()) && Double.isFinite(pos.z())) {
            camPos = pos;
        }
    }

    public synchronized void setCamAngles(float yaw, float pitch) {
        if (Float.isFinite(yaw)) {
            camYaw = yaw;
        }
        if (Float.isFinite(pitch)) {
            camPitch = Math.max(FREE_CAM_MIN_PITCH, Math.min(FREE_CAM_MAX_PITCH, pitch));
        }
    }

    public synchronized void setCursorUnlocked(boolean unlocked) {
        cursorUnlocked = unlocked;
    }

    public synchronized boolean toggleCursorUnlocked() {
        cursorUnlocked = !cursorUnlocked;
        return cursorUnlocked;
    }

    public synchronized void setHoveredAxis(GizmoAxis axis) {
        hoveredAxis = axis == null ? GizmoAxis.NONE : axis;
    }

    public synchronized void setDraggingAxis(GizmoAxis axis) {
        draggingAxis = axis == null ? GizmoAxis.NONE : axis;
    }

    /** Ends the Free-Camera edit session, clears live override, and returns the final edited entry (if any). */
    public StickerEntry stopFreeCam() {
        StickerEntry finalEntry;
        Consumer<StickerEntry> listener;
        synchronized (this) {
            finalEntry = editingEntry;
            freeCamActive = false;
            editingEntry = null;
            cursorUnlocked = true;
            hoveredAxis = GizmoAxis.NONE;
            draggingAxis = GizmoAxis.NONE;
            listener = liveOverrideListener;
        }
        if (listener != null) {
            listener.accept(null);
        }
        return finalEntry;
    }

    /** Resets all state back to initial defaults (useful for isolated tests). */
    public void reset() {
        Consumer<StickerEntry> listener;
        synchronized (this) {
            windowParams = WindowParams.DEFAULT;
            decalParams = DecalParams.DEFAULT;
            projectionRange = DecalProjection.Range.DEFAULT;
            localImageBytes = null;
            localImageHash = "";
            localImageName = "";
            localImageWidth = 0;
            localImageHeight = 0;
            localImageAspect = 1.0f;
            lastLoadedPath = "";
            sessionUploadedHashes.clear();
            freeCamActive = false;
            editingEntry = null;
            camPos = Vec.ZERO;
            camYaw = 0f;
            camPitch = 0f;
            cursorUnlocked = true;
            hoveredAxis = GizmoAxis.NONE;
            draggingAxis = GizmoAxis.NONE;
            listener = liveOverrideListener;
        }
        if (listener != null) {
            listener.accept(null);
        }
    }
}
