package willow.train.hexie.render.rendererbridge;

import com.mojang.math.Axis;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.ImageSource;
import dev.hexie.renderer.PixelImageSource;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;
import willow.train.hexie.render.sign.SignFontProfiles;
import willow.train.hexie.render.sign.SignLettering;
import willow.train.hexie.render.sign.SignTextRasterizer;
import willow.train.hexie.render.sign.SignTextRenderer;

/**
 * Routes HeXie lacquered destination boards (水牌) into {@link HexieRenderEngine}:
 * <ul>
 *   <li>Composites each unique board state (background, colored belts, CR crest, station names,
 *       pinyin, service name, train number) once into a deduplicated {@code 1024x184} RGBA
 *       {@link PixelImageSource} with zero inter-layer Z-fighting.</li>
 *   <li>Builds an opaque {@code Pass.SOLID} 2-triangle quad matching {@code LacqueredBoardEntityRenderer}
 *       so boards receive full HeXie per-pixel PBR lighting, 512-lamp &amp; CSM shadows, daylight
 *       adaptation, and seamless BASIC/Iris fallback.</li>
 *   <li>Batches static world boards per chunk and provides shared mesh/texture baking for assembled
 *       Create train contraptions in {@link CreateContraptionGroups}.</li>
 * </ul>
 */
final class LacqueredBoardGroups {
    private static final ResourceLocation STICKER_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/laquered_board/stick.png");
    private static final ResourceLocation LOGO_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/laquered_board/laquered_board_logo.png");
    static final ResourceLocation BOARD_BLOCK_ID =
            ResourceLocation.fromNamespaceAndPath("hexie", "laquered_board_block");

    private static final long WORLD_BOARD_GROUP_PREFIX = 0x48584200_00000000L; // "HXB\0"
    private static final AtomicLong NEXT_WORLD_GROUP_ID = new AtomicLong(WORLD_BOARD_GROUP_PREFIX + 1L);
    private static final AtomicLong BOARD_IMAGE_REV = new AtomicLong(1L);

    private static final float BOARD_HEIGHT = 0.17955f;
    private static final float BOARD_Z_BIAS = 0.0025f;
    private static final float[] COLUMN_CENTERS = {0.2075f, 0.7925f};
    private static final int TEX_W = 1024;
    private static final int TEX_H = 184;
    private static final int RASTER_PAD = 2;
    private static final int MAX_CACHED_IMAGES = 128;

    private static final int DEFAULT_BELT_COLOR = 15216648;
    private static final int DEFAULT_TEXT_COLOR = 0x0;
    private static final int DEFAULT_PINYIN_COLOR = 0xFFFFFF;

    private static final Font FALLBACK_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 72);

    record BoardSpec(int boardType, int beltColor, int textColor, int pinyinColor,
                     String m0, String m1, String m2, String m3, String m4, String m5) {
        String imageId() {
            long h1 = 1469598103934665603L;
            long h2 = 1099511628211L;
            h1 = mix(h1, boardType); h2 = mix2(h2, boardType);
            h1 = mix(h1, beltColor); h2 = mix2(h2, beltColor);
            h1 = mix(h1, textColor); h2 = mix2(h2, textColor);
            h1 = mix(h1, pinyinColor); h2 = mix2(h2, pinyinColor);
            String[] arr = {m0, m1, m2, m3, m4, m5};
            for (String s : arr) {
                h1 = mix(h1, s.length());
                h2 = mix2(h2, s.hashCode());
                for (int i = 0; i < s.length(); i++) {
                    char c = s.charAt(i);
                    h1 = mix(h1, c);
                    h2 = mix2(h2, c * 31 + i);
                }
            }
            return "lboard_" + Long.toUnsignedString(h1, 16) + "_" + Long.toUnsignedString(h2, 16);
        }

        private static long mix(long h, long v) {
            return (h ^ v) * 1099511628211L;
        }

        private static long mix2(long h, long v) {
            h ^= v + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
            return h;
        }
    }

    record BoardPlacement(BlockPos pos, Direction facing, double xOffset, BoardSpec spec) {
        long signature() {
            long h = 17L;
            h = h * 31L + pos.asLong();
            h = h * 31L + facing.ordinal();
            h = h * 31L + Double.doubleToLongBits(xOffset);
            h = h * 31L + spec.hashCode();
            return h;
        }
    }

    private static final class WorldChunkGroup {
        long groupId;
        String geomId;
        CompiledMesh mesh;
        StructureRevision revision;
        long sig = Long.MIN_VALUE;
        final Set<BlockPos> publishedPositions = new HashSet<>();
    }

    private static final Map<BoardSpec, PixelImageSource> IMAGE_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<BoardSpec, PixelImageSource> eldest) {
                    if (size() > MAX_CACHED_IMAGES) {
                        eldest.getValue().remove(BOARD_IMAGE_REV.incrementAndGet());
                        return true;
                    }
                    return false;
                }
            });

    private static final Map<BlockPos, BoardPlacement> TRACKED_WORLD = new ConcurrentHashMap<>();
    private static final Map<Long, WorldChunkGroup> WORLD_CHUNKS = new ConcurrentHashMap<>();
    private static volatile boolean worldDirty = false;
    private static long lastWorldScanTick = Long.MIN_VALUE;

    private static volatile BufferedImage cachedStickerImg;
    private static volatile BufferedImage cachedLogoImg;
    private static volatile boolean assetsLoaded = false;
    private static volatile long assetGeneration = 0L;

    private LacqueredBoardGroups() {}

    static BoardSpec specFromEntity(LacqueredBoardEntityView sign) {
        return new BoardSpec(
                sign.getBoardType(),
                sign.getBackGroundColor(),
                sign.getForGroundColor(),
                sign.getBeltForGroundColor(),
                safeMessage(sign, 0),
                safeMessage(sign, 1),
                safeMessage(sign, 2),
                safeMessage(sign, 3),
                safeMessage(sign, 4),
                safeMessage(sign, 5));
    }

    static BoardSpec specFromNbt(CompoundTag nbt) {
        if (nbt == null) {
            return new BoardSpec(0, DEFAULT_BELT_COLOR, DEFAULT_TEXT_COLOR, DEFAULT_PINYIN_COLOR,
                    "", "", "", "", "", "");
        }
        int type = nbt.getInt("type");
        int belt = nbt.contains("beltColor") ? nbt.getInt("beltColor") : DEFAULT_BELT_COLOR;
        int text = nbt.contains("textColor") ? nbt.getInt("textColor") : DEFAULT_TEXT_COLOR;
        int pinyin = nbt.contains("pinyinColor") ? nbt.getInt("pinyinColor") : DEFAULT_PINYIN_COLOR;
        return new BoardSpec(
                type, belt, text, pinyin,
                nbt.contains("content 0") ? nbt.getString("content 0") : "",
                nbt.contains("content 1") ? nbt.getString("content 1") : "",
                nbt.contains("content 2") ? nbt.getString("content 2") : "",
                nbt.contains("content 3") ? nbt.getString("content 3") : "",
                nbt.contains("content 4") ? nbt.getString("content 4") : "",
                nbt.contains("content 5") ? nbt.getString("content 5") : "");
    }

    static double xOffsetFromNbt(CompoundTag nbt) {
        return (nbt != null && nbt.contains("x_offset")) ? nbt.getDouble("x_offset") : 0.0;
    }

    static Direction facingOf(BlockState state) {
        if (state != null && state.hasProperty(HorizontalDirectionalBlock.FACING)) {
            return state.getValue(HorizontalDirectionalBlock.FACING);
        }
        return Direction.NORTH;
    }

    static long assetGeneration() {
        return assetGeneration;
    }

    /**
     * Called from {@code LacqueredBoardEntityRenderer.render(...)}.
     * Returns {@code true} when {@link HexieRenderEngine} already owns and drew this board in the
     * current snapshot, so the legacy BlockEntityRenderer should skip duplicate rendering.
     */
    static boolean handleBoardRender(LacqueredBoardEntityView sign) {
        HexieRenderEngine engine = safeEngine();
        if (engine == null) return false;
        BlockEntity be = sign.asBlockEntity();
        Level level = be.getLevel();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;

        boolean isRealWorld = (level == mc.level) && (mc.level.getBlockEntity(be.getBlockPos()) == be);
        if (!isRealWorld) {
            if (net.neoforged.fml.ModList.get().isLoaded("create")) {
                return CreateContraptionGroups.isBoardManaged(engine, be);
            }
            return false;
        }

        BlockPos pos = be.getBlockPos().immutable();
        BoardPlacement placement = new BoardPlacement(
                pos, facingOf(be.getBlockState()), sign.getXOffset(), specFromEntity(sign));
        BoardPlacement prev = TRACKED_WORLD.put(pos, placement);
        if (!placement.equals(prev)) {
            worldDirty = true;
            return false;
        }

        long chunkKey = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        WorldChunkGroup group = WORLD_CHUNKS.get(chunkKey);
        if (group == null || group.groupId == 0L || !group.publishedPositions.contains(pos)) {
            return false;
        }
        var snap = engine.snapshot();
        return snap != null && snap.sections().containsKey(group.groupId) && snap.world().containsKey(group.groupId);
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine, List<GroupPose> poses) {
        if (level == null || engine == null) return;
        if (TRACKED_WORLD.isEmpty() && WORLD_CHUNKS.isEmpty()) return;

        long tick = level.getGameTime();
        boolean scanLive = worldDirty || Math.abs(tick - lastWorldScanTick) >= 10L;
        if (scanLive) {
            lastWorldScanTick = tick;
            worldDirty = false;
            syncWorldChunks(level, engine);
        }

        for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
            if (g.groupId == 0L || g.revision == null) continue;
            if (!engine.hasGroup(g.groupId) && g.geomId != null && g.mesh != null) {
                for (var sub : g.mesh.submeshes()) {
                    if (sub.materialId().startsWith("decal:")) {
                        String id = sub.materialId().substring("decal:".length());
                        rebindImageIfCached(engine, id);
                    }
                }
                engine.registerCompiledModel(g.geomId, g.mesh);
                engine.structure(g.revision);
            }
            poses.add(new GroupPose(g.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty()));
        }
    }

    private static void syncWorldChunks(ClientLevel level, HexieRenderEngine engine) {
        var byChunk = new HashMap<Long, List<BoardPlacement>>();
        var it = TRACKED_WORLD.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            BlockPos pos = e.getKey();
            int cx = pos.getX() >> 4;
            int cz = pos.getZ() >> 4;
            if (!level.hasChunk(cx, cz)) {
                it.remove();
                continue;
            }
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof LacqueredBoardEntityView sign) || be.isRemoved()) {
                it.remove();
                continue;
            }
            BoardPlacement live = new BoardPlacement(
                    pos, facingOf(be.getBlockState()), sign.getXOffset(), specFromEntity(sign));
            e.setValue(live);
            byChunk.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(2)).add(live);
        }

        RenderBridge bridge = ClientRenderState.bridge();
        String dim = level.dimension().location().toString();

        for (var e : byChunk.entrySet()) {
            long ck = e.getKey();
            List<BoardPlacement> boards = e.getValue();
            boards.sort(Comparator.comparingLong(b -> b.pos().asLong()));
            long sig = computePlacementSignature(boards);

            WorldChunkGroup group = WORLD_CHUNKS.get(ck);
            if (group != null && group.sig == sig && group.groupId != 0L && engine.hasGroup(group.groupId)) {
                continue;
            }

            CompiledMesh mesh = buildBoardsMesh(engine, boards);
            if (mesh.isEmpty()) continue;

            if (group == null) {
                group = new WorldChunkGroup();
                group.groupId = NEXT_WORLD_GROUP_ID.getAndIncrement();
                int cx = (int) (ck >> 32);
                int cz = (int) ck;
                group.geomId = "hexie:lboard_world_" + cx + "_" + cz;
                WORLD_CHUNKS.put(ck, group);
            }
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            engine.registerCompiledModel(group.geomId, mesh);
            ModelRef ref = new ModelRef(group.geomId, "decal:lboard", Pose.IDENTITY);
            StructureRevision rev = new StructureRevision(
                    group.groupId,
                    HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(cx, 0, cz)),
                    List.of(ref),
                    List.of());
            bridge.structure(rev);
            group.mesh = mesh;
            group.revision = rev;
            group.sig = sig;
            group.publishedPositions.clear();
            for (BoardPlacement b : boards) {
                group.publishedPositions.add(b.pos());
            }
        }

        var chunkIt = WORLD_CHUNKS.entrySet().iterator();
        while (chunkIt.hasNext()) {
            var e = chunkIt.next();
            if (byChunk.containsKey(e.getKey())) continue;
            WorldChunkGroup g = e.getValue();
            if (g.groupId != 0L) engine.removeGroup(g.groupId);
            if (g.geomId != null) engine.unregisterModel(g.geomId);
            chunkIt.remove();
        }
    }

    static long computePlacementSignature(List<BoardPlacement> boards) {
        long h = 17L * 31L + assetGeneration;
        for (BoardPlacement b : boards) {
            h = h * 31L + b.signature();
        }
        return h;
    }

    static CompiledMesh buildBoardsMesh(HexieRenderEngine engine, List<BoardPlacement> boards) {
        if (boards == null || boards.isEmpty()) return CompiledMesh.EMPTY;
        var tris = new ArrayList<CompiledMesh.Tri>(boards.size() * 2);
        int faceId = 0;
        for (BoardPlacement b : boards) {
            String imageId = ensureBoardImageRegistered(engine, b.spec());
            if (imageId == null) continue;
            faceId = appendBoardQuad(tris, faceId, b.pos(), b.facing(), b.xOffset(), "decal:" + imageId);
        }
        return CompiledMesh.of(tris);
    }

    /**
     * Emits the exact 2-triangle CCW front quad matching {@code LacqueredBoardEntityRenderer}'s
     * PoseStack transform, with outward geometric normal facing the viewer.
     */
    private static int appendBoardQuad(List<CompiledMesh.Tri> out, int faceId,
                                       BlockPos pos, Direction facing, double xOffset, String material) {
        Matrix4f m = new Matrix4f()
                .translate(pos.getX() + 0.5f, pos.getY() - 0.5f, pos.getZ() + 0.5f)
                .rotate(Axis.YP.rotationDegrees(-facing.getOpposite().toYRot()))
                .translate(-0.5f + (float) xOffset, 0.5f, -0.43f)
                .scale(1f, -1f, 1f)
                .translate(0f, -0.91f + BOARD_HEIGHT * 0.18f, 0f);

        Vec p0 = transformPoint(m, 0f, BOARD_HEIGHT, BOARD_Z_BIAS); // bottom-left, UV (0, 1)
        Vec p1 = transformPoint(m, 1f, BOARD_HEIGHT, BOARD_Z_BIAS); // bottom-right, UV (1, 1)
        Vec p2 = transformPoint(m, 1f, 0f, BOARD_Z_BIAS);           // top-right, UV (1, 0)
        Vec p3 = transformPoint(m, 0f, 0f, BOARD_Z_BIAS);           // top-left, UV (0, 0)

        Vec rawNormal = p1.minus(p0).cross(p2.minus(p0));
        double len = Math.sqrt(rawNormal.dot(rawNormal));
        Vec n = len > 1e-12 ? rawNormal.times(1.0 / len) : new Vec(0, 0, 1);

        var v0 = new CompiledMesh.Vertex(p0, n, 0.0, 1.0);
        var v1 = new CompiledMesh.Vertex(p1, n, 1.0, 1.0);
        var v2 = new CompiledMesh.Vertex(p2, n, 1.0, 0.0);
        var v3 = new CompiledMesh.Vertex(p3, n, 0.0, 0.0);

        out.add(new CompiledMesh.Tri(faceId++, v0, v1, v2, material, 0xFFFFFFFF, false));
        out.add(new CompiledMesh.Tri(faceId++, v0, v2, v3, material, 0xFFFFFFFF, false));
        return faceId;
    }

    private static Vec transformPoint(Matrix4f m, float x, float y, float z) {
        Vector3f v = m.transformPosition(x, y, z, new Vector3f());
        return new Vec(v.x, v.y, v.z);
    }

    static String ensureBoardImageRegistered(HexieRenderEngine engine, BoardSpec spec) {
        String id = spec.imageId();
        PixelImageSource existing = IMAGE_CACHE.get(spec);
        if (existing != null) {
            if (engine.imageSource(id).isEmpty()) {
                engine.registerImageSource(id, existing);
            }
            return id;
        }
        BufferedImage canvas = bakeBoardImage(spec);
        ByteBuffer rgba = toRgbaBuffer(canvas);
        PixelImageSource src = new PixelImageSource();
        src.publish(BOARD_IMAGE_REV.incrementAndGet(), TEX_W, TEX_H, TEX_W * 4,
                ImageSource.RowOrder.TOP_DOWN, rgba);
        engine.registerImageSource(id, src);
        IMAGE_CACHE.put(spec, src);
        return id;
    }

    static void rebindImageIfCached(HexieRenderEngine engine, String imageId) {
        if (engine.imageSource(imageId).isPresent()) return;
        synchronized (IMAGE_CACHE) {
            for (var e : IMAGE_CACHE.entrySet()) {
                if (e.getKey().imageId().equals(imageId)) {
                    engine.registerImageSource(imageId, e.getValue());
                    return;
                }
            }
        }
    }

    private static BufferedImage bakeBoardImage(BoardSpec spec) {
        ensureBaseAssetsLoaded();
        BufferedImage canvas = new BufferedImage(TEX_W, TEX_H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setComposite(AlphaComposite.SrcOver);

            // 1. Opaque white enamel board background (stick.png)
            if (cachedStickerImg != null) {
                g.drawImage(cachedStickerImg, 0, 0, TEX_W, TEX_H, null);
            } else {
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, TEX_W, TEX_H);
            }

            if (spec.boardType() == 0) {
                Color beltColor = new Color(spec.beltColor());
                int beltArgb = FastColor.ARGB32.color(beltColor.getAlpha(),
                        beltColor.getRed(), beltColor.getGreen(), beltColor.getBlue());
                int inkArgb = legacyTextColor(spec.textColor());
                int beltInkArgb = legacyTextColor(spec.pinyinColor());

                String[] msgs = {spec.m0(), spec.m1(), spec.m2(), spec.m3(), spec.m4(), spec.m5()};
                for (int col = 0; col < 2; col++) {
                    float center = COLUMN_CENTERS[col];
                    drawTintedStickerRect(g, center - 0.1925f, 0.66f, 0.385f, 0.24f, beltArgb);
                    drawStation(g, msgs[col], center, inkArgb);
                    drawBoardText(g, SignLettering.ROUTE_PINYIN, msgs[col + 2], center,
                            0.705f, 0.15f, 0.355f, beltInkArgb);
                }

                // 2. Center CR emblem crest (exact match: x=0.44375, y=0.08*H, size=0.1125 square in block units)
                if (cachedLogoImg != null) {
                    int lx = Math.round(0.44375f * TEX_W);
                    int ly = Math.round(0.08f * TEX_H);
                    int lw = Math.round(0.1125f * TEX_W);
                    int lh = Math.round((0.1125f / BOARD_HEIGHT) * TEX_H);
                    g.drawImage(cachedLogoImg, lx, ly, lw, lh, null);
                }

                // 3. Service name flanking the CR crest
                String service = msgs[4].strip();
                int[] letters = service.codePoints().filter(c -> !Character.isWhitespace(c)).toArray();
                int split = (letters.length + 1) / 2;
                if (letters.length == 1) {
                    drawBoardText(g, SignLettering.ROUTE_SERVICE, service,
                            0.415f, 0.035f, 0.16f, 0.055f, inkArgb);
                } else if (letters.length > 1) {
                    drawBoardText(g, SignLettering.ROUTE_SERVICE, new String(letters, 0, split),
                            0.415f, 0.035f, 0.16f, 0.055f, inkArgb);
                    drawBoardText(g, SignLettering.ROUTE_SERVICE, new String(letters, split, letters.length - split),
                            0.585f, 0.035f, 0.16f, 0.055f, inkArgb);
                }

                // 4. Train number centered at bottom
                drawBoardText(g, SignLettering.ROUTE_NUMBER, msgs[5],
                        0.5f, 0.85f, 0.10f, 0.185f, inkArgb);
            }
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private static void drawTintedStickerRect(Graphics2D g, float x, float yFrac, float w, float hFrac, int argb) {
        int rx = Math.round(x * TEX_W);
        int ry = Math.round(yFrac * TEX_H);
        int rw = Math.round(w * TEX_W);
        int rh = Math.round(hFrac * TEX_H);
        if (rw <= 0 || rh <= 0) return;

        if (cachedStickerImg != null) {
            BufferedImage tinted = tintImage(cachedStickerImg, argb);
            g.drawImage(tinted, rx, ry, rw, rh, null);
        } else {
            g.setColor(new Color(argb, true));
            g.fillRect(rx, ry, rw, rh);
        }
    }

    private static void drawStation(Graphics2D g, String name, float center, int color) {
        int[] letters = name.strip().codePoints().toArray();
        if (letters.length >= 2 && letters.length <= 4
                && Arrays.stream(letters).allMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) {
            float cell = 0.34f / letters.length;
            for (int i = 0; i < letters.length; i++) {
                drawBoardText(g, SignLettering.ROUTE_NAME, new String(letters, i, 1),
                        center - 0.17f + cell * (i + 0.5f), 0.13f, 0.44f, cell * 0.94f, color);
            }
        } else {
            drawBoardText(g, SignLettering.ROUTE_NAME, name, center, 0.13f, 0.44f, 0.355f, color);
        }
    }

    /**
     * Exact parity with {@code LacqueredBoardEntityRenderer.text(...)}:
     * {@code x}/{@code maxWidth} are board-width fractions; {@code yFrac}/{@code heightFrac} are board-height fractions.
     */
    private static void drawBoardText(Graphics2D g, ResourceLocation profile, String rawValue,
                                      float x, float yFrac, float heightFrac, float maxWidth, int argb) {
        String text = SignTextRenderer.normalize(rawValue);
        if (text.isBlank()) return;

        var loaded = SignFontProfiles.get(profile);
        Font font;
        float tracking = 0f;
        float widthScale = 1f;
        if (loaded != null && loaded.font().canDisplayUpTo(text) == -1) {
            font = loaded.font();
            tracking = loaded.profile().trackingEm();
            widthScale = loaded.profile().widthScale();
        } else {
            font = FALLBACK_FONT;
        }

        SignTextRasterizer.Raster raster = SignTextRasterizer.rasterize(font, text, tracking, widthScale);
        if (raster == null || raster.inkWidth() <= 0 || raster.inkHeight() <= 0) return;

        float boxH = heightFrac * BOARD_HEIGHT;
        float naturalW = boxH * raster.inkWidth() / (float) raster.inkHeight();
        float fittedH = naturalW > maxWidth ? (boxH * maxWidth / naturalW) : boxH;
        float topY = yFrac * BOARD_HEIGHT + (boxH - fittedH) * 0.5f;
        float scale = Math.min(fittedH / raster.inkHeight(), maxWidth / raster.inkWidth());
        float drawnInkW = raster.inkWidth() * scale;
        float leftInkX = x - drawnInkW * 0.5f;

        // Include the 2px antialias margin around the ink box, matching SignTextRenderer.drawLine
        float x0 = (leftInkX - RASTER_PAD * scale) * TEX_W;
        float x1 = (leftInkX + (raster.inkWidth() + RASTER_PAD) * scale) * TEX_W;
        float y0 = ((topY - RASTER_PAD * scale) / BOARD_HEIGHT) * TEX_H;
        float y1 = ((topY + (raster.inkHeight() + RASTER_PAD) * scale) / BOARD_HEIGHT) * TEX_H;

        BufferedImage tintedGlyph = tintWhiteMask(raster.image(), argb);
        g.drawImage(tintedGlyph,
                Math.round(x0), Math.round(y0), Math.round(x1), Math.round(y1),
                0, 0, tintedGlyph.getWidth(), tintedGlyph.getHeight(), null);
    }

    private static BufferedImage tintWhiteMask(BufferedImage whiteMask, int argb) {
        int w = whiteMask.getWidth();
        int h = whiteMask.getHeight();
        int rgb = argb & 0x00FFFFFF;
        int alphaMul = (argb >>> 24) & 0xFF;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = (whiteMask.getRGB(x, y) >>> 24) & 0xFF;
                if (a == 0) continue;
                int fa = (a * alphaMul) / 255;
                out.setRGB(x, y, (fa << 24) | rgb);
            }
        }
        return out;
    }

    private static BufferedImage tintImage(BufferedImage src, int argb) {
        int w = src.getWidth();
        int h = src.getHeight();
        int tr = (argb >>> 16) & 0xFF;
        int tg = (argb >>> 8) & 0xFF;
        int tb = argb & 0xFF;
        int ta = (argb >>> 24) & 0xFF;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = src.getRGB(x, y);
                int a = (((p >>> 24) & 0xFF) * ta) / 255;
                int r = (((p >>> 16) & 0xFF) * tr) / 255;
                int g = (((p >>> 8) & 0xFF) * tg) / 255;
                int b = ((p & 0xFF) * tb) / 255;
                out.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
            }
        }
        return out;
    }

    private static ByteBuffer toRgbaBuffer(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        ByteBuffer buf = ByteBuffer.allocate(w * h * 4);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = img.getRGB(x, y);
                buf.put((byte) ((argb >>> 16) & 0xFF));
                buf.put((byte) ((argb >>> 8) & 0xFF));
                buf.put((byte) (argb & 0xFF));
                buf.put((byte) ((argb >>> 24) & 0xFF));
            }
        }
        buf.flip();
        return buf;
    }

    private static void ensureBaseAssetsLoaded() {
        if (assetsLoaded) return;
        assetsLoaded = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        var rm = mc.getResourceManager();
        cachedStickerImg = loadResourceImage(rm, STICKER_TEX);
        cachedLogoImg = loadResourceImage(rm, LOGO_TEX);
    }

    private static BufferedImage loadResourceImage(net.minecraft.server.packs.resources.ResourceManager rm,
                                                   ResourceLocation loc) {
        try {
            var opt = rm.getResource(loc);
            if (opt.isEmpty()) return null;
            try (var in = opt.get().open()) {
                return ImageIO.read(in);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Matches {@code LacqueredBoardEntityRenderer.textColor(int)} (ABGR channel order * 0.8). */
    private static int legacyTextColor(int color) {
        int r = (int) (FastColor.ABGR32.red(color) * 0.8f);
        int g = (int) (FastColor.ABGR32.green(color) * 0.8f);
        int b = (int) (FastColor.ABGR32.blue(color) * 0.8f);
        return FastColor.ARGB32.color(255, r, g, b);
    }

    private static String safeMessage(LacqueredBoardEntityView sign, int index) {
        Component c = sign.getMessage(index);
        return c == null ? "" : c.getString();
    }

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    static void onSignResourcesReloaded() {
        assetGeneration++;
        assetsLoaded = false;
        cachedStickerImg = null;
        cachedLogoImg = null;
        HexieRenderEngine engine = safeEngine();
        synchronized (IMAGE_CACHE) {
            for (var e : IMAGE_CACHE.entrySet()) {
                e.getValue().remove(BOARD_IMAGE_REV.incrementAndGet());
            }
            IMAGE_CACHE.clear();
        }
        worldDirty = true;
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        if (engine != null) {
            for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
                if (g.groupId != 0L) engine.removeGroup(g.groupId);
                if (g.geomId != null) engine.unregisterModel(g.geomId);
            }
        }
        WORLD_CHUNKS.clear();
        TRACKED_WORLD.clear();
        worldDirty = false;
        lastWorldScanTick = Long.MIN_VALUE;
    }

    private static HexieRenderEngine safeEngine() {
        return ClientRenderState.demo != null ? ClientRenderState.engine() : null;
    }
}
