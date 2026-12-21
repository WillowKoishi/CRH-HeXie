package willow.train.hexie.mc.neoforge1211.itrains;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.panel.ITrainsCouplerEnd;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsConsistOp;
import willow.train.hexie.itrains.ITrainsDragOp;
import willow.train.hexie.itrains.ITrainsService;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.itrains.ITrainsTemplateModel;
import willow.train.hexie.mc.neoforge1211.network.PacketBuffers;

/** Wire data for one iTrains session. Each message starts with the same VarInt session ID. */
record ITrainsPacket<T>(int sessionId, T body) {
    private static final int MAX_EXTRA_FACETS = 32;
    private static final int MAX_EXTRA_FACET_ENTRIES = 64;
    private static final int MAX_CONSIST_MSG_ARGS = 8;

    static byte[] encode(int sessionId, Consumer<FriendlyByteBuf> writer) {
        return PacketBuffers.encode(buf -> {
            buf.writeVarInt(sessionId);
            writer.accept(buf);
        });
    }

    static byte[] idOnly(int sessionId) {
        return PacketBuffers.encode(buf -> buf.writeVarInt(sessionId));
    }

    static <T> ITrainsPacket<T> decode(byte[] payload, Function<FriendlyByteBuf, T> reader) {
        return PacketBuffers.decode(payload, buf -> new ITrainsPacket<>(buf.readVarInt(), reader.apply(buf)));
    }

    record Open(ITrainsSnapshot.SessionBundle bundle, @Nullable StaticCarriageDiscovery benchArea) {
        void write(FriendlyByteBuf buf) {
            writeSessionBundleBuf(buf, bundle);
            if (bundle.isRunning()) return;
            buf.writeBlockPos(benchArea.benchPos());
            buf.writeBlockPos(benchArea.min());
            buf.writeBlockPos(benchArea.max());
        }

        static Open read(FriendlyByteBuf buf) {
            ITrainsSnapshot.SessionBundle bundle = readSessionBundleBuf(buf);
            return new Open(bundle, bundle.isRunning() ? null
                    : new StaticCarriageDiscovery(buf.readBlockPos(), buf.readBlockPos(), buf.readBlockPos()));
        }
    }

    record Apply(
            int carriageIndex,
            ITrainsService.Action action,
            ITrainsTemplateModel data,
            int categoryMask,
            Map<String, Map<String, String>> extraFacets) {
        Apply {
            carriageIndex = Math.max(0, carriageIndex);
            if (action == null) action = ITrainsService.Action.APPLY_SINGLE;
            if (data == null) data = ITrainsTemplateModel.DEFAULT;
            categoryMask &= ITrainsCategory.ALL_MASK;
            if (extraFacets == null) extraFacets = Map.of();
        }

        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(carriageIndex);
            buf.writeEnum(action);
            ITrainsTemplateNbtCodec.writeBuf(buf, data);
            buf.writeVarInt(categoryMask);
            writeExtraFacetMapBuf(buf, extraFacets);
        }

        static Apply read(FriendlyByteBuf buf) {
            return new Apply(buf.readVarInt(), buf.readEnum(ITrainsService.Action.class),
                    ITrainsTemplateNbtCodec.readBuf(buf), buf.readVarInt(), readExtraFacetMapBuf(buf));
        }
    }

    record Applied(int carriageIndex, ITrainsService.Action action, int mask, ITrainsService.ApplyResult result) {
        Applied {
            carriageIndex = Math.max(0, carriageIndex);
            if (action == null) action = ITrainsService.Action.APPLY_SINGLE;
            mask &= ITrainsCategory.ALL_MASK;
        }

        void write(FriendlyByteBuf buf) {
            buf.writeVarInt(carriageIndex);
            buf.writeEnum(action);
            buf.writeVarInt(mask);
            writeApplyResultBuf(buf, result);
        }

        static Applied read(FriendlyByteBuf buf) {
            return new Applied(buf.readVarInt(), buf.readEnum(ITrainsService.Action.class),
                    buf.readVarInt(), readApplyResultBuf(buf));
        }
    }

    static void writeSessionBundleBuf(FriendlyByteBuf buf, ITrainsSnapshot.SessionBundle bundle) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(bundle, "bundle");
        writeConsistSummaryBuf(buf, bundle.consist());
        List<ITrainsSnapshot.CarriageSnapshot> carriages = bundle.carriages();
        buf.writeVarInt(carriages.size());
        for (ITrainsSnapshot.CarriageSnapshot car : carriages) {
            writeCarriageSnapshotBuf(buf, car);
        }
        ITrainsTemplateModel tpl = bundle.itemTemplate();
        buf.writeBoolean(tpl != null);
        if (tpl != null) {
            ITrainsTemplateNbtCodec.writeBuf(buf, tpl);
        }
    }

    static ITrainsSnapshot.SessionBundle readSessionBundleBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        ITrainsSnapshot.ConsistSummary consist = readConsistSummaryBuf(buf);
        int count = PacketBuffers.readCount(buf, 1, ITrainsSnapshot.MAX_CARRIAGES);
        List<ITrainsSnapshot.CarriageSnapshot> carriages = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            carriages.add(readCarriageSnapshotBuf(buf));
        }
        ITrainsTemplateModel tpl = buf.readBoolean() ? ITrainsTemplateNbtCodec.readBuf(buf) : null;
        return new ITrainsSnapshot.SessionBundle(consist, carriages, tpl);
    }

    static void writeConsistResultBuf(FriendlyByteBuf buf, ITrainsConsistOp.Result result) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(result, "result");
        buf.writeBoolean(result.success());
        buf.writeEnum(result.action());
        buf.writeEnum(result.errorCode());
        buf.writeVarInt(result.fromIndex());
        buf.writeVarInt(result.toIndex());
        buf.writeVarInt(result.activeIndex());
        buf.writeBoolean(result.trainStopped());
        buf.writeUtf(result.messageKey(), 128);
        List<String> args = result.messageArgs();
        int argCount = Math.min(MAX_CONSIST_MSG_ARGS, args.size());
        buf.writeVarInt(argCount);
        for (int i = 0; i < argCount; i++) {
            buf.writeUtf(args.get(i), 128);
        }
        List<ITrainsConsistOp.CarriageEnds> ends = result.updatedEnds();
        int endCount = Math.min(ITrainsSnapshot.MAX_CARRIAGES, ends.size());
        buf.writeVarInt(endCount);
        for (int i = 0; i < endCount; i++) {
            writeCouplerEndBuf(buf, ends.get(i).leftEnd());
            writeCouplerEndBuf(buf, ends.get(i).rightEnd());
        }
    }

    static ITrainsConsistOp.Result readConsistResultBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        boolean success = buf.readBoolean();
        ITrainsConsistOp.Action action = buf.readEnum(ITrainsConsistOp.Action.class);
        ITrainsConsistOp.ErrorCode errorCode = buf.readEnum(ITrainsConsistOp.ErrorCode.class);
        int fromIndex = buf.readVarInt();
        int toIndex = buf.readVarInt();
        int activeIndex = buf.readVarInt();
        boolean trainStopped = buf.readBoolean();
        String messageKey = buf.readUtf(128);
        int argCount = PacketBuffers.readCount(buf, 0, MAX_CONSIST_MSG_ARGS);
        List<String> args = new ArrayList<>(argCount);
        for (int i = 0; i < argCount; i++) {
            args.add(buf.readUtf(128));
        }
        int endCount = PacketBuffers.readCount(buf, 0, ITrainsSnapshot.MAX_CARRIAGES);
        List<ITrainsConsistOp.CarriageEnds> ends = new ArrayList<>(endCount);
        for (int i = 0; i < endCount; i++) {
            ITrainsCouplerEnd left = readCouplerEndBuf(buf);
            ITrainsCouplerEnd right = readCouplerEndBuf(buf);
            ends.add(new ITrainsConsistOp.CarriageEnds(left, right));
        }
        return new ITrainsConsistOp.Result(
                success, action, errorCode, fromIndex, toIndex, activeIndex, trainStopped, messageKey, args, ends);
    }

    static void writeDragOpBuf(FriendlyByteBuf buf, ITrainsDragOp op) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(op, "op");
        boolean isSticker = op instanceof ITrainsDragOp.MoveSticker;
        buf.writeBoolean(isSticker);
        buf.writeBoolean(op.running());
        if (op.running()) {
            buf.writeUUID(op.carriageId());
        } else {
            writeCellBuf(buf, op.staticOrigin());
        }
        if (op instanceof ITrainsDragOp.MoveSticker ms) {
            buf.writeUUID(ms.stickerId());
            buf.writeFloat(ms.offsetU());
            buf.writeFloat(ms.offsetV());
        } else if (op instanceof ITrainsDragOp.MoveFreePlace fp) {
            writeCellBuf(buf, fp.targetCell());
            buf.writeFloat(fp.offsetX());
            buf.writeFloat(fp.offsetY());
            buf.writeFloat(fp.offsetZ());
        }
    }

    static ITrainsDragOp readDragOpBuf(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        boolean isSticker = buf.readBoolean();
        boolean running = buf.readBoolean();
        UUID carriageId = running ? buf.readUUID() : null;
        Cell staticOrigin = running ? null : readCellBuf(buf);
        if (isSticker) {
            UUID stickerId = buf.readUUID();
            float offsetU = buf.readFloat();
            float offsetV = buf.readFloat();
            return new ITrainsDragOp.MoveSticker(running, carriageId, staticOrigin, stickerId, offsetU, offsetV);
        }
        Cell targetCell = readCellBuf(buf);
        float offsetX = buf.readFloat();
        float offsetY = buf.readFloat();
        float offsetZ = buf.readFloat();
        return new ITrainsDragOp.MoveFreePlace(
                running, carriageId, staticOrigin, targetCell, offsetX, offsetY, offsetZ);
    }

    private static void writeConsistSummaryBuf(FriendlyByteBuf buf, ITrainsSnapshot.ConsistSummary s) {
        writeOptionalUuidBuf(buf, s.trainId());
        ITrainsText.TRAIN.write(buf, s.trainName());
        buf.writeVarInt(s.windowStart());
        buf.writeVarInt(s.totalConsistSize());
        buf.writeVarInt(s.activeIndex());
        buf.writeVarInt(s.clickedIndex());
        buf.writeBoolean(s.supportsConsistEdit());
        buf.writeBoolean(s.trainStopped());
        buf.writeBoolean(s.openedWithOffhand());
        buf.writeBoolean(s.hasBoundaryBeforeFirst());
        if (s.hasBoundaryBeforeFirst()) {
            writeCouplerEndBuf(buf, s.boundaryBeforeFirst());
        }
        buf.writeBoolean(s.hasBoundaryAfterLast());
        if (s.hasBoundaryAfterLast()) {
            writeCouplerEndBuf(buf, s.boundaryAfterLast());
        }
    }

    private static ITrainsSnapshot.ConsistSummary readConsistSummaryBuf(FriendlyByteBuf buf) {
        UUID trainId = readOptionalUuidBuf(buf);
        String trainName = ITrainsText.TRAIN.read(buf);
        int windowStart = buf.readVarInt();
        int totalConsistSize = buf.readVarInt();
        int activeIndex = buf.readVarInt();
        int clickedIndex = buf.readVarInt();
        boolean supportsConsistEdit = buf.readBoolean();
        boolean trainStopped = buf.readBoolean();
        boolean openedWithOffhand = buf.readBoolean();
        boolean hasLeft = buf.readBoolean();
        ITrainsCouplerEnd left = hasLeft ? readCouplerEndBuf(buf) : ITrainsCouplerEnd.NONE;
        boolean hasRight = buf.readBoolean();
        ITrainsCouplerEnd right = hasRight ? readCouplerEndBuf(buf) : ITrainsCouplerEnd.NONE;
        return new ITrainsSnapshot.ConsistSummary(
                trainId, trainName, windowStart, totalConsistSize, activeIndex, clickedIndex,
                supportsConsistEdit, trainStopped, openedWithOffhand, hasLeft, left, hasRight, right);
    }

    private static void writeCarriageSnapshotBuf(FriendlyByteBuf buf, ITrainsSnapshot.CarriageSnapshot c) {
        buf.writeBoolean(c.running());
        writeOptionalUuidBuf(buf, c.trainId());
        writeOptionalUuidBuf(buf, c.carriageId());
        buf.writeBoolean(c.staticOrigin() != null);
        if (c.staticOrigin() != null) {
            writeCellBuf(buf, c.staticOrigin());
        }
        buf.writeVarInt(c.consistIndex());
        buf.writeEnum(c.role());
        writeStructureBuf(buf, c.structure());
        writeCouplerEndBuf(buf, c.leftEnd());
        writeCouplerEndBuf(buf, c.rightEnd());
        writeTargetCountsBuf(buf, c.counts());
        ITrainsTemplateNbtCodec.writeBuf(buf, c.data());
        List<ITrainsSnapshot.ExtraFacetSnapshot> extras = c.extraFacets();
        int count = Math.min(MAX_EXTRA_FACETS, extras.size());
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            writeExtraFacetSnapshotBuf(buf, extras.get(i));
        }
    }

    private static ITrainsSnapshot.CarriageSnapshot readCarriageSnapshotBuf(FriendlyByteBuf buf) {
        boolean running = buf.readBoolean();
        UUID trainId = readOptionalUuidBuf(buf);
        UUID carriageId = readOptionalUuidBuf(buf);
        Cell staticOrigin = buf.readBoolean() ? readCellBuf(buf) : null;
        int consistIndex = buf.readVarInt();
        ITrainsSnapshot.CarriageRole role = buf.readEnum(ITrainsSnapshot.CarriageRole.class);
        ITrainsSnapshot.CarriageStructure structure = readStructureBuf(buf);
        ITrainsCouplerEnd leftEnd = readCouplerEndBuf(buf);
        ITrainsCouplerEnd rightEnd = readCouplerEndBuf(buf);
        ITrainsSnapshot.TargetCounts counts = readTargetCountsBuf(buf);
        ITrainsTemplateModel data = ITrainsTemplateNbtCodec.readBuf(buf);
        int extraCount = PacketBuffers.readCount(buf, 0, MAX_EXTRA_FACETS);
        List<ITrainsSnapshot.ExtraFacetSnapshot> extras = new ArrayList<>(extraCount);
        for (int i = 0; i < extraCount; i++) {
            extras.add(readExtraFacetSnapshotBuf(buf));
        }
        return new ITrainsSnapshot.CarriageSnapshot(
                running, trainId, carriageId, staticOrigin, consistIndex, role,
                structure, leftEnd, rightEnd, counts, data, extras);
    }

    private static void writeStructureBuf(FriendlyByteBuf buf, ITrainsSnapshot.CarriageStructure st) {
        buf.writeBoolean(st.running());
        buf.writeBoolean(false); // Reserved legacy discovery flag; keep the carriage record layout stable.
        buf.writeVarInt(st.scannedBlocks());
        buf.writeVarInt(st.lengthBlocks());
        buf.writeVarInt(st.widthBlocks());
        buf.writeVarInt(st.heightBlocks());
        buf.writeBoolean(st.alongX());
    }

    private static ITrainsSnapshot.CarriageStructure readStructureBuf(FriendlyByteBuf buf) {
        boolean running = buf.readBoolean();
        buf.readBoolean(); // Reserved legacy discovery flag.
        return new ITrainsSnapshot.CarriageStructure(
                running,
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readBoolean());
    }

    private static void writeTargetCountsBuf(FriendlyByteBuf buf, ITrainsSnapshot.TargetCounts t) {
        buf.writeVarInt(t.carriageType());
        buf.writeVarInt(t.lacqueredBoard());
        buf.writeVarInt(t.carriageNo());
        buf.writeVarInt(t.trainSpeed());
        buf.writeVarInt(t.modernMarking());
        buf.writeVarInt(t.panelText());
        buf.writeVarInt(t.electronicNumber());
        buf.writeVarInt(t.crh2Head());
        buf.writeVarInt(t.ss7dHead());
        buf.writeVarInt(t.endFace25g());
        buf.writeVarInt(t.mid25z());
        buf.writeVarInt(t.window25z());
        buf.writeVarInt(t.ss7dCarport());
        buf.writeVarInt(t.bogey());
        buf.writeVarInt(t.extraFacets());
    }

    private static ITrainsSnapshot.TargetCounts readTargetCountsBuf(FriendlyByteBuf buf) {
        return new ITrainsSnapshot.TargetCounts(
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt());
    }

    private static void writeCouplerEndBuf(FriendlyByteBuf buf, @Nullable ITrainsCouplerEnd end) {
        ITrainsCouplerEnd safe = end == null ? ITrainsCouplerEnd.NONE : end;
        buf.writeBoolean(safe.present());
        if (safe.present()) {
            buf.writeBoolean(safe.rigid());
            buf.writeBoolean(safe.available());
            buf.writeBoolean(safe.directOnly());
            buf.writeBoolean(safe.hasAdapter());
            buf.writeUtf(safe.model(), ITrainsCouplerEnd.MAX_MODEL_LEN);
            buf.writeUtf(safe.effectiveModel(), ITrainsCouplerEnd.MAX_MODEL_LEN);
        }
    }

    private static ITrainsCouplerEnd readCouplerEndBuf(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return ITrainsCouplerEnd.NONE;
        return new ITrainsCouplerEnd(
                true,
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readUtf(ITrainsCouplerEnd.MAX_MODEL_LEN),
                buf.readUtf(ITrainsCouplerEnd.MAX_MODEL_LEN));
    }

    private static void writeExtraFacetSnapshotBuf(FriendlyByteBuf buf, ITrainsSnapshot.ExtraFacetSnapshot facet) {
        ITrainsText.FACET_KEY.write(buf, facet.facetId());
        ITrainsText.FACET_KEY.write(buf, facet.displayKey());
        buf.writeVarInt(facet.hitCount());
        writeStringMapBuf(buf, facet.values());
    }

    private static ITrainsSnapshot.ExtraFacetSnapshot readExtraFacetSnapshotBuf(FriendlyByteBuf buf) {
        String facetId = ITrainsText.FACET_KEY.read(buf);
        String displayKey = ITrainsText.FACET_KEY.read(buf);
        int hitCount = buf.readVarInt();
        Map<String, String> values = readStringMapBuf(buf);
        return new ITrainsSnapshot.ExtraFacetSnapshot(facetId, displayKey, hitCount, values);
    }

    private static void writeExtraFacetMapBuf(
            FriendlyByteBuf buf, Map<String, Map<String, String>> facets) {
        writeMap(buf, facets, MAX_EXTRA_FACETS, ITrainsPacket::writeStringMapBuf);
    }

    private static Map<String, Map<String, String>> readExtraFacetMapBuf(FriendlyByteBuf buf) {
        return readMap(buf, MAX_EXTRA_FACETS, ITrainsPacket::readStringMapBuf);
    }

    private static void writeStringMapBuf(FriendlyByteBuf buf, @Nullable Map<String, String> values) {
        writeMap(buf, values, MAX_EXTRA_FACET_ENTRIES, ITrainsText.SIGN::writeClean);
    }

    private static Map<String, String> readStringMapBuf(FriendlyByteBuf buf) {
        return readMap(buf, MAX_EXTRA_FACET_ENTRIES, ITrainsText.SIGN::readClean);
    }

    private static <T> void writeMap(
            FriendlyByteBuf buf, @Nullable Map<String, T> values, int limit, BiConsumer<FriendlyByteBuf, T> writer) {
        int count = values == null ? 0 : Math.min(limit, values.size());
        buf.writeVarInt(count);
        if (count == 0) return;
        for (Map.Entry<String, T> entry : values.entrySet()) {
            ITrainsText.FACET_KEY.writeClean(buf, entry.getKey());
            writer.accept(buf, entry.getValue());
            if (--count == 0) break;
        }
    }

    private static <T> Map<String, T> readMap(FriendlyByteBuf buf, int limit, Function<FriendlyByteBuf, T> reader) {
        int count = PacketBuffers.readCount(buf, 0, limit);
        if (count == 0) return Map.of();
        Map<String, T> out = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String key = ITrainsText.FACET_KEY.readClean(buf).trim();
            T value = reader.apply(buf);
            if (!key.isEmpty()) out.put(key, value);
        }
        return Collections.unmodifiableMap(out);
    }

    private static void writeApplyResultBuf(FriendlyByteBuf buf, ITrainsService.ApplyResult r) {
        ITrainsService.ApplyResult safe = r == null ? ITrainsService.ApplyResult.noTargets() : r;
        buf.writeBoolean(safe.success());
        buf.writeVarInt(safe.affectedCells());
        buf.writeVarInt(safe.appliedCategories());
        buf.writeBoolean(safe.attachmentsMutated());
        buf.writeBoolean(safe.bogeysMutated());
        buf.writeUtf(safe.statusKey(), 128);
        buf.writeUtf(safe.statusArg(), 128);
    }

    private static ITrainsService.ApplyResult readApplyResultBuf(FriendlyByteBuf buf) {
        return new ITrainsService.ApplyResult(
                buf.readBoolean(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readUtf(128),
                buf.readUtf(128));
    }

    static void writeConsistRequestBuf(FriendlyByteBuf buf, ITrainsConsistOp.Request req) {
        writeOptionalUuidBuf(buf, req.trainId());
        writeOptionalUuidBuf(buf, req.carriageId());
        buf.writeEnum(req.action());
        buf.writeVarInt(req.targetIndex());
    }

    static ITrainsConsistOp.Request readConsistRequestBuf(FriendlyByteBuf buf) {
        UUID trainId = readOptionalUuidBuf(buf);
        UUID carriageId = readOptionalUuidBuf(buf);
        ITrainsConsistOp.Action action = buf.readEnum(ITrainsConsistOp.Action.class);
        int targetIndex = buf.readVarInt();
        return new ITrainsConsistOp.Request(trainId, carriageId, action, targetIndex);
    }

    private static void writeOptionalUuidBuf(FriendlyByteBuf buf, @Nullable UUID id) {
        buf.writeBoolean(id != null);
        if (id != null) buf.writeUUID(id);
    }

    private static @Nullable UUID readOptionalUuidBuf(FriendlyByteBuf buf) {
        return buf.readBoolean() ? buf.readUUID() : null;
    }

    private static void writeCellBuf(FriendlyByteBuf buf, Cell cell) {
        buf.writeInt(cell.x());
        buf.writeInt(cell.y());
        buf.writeInt(cell.z());
    }

    private static Cell readCellBuf(FriendlyByteBuf buf) {
        return new Cell(buf.readInt(), buf.readInt(), buf.readInt());
    }
}
