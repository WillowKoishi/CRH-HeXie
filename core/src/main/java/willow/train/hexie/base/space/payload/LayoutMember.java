package willow.train.hexie.base.space.payload;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Optional membership of a placed object in a layout. The recipe is opaque outside iTrains.
 * A group is usable only when every index is present exactly once in the same carriage.
 */
public record LayoutMember(UUID group, int index, int count, String recipe) {
    public static final int MAX_RECIPE_BYTES = 2048;
    public static final int MAX_BYTES = 20 + MAX_RECIPE_BYTES;
    public static final int MAX_ENCODED_LENGTH = 4 * ((MAX_BYTES + 2) / 3);

    public LayoutMember {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(recipe, "recipe");
        if (count < 2 || count > 256 || index < 0 || index >= count || (index == 0 ? recipe.isEmpty() : !recipe.isEmpty())) {
            throw new IllegalArgumentException("Invalid layout member");
        }
        if (index == 0 && (recipe.length() > MAX_RECIPE_BYTES
                || recipe.getBytes(StandardCharsets.UTF_8).length > MAX_RECIPE_BYTES
                || !StandardCharsets.UTF_8.newEncoder().canEncode(recipe))) {
            throw new IllegalArgumentException("Invalid layout recipe");
        }
    }

    /** One map per placed structure, shared by block and attachment copies. */
    public LayoutMember copy(Map<UUID, UUID> copies) {
        return new LayoutMember(copies.computeIfAbsent(group, ignored -> UUID.randomUUID()), index, count, recipe);
    }

    public void write(DataOutput out) throws IOException {
        out.writeLong(group.getMostSignificantBits());
        out.writeLong(group.getLeastSignificantBits());
        out.writeByte(index);
        out.writeByte(count - 1);
        byte[] bytes = recipe.getBytes(StandardCharsets.UTF_8);
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    public static LayoutMember read(DataInput in) throws IOException {
        UUID id = new UUID(in.readLong(), in.readLong());
        int index = in.readUnsignedByte(), count = in.readUnsignedByte() + 1;
        int length = in.readUnsignedShort();
        if (length > MAX_RECIPE_BYTES) throw new IOException("Layout recipe too large");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        try {
            String recipe = length == 0 ? "" : StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return new LayoutMember(id, index, count, recipe);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid layout member", e);
        }
    }

    public String encode() {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            write(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    public static LayoutMember decode(String encoded) throws IOException {
        if (encoded == null || encoded.length() > MAX_ENCODED_LENGTH) throw new IOException("Bad layout length");
        try (var in = new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            LayoutMember result = read(in);
            if (in.read() != -1) throw new IOException("Trailing layout data");
            return result;
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid layout encoding", e);
        }
    }

    /** A corrupt optional NBT key must not prevent loading the block, its cargo, or the window. */
    public static LayoutMember fromSave(String encoded) {
        if (encoded == null || encoded.isEmpty()) return null;
        try {
            return decode(encoded);
        } catch (IOException invalid) {
            return null;
        }
    }
}
