package willow.train.hexie.base.network;

import java.util.Objects;

/**
 * Pure-Java packet identifier ({@code namespace:path}), independent of Minecraft's ResourceLocation.
 */
public record PacketId(String namespace, String path) {
    public PacketId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty() || !isValidSegment(namespace, false)) {
            throw new IllegalArgumentException("Invalid packet namespace: " + namespace);
        }
        if (path.isEmpty() || !isValidSegment(path, true)) {
            throw new IllegalArgumentException("Invalid packet path: " + path);
        }
    }

    public static PacketId hexie(String path) {
        return new PacketId("hexie", path);
    }

    public static PacketId parse(String raw) {
        Objects.requireNonNull(raw, "raw");
        int colon = raw.indexOf(':');
        if (colon <= 0 || colon >= raw.length() - 1 || raw.indexOf(':', colon + 1) >= 0) {
            throw new IllegalArgumentException("Invalid PacketId: " + raw);
        }
        return new PacketId(raw.substring(0, colon), raw.substring(colon + 1));
    }

    private static boolean isValidSegment(String s, boolean allowSlash) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.'
                    || (allowSlash && c == '/');
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
