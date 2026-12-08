package willow.train.hexie.mc.forge1201.custom;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * Save-compatible MC 1.21.1 NBT &amp; network codecs for `:core` {@link StickerEntry},
 * matching {@code H:\hexie}'s exact chunk attachment schema.
 */
public final class StickerNbtCodec {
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
        return tag;
    }

    public static WindowParams loadWindow(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return WindowParams.DEFAULT;
        WindowParams d = WindowParams.DEFAULT;
        return new WindowParams(
                tag.contains("FrameColor") ? tag.getInt("FrameColor") : d.frameColorRgb(),
                tag.contains("GlassColor") ? tag.getInt("GlassColor") : d.glassColorRgb(),
                tag.contains("GlassAlpha") ? tag.getFloat("GlassAlpha") : d.glassAlpha(),
                tag.contains("FrameThickness") ? tag.getFloat("FrameThickness") : d.frameThickness(),
                tag.contains("CornerRadius") ? tag.getFloat("CornerRadius") : d.cornerRadius(),
                tag.contains("Width") ? tag.getFloat("Width") : d.width(),
                tag.contains("Height") ? tag.getFloat("Height") : d.height(),
                tag.contains("OffsetU") ? tag.getFloat("OffsetU") : d.offsetU(),
                tag.contains("OffsetV") ? tag.getFloat("OffsetV") : d.offsetV());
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
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", e.id());
        tag.putLong("Pos", ForgeLevelBlockSpace.toBlockPos(e.anchorCell()).asLong());
        tag.putString("Facing", ForgeLevelBlockSpace.toDirection(e.facing()).getName());
        tag.putString("Mode", e.mode().name());
        tag.put("Window", saveWindow(e.window()));
        tag.put("Decal", saveDecal(e.decal()));
        tag.putLong("Revision", e.revision());
        return tag;
    }

    public static StickerEntry loadEntry(CompoundTag tag) {
        UUID id = tag.hasUUID("Id") ? tag.getUUID("Id") : UUID.randomUUID();
        BlockPos pos = BlockPos.of(tag.getLong("Pos"));
        Direction dir = Direction.byName(tag.getString("Facing"));
        if (dir == null) dir = Direction.NORTH;
        StickerMode mode = StickerMode.fromName(tag.getString("Mode"));
        return new StickerEntry(
                id,
                ForgeLevelBlockSpace.toCell(pos),
                ForgeLevelBlockSpace.toFace(dir),
                mode,
                loadWindow(tag.getCompound("Window")),
                loadDecal(tag.getCompound("Decal")),
                tag.getLong("Revision"));
    }

    public static void writeBuf(FriendlyByteBuf buf, StickerEntry e) {
        buf.writeUUID(e.id());
        buf.writeBlockPos(ForgeLevelBlockSpace.toBlockPos(e.anchorCell()));
        buf.writeEnum(ForgeLevelBlockSpace.toDirection(e.facing()));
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
        DecalParams d = e.decal();
        buf.writeUtf(d.imageHash(), 128);
        buf.writeFloat(d.width());
        buf.writeFloat(d.height());
        buf.writeFloat(d.rotationDegrees());
        buf.writeFloat(d.offsetU());
        buf.writeFloat(d.offsetV());
        buf.writeVarLong(e.revision());
    }

    public static StickerEntry readBuf(FriendlyByteBuf buf) {
        UUID id = buf.readUUID();
        BlockPos pos = buf.readBlockPos();
        Direction dir = buf.readEnum(Direction.class);
        StickerMode mode = buf.readEnum(StickerMode.class);
        WindowParams w = new WindowParams(
                buf.readInt(), buf.readInt(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat());
        DecalParams d = new DecalParams(
                buf.readUtf(128), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat());
        long rev = buf.readVarLong();
        return new StickerEntry(id, ForgeLevelBlockSpace.toCell(pos), ForgeLevelBlockSpace.toFace(dir),
                mode, w, d, rev);
    }
}
