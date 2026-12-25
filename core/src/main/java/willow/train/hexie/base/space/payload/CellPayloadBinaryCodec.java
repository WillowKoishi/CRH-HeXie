package willow.train.hexie.base.space.payload;

import static willow.train.hexie.base.network.PacketIO.readEnumUnchecked;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.payload.CouplerCellData.AdapterRecord;
import willow.train.hexie.base.space.payload.CouplerCellData.EndFace25gMarkingsData;
import willow.train.hexie.base.space.payload.CouplerCellData.RescueKnuckleState;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.BackMode;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.Resolution;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.SideMode;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData.RoofSlot;
import willow.train.hexie.base.space.payload.HeadCellData.Cr200jFront;
import willow.train.hexie.base.space.payload.HeadCellData.Crh1Head;
import willow.train.hexie.base.space.payload.HeadCellData.Crh2Head;
import willow.train.hexie.base.space.payload.HeadCellData.Ss7dHead;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CollisionBox;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.CouplerSpec;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.DoorDirection;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.DoorKeyframe;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.DoorMotionType;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.DoorPreset;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.LampMode;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.LampSpec;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.NodeType;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.RenderLayer;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData.WorkbenchNode;
import willow.train.hexie.base.space.payload.SignageCellData.CarriageNoSign;
import willow.train.hexie.base.space.payload.SignageCellData.CarriageTypeSign;
import willow.train.hexie.base.space.payload.SignageCellData.GroundStationSign;
import willow.train.hexie.base.space.payload.SignageCellData.LacqueredBoard;
import willow.train.hexie.base.space.payload.SignageCellData.MarkingStyle;
import willow.train.hexie.base.space.payload.SignageCellData.PanelTextRecord;
import willow.train.hexie.base.space.payload.SignageCellData.PassengerPanel;
import willow.train.hexie.base.space.payload.SignageCellData.TrainSpeedSign;
import willow.train.hexie.base.space.payload.SignageCellData.VehicleMarkingPanel;
import willow.train.hexie.base.space.payload.StationDeviceCellData.DeviceKind;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload.DecalParams;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload.Kind;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload.WindowParams;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Shared big-endian layouts for cell and attachment payloads. Persistence readers wrap invalid
 * fields as {@link IOException}. Typed packet readers check the tag before reading the body and
 * report malformed fields as {@link IllegalArgumentException}, leaving stream failures as I/O errors.
 */
public final class CellPayloadBinaryCodec {
    public static final int MAX_STRING_BYTES = 65_536;
    public static final int MAX_COLLECTION_SIZE = 4_096;
    public static final int MAX_OPAQUE_BYTES = OpaqueNbtFallback.MAX_BYTES;
    public static final int MAX_ADAPTER_DEPTH = 16;
    public static final int MAX_ADAPTER_LAYERS = 16;

    private CellPayloadBinaryCodec() {}

    // -------------------------------------------------------------------------
    // Public CellPayload API
    // -------------------------------------------------------------------------

    public static byte[] encode(CellPayload payload) throws IOException {
        Objects.requireNonNull(payload, "payload");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            write(out, payload);
        }
        return baos.toByteArray();
    }

    public static CellPayload decode(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IOException("Empty CellPayload buffer");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            return read(in);
        }
    }

    public static void writeOptional(DataOutput out, Optional<CellPayload> payload) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(payload, "payload");
        if (payload.isPresent()) {
            out.writeBoolean(true);
            write(out, payload.get());
        } else {
            out.writeBoolean(false);
        }
    }

    public static Optional<CellPayload> readOptional(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        return in.readBoolean() ? Optional.of(read(in)) : Optional.empty();
    }

    public static void write(DataOutput out, CellPayload payload) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(payload, "payload");
        out.writeByte(payload.typeTag());
        if (payload instanceof BogeyCellData b) {
            writeBogey(out, b);
        } else if (payload instanceof HeadCellData h) {
            writeHead(out, h);
        } else if (payload instanceof CouplerCellData c) {
            writeCoupler(out, c);
        } else if (payload instanceof DoorCellData d) {
            writeDoor(out, d);
        } else if (payload instanceof ConsoleCellData c) {
            writeConsole(out, c);
        } else if (payload instanceof CustomConsoleCellData cc) {
            writeCustomConsole(out, cc);
        } else if (payload instanceof SignageCellData s) {
            writeSignage(out, s);
        } else if (payload instanceof FreePaintPanelCellData p) {
            writeFreePaintPanel(out, p);
        } else if (payload instanceof FreePaintRoofCellData r) {
            writeFreePaintRoof(out, r);
        } else if (payload instanceof FreePaintOmniCellData om) {
            writeFreePaintOmni(out, om);
        } else if (payload instanceof FreePlaceCellData f) {
            writeFreePlace(out, f);
        } else if (payload instanceof ModelWorkbenchCellData w) {
            writeModelWorkbench(out, w);
        } else if (payload instanceof WorkbenchColliderCellData wc) {
            writeWorkbenchCollider(out, wc);
        } else if (payload instanceof StationDeviceCellData sd) {
            writeStationDevice(out, sd);
        } else if (payload instanceof OpaqueNbtFallback o) {
            writeOpaqueNbt(out, o);
        } else {
            throw new IOException("Unsupported CellPayload type: " + payload.getClass().getName());
        }
    }

    public static CellPayload read(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int tag = in.readUnsignedByte();
        try {
            return readCellBody(in, tag, false);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid CellPayload field (tag=0x" + Integer.toHexString(tag) + "): " + e.getMessage(), e);
        }
    }

    /** Read the expected type without dispatching untrusted tags to an unrelated decoder. */
    public static <T extends CellPayload> T readExpected(DataInput in, int expectedTag, Class<T> type) throws IOException {
        expectTag(in, expectedTag, type.getSimpleName());
        return type.cast(readCellBody(in, expectedTag, true));
    }

    public static void expectTag(DataInput in, int expectedTag, String label) throws IOException {
        int tag = in.readUnsignedByte();
        if (tag != expectedTag) {
            throw new IllegalArgumentException(
                    "Unexpected binary tag for " + label + " (expected 0x" + Integer.toHexString(expectedTag)
                            + "): 0x" + Integer.toHexString(tag));
        }
    }

    private static CellPayload readCellBody(DataInput in, int tag, boolean strict) throws IOException {
        return switch (tag) {
            case CellPayload.TAG_BOGEY -> readBogey(in);
            case CellPayload.TAG_HEAD -> readHead(in);
            case CellPayload.TAG_COUPLER -> readCoupler(in);
            case CellPayload.TAG_DOOR -> readDoor(in);
            case CellPayload.TAG_CONSOLE -> readConsole(in);
            case CellPayload.TAG_CUSTOM_CONSOLE -> readCustomConsole(in);
            case CellPayload.TAG_SIGNAGE -> readSignage(in);
            case CellPayload.TAG_FREE_PAINT_PANEL -> readFreePaintPanel(in);
            case CellPayload.TAG_FREE_PAINT_ROOF -> readFreePaintRoof(in);
            case CellPayload.TAG_FREE_PAINT_OMNI -> readFreePaintOmni(in, strict);
            case CellPayload.TAG_FREE_PLACE -> readFreePlace(in);
            case CellPayload.TAG_MODEL_WORKBENCH -> readModelWorkbench(in);
            case CellPayload.TAG_WORKBENCH_COLLIDER -> readWorkbenchCollider(in);
            case CellPayload.TAG_STATION_DEVICE -> readStationDevice(in);
            case CellPayload.TAG_OPAQUE_NBT -> readOpaqueNbt(in);
            default -> throw new IOException("Unknown CellPayload tag: 0x" + Integer.toHexString(tag));
        };
    }

    // -------------------------------------------------------------------------
    // Public AttachmentPayload API
    // -------------------------------------------------------------------------

    public static byte[] encodeAttachment(AttachmentPayload payload) throws IOException {
        Objects.requireNonNull(payload, "payload");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeAttachment(out, payload);
        }
        return baos.toByteArray();
    }

    public static AttachmentPayload decodeAttachment(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IOException("Empty AttachmentPayload buffer");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            return readAttachment(in);
        }
    }

    public static void writeAttachment(DataOutput out, AttachmentPayload payload) throws IOException {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(payload, "payload");
        out.writeByte(payload.typeTag());
        if (payload instanceof StickerAttachmentPayload s) {
            if (s.fragment() != null) writeFragment(out, s);
            else writeStickerAttachment(out, s);
        } else if (payload instanceof SignageAttachmentPayload sg) {
            writeSignageAttachment(out, sg);
        } else if (payload instanceof OpaqueAttachmentPayload op) {
            writeOpaqueAttachment(out, op);
        } else if (payload instanceof BogeyAttachmentPayload bp) {
            writeBogeyAttachment(out, bp);
        } else {
            throw new IOException("Unsupported AttachmentPayload type: " + payload.getClass().getName());
        }
    }

    public static AttachmentPayload readAttachment(DataInput in) throws IOException {
        Objects.requireNonNull(in, "in");
        int tag = in.readUnsignedByte();
        try {
            return switch (tag) {
                case AttachmentPayload.TAG_STICKER -> readStickerAttachment(in);
                case AttachmentPayload.TAG_DECAL_FRAGMENT -> readFragment(in, false);
                case AttachmentPayload.TAG_LAYERED_DECAL_FRAGMENT -> readFragment(in, true);
                case AttachmentPayload.TAG_SIGNAGE -> readSignageAttachment(in);
                case AttachmentPayload.TAG_OPAQUE -> readOpaqueAttachment(in);
                case AttachmentPayload.TAG_BOGEY -> readBogeyAttachment(in);
                default -> throw new IOException("Unknown AttachmentPayload tag: 0x" + Integer.toHexString(tag));
            };
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid AttachmentPayload field (tag=0x" + Integer.toHexString(tag) + "): " + e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------------------
    // 0x01 BogeyCellData
    // -------------------------------------------------------------------------

    private static void writeBogey(DataOutput out, BogeyCellData b) throws IOException {
        writeUtf(out, b.bogeyTypeId(), 512);
        out.writeInt(b.floorHeight());
        out.writeInt(b.longitudinal());
        out.writeBoolean(b.reversed());
        out.writeBoolean(b.headMounted());
        out.writeBoolean(b.upsideDown());
    }

    private static BogeyCellData readBogey(DataInput in) throws IOException {
        String typeId = readUtf(in, 512);
        int floorHeight = in.readInt();
        int longitudinal = in.readInt();
        boolean reversed = in.readBoolean();
        boolean headMounted = in.readBoolean();
        boolean upsideDown = in.readBoolean();
        return new BogeyCellData(typeId, floorHeight, longitudinal, reversed, headMounted, upsideDown);
    }

    // -------------------------------------------------------------------------
    // 0x02 HeadCellData
    // -------------------------------------------------------------------------

    private static void writeHead(DataOutput out, HeadCellData h) throws IOException {
        out.writeByte(h.subTag());
        if (h instanceof Crh2Head c2) {
            writeUtf(out, c2.number(), 256);
            out.writeBoolean(c2.bogeyEnabled());
            writeBogey(out, c2.bogey());
            writeBytes(out, c2.physicalBogeyOpaque(), Crh2Head.MAX_PHYSICAL_OPAQUE_BYTES);
        } else if (h instanceof Crh1Head c1) {
            out.writeBoolean(c1.hasAnimation());
            out.writeFloat(c1.animFrom());
            out.writeLong(c1.animStartTick());
            out.writeBoolean(c1.animTargetOpen());
        } else if (h instanceof Ss7dHead s7) {
            writeUtf(out, s7.digits(), 32);
            writeUtf(out, s7.bureau(), 128);
            writeUtf(out, s7.depot(), 128);
            out.writeBoolean(s7.depotVisible());
            out.writeBoolean(s7.secondEnd());
        } else if (h instanceof Cr200jFront c200) {
            out.writeBoolean(c200.fairingOpen());
            out.writeBoolean(c200.windShieldActive());
        } else {
            throw new IOException("Unsupported HeadCellData subtype: " + h.getClass().getName());
        }
    }

    private static HeadCellData readHead(DataInput in) throws IOException {
        int sub = in.readUnsignedByte();
        return switch (sub) {
            case HeadCellData.SUB_CRH2 -> {
                String number = readUtf(in, 256);
                boolean bogeyEnabled = in.readBoolean();
                BogeyCellData bogey = readBogey(in);
                byte[] physicalOpaque = readBytes(in, Crh2Head.MAX_PHYSICAL_OPAQUE_BYTES);
                yield new Crh2Head(number, bogeyEnabled, bogey, physicalOpaque);
            }
            case HeadCellData.SUB_CRH1 -> new Crh1Head(
                    in.readBoolean(), in.readFloat(), in.readLong(), in.readBoolean());
            case HeadCellData.SUB_SS7D -> new Ss7dHead(
                    readUtf(in, 32), readUtf(in, 128), readUtf(in, 128),
                    in.readBoolean(), in.readBoolean());
            case HeadCellData.SUB_CR200J -> new Cr200jFront(in.readBoolean(), in.readBoolean());
            default -> throw new IOException("Unknown HeadCellData subTag: 0x" + Integer.toHexString(sub));
        };
    }

    // -------------------------------------------------------------------------
    // 0x03 CouplerCellData
    // -------------------------------------------------------------------------

    private static void writeCoupler(DataOutput out, CouplerCellData c) throws IOException {
        int mask = 0;
        if (c.adapter().isPresent()) mask |= 0x01;
        if (c.rescueKnuckle().isPresent()) mask |= 0x02;
        if (c.endFace25g().isPresent()) mask |= 0x04;
        out.writeByte(mask);
        if (c.adapter().isPresent()) {
            writeAdapter(out, c.adapter().get(), 0);
        }
        if (c.rescueKnuckle().isPresent()) {
            RescueKnuckleState r = c.rescueKnuckle().get();
            out.writeBoolean(r.open());
            out.writeBoolean(r.hasTransition());
            out.writeFloat(r.from());
            out.writeLong(r.changedAt());
            out.writeBoolean(r.hasSyncFlags());
            out.writeBoolean(r.exposed());
            out.writeBoolean(r.coupled());
        }
        if (c.endFace25g().isPresent()) {
            EndFace25gMarkingsData m = c.endFace25g().get();
            writeUtf(out, m.depot(), 256);
            writeUtf(out, m.capacity(), 256);
            writeUtf(out, m.tareWeight(), 256);
            writeUtf(out, m.loadWeight(), 256);
            writeUtf(out, m.totalLength(), 256);
            writeUtf(out, m.conversionLength(), 256);
            writeUtf(out, m.endNumber(), 256);
            for (int i = 0; i < EndFace25gMarkingsData.REPAIR_ROWS; i++) {
                writeUtf(out, m.repairDates().get(i), 256);
            }
            for (int i = 0; i < EndFace25gMarkingsData.REPAIR_ROWS; i++) {
                writeUtf(out, m.repairUnits().get(i), 256);
            }
            out.writeInt(m.emblemColor());
        }
    }

    private static CouplerCellData readCoupler(DataInput in) throws IOException {
        int mask = in.readUnsignedByte();
        if ((mask & ~0x07) != 0) {
            throw new IOException("Invalid CouplerCellData flags mask: 0x" + Integer.toHexString(mask));
        }
        Optional<AdapterRecord> adapter = Optional.empty();
        if ((mask & 0x01) != 0) {
            adapter = Optional.of(readAdapter(in, 0));
        }
        Optional<RescueKnuckleState> rescue = Optional.empty();
        if ((mask & 0x02) != 0) {
            rescue = Optional.of(new RescueKnuckleState(
                    in.readBoolean(), in.readBoolean(), in.readFloat(), in.readLong(),
                    in.readBoolean(), in.readBoolean(), in.readBoolean()));
        }
        Optional<EndFace25gMarkingsData> markings = Optional.empty();
        if ((mask & 0x04) != 0) {
            String depot = readUtf(in, 256);
            String capacity = readUtf(in, 256);
            String tare = readUtf(in, 256);
            String load = readUtf(in, 256);
            String totalLen = readUtf(in, 256);
            String convLen = readUtf(in, 256);
            String endNum = readUtf(in, 256);
            List<String> dates = new ArrayList<>(EndFace25gMarkingsData.REPAIR_ROWS);
            for (int i = 0; i < EndFace25gMarkingsData.REPAIR_ROWS; i++) {
                dates.add(readUtf(in, 256));
            }
            List<String> units = new ArrayList<>(EndFace25gMarkingsData.REPAIR_ROWS);
            for (int i = 0; i < EndFace25gMarkingsData.REPAIR_ROWS; i++) {
                units.add(readUtf(in, 256));
            }
            int emblemColor = in.readInt();
            markings = Optional.of(new EndFace25gMarkingsData(
                    depot, capacity, tare, load, totalLen, convLen, endNum, dates, units, emblemColor));
        }
        return new CouplerCellData(adapter, rescue, markings);
    }

    private static void writeAdapter(DataOutput out, AdapterRecord a, int depth) throws IOException {
        if (depth > MAX_ADAPTER_DEPTH) {
            throw new IOException("AdapterRecord recursion depth exceeded: " + depth);
        }
        writeUtf(out, a.itemId(), 256);
        writeUtf(out, a.firstModel(), 256);
        writeUtf(out, a.secondModel(), 256);
        out.writeDouble(a.thickness());
        out.writeDouble(a.offset().x());
        out.writeDouble(a.offset().y());
        out.writeDouble(a.offset().z());
        List<AdapterRecord> layers = a.layers();
        if (layers.size() > MAX_ADAPTER_LAYERS) {
            throw new IOException("AdapterRecord layer count exceeded: " + layers.size());
        }
        out.writeInt(layers.size());
        for (AdapterRecord layer : layers) {
            writeAdapter(out, layer, depth + 1);
        }
    }

    private static AdapterRecord readAdapter(DataInput in, int depth) throws IOException {
        if (depth > MAX_ADAPTER_DEPTH) {
            throw new IOException("AdapterRecord recursion depth exceeded: " + depth);
        }
        String itemId = readUtf(in, 256);
        String firstModel = readUtf(in, 256);
        String secondModel = readUtf(in, 256);
        double thickness = in.readDouble();
        Point3 offset = new Point3(in.readDouble(), in.readDouble(), in.readDouble());
        int layerCount = readCount(in, MAX_ADAPTER_LAYERS, "AdapterRecord layers");
        if (depth >= MAX_ADAPTER_DEPTH && layerCount > 0) {
            throw new IOException("AdapterRecord nesting exceeds max depth " + MAX_ADAPTER_DEPTH);
        }
        List<AdapterRecord> layers = new ArrayList<>(layerCount);
        for (int i = 0; i < layerCount; i++) {
            layers.add(readAdapter(in, depth + 1));
        }
        return new AdapterRecord(itemId, firstModel, secondModel, thickness, offset, layers);
    }

    // -------------------------------------------------------------------------
    // 0x04 DoorCellData
    // -------------------------------------------------------------------------

    private static void writeDoor(DataOutput out, DoorCellData d) throws IOException {
        out.writeBoolean(d.passengerFrame());
        out.writeBoolean(d.reverseSlide());
        out.writeBoolean(d.open());
        out.writeFloat(d.progress());
        out.writeFloat(d.target());
    }

    private static DoorCellData readDoor(DataInput in) throws IOException {
        return new DoorCellData(
                in.readBoolean(), in.readBoolean(), in.readBoolean(), in.readFloat(), in.readFloat());
    }

    // -------------------------------------------------------------------------
    // 0x05 ConsoleCellData
    // -------------------------------------------------------------------------

    private static void writeConsole(DataOutput out, ConsoleCellData c) throws IOException {
        out.writeBoolean(c.enabled());
        out.writeBoolean(c.automatic());
        out.writeBoolean(c.simple());
        out.writeDouble(c.power());
        out.writeDouble(c.brake());
        out.writeInt(c.reverser());
        out.writeDouble(c.serviceBrake());
        out.writeBoolean(c.parking());
        out.writeBoolean(c.emergencyHandle());
        out.writeBoolean(c.emergencyLatched());
        out.writeBoolean(c.brakeReleased());
        out.writeInt(c.controlValues().size());
        for (Map.Entry<String, Integer> entry : c.controlValues().entrySet()) {
            writeUtf(out, entry.getKey(), ConsoleCellData.MAX_CONTROL_KEY_LENGTH * 4);
            out.writeInt(entry.getValue());
        }
        writeBytes(out, c.pendingTimetableOpaque(), ConsoleCellData.MAX_TIMETABLE_BYTES);
    }

    private static ConsoleCellData readConsole(DataInput in) throws IOException {
        boolean enabled = in.readBoolean();
        boolean automatic = in.readBoolean();
        boolean simple = in.readBoolean();
        double power = in.readDouble();
        double brake = in.readDouble();
        int reverser = in.readInt();
        double serviceBrake = in.readDouble();
        boolean parking = in.readBoolean();
        boolean emergencyHandle = in.readBoolean();
        boolean emergencyLatched = in.readBoolean();
        boolean brakeReleased = in.readBoolean();
        int count = readCount(in, ConsoleCellData.MAX_CONTROL_ENTRIES, "ConsoleCellData controls");
        Map<String, Integer> controls = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String key = readUtf(in, ConsoleCellData.MAX_CONTROL_KEY_LENGTH * 4);
            int val = in.readInt();
            controls.put(key, val);
        }
        byte[] timetable = readBytes(in, ConsoleCellData.MAX_TIMETABLE_BYTES);
        return new ConsoleCellData(enabled, automatic, simple, power, brake, reverser,
                serviceBrake, parking, emergencyHandle, emergencyLatched, brakeReleased,
                controls, timetable);
    }

    // -------------------------------------------------------------------------
    // 0x0F CustomConsoleCellData
    // -------------------------------------------------------------------------

    private static void writeCustomConsole(DataOutput out, CustomConsoleCellData cc) throws IOException {
        writeConsole(out, cc.cabState());
        writeBytes(out, cc.configBytes(), CustomConsoleCellData.MAX_CONFIG_BYTES);
        Set<AssetHash> assets = cc.assetHashes();
        out.writeInt(assets.size());
        for (AssetHash hash : assets) {
            writeUtf(out, hash.hex(), 128);
        }
    }

    private static CustomConsoleCellData readCustomConsole(DataInput in) throws IOException {
        ConsoleCellData cab = readConsole(in);
        byte[] configBytes = readBytes(in, CustomConsoleCellData.MAX_CONFIG_BYTES);
        int assetCount = readCount(in, CustomConsoleCellData.MAX_ASSETS, "CustomConsoleCellData assets");
        Set<AssetHash> assets = new LinkedHashSet<>(assetCount);
        for (int i = 0; i < assetCount; i++) {
            String hex = readUtf(in, 128);
            if (AssetHash.isValidHex(hex)) {
                assets.add(new AssetHash(hex));
            }
        }
        return new CustomConsoleCellData(cab, configBytes, assets);
    }

    // -------------------------------------------------------------------------
    // 0x06 SignageCellData
    // -------------------------------------------------------------------------

    private static void writeSignage(DataOutput out, SignageCellData s) throws IOException {
        out.writeByte(s.subTag());
        if (s instanceof CarriageTypeSign ct) {
            for (int i = 0; i < CarriageTypeSign.FIELD_COUNT; i++) {
                writeUtf(out, ct.fields().get(i), MAX_STRING_BYTES);
            }
            out.writeInt(ct.color());
        } else if (s instanceof CarriageNoSign cn) {
            writeUtf(out, cn.message(), MAX_STRING_BYTES);
            out.writeBoolean(cn.leftSide());
            out.writeInt(cn.color());
        } else if (s instanceof LacqueredBoard lb) {
            out.writeInt(lb.boardType());
            for (int i = 0; i < LacqueredBoard.SLOT_COUNT; i++) {
                writeUtf(out, lb.messages().get(i), MAX_STRING_BYTES);
            }
            out.writeDouble(lb.xOffset());
            out.writeInt(lb.beltColor());
            out.writeInt(lb.textColor());
            out.writeInt(lb.pinyinColor());
        } else if (s instanceof TrainSpeedSign ts) {
            writeUtf(out, ts.content(), MAX_STRING_BYTES);
            out.writeInt(ts.color());
            out.writeFloat(ts.xOffset());
            out.writeFloat(ts.yOffset());
            out.writeBoolean(ts.xRevert());
            out.writeBoolean(ts.yRevert());
        } else if (s instanceof VehicleMarkingPanel vm) {
            writeUtf(out, vm.carriageNumber(), 32);
            for (int i = 0; i < VehicleMarkingPanel.EMU_FIELD_COUNT; i++) {
                writeUtf(out, vm.fields().get(i), 512);
            }
            for (int i = 0; i < VehicleMarkingPanel.SERIES25_FIELD_COUNT; i++) {
                writeUtf(out, vm.series25Fields().get(i), 512);
            }
            out.writeByte(vm.markingStyle().ordinal());
            out.writeInt(vm.markingColor());
            out.writeBoolean(vm.descriptionLeft());
            out.writeInt(vm.markingSlot());
            out.writeInt(vm.harmony0());
            out.writeInt(vm.harmony1());
            writePanelText(out, vm.label0());
            writePanelText(out, vm.label1());
        } else if (s instanceof PassengerPanel pp) {
            writeUtf(out, pp.carriageNumber(), 32);
        } else if (s instanceof GroundStationSign gs) {
            out.writeInt(gs.fontStyle());
            for (int i = 0; i < GroundStationSign.FIELD_COUNT; i++) {
                writeUtf(out, gs.fields().get(i), 512);
            }
        } else {
            throw new IOException("Unsupported SignageCellData subtype: " + s.getClass().getName());
        }
    }

    private static SignageCellData readSignage(DataInput in) throws IOException {
        int sub = in.readUnsignedByte();
        return switch (sub) {
            case SignageCellData.SUB_CARRIAGE_TYPE -> {
                List<String> fields = new ArrayList<>(CarriageTypeSign.FIELD_COUNT);
                for (int i = 0; i < CarriageTypeSign.FIELD_COUNT; i++) {
                    fields.add(readUtf(in, MAX_STRING_BYTES));
                }
                int color = in.readInt();
                yield new CarriageTypeSign(fields, color);
            }
            case SignageCellData.SUB_CARRIAGE_NO -> new CarriageNoSign(
                    readUtf(in, MAX_STRING_BYTES), in.readBoolean(), in.readInt());
            case SignageCellData.SUB_LACQUERED_BOARD -> {
                int boardType = in.readInt();
                List<String> msgs = new ArrayList<>(LacqueredBoard.SLOT_COUNT);
                for (int i = 0; i < LacqueredBoard.SLOT_COUNT; i++) {
                    msgs.add(readUtf(in, MAX_STRING_BYTES));
                }
                double xOffset = in.readDouble();
                int beltColor = in.readInt();
                int textColor = in.readInt();
                int pinyinColor = in.readInt();
                yield new LacqueredBoard(boardType, msgs, xOffset, beltColor, textColor, pinyinColor);
            }
            case SignageCellData.SUB_TRAIN_SPEED -> new TrainSpeedSign(
                    readUtf(in, MAX_STRING_BYTES), in.readInt(),
                    in.readFloat(), in.readFloat(), in.readBoolean(), in.readBoolean());
            case SignageCellData.SUB_VEHICLE_MARKING -> {
                String carriageNumber = readUtf(in, 32);
                List<String> fields = new ArrayList<>(VehicleMarkingPanel.EMU_FIELD_COUNT);
                for (int i = 0; i < VehicleMarkingPanel.EMU_FIELD_COUNT; i++) {
                    fields.add(readUtf(in, 512));
                }
                List<String> s25 = new ArrayList<>(VehicleMarkingPanel.SERIES25_FIELD_COUNT);
                for (int i = 0; i < VehicleMarkingPanel.SERIES25_FIELD_COUNT; i++) {
                    s25.add(readUtf(in, 512));
                }
                MarkingStyle style = readEnumUnchecked(in, MarkingStyle.class, "MarkingStyle");
                int markingColor = in.readInt();
                boolean descLeft = in.readBoolean();
                int markingSlot = in.readInt();
                int h0 = in.readInt();
                int h1 = in.readInt();
                PanelTextRecord l0 = readPanelText(in);
                PanelTextRecord l1 = readPanelText(in);
                yield new VehicleMarkingPanel(
                        carriageNumber, fields, s25, style, markingColor, descLeft, markingSlot, h0, h1, l0, l1);
            }
            case SignageCellData.SUB_PASSENGER_PANEL -> new PassengerPanel(readUtf(in, 32));
            case SignageCellData.SUB_GROUND_STATION -> {
                int fontStyle = in.readInt();
                List<String> fields = new ArrayList<>(GroundStationSign.FIELD_COUNT);
                for (int i = 0; i < GroundStationSign.FIELD_COUNT; i++) {
                    fields.add(readUtf(in, 512));
                }
                yield new GroundStationSign(fontStyle, fields);
            }
            default -> throw new IOException("Unknown SignageCellData subTag: 0x" + Integer.toHexString(sub));
        };
    }

    private static void writePanelText(DataOutput out, PanelTextRecord pt) throws IOException {
        writeUtf(out, pt.text(), 512);
        out.writeFloat(pt.size());
        out.writeInt(pt.x());
        out.writeInt(pt.y());
        writeUtf(out, pt.font(), 512);
        out.writeInt(pt.spacing());
    }

    private static PanelTextRecord readPanelText(DataInput in) throws IOException {
        return new PanelTextRecord(
                readUtf(in, 512), in.readFloat(), in.readInt(), in.readInt(),
                readUtf(in, 512), in.readInt());
    }

    // -------------------------------------------------------------------------
    // 0x07 FreePaintPanelCellData
    // -------------------------------------------------------------------------

    private static void writeFreePaintPanel(DataOutput out, FreePaintPanelCellData p) throws IOException {
        writeUtf(out, p.frontHash(), 80);
        writeUtf(out, p.backHash(), 80);
        out.writeByte(p.resolution().ordinal());
        out.writeByte(p.backMode().ordinal());
        out.writeByte(p.sideMode().ordinal());
        writeUtf(out, p.topHash(), 80);
        writeUtf(out, p.bottomHash(), 80);
        writeUtf(out, p.leftHash(), 80);
        writeUtf(out, p.rightHash(), 80);
        out.writeFloat(p.thickness());
        out.writeFloat(p.depthOffset());
        out.writeInt(p.edgeColorRgb());
        writeUtf(out, p.presetId(), 256);
        writeUtf(out, p.presetName(), 256);
    }

    private static FreePaintPanelCellData readFreePaintPanel(DataInput in) throws IOException {
        String front = readUtf(in, 80);
        String back = readUtf(in, 80);
        Resolution res = readEnumUnchecked(in, Resolution.class, "Resolution");
        BackMode backMode = readEnumUnchecked(in, BackMode.class, "BackMode");
        SideMode sideMode = readEnumUnchecked(in, SideMode.class, "SideMode");
        String top = readUtf(in, 80);
        String bottom = readUtf(in, 80);
        String left = readUtf(in, 80);
        String right = readUtf(in, 80);
        float thickness = in.readFloat();
        float depthOffset = in.readFloat();
        int edgeColor = in.readInt();
        String presetId = readUtf(in, 256);
        String presetName = readUtf(in, 256);
        return new FreePaintPanelCellData(
                front, back, res, backMode, sideMode,
                top, bottom, left, right,
                thickness, depthOffset, edgeColor, presetId, presetName);
    }

    // -------------------------------------------------------------------------
    // 0x08 FreePaintRoofCellData
    // -------------------------------------------------------------------------

    private static final RoofSlot[] ROOF_SLOTS = RoofSlot.values();

    private static void writeFreePaintRoof(DataOutput out, FreePaintRoofCellData r) throws IOException {
        int mask = 0;
        for (RoofSlot slot : ROOF_SLOTS) {
            if (r.hasTexture(slot)) mask |= (1 << slot.ordinal());
        }
        out.writeShort(mask);
        for (RoofSlot slot : ROOF_SLOTS) {
            if ((mask & (1 << slot.ordinal())) != 0) {
                writeUtf(out, r.hash(slot), 80);
            }
        }
        out.writeByte(r.resolution().ordinal());
        out.writeFloat(r.wallHeight());
        out.writeFloat(r.verticalOffset());
        out.writeBoolean(r.gutterEnabled());
        out.writeInt(r.gutterColorRgb());
        out.writeInt(r.edgeColorRgb());
        writeUtf(out, r.presetId(), 256);
        writeUtf(out, r.presetName(), 256);
    }

    private static FreePaintRoofCellData readFreePaintRoof(DataInput in) throws IOException {
        int validMask = (1 << ROOF_SLOTS.length) - 1;
        int mask = in.readUnsignedShort();
        if ((mask & ~validMask) != 0) {
            throw new IllegalArgumentException("Invalid FreePaintRoofCellData slot bitmask: 0x" + Integer.toHexString(mask));
        }
        EnumMap<RoofSlot, String> hashes = new EnumMap<>(RoofSlot.class);
        for (RoofSlot slot : ROOF_SLOTS) {
            if ((mask & (1 << slot.ordinal())) != 0) {
                hashes.put(slot, readUtf(in, 80));
            }
        }
        Resolution res = readEnumUnchecked(in, Resolution.class, "Resolution");
        float wallHeight = in.readFloat();
        float verticalOffset = in.readFloat();
        boolean gutterEnabled = in.readBoolean();
        int gutterColor = in.readInt();
        int edgeColor = in.readInt();
        String presetId = readUtf(in, 256);
        String presetName = readUtf(in, 256);
        return new FreePaintRoofCellData(
                hashes, res, wallHeight, verticalOffset,
                gutterEnabled, gutterColor, edgeColor, presetId, presetName);
    }

    // -------------------------------------------------------------------------
    // 0x0E FreePaintOmniCellData
    // -------------------------------------------------------------------------

    private static void writeFreePaintOmni(DataOutput out, FreePaintOmniCellData o) throws IOException {
        writeUtf(out, o.frontHash(), 80);
        writeUtf(out, o.backHash(), 80);
        writeUtf(out, o.topHash(), 80);
        writeUtf(out, o.bottomHash(), 80);
        writeUtf(out, o.leftHash(), 80);
        writeUtf(out, o.rightHash(), 80);
        out.writeByte(o.resolution().ordinal());
        out.writeFloat(o.sizeX());
        out.writeFloat(o.sizeY());
        out.writeFloat(o.sizeZ());
        out.writeFloat(o.offsetX());
        out.writeFloat(o.offsetY());
        out.writeFloat(o.offsetZ());
        out.writeByte(o.uvMode().id());
        out.writeByte(o.faceMode().id());
        out.writeBoolean(o.noCollision());
        out.writeInt(o.edgeColorRgb());
        writeUtf(out, o.presetId(), 256);
        writeUtf(out, o.presetName(), 256);
    }

    private static FreePaintOmniCellData readFreePaintOmni(DataInput in, boolean strict) throws IOException {
        String front = readUtf(in, 80);
        String back = readUtf(in, 80);
        String top = readUtf(in, 80);
        String bottom = readUtf(in, 80);
        String left = readUtf(in, 80);
        String right = readUtf(in, 80);
        Resolution res = readEnumUnchecked(in, Resolution.class, "Resolution");
        float sx = in.readFloat();
        float sy = in.readFloat();
        float sz = in.readFloat();
        float ox = in.readFloat();
        float oy = in.readFloat();
        float oz = in.readFloat();
        // Old saves fall back on unknown modes. Custom packets have always required valid ordinals.
        FreePaintOmniCellData.UvMode uv = strict
                ? readEnumUnchecked(in, FreePaintOmniCellData.UvMode.class, "UvMode")
                : FreePaintOmniCellData.UvMode.fromId(in.readUnsignedByte());
        FreePaintOmniCellData.FaceMode fm = strict
                ? readEnumUnchecked(in, FreePaintOmniCellData.FaceMode.class, "FaceMode")
                : FreePaintOmniCellData.FaceMode.fromId(in.readUnsignedByte());
        boolean noCol = in.readBoolean();
        int edgeColor = in.readInt();
        String presetId = readUtf(in, 256);
        String presetName = readUtf(in, 256);
        return new FreePaintOmniCellData(
                front, back, top, bottom, left, right,
                res, sx, sy, sz, ox, oy, oz,
                uv, fm, noCol, edgeColor, presetId, presetName);
    }

    // -------------------------------------------------------------------------
    // 0x09 FreePlaceCellData
    // -------------------------------------------------------------------------

    private static void writeFreePlace(DataOutput out, FreePlaceCellData f) throws IOException {
        writeUtf(out, f.modelId(), 256);
        out.writeFloat(f.yaw());
        out.writeFloat(f.pitch());
        out.writeFloat(f.roll());
        out.writeFloat(f.offsetX());
        out.writeFloat(f.offsetY());
        out.writeFloat(f.offsetZ());
    }

    private static FreePlaceCellData readFreePlace(DataInput in) throws IOException {
        return new FreePlaceCellData(
                readUtf(in, 256),
                in.readFloat(), in.readFloat(), in.readFloat(),
                in.readFloat(), in.readFloat(), in.readFloat());
    }

    // -------------------------------------------------------------------------
    // 0x0A ModelWorkbenchCellData
    // -------------------------------------------------------------------------

    private static void writeModelWorkbench(DataOutput out, ModelWorkbenchCellData w) throws IOException {
        // The immutable payload already selected a lossless version and bounded both lists.
        out.writeInt(w.version());
        out.writeBoolean(w.doorOpen());
        out.writeInt(w.roots().size());
        for (WorkbenchNode root : w.roots()) {
            writeWorkbenchNode(out, root, 0, w.version());
        }
        out.writeInt(w.spawnedColliderOffsets().size());
        for (Cell offset : w.spawnedColliderOffsets()) {
            out.writeInt(offset.x());
            out.writeInt(offset.y());
            out.writeInt(offset.z());
        }
    }

    private static ModelWorkbenchCellData readModelWorkbench(DataInput in) throws IOException {
        int version = in.readInt();
        boolean doorOpen = in.readBoolean();
        int rootCount = readCount(in, ModelWorkbenchCellData.MAX_ROOTS, "ModelWorkbench roots");
        List<WorkbenchNode> roots = rootCount == 0 ? List.of() : new ArrayList<>(Math.min(rootCount, 64));
        for (int i = 0; i < rootCount; i++) {
            roots.add(readWorkbenchNode(in, 0, version));
        }
        int offsetCount = readCount(in, ModelWorkbenchCellData.MAX_SPAWNED_COLLIDERS, "ModelWorkbench collider offsets");
        List<Cell> offsets = offsetCount == 0 ? List.of() : new ArrayList<>(Math.min(offsetCount, 256));
        for (int i = 0; i < offsetCount; i++) {
            offsets.add(new Cell(in.readInt(), in.readInt(), in.readInt()));
        }
        return new ModelWorkbenchCellData(roots, version, doorOpen, offsets);
    }

    /** Standalone custom nodes have no scene version prefix and always use the v5 layout. */
    public static void writeWorkbenchNode(DataOutput out, WorkbenchNode node, int depth) throws IOException {
        writeWorkbenchNode(out, node, depth, 5);
    }

    public static WorkbenchNode readWorkbenchNode(DataInput in, int depth) throws IOException {
        return readWorkbenchNode(in, depth, 5);
    }

    private static void writeCollisionBoxes(DataOutput out, List<CollisionBox> boxes, String label) throws IOException {
        if (boxes.size() > WorkbenchNode.MAX_COLLISION_BOXES) {
            throw new IOException(label + " count exceeded: " + boxes.size());
        }
        out.writeInt(boxes.size());
        for (CollisionBox box : boxes) {
            writeUtf(out, box.id(), 192);
            writeUtf(out, box.name(), 512);
            out.writeFloat(box.minX()); out.writeFloat(box.minY()); out.writeFloat(box.minZ());
            out.writeFloat(box.maxX()); out.writeFloat(box.maxY()); out.writeFloat(box.maxZ());
            out.writeBoolean(box.enabled());
        }
    }

    private static List<CollisionBox> readCollisionBoxes(DataInput in, String label) throws IOException {
        int count = readCount(in, WorkbenchNode.MAX_COLLISION_BOXES, label);
        if (count == 0) return List.of();
        List<CollisionBox> boxes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            boxes.add(new CollisionBox(
                    readUtf(in, 192), readUtf(in, 512),
                    in.readFloat(), in.readFloat(), in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat(),
                    in.readBoolean()));
        }
        return boxes;
    }

    private static void writeWorkbenchNode(DataOutput out, WorkbenchNode n, int depth, int wireVersion) throws IOException {
        if (depth < 0 || depth > WorkbenchNode.MAX_DEPTH) {
            throw new IOException("WorkbenchNode depth exceeded: " + depth);
        }
        writeUtf(out, n.id(), 192);
        writeUtf(out, n.name(), 1024);
        out.writeBoolean(n.group());
        out.writeBoolean(n.visible());
        out.writeBoolean(n.locked());
        out.writeFloat(n.posX()); out.writeFloat(n.posY()); out.writeFloat(n.posZ());
        out.writeFloat(n.rotX()); out.writeFloat(n.rotY()); out.writeFloat(n.rotZ());
        out.writeFloat(n.scaleX()); out.writeFloat(n.scaleY()); out.writeFloat(n.scaleZ());
        out.writeFloat(n.pivotX()); out.writeFloat(n.pivotY()); out.writeFloat(n.pivotZ());
        writeUtf(out, n.meshHash(), 128);
        writeUtf(out, n.textureHash(), 128);
        writeUtf(out, n.sourceFormat(), 64);
        out.writeByte(n.nodeType().ordinal());
        out.writeInt(n.doorDurationTicks());

        List<DoorKeyframe> keyframes = n.doorKeyframes();
        if (keyframes.size() > WorkbenchNode.MAX_KEYFRAMES) {
            throw new IOException("WorkbenchNode doorKeyframes count exceeded: " + keyframes.size());
        }
        out.writeInt(keyframes.size());
        for (DoorKeyframe kf : keyframes) {
            out.writeFloat(kf.time());
            out.writeFloat(kf.posX()); out.writeFloat(kf.posY()); out.writeFloat(kf.posZ());
            out.writeFloat(kf.rotX()); out.writeFloat(kf.rotY()); out.writeFloat(kf.rotZ());
        }

        writeCollisionBoxes(out, n.collisionBoxes(), "WorkbenchNode collisionBoxes");
        if (wireVersion >= 2) {
            writeCollisionBoxes(out, n.doorInteractBoxes(), "WorkbenchNode doorInteractBoxes");
        }

        if (wireVersion >= 3) {
            DoorPreset dp = n.doorPreset();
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
            LampSpec ls = n.lampSpec() != null ? n.lampSpec() : LampSpec.NONE;
            out.writeByte(ls.mode().ordinal());
            out.writeFloat(ls.intensity());
            CouplerSpec cs = n.nodeType() == NodeType.COUPLER ? n.couplerSpec() : null;
            if (cs != null) {
                out.writeBoolean(true);
                writeUtf(out, cs.couplerModelId(), 192);
                out.writeByte(cs.facing().ordinal());
                out.writeFloat(cs.pivotX()); out.writeFloat(cs.pivotY()); out.writeFloat(cs.pivotZ());
                out.writeFloat(cs.contactX()); out.writeFloat(cs.contactY()); out.writeFloat(cs.contactZ());
                out.writeFloat(cs.maxExtension());
            } else {
                out.writeBoolean(false);
            }
        }

        List<WorkbenchNode> children = n.children();
        if (children.size() > WorkbenchNode.MAX_CHILDREN) {
            throw new IOException("WorkbenchNode children count exceeded: " + children.size());
        }
        if (depth >= WorkbenchNode.MAX_DEPTH && !children.isEmpty()) {
            throw new IOException("WorkbenchNode children exceed max depth " + WorkbenchNode.MAX_DEPTH);
        }
        out.writeInt(children.size());
        for (WorkbenchNode child : children) {
            writeWorkbenchNode(out, child, depth + 1, wireVersion);
        }
    }

    private static WorkbenchNode readWorkbenchNode(DataInput in, int depth, int wireVersion) throws IOException {
        if (depth < 0 || depth > WorkbenchNode.MAX_DEPTH) {
            throw new IllegalArgumentException("WorkbenchNode depth exceeded: " + depth);
        }
        String id = readUtf(in, 192);
        String name = readUtf(in, 1024);
        boolean group = in.readBoolean();
        boolean visible = in.readBoolean();
        boolean locked = in.readBoolean();
        float px = in.readFloat(), py = in.readFloat(), pz = in.readFloat();
        float rx = in.readFloat(), ry = in.readFloat(), rz = in.readFloat();
        float sx = in.readFloat(), sy = in.readFloat(), sz = in.readFloat();
        float vx = in.readFloat(), vy = in.readFloat(), vz = in.readFloat();
        String meshHash = readUtf(in, 128);
        String textureHash = readUtf(in, 128);
        String sourceFormat = readUtf(in, 64);
        NodeType nodeType = readEnumUnchecked(in, NodeType.class, "NodeType");
        int doorDuration = in.readInt();

        int kfCount = readCount(in, WorkbenchNode.MAX_KEYFRAMES, "WorkbenchNode doorKeyframes");
        List<DoorKeyframe> kfs = kfCount == 0 ? List.of() : new ArrayList<>(kfCount);
        for (int i = 0; i < kfCount; i++) {
            kfs.add(new DoorKeyframe(
                    in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat()));
        }

        List<CollisionBox> cbs = readCollisionBoxes(in, "WorkbenchNode collisionBoxes");
        List<CollisionBox> dibs = wireVersion >= 2
                ? readCollisionBoxes(in, "WorkbenchNode doorInteractBoxes") : List.of();

        DoorPreset doorPreset = null;
        if (wireVersion >= 3 && in.readBoolean()) {
            DoorMotionType mt = readEnumUnchecked(in, DoorMotionType.class, "DoorMotionType");
            DoorDirection mv = readEnumUnchecked(in, DoorDirection.class, "DoorDirection");
            DoorDirection outDir = readEnumUnchecked(in, DoorDirection.class, "DoorDirection");
            doorPreset = new DoorPreset(mt, mv, outDir);
        }

        RenderLayer renderLayer = RenderLayer.AUTO;
        if (wireVersion >= 4) {
            renderLayer = readEnumUnchecked(in, RenderLayer.class, "RenderLayer");
        }

        float glassOpacity = WorkbenchNode.DEFAULT_GLASS_OPACITY;
        LampSpec lampSpec = LampSpec.NONE;
        CouplerSpec couplerSpec = null;
        if (wireVersion >= 5) {
            glassOpacity = in.readFloat();
            LampMode lm = readEnumUnchecked(in, LampMode.class, "LampMode");
            float lampIntensity = in.readFloat();
            lampSpec = new LampSpec(lm, lampIntensity);
            if (in.readBoolean()) {
                String modelId = readUtf(in, 192);
                Face facing = readEnumUnchecked(in, Face.class, "Face");
                float cpx = in.readFloat(), cpy = in.readFloat(), cpz = in.readFloat();
                float ccx = in.readFloat(), ccy = in.readFloat(), ccz = in.readFloat();
                float maxExt = in.readFloat();
                if (nodeType == NodeType.COUPLER) {
                    couplerSpec = new CouplerSpec(modelId, facing, cpx, cpy, cpz, ccx, ccy, ccz, maxExt);
                }
            }
        }

        int chCount = readCount(in, WorkbenchNode.MAX_CHILDREN, "WorkbenchNode children");
        if (depth >= WorkbenchNode.MAX_DEPTH && chCount > 0) {
            throw new IllegalArgumentException("WorkbenchNode children exceed max depth " + WorkbenchNode.MAX_DEPTH);
        }
        List<WorkbenchNode> children = chCount == 0 ? List.of() : new ArrayList<>(Math.min(chCount, 64));
        for (int i = 0; i < chCount; i++) {
            children.add(readWorkbenchNode(in, depth + 1, wireVersion));
        }

        return new WorkbenchNode(
                id, name, group, visible, locked,
                px, py, pz, rx, ry, rz, sx, sy, sz, vx, vy, vz,
                meshHash, textureHash, sourceFormat,
                children, nodeType, doorDuration, kfs, cbs, dibs, doorPreset, renderLayer,
                couplerSpec, lampSpec, glassOpacity);
    }

    // -------------------------------------------------------------------------
    // 0x0B WorkbenchColliderCellData
    // -------------------------------------------------------------------------

    private static void writeWorkbenchCollider(DataOutput out, WorkbenchColliderCellData wc) throws IOException {
        if (wc.anchorOffset().isPresent()) {
            Cell off = wc.anchorOffset().get();
            out.writeBoolean(true);
            out.writeInt(off.x());
            out.writeInt(off.y());
            out.writeInt(off.z());
        } else {
            out.writeBoolean(false);
        }
        writeAabbList(out, wc.staticBoxes());
        writeAabbList(out, wc.doorBoxes());
    }

    private static WorkbenchColliderCellData readWorkbenchCollider(DataInput in) throws IOException {
        Optional<Cell> anchorOffset = in.readBoolean()
                ? Optional.of(new Cell(in.readInt(), in.readInt(), in.readInt()))
                : Optional.empty();
        List<AABB> staticBoxes = readAabbList(in, "WorkbenchCollider staticBoxes");
        List<AABB> doorBoxes = readAabbList(in, "WorkbenchCollider doorBoxes");
        return new WorkbenchColliderCellData(anchorOffset, staticBoxes, doorBoxes);
    }

    private static void writeAabbList(DataOutput out, List<AABB> boxes) throws IOException {
        if (boxes.size() > WorkbenchColliderCellData.MAX_BOXES) {
            throw new IOException("WorkbenchCollider boxes count exceeded: " + boxes.size());
        }
        out.writeInt(boxes.size());
        for (AABB b : boxes) {
            if (!Double.isFinite(b.minX()) || !Double.isFinite(b.minY()) || !Double.isFinite(b.minZ())
                    || !Double.isFinite(b.maxX()) || !Double.isFinite(b.maxY()) || !Double.isFinite(b.maxZ())) {
                throw new IOException("Non-finite AABB coordinate in WorkbenchColliderCellData");
            }
            out.writeDouble(b.minX());
            out.writeDouble(b.minY());
            out.writeDouble(b.minZ());
            out.writeDouble(b.maxX());
            out.writeDouble(b.maxY());
            out.writeDouble(b.maxZ());
        }
    }

    private static List<AABB> readAabbList(DataInput in, String label) throws IOException {
        int count = readCount(in, WorkbenchColliderCellData.MAX_BOXES, label);
        List<AABB> boxes = count == 0 ? List.of() : new ArrayList<>(Math.min(count, 64));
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
    // 0x0C StationDeviceCellData
    // -------------------------------------------------------------------------

    private static void writeStationDevice(DataOutput out, StationDeviceCellData sd) throws IOException {
        out.writeByte(sd.kind().ordinal());
        out.writeInt(sd.timer());
        out.writeBoolean(sd.flag());
        out.writeBoolean(sd.secondaryFlag());
        out.writeFloat(sd.progress());
        writeUtf(out, sd.extraTag(), 1024);
    }

    private static StationDeviceCellData readStationDevice(DataInput in) throws IOException {
        DeviceKind kind = readEnumUnchecked(in, DeviceKind.class, "DeviceKind");
        return new StationDeviceCellData(
                kind, in.readInt(), in.readBoolean(), in.readBoolean(), in.readFloat(), readUtf(in, 1024));
    }

    // -------------------------------------------------------------------------
    // 0x0D OpaqueNbtFallback
    // -------------------------------------------------------------------------

    private static void writeOpaqueNbt(DataOutput out, OpaqueNbtFallback o) throws IOException {
        writeUtf(out, o.blockEntityTypeId(), 1024);
        writeBytes(out, o.gzippedNbt(), OpaqueNbtFallback.MAX_BYTES);
    }

    private static OpaqueNbtFallback readOpaqueNbt(DataInput in) throws IOException {
        String typeId = readUtf(in, 1024);
        byte[] bytes = readBytes(in, OpaqueNbtFallback.MAX_BYTES);
        return new OpaqueNbtFallback(typeId, bytes);
    }

    // -------------------------------------------------------------------------
    // AttachmentPayload codecs (0x01..0x03)
    // -------------------------------------------------------------------------

    private static void writeBogeyAttachment(DataOutput out, BogeyAttachmentPayload b) throws IOException {
        out.writeLong(b.id().getMostSignificantBits());
        out.writeLong(b.id().getLeastSignificantBits());
        out.writeInt(b.anchorCell().x());
        out.writeInt(b.anchorCell().y());
        out.writeInt(b.anchorCell().z());
        writeBogey(out, b.bogey());
        out.writeBoolean(b.xAxis());
    }

    private static BogeyAttachmentPayload readBogeyAttachment(DataInput in) throws IOException {
        UUID id = new UUID(in.readLong(), in.readLong());
        Cell anchor = new Cell(in.readInt(), in.readInt(), in.readInt());
        BogeyCellData bogey = readBogey(in);
        boolean xAxis = in.readBoolean();
        return new BogeyAttachmentPayload(id, anchor, bogey, xAxis);
    }

    private static void writeStickerAttachment(DataOutput out, StickerAttachmentPayload s) throws IOException {
        out.writeLong(s.id().getMostSignificantBits());
        out.writeLong(s.id().getLeastSignificantBits());
        out.writeByte(s.kind().ordinal());
        out.writeByte(s.faceDir().ordinal());
        out.writeInt(s.anchorCell().x());
        out.writeInt(s.anchorCell().y());
        out.writeInt(s.anchorCell().z());
        WindowParams w = s.window();
        out.writeInt(w.frameColorRgb());
        out.writeInt(w.glassColorRgb());
        out.writeFloat(w.glassAlpha());
        out.writeFloat(w.frameThickness());
        out.writeFloat(w.cornerRadius());
        out.writeFloat(w.width());
        out.writeFloat(w.height());
        out.writeFloat(w.offsetU());
        out.writeFloat(w.offsetV());
        DecalParams d = s.decal();
        writeUtf(out, d.imageHash(), 512);
        out.writeFloat(d.width());
        out.writeFloat(d.height());
        out.writeFloat(d.rotationDegrees());
        out.writeFloat(d.offsetU());
        out.writeFloat(d.offsetV());
        out.writeLong(s.revision());
    }

    /** Read a tagged network sticker. Reject other attachment types before decoding any fields. */
    public static StickerAttachmentPayload readExpectedSticker(DataInput in) throws IOException {
        return switch (in.readUnsignedByte()) {
            case AttachmentPayload.TAG_DECAL_FRAGMENT -> readFragment(in, false);
            case AttachmentPayload.TAG_LAYERED_DECAL_FRAGMENT -> readFragment(in, true);
            case AttachmentPayload.TAG_STICKER -> readStickerAttachment(in);
            default -> throw new IOException("Expected sticker payload");
        };
    }

    // A distinct tag keeps existing window/legacy image records byte-for-byte compatible.
    private static void writeFragment(DataOutput out, StickerAttachmentPayload s) throws IOException {
        out.writeLong(s.id().getMostSignificantBits());
        out.writeLong(s.id().getLeastSignificantBits());
        out.writeByte(s.faceDir().ordinal());
        out.writeInt(s.anchorCell().x());
        out.writeInt(s.anchorCell().y());
        out.writeInt(s.anchorCell().z());
        out.writeLong(s.revision());
        out.write(java.util.HexFormat.of().parseHex(s.decal().imageHash()));
        out.writeFloat(s.decal().width());
        out.writeFloat(s.decal().height());
        out.writeFloat(s.decal().rotationDegrees());
        var f = s.fragment();
        out.writeLong(f.placementId().getMostSignificantBits());
        out.writeLong(f.placementId().getLeastSignificantBits());
        if (f.layer() != 0) out.writeLong(f.layer());
        writeUtf(out, f.partKey(), 1024);
        f.mesh().write(out);
    }

    private static StickerAttachmentPayload readFragment(DataInput in, boolean layered) throws IOException {
        UUID id = new UUID(in.readLong(), in.readLong());
        Face facing = readEnumUnchecked(in, Face.class, "Face");
        Cell anchor = new Cell(in.readInt(), in.readInt(), in.readInt());
        long revision = in.readLong();
        byte[] hash = new byte[32];
        in.readFully(hash);
        var decal = new DecalParams(java.util.HexFormat.of().formatHex(hash),
                in.readFloat(), in.readFloat(), in.readFloat(), 0, 0);
        UUID placement = new UUID(in.readLong(), in.readLong());
        long layer = layered ? in.readLong() : 0;
        var patch = new DecalFragment(placement, readUtf(in, 1024), DecalFragment.Mesh.read(in), layer);
        return new StickerAttachmentPayload(id, StickerAttachmentPayload.Kind.DECAL, facing, anchor,
                WindowParams.DEFAULT, decal, revision, patch);
    }

    private static StickerAttachmentPayload readStickerAttachment(DataInput in) throws IOException {
        UUID id = new UUID(in.readLong(), in.readLong());
        Kind kind = readEnumUnchecked(in, Kind.class, "StickerAttachmentPayload.Kind");
        Face faceDir = readEnumUnchecked(in, Face.class, "Face");
        Cell anchorCell = new Cell(in.readInt(), in.readInt(), in.readInt());
        WindowParams window = new WindowParams(
                in.readInt(), in.readInt(), in.readFloat(), in.readFloat(), in.readFloat(),
                in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat());
        DecalParams decal = new DecalParams(
                readUtf(in, 512), in.readFloat(), in.readFloat(), in.readFloat(),
                in.readFloat(), in.readFloat());
        long revision = in.readLong();
        return new StickerAttachmentPayload(id, kind, faceDir, anchorCell, window, decal, revision);
    }

    private static void writeSignageAttachment(DataOutput out, SignageAttachmentPayload s) throws IOException {
        writeUtf(out, s.kind(), 256);
        out.writeByte(s.facing().ordinal());
        out.writeBoolean(s.leftSide());
        out.writeInt(s.slot());
        writeUtf(out, s.text(), 512);
        writeUtf(out, s.fontId(), 512);
        out.writeInt(s.colorRgb());
        out.writeFloat(s.scale());
        out.writeFloat(s.offsetU());
        out.writeFloat(s.offsetV());
        if (s.signageData().isPresent()) {
            out.writeBoolean(true);
            writeSignage(out, s.signageData().get());
        } else {
            out.writeBoolean(false);
        }
    }

    private static SignageAttachmentPayload readSignageAttachment(DataInput in) throws IOException {
        String kind = readUtf(in, 256);
        Face facing = readEnumUnchecked(in, Face.class, "Face");
        boolean leftSide = in.readBoolean();
        int slot = in.readInt();
        String text = readUtf(in, 512);
        String fontId = readUtf(in, 512);
        int colorRgb = in.readInt();
        float scale = in.readFloat();
        float offsetU = in.readFloat();
        float offsetV = in.readFloat();
        Optional<SignageCellData> signageData = in.readBoolean()
                ? Optional.of(readSignage(in))
                : Optional.empty();
        return new SignageAttachmentPayload(
                kind, facing, leftSide, slot, text, fontId, colorRgb, scale, offsetU, offsetV, signageData);
    }

    private static void writeOpaqueAttachment(DataOutput out, OpaqueAttachmentPayload o) throws IOException {
        writeUtf(out, o.kindId(), 512);
        writeBytes(out, o.data(), OpaqueAttachmentPayload.MAX_BYTES);
    }

    private static OpaqueAttachmentPayload readOpaqueAttachment(DataInput in) throws IOException {
        String kindId = readUtf(in, 512);
        byte[] data = readBytes(in, OpaqueAttachmentPayload.MAX_BYTES);
        return new OpaqueAttachmentPayload(kindId, data);
    }

    // -------------------------------------------------------------------------
    // Primitive bounded I/O helpers
    // -------------------------------------------------------------------------

    private static void writeUtf(DataOutput out, String s, int maxBytes) throws IOException {
        String safe = s == null ? "" : s;
        byte[] bytes = safe.getBytes(StandardCharsets.UTF_8);
        int cap = Math.min(maxBytes, MAX_STRING_BYTES);
        if (bytes.length > cap) {
            throw new IOException("UTF-8 string exceeds max length " + cap + ": " + bytes.length);
        }
        out.writeInt(bytes.length);
        if (bytes.length > 0) {
            out.write(bytes);
        }
    }

    private static String readUtf(DataInput in, int maxBytes) throws IOException {
        int cap = Math.min(maxBytes, MAX_STRING_BYTES);
        int len = in.readInt();
        if (len < 0 || len > cap) {
            throw new IllegalArgumentException("UTF-8 string length out of bounds (max=" + cap + "): " + len);
        }
        if (len == 0) return "";
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeBytes(DataOutput out, byte[] data, int maxBytes) throws IOException {
        int cap = Math.min(maxBytes, MAX_OPAQUE_BYTES);
        if (data.length > cap) {
            throw new IOException("Byte array exceeds max length " + cap + ": " + data.length);
        }
        out.writeInt(data.length);
        if (data.length > 0) {
            out.write(data);
        }
    }

    private static byte[] readBytes(DataInput in, int maxBytes) throws IOException {
        int cap = Math.min(maxBytes, MAX_OPAQUE_BYTES);
        int len = in.readInt();
        if (len < 0 || len > cap) {
            throw new IOException("Byte array length out of bounds (max=" + cap + "): " + len);
        }
        if (len == 0) return new byte[0];
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return bytes;
    }

    private static int readCount(DataInput in, int max, String label) throws IOException {
        int cap = Math.min(max, MAX_COLLECTION_SIZE);
        int count = in.readInt();
        if (count < 0 || count > cap) {
            throw new IllegalArgumentException(label + " count out of bounds (max=" + cap + "): " + count);
        }
        return count;
    }
}
