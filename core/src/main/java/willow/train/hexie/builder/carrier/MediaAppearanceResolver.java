package willow.train.hexie.builder.carrier;

import java.util.List;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.builder.carrier.StorageMediaRef.MediaKind;

/**
 * Stable V1 item byte: sss | ll | mm | lock (least significant bit first).
 * The lower seven bits are the final model number, even when shell selection is automatic.
 * Derive it on payload/appearance changes only. Never persist these bits inside a .crh.
 */
public final class MediaAppearanceResolver {
    public static final List<String> SHELLS = List.of(
            "cobalt", "aqua", "lime", "grape", "berry", "tangerine", "glacier", "graphite");
    public static final int FLOPPIES = 128;
    public static final int VARIANTS = FLOPPIES + 8;
    public static final int MANUAL = 128;
    public static final int AUTO = -1;

    private MediaAppearanceResolver() {}

    public static int automatic(MediaKind kind, AssetHash hash) {
        if (hash == null) return kind == MediaKind.FLOPPY ? 0 : 1;
        return Character.digit(hash.hex().charAt(1), 16) & 7;
    }

    public static byte choose(MediaKind kind, AssetHash hash, int shell, int label, int shutter) {
        if (shell < AUTO || shell > 7 || label < 0 || label > 3 || shutter < 0 || shutter > 3
                || (kind != MediaKind.FLOPPY && (shell != AUTO || label != 0 || shutter != 0))) {
            throw new IllegalArgumentException("Invalid media appearance");
        }
        int color = shell == AUTO ? automatic(kind, hash) : MANUAL | shell;
        return (byte) (color | label << 3 | shutter << 5);
    }

    public static byte update(StorageMediaRef ref, byte previous) {
        if (ref.mediaKind() != MediaKind.FLOPPY) return (byte) automatic(ref.mediaKind(), ref.archiveHash());
        if ((previous & MANUAL) != 0) return previous;
        return (byte) ((previous & 0x78) | automatic(ref.mediaKind(), ref.archiveHash()));
    }

    public static int variant(MediaKind kind, byte saved) {
        return kind == MediaKind.FLOPPY ? saved & 127 : FLOPPIES + (saved & 7);
    }
}
