package willow.train.hexie.animation.graph;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.render.ActionGroupFrame;

/**
 * Deterministic, collision-resistant 64-bit group ID derivation from carriage/entity ownership.
 * Eliminates any separate "Action Group registration API": every render group ID is derived directly
 * from its owning carriage UUID, kind, and local sub-key.
 */
public final class ActionGroupId {
    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    private ActionGroupId() {}

    public static long forCarriageBody(UUID carriageId) {
        Objects.requireNonNull(carriageId, "carriageId");
        return nonReserved(mixUuid(mixLong(FNV_OFFSET, 1L), carriageId));
    }

    public static long forBogey(UUID carriageId, UUID bogeyId) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(bogeyId, "bogeyId");
        return nonReserved(mixUuid(mixUuid(mixLong(FNV_OFFSET, 2L), carriageId), bogeyId));
    }

    public static long forCoupler(UUID carriageId, String endpointKey) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(endpointKey, "endpointKey");
        return nonReserved(mixString(mixUuid(mixLong(FNV_OFFSET, 3L), carriageId), endpointKey));
    }

    public static long forMovingPart(UUID carriageId, String partKey) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(partKey, "partKey");
        return nonReserved(mixString(mixUuid(mixLong(FNV_OFFSET, 4L), carriageId), partKey));
    }

    public static long forAttachment(UUID carriageId, UUID attachmentId) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(attachmentId, "attachmentId");
        return nonReserved(mixUuid(mixUuid(mixLong(FNV_OFFSET, 5L), carriageId), attachmentId));
    }

    public static long forWorldGroup(String worldKey) {
        Objects.requireNonNull(worldKey, "worldKey");
        return nonReserved(mixString(mixLong(FNV_OFFSET, 6L), worldKey));
    }

    private static long nonReserved(long h) {
        return h == ActionGroupFrame.ROOT_PARENT ? 1L : h;
    }

    private static long mixUuid(long h, UUID id) {
        return mixLong(mixLong(h, id.getMostSignificantBits()), id.getLeastSignificantBits());
    }

    private static long mixLong(long h, long v) {
        for (int i = 0; i < 8; i++) {
            h ^= (v >>> (i * 8)) & 0xFFL;
            h *= FNV_PRIME;
        }
        return h;
    }

    private static long mixString(long h, String s) {
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                h ^= c;
                h *= FNV_PRIME;
            } else if (c < 0x800) {
                h ^= (0xC0 | (c >> 6));
                h *= FNV_PRIME;
                h ^= (0x80 | (c & 0x3F));
                h *= FNV_PRIME;
            } else if (Character.isHighSurrogate(c) && i + 1 < n && Character.isLowSurrogate(s.charAt(i + 1))) {
                int cp = Character.toCodePoint(c, s.charAt(++i));
                h ^= (0xF0 | (cp >> 18));
                h *= FNV_PRIME;
                h ^= (0x80 | ((cp >> 12) & 0x3F));
                h *= FNV_PRIME;
                h ^= (0x80 | ((cp >> 6) & 0x3F));
                h *= FNV_PRIME;
                h ^= (0x80 | (cp & 0x3F));
                h *= FNV_PRIME;
            } else {
                h ^= (0xE0 | (c >> 12));
                h *= FNV_PRIME;
                h ^= (0x80 | ((c >> 6) & 0x3F));
                h *= FNV_PRIME;
                h ^= (0x80 | (c & 0x3F));
                h *= FNV_PRIME;
            }
        }
        return h;
    }
}
