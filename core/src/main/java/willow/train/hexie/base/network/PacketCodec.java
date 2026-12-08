package willow.train.hexie.base.network;

/** Pure-Java binary codec converting a message record to/from a {@link NetworkChannel} byte payload. */
public interface PacketCodec<T> {
    byte[] encode(T message);

    T decode(byte[] payload);
}
