package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.signage.PanelTextData;

/**
 * Minecraft serialization shim for {@code :core} {@link PanelTextData}.
 * Font size is in model pixels; offsets are in quarter model pixels. Tracking is in hundredths of an em.
 */
public record PanelText(String text, float size, int x, int y, String font, int spacing) {
    public static final PanelText EMPTY = fromCore(PanelTextData.EMPTY);

    public PanelText {
        PanelTextData normalized = PanelTextData.ofLegacyOrder(text, size, x, y, font, spacing);
        text = normalized.text();
        size = normalized.size();
        x = normalized.x();
        y = normalized.y();
        font = ResourceLocation.tryParse(normalized.fontId()) == null
                ? PanelTextData.DEFAULT_FONT : normalized.fontId();
        spacing = normalized.spacing();
    }

    public PanelTextData toCore() {
        return PanelTextData.ofLegacyOrder(text, size, x, y, font, spacing);
    }

    public static PanelText fromCore(PanelTextData data) {
        if (data == null) return EMPTY;
        return new PanelText(data.text(), data.size(), data.x(), data.y(), data.fontId(), data.spacing());
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Text", text);
        tag.putFloat("FontSize", size);
        tag.putInt("X", x);
        tag.putInt("Y", y);
        tag.putString("Font", font);
        tag.putInt("Spacing", spacing);
        return tag;
    }

    public static PanelText load(CompoundTag tag) {
        float fontSize = PanelTextData.resolveFontSize(
                tag.contains("FontSize"), tag.getFloat("FontSize"), tag.getInt("Size"));
        return new PanelText(
                tag.getString("Text"),
                fontSize,
                tag.getInt("X"),
                tag.getInt("Y"),
                tag.getString("Font"),
                tag.getInt("Spacing"));
    }

    public PanelText(FriendlyByteBuf buf) {
        this(buf.readUtf(128), buf.readFloat(), buf.readInt(), buf.readInt(), buf.readUtf(128), buf.readInt());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(text, 128);
        buf.writeFloat(size);
        buf.writeInt(x);
        buf.writeInt(y);
        buf.writeUtf(font, 128);
        buf.writeInt(spacing);
    }
}
