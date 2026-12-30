package willow.train.hexie.mc.neoforge1211.custom;

import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.Base64;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.base.space.payload.FreePlaceCellData;

/** Lossless platform boundary for one stack per rack slot. Never mutate the player's stack here. */
public final class LuggageRackStorage {
    private static final int MAX_BYTES = FreePlaceCellData.MAX_CARGO_LENGTH / 4 * 3;

    private LuggageRackStorage() {}

    public static String encode(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null) throw new IllegalArgumentException("Missing rack stack");
        if (stack.isEmpty()) return "";
        var buffer = Unpooled.buffer(256, MAX_BYTES);
        try {
            CompoundTag tag = (CompoundTag) stack.save(registries);
            NbtIo.write(tag, new ByteBufOutputStream(buffer));
            byte[] bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            String value = Base64.getEncoder().encodeToString(bytes);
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
        var buffer = Unpooled.wrappedBuffer(Base64.getDecoder().decode(value));
        try {
            CompoundTag tag = NbtIo.read(new ByteBufInputStream(buffer), NbtAccounter.create(64L * MAX_BYTES));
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
