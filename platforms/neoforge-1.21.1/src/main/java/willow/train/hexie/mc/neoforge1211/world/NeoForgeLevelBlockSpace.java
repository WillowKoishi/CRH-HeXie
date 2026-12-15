package willow.train.hexie.mc.neoforge1211.world;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.space.payload.SignageAttachmentPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerTransform;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.custom.ChunkStickerData;
import willow.train.hexie.mc.neoforge1211.custom.StickerAttachments;
import willow.train.hexie.mc.neoforge1211.custom.StickerServerStore;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachments;

/**
 * MC 1.21.1 NeoForge implementation of API-3 {@link BlockSpace} backed directly by a live {@link Level},
 * delegating all Minecraft NBT &lt;-&gt; {@code :core} {@link CellPayload} conversions exclusively through
 * {@link BlockEntityPayloadCodec} and all sticker persistence through {@link StickerAttachments#CHUNK_STICKERS}.
 *
 * <p>Preserves exact {@code CarriageWorldBlocks} {@link WriteMode#STRUCTURE_RAW} semantics (prior BE removal,
 * {@link #STRUCTURE_RAW_FLAGS} suppressing drops/intermediate neighbor cascades, {@code WATERLOGGED -> WATER}
 * vacant-state conversion, and delayed post-batch neighbor/comparator/shape notifications inside
 * {@link #runBulkStructureEdit(Runnable)}) plus coplanar normal-plane ({@code <= 0.12}) outside sticker capture.
 */
public final class NeoForgeLevelBlockSpace implements BlockSpace {

    /**
     * Exact {@code CarriageWorldBlocks.MOVE_FLAGS}: suppresses drops and intermediate neighbor cascades
     * (superset of flag 18 {@code UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE} + {@code UPDATE_MOVE_BY_PISTON}
     * + {@code UPDATE_SUPPRESS_DROPS} + {@code UPDATE_IMMEDIATE}).
     */
    public static final int STRUCTURE_RAW_FLAGS =
            Block.UPDATE_MOVE_BY_PISTON
                    | Block.UPDATE_SUPPRESS_DROPS
                    | Block.UPDATE_KNOWN_SHAPE
                    | Block.UPDATE_CLIENTS
                    | Block.UPDATE_IMMEDIATE;

    /** Exact {@code CarriageWorldBlocks.notifyNeighbours} shape update flags after a committed bulk edit. */
    private static final int BULK_NOTIFY_SHAPE_FLAGS = Block.UPDATE_MOVE_BY_PISTON | Block.UPDATE_CLIENTS;

    /** Maximum normal-plane distance tolerance (in blocks) for capturing outside-anchored stickers. */
    public static final double OUTSIDE_STICKER_NORMAL_TOLERANCE = 0.12;

    /** Chunk scan radius covering full {@link StickerData#MAX_STICKER_REACH} (28 blocks -&gt; +/-2 chunks). */
    private static final int OUTSIDE_STICKER_CHUNK_RADIUS = (StickerData.MAX_STICKER_REACH + 15) >> 4;

    private static final Pose IDENTITY_POSE = new Pose(new Vec(0.0, 0.0, 0.0), new Quat(0.0, 0.0, 0.0, 1.0));

    private final Level level;
    private final UUID spaceId;
    private final AtomicLong revision = new AtomicLong(1L);

    /** Transient anchor locator for sticker UUIDs seen during active space/bench operations (never a store). */
    private final Map<UUID, BlockPos> stickerAnchorIndex = new ConcurrentHashMap<>();
    /** Transient anchor locator for attached bogey UUIDs seen during active space/bench operations. */
    private final Map<UUID, BlockPos> bogeyAnchorIndex = new ConcurrentHashMap<>();

    private int bulkEditDepth = 0;
    private Map<BlockPos, BlockState> bulkInitialStates = null;

    public NeoForgeLevelBlockSpace(Level level) {
        this.level = Objects.requireNonNull(level, "level");
        String dimKey = level.dimension().location().toString();
        this.spaceId = UUID.nameUUIDFromBytes(("hexie:level:" + dimKey).getBytes(StandardCharsets.UTF_8));
    }

    public Level level() {
        return level;
    }

    public static Cell toCell(BlockPos pos) {
        return new Cell(pos.getX(), pos.getY(), pos.getZ());
    }

    public static BlockPos toBlockPos(Cell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }

    public static Face toFace(Direction dir) {
        return switch (dir) {
            case DOWN -> Face.DOWN;
            case UP -> Face.UP;
            case NORTH -> Face.NORTH;
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
            case EAST -> Face.EAST;
        };
    }

    public static Direction toDirection(Face face) {
        return switch (face) {
            case DOWN -> Direction.DOWN;
            case UP -> Direction.UP;
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            case EAST -> Direction.EAST;
        };
    }

    /** Verbatim {@code CarriageWorldBlocks.vacantState}: {@code WATER} if {@code WATERLOGGED=true}, else {@code AIR}. */
    public static BlockState vacantState(BlockState state) {
        return state != null
                && state.hasProperty(BlockStateProperties.WATERLOGGED)
                && state.getValue(BlockStateProperties.WATERLOGGED)
                ? Blocks.WATER.defaultBlockState()
                : Blocks.AIR.defaultBlockState();
    }

    @Override
    public UUID spaceId() {
        return spaceId;
    }

    @Override
    public boolean isCarriageSpace() {
        return false;
    }

    @Override
    public long revision() {
        return revision.get();
    }

    @Override
    public Pose worldPose() {
        return IDENTITY_POSE;
    }

    @Override
    public boolean inBounds(Cell cell) {
        if (cell == null) {
            return false;
        }
        BlockPos pos = toBlockPos(cell);
        return level.isInWorldBounds(pos) && level.isLoaded(pos);
    }

    @Override
    public BlockStateData getBlock(Cell cell) {
        if (cell == null) {
            return BlockStateData.AIR;
        }
        BlockPos pos = toBlockPos(cell);
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return BlockStateData.AIR;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir()
                || state.is(willow.train.hexie.mc.neoforge1211.builder.NeoForgeBuilderRegistries.BENCH_VOID_HELPER.get())) {
            return BlockStateData.AIR;
        }

        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        BlockId id = new BlockId(rl.getNamespace(), rl.getPath());
        Map<String, String> props;
        if (state.getProperties().isEmpty()) {
            props = Map.of();
        } else {
            props = new LinkedHashMap<>();
            for (Property<?> prop : state.getProperties()) {
                props.put(prop.getName(), valueName(state, prop));
            }
        }

        BlockEntity be = level.getBlockEntity(pos);
        Optional<CellPayload> payload = be != null
                ? BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess())
                : Optional.empty();
        return new BlockStateData(id, props, payload);
    }

    @Override
    public boolean setBlock(Cell cell, BlockStateData data) {
        return setBlock(cell, data, WriteMode.NORMAL);
    }

    @Override
    public boolean setBlock(Cell cell, BlockStateData data, WriteMode mode) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(mode, "mode");
        BlockPos pos = toBlockPos(cell);
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return false;
        }

        BlockState target = resolveTargetBlockState(data);
        if (target == null) {
            return false;
        }
        BlockState existing = level.getBlockState(pos);
        boolean hasPayload = data != null && data.payload().isPresent() && !target.isAir();

        if (mode == WriteMode.STRUCTURE_RAW) {
            recordBulkPreviousState(pos, existing);
            boolean changed = false;
            if (!target.equals(existing)) {
                // Verbatim CarriageWorldBlocks.replace: remove BE before state swap to prevent container drops
                level.removeBlockEntity(pos);
                level.setBlock(pos, target, STRUCTURE_RAW_FLAGS);
                if (!level.getBlockState(pos).equals(target)) {
                    return false;
                }
                changed = true;
            } else if (!hasPayload) {
                // Phase 1 / state-only reset on identical BlockState: clear stale BE and recreate clean default BE
                if (level.getBlockEntity(pos) != null) {
                    level.removeBlockEntity(pos);
                    changed = true;
                }
                if (target.hasBlockEntity()
                        && level.getBlockEntity(pos) == null
                        && target.getBlock() instanceof EntityBlock entityBlock) {
                    BlockEntity fresh = entityBlock.newBlockEntity(pos, target);
                    if (fresh != null) {
                        level.setBlockEntity(fresh);
                    }
                }
            }

            if (hasPayload) {
                if (!applyPayloadToPosition(pos, target, data.payload().get(), Block.UPDATE_CLIENTS)) {
                    return false;
                }
                changed = true;
            }
            if (changed) {
                revision.incrementAndGet();
            }
            return true;
        }

        // WriteMode.NORMAL
        boolean changed = false;
        if (!target.equals(existing)) {
            level.setBlock(pos, target, Block.UPDATE_ALL);
            if (!level.getBlockState(pos).equals(target)) {
                return false;
            }
            changed = true;
        }
        if (hasPayload) {
            if (!applyPayloadToPosition(pos, target, data.payload().get(), Block.UPDATE_ALL)) {
                return false;
            }
            changed = true;
        }
        if (changed) {
            revision.incrementAndGet();
        }
        return true;
    }

    @Override
    public boolean removeBlock(Cell cell) {
        return removeBlock(cell, WriteMode.NORMAL);
    }

    @Override
    public boolean removeBlock(Cell cell, WriteMode mode) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(mode, "mode");
        if (mode == WriteMode.NORMAL) {
            return setBlock(cell, BlockStateData.AIR, WriteMode.NORMAL);
        }

        BlockPos pos = toBlockPos(cell);
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return false;
        }
        BlockState existing = level.getBlockState(pos);
        BlockState vacant = vacantState(existing);
        recordBulkPreviousState(pos, existing);

        boolean hadEntity = level.getBlockEntity(pos) != null;
        // Remove BE before setting vacant state so containers never drop inventory during assembly/clear
        level.removeBlockEntity(pos);
        if (!vacant.equals(existing)) {
            level.setBlock(pos, vacant, STRUCTURE_RAW_FLAGS);
            if (!level.getBlockState(pos).equals(vacant)) {
                return false;
            }
        }
        if (hadEntity || !vacant.equals(existing)) {
            revision.incrementAndGet();
        }
        return true;
    }

    @Override
    public void runBulkStructureEdit(Runnable edit) {
        Objects.requireNonNull(edit, "edit");
        boolean outermost = (bulkEditDepth == 0);
        if (outermost) {
            bulkInitialStates = new LinkedHashMap<>();
        }
        bulkEditDepth++;
        boolean completedNormally = false;
        try {
            edit.run();
            completedNormally = true;
        } finally {
            bulkEditDepth--;
            if (outermost) {
                Map<BlockPos, BlockState> touched = bulkInitialStates;
                bulkInitialStates = null;
                if (completedNormally && touched != null && !touched.isEmpty() && level instanceof ServerLevel sl) {
                    notifyBulkNeighbours(sl, touched);
                }
            }
        }
    }

    @Override
    public Collection<AttachmentData> attachmentsAt(Cell cell) {
        if (cell == null) {
            return List.of();
        }
        BlockPos pos = toBlockPos(cell);
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return List.of();
        }
        LevelChunk chunk = level.getChunkAt(pos);
        List<AttachmentData> out = null;
        if (chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) {
            ChunkStickerData stickerData = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
            for (StickerEntry entry : stickerData.entriesAffecting(pos)) {
                if (!cell.equals(entry.anchorCell())) {
                    continue;
                }
                stickerAnchorIndex.put(entry.id(), pos.immutable());
                if (out == null) {
                    out = new ArrayList<>(2);
                }
                out.add(AttachmentData.sticker(entry.toAttachmentPayload()));
            }
        }
        Optional<BogeyAttachmentPayload> attachedBogey = BogeyAttachmentStore.find(level, pos);
        if (attachedBogey.isPresent()) {
            BogeyAttachmentPayload bp = attachedBogey.get();
            bogeyAnchorIndex.put(bp.id(), pos.immutable());
            if (out == null) {
                out = new ArrayList<>(1);
            }
            out.add(AttachmentData.bogey(bp));
        }
        return out == null ? List.of() : out;
    }

    @Override
    public List<TouchingAttachment> touchingAttachmentsOutside(Collection<Cell> capturedCells) {
        if (capturedCells == null || capturedCells.isEmpty()) {
            return List.of();
        }
        Set<Cell> capturedSet = (capturedCells instanceof Set<Cell> s)
                ? s
                : new LinkedHashSet<>(capturedCells);

        Set<ChunkPos> scannedChunks = new HashSet<>();
        for (Cell cell : capturedSet) {
            if (cell == null) {
                continue;
            }
            int cx = cell.x() >> 4;
            int cz = cell.z() >> 4;
            for (int dx = -OUTSIDE_STICKER_CHUNK_RADIUS; dx <= OUTSIDE_STICKER_CHUNK_RADIUS; dx++) {
                for (int dz = -OUTSIDE_STICKER_CHUNK_RADIUS; dz <= OUTSIDE_STICKER_CHUNK_RADIUS; dz++) {
                    scannedChunks.add(new ChunkPos(cx + dx, cz + dz));
                }
            }
        }

        List<TouchingAttachment> out = new ArrayList<>();
        Set<UUID> seenStickers = new HashSet<>();
        for (ChunkPos cp : scannedChunks) {
            if (!level.hasChunk(cp.x, cp.z)) {
                continue;
            }
            LevelChunk chunk = level.getChunk(cp.x, cp.z);
            if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) {
                continue;
            }
            ChunkStickerData stickerData = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
            for (StickerEntry entry : stickerData.allEntries()) {
                if (capturedSet.contains(entry.anchorCell())) {
                    continue;
                }
                if (!seenStickers.add(entry.id())) {
                    continue;
                }
                Cell hostCell = findCoplanarHostCell(entry, capturedSet);
                if (hostCell == null) {
                    continue;
                }
                StickerEntry reanchored = StickerTransform.reanchor(entry, hostCell);
                // Record the ORIGINAL outside world anchor so removeAttachment(id) targets the live chunk entry.
                stickerAnchorIndex.put(entry.id(), toBlockPos(entry.anchorCell()).immutable());
                out.add(new TouchingAttachment(
                        hostCell,
                        entry.anchorCell(),
                        AttachmentData.sticker(reanchored.toAttachmentPayload())));
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    @Override
    public Optional<AttachmentData> attachment(UUID attachmentId) {
        if (attachmentId == null) {
            return Optional.empty();
        }
        BlockPos bogeyAnchor = bogeyAnchorIndex.get(attachmentId);
        if (bogeyAnchor != null && level.isInWorldBounds(bogeyAnchor) && level.isLoaded(bogeyAnchor)) {
            Optional<BogeyAttachmentPayload> bp = BogeyAttachmentStore.find(level, bogeyAnchor);
            if (bp.isPresent() && attachmentId.equals(bp.get().id())) {
                return Optional.of(AttachmentData.bogey(bp.get()));
            }
            bogeyAnchorIndex.remove(attachmentId, bogeyAnchor);
        }
        BlockPos anchor = stickerAnchorIndex.get(attachmentId);
        if (anchor == null || !level.isInWorldBounds(anchor) || !level.isLoaded(anchor)) {
            return Optional.empty();
        }
        LevelChunk chunk = level.getChunkAt(anchor);
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) {
            stickerAnchorIndex.remove(attachmentId, anchor);
            return Optional.empty();
        }
        ChunkStickerData stickerData = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        for (StickerEntry entry : stickerData.entriesAffecting(anchor)) {
            if (attachmentId.equals(entry.id())) {
                return Optional.of(AttachmentData.sticker(entry.toAttachmentPayload()));
            }
        }
        stickerAnchorIndex.remove(attachmentId, anchor);
        return Optional.empty();
    }

    @Override
    public void putAttachment(Cell cell, AttachmentData attachment) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(attachment, "attachment");
        BlockPos pos = toBlockPos(cell);
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
            return;
        }

        if (attachment.payload() instanceof StickerAttachmentPayload sp) {
            StickerEntry parsed = StickerEntry.fromAttachmentPayload(sp);
            UUID id = attachment.attachmentId();
            StickerEntry remapped = new StickerEntry(
                    id,
                    cell,
                    parsed.facing(),
                    parsed.mode(),
                    parsed.window(),
                    parsed.decal(),
                    parsed.revision() + 1L);

            BlockPos prevAnchor = stickerAnchorIndex.put(id, pos.immutable());
            if (prevAnchor != null && !prevAnchor.equals(pos)) {
                removeStickerAtAnchor(prevAnchor, id);
            }

            if (level instanceof ServerLevel sl) {
                StickerServerStore.upsert(sl, remapped);
            } else {
                LevelChunk chunk = level.getChunkAt(pos);
                chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).put(remapped);
                chunk.setUnsaved(true);
            }
            revision.incrementAndGet();
            return;
        }

        if (attachment.payload() instanceof BogeyAttachmentPayload bp) {
            UUID id = attachment.attachmentId();
            BogeyAttachmentPayload remapped = bp.withNewId(id).withAnchorCell(cell);
            BlockPos prevAnchor = bogeyAnchorIndex.put(id, pos.immutable());
            if (prevAnchor != null && !prevAnchor.equals(pos) && level instanceof ServerLevel sl) {
                BogeyAttachmentStore.removeById(sl, prevAnchor, id);
            }
            if (level instanceof ServerLevel sl) {
                BogeyAttachmentStore.upsert(sl, remapped);
            } else {
                LevelChunk chunk = level.getChunkAt(pos);
                chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get()).put(remapped);
                chunk.setUnsaved(true);
            }
            revision.incrementAndGet();
            return;
        }

        if (attachment.payload() instanceof SignageAttachmentPayload sap && sap.signageData().isPresent()) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be != null) {
                BlockEntityPayloadCodec.applyToBlockEntity(be, sap.signageData().get(), level.registryAccess());
                BlockState st = level.getBlockState(pos);
                level.sendBlockUpdated(pos, st, st, Block.UPDATE_ALL);
                revision.incrementAndGet();
            }
        }
    }

    @Override
    public boolean removeAttachment(UUID attachmentId) {
        if (attachmentId == null) {
            return false;
        }
        BlockPos bogeyAnchor = bogeyAnchorIndex.remove(attachmentId);
        if (bogeyAnchor != null) {
            boolean removed = false;
            if (level instanceof ServerLevel sl) {
                removed = BogeyAttachmentStore.removeById(sl, bogeyAnchor, attachmentId);
            } else if (level.isInWorldBounds(bogeyAnchor) && level.isLoaded(bogeyAnchor)) {
                LevelChunk chunk = level.getChunkAt(bogeyAnchor);
                if (chunk.hasData(BogeyAttachments.CHUNK_BOGEYS.get())) {
                    removed = chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get()).removeById(bogeyAnchor, attachmentId);
                    if (removed) chunk.setUnsaved(true);
                }
            }
            if (removed) revision.incrementAndGet();
            return removed;
        }
        BlockPos anchor = stickerAnchorIndex.remove(attachmentId);
        if (anchor == null) {
            return false;
        }
        boolean removed = removeStickerAtAnchor(anchor, attachmentId);
        if (removed) {
            revision.incrementAndGet();
        }
        return removed;
    }

    // =========================================================================
    // Internal Helpers
    // =========================================================================

    private BlockState resolveTargetBlockState(BlockStateData data) {
        if (data == null || data.isAir()) {
            return Blocks.AIR.defaultBlockState();
        }
        ResourceLocation rl = ResourceLocation.tryBuild(data.blockId().namespace(), data.blockId().path());
        if (rl == null) {
            return null;
        }
        Optional<Block> blockOpt = BuiltInRegistries.BLOCK.getOptional(rl);
        if (blockOpt.isEmpty()) {
            return null;
        }
        Block block = blockOpt.get();
        BlockState target = block.defaultBlockState();
        for (Map.Entry<String, String> entry : data.properties().entrySet()) {
            Property<?> prop = block.getStateDefinition().getProperty(entry.getKey());
            if (prop != null) {
                target = applyProperty(target, prop, entry.getValue());
            }
        }
        return target;
    }

    private boolean applyPayloadToPosition(BlockPos pos, BlockState target, CellPayload payload, int notifyFlags) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null && target.getBlock() instanceof EntityBlock entityBlock) {
            be = entityBlock.newBlockEntity(pos, target);
            if (be != null) {
                level.setBlockEntity(be);
            }
        }
        if (be == null && payload instanceof OpaqueNbtFallback opaque) {
            CompoundTag decoded = BlockEntityPayloadCodec.decodeTagGzip(opaque.gzippedNbt());
            if (decoded != null) {
                decoded.remove("x");
                decoded.remove("y");
                decoded.remove("z");
                if (!decoded.contains("id") && !opaque.blockEntityTypeId().isEmpty()) {
                    decoded.putString("id", opaque.blockEntityTypeId());
                }
                be = BlockEntity.loadStatic(pos, target, decoded, level.registryAccess());
                if (be != null) {
                    level.setBlockEntity(be);
                    be.setChanged();
                    level.sendBlockUpdated(pos, target, target, notifyFlags);
                    return true;
                }
            }
        }
        if (be == null) {
            if (target.hasBlockEntity()) {
                HexieNeoForgeMod.LOGGER.debug("Missing BlockEntity for {} at {} while applying {}",
                        target.getBlock(), pos, payload.getClass().getSimpleName());
                return false;
            }
            return true;
        }
        BlockEntityPayloadCodec.applyToBlockEntity(be, payload, level.registryAccess());
        level.sendBlockUpdated(pos, target, target, notifyFlags);
        return true;
    }

    private void recordBulkPreviousState(BlockPos pos, BlockState existing) {
        if (bulkEditDepth > 0 && bulkInitialStates != null) {
            bulkInitialStates.putIfAbsent(pos.immutable(), existing);
        }
    }

    /**
     * Verbatim {@code CarriageWorldBlocks.notifyNeighbours}: fires delayed neighbor, comparator,
     * and shape notifications once after a committed bulk structure edit, isolating external
     * neighbour callback runtime exceptions per block position.
     */
    private static void notifyBulkNeighbours(ServerLevel sl, Map<BlockPos, BlockState> initialStates) {
        for (Map.Entry<BlockPos, BlockState> entry : initialStates.entrySet()) {
            BlockPos pos = entry.getKey();
            try {
                BlockState oldState = entry.getValue();
                BlockState current = sl.getBlockState(pos);
                sl.blockUpdated(pos, oldState.getBlock());
                if (current.hasAnalogOutputSignal()) {
                    sl.updateNeighbourForOutputSignal(pos, current.getBlock());
                }
                oldState.updateIndirectNeighbourShapes(sl, pos, BULK_NOTIFY_SHAPE_FLAGS);
                current.updateNeighbourShapes(sl, pos, BULK_NOTIFY_SHAPE_FLAGS);
                current.updateIndirectNeighbourShapes(sl, pos, BULK_NOTIFY_SHAPE_FLAGS);
            } catch (RuntimeException failure) {
                HexieNeoForgeMod.LOGGER.error(
                        "Neighbour notification failed after committed bulk block edit at {}", pos, failure);
            }
        }
    }

    /**
     * Locates a captured cell touched by {@code entry} that lies within {@link #OUTSIDE_STICKER_NORMAL_TOLERANCE}
     * of {@code entry}'s facing plane, preferring a non-air host block inside {@code capturedSet}.
     */
    private Cell findCoplanarHostCell(StickerEntry entry, Set<Cell> capturedSet) {
        Vec normal = StickerData.faceNormal(entry.facing());
        Vec stickerPlanePos = StickerPlaneMath.faceCenter(entry.anchorCell(), entry.facing());
        Cell fallback = null;
        for (Cell aff : entry.affectedCells()) {
            if (!capturedSet.contains(aff)) {
                continue;
            }
            Vec hostPlanePos = StickerPlaneMath.faceCenter(aff, entry.facing());
            double normalDist = Math.abs(stickerPlanePos.sub(hostPlanePos).dot(normal));
            if (normalDist > OUTSIDE_STICKER_NORMAL_TOLERANCE) {
                continue;
            }
            BlockPos affPos = toBlockPos(aff);
            if (level.isInWorldBounds(affPos)
                    && level.isLoaded(affPos)
                    && !level.getBlockState(affPos).isAir()) {
                return aff;
            }
            if (fallback == null) {
                fallback = aff;
            }
        }
        return fallback;
    }

    private boolean removeStickerAtAnchor(BlockPos anchor, UUID stickerId) {
        if (!level.isInWorldBounds(anchor) || !level.isLoaded(anchor)) {
            return false;
        }
        if (level instanceof ServerLevel sl) {
            return StickerServerStore.removeById(sl, anchor, stickerId);
        }
        LevelChunk chunk = level.getChunkAt(anchor);
        if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) {
            return false;
        }
        boolean removed = chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).removeById(stickerId).isPresent();
        if (removed) {
            chunk.setUnsaved(true);
        }
        return removed;
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> prop, String raw) {
        return prop.getValue(raw).map(v -> state.setValue(prop, v)).orElse(state);
    }
}
