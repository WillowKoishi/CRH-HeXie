package dev.hexie.renderer.asset;

/**
 * Immutable 256-bit SHA-256 content-addressed asset identity shared across all local worlds and servers
 * on the same Minecraft client instance.
 */
public record AssetId(long h0, long h1, long h2, long h3) implements Comparable<AssetId> {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    public static final AssetId ZERO = new AssetId(0L, 0L, 0L, 0L);

    public static AssetId fromDigest(byte[] sha256) {
        if (sha256 == null || sha256.length < 32) {
            throw new IllegalArgumentException("SHA-256 digest must be 32 bytes");
        }
        return new AssetId(
                readLongBE(sha256, 0),
                readLongBE(sha256, 8),
                readLongBE(sha256, 16),
                readLongBE(sha256, 24));
    }

    public void writeBytes(byte[] dst, int off) {
        writeLongBE(dst, off, h0);
        writeLongBE(dst, off + 8, h1);
        writeLongBE(dst, off + 16, h2);
        writeLongBE(dst, off + 24, h3);
    }

    public String toHex() {
        char[] out = new char[64];
        appendHex(out, 0, h0);
        appendHex(out, 16, h1);
        appendHex(out, 32, h2);
        appendHex(out, 48, h3);
        return new String(out);
    }

    public static AssetId parseHex(String hex) {
        if (hex == null || hex.length() != 64) {
            throw new IllegalArgumentException("Expected 64 hex chars");
        }
        return new AssetId(
                Long.parseUnsignedLong(hex, 0, 16, 16),
                Long.parseUnsignedLong(hex, 16, 32, 16),
                Long.parseUnsignedLong(hex, 32, 48, 16),
                Long.parseUnsignedLong(hex, 48, 64, 16));
    }

    @Override
    public int compareTo(AssetId o) {
        int c = Long.compareUnsigned(h0, o.h0);
        if (c != 0) return c;
        c = Long.compareUnsigned(h1, o.h1);
        if (c != 0) return c;
        c = Long.compareUnsigned(h2, o.h2);
        if (c != 0) return c;
        return Long.compareUnsigned(h3, o.h3);
    }

    private static long readLongBE(byte[] b, int o) {
        return ((b[o] & 0xFFL) << 56)
                | ((b[o + 1] & 0xFFL) << 48)
                | ((b[o + 2] & 0xFFL) << 40)
                | ((b[o + 3] & 0xFFL) << 32)
                | ((b[o + 4] & 0xFFL) << 24)
                | ((b[o + 5] & 0xFFL) << 16)
                | ((b[o + 6] & 0xFFL) << 8)
                | (b[o + 7] & 0xFFL);
    }

    private static void writeLongBE(byte[] b, int o, long v) {
        b[o] = (byte) (v >>> 56);
        b[o + 1] = (byte) (v >>> 48);
        b[o + 2] = (byte) (v >>> 40);
        b[o + 3] = (byte) (v >>> 32);
        b[o + 4] = (byte) (v >>> 24);
        b[o + 5] = (byte) (v >>> 16);
        b[o + 6] = (byte) (v >>> 8);
        b[o + 7] = (byte) v;
    }

    private static void appendHex(char[] out, int off, long v) {
        for (int i = 15; i >= 0; i--) {
            out[off + i] = HEX[(int) (v & 0xFL)];
            v >>>= 4;
        }
    }
}
