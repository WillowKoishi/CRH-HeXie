package willow.train.hexie.base.space;

import java.util.Objects;

/** Namespaced block/item/type identifier ({@code namespace:path}), independent of Minecraft ResourceLocation. */
public record BlockId(String namespace, String path) {
    public static final BlockId AIR = new BlockId("minecraft", "air");
    public static final BlockId WATER = new BlockId("minecraft", "water");

    public BlockId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (namespace.isEmpty() || !validSegment(namespace, false)) {
            throw new IllegalArgumentException("Invalid namespace: " + namespace);
        }
        if (path.isEmpty() || !validSegment(path, true)) {
            throw new IllegalArgumentException("Invalid path: " + path);
        }
    }

    public static BlockId hexie(String path) {
        return new BlockId("hexie", path);
    }

    public static BlockId parse(String raw) {
        Objects.requireNonNull(raw, "raw");
        int colon = raw.indexOf(':');
        if (colon <= 0 || colon >= raw.length() - 1 || raw.indexOf(':', colon + 1) >= 0) {
            throw new IllegalArgumentException("Invalid BlockId: " + raw);
        }
        return new BlockId(raw.substring(0, colon), raw.substring(colon + 1));
    }

    public boolean isAir() {
        return "minecraft".equals(namespace) && ("air".equals(path) || "cave_air".equals(path) || "void_air".equals(path));
    }

    public boolean isWater() {
        return "minecraft".equals(namespace) && "water".equals(path);
    }

    public boolean isHexie() {
        return "hexie".equals(namespace);
    }

    private static boolean validSegment(String s, boolean allowSlash) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || (allowSlash && c == '/');
            if (!ok) return false;
        }
        return true;
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
