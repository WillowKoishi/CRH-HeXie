package willow.train.hexie.mc.neoforge1211.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.network.FriendlyByteBuf;

/** Owns the temporary Netty buffers used by byte-array packet handlers. */
public final class PacketBuffers {
    private PacketBuffers() {}

    public static byte[] encode(Consumer<FriendlyByteBuf> writer) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            writer.accept(buf);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            return out;
        } finally {
            buf.release();
        }
    }

    /** Decode a complete payload before handing the result to a stateful receiver. */
    public static <T> T decode(byte[] payload, Function<FriendlyByteBuf, T> reader) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(payload));
        try {
            T message = reader.apply(buf);
            if (buf.isReadable()) throw new DecoderException("Trailing packet bytes: " + buf.readableBytes());
            return message;
        } finally {
            buf.release();
        }
    }

    /** Clamping a list size would cause its remaining bytes to be read as the next field. */
    public static int readCount(FriendlyByteBuf buf, int min, int max) {
        int count = buf.readVarInt();
        if (count < min || count > max) {
            throw new DecoderException("Packet count " + count + " outside [" + min + ", " + max + "]");
        }
        return count;
    }
}
