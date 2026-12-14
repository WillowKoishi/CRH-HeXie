package willow.train.hexie.custom.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkDownloadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetChunkUploadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.AssetRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintApplyRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriagePaintSyncRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageStickerRemoveMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageStickerUpsertMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.CarriageWorkbenchApplyMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.FreePlacePlaceMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.FreePlaceUpdateMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.HandSlot;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyPanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintApplyRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintBatchDataMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintBatchRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintManifestDeltaMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintManifestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintMissingMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetDeleteMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSaveOmniMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSavePanelMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintPresetSaveRoofMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintRestoreMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.PaintSyncAckMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerChunkSyncMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageMissingMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageRequestMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageRestoreMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageSyncMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerImageUploadMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerRemoveMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.StickerUpsertMsg;
import willow.train.hexie.custom.protocol.CustomNetOps.WorkbenchApplyMsg;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Pure-Java deterministic big-endian {@link DataInput}/{@link DataOutput} binary codec for all
 * 4 HeXie Custom Authoring Systems (FreePaint Panel+Roof, FreePlace, FreeSticker, ModelWorkbench),
 * replacing all internal SNBT string serialization and delegating canonical cell/attachment layouts
 * to Z0 {@link CellPayloadBinaryCodec} with zero MC/NeoForge/JOML/LWJGL/Gson dependencies.
 *
 * <p>Security &amp; DoS invariants:
 * <ul>
 *   <li>Explicit recursion depth guard ({@code depth >= Node.MAX_DEPTH && childCount > 0} and
 *       {@code depth > Node.MAX_DEPTH}) throws {@link IllegalArgumentException} immediately before
 *       allocating child lists or recursing (fixes {@code [P1-33]}).</li>
 *   <li>Strict pre-allocation bounds on every variable list, map, string, and byte array (capped
 *       initial capacities and chunked reads above 64 KiB) prevent OOM from forged length headers.</li>
 *   <li>Header peek helpers ({@link #peekCell}, {@link #peekCarriageCell}, {@link #peekStickerHeader},
 *       {@link #peekCarriageStickerHeader}) let {@code CustomNetworkHandlers} ({@code Z9B-C19})
 *       enforce reach/permission/carriage/held-item pre-auth BEFORE decoding recursive scenes or blobs.</li>
 *   <li>All {@code decode*(byte[])} entrypoints reject null/empty/truncated/trailing-byte payloads
 *       with {@link IllegalArgumentException}.</li>
 * </ul>
 */
public final class CustomBinaryCodec {
    /** Binary format version replacing legacy v1 SNBT payloads. */
    public static final byte VERSION_BINARY = 2;

    /** Discriminant tag for {@link PaintPresetEntry} binary records (non-CellPayload catalog entry). */
    private static final int TAG_PAINT_PRESET = 0x50;

    /** Chunk size for guarded byte[] reads so forged multi-MiB headers on short streams cannot OOM. */
    private static final int STREAM_READ_CHUNK_BYTES = 65_536;

    /** Max initial collection pre-allocation cap before elements are actually read from stream. */
    private static final int MAX_PREALLOC_SMALL = 64;
    private static final int MAX_PREALLOC_MEDIUM = 256;

    // Exact UTF-8 byte caps matching Z0 CellPayloadBinaryCodec & original H:\hexie FriendlyByteBuf limits
    private static final int UTF_HASH_BYTES = 80;
    private static final int UTF_NODE_HASH_BYTES = 128;
    private static final int UTF_SOURCE_FORMAT_BYTES = 64;
    private static final int UTF_NODE_ID_BYTES = 192;
    private static final int UTF_NODE_NAME_BYTES = 1024;
    private static final int UTF_COLLIDER_NAME_BYTES = 512;
    private static final int UTF_SHORT_TEXT_BYTES = 256;
    private static final int UTF_STICKER_HASH_BYTES = 512;

    private CustomBinaryCodec() {}

    // -------------------------------------------------------------------------
    // Pre-auth zero-recursion header peek records (for Z9B-C19)
    // -------------------------------------------------------------------------

    public record CarriageCellHeader(UUID carriageId, Cell localCell) {
        public CarriageCellHeader {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
        }
    }

    public record StickerHeader(UUID stickerId, Cell anchorCell, Face facing, StickerMode mode) {
        public StickerHeader {
            Objects.requireNonNull(stickerId, "stickerId");
            Objects.requireNonNull(anchorCell, "anchorCell");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(mode, "mode");
        }
    }

    public record CarriageStickerHeader(
            UUID carriageId,
            UUID stickerId,
            Cell anchorCell,
            Face facing,
            StickerMode mode
    ) {
        public CarriageStickerHeader {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(stickerId, "stickerId");
            Objects.requireNonNull(anchorCell, "anchorCell");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(mode, "mode");
        }
    }

    /** Peeks the leading 12-byte {@link Cell} header without decoding any subsequent payload body. */
    public static Cell peekCell(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return readCell(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated Cell header", e);
        }
    }

    /** Peeks the leading 16-byte {@link UUID} header without decoding any subsequent payload body. */
    public static UUID peekUuid(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return readUuid(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated UUID header", e);
        }
    }

    /** Peeks the leading 28-byte {@code (carriageId, localCell)} header before decoding scene/blobs. */
    public static CarriageCellHeader peekCarriageCell(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return new CarriageCellHeader(readUuid(in), readCell(in));
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated CarriageCell header", e);
        }
    }

    /** Peeks the leading 32-byte sticker metadata of a {@link StickerUpsertMsg} payload in O(1). */
    public static StickerHeader peekStickerHeader(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            return readStickerHeader(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated StickerUpsert header", e);
        }
    }

    /** Peeks the leading 48-byte carriage + sticker metadata of a {@link CarriageStickerUpsertMsg} before any PNG bytes. */
    public static CarriageStickerHeader peekCarriageStickerHeader(byte[] payload) {
        requireNonEmpty(payload, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            UUID carriageId = readUuid(in);
            StickerHeader sh = readStickerHeader(in);
            return new CarriageStickerHeader(carriageId, sh.stickerId(), sh.anchorCell(), sh.facing(), sh.mode());
        } catch (IOException e) {
            throw new IllegalArgumentException("Truncated CarriageStickerUpsert header", e);
        }
    }

    // -------------------------------------------------------------------------
    // Optional 1-byte opcode framing helpers (for CHANNEL_C2S / CHANNEL_S2C)
    // -------------------------------------------------------------------------

    public static byte[] encodeFramed(byte opcode, byte[] body) {
        if (!CustomNetOps.isKnownOp(opcode)) {
            throw new IllegalArgumentException("Unknown CustomNetOps opcode: 0x" + Integer.toHexString(opcode & 0xFF));
        }
        byte[] safeBody = body == null ? new byte[0] : body;
        byte[] frame = new byte[1 + safeBody.length];
        frame[0] = opcode;
        if (safeBody.length > 0) {
            System.arraycopy(safeBody, 0, frame, 1, safeBody.length);
        }
        return frame;
    }

    public static byte decodeFramedOpcode(byte[] frame) {
        requireNonEmpty(frame, "frame");
        byte op = frame[0];
        if (!CustomNetOps.isKnownOp(op)) {
            throw new IllegalArgumentException("Unknown CustomNetOps opcode: 0x" + Integer.toHexString(op & 0xFF));
        }
        return op;
    }

    public static byte[] decodeFramedBody(byte[] frame) {
        requireNonEmpty(frame, "frame");
        byte[] body = new byte[frame.length - 1];
        if (body.length > 0) {
            System.arraycopy(frame, 1, body, 0, body.length);
        }
        return body;
    }

    // -------------------------------------------------------------------------
    // Lossless Z0 <-> Z9-B record conversions
    // -------------------------------------------------------------------------

    public static FreePaintPanelCellData toPanelCellData(PanelConfig cfg) {
        PanelConfig c = cfg != null ? cfg : PanelConfig.DEFAULT;
        return new FreePaintPanelCellData(
                c.frontHash(), c.backHash(),
                toZ0Resolution(c.resolution()),
                toZ0BackMode(c.backMode()),
                toZ0SideMode(c.sideMode()),
                c.topHash(), c.bottomHash(), c.leftHash(), c.rightHash(),
                c.thickness(), c.depthOffset(), c.edgeColorRgb(),
                c.presetId(), c.presetName());
    }

    public static PanelConfig fromPanelCellData(FreePaintPanelCellData cell) {
        FreePaintPanelCellData c = cell != null ? cell : FreePaintPanelCellData.DEFAULT;
        return new PanelConfig(
                c.frontHash(), c.backHash(),
                fromZ0Resolution(c.resolution()),
                fromZ0BackMode(c.backMode()),
                fromZ0SideMode(c.sideMode()),
                c.topHash(), c.bottomHash(), c.leftHash(), c.rightHash(),
                c.thickness(), c.depthOffset(), c.edgeColorRgb(),
                c.presetId(), c.presetName());
    }

    public static FreePaintRoofCellData toRoofCellData(RoofConfig cfg) {
        RoofConfig c = cfg != null ? cfg : RoofConfig.DEFAULT;
        EnumMap<FreePaintRoofCellData.RoofSlot, String> slots = new EnumMap<>(FreePaintRoofCellData.RoofSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = c.hash(slot);
            if (!h.isEmpty()) {
                slots.put(toZ0RoofSlot(slot), h);
            }
        }
        return new FreePaintRoofCellData(
                slots, toZ0Resolution(c.resolution()),
                c.wallHeight(), c.verticalOffset(),
                c.gutterEnabled(), c.gutterColorRgb(), c.edgeColorRgb(),
                c.presetId(), c.presetName());
    }

    public static RoofConfig fromRoofCellData(FreePaintRoofCellData cell) {
        FreePaintRoofCellData c = cell != null ? cell : FreePaintRoofCellData.DEFAULT;
        EnumMap<RoofPaintSlot, String> slots = new EnumMap<>(RoofPaintSlot.class);
        for (FreePaintRoofCellData.RoofSlot slot : FreePaintRoofCellData.RoofSlot.values()) {
            String h = c.hash(slot);
            if (!h.isEmpty()) {
                slots.put(fromZ0RoofSlot(slot), h);
            }
        }
        return new RoofConfig(
                slots, fromZ0Resolution(c.resolution()),
                c.wallHeight(), c.verticalOffset(),
                c.gutterEnabled(), c.gutterColorRgb(), c.edgeColorRgb(),
                c.presetId(), c.presetName());
    }

    public static FreePaintOmniCellData toOmniCellData(OmniConfig cfg) {
        return (cfg != null ? cfg : OmniConfig.DEFAULT).toCellData();
    }

    public static OmniConfig fromOmniCellData(FreePaintOmniCellData cell) {
        return OmniConfig.fromCellData(cell);
    }

    public static FreePlaceCellData toFreePlaceCellData(FreePlaceConfig cfg) {
        FreePlaceConfig c = cfg != null ? cfg : FreePlaceConfig.DEFAULT;
        return new FreePlaceCellData(
                c.modelId(), c.yaw(), c.pitch(), c.roll(),
                c.offsetX(), c.offsetY(), c.offsetZ());
    }

    public static FreePlaceConfig fromFreePlaceCellData(FreePlaceCellData cell) {
        FreePlaceCellData c = cell != null ? cell : FreePlaceCellData.DEFAULT;
        return new FreePlaceConfig(
                c.modelId(), c.yaw(), c.pitch(), c.roll(),
                c.offsetX(), c.offsetY(), c.offsetZ());
    }

    public static StickerAttachmentPayload toStickerAttachment(StickerEntry entry) {
        Objects.requireNonNull(entry, "entry");
        WindowParams w = entry.window();
        DecalParams d = entry.decal();
        return new StickerAttachmentPayload(
                entry.id(),
                entry.mode() == StickerMode.DECAL
                        ? StickerAttachmentPayload.Kind.DECAL
                        : StickerAttachmentPayload.Kind.WINDOW,
                entry.facing(),
                entry.anchorCell(),
                new StickerAttachmentPayload.WindowParams(
                        w.frameColorRgb(), w.glassColorRgb(), w.glassAlpha(),
                        w.frameThickness(), w.cornerRadius(),
                        w.width(), w.height(), w.offsetU(), w.offsetV()),
                new StickerAttachmentPayload.DecalParams(
                        d.imageHash(), d.width(), d.height(), d.rotationDegrees(),
                        d.offsetU(), d.offsetV()),
                entry.revision());
    }

    public static StickerEntry fromStickerAttachment(StickerAttachmentPayload att) {
        Objects.requireNonNull(att, "att");
        StickerAttachmentPayload.WindowParams w = att.window();
        StickerAttachmentPayload.DecalParams d = att.decal();
        return new StickerEntry(
                att.id(),
                att.anchorCell(),
                att.faceDir(),
                att.kind() == StickerAttachmentPayload.Kind.DECAL ? StickerMode.DECAL : StickerMode.WINDOW,
                new WindowParams(
                        w.frameColorRgb(), w.glassColorRgb(), w.glassAlpha(),
                        w.frameThickness(), w.cornerRadius(),
                        w.width(), w.height(), w.offsetU(), w.offsetV()),
                new DecalParams(
                        d.imageHash(), d.width(), d.height(), d.rotationDegrees(),
                        d.offsetU(), d.offsetV()),
                att.revision());
    }

    public static ModelWorkbenchCellData toWorkbenchCellData(SceneConfig cfg) {
        return toWorkbenchCellData(cfg, false, List.of());
    }

    public static ModelWorkbenchCellData toWorkbenchCellData(
            SceneConfig cfg, boolean doorOpen, List<Cell> spawnedColliderOffsets) {
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        int limit = Math.min(c.roots().size(), ModelWorkbenchCellData.MAX_ROOTS);
        List<ModelWorkbenchCellData.WorkbenchNode> roots = limit == 0 ? List.of() : new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            roots.add(toWorkbenchNode(c.roots().get(i), 0));
        }
        return new ModelWorkbenchCellData(
                roots, c.version(), doorOpen,
                spawnedColliderOffsets == null ? List.of() : spawnedColliderOffsets);
    }

    public static SceneConfig fromWorkbenchCellData(ModelWorkbenchCellData cell) {
        ModelWorkbenchCellData c = cell != null ? cell : ModelWorkbenchCellData.EMPTY;
        int limit = Math.min(c.roots().size(), SceneConfig.MAX_ROOTS);
        List<Node> roots = limit == 0 ? List.of() : new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            roots.add(fromWorkbenchNode(c.roots().get(i), 0));
        }
        return new SceneConfig(roots, c.version() <= 5 ? SceneConfig.CURRENT_VERSION : c.version());
    }

    public static ModelWorkbenchCellData.WorkbenchNode toWorkbenchNode(Node node) {
        return toWorkbenchNode(Objects.requireNonNull(node, "node"), 0);
    }

    public static Node fromWorkbenchNode(ModelWorkbenchCellData.WorkbenchNode node) {
        return fromWorkbenchNode(Objects.requireNonNull(node, "node"), 0);
    }

    private static ModelWorkbenchCellData.WorkbenchNode toWorkbenchNode(Node n, int depth) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        int kfLim = Math.min(n.doorKeyframes().size(), CustomNetOps.MAX_WORKBENCH_KEYFRAMES);
        List<ModelWorkbenchCellData.DoorKeyframe> kfs = kfLim == 0 ? List.of() : new ArrayList<>(kfLim);
        for (int i = 0; i < kfLim; i++) {
            Keyframe kf = n.doorKeyframes().get(i);
            kfs.add(new ModelWorkbenchCellData.DoorKeyframe(
                    kf.time(), kf.posX(), kf.posY(), kf.posZ(), kf.rotX(), kf.rotY(), kf.rotZ()));
        }
        int cbLim = Math.min(n.collisionBoxes().size(), CustomNetOps.MAX_WORKBENCH_COLLISION_BOXES);
        List<ModelWorkbenchCellData.CollisionBox> cbs = cbLim == 0 ? List.of() : new ArrayList<>(cbLim);
        for (int i = 0; i < cbLim; i++) {
            CollisionBox cb = n.collisionBoxes().get(i);
            cbs.add(new ModelWorkbenchCellData.CollisionBox(
                    cb.id(), cb.name(),
                    cb.minX(), cb.minY(), cb.minZ(),
                    cb.maxX(), cb.maxY(), cb.maxZ(), cb.enabled()));
        }
        int dibLim = Math.min(n.doorInteractBoxes().size(), CustomNetOps.MAX_WORKBENCH_COLLISION_BOXES);
        List<ModelWorkbenchCellData.CollisionBox> dibs = dibLim == 0 ? List.of() : new ArrayList<>(dibLim);
        for (int i = 0; i < dibLim; i++) {
            CollisionBox cb = n.doorInteractBoxes().get(i);
            dibs.add(new ModelWorkbenchCellData.CollisionBox(
                    cb.id(), cb.name(),
                    cb.minX(), cb.minY(), cb.minZ(),
                    cb.maxX(), cb.maxY(), cb.maxZ(), cb.enabled()));
        }
        List<ModelWorkbenchCellData.WorkbenchNode> children;
        if (depth < Node.MAX_DEPTH && !n.children().isEmpty()) {
            int chLim = Math.min(n.children().size(), Node.MAX_CHILDREN);
            children = new ArrayList<>(chLim);
            for (int i = 0; i < chLim; i++) {
                children.add(toWorkbenchNode(n.children().get(i), depth + 1));
            }
        } else {
            children = List.of();
        }
        ModelWorkbenchCellData.NodeType cellNodeType = toZ0NodeType(n.nodeType());
        ModelWorkbenchCellData.DoorPreset cellPreset =
                (cellNodeType == ModelWorkbenchCellData.NodeType.DOOR && n.doorPreset() != null)
                        ? toZ0DoorPreset(n.doorPreset())
                        : null;
        ModelWorkbenchCellData.CouplerSpec cellCoupler =
                (cellNodeType == ModelWorkbenchCellData.NodeType.COUPLER && n.couplerSpec() != null)
                        ? toZ0CouplerSpec(n.couplerSpec())
                        : null;
        return new ModelWorkbenchCellData.WorkbenchNode(
                n.id(), n.name(), n.group(), n.visible(), n.locked(),
                n.posX(), n.posY(), n.posZ(),
                n.rotX(), n.rotY(), n.rotZ(),
                n.scaleX(), n.scaleY(), n.scaleZ(),
                n.pivotX(), n.pivotY(), n.pivotZ(),
                n.meshHash(), n.textureHash(), n.sourceFormat(),
                children,
                cellNodeType,
                n.doorDurationTicks(), kfs, cbs, dibs, cellPreset, toZ0RenderLayer(n.renderLayer()),
                cellCoupler, toZ0LampSpec(n.lampSpec()), n.glassOpacity());
    }

    private static Node fromWorkbenchNode(ModelWorkbenchCellData.WorkbenchNode n, int depth) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        if (depth >= Node.MAX_DEPTH && !n.children().isEmpty()) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        int kfLim = Math.min(n.doorKeyframes().size(), CustomNetOps.MAX_WORKBENCH_KEYFRAMES);
        List<Keyframe> kfs = kfLim == 0 ? List.of() : new ArrayList<>(kfLim);
        for (int i = 0; i < kfLim; i++) {
            ModelWorkbenchCellData.DoorKeyframe kf = n.doorKeyframes().get(i);
            kfs.add(new Keyframe(kf.time(), kf.posX(), kf.posY(), kf.posZ(), kf.rotX(), kf.rotY(), kf.rotZ()));
        }
        int cbLim = Math.min(n.collisionBoxes().size(), CustomNetOps.MAX_WORKBENCH_COLLISION_BOXES);
        List<CollisionBox> cbs = cbLim == 0 ? List.of() : new ArrayList<>(cbLim);
        for (int i = 0; i < cbLim; i++) {
            ModelWorkbenchCellData.CollisionBox cb = n.collisionBoxes().get(i);
            cbs.add(new CollisionBox(
                    cb.id(), cb.name(),
                    cb.minX(), cb.minY(), cb.minZ(),
                    cb.maxX(), cb.maxY(), cb.maxZ(), cb.enabled()));
        }
        int dibLim = Math.min(n.doorInteractBoxes().size(), CustomNetOps.MAX_WORKBENCH_COLLISION_BOXES);
        List<CollisionBox> dibs = dibLim == 0 ? List.of() : new ArrayList<>(dibLim);
        for (int i = 0; i < dibLim; i++) {
            ModelWorkbenchCellData.CollisionBox cb = n.doorInteractBoxes().get(i);
            dibs.add(new CollisionBox(
                    cb.id(), cb.name(),
                    cb.minX(), cb.minY(), cb.minZ(),
                    cb.maxX(), cb.maxY(), cb.maxZ(), cb.enabled()));
        }
        List<Node> children;
        if (!n.children().isEmpty()) {
            int chLim = Math.min(n.children().size(), Node.MAX_CHILDREN);
            children = new ArrayList<>(chLim);
            for (int i = 0; i < chLim; i++) {
                children.add(fromWorkbenchNode(n.children().get(i), depth + 1));
            }
        } else {
            children = List.of();
        }
        NodeType nodeType = fromZ0NodeType(n.nodeType());
        WorkbenchModels.DoorPreset doorPreset =
                (nodeType == NodeType.DOOR && n.doorPreset() != null)
                        ? fromZ0DoorPreset(n.doorPreset())
                        : null;
        WorkbenchModels.CouplerSpec couplerSpec =
                (nodeType == NodeType.COUPLER && n.couplerSpec() != null)
                        ? fromZ0CouplerSpec(n.couplerSpec())
                        : null;
        return new Node(
                n.id(), n.name(), n.group(), n.visible(), n.locked(),
                n.posX(), n.posY(), n.posZ(),
                n.rotX(), n.rotY(), n.rotZ(),
                n.scaleX(), n.scaleY(), n.scaleZ(),
                n.pivotX(), n.pivotY(), n.pivotZ(),
                n.meshHash(), n.textureHash(), n.sourceFormat(),
                children,
                nodeType,
                n.doorDurationTicks(), kfs, cbs, dibs, WorkbenchModels.AnchorTag.NONE, doorPreset,
                fromZ0RenderLayer(n.renderLayer()), couplerSpec, fromZ0LampSpec(n.lampSpec()), n.glassOpacity());
    }

    // -------------------------------------------------------------------------
    // Core Domain Binary Codecs (byte[] + DataInput/DataOutput stream overloads)
    // -------------------------------------------------------------------------

    public static byte[] encodePanel(PanelConfig cfg) {
        return encodeWith(out -> writePanel(out, cfg));
    }

    public static PanelConfig decodePanel(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readPanel);
    }

    public static void writePanel(DataOutput out, PanelConfig cfg) throws IOException {
        writePanelCell(out, toPanelCellData(cfg));
    }

    public static PanelConfig readPanel(DataInput in) throws IOException {
        return fromPanelCellData(readPanelCell(in));
    }

    public static byte[] encodePanelCell(FreePaintPanelCellData cell) {
        return encodeWith(out -> writePanelCell(out, cell));
    }

    public static FreePaintPanelCellData decodePanelCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readPanelCell);
    }

    public static void writePanelCell(DataOutput out, FreePaintPanelCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePaintPanelCellData.DEFAULT);
    }

    public static FreePaintPanelCellData readPanelCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return readPanelCellBody(in);
    }

    public static byte[] encodeRoof(RoofConfig cfg) {
        return encodeWith(out -> writeRoof(out, cfg));
    }

    public static RoofConfig decodeRoof(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readRoof);
    }

    public static void writeRoof(DataOutput out, RoofConfig cfg) throws IOException {
        writeRoofCell(out, toRoofCellData(cfg));
    }

    public static RoofConfig readRoof(DataInput in) throws IOException {
        return fromRoofCellData(readRoofCell(in));
    }

    public static byte[] encodeRoofCell(FreePaintRoofCellData cell) {
        return encodeWith(out -> writeRoofCell(out, cell));
    }

    public static FreePaintRoofCellData decodeRoofCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readRoofCell);
    }

    public static void writeRoofCell(DataOutput out, FreePaintRoofCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePaintRoofCellData.DEFAULT);
    }

    public static FreePaintRoofCellData readRoofCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return readRoofCellBody(in);
    }

    public static byte[] encodeOmni(OmniConfig cfg) {
        return encodeWith(out -> writeOmni(out, cfg));
    }

    public static OmniConfig decodeOmni(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readOmni);
    }

    public static void writeOmni(DataOutput out, OmniConfig cfg) throws IOException {
        writeOmniCell(out, toOmniCellData(cfg));
    }

    public static OmniConfig readOmni(DataInput in) throws IOException {
        return fromOmniCellData(readOmniCell(in));
    }

    public static byte[] encodeOmniCell(FreePaintOmniCellData cell) {
        return encodeWith(out -> writeOmniCell(out, cell));
    }

    public static FreePaintOmniCellData decodeOmniCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readOmniCell);
    }

    public static void writeOmniCell(DataOutput out, FreePaintOmniCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePaintOmniCellData.DEFAULT);
    }

    public static FreePaintOmniCellData readOmniCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return readOmniCellBody(in);
    }

    public static byte[] encodePreset(PaintPresetEntry entry) {
        return encodeWith(out -> writePreset(out, entry));
    }

    public static PaintPresetEntry decodePreset(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readPreset);
    }

    public static void writePreset(DataOutput out, PaintPresetEntry entry) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(entry, "entry");
        out.writeByte(VERSION_BINARY);
        out.writeByte(TAG_PAINT_PRESET);
        writeUtf(out, clampChars(entry.id(), CustomNetOps.MAX_PRESET_ID_LENGTH), UTF_SHORT_TEXT_BYTES);
        writeUtf(out, clampChars(entry.name(), CustomNetOps.MAX_PRESET_NAME_LENGTH), UTF_SHORT_TEXT_BYTES);
        int kind = entry.isOmni() ? 2 : (entry.isRoof() ? 1 : 0);
        out.writeByte(kind);
        if (kind == 2) {
            CellPayloadBinaryCodec.write(out, toOmniCellData(entry.omniConfig()));
        } else if (kind == 1) {
            CellPayloadBinaryCodec.write(out, toRoofCellData(entry.roofConfig()));
        } else {
            CellPayloadBinaryCodec.write(out, toPanelCellData(entry.panelConfig()));
        }
        writeUtf(out, clampChars(entry.authorName(), CustomNetOps.MAX_AUTHOR_NAME_LENGTH), UTF_SHORT_TEXT_BYTES);
        out.writeLong(entry.updatedAtEpochMs());
    }

    public static PaintPresetEntry readPreset(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        expectTag(in, TAG_PAINT_PRESET, "PaintPresetEntry");
        String id = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId");
        String name = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName");
        int kind = in.readUnsignedByte();
        if (kind == 2) {
            OmniConfig oc = fromOmniCellData(readOmniCellBody(in));
            String author = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_AUTHOR_NAME_LENGTH, "authorName");
            long ts = in.readLong();
            return PaintPresetEntry.ofOmni(id, name, oc, author, ts);
        }
        if (kind == 1) {
            RoofConfig rc = fromRoofCellData(readRoofCellBody(in));
            String author = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_AUTHOR_NAME_LENGTH, "authorName");
            long ts = in.readLong();
            return PaintPresetEntry.ofRoof(id, name, rc, author, ts);
        }
        PanelConfig pc = fromPanelCellData(readPanelCellBody(in));
        String author = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_AUTHOR_NAME_LENGTH, "authorName");
        long ts = in.readLong();
        return PaintPresetEntry.ofPanel(id, name, pc, author, ts);
    }

    public static byte[] encodeFreePlace(FreePlaceConfig cfg) {
        return encodeWith(out -> writeFreePlace(out, cfg));
    }

    public static FreePlaceConfig decodeFreePlace(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readFreePlace);
    }

    public static void writeFreePlace(DataOutput out, FreePlaceConfig cfg) throws IOException {
        writeFreePlaceCell(out, toFreePlaceCellData(cfg));
    }

    public static FreePlaceConfig readFreePlace(DataInput in) throws IOException {
        return fromFreePlaceCellData(readFreePlaceCell(in));
    }

    public static byte[] encodeFreePlaceCell(FreePlaceCellData cell) {
        return encodeWith(out -> writeFreePlaceCell(out, cell));
    }

    public static FreePlaceCellData decodeFreePlaceCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readFreePlaceCell);
    }

    public static void writeFreePlaceCell(DataOutput out, FreePlaceCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : FreePlaceCellData.DEFAULT);
    }

    public static FreePlaceCellData readFreePlaceCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return readFreePlaceCellBody(in);
    }

    public static byte[] encodeSticker(StickerEntry entry) {
        return encodeWith(out -> writeSticker(out, entry));
    }

    public static StickerEntry decodeSticker(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readSticker);
    }

    public static void writeSticker(DataOutput out, StickerEntry entry) throws IOException {
        writeStickerAttachment(out, toStickerAttachment(entry));
    }

    public static StickerEntry readSticker(DataInput in) throws IOException {
        return fromStickerAttachment(readStickerAttachment(in));
    }

    public static byte[] encodeStickerAttachment(StickerAttachmentPayload att) {
        return encodeWith(out -> writeStickerAttachment(out, att));
    }

    public static StickerAttachmentPayload decodeStickerAttachment(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readStickerAttachment);
    }

    public static void writeStickerAttachment(DataOutput out, StickerAttachmentPayload att) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(att, "att");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.writeAttachment(out, att);
    }

    public static StickerAttachmentPayload readStickerAttachment(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return readStickerAttachmentBody(in);
    }

    /** Safety cap on uncompressed binary workbench size when decoding GZIP-packed NBT payloads (16 MiB). */
    public static final int MAX_WORKBENCH_GZIP_UNCOMPRESSED_BYTES = 16 * 1024 * 1024;

    /**
     * Weighted node + box + keyframe threshold above which platform NBT codecs automatically
     * switch from verbose {@code wb_roots} NBT to GZIP-compressed binary {@code wb_gz} so no
     * BlockEntity chunk update tag or copied-item stack can ever approach Minecraft's 2 MiB
     * {@code NbtAccounter} limit.
     */
    public static final int COMPACT_WORKBENCH_NBT_THRESHOLD = 64;

    public static byte[] encodeWorkbench(SceneConfig cfg) {
        return encodeWith(out -> writeWorkbench(out, cfg));
    }

    public static SceneConfig decodeWorkbench(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readWorkbench);
    }

    /**
     * Encodes a {@link SceneConfig} using the lossless Z0 binary layout compressed with GZIP.
     * Shrinks multi-thousand-node workbench scenes by ~50x-100x compared to nested NBT compounds.
     */
    public static byte[] encodeWorkbenchGzip(SceneConfig cfg) {
        byte[] raw = encodeWorkbench(cfg);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(raw.length, 4096));
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(raw);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to GZIP-encode workbench scene", e);
        }
        return baos.toByteArray();
    }

    /**
     * Decodes a GZIP-compressed binary {@link SceneConfig} produced by {@link #encodeWorkbenchGzip},
     * enforcing both {@link #MAX_WORKBENCH_GZIP_UNCOMPRESSED_BYTES} and strict tree depth/count bounds.
     */
    public static SceneConfig decodeWorkbenchGzip(byte[] compressed) {
        requireNonEmpty(compressed, "compressed");
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(Math.max(compressed.length * 4, 256), 65536));
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = gz.read(buf)) >= 0) {
                total += n;
                if (total > MAX_WORKBENCH_GZIP_UNCOMPRESSED_BYTES) {
                    throw new IllegalArgumentException(
                            "GZIP workbench payload exceeds max uncompressed size "
                                    + MAX_WORKBENCH_GZIP_UNCOMPRESSED_BYTES);
                }
                out.write(buf, 0, n);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Malformed GZIP workbench payload: " + e.getMessage(), e);
        }
        return decodeWorkbench(out.toByteArray());
    }

    /**
     * Returns {@code true} when {@code cfg} has enough nodes, collision/interact boxes, or keyframes
     * that verbose NBT would be bloated and compact GZIP binary NBT ({@code wb_gz}) should be used.
     */
    public static boolean shouldUseCompactWorkbenchNbt(SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        int[] score = {0};
        accumulateNbtComplexity(cfg.roots(), 0, score, COMPACT_WORKBENCH_NBT_THRESHOLD);
        return score[0] >= COMPACT_WORKBENCH_NBT_THRESHOLD;
    }

    private static void accumulateNbtComplexity(List<Node> nodes, int depth, int[] score, int cap) {
        if (nodes == null || nodes.isEmpty() || depth > Node.MAX_DEPTH || score[0] >= cap) return;
        for (Node n : nodes) {
            score[0] += 1 + n.collisionBoxes().size() + n.doorInteractBoxes().size() + n.doorKeyframes().size();
            if (score[0] >= cap) return;
            accumulateNbtComplexity(n.children(), depth + 1, score, cap);
            if (score[0] >= cap) return;
        }
    }

    public static void writeWorkbench(DataOutput out, SceneConfig cfg) throws IOException {
        writeWorkbenchCell(out, toWorkbenchCellData(cfg));
    }

    public static SceneConfig readWorkbench(DataInput in) throws IOException {
        return fromWorkbenchCellData(readWorkbenchCell(in));
    }

    public static byte[] encodeWorkbenchCell(ModelWorkbenchCellData cell) {
        return encodeWith(out -> writeWorkbenchCell(out, cell));
    }

    public static ModelWorkbenchCellData decodeWorkbenchCell(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readWorkbenchCell);
    }

    public static void writeWorkbenchCell(DataOutput out, ModelWorkbenchCellData cell) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, cell != null ? cell : ModelWorkbenchCellData.EMPTY);
    }

    public static ModelWorkbenchCellData readWorkbenchCell(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return readWorkbenchCellBody(in);
    }

    /**
     * Writes a single {@link Node} tree using the exact Z0 {@link CellPayloadBinaryCodec} layout,
     * stopping child emission at {@code depth == Node.MAX_DEPTH}.
     */
    public static void writeNode(DataOutput out, Node node, int depth) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(node, "node");
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        writeWorkbenchNodeBody(out, toWorkbenchNode(node, depth), depth);
    }

    /**
     * Reads a single {@link Node} tree with strict recursion guard ({@code [P1-33]}):
     * immediately throws {@link IllegalArgumentException} if {@code depth > Node.MAX_DEPTH}
     * or {@code depth >= Node.MAX_DEPTH && childCount > 0} before allocating or recursing.
     */
    public static Node readNode(DataInput in, int depth) throws IOException {
        Objects.requireNonNull(in, "in");
        return fromWorkbenchNode(readWorkbenchNodeBody(in, depth), depth);
    }

    public static byte[] encodeWorkbenchCollider(WorkbenchColliderCellData collider) {
        return encodeWith(out -> writeWorkbenchCollider(out, collider));
    }

    public static WorkbenchColliderCellData decodeWorkbenchCollider(byte[] data) {
        return decodeWith(data, CustomBinaryCodec::readWorkbenchCollider);
    }

    public static void writeWorkbenchCollider(DataOutput out, WorkbenchColliderCellData collider) throws IOException {
        Objects.requireNonNull(out, "out");
        out.writeByte(VERSION_BINARY);
        CellPayloadBinaryCodec.write(out, collider != null ? collider : WorkbenchColliderCellData.EMPTY);
    }

    public static WorkbenchColliderCellData readWorkbenchCollider(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        expectVersion(in);
        return readWorkbenchColliderBody(in);
    }

    // -------------------------------------------------------------------------
    // Direct Z0 CellPayload / AttachmentPayload pass-through (zero SNBT)
    // -------------------------------------------------------------------------

    public static void writeCellPayload(DataOutput out, CellPayload payload) throws IOException {
        CellPayloadBinaryCodec.write(out, payload);
    }

    public static CellPayload readCellPayload(DataInput in) throws IOException {
        return CellPayloadBinaryCodec.read(in);
    }

    public static void writeAttachmentPayload(DataOutput out, AttachmentPayload payload) throws IOException {
        CellPayloadBinaryCodec.writeAttachment(out, payload);
    }

    public static AttachmentPayload readAttachmentPayload(DataInput in) throws IOException {
        return CellPayloadBinaryCodec.readAttachment(in);
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 1: FreePaint (10 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodePaintApplyPanel(PaintApplyPanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writePanel(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintApplyPanelMsg decodePaintApplyPanel(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            PanelConfig cfg = readPanel(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintApplyPanelMsg(pos, cfg, blobs);
        });
    }

    public static byte[] encodePaintApplyRoof(PaintApplyRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writeRoof(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintApplyRoofMsg decodePaintApplyRoof(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            RoofConfig cfg = readRoof(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintApplyRoofMsg(pos, cfg, blobs);
        });
    }

    public static byte[] encodePaintPresetSavePanel(PaintPresetSavePanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES);
            writeUtf(out, msg.presetName(), UTF_SHORT_TEXT_BYTES);
            writePanel(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintPresetSavePanelMsg decodePaintPresetSavePanel(byte[] data) {
        return decodeWith(data, in -> {
            String pid = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId");
            String pname = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName");
            PanelConfig cfg = readPanel(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintPresetSavePanelMsg(pid, pname, cfg, blobs);
        });
    }

    public static byte[] encodePaintPresetSaveRoof(PaintPresetSaveRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES);
            writeUtf(out, msg.presetName(), UTF_SHORT_TEXT_BYTES);
            writeRoof(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintPresetSaveRoofMsg decodePaintPresetSaveRoof(byte[] data) {
        return decodeWith(data, in -> {
            String pid = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId");
            String pname = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName");
            RoofConfig cfg = readRoof(in);
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new PaintPresetSaveRoofMsg(pid, pname, cfg, blobs);
        });
    }

    public static byte[] encodePaintPresetDelete(PaintPresetDeleteMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES));
    }

    public static PaintPresetDeleteMsg decodePaintPresetDelete(byte[] data) {
        return decodeWith(data, in -> new PaintPresetDeleteMsg(
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId")));
    }

    /** A full hash list can exceed the 1 MiB frame limit. Send presets once, then hash-only deltas. */
    public static void encodePaintManifestPages(long version, List<String> hashes, List<PaintPresetEntry> presets,
                                                BiConsumer<PacketId, byte[]> sink) {
        int page = CustomNetOps.MAX_DELTA_HASHES;
        int first = Math.min(hashes.size(), page);
        sink.accept(CustomNetOps.PAINT_MANIFEST_S2C, encodePaintManifest(new PaintManifestMsg(
                version, Set.copyOf(hashes.subList(0, first)), presets)));
        for (int i = first; i < hashes.size(); i += page) {
            var delta = new PaintManifestDeltaMsg(version, hashes.subList(i, Math.min(i + page, hashes.size())),
                    List.of(), List.of(), List.of());
            sink.accept(CustomNetOps.PAINT_MANIFEST_DELTA_S2C, encodePaintManifestDelta(delta));
        }
    }

    public static byte[] encodePaintManifest(PaintManifestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeLong(msg.manifestVersion());
            int hc = Math.min(msg.activeHashes().size(), CustomNetOps.MAX_MANIFEST_HASHES);
            out.writeInt(hc);
            int hw = 0;
            for (String h : msg.activeHashes()) {
                if (hw++ >= hc) break;
                writeUtf(out, h, UTF_HASH_BYTES);
            }
            int pc = Math.min(msg.presets().size(), CustomNetOps.MAX_MANIFEST_PRESETS);
            out.writeInt(pc);
            for (int i = 0; i < pc; i++) {
                writePreset(out, msg.presets().get(i));
            }
        });
    }

    public static PaintManifestMsg decodePaintManifest(byte[] data) {
        return decodeWith(data, in -> {
            long ver = in.readLong();
            int hc = readCount(in, CustomNetOps.MAX_MANIFEST_HASHES, "PaintManifest activeHashes");
            Set<String> hashes = hc == 0 ? Set.of() : new LinkedHashSet<>(Math.min(hc, MAX_PREALLOC_MEDIUM));
            for (int i = 0; i < hc; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "manifestHash");
                if (AssetHash.isValidHex(h)) {
                    hashes.add(h);
                }
            }
            int pc = readCount(in, CustomNetOps.MAX_MANIFEST_PRESETS, "PaintManifest presets");
            List<PaintPresetEntry> presets = pc == 0 ? List.of() : new ArrayList<>(Math.min(pc, MAX_PREALLOC_SMALL));
            for (int i = 0; i < pc; i++) {
                presets.add(readPreset(in));
            }
            return new PaintManifestMsg(ver, hashes, presets);
        });
    }

    public static byte[] encodePaintManifestDelta(PaintManifestDeltaMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeLong(msg.manifestVersion());
            writeStringList(out, msg.addedHashes(), CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES);
            writeStringList(out, msg.removedHashes(), CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES);
            int pc = Math.min(msg.upsertedPresets().size(), CustomNetOps.MAX_DELTA_PRESETS);
            out.writeInt(pc);
            for (int i = 0; i < pc; i++) {
                writePreset(out, msg.upsertedPresets().get(i));
            }
            writeStringList(out, msg.removedPresetIds(), CustomNetOps.MAX_DELTA_PRESETS, UTF_SHORT_TEXT_BYTES);
        });
    }

    public static PaintManifestDeltaMsg decodePaintManifestDelta(byte[] data) {
        return decodeWith(data, in -> {
            long ver = in.readLong();
            List<String> added = readStringList(
                    in, CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "addedHashes");
            List<String> removed = readStringList(
                    in, CustomNetOps.MAX_DELTA_HASHES, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "removedHashes");
            int pc = readCount(in, CustomNetOps.MAX_DELTA_PRESETS, "PaintManifestDelta upsertedPresets");
            List<PaintPresetEntry> upserted = pc == 0 ? List.of() : new ArrayList<>(Math.min(pc, MAX_PREALLOC_SMALL));
            for (int i = 0; i < pc; i++) {
                upserted.add(readPreset(in));
            }
            List<String> remIds = readStringList(
                    in, CustomNetOps.MAX_DELTA_PRESETS, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "removedPresetIds");
            return new PaintManifestDeltaMsg(ver, added, removed, upserted, remIds);
        });
    }

    public static byte[] encodePaintSyncAck(PaintSyncAckMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeLong(msg.manifestVersion());
            writeStringList(out, msg.missingHashes(), CustomNetOps.MAX_BATCH_REQUEST, UTF_HASH_BYTES);
        });
    }

    public static PaintSyncAckMsg decodePaintSyncAck(byte[] data) {
        return decodeWith(data, in -> {
            long ver = in.readLong();
            int count = readCount(in, CustomNetOps.MAX_BATCH_REQUEST, "PaintSyncAck missingHashes");
            List<String> list = count == 0 ? List.of() : new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "missingHash");
                if (AssetHash.isValidHex(h)) {
                    list.add(h);
                }
            }
            return new PaintSyncAckMsg(ver, list);
        });
    }

    public static byte[] encodePaintBatchRequest(PaintBatchRequestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeStringList(out, msg.hashes(), CustomNetOps.MAX_BATCH_REQUEST, UTF_HASH_BYTES));
    }

    public static PaintBatchRequestMsg decodePaintBatchRequest(byte[] data) {
        return decodeWith(data, in -> {
            int count = readCount(in, CustomNetOps.MAX_BATCH_REQUEST, "PaintBatchRequest hashes");
            List<String> list = count == 0 ? List.of() : new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "requestHash");
                if (AssetHash.isValidHex(h)) {
                    list.add(h);
                }
            }
            return new PaintBatchRequestMsg(list);
        });
    }

    public static byte[] encodePaintBatchData(PaintBatchDataMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeInlineBlobs(out, msg.blobs(), CustomNetOps.MAX_BATCH_REQUEST));
    }

    public static PaintBatchDataMsg decodePaintBatchData(byte[] data) {
        return decodeWith(data, in -> new PaintBatchDataMsg(readInlineBlobs(in, CustomNetOps.MAX_BATCH_REQUEST)));
    }

    public static byte[] encodePaintMissing(PaintMissingMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            out.writeBoolean(msg.requestRecovery());
            writeStringList(out, msg.missingHashes(), CustomNetOps.MAX_BATCH_REQUEST, UTF_HASH_BYTES);
        });
    }

    public static PaintMissingMsg decodePaintMissing(byte[] data) {
        return decodeWith(data, in -> {
            boolean requestRecovery = in.readBoolean();
            int count = readCount(in, CustomNetOps.MAX_BATCH_REQUEST, "PaintMissing hashes");
            List<String> list = count == 0 ? List.of() : new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                String h = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "missingHash");
                if (AssetHash.isValidHex(h)) {
                    list.add(h);
                }
            }
            return new PaintMissingMsg(list, requestRecovery);
        });
    }

    public static byte[] encodePaintRestore(PaintRestoreMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidPaintBlobSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Paint restore PNG size out of bounds (1.." + CustomNetOps.MAX_PAINT_PNG_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_HASH_BYTES);
            writeBytes(out, bytes, CustomNetOps.MAX_PAINT_PNG_BYTES, "PaintRestore");
        });
    }

    public static PaintRestoreMsg decodePaintRestore(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "paintRestoreHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_PAINT_PNG_BYTES, "PaintRestore");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty PaintRestore payload");
            }
            return new PaintRestoreMsg(hash, png);
        });
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 2: FreeSticker (6 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodeStickerUpsert(StickerUpsertMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeSticker(out, msg.entry()));
    }

    public static StickerUpsertMsg decodeStickerUpsert(byte[] data) {
        return decodeWith(data, in -> new StickerUpsertMsg(readSticker(in)));
    }

    public static byte[] encodeStickerRemove(StickerRemoveMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            out.writeByte(msg.facing().ordinal());
        });
    }

    public static StickerRemoveMsg decodeStickerRemove(byte[] data) {
        return decodeWith(data, in -> new StickerRemoveMsg(readCell(in), readEnum(in, Face.values(), "Face")));
    }

    public static byte[] encodeStickerChunkSync(StickerChunkSyncMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.dimensionId(), UTF_SHORT_TEXT_BYTES);
            out.writeInt(msg.chunkX());
            out.writeInt(msg.chunkZ());
            out.writeLong(msg.revision());
            int count = Math.min(msg.entries().size(), CustomNetOps.MAX_STICKERS_PER_CHUNK);
            out.writeInt(count);
            for (int i = 0; i < count; i++) {
                writeSticker(out, msg.entries().get(i));
            }
        });
    }

    public static StickerChunkSyncMsg decodeStickerChunkSync(byte[] data) {
        return decodeWith(data, in -> {
            String dim = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_DIMENSION_ID_LENGTH, "dimensionId");
            int cx = in.readInt();
            int cz = in.readInt();
            long revision = in.readLong();
            int count = readCount(in, CustomNetOps.MAX_STICKERS_PER_CHUNK, "StickerChunkSync entries");
            List<StickerEntry> entries = count == 0 ? List.of() : new ArrayList<>(Math.min(count, MAX_PREALLOC_SMALL));
            for (int i = 0; i < count; i++) {
                entries.add(readSticker(in));
            }
            return new StickerChunkSyncMsg(dim, cx, cz, revision, entries);
        });
    }

    public static byte[] encodeStickerImageUpload(StickerImageUploadMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidStickerWireSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Sticker image size out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> writeBytes(out, bytes, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageUpload"));
    }

    public static StickerImageUploadMsg decodeStickerImageUpload(byte[] data) {
        return decodeWith(data, in -> {
            byte[] png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageUpload");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty StickerImageUpload payload");
            }
            return new StickerImageUploadMsg(png);
        });
    }

    public static byte[] encodeStickerImageRequest(StickerImageRequestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.hash(), UTF_STICKER_HASH_BYTES));
    }

    public static StickerImageRequestMsg decodeStickerImageRequest(byte[] data) {
        return decodeWith(data, in -> new StickerImageRequestMsg(
                readUtf(in, UTF_STICKER_HASH_BYTES, CustomNetOps.MAX_STICKER_HASH_LENGTH, "stickerImageHash")));
    }

    public static byte[] encodeStickerImageSync(StickerImageSyncMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidStickerWireSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Sticker image size out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_STICKER_HASH_BYTES);
            writeBytes(out, bytes, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageSync");
        });
    }

    public static StickerImageSyncMsg decodeStickerImageSync(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_STICKER_HASH_BYTES, CustomNetOps.MAX_STICKER_HASH_LENGTH, "stickerImageHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageSync");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty StickerImageSync payload");
            }
            return new StickerImageSyncMsg(hash, png);
        });
    }

    public static byte[] encodeStickerImageMissing(StickerImageMissingMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.hash(), UTF_HASH_BYTES));
    }

    public static StickerImageMissingMsg decodeStickerImageMissing(byte[] data) {
        return decodeWith(data, in -> new StickerImageMissingMsg(
                readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "stickerMissingHash")));
    }

    public static byte[] encodeStickerImageRestore(StickerImageRestoreMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] bytes = msg.pngBytes();
        if (!CustomNetOps.isValidStickerWireSize(bytes.length)) {
            throw new IllegalArgumentException(
                    "Sticker restore image size out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + bytes.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_HASH_BYTES);
            writeBytes(out, bytes, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageRestore");
        });
    }

    public static StickerImageRestoreMsg decodeStickerImageRestore(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "stickerRestoreHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "StickerImageRestore");
            if (png.length == 0) {
                throw new IllegalArgumentException("Empty StickerImageRestore payload");
            }
            return new StickerImageRestoreMsg(hash, png);
        });
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 3: FreePlace (2 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodeFreePlacePlace(FreePlacePlaceMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.placePos());
            out.writeByte(msg.hand().ordinal());
            writeFreePlace(out, msg.config());
        });
    }

    public static FreePlacePlaceMsg decodeFreePlacePlace(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            HandSlot hand = HandSlot.fromOrdinal(in.readUnsignedByte());
            FreePlaceConfig cfg = readFreePlace(in);
            return new FreePlacePlaceMsg(pos, hand, cfg);
        });
    }

    public static byte[] encodeFreePlaceUpdate(FreePlaceUpdateMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writeFreePlace(out, msg.config());
        });
    }

    public static FreePlaceUpdateMsg decodeFreePlaceUpdate(byte[] data) {
        return decodeWith(data, in -> new FreePlaceUpdateMsg(readCell(in), readFreePlace(in)));
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 4: ModelWorkbench & Asset Chunks (4 ops)
    // -------------------------------------------------------------------------

    public static byte[] encodeWorkbenchApply(WorkbenchApplyMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            SceneConfig cfg = msg.config() != null ? msg.config() : SceneConfig.EMPTY;
            writeWorkbench(out, cfg);
            // Per-root transient AnchorTag metadata (only sent on editor save -> server split).
            List<Node> roots = cfg.roots();
            out.writeInt(roots.size());
            for (Node r : roots) {
                WorkbenchModels.AnchorTag tag = r.anchorTag();
                out.writeBoolean(tag.enabled());
                if (tag.enabled()) {
                    out.writeInt(tag.offsetX());
                    out.writeInt(tag.offsetY());
                    out.writeInt(tag.offsetZ());
                    out.writeByte(tag.facing().ordinal());
                    out.writeBoolean(tag.topHalf());
                }
            }
        });
    }

    public static WorkbenchApplyMsg decodeWorkbenchApply(byte[] data) {
        return decodeWith(data, in -> {
            Cell pos = readCell(in);
            SceneConfig cfg = readWorkbench(in);
            int tagCount = readCount(in, SceneConfig.MAX_ROOTS, "WorkbenchApply anchorTags");
            if (tagCount > 0 && tagCount == cfg.roots().size()) {
                List<Node> nextRoots = new ArrayList<>(tagCount);
                Face[] faces = Face.values();
                boolean anyTagged = false;
                for (int i = 0; i < tagCount; i++) {
                    boolean enabled = in.readBoolean();
                    Node r = cfg.roots().get(i);
                    if (enabled) {
                        int ox = in.readInt();
                        int oy = in.readInt();
                        int oz = in.readInt();
                        int fOrd = in.readUnsignedByte();
                        Face facing = fOrd < faces.length ? faces[fOrd] : Face.NORTH;
                        boolean topHalf = in.readBoolean();
                        nextRoots.add(r.withAnchorTag(new WorkbenchModels.AnchorTag(true, ox, oy, oz, facing, topHalf)));
                        anyTagged = true;
                    } else {
                        nextRoots.add(r);
                    }
                }
                if (anyTagged) {
                    cfg = new SceneConfig(nextRoots, cfg.version());
                }
            }
            return new WorkbenchApplyMsg(pos, cfg);
        });
    }

    public static byte[] encodeAssetChunkUpload(AssetChunkUploadMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] chunk = msg.data();
        if (!CustomNetOps.isValidChunkHeader(msg.chunkIndex(), msg.totalChunks(), chunk.length)) {
            throw new IllegalArgumentException("Invalid AssetChunkUpload header: index=" + msg.chunkIndex()
                    + ", total=" + msg.totalChunks() + ", len=" + chunk.length);
        }
        return encodeWith(out -> {
            out.writeByte(msg.kind().ordinal());
            writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES);
            out.writeInt(msg.chunkIndex());
            out.writeInt(msg.totalChunks());
            writeBytes(out, chunk, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkUpload");
        });
    }

    public static AssetChunkUploadMsg decodeAssetChunkUpload(byte[] data) {
        return decodeWith(data, in -> {
            AssetKind kind = readEnum(in, AssetKind.values(), "AssetKind");
            String hash = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash");
            int idx = in.readInt();
            int total = in.readInt();
            if (total < 1 || total > CustomNetOps.MAX_CHUNKS || idx < 0 || idx >= total) {
                throw new IllegalArgumentException(
                        "AssetChunkUpload indices out of bounds: index=" + idx + ", total=" + total);
            }
            byte[] chunk = readBytes(in, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkUpload");
            if (chunk.length == 0) {
                throw new IllegalArgumentException("Empty AssetChunkUpload slice");
            }
            return new AssetChunkUploadMsg(kind, hash, idx, total, chunk);
        });
    }

    public static byte[] encodeAssetChunkDownload(AssetChunkDownloadMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] chunk = msg.data();
        if (!CustomNetOps.isValidChunkHeader(msg.chunkIndex(), msg.totalChunks(), chunk.length)) {
            throw new IllegalArgumentException("Invalid AssetChunkDownload header: index=" + msg.chunkIndex()
                    + ", total=" + msg.totalChunks() + ", len=" + chunk.length);
        }
        return encodeWith(out -> {
            writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES);
            out.writeInt(msg.chunkIndex());
            out.writeInt(msg.totalChunks());
            writeBytes(out, chunk, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkDownload");
        });
    }

    public static AssetChunkDownloadMsg decodeAssetChunkDownload(byte[] data) {
        return decodeWith(data, in -> {
            String hash = readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash");
            int idx = in.readInt();
            int total = in.readInt();
            if (total < 1 || total > CustomNetOps.MAX_CHUNKS || idx < 0 || idx >= total) {
                throw new IllegalArgumentException(
                        "AssetChunkDownload indices out of bounds: index=" + idx + ", total=" + total);
            }
            byte[] chunk = readBytes(in, CustomNetOps.MAX_CHUNK_WIRE_BYTES, "AssetChunkDownload");
            if (chunk.length == 0) {
                throw new IllegalArgumentException("Empty AssetChunkDownload slice");
            }
            return new AssetChunkDownloadMsg(hash, idx, total, chunk);
        });
    }

    public static byte[] encodeAssetStored(CustomNetOps.AssetStoredMsg msg) {
        return encodeWith(out -> {
            out.writeByte(msg.kind().ordinal());
            writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES);
        });
    }

    public static CustomNetOps.AssetStoredMsg decodeAssetStored(byte[] data) {
        return decodeWith(data, in -> new CustomNetOps.AssetStoredMsg(
                readEnum(in, AssetKind.values(), "AssetKind"),
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash")));
    }

    public static byte[] encodeAssetRequest(AssetRequestMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> writeUtf(out, msg.hash(), UTF_SHORT_TEXT_BYTES));
    }

    public static AssetRequestMsg decodeAssetRequest(byte[] data) {
        return decodeWith(data, in -> new AssetRequestMsg(
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_ASSET_HASH_LENGTH, "assetHash")));
    }

    // -------------------------------------------------------------------------
    // Typed Packet Message Codecs — Group 5: Moving-Carriage Custom Ops (Dir #6)
    // -------------------------------------------------------------------------

    public static byte[] encodeCarriagePaintApply(CarriagePaintApplyMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            out.writeBoolean(msg.roof());
            if (msg.roof()) {
                writeRoof(out, msg.roofConfig());
            } else {
                writePanel(out, msg.panelConfig());
            }
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyMsg decodeCarriagePaintApply(byte[] data) {
        return decodeWith(data, in -> {
            UUID carriageId = readUuid(in);
            Cell cell = readCell(in);
            boolean roof = in.readBoolean();
            PanelConfig panel = roof ? null : readPanel(in);
            RoofConfig roofCfg = roof ? readRoof(in) : null;
            Map<String, byte[]> blobs = readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS);
            return new CarriagePaintApplyMsg(carriageId, cell, roof, panel, roofCfg, blobs);
        });
    }

    public static byte[] encodeCarriagePaintApplyPanel(CarriagePaintApplyPanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writePanel(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyPanelMsg decodeCarriagePaintApplyPanel(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintApplyPanelMsg(
                readUuid(in), readCell(in), readPanel(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintApplyRoof(CarriagePaintApplyRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeRoof(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyRoofMsg decodeCarriagePaintApplyRoof(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintApplyRoofMsg(
                readUuid(in), readCell(in), readRoof(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintSyncPanel(CarriagePaintSyncPanelMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writePanel(out, msg.config());
        });
    }

    public static CarriagePaintSyncPanelMsg decodeCarriagePaintSyncPanel(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintSyncPanelMsg(readUuid(in), readCell(in), readPanel(in)));
    }

    public static byte[] encodeCarriagePaintSyncRoof(CarriagePaintSyncRoofMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeRoof(out, msg.config());
        });
    }

    public static CarriagePaintSyncRoofMsg decodeCarriagePaintSyncRoof(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintSyncRoofMsg(readUuid(in), readCell(in), readRoof(in)));
    }

    public static byte[] encodePaintApplyOmni(PaintApplyOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeCell(out, msg.pos());
            writeOmni(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintApplyOmniMsg decodePaintApplyOmni(byte[] data) {
        return decodeWith(data, in -> new PaintApplyOmniMsg(
                readCell(in), readOmni(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodePaintPresetSaveOmni(PaintPresetSaveOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUtf(out, msg.presetId(), UTF_SHORT_TEXT_BYTES);
            writeUtf(out, msg.presetName(), UTF_SHORT_TEXT_BYTES);
            writeOmni(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static PaintPresetSaveOmniMsg decodePaintPresetSaveOmni(byte[] data) {
        return decodeWith(data, in -> new PaintPresetSaveOmniMsg(
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_ID_LENGTH, "presetId"),
                readUtf(in, UTF_SHORT_TEXT_BYTES, CustomNetOps.MAX_PRESET_NAME_LENGTH, "presetName"),
                readOmni(in),
                readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintApplyOmni(CarriagePaintApplyOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeOmni(out, msg.config());
            writeInlineBlobs(out, msg.newBlobs(), CustomNetOps.MAX_INLINE_BLOBS);
        });
    }

    public static CarriagePaintApplyOmniMsg decodeCarriagePaintApplyOmni(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintApplyOmniMsg(
                readUuid(in), readCell(in), readOmni(in), readInlineBlobs(in, CustomNetOps.MAX_INLINE_BLOBS)));
    }

    public static byte[] encodeCarriagePaintSyncOmni(CarriagePaintSyncOmniMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeOmni(out, msg.config());
        });
    }

    public static CarriagePaintSyncOmniMsg decodeCarriagePaintSyncOmni(byte[] data) {
        return decodeWith(data, in -> new CarriagePaintSyncOmniMsg(readUuid(in), readCell(in), readOmni(in)));
    }

    public static byte[] encodeCarriageStickerUpsert(CarriageStickerUpsertMsg msg) {
        Objects.requireNonNull(msg, "msg");
        byte[] png = msg.optionalDecalPng();
        if (png != null && !CustomNetOps.isValidStickerWireSize(png.length)) {
            throw new IllegalArgumentException(
                    "Carriage sticker decal PNG out of bounds (1.." + CustomNetOps.MAX_STICKER_WIRE_BYTES + "): " + png.length);
        }
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeSticker(out, msg.entry());
            if (png != null && png.length > 0) {
                out.writeBoolean(true);
                writeBytes(out, png, CustomNetOps.MAX_STICKER_WIRE_BYTES, "CarriageStickerDecalPng");
            } else {
                out.writeBoolean(false);
            }
        });
    }

    public static CarriageStickerUpsertMsg decodeCarriageStickerUpsert(byte[] data) {
        return decodeWith(data, in -> {
            UUID carriageId = readUuid(in);
            StickerEntry entry = readSticker(in);
            boolean hasPng = in.readBoolean();
            byte[] png = null;
            if (hasPng) {
                png = readBytes(in, CustomNetOps.MAX_STICKER_WIRE_BYTES, "CarriageStickerDecalPng");
                if (png.length == 0) {
                    throw new IllegalArgumentException("Empty CarriageStickerUpsert decal PNG");
                }
            }
            return new CarriageStickerUpsertMsg(carriageId, entry, png);
        });
    }

    public static byte[] encodeCarriageStickerRemove(CarriageStickerRemoveMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            out.writeByte(msg.facing().ordinal());
        });
    }

    public static CarriageStickerRemoveMsg decodeCarriageStickerRemove(byte[] data) {
        return decodeWith(data, in -> new CarriageStickerRemoveMsg(
                readUuid(in), readCell(in), readEnum(in, Face.values(), "Face")));
    }

    public static byte[] encodeCarriageWorkbenchApply(CarriageWorkbenchApplyMsg msg) {
        Objects.requireNonNull(msg, "msg");
        return encodeWith(out -> {
            writeUuid(out, msg.carriageId());
            writeCell(out, msg.localCell());
            writeWorkbench(out, msg.config());
        });
    }

    public static CarriageWorkbenchApplyMsg decodeCarriageWorkbenchApply(byte[] data) {
        return decodeWith(data, in -> new CarriageWorkbenchApplyMsg(readUuid(in), readCell(in), readWorkbench(in)));
    }

    // -------------------------------------------------------------------------
    // Z0-layout body readers (byte-for-byte compatible with CellPayloadBinaryCodec,
    // throwing IllegalArgumentException on any depth/bounds/tag/ordinal violation)
    // -------------------------------------------------------------------------

    private static FreePaintPanelCellData readPanelCellBody(DataInput in) throws IOException {
        expectTag(in, CellPayload.TAG_FREE_PAINT_PANEL, "FreePaintPanelCellData");
        String front = readUtf(in, UTF_HASH_BYTES);
        String back = readUtf(in, UTF_HASH_BYTES);
        FreePaintPanelCellData.Resolution res =
                readEnum(in, FreePaintPanelCellData.Resolution.values(), "Resolution");
        FreePaintPanelCellData.BackMode backMode =
                readEnum(in, FreePaintPanelCellData.BackMode.values(), "BackMode");
        FreePaintPanelCellData.SideMode sideMode =
                readEnum(in, FreePaintPanelCellData.SideMode.values(), "SideMode");
        String top = readUtf(in, UTF_HASH_BYTES);
        String bottom = readUtf(in, UTF_HASH_BYTES);
        String left = readUtf(in, UTF_HASH_BYTES);
        String right = readUtf(in, UTF_HASH_BYTES);
        float thickness = in.readFloat();
        float depthOffset = in.readFloat();
        int edgeColor = in.readInt();
        String presetId = readUtf(in, UTF_SHORT_TEXT_BYTES);
        String presetName = readUtf(in, UTF_SHORT_TEXT_BYTES);
        return new FreePaintPanelCellData(
                front, back, res, backMode, sideMode,
                top, bottom, left, right,
                thickness, depthOffset, edgeColor, presetId, presetName);
    }

    private static FreePaintRoofCellData readRoofCellBody(DataInput in) throws IOException {
        expectTag(in, CellPayload.TAG_FREE_PAINT_ROOF, "FreePaintRoofCellData");
        FreePaintRoofCellData.RoofSlot[] slots = FreePaintRoofCellData.RoofSlot.values();
        int validMask = (1 << slots.length) - 1;
        int mask = in.readUnsignedShort();
        if ((mask & ~validMask) != 0) {
            throw new IllegalArgumentException("Invalid FreePaintRoofCellData slot bitmask: 0x" + Integer.toHexString(mask));
        }
        EnumMap<FreePaintRoofCellData.RoofSlot, String> hashes = new EnumMap<>(FreePaintRoofCellData.RoofSlot.class);
        for (FreePaintRoofCellData.RoofSlot slot : slots) {
            if ((mask & (1 << slot.ordinal())) != 0) {
                hashes.put(slot, readUtf(in, UTF_HASH_BYTES));
            }
        }
        FreePaintPanelCellData.Resolution res =
                readEnum(in, FreePaintPanelCellData.Resolution.values(), "Resolution");
        float wallHeight = in.readFloat();
        float verticalOffset = in.readFloat();
        boolean gutterEnabled = in.readBoolean();
        int gutterColor = in.readInt();
        int edgeColor = in.readInt();
        String presetId = readUtf(in, UTF_SHORT_TEXT_BYTES);
        String presetName = readUtf(in, UTF_SHORT_TEXT_BYTES);
        return new FreePaintRoofCellData(
                hashes, res, wallHeight, verticalOffset,
                gutterEnabled, gutterColor, edgeColor, presetId, presetName);
    }

    private static FreePaintOmniCellData readOmniCellBody(DataInput in) throws IOException {
        expectTag(in, CellPayload.TAG_FREE_PAINT_OMNI, "FreePaintOmniCellData");
        String front = readUtf(in, UTF_HASH_BYTES);
        String back = readUtf(in, UTF_HASH_BYTES);
        String top = readUtf(in, UTF_HASH_BYTES);
        String bottom = readUtf(in, UTF_HASH_BYTES);
        String left = readUtf(in, UTF_HASH_BYTES);
        String right = readUtf(in, UTF_HASH_BYTES);
        FreePaintPanelCellData.Resolution res =
                readEnum(in, FreePaintPanelCellData.Resolution.values(), "Resolution");
        float sx = in.readFloat(), sy = in.readFloat(), sz = in.readFloat();
        float ox = in.readFloat(), oy = in.readFloat(), oz = in.readFloat();
        FreePaintOmniCellData.UvMode uvMode =
                readEnum(in, FreePaintOmniCellData.UvMode.values(), "UvMode");
        FreePaintOmniCellData.FaceMode faceMode =
                readEnum(in, FreePaintOmniCellData.FaceMode.values(), "FaceMode");
        boolean noCollision = in.readBoolean();
        int edgeColor = in.readInt();
        String presetId = readUtf(in, UTF_SHORT_TEXT_BYTES);
        String presetName = readUtf(in, UTF_SHORT_TEXT_BYTES);
        return new FreePaintOmniCellData(
                front, back, top, bottom, left, right,
                res, sx, sy, sz, ox, oy, oz,
                uvMode, faceMode, noCollision, edgeColor, presetId, presetName);
    }

    private static FreePlaceCellData readFreePlaceCellBody(DataInput in) throws IOException {
        expectTag(in, CellPayload.TAG_FREE_PLACE, "FreePlaceCellData");
        return new FreePlaceCellData(
                readUtf(in, UTF_SHORT_TEXT_BYTES),
                in.readFloat(), in.readFloat(), in.readFloat(),
                in.readFloat(), in.readFloat(), in.readFloat());
    }

    private static StickerAttachmentPayload readStickerAttachmentBody(DataInput in) throws IOException {
        expectTag(in, AttachmentPayload.TAG_STICKER, "StickerAttachmentPayload");
        UUID id = readUuid(in);
        StickerAttachmentPayload.Kind kind =
                readEnum(in, StickerAttachmentPayload.Kind.values(), "StickerAttachmentPayload.Kind");
        Face faceDir = readEnum(in, Face.values(), "Face");
        Cell anchorCell = readCell(in);
        StickerAttachmentPayload.WindowParams window = new StickerAttachmentPayload.WindowParams(
                in.readInt(), in.readInt(), in.readFloat(), in.readFloat(), in.readFloat(),
                in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat());
        StickerAttachmentPayload.DecalParams decal = new StickerAttachmentPayload.DecalParams(
                readUtf(in, UTF_STICKER_HASH_BYTES), in.readFloat(), in.readFloat(), in.readFloat(),
                in.readFloat(), in.readFloat());
        long revision = in.readLong();
        return new StickerAttachmentPayload(id, kind, faceDir, anchorCell, window, decal, revision);
    }

    private static StickerHeader readStickerHeader(DataInput in) throws IOException {
        expectVersion(in);
        expectTag(in, AttachmentPayload.TAG_STICKER, "StickerAttachmentPayload");
        UUID id = readUuid(in);
        StickerAttachmentPayload.Kind kind =
                readEnum(in, StickerAttachmentPayload.Kind.values(), "StickerAttachmentPayload.Kind");
        Face faceDir = readEnum(in, Face.values(), "Face");
        Cell anchorCell = readCell(in);
        StickerMode mode = kind == StickerAttachmentPayload.Kind.DECAL ? StickerMode.DECAL : StickerMode.WINDOW;
        return new StickerHeader(id, anchorCell, faceDir, mode);
    }

    private static ModelWorkbenchCellData readWorkbenchCellBody(DataInput in) throws IOException {
        expectTag(in, CellPayload.TAG_MODEL_WORKBENCH, "ModelWorkbenchCellData");
        int version = in.readInt();
        boolean doorOpen = in.readBoolean();
        int rootCount = readCount(in, ModelWorkbenchCellData.MAX_ROOTS, "ModelWorkbench roots");
        List<ModelWorkbenchCellData.WorkbenchNode> roots =
                rootCount == 0 ? List.of() : new ArrayList<>(Math.min(rootCount, MAX_PREALLOC_SMALL));
        for (int i = 0; i < rootCount; i++) {
            roots.add(readWorkbenchNodeBody(in, 0, version));
        }
        int offsetCount = readCount(in, ModelWorkbenchCellData.MAX_SPAWNED_COLLIDERS, "ModelWorkbench collider offsets");
        List<Cell> offsets =
                offsetCount == 0 ? List.of() : new ArrayList<>(Math.min(offsetCount, MAX_PREALLOC_MEDIUM));
        for (int i = 0; i < offsetCount; i++) {
            offsets.add(readCell(in));
        }
        return new ModelWorkbenchCellData(roots, version, doorOpen, offsets);
    }

    private static void writeWorkbenchNodeBody(
            DataOutput out, ModelWorkbenchCellData.WorkbenchNode n, int depth) throws IOException {
        writeWorkbenchNodeBody(out, n, depth, 5);
    }

    private static void writeWorkbenchNodeBody(
            DataOutput out, ModelWorkbenchCellData.WorkbenchNode n, int depth, int wireVersion) throws IOException {
        if (depth < 0 || depth > ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH) {
            throw new IllegalArgumentException(
                    "Workbench tree exceeds max depth " + ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH);
        }
        writeUtf(out, n.id(), UTF_NODE_ID_BYTES);
        writeUtf(out, n.name(), UTF_NODE_NAME_BYTES);
        out.writeBoolean(n.group());
        out.writeBoolean(n.visible());
        out.writeBoolean(n.locked());
        out.writeFloat(n.posX()); out.writeFloat(n.posY()); out.writeFloat(n.posZ());
        out.writeFloat(n.rotX()); out.writeFloat(n.rotY()); out.writeFloat(n.rotZ());
        out.writeFloat(n.scaleX()); out.writeFloat(n.scaleY()); out.writeFloat(n.scaleZ());
        out.writeFloat(n.pivotX()); out.writeFloat(n.pivotY()); out.writeFloat(n.pivotZ());
        writeUtf(out, n.meshHash(), UTF_NODE_HASH_BYTES);
        writeUtf(out, n.textureHash(), UTF_NODE_HASH_BYTES);
        writeUtf(out, n.sourceFormat(), UTF_SOURCE_FORMAT_BYTES);
        out.writeByte(n.nodeType().ordinal());
        out.writeInt(n.doorDurationTicks());

        int kfCount = Math.min(n.doorKeyframes().size(), ModelWorkbenchCellData.WorkbenchNode.MAX_KEYFRAMES);
        out.writeInt(kfCount);
        for (int i = 0; i < kfCount; i++) {
            ModelWorkbenchCellData.DoorKeyframe kf = n.doorKeyframes().get(i);
            out.writeFloat(kf.time());
            out.writeFloat(kf.posX()); out.writeFloat(kf.posY()); out.writeFloat(kf.posZ());
            out.writeFloat(kf.rotX()); out.writeFloat(kf.rotY()); out.writeFloat(kf.rotZ());
        }

        int cbCount = Math.min(n.collisionBoxes().size(), ModelWorkbenchCellData.WorkbenchNode.MAX_COLLISION_BOXES);
        out.writeInt(cbCount);
        for (int i = 0; i < cbCount; i++) {
            ModelWorkbenchCellData.CollisionBox cb = n.collisionBoxes().get(i);
            writeUtf(out, cb.id(), UTF_NODE_ID_BYTES);
            writeUtf(out, cb.name(), UTF_COLLIDER_NAME_BYTES);
            out.writeFloat(cb.minX()); out.writeFloat(cb.minY()); out.writeFloat(cb.minZ());
            out.writeFloat(cb.maxX()); out.writeFloat(cb.maxY()); out.writeFloat(cb.maxZ());
            out.writeBoolean(cb.enabled());
        }

        if (wireVersion >= 2) {
            int dibCount = Math.min(n.doorInteractBoxes().size(), ModelWorkbenchCellData.WorkbenchNode.MAX_COLLISION_BOXES);
            out.writeInt(dibCount);
            for (int i = 0; i < dibCount; i++) {
                ModelWorkbenchCellData.CollisionBox cb = n.doorInteractBoxes().get(i);
                writeUtf(out, cb.id(), UTF_NODE_ID_BYTES);
                writeUtf(out, cb.name(), UTF_COLLIDER_NAME_BYTES);
                out.writeFloat(cb.minX()); out.writeFloat(cb.minY()); out.writeFloat(cb.minZ());
                out.writeFloat(cb.maxX()); out.writeFloat(cb.maxY()); out.writeFloat(cb.maxZ());
                out.writeBoolean(cb.enabled());
            }
        }

        if (wireVersion >= 3) {
            ModelWorkbenchCellData.DoorPreset dp = n.doorPreset();
            if (dp != null) {
                out.writeBoolean(true);
                out.writeByte(dp.motionType().ordinal());
                out.writeByte(dp.moveDirection().ordinal());
                out.writeByte(dp.outwardDirection().ordinal());
            } else {
                out.writeBoolean(false);
            }
        }

        if (wireVersion >= 4) {
            out.writeByte(n.renderLayer().ordinal());
        }

        if (wireVersion >= 5) {
            out.writeFloat(n.glassOpacity());
            ModelWorkbenchCellData.LampSpec ls = n.lampSpec() != null ? n.lampSpec() : ModelWorkbenchCellData.LampSpec.NONE;
            out.writeByte(ls.mode().ordinal());
            out.writeFloat(ls.intensity());
            ModelWorkbenchCellData.CouplerSpec cs =
                    n.nodeType() == ModelWorkbenchCellData.NodeType.COUPLER ? n.couplerSpec() : null;
            if (cs != null) {
                out.writeBoolean(true);
                writeUtf(out, cs.couplerModelId(), UTF_NODE_ID_BYTES);
                out.writeByte(cs.facing().ordinal());
                out.writeFloat(cs.pivotX()); out.writeFloat(cs.pivotY()); out.writeFloat(cs.pivotZ());
                out.writeFloat(cs.contactX()); out.writeFloat(cs.contactY()); out.writeFloat(cs.contactZ());
                out.writeFloat(cs.maxExtension());
            } else {
                out.writeBoolean(false);
            }
        }

        int chCount = depth < ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH
                ? Math.min(n.children().size(), ModelWorkbenchCellData.WorkbenchNode.MAX_CHILDREN)
                : 0;
        out.writeInt(chCount);
        for (int i = 0; i < chCount; i++) {
            writeWorkbenchNodeBody(out, n.children().get(i), depth + 1, wireVersion);
        }
    }

    private static ModelWorkbenchCellData.WorkbenchNode readWorkbenchNodeBody(DataInput in, int depth)
            throws IOException {
        return readWorkbenchNodeBody(in, depth, 5);
    }

    private static ModelWorkbenchCellData.WorkbenchNode readWorkbenchNodeBody(DataInput in, int depth, int wireVersion)
            throws IOException {
        if (depth < 0 || depth > ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH) {
            throw new IllegalArgumentException(
                    "Workbench tree exceeds max depth " + ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH);
        }
        String id = readUtf(in, UTF_NODE_ID_BYTES);
        String name = readUtf(in, UTF_NODE_NAME_BYTES);
        boolean group = in.readBoolean();
        boolean visible = in.readBoolean();
        boolean locked = in.readBoolean();
        float px = in.readFloat(), py = in.readFloat(), pz = in.readFloat();
        float rx = in.readFloat(), ry = in.readFloat(), rz = in.readFloat();
        float sx = in.readFloat(), sy = in.readFloat(), sz = in.readFloat();
        float vx = in.readFloat(), vy = in.readFloat(), vz = in.readFloat();
        String meshHash = readUtf(in, UTF_NODE_HASH_BYTES);
        String textureHash = readUtf(in, UTF_NODE_HASH_BYTES);
        String sourceFormat = readUtf(in, UTF_SOURCE_FORMAT_BYTES);
        ModelWorkbenchCellData.NodeType nodeType =
                readEnum(in, ModelWorkbenchCellData.NodeType.values(), "NodeType");
        int doorDuration = in.readInt();

        int kfCount = readCount(in, ModelWorkbenchCellData.WorkbenchNode.MAX_KEYFRAMES, "WorkbenchNode doorKeyframes");
        List<ModelWorkbenchCellData.DoorKeyframe> kfs =
                kfCount == 0 ? List.of() : new ArrayList<>(Math.min(kfCount, MAX_PREALLOC_SMALL));
        for (int i = 0; i < kfCount; i++) {
            kfs.add(new ModelWorkbenchCellData.DoorKeyframe(
                    in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat()));
        }

        int cbCount = readCount(
                in, ModelWorkbenchCellData.WorkbenchNode.MAX_COLLISION_BOXES, "WorkbenchNode collisionBoxes");
        List<ModelWorkbenchCellData.CollisionBox> cbs =
                cbCount == 0 ? List.of() : new ArrayList<>(Math.min(cbCount, MAX_PREALLOC_SMALL));
        for (int i = 0; i < cbCount; i++) {
            cbs.add(new ModelWorkbenchCellData.CollisionBox(
                    readUtf(in, UTF_NODE_ID_BYTES), readUtf(in, UTF_COLLIDER_NAME_BYTES),
                    in.readFloat(), in.readFloat(), in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat(),
                    in.readBoolean()));
        }

        List<ModelWorkbenchCellData.CollisionBox> dibs = List.of();
        if (wireVersion >= 2) {
            int dibCount = readCount(
                    in, ModelWorkbenchCellData.WorkbenchNode.MAX_COLLISION_BOXES, "WorkbenchNode doorInteractBoxes");
            dibs = dibCount == 0 ? List.of() : new ArrayList<>(Math.min(dibCount, MAX_PREALLOC_SMALL));
            for (int i = 0; i < dibCount; i++) {
                dibs.add(new ModelWorkbenchCellData.CollisionBox(
                        readUtf(in, UTF_NODE_ID_BYTES), readUtf(in, UTF_COLLIDER_NAME_BYTES),
                        in.readFloat(), in.readFloat(), in.readFloat(),
                        in.readFloat(), in.readFloat(), in.readFloat(),
                        in.readBoolean()));
            }
        }

        ModelWorkbenchCellData.DoorPreset doorPreset = null;
        if (wireVersion >= 3 && in.readBoolean()) {
            ModelWorkbenchCellData.DoorMotionType mt = readEnum(
                    in, ModelWorkbenchCellData.DoorMotionType.values(), "DoorMotionType");
            ModelWorkbenchCellData.DoorDirection mv = readEnum(
                    in, ModelWorkbenchCellData.DoorDirection.values(), "DoorDirection");
            ModelWorkbenchCellData.DoorDirection outDir = readEnum(
                    in, ModelWorkbenchCellData.DoorDirection.values(), "DoorDirection");
            doorPreset = new ModelWorkbenchCellData.DoorPreset(mt, mv, outDir);
        }

        ModelWorkbenchCellData.RenderLayer renderLayer = ModelWorkbenchCellData.RenderLayer.AUTO;
        if (wireVersion >= 4) {
            renderLayer = readEnum(in, ModelWorkbenchCellData.RenderLayer.values(), "RenderLayer");
        }

        float glassOpacity = ModelWorkbenchCellData.WorkbenchNode.DEFAULT_GLASS_OPACITY;
        ModelWorkbenchCellData.LampSpec lampSpec = ModelWorkbenchCellData.LampSpec.NONE;
        ModelWorkbenchCellData.CouplerSpec couplerSpec = null;
        if (wireVersion >= 5) {
            glassOpacity = in.readFloat();
            ModelWorkbenchCellData.LampMode lm = readEnum(
                    in, ModelWorkbenchCellData.LampMode.values(), "LampMode");
            float lampIntensity = in.readFloat();
            lampSpec = new ModelWorkbenchCellData.LampSpec(lm, lampIntensity);
            if (in.readBoolean()) {
                String modelId = readUtf(in, UTF_NODE_ID_BYTES);
                Face facing = readEnum(in, Face.values(), "Face");
                float cpx = in.readFloat(), cpy = in.readFloat(), cpz = in.readFloat();
                float ccx = in.readFloat(), ccy = in.readFloat(), ccz = in.readFloat();
                float maxExt = in.readFloat();
                if (nodeType == ModelWorkbenchCellData.NodeType.COUPLER) {
                    couplerSpec = new ModelWorkbenchCellData.CouplerSpec(
                            modelId, facing, cpx, cpy, cpz, ccx, ccy, ccz, maxExt);
                }
            }
        }

        int chCount = readCount(in, ModelWorkbenchCellData.WorkbenchNode.MAX_CHILDREN, "WorkbenchNode children");
        // CRITICAL [P1-33]: reject immediately if depth >= MAX_DEPTH && chCount > 0 (never recurse past MAX_DEPTH)
        if (depth >= ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH && chCount > 0) {
            throw new IllegalArgumentException(
                    "Workbench tree exceeds max depth " + ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH);
        }
        List<ModelWorkbenchCellData.WorkbenchNode> children =
                chCount == 0 ? List.of() : new ArrayList<>(Math.min(chCount, MAX_PREALLOC_SMALL));
        for (int i = 0; i < chCount; i++) {
            children.add(readWorkbenchNodeBody(in, depth + 1, wireVersion));
        }

        return new ModelWorkbenchCellData.WorkbenchNode(
                id, name, group, visible, locked,
                px, py, pz, rx, ry, rz, sx, sy, sz, vx, vy, vz,
                meshHash, textureHash, sourceFormat,
                children, nodeType, doorDuration, kfs, cbs, dibs, doorPreset, renderLayer,
                couplerSpec, lampSpec, glassOpacity);
    }

    private static WorkbenchColliderCellData readWorkbenchColliderBody(DataInput in) throws IOException {
        expectTag(in, CellPayload.TAG_WORKBENCH_COLLIDER, "WorkbenchColliderCellData");
        Optional<Cell> anchorOffset = in.readBoolean() ? Optional.of(readCell(in)) : Optional.empty();
        List<AABB> staticBoxes = readAabbList(in, "WorkbenchCollider staticBoxes");
        List<AABB> doorBoxes = readAabbList(in, "WorkbenchCollider doorBoxes");
        return new WorkbenchColliderCellData(anchorOffset, staticBoxes, doorBoxes);
    }

    private static List<AABB> readAabbList(DataInput in, String label) throws IOException {
        int count = readCount(in, WorkbenchColliderCellData.MAX_BOXES, label);
        if (count == 0) {
            return List.of();
        }
        List<AABB> boxes = new ArrayList<>(Math.min(count, MAX_PREALLOC_SMALL));
        for (int i = 0; i < count; i++) {
            double x0 = in.readDouble(), y0 = in.readDouble(), z0 = in.readDouble();
            double x1 = in.readDouble(), y1 = in.readDouble(), z1 = in.readDouble();
            if (!Double.isFinite(x0) || !Double.isFinite(y0) || !Double.isFinite(z0)
                    || !Double.isFinite(x1) || !Double.isFinite(y1) || !Double.isFinite(z1)) {
                throw new IllegalArgumentException("Non-finite AABB coordinate in " + label);
            }
            boxes.add(new AABB(x0, y0, z0, x1, y1, z1));
        }
        return boxes;
    }

    // -------------------------------------------------------------------------
    // Shared inline-blob, list, enum, and bounded primitive I/O helpers
    // -------------------------------------------------------------------------

    public static void writeInlineBlobs(DataOutput out, Map<String, byte[]> blobs, int maxBlobs) throws IOException {
        Objects.requireNonNull(out, "out");
        int cap = Math.max(0, Math.min(maxBlobs, CustomNetOps.MAX_INLINE_BLOBS));
        if (blobs == null || blobs.isEmpty() || cap == 0) {
            out.writeInt(0);
            return;
        }
        int count = Math.min(blobs.size(), cap);
        out.writeInt(count);
        int written = 0;
        for (Map.Entry<String, byte[]> e : blobs.entrySet()) {
            if (written >= count) break;
            String hash = e.getKey() == null ? "" : e.getKey();
            if (hash.length() > CustomNetOps.MAX_SHA256_HEX_LENGTH) {
                throw new IllegalArgumentException(
                        "Inline paint blob hash exceeds max length " + CustomNetOps.MAX_SHA256_HEX_LENGTH + ": " + hash.length());
            }
            byte[] png = e.getValue() == null ? new byte[0] : e.getValue();
            if (png.length > CustomNetOps.MAX_PAINT_PNG_BYTES) {
                throw new IllegalArgumentException(
                        "Inline paint blob exceeds MAX_PNG_BYTES (" + CustomNetOps.MAX_PAINT_PNG_BYTES + "): " + png.length);
            }
            writeUtf(out, hash, UTF_HASH_BYTES);
            writeBytes(out, png, CustomNetOps.MAX_PAINT_PNG_BYTES, "inlinePaintBlob");
            written++;
        }
    }

    public static Map<String, byte[]> readInlineBlobs(DataInput in, int maxBlobs) throws IOException {
        Objects.requireNonNull(in, "in");
        int cap = Math.max(0, Math.min(maxBlobs, CustomNetOps.MAX_INLINE_BLOBS));
        int count = readCount(in, cap, "inlineBlobs");
        if (count == 0) {
            return Map.of();
        }
        Map<String, byte[]> out = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String hash = readUtf(in, UTF_HASH_BYTES, CustomNetOps.MAX_SHA256_HEX_LENGTH, "inlineBlobHash");
            byte[] png = readBytes(in, CustomNetOps.MAX_PAINT_PNG_BYTES, "inlinePaintBlob");
            if (AssetHash.isValidHex(hash) && png.length > 0) {
                out.put(hash, png);
            }
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    private static void writeStringList(DataOutput out, List<String> list, int maxCount, int maxUtfBytes)
            throws IOException {
        if (list == null || list.isEmpty()) {
            out.writeInt(0);
            return;
        }
        int n = Math.min(list.size(), maxCount);
        out.writeInt(n);
        for (int i = 0; i < n; i++) {
            writeUtf(out, list.get(i), maxUtfBytes);
        }
    }

    private static List<String> readStringList(
            DataInput in, int maxCount, int maxUtfBytes, int maxChars, String label) throws IOException {
        int count = readCount(in, maxCount, label);
        if (count == 0) {
            return List.of();
        }
        List<String> out = new ArrayList<>(Math.min(count, MAX_PREALLOC_MEDIUM));
        for (int i = 0; i < count; i++) {
            out.add(readUtf(in, maxUtfBytes, maxChars, label));
        }
        return List.copyOf(out);
    }

    private static void writeCell(DataOutput out, Cell cell) throws IOException {
        out.writeInt(cell.x());
        out.writeInt(cell.y());
        out.writeInt(cell.z());
    }

    private static Cell readCell(DataInput in) throws IOException {
        return new Cell(in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeUuid(DataOutput out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInput in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void expectVersion(DataInput in) throws IOException {
        byte ver = in.readByte();
        if (ver != VERSION_BINARY) {
            throw new IllegalArgumentException(
                    "Unsupported CustomBinaryCodec version (expected " + VERSION_BINARY + "): " + ver);
        }
    }

    private static void expectTag(DataInput in, int expectedTag, String label) throws IOException {
        int tag = in.readUnsignedByte();
        if (tag != expectedTag) {
            throw new IllegalArgumentException(
                    "Unexpected binary tag for " + label + " (expected 0x" + Integer.toHexString(expectedTag)
                            + "): 0x" + Integer.toHexString(tag));
        }
    }

    private static String clampChars(String s, int maxChars) {
        if (s == null) return "";
        return s.length() > maxChars ? s.substring(0, maxChars) : s;
    }

    private static void writeUtf(DataOutput out, String s, int maxUtfBytes) throws IOException {
        String safe = s == null ? "" : s;
        byte[] bytes = safe.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxUtfBytes) {
            throw new IllegalArgumentException("UTF-8 string exceeds max byte length " + maxUtfBytes + ": " + bytes.length);
        }
        out.writeInt(bytes.length);
        if (bytes.length > 0) {
            out.write(bytes);
        }
    }

    private static String readUtf(DataInput in, int maxUtfBytes) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxUtfBytes) {
            throw new IllegalArgumentException("UTF-8 string byte length out of bounds (max=" + maxUtfBytes + "): " + len);
        }
        if (len == 0) {
            return "";
        }
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String readUtf(DataInput in, int maxUtfBytes, int maxChars, String label) throws IOException {
        String s = readUtf(in, maxUtfBytes);
        if (s.length() > maxChars) {
            throw new IllegalArgumentException(label + " length exceeds max chars " + maxChars + ": " + s.length());
        }
        return s;
    }

    private static void writeBytes(DataOutput out, byte[] data, int maxBytes, String label) throws IOException {
        int len = data == null ? 0 : data.length;
        if (len > maxBytes) {
            throw new IllegalArgumentException(label + " byte length exceeds max " + maxBytes + ": " + len);
        }
        out.writeInt(len);
        if (len > 0) {
            out.write(data);
        }
    }

    private static byte[] readBytes(DataInput in, int maxBytes, String label) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxBytes) {
            throw new IllegalArgumentException(label + " byte length out of bounds (max=" + maxBytes + "): " + len);
        }
        if (len == 0) {
            return new byte[0];
        }
        if (len <= STREAM_READ_CHUNK_BYTES) {
            byte[] buf = new byte[len];
            in.readFully(buf);
            return buf;
        }
        // Guard against forged multi-MiB lengths on short streams by reading in 64 KiB chunks.
        ByteArrayOutputStream baos = new ByteArrayOutputStream(STREAM_READ_CHUNK_BYTES);
        byte[] chunk = new byte[STREAM_READ_CHUNK_BYTES];
        int remaining = len;
        while (remaining > 0) {
            int step = Math.min(remaining, chunk.length);
            in.readFully(chunk, 0, step);
            baos.write(chunk, 0, step);
            remaining -= step;
        }
        return baos.toByteArray();
    }

    private static int readCount(DataInput in, int max, String label) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(label + " count out of bounds (max=" + max + "): " + count);
        }
        return count;
    }

    private static <E extends Enum<E>> E readEnum(DataInput in, E[] values, String label) throws IOException {
        int ord = in.readUnsignedByte();
        if (ord < 0 || ord >= values.length) {
            throw new IllegalArgumentException("Invalid " + label + " ordinal: " + ord);
        }
        return values[ord];
    }

    // -------------------------------------------------------------------------
    // Enum conversion helpers (type-safe explicit switches)
    // -------------------------------------------------------------------------

    private static FreePaintPanelCellData.Resolution toZ0Resolution(PaintResolution r) {
        return r == PaintResolution.RES_32
                ? FreePaintPanelCellData.Resolution.RES_32
                : FreePaintPanelCellData.Resolution.RES_16;
    }

    private static PaintResolution fromZ0Resolution(FreePaintPanelCellData.Resolution r) {
        return r == FreePaintPanelCellData.Resolution.RES_32
                ? PaintResolution.RES_32
                : PaintResolution.RES_16;
    }

    private static FreePaintPanelCellData.BackMode toZ0BackMode(PaintBackMode m) {
        if (m == null) return FreePaintPanelCellData.BackMode.INDEPENDENT;
        return switch (m) {
            case INDEPENDENT -> FreePaintPanelCellData.BackMode.INDEPENDENT;
            case MIRROR_FRONT -> FreePaintPanelCellData.BackMode.MIRROR_FRONT;
            case DEFAULT_25G_BACK -> FreePaintPanelCellData.BackMode.DEFAULT_25G_BACK;
        };
    }

    private static PaintBackMode fromZ0BackMode(FreePaintPanelCellData.BackMode m) {
        if (m == null) return PaintBackMode.INDEPENDENT;
        return switch (m) {
            case INDEPENDENT -> PaintBackMode.INDEPENDENT;
            case MIRROR_FRONT -> PaintBackMode.MIRROR_FRONT;
            case DEFAULT_25G_BACK -> PaintBackMode.DEFAULT_25G_BACK;
        };
    }

    private static FreePaintPanelCellData.SideMode toZ0SideMode(PaintSideMode m) {
        if (m == null) return FreePaintPanelCellData.SideMode.AUTO_EDGE;
        return switch (m) {
            case AUTO_EDGE -> FreePaintPanelCellData.SideMode.AUTO_EDGE;
            case UNIFIED_SIDE -> FreePaintPanelCellData.SideMode.UNIFIED_SIDE;
            case INDEPENDENT_SIDES -> FreePaintPanelCellData.SideMode.INDEPENDENT_SIDES;
        };
    }

    private static PaintSideMode fromZ0SideMode(FreePaintPanelCellData.SideMode m) {
        if (m == null) return PaintSideMode.AUTO_EDGE;
        return switch (m) {
            case AUTO_EDGE -> PaintSideMode.AUTO_EDGE;
            case UNIFIED_SIDE -> PaintSideMode.UNIFIED_SIDE;
            case INDEPENDENT_SIDES -> PaintSideMode.INDEPENDENT_SIDES;
        };
    }

    private static FreePaintRoofCellData.RoofSlot toZ0RoofSlot(RoofPaintSlot s) {
        return switch (s) {
            case WALL_OUTER -> FreePaintRoofCellData.RoofSlot.WALL_OUTER;
            case WALL_INNER -> FreePaintRoofCellData.RoofSlot.WALL_INNER;
            case EAVE_OUTER -> FreePaintRoofCellData.RoofSlot.EAVE_OUTER;
            case CEILING_SIDE -> FreePaintRoofCellData.RoofSlot.CEILING_SIDE;
            case CEILING_MID -> FreePaintRoofCellData.RoofSlot.CEILING_MID;
            case AC_DECK_SIDE -> FreePaintRoofCellData.RoofSlot.AC_DECK_SIDE;
            case AC_DECK_MID -> FreePaintRoofCellData.RoofSlot.AC_DECK_MID;
            case CROWN_SIDE -> FreePaintRoofCellData.RoofSlot.CROWN_SIDE;
            case CROWN_MID -> FreePaintRoofCellData.RoofSlot.CROWN_MID;
        };
    }

    private static RoofPaintSlot fromZ0RoofSlot(FreePaintRoofCellData.RoofSlot s) {
        return switch (s) {
            case WALL_OUTER -> RoofPaintSlot.WALL_OUTER;
            case WALL_INNER -> RoofPaintSlot.WALL_INNER;
            case EAVE_OUTER -> RoofPaintSlot.EAVE_OUTER;
            case CEILING_SIDE -> RoofPaintSlot.CEILING_SIDE;
            case CEILING_MID -> RoofPaintSlot.CEILING_MID;
            case AC_DECK_SIDE -> RoofPaintSlot.AC_DECK_SIDE;
            case AC_DECK_MID -> RoofPaintSlot.AC_DECK_MID;
            case CROWN_SIDE -> RoofPaintSlot.CROWN_SIDE;
            case CROWN_MID -> RoofPaintSlot.CROWN_MID;
        };
    }

    private static ModelWorkbenchCellData.DoorPreset toZ0DoorPreset(WorkbenchModels.DoorPreset p) {
        if (p == null) return null;
        return new ModelWorkbenchCellData.DoorPreset(
                toZ0DoorMotionType(p.motionType()),
                toZ0DoorDirection(p.moveDirection()),
                toZ0DoorDirection(p.outwardDirection()));
    }

    private static WorkbenchModels.DoorPreset fromZ0DoorPreset(ModelWorkbenchCellData.DoorPreset p) {
        if (p == null) return null;
        return new WorkbenchModels.DoorPreset(
                fromZ0DoorMotionType(p.motionType()),
                fromZ0DoorDirection(p.moveDirection()),
                fromZ0DoorDirection(p.outwardDirection()));
    }

    private static ModelWorkbenchCellData.DoorMotionType toZ0DoorMotionType(WorkbenchModels.DoorMotionType t) {
        if (t == null) return ModelWorkbenchCellData.DoorMotionType.SLIDING;
        return switch (t) {
            case PLUG -> ModelWorkbenchCellData.DoorMotionType.PLUG;
            case SLIDING -> ModelWorkbenchCellData.DoorMotionType.SLIDING;
            case FOLDING -> ModelWorkbenchCellData.DoorMotionType.FOLDING;
        };
    }

    private static WorkbenchModels.DoorMotionType fromZ0DoorMotionType(ModelWorkbenchCellData.DoorMotionType t) {
        if (t == null) return WorkbenchModels.DoorMotionType.SLIDING;
        return switch (t) {
            case PLUG -> WorkbenchModels.DoorMotionType.PLUG;
            case SLIDING -> WorkbenchModels.DoorMotionType.SLIDING;
            case FOLDING -> WorkbenchModels.DoorMotionType.FOLDING;
        };
    }

    private static ModelWorkbenchCellData.DoorDirection toZ0DoorDirection(WorkbenchModels.DoorDirection d) {
        if (d == null) return ModelWorkbenchCellData.DoorDirection.POS_X;
        return switch (d) {
            case POS_X -> ModelWorkbenchCellData.DoorDirection.POS_X;
            case NEG_X -> ModelWorkbenchCellData.DoorDirection.NEG_X;
            case POS_Y -> ModelWorkbenchCellData.DoorDirection.POS_Y;
            case NEG_Y -> ModelWorkbenchCellData.DoorDirection.NEG_Y;
            case POS_Z -> ModelWorkbenchCellData.DoorDirection.POS_Z;
            case NEG_Z -> ModelWorkbenchCellData.DoorDirection.NEG_Z;
        };
    }

    private static WorkbenchModels.DoorDirection fromZ0DoorDirection(ModelWorkbenchCellData.DoorDirection d) {
        if (d == null) return WorkbenchModels.DoorDirection.POS_X;
        return switch (d) {
            case POS_X -> WorkbenchModels.DoorDirection.POS_X;
            case NEG_X -> WorkbenchModels.DoorDirection.NEG_X;
            case POS_Y -> WorkbenchModels.DoorDirection.POS_Y;
            case NEG_Y -> WorkbenchModels.DoorDirection.NEG_Y;
            case POS_Z -> WorkbenchModels.DoorDirection.POS_Z;
            case NEG_Z -> WorkbenchModels.DoorDirection.NEG_Z;
        };
    }

    private static ModelWorkbenchCellData.RenderLayer toZ0RenderLayer(WorkbenchModels.RenderLayer layer) {
        if (layer == null) return ModelWorkbenchCellData.RenderLayer.AUTO;
        return switch (layer) {
            case AUTO -> ModelWorkbenchCellData.RenderLayer.AUTO;
            case OPAQUE -> ModelWorkbenchCellData.RenderLayer.OPAQUE;
            case CUTOUT -> ModelWorkbenchCellData.RenderLayer.CUTOUT;
            case GLASS -> ModelWorkbenchCellData.RenderLayer.GLASS;
        };
    }

    private static WorkbenchModels.RenderLayer fromZ0RenderLayer(ModelWorkbenchCellData.RenderLayer layer) {
        if (layer == null) return WorkbenchModels.RenderLayer.AUTO;
        return switch (layer) {
            case AUTO -> WorkbenchModels.RenderLayer.AUTO;
            case OPAQUE -> WorkbenchModels.RenderLayer.OPAQUE;
            case CUTOUT -> WorkbenchModels.RenderLayer.CUTOUT;
            case GLASS -> WorkbenchModels.RenderLayer.GLASS;
        };
    }

    private static ModelWorkbenchCellData.NodeType toZ0NodeType(NodeType t) {
        if (t == null) return ModelWorkbenchCellData.NodeType.STATIC;
        return switch (t) {
            case STATIC -> ModelWorkbenchCellData.NodeType.STATIC;
            case DOOR -> ModelWorkbenchCellData.NodeType.DOOR;
            case COUPLER -> ModelWorkbenchCellData.NodeType.COUPLER;
        };
    }

    private static NodeType fromZ0NodeType(ModelWorkbenchCellData.NodeType t) {
        if (t == null) return NodeType.STATIC;
        return switch (t) {
            case STATIC -> NodeType.STATIC;
            case DOOR -> NodeType.DOOR;
            case COUPLER -> NodeType.COUPLER;
        };
    }

    private static ModelWorkbenchCellData.LampSpec toZ0LampSpec(WorkbenchModels.LampSpec s) {
        if (s == null) return ModelWorkbenchCellData.LampSpec.NONE;
        return new ModelWorkbenchCellData.LampSpec(toZ0LampMode(s.mode()), s.intensity());
    }

    private static WorkbenchModels.LampSpec fromZ0LampSpec(ModelWorkbenchCellData.LampSpec s) {
        if (s == null) return WorkbenchModels.LampSpec.NONE;
        return new WorkbenchModels.LampSpec(fromZ0LampMode(s.mode()), s.intensity());
    }

    private static ModelWorkbenchCellData.LampMode toZ0LampMode(WorkbenchModels.LampMode m) {
        if (m == null) return ModelWorkbenchCellData.LampMode.OFF;
        return switch (m) {
            case OFF -> ModelWorkbenchCellData.LampMode.OFF;
            case ALWAYS -> ModelWorkbenchCellData.LampMode.ALWAYS;
            case HEADLIGHT -> ModelWorkbenchCellData.LampMode.HEADLIGHT;
            case TAILLIGHT -> ModelWorkbenchCellData.LampMode.TAILLIGHT;
        };
    }

    private static WorkbenchModels.LampMode fromZ0LampMode(ModelWorkbenchCellData.LampMode m) {
        if (m == null) return WorkbenchModels.LampMode.OFF;
        return switch (m) {
            case OFF -> WorkbenchModels.LampMode.OFF;
            case ALWAYS -> WorkbenchModels.LampMode.ALWAYS;
            case HEADLIGHT -> WorkbenchModels.LampMode.HEADLIGHT;
            case TAILLIGHT -> WorkbenchModels.LampMode.TAILLIGHT;
        };
    }

    private static ModelWorkbenchCellData.CouplerSpec toZ0CouplerSpec(WorkbenchModels.CouplerSpec c) {
        if (c == null) return null;
        return new ModelWorkbenchCellData.CouplerSpec(
                c.couplerModelId(), c.facing(),
                c.pivotX(), c.pivotY(), c.pivotZ(),
                c.contactX(), c.contactY(), c.contactZ(),
                c.maxExtension());
    }

    private static WorkbenchModels.CouplerSpec fromZ0CouplerSpec(ModelWorkbenchCellData.CouplerSpec c) {
        if (c == null) return null;
        return new WorkbenchModels.CouplerSpec(
                c.couplerModelId(), c.facing(),
                c.pivotX(), c.pivotY(), c.pivotZ(),
                c.contactX(), c.contactY(), c.contactZ(),
                c.maxExtension());
    }

    // -------------------------------------------------------------------------
    // Byte-array framing harness (enforces non-empty + zero trailing bytes)
    // -------------------------------------------------------------------------

    @FunctionalInterface
    private interface StreamWriter {
        void write(DataOutput out) throws IOException;
    }

    @FunctionalInterface
    private interface StreamReader<T> {
        T read(DataInput in) throws IOException;
    }

    private static void requireNonEmpty(byte[] data, String label) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Empty binary " + label);
        }
    }

    private static byte[] encodeWith(StreamWriter writer) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writer.write(out);
            out.flush();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to encode binary payload: " + e.getMessage(), e);
        }
    }

    private static <T> T decodeWith(byte[] data, StreamReader<T> reader) {
        requireNonEmpty(data, "payload");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            T result = reader.read(in);
            if (in.read() != -1) {
                throw new IllegalArgumentException("Trailing bytes in binary payload");
            }
            return result;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw new IllegalArgumentException("Malformed or truncated binary payload: " + e.getMessage(), e);
        }
    }
}
