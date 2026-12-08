package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.Objects;

/**
 * Fallback attachment payload preserving unknown third-party attachment kinds verbatim across pack/unpack.
 */
public record OpaqueAttachmentPayload(String kindId, byte[] data) implements AttachmentPayload {

    public static final int MAX_KIND_ID_LENGTH = 128;
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    public OpaqueAttachmentPayload {
        kindId = kindId == null ? "" : kindId.trim();
        if (kindId.length() > MAX_KIND_ID_LENGTH) {
            kindId = kindId.substring(0, MAX_KIND_ID_LENGTH);
        }
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_BYTES) {
            throw new IllegalArgumentException(
                    "OpaqueAttachmentPayload exceeds max bytes " + MAX_BYTES + ": " + data.length);
        }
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
