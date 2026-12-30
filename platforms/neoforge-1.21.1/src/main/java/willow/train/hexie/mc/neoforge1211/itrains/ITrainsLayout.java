package willow.train.hexie.mc.neoforge1211.itrains;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.space.payload.LayoutMember;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.protocol.DecalPlacement;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.neoforge1211.network.PacketBuffers;

/** A batch is scoped to one visible carriage. A null carriage ID targets the session's assembly bench. */
public final class ITrainsLayout {
    public static final int MAX_EDITS = 256;
    private ITrainsLayout() {}

    public enum Command { APPLY, UNDO, REDO }

    /** A null before means insertion. A null after means deletion. Before is an optimistic lock. */
    public record Edit(Cell cell, FreePlaceConfig beforeSeat, FreePlaceConfig afterSeat,
                       StickerEntry beforeSticker, StickerEntry afterSticker, DecalPlacement projectionAfter) {
        public Edit {
            Objects.requireNonNull(cell);
            boolean seat = beforeSeat != null || afterSeat != null;
            if (seat == (beforeSticker != null || afterSticker != null || projectionAfter != null)) {
                throw new IllegalArgumentException("Expected either seat or sticker");
            }
            if (afterSticker != null && (projectionAfter != null || afterSticker.fragment() != null)) {
                throw new IllegalArgumentException("Use one projection for all fragments");
            }
            if (projectionAfter != null && projectionAfter.pieces().isEmpty()) {
                throw new IllegalArgumentException("Empty projection");
            }
        }

        public static Edit seat(Cell cell, FreePlaceConfig before, FreePlaceConfig after) {
            return new Edit(cell, before, after, null, null, null);
        }

        public static Edit sticker(StickerEntry before, StickerEntry after) {
            return new Edit((after != null ? after : before).anchorCell(), null, null, before, after, null);
        }

        public static Edit projection(StickerEntry before, DecalPlacement after) {
            Cell anchor = before != null ? before.anchorCell() : after.pieces().getFirst().owner();
            return new Edit(anchor, null, null, before, null, after);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeInt(cell.x()).writeInt(cell.y()).writeInt(cell.z());
            buf.writeNullable(beforeSeat, (b, v) -> b.writeByteArray(CustomBinaryCodec.encodeFreePlace(v)));
            buf.writeNullable(afterSeat, (b, v) -> b.writeByteArray(CustomBinaryCodec.encodeFreePlace(v)));
            buf.writeNullable(beforeSticker, (b, v) -> b.writeByteArray(CustomBinaryCodec.encodeSticker(v)));
            buf.writeNullable(afterSticker, (b, v) -> b.writeByteArray(CustomBinaryCodec.encodeSticker(v)));
            buf.writeNullable(projectionAfter, (b, v) -> b.writeByteArray(DecalPlacement.CODEC.encode(v)));
        }

        private static Edit read(FriendlyByteBuf buf) {
            return new Edit(new Cell(buf.readInt(), buf.readInt(), buf.readInt()),
                    buf.readNullable(b -> CustomBinaryCodec.decodeFreePlace(b.readByteArray(256))),
                    buf.readNullable(b -> CustomBinaryCodec.decodeFreePlace(b.readByteArray(256))),
                    buf.readNullable(b -> CustomBinaryCodec.decodeSticker(b.readByteArray(NetworkChannel.MAX_PAYLOAD_BYTES))),
                    buf.readNullable(b -> CustomBinaryCodec.decodeSticker(b.readByteArray(4096))),
                    buf.readNullable(b -> DecalPlacement.CODEC.decode(b.readByteArray(NetworkChannel.MAX_PAYLOAD_BYTES))));
        }
    }

    /** The client describes the pattern, never allocates membership IDs or transfers inventory. */
    public record Request(UUID carriageId, Command command, List<Edit> edits, UUID previous, String recipe) {
        public Request(UUID carriageId, Command command, List<Edit> edits) {
            this(carriageId, command, edits, null, "");
        }

        public Request {
            Objects.requireNonNull(command);
            edits = List.copyOf(edits);
            if (recipe.length() > LayoutMember.MAX_RECIPE_BYTES || !recipe.matches("[a-zA-Z0-9_=-]*")
                    || command != Command.APPLY && (previous != null || !recipe.isEmpty())) {
                throw new IllegalArgumentException("Invalid layout metadata");
            }
            if (edits.size() > MAX_EDITS || (command == Command.APPLY) == edits.isEmpty()) {
                throw new IllegalArgumentException("Invalid batch size");
            }
        }

        void write(FriendlyByteBuf buf) {
            buf.writeNullable(carriageId, (b, id) -> b.writeUUID(id));
            buf.writeEnum(command);
            buf.writeNullable(previous, (b, id) -> b.writeUUID(id));
            buf.writeUtf(recipe, LayoutMember.MAX_RECIPE_BYTES);
            buf.writeVarInt(edits.size());
            for (Edit edit : edits) {
                edit.write(buf);
                if (buf.readableBytes() > NetworkChannel.MAX_PAYLOAD_BYTES) {
                    throw new IllegalArgumentException("iTrains batch too large");
                }
            }
        }

        static Request read(FriendlyByteBuf buf) {
            UUID id = buf.readNullable(b -> b.readUUID());
            Command command = buf.readEnum(Command.class);
            UUID previous = buf.readNullable(b -> b.readUUID());
            String recipe = buf.readUtf(LayoutMember.MAX_RECIPE_BYTES);
            int n = PacketBuffers.readCount(buf, 0, MAX_EDITS);
            List<Edit> edits = new ArrayList<>(n);
            for (int i = 0; i < n; i++) edits.add(Edit.read(buf));
            return new Request(id, command, edits, previous, recipe);
        }
    }

    public record Result(UUID carriageId, boolean success, String messageKey,
                         int count, boolean canUndo, boolean canRedo) {
        void write(FriendlyByteBuf buf) {
            buf.writeNullable(carriageId, (b, id) -> b.writeUUID(id));
            buf.writeBoolean(success);
            buf.writeUtf(messageKey, 128);
            buf.writeVarInt(count);
            buf.writeBoolean(canUndo);
            buf.writeBoolean(canRedo);
        }

        static Result read(FriendlyByteBuf buf) {
            return new Result(buf.readNullable(b -> b.readUUID()), buf.readBoolean(), buf.readUtf(128),
                    PacketBuffers.readCount(buf, 0, MAX_EDITS), buf.readBoolean(), buf.readBoolean());
        }
    }
}
