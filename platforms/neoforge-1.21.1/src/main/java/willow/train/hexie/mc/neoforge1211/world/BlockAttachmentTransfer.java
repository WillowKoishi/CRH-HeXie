package willow.train.hexie.mc.neoforge1211.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.workbench.WorkbenchTransform;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.StickerAttachments;
import willow.train.hexie.mc.neoforge1211.custom.StickerServerStore;
import willow.train.hexie.mc.neoforge1211.custom.WorkbenchNbtCodec;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachments;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlockEntity;

/** Position-dependent block data and chunk attachments for a rigid block move. */
public final class BlockAttachmentTransfer {
    private BlockAttachmentTransfer() {}

    /** The block state itself is rotated by the mover. Only adjust the data it cannot infer. */
    public static void relocateBlockData(BlockEntity source, CompoundTag tag, BlockPos to, Rotation rotation) {
        if (source instanceof ModelWorkbenchBlockEntity workbench) {
            WorkbenchNbtCodec.moveColliderPositions(tag, source.getBlockPos(), to, rotation);
            if (rotation != Rotation.NONE) {
                WorkbenchNbtCodec.writeScene(tag, WorkbenchTransform.rotate(workbench.config(), rotation.rotate(0, 4)));
            }
        } else if (source instanceof ModelWorkbenchColliderBlockEntity collider) {
            WorkbenchNbtCodec.writeColliderCellData(tag, collider.cellData().rotateCW(rotation.rotate(0, 4)), to);
        } else if (rotation != Rotation.NONE) {
            int turns = rotation.rotate(0, 4);
            if (source instanceof FreePlaceBlockEntity placed) {
                FreePlaceNbtCodec.writeCellData(tag, placed.config().toCellData().rotateCW(turns));
            } else if (source instanceof StandaloneBogeyBlockEntity bogey) {
                boolean xAxis = source.getBlockState().getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS) == Direction.Axis.X;
                BlockEntityPayloadCodec.writeBogey(tag, bogey.bogeyData().rotateCW(turns, xAxis));
            } else if (source instanceof Crh2aHeadBlocks.Crh2aHeadBlockEntity head) {
                Direction facing = source.getBlockState().getValue(Crh2aHeadBlocks.Crh2aHeadBlock.FACING);
                var rotated = head.cellData().rotateCW(turns, NeoForgeLevelBlockSpace.toFace(facing));
                BlockEntityPayloadCodec.writeCrh2HeadBogey(tag.getCompound(BlockEntityPayloadCodec.KEY_BOGEY_DATA), rotated);
            }
        }
    }

    /** Move chunk attachments only after the block move is complete. */
    public static void move(ServerLevel source, ServerLevel target, Iterable<BlockPos> blocks,
                            BlockPos a, BlockPos b, int turns, UnaryOperator<BlockPos> transform) {
        Map<BlockPos, Anchor> anchors = new HashMap<>();
        for (int x = Math.min(a.getX(), b.getX()) >> 4; x <= Math.max(a.getX(), b.getX()) >> 4; x++) {
            for (int z = Math.min(a.getZ(), b.getZ()) >> 4; z <= Math.max(a.getZ(), b.getZ()) >> 4; z++) {
                LevelChunk chunk = source.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                if (chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) {
                    for (var entry : chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).allEntries()) {
                        anchors.computeIfAbsent(NeoForgeLevelBlockSpace.toBlockPos(entry.anchorCell()),
                                pos -> new Anchor(chunk)).stickers.add(entry);
                    }
                }
                if (chunk.hasData(BogeyAttachments.CHUNK_BOGEYS.get())) {
                    for (var entry : chunk.getData(BogeyAttachments.CHUNK_BOGEYS.get()).allEntries()) {
                        anchors.computeIfAbsent(NeoForgeLevelBlockSpace.toBlockPos(entry.anchorCell()),
                                pos -> new Anchor(chunk)).bogey = entry;
                    }
                }
            }
        }
        if (anchors.isEmpty()) return;

        // Intersect by anchor, not by the area covered by a decal or by the assembly bounding box.
        if (blocks instanceof Set<?> moved) {
            anchors.keySet().removeIf(pos -> !moved.contains(pos));
        } else {
            for (BlockPos pos : blocks) {
                Anchor anchor = anchors.get(pos);
                if (anchor != null) anchor.moved = true;
            }
            anchors.values().removeIf(anchor -> !anchor.moved);
        }
        Set<LevelChunk> stickers = new LinkedHashSet<>();
        Set<LevelChunk> bogeys = new LinkedHashSet<>();
        anchors.forEach((from, anchor) -> {
            BlockPos to = transform.apply(from);
            LevelChunk dst = target.getChunkSource().getChunkNow(to.getX() >> 4, to.getZ() >> 4);
            if (dst == null || dst.getBlockState(to).isAir() || !anchor.chunk.getBlockState(from).isAir()) return;
            var cell = NeoForgeLevelBlockSpace.toCell(to);
            if (!anchor.stickers.isEmpty()) {
                StickerServerStore.moveAnchor(anchor.chunk, dst, from, cell, turns, anchor.stickers);
                stickers.add(anchor.chunk);
                stickers.add(dst);
            }
            if (anchor.bogey != null) {
                BogeyAttachmentStore.moveAnchor(anchor.chunk, dst, from, cell, turns, anchor.bogey);
                bogeys.add(anchor.chunk);
                bogeys.add(dst);
            }
        });
        stickers.forEach(StickerServerStore::syncChangedChunk);
        bogeys.forEach(BogeyAttachmentStore::syncChangedChunk);
    }

    private static final class Anchor {
        final LevelChunk chunk;
        final List<StickerEntry> stickers = new ArrayList<>();
        BogeyAttachmentPayload bogey;
        boolean moved;

        Anchor(LevelChunk chunk) {
            this.chunk = chunk;
        }
    }
}
