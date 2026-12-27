package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.Objects;

/**
 * Opaque gzipped binary fallback payload preserved verbatim across pack/unpack ONLY for
 * unrecognized vanilla or third-party modded block entities (never parsed or string-mutated inside {@code :core}).
 */
public record OpaqueNbtFallback(String blockEntityTypeId, byte[] gzippedNbt) implements CellPayload {

    public OpaqueNbtFallback {
        blockEntityTypeId = blockEntityTypeId == null ? "" : blockEntityTypeId.trim();
        Objects.requireNonNull(gzippedNbt, "gzippedNbt");
        gzippedNbt = gzippedNbt.clone();
    }

    public OpaqueNbtFallback(byte[] gzippedNbt) {
        this("", gzippedNbt);
    }

    @Override
    public byte[] gzippedNbt() {
        return gzippedNbt.clone();
    }

    public boolean isEmpty() {
        return gzippedNbt.length == 0;
    }

    @Override
    public int typeTag() {
        return TAG_OPAQUE_NBT;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof OpaqueNbtFallback that
                && blockEntityTypeId.equals(that.blockEntityTypeId)
                && Arrays.equals(gzippedNbt, that.gzippedNbt);
    }

    @Override
    public int hashCode() {
        return 31 * blockEntityTypeId.hashCode() + Arrays.hashCode(gzippedNbt);
    }

    @Override
    public String toString() {
        return "OpaqueNbtFallback[blockEntityTypeId=" + blockEntityTypeId
                + ", gzippedNbt=" + gzippedNbt.length + "B]";
    }
}
