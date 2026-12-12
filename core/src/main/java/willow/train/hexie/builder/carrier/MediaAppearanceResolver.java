package willow.train.hexie.builder.carrier;

import java.util.List;
import willow.train.hexie.builder.carrier.StorageMediaRef.MediaKind;

/**
 * Stable V1 item byte: shell (3 bits), surface (2), accent (2), lock (1), low to high.
 * Surface and accent select the floppy label/shutter or the optical face/diffraction glints.
 * The shell is fixed by the first successful vehicle write or an explicit color choice.
 * This byte belongs to the physical item and never travels inside a .crh.
 */
public final class MediaAppearanceResolver {
    public static final List<String> SHELLS = List.of(
            "cobalt", "aqua", "lime", "grape", "berry", "tangerine", "glacier", "graphite");
    public static final int FLOPPIES = 128;
    public static final int DISCS = 128;
    public static final int VARIANTS = FLOPPIES + DISCS;
    private static final int FIXED = 0x80;
    public static final int KEEP_SHELL = -1;

    private MediaAppearanceResolver() {}

    public static int defaultShell(MediaKind kind) {
        return kind == MediaKind.FLOPPY ? 0 : 1;
    }

    public static boolean fixed(byte style) {
        return (style & FIXED) != 0;
    }

    /** KEEP_SHELL leaves a fresh disk pending and can never unlock a used one. */
    public static byte edit(MediaKind kind, byte previous, int shell, int surface, int accent) {
        if (shell < KEEP_SHELL || shell > 7 || surface < 0 || surface > 3 || accent < 0 || accent > 3) {
            throw new IllegalArgumentException("Invalid media appearance");
        }
        int color = shell != KEEP_SHELL ? FIXED | shell
                : fixed(previous) ? previous & (FIXED | 7) : defaultShell(kind);
        return (byte) (color | surface << 3 | accent << 5);
    }

    /** An empty write, deployment, or repack must not consume or change an existing color. */
    public static byte onWrite(StorageMediaRef ref, byte previous) {
        if (fixed(previous) || ref == null || ref.isEmpty()) return previous;
        int shell = Character.digit(ref.archiveHash().hex().charAt(1), 16) & 7;
        return (byte) (FIXED | (previous & 0x78) | shell);
    }

    public static int variant(MediaKind kind, byte saved) {
        return (kind == MediaKind.FLOPPY ? 0 : FLOPPIES) + (saved & 127);
    }
}
