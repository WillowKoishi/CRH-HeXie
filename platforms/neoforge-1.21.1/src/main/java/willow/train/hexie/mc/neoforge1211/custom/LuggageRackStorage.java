package willow.train.hexie.mc.neoforge1211.custom;

import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.util.GzipStreams;

/**
 * Lossless platform boundary for one stack per rack slot or floor suitcase.
 *
 * <p>Emits legacy uncompressed Base64 for small stacks and transparently upgrades to GZIP-compressed
 * {@code "GZ:" + Base64} when needed (e.g., an 18-slot suitcase filled with detailed items), while
 * remaining 100% backward-compatible with existing saves.</p>
 */
public final class LuggageRackStorage {
    private static final String GZIP_PREFIX = "GZ:";
    private static final int MAX_RAW_BYTES = FreePlaceCellData.MAX_CARGO_LENGTH / 4 * 3;
    private static final int MAX_UNCOMPRESSED_BYTES = 262_144;
    private static final int GZIP_THRESHOLD_BYTES = 4096;

    private LuggageRackStorage() {}

    public static String encode(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null) throw new IllegalArgumentException("Missing rack stack");
        if (stack.isEmpty()) return "";
        var buffer = Unpooled.buffer(256, MAX_UNCOMPRESSED_BYTES);
        try {
            CompoundTag tag = (CompoundTag) stack.save(registries);
            NbtIo.write(tag, new ByteBufOutputStream(buffer));
            byte[] raw = new byte[buffer.readableBytes()];
            buffer.readBytes(raw);
            String value;
            if (raw.length > GZIP_THRESHOLD_BYTES) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(raw.length, 4096));
                try (var gz = GzipStreams.output(baos, 4096)) {
                    gz.write(raw);
                }
                byte[] compressed = baos.toByteArray();
                String gzEncoded = GZIP_PREFIX + Base64.getEncoder().encodeToString(compressed);
                if (gzEncoded.length() <= FreePlaceCellData.MAX_CARGO_LENGTH
                        && (raw.length > MAX_RAW_BYTES || gzEncoded.length() < (raw.length * 4) / 3)) {
                    value = gzEncoded;
                } else if (raw.length <= MAX_RAW_BYTES) {
                    value = Base64.getEncoder().encodeToString(raw);
                } else {
                    throw new IllegalArgumentException("Oversized luggage item");
                }
            } else {
                value = Base64.getEncoder().encodeToString(raw);
            }
            if (value.length() > FreePlaceCellData.MAX_CARGO_LENGTH) {
                throw new IllegalArgumentException("Oversized luggage item");
            }
            // A component without a persistence codec must not disappear when the item leaves the hand.
            if (!ItemStack.matches(stack, decode(value, registries))) {
                throw new IllegalArgumentException("Rack item does not survive serialization");
            }
            return value;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalArgumentException("Cannot store item in luggage rack", failure);
        } finally {
            buffer.release();
        }
    }

    public static ItemStack decode(String value, HolderLookup.Provider registries) {
        if (value == null) throw new IllegalArgumentException("Missing rack item data");
        if (value.isEmpty()) return ItemStack.EMPTY;
        if (value.length() > FreePlaceCellData.MAX_CARGO_LENGTH) {
            throw new IllegalArgumentException("Oversized luggage rack item");
        }
        byte[] raw;
        try {
            if (value.startsWith(GZIP_PREFIX)) {
                byte[] compressed = Base64.getDecoder().decode(value.substring(GZIP_PREFIX.length()));
                try (var in = GzipStreams.input(new ByteArrayInputStream(compressed), 4096)) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.min(compressed.length * 4, 8192));
                    byte[] chunk = new byte[4096];
                    int total = 0;
                    int read;
                    while ((read = in.read(chunk)) != -1) {
                        total += read;
                        if (total > MAX_UNCOMPRESSED_BYTES) {
                            throw new IllegalArgumentException("Oversized decompressed luggage item");
                        }
                        baos.write(chunk, 0, read);
                    }
                    raw = baos.toByteArray();
                }
            } else {
                raw = Base64.getDecoder().decode(value);
            }
        } catch (IOException | RuntimeException failure) {
            throw new IllegalArgumentException("Cannot decode luggage rack item", failure);
        }
        var buffer = Unpooled.wrappedBuffer(raw);
        try {
            CompoundTag tag = NbtIo.read(new ByteBufInputStream(buffer), NbtAccounter.create(64L * MAX_UNCOMPRESSED_BYTES));
            if (buffer.isReadable()) throw new IllegalArgumentException("Trailing luggage rack data");
            // Do not accept a partial parse (for example a missing component from another mod).
            ItemStack stack = ItemStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), tag)
                    .getOrThrow(IllegalArgumentException::new);
            if (stack.isEmpty() || stack.getCount() > stack.getMaxStackSize()) {
                throw new IllegalArgumentException("Invalid luggage rack item count");
            }
            return stack;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalArgumentException("Cannot read luggage rack item", failure);
        } finally {
            buffer.release();
        }
    }
}
