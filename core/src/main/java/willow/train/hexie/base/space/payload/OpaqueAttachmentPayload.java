package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.Objects;

/**
 * Fallback attachment payload preserving unknown third-party attachment kinds verbatim across pack/unpack.
 */
public record OpaqueAttachmentPayload(String kindId, byte[] data) implements AttachmentPayload {

    public OpaqueAttachmentPayload {
        kindId = kindId == null ? "" : kindId.trim();
        Objects.requireNonNull(data, "data");
        data = data.clone();
    }

    @Override
    public byte[] data() {
        return data.clone();
    }

    public boolean isEmpty() {
        return data.length == 0;
    }

    @Override
    public int typeTag() {
        return TAG_OPAQUE;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof OpaqueAttachmentPayload that
                && kindId.equals(that.kindId)
                && Arrays.equals(data, that.data);
    }

    @Override
    public int hashCode() {
        return 31 * kindId.hashCode() + Arrays.hashCode(data);
    }

    @Override
    public String toString() {
        return "OpaqueAttachmentPayload[kindId=" + kindId + ", data=" + data.length + "B]";
    }
}
