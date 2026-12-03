package willow.train.hexie.compat.sticker;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.sticker.DecalStickerParams;
import willow.train.hexie.core.sticker.StickerEntry;
import willow.train.hexie.core.sticker.StickerMode;
import willow.train.hexie.core.sticker.StickerPlaneMath;
import willow.train.hexie.core.sticker.WindowStickerParams;

/**
 * Saves, loads, transforms, and restores chunk-stored custom stickers (windows & image decals)
 * inside vanilla {@link StructureTemplate}s and Create schematics / blueprints.
 */
public final class TemplateStickers {
    public static final String NBT_KEY = "HexieStickers";
    public static final String IMAGES_NBT_KEY = "HexieStickerImages";
    private static final int MAX_SINGLE_IMAGE_BYTES = 2 * 1024 * 1024;
    // Include neighboring anchor chunks: offsets and rotated decals can reach beyond their anchor cell.
    private static final int MAX_STICKER_REACH = (int) Math.ceil(Math.max(
            WindowStickerParams.MAX_OFFSET + WindowStickerParams.MAX_SIZE * 0.5,
            DecalStickerParams.MAX_OFFSET + DecalStickerParams.MAX_SIZE / Math.sqrt(2.0)));

    public record Captured(List<StickerEntry> entries, Map<String, byte[]> images) {
        public static final Captured EMPTY = new Captured(List.of(), Map.of());
        public boolean isEmpty() { return entries.isEmpty(); }
    }

    /** Associates transformed world-space stickers with virtual SchematicLevels until Create prints them. */
    private static final Map<Object, Captured> PENDING_BY_LEVEL =
            Collections.synchronizedMap(new WeakHashMap<>());

    private TemplateStickers() {}

    /** Captures a complete export snapshot, using the server thread when single-player client sync is incomplete. */
    public static Captured captureForExport(Level level, BlockPos minPos, BlockPos maxPos) throws IOException {
        Level source = level.isClientSide() ? HexieBridges.Client.stickerClient().schematicExportSource(level) : level;
        Captured captured;
        if (source instanceof ServerLevel serverLevel && !serverLevel.getServer().isSameThread()) {
            try {
                captured = serverLevel.getServer().submit(() -> capture(serverLevel, minPos, maxPos))
                        .get(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while collecting schematic stickers from the integrated server", e);
            } catch (ExecutionException | TimeoutException e) {
                throw new IOException("Could not collect schematic stickers from the integrated server", e);
            }
        } else {
            captured = capture(source, minPos, maxPos);
        }
        for (StickerEntry entry : captured.entries()) {
            if (entry.mode() == StickerMode.DECAL && entry.decal().hasImage()
                    && !captured.images().containsKey(entry.decal().imageHash())) {
                throw new IOException("Schematic decal image is not available: " + entry.decal().imageHash());
            }
        }
        return captured;
    }

    /** Captures stickers anchored in or covering [minPos, maxPos] in template-local coordinates. */
    public static Captured capture(Level level, BlockPos minPos, BlockPos maxPos) {
        if (level == null || minPos == null || maxPos == null) return Captured.EMPTY;
        int minCx = (minPos.getX() - MAX_STICKER_REACH) >> 4;
        int maxCx = (maxPos.getX() + MAX_STICKER_REACH) >> 4;
        int minCz = (minPos.getZ() - MAX_STICKER_REACH) >> 4;
        int maxCz = (maxPos.getZ() + MAX_STICKER_REACH) >> 4;

        var candidates = new ArrayList<StickerEntry>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (level.hasChunk(cx, cz)) {
                    candidates.addAll(HexieBridges.sticker().entriesInChunk(level, cx, cz));
                }
            }
        }
        return capture(candidates, minPos, maxPos, hash -> level instanceof ServerLevel serverLevel
                ? HexieBridges.sticker().loadImageServer(serverLevel, hash)
                : HexieBridges.sticker().clientImage(hash));
    }

    static Captured capture(Collection<StickerEntry> candidates, BlockPos minPos, BlockPos maxPos,
                            Function<String, Optional<byte[]>> imageLoader) {
        var seen = new LinkedHashMap<StickerEntry.AnchorKey, StickerEntry>();
        for (StickerEntry e : candidates) {
            if (inside(e.anchorPos(), minPos, maxPos)
                    || e.affectedPositions().stream().anyMatch(pos -> inside(pos, minPos, maxPos))) {
                seen.putIfAbsent(e.anchorKey(), e);
            }
        }
        if (seen.isEmpty()) return Captured.EMPTY;

        var localEntries = new ArrayList<StickerEntry>(seen.size());
        var images = new LinkedHashMap<String, byte[]>();
        var requestedImages = new HashSet<String>();
        for (StickerEntry e : seen.values()) {
            BlockPos localAnchor = e.anchorPos().subtract(minPos).immutable();
            localEntries.add(new StickerEntry(
                    e.id(), localAnchor, e.facing(), e.mode(), e.window(), e.decal(), e.revision()));
            if (e.mode() == StickerMode.DECAL && e.decal().hasImage()) {
                String hash = e.decal().imageHash();
                if (requestedImages.add(hash)) {
                    imageLoader.apply(hash).ifPresent(bytes -> {
                        // Preserve every valid image. Create enforces its own compressed upload size limit.
                        if (bytes.length > 0 && bytes.length <= MAX_SINGLE_IMAGE_BYTES) {
                            images.put(hash, bytes.clone());
                        }
                    });
                }
            }
        }
        return new Captured(List.copyOf(localEntries), images.isEmpty() ? Map.of() : Collections.unmodifiableMap(images));
    }

    private static boolean inside(BlockPos pos, BlockPos minPos, BlockPos maxPos) {
        return pos.getX() >= minPos.getX() && pos.getX() <= maxPos.getX()
                && pos.getY() >= minPos.getY() && pos.getY() <= maxPos.getY()
                && pos.getZ() >= minPos.getZ() && pos.getZ() <= maxPos.getZ();
    }

    public static void writeToTag(CompoundTag root, List<StickerEntry> entries, Map<String, byte[]> images) {
        if (root == null) return;
        root.remove(NBT_KEY);
        root.remove(IMAGES_NBT_KEY);
        if (entries == null || entries.isEmpty()) return;
        ListTag list = new ListTag();
        for (StickerEntry e : entries) list.add(e.save());
        root.put(NBT_KEY, list);
        if (images != null && !images.isEmpty()) {
            CompoundTag imgTag = new CompoundTag();
            for (var entry : images.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isEmpty()
                        && entry.getValue() != null && entry.getValue().length > 0) {
                    imgTag.putByteArray(entry.getKey(), entry.getValue());
                }
            }
            if (!imgTag.isEmpty()) root.put(IMAGES_NBT_KEY, imgTag);
        }
    }

    public static Captured readFromTag(CompoundTag root) {
        if (root == null || !root.contains(NBT_KEY, Tag.TAG_LIST)) return Captured.EMPTY;
        ListTag list = root.getList(NBT_KEY, Tag.TAG_COMPOUND);
        if (list.isEmpty()) return Captured.EMPTY;
        var entries = new ArrayList<StickerEntry>(list.size());
        for (int i = 0; i < list.size(); i++) {
            entries.add(StickerEntry.load(list.getCompound(i)));
        }
        var images = new LinkedHashMap<String, byte[]>();
        if (root.contains(IMAGES_NBT_KEY, Tag.TAG_COMPOUND)) {
            CompoundTag imgTag = root.getCompound(IMAGES_NBT_KEY);
            for (String hash : imgTag.getAllKeys()) {
                byte[] bytes = imgTag.getByteArray(hash);
                if (bytes.length > 0 && bytes.length <= MAX_SINGLE_IMAGE_BYTES) {
                    images.put(hash, bytes);
                }
            }
        }
        return new Captured(List.copyOf(entries), images.isEmpty() ? Map.of() : Collections.unmodifiableMap(images));
    }

    /** Called after {@link StructureTemplate#placeInWorld}: applies directly on ServerLevel or stages on SchematicLevel. */
    public static void onPlaceInWorld(ServerLevelAccessor levelAccessor, List<StickerEntry> localEntries,
                                      Map<String, byte[]> images, BlockPos offset, StructurePlaceSettings settings) {
        if (levelAccessor == null || localEntries == null || localEntries.isEmpty() || offset == null || settings == null) {
            return;
        }
        List<StickerEntry> transformed = transformForPlacement(localEntries, offset, settings);
        if (levelAccessor instanceof ServerLevel serverLevel) {
            applyToServerLevel(serverLevel, transformed, images);
        } else {
            PENDING_BY_LEVEL.put(levelAccessor, new Captured(transformed, images == null ? Map.of() : images));
        }
    }

    /** Read-only access for schematic previews; reading never consumes the printer's staged data. */
    public static Captured stagedForLevel(Object level) {
        return level == null ? Captured.EMPTY : PENDING_BY_LEVEL.getOrDefault(level, Captured.EMPTY);
    }

    /** Applies any stickers staged on a Create SchematicLevel into the target ServerLevel. */
    public static void applyFromLevel(ServerLevel targetLevel, Object schematicLevel) {
        if (targetLevel == null || schematicLevel == null) return;
        Captured staged = PENDING_BY_LEVEL.get(schematicLevel);
        if (staged == null || staged.isEmpty()) return;
        applyToServerLevel(targetLevel, staged.entries(), staged.images());
    }

    private static void applyToServerLevel(ServerLevel level, List<StickerEntry> worldEntries,
                                           Map<String, byte[]> images) {
        if (images != null && !images.isEmpty()) {
            for (byte[] bytes : images.values()) {
                if (bytes != null && bytes.length > 0) {
                    try {
                        // Persist into this world even when another world already populated the shared image cache.
                        HexieBridges.sticker().saveImageServer(level, bytes);
                    } catch (IllegalArgumentException ignored) {}
                }
            }
        }
        for (StickerEntry e : worldEntries) {
            // Fresh UUID per placement so pasting the same blueprint twice never collides on assembly.
            StickerEntry placed = new StickerEntry(
                    UUID.randomUUID(), e.anchorPos(), e.facing(), e.mode(), e.window(), e.decal(), 1L);
            HexieBridges.sticker().upsertServer(level, placed);
        }
    }

    public static List<StickerEntry> transformForPlacement(List<StickerEntry> localEntries,
                                                           BlockPos offset, StructurePlaceSettings settings) {
        Mirror mirror = settings.getMirror();
        Rotation rotation = settings.getRotation();
        var out = new ArrayList<StickerEntry>(localEntries.size());
        for (StickerEntry e : localEntries) {
            out.add(transformEntry(e, offset, settings, mirror, rotation));
        }
        return List.copyOf(out);
    }

    private static StickerEntry transformEntry(StickerEntry e, BlockPos offset, StructurePlaceSettings settings,
                                               Mirror mirror, Rotation rotation) {
        BlockPos worldAnchor = StructureTemplate.calculateRelativePosition(settings, e.anchorPos()).offset(offset).immutable();
        Direction oldFacing = e.facing();
        Direction newFacing = rotation.rotate(mirror.mirror(oldFacing));

        Vec3 oldU = StickerPlaneMath.axisU(oldFacing);
        Vec3 oldV = StickerPlaneMath.axisV(oldFacing);
        Vec3 tU = applyMirrorAndRotation(oldU, mirror, rotation);
        Vec3 tV = applyMirrorAndRotation(oldV, mirror, rotation);
        Vec3 newU = StickerPlaneMath.axisU(newFacing);
        Vec3 newV = StickerPlaneMath.axisV(newFacing);

        double uDotNewU = tU.dot(newU);
        double uDotNewV = tU.dot(newV);
        boolean swappedAxes = Math.abs(uDotNewV) > 0.5;

        if (e.mode() == StickerMode.WINDOW) {
            var w = e.window();
            Vec3 disp = tU.scale(w.offsetU()).add(tV.scale(w.offsetV()));
            float offU = (float) disp.dot(newU);
            float offV = (float) disp.dot(newV);
            float width = swappedAxes ? w.height() : w.width();
            float height = swappedAxes ? w.width() : w.height();
            var nextWin = new WindowStickerParams(
                    w.frameColorRgb(), w.glassColorRgb(), w.glassAlpha(),
                    w.frameThickness(), w.cornerRadius(), width, height, offU, offV);
            return new StickerEntry(e.id(), worldAnchor, newFacing, StickerMode.WINDOW, nextWin, e.decal(), e.revision());
        } else {
            var d = e.decal();
            Vec3 disp = tU.scale(d.offsetU()).add(tV.scale(d.offsetV()));
            float offU = (float) disp.dot(newU);
            float offV = (float) disp.dot(newV);
            double extraDeg = Math.toDegrees(Math.atan2(uDotNewV, uDotNewU));
            double baseRot = mirror != Mirror.NONE ? -d.rotationDegrees() : d.rotationDegrees();
            float rot = (float) (((baseRot + extraDeg) % 360.0 + 360.0) % 360.0);
            var nextDecal = new DecalStickerParams(d.imageHash(), d.width(), d.height(), rot, offU, offV);
            return new StickerEntry(e.id(), worldAnchor, newFacing, StickerMode.DECAL, e.window(), nextDecal, e.revision());
        }
    }

    private static Vec3 applyMirrorAndRotation(Vec3 v, Mirror mirror, Rotation rotation) {
        double x = v.x, y = v.y, z = v.z;
        if (mirror == Mirror.LEFT_RIGHT) z = -z;
        else if (mirror == Mirror.FRONT_BACK) x = -x;
        return switch (rotation) {
            case CLOCKWISE_90 -> new Vec3(-z, y, x);
            case CLOCKWISE_180 -> new Vec3(-x, y, -z);
            case COUNTERCLOCKWISE_90 -> new Vec3(z, y, -x);
            default -> new Vec3(x, y, z);
        };
    }
}
