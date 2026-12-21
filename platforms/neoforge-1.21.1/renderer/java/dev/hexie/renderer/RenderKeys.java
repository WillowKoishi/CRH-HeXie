package dev.hexie.renderer;

/** Stable names for renderer resources. Existing IDs and cache files use Java UTF-16 units. */
public final class RenderKeys {
    private RenderKeys() {}

    public static long nameHash(String name) {
        long hash = 0xcbf29ce484222325L;
        if (name != null) {
            for (int i = 0; i < name.length(); i++) hash = (hash ^ name.charAt(i)) * 0x100000001b3L;
        }
        return hash;
    }

    public static long surfaceGroup(String name) {
        return 0x56000000_00000000L | (nameHash(name) & 0x00FFFFFFFFFFFFFFL);
    }
}
