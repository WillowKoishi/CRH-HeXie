package willow.train.hexie.core.itrains.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/** Per-bogey independent Harmony Wrench settings (longitudinal offset & reverse direction). */
public record BogeyEntryData(
        int longitudinal,
        boolean reversed,
        String sideKey,
        boolean nearest) {

    public static final int MIN_LONGITUDINAL = -8;
    public static final int MAX_LONGITUDINAL = 8;

    public static final BogeyEntryData DEFAULT = new BogeyEntryData(0, false, "", false);

    public BogeyEntryData {
        longitudinal = Math.max(MIN_LONGITUDINAL, Math.min(MAX_LONGITUDINAL, longitudinal));
        sideKey = sanitizeSideKey(sideKey);
    }

    public BogeyEntryData sanitized() {
        return new BogeyEntryData(
                Math.max(MIN_LONGITUDINAL, Math.min(MAX_LONGITUDINAL, longitudinal)),
                reversed,
                sanitizeSideKey(sideKey),
                nearest);
    }

    public BogeyEntryData withLongitudinal(int value) {
        return new BogeyEntryData(value, reversed, sideKey, nearest);
    }

    public BogeyEntryData withReversed(boolean value) {
        return new BogeyEntryData(longitudinal, value, sideKey, nearest);
    }

    private static String sanitizeSideKey(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return switch (raw) {
            case "north", "south", "east", "west", "center" -> raw;
            default -> "";
        };
    }

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Longitudinal", longitudinal);
        tag.putBoolean("Reversed", reversed);
        if (!sideKey.isEmpty()) tag.putString("SideKey", sideKey);
        if (nearest) tag.putBoolean("Nearest", true);
        return tag;
    }

    public static BogeyEntryData readNbt(CompoundTag tag) {
        if (tag == null) return DEFAULT;
        return new BogeyEntryData(
                tag.getInt("Longitudinal"),
                tag.getBoolean("Reversed"),
                tag.getString("SideKey"),
                tag.getBoolean("Nearest"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeVarInt(longitudinal);
        buf.writeBoolean(reversed);
        buf.writeUtf(sideKey, 16);
        buf.writeBoolean(nearest);
    }

    public static BogeyEntryData readBuf(FriendlyByteBuf buf) {
        return new BogeyEntryData(
                buf.readVarInt(),
                buf.readBoolean(),
                buf.readUtf(16),
                buf.readBoolean());
    }
}
