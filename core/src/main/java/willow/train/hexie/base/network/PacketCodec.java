package willow.train.hexie.base.network;

import java.util.function.Function;

/** Pure-Java binary codec converting a message record to/from a {@link NetworkChannel} byte payload. */
public interface PacketCodec<T> {
    byte[] encode(T message);

    T decode(byte[] payload);

    static <T> PacketCodec<T> of(Function<T, byte[]> encoder, Function<byte[], T> decoder) {
        return new PacketCodec<>() {
            @Override public byte[] encode(T message) { return encoder.apply(message); }
            @Override public T decode(byte[] payload) { return decoder.apply(payload); }
        };
    }
}
