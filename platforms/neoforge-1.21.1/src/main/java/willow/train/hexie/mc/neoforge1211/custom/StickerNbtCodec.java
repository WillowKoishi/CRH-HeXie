package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.base.space.payload.LayoutMember;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Saves {@link StickerEntry} and {@link StickerAttachmentPayload} using the legacy
 * chunk attachment schema and network buffer format.
 */
public final class StickerNbtCodec {
    public static final String CHUNK_ENTRIES_KEY = "Entries";

    private StickerNbtCodec() {}

    public static CompoundTag saveWindow(WindowParams w) {
        WindowParams p = w != null ? w : WindowParams.DEFAULT;
        CompoundTag tag = new CompoundTag();
        tag.putInt("FrameColor", p.frameColorRgb());
        tag.putInt("GlassColor", p.glassColorRgb());
        tag.putFloat("GlassAlpha", p.glassAlpha());
        tag.putFloat("FrameThickness", p.frameThickness());
        tag.putFloat("CornerRadius", p.cornerRadius());
        tag.putFloat("Width", p.width());
        tag.putFloat("Height", p.height());
        tag.putFloat("OffsetU", p.offsetU());
        tag.putFloat("OffsetV", p.offsetV());
        WindowMotion m = p.motion();
        if (!m.equals(WindowMotion.SEALED)) {
            tag.putString("Mechanism", m.style().name());
            tag.putFloat("InnerOpen", m.inner());
            tag.putFloat("OuterOpen", m.outer());
            tag.putFloat("HingeHeight", m.hinge());
            tag.putBoolean("InwardPositive", m.inwardPositive());
            tag.putBoolean("ReverseSash", m.reversed());
        }
        return tag;
    }

    private static WindowMotion loadMotion(CompoundTag tag) {
        if (!tag.contains("Mechanism")) return WindowMotion.SEALED;
        try {
            return new WindowMotion(WindowMotion.Style.valueOf(tag.getString("Mechanism")),
                    tag.getFloat("InnerOpen"), tag.getFloat("OuterOpen"),
                    tag.contains("HingeHeight") ? tag.getFloat("HingeHeight") : WindowMotion.DEFAULT_HINGE,
                    tag.getBoolean("InwardPositive"), tag.getBoolean("ReverseSash"));
        } catch (IllegalArgumentException unknownStyle) {
            return WindowMotion.SEALED;
        }
    }

    public static WindowParams loadWindow(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return WindowParams.LEGACY;
        WindowParams d = WindowParams.LEGACY;
        return new WindowParams(
                tag.contains("FrameColor") ? tag.getInt("FrameColor") : d.frameColorRgb(),
                tag.contains("GlassColor") ? tag.getInt("GlassColor") : d.glassColorRgb(),
                tag.contains("GlassAlpha") ? tag.getFloat("GlassAlpha") : d.glassAlpha(),
                tag.contains("FrameThickness") ? tag.getFloat("FrameThickness") : d.frameThickness(),
                tag.contains("CornerRadius") ? tag.getFloat("CornerRadius") : d.cornerRadius(),
                tag.contains("Width") ? tag.getFloat("Width") : d.width(),
                tag.contains("Height") ? tag.getFloat("Height") : d.height(),
                tag.contains("OffsetU") ? tag.getFloat("OffsetU") : d.offsetU(),
                tag.contains("OffsetV") ? tag.getFloat("OffsetV") : d.offsetV(), loadMotion(tag));
    }

    public static CompoundTag saveDecal(DecalParams d) {
        DecalParams p = d != null ? d : DecalParams.DEFAULT;
        CompoundTag tag = new CompoundTag();
        tag.putString("ImageHash", p.imageHash());
        tag.putFloat("Width", p.width());
        tag.putFloat("Height", p.height());
        tag.putFloat("Rotation", p.rotationDegrees());
        tag.putFloat("OffsetU", p.offsetU());
        tag.putFloat("OffsetV", p.offsetV());
        return tag;
    }

    public static DecalParams loadDecal(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DecalParams.DEFAULT;
        return new DecalParams(
                tag.getString("ImageHash"),
                tag.contains("Width") ? tag.getFloat("Width") : 1.0f,
                tag.contains("Height") ? tag.getFloat("Height") : 1.0f,
                tag.getFloat("Rotation"),
                tag.getFloat("OffsetU"),
                tag.getFloat("OffsetV"));
    }

    public static CompoundTag saveEntry(StickerEntry e) {
        Objects.requireNonNull(e, "entry");
        CompoundTag tag = new CompoundTag();
        if (e.fragment() != null) {
            tag.putByteArray("DecalFragment", CustomBinaryCodec.encodeSticker(e));
            return tag;
        }
        tag.putUUID("Id", e.id());
        tag.putLong("Pos", NeoForgeLevelBlockSpace.toBlockPos(e.anchorCell()).asLong());
        tag.putString("Facing", NeoForgeLevelBlockSpace.toDirection(e.facing()).getName());
        tag.putString("Mode", e.mode().name());
        tag.put("Window", saveWindow(e.window()));
        tag.put("Decal", saveDecal(e.decal()));
        tag.putLong("Revision", e.revision());
        if (e.member() != null) tag.putString("LayoutMember", e.member().encode());
        return tag;
    }

    public static StickerEntry loadEntry(CompoundTag tag) {
        CompoundTag src = tag != null ? tag : new CompoundTag();
        if (src.contains("DecalFragment", Tag.TAG_BYTE_ARRAY)) {
            return CustomBinaryCodec.decodeSticker(src.getByteArray("DecalFragment"));
        }
        UUID id = src.hasUUID("Id") ? src.getUUID("Id") : UUID.randomUUID();
        BlockPos pos = BlockPos.of(src.getLong("Pos"));
        Direction dir = Direction.byName(src.getString("Facing"));
        if (dir == null) dir = Direction.NORTH;
        StickerMode mode = StickerMode.fromName(src.getString("Mode"));
        return new StickerEntry(
                id,
                NeoForgeLevelBlockSpace.toCell(pos),
                NeoForgeLevelBlockSpace.toFace(dir),
                mode,
                loadWindow(src.getCompound("Window")),
                loadDecal(src.getCompound("Decal")),
                src.getLong("Revision"), null,
                mode == StickerMode.WINDOW ? LayoutMember.fromSave(src.getString("LayoutMember")) : null);
    }

    /** Encodes a Z0 SSOT {@link StickerAttachmentPayload} into the exact {@code StickerEntry} compound tag. */
    public static CompoundTag saveAttachmentPayload(StickerAttachmentPayload payload) {
        Objects.requireNonNull(payload, "payload");
        return saveEntry(StickerEntry.fromAttachmentPayload(payload));
    }

    /** Decodes a {@code StickerEntry} compound tag into a Z0 SSOT {@link StickerAttachmentPayload}. */
    public static StickerAttachmentPayload loadAttachmentPayload(CompoundTag tag) {
        return loadEntry(tag).toAttachmentPayload();
    }

    /** Serializes chunk sticker entries using the exact {@code "Entries"} list key from {@code ChunkStickerData}. */
    public static CompoundTag saveChunkEntries(Collection<StickerEntry> entries) {
        CompoundTag root = new CompoundTag();
        ListTag list = new ListTag();
        if (entries != null) {
            for (StickerEntry e : entries) {
                if (e != null) list.add(saveEntry(e));
            }
        }
        root.put(CHUNK_ENTRIES_KEY, list);
        return root;
    }

    /** Deserializes chunk sticker entries from the exact {@code "Entries"} list key from {@code ChunkStickerData}. */
    public static List<StickerEntry> loadChunkEntries(CompoundTag root) {
        if (root == null || !root.contains(CHUNK_ENTRIES_KEY, Tag.TAG_LIST)) return List.of();
        ListTag list = root.getList(CHUNK_ENTRIES_KEY, Tag.TAG_COMPOUND);
        if (list.isEmpty()) return List.of();
        List<StickerEntry> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            out.add(loadEntry(list.getCompound(i)));
        }
        return out;
    }

    public static void writeBuf(FriendlyByteBuf buf, StickerEntry e) {
        Objects.requireNonNull(e, "entry");
        buf.writeUUID(e.id());
        buf.writeBlockPos(NeoForgeLevelBlockSpace.toBlockPos(e.anchorCell()));
        buf.writeEnum(NeoForgeLevelBlockSpace.toDirection(e.facing()));
        buf.writeEnum(e.mode());
        WindowParams w = e.window();
        buf.writeInt(w.frameColorRgb());
        buf.writeInt(w.glassColorRgb());
        buf.writeFloat(w.glassAlpha());
        buf.writeFloat(w.frameThickness());
        buf.writeFloat(w.cornerRadius());
        buf.writeFloat(w.width());
        buf.writeFloat(w.height());
        buf.writeFloat(w.offsetU());
        buf.writeFloat(w.offsetV());
        buf.writeEnum(w.motion().style());
        buf.writeFloat(w.motion().inner());
        buf.writeFloat(w.motion().outer());
        buf.writeFloat(w.motion().hinge());
        buf.writeBoolean(w.motion().inwardPositive());
        buf.writeBoolean(w.motion().reversed());
        DecalParams d = e.decal();
        buf.writeUtf(d.imageHash(), DecalParams.MAX_HASH_LENGTH);
        buf.writeFloat(d.width());
        buf.writeFloat(d.height());
        buf.writeFloat(d.rotationDegrees());
        buf.writeFloat(d.offsetU());
        buf.writeFloat(d.offsetV());
        buf.writeVarLong(e.revision());
        if (e.mode() == StickerMode.WINDOW) {
            buf.writeUtf(e.member() == null ? "" : e.member().encode(), LayoutMember.MAX_ENCODED_LENGTH);
        }
    }

    public static StickerEntry readBuf(FriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        BlockPos pos = buf.readBlockPos();
        Direction dir = buf.readEnum(Direction.class);
        StickerMode mode = buf.readEnum(StickerMode.class);
        WindowParams w = new WindowParams(
                buf.readInt(), buf.readInt(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                new WindowMotion(buf.readEnum(WindowMotion.Style.class), buf.readFloat(), buf.readFloat(),
                        buf.readFloat(), buf.readBoolean(), buf.readBoolean()));
        DecalParams d = new DecalParams(
                buf.readUtf(DecalParams.MAX_HASH_LENGTH), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat());
        long rev = buf.readVarLong();
        return new StickerEntry(id, NeoForgeLevelBlockSpace.toCell(pos), NeoForgeLevelBlockSpace.toFace(dir),
                mode, w, d, rev, null,
                mode == StickerMode.WINDOW ? LayoutMember.fromSave(buf.readUtf(LayoutMember.MAX_ENCODED_LENGTH)) : null);
    }
}
