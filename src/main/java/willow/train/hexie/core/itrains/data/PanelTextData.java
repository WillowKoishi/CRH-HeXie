package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.core.itrains.iTrainsPresets;

/** Existing panel-text slot styling and content. */
public record PanelTextData(String text, float fontSize, String font, int spacing) {
    public static final PanelTextData DEFAULT = new PanelTextData(
            "", 4.0f, iTrainsPresets.PANEL_TEXT_FONTS.getFirst(), 0);

    public PanelTextData sanitized() {
        float safeSize = Float.isFinite(fontSize) && fontSize > 0.0f ? Math.min(fontSize, 64.0f) : 4.0f;
        int safeSpacing = Math.max(-50, Math.min(200, spacing));
        return new PanelTextData(
                iTrainsPresets.clean(text, 64),
                safeSize,
                iTrainsPresets.cleanFont(font),
                safeSpacing);
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Text", text);
        tag.putFloat("FontSize", fontSize);
        tag.putString("Font", font);
        tag.putInt("Spacing", spacing);
        return tag;
    }

    public static PanelTextData readNbt(CompoundTag tag) {
        return new PanelTextData(
                tag.getString("Text"),
                tag.contains("FontSize", Tag.TAG_ANY_NUMERIC) ? tag.getFloat("FontSize") : 4.0f,
                tag.getString("Font"),
                tag.getInt("Spacing"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeUtf(text, 64);
        buf.writeFloat(fontSize);
        buf.writeUtf(font, 128);
        buf.writeVarInt(spacing);
    }

    public static PanelTextData readBuf(FriendlyByteBuf buf) {
        return new PanelTextData(
                buf.readUtf(64),
                buf.readFloat(),
                buf.readUtf(128),
                buf.readVarInt());
    }
}
