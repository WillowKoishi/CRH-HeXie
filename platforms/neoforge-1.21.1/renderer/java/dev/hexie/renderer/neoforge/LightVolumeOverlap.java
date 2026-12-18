package dev.hexie.renderer.neoforge;

import java.nio.ByteBuffer;

final class LightVolumeOverlap {
    private LightVolumeOverlap() {}

    /** Both grids have the same fixed dimensions and two bytes per voxel, X contiguous. */
    static void copyOverlap(ByteBuffer src, ByteBuffer dst, int w, int h, int d, int dx, int dy, int dz) {
        if (dx <= -w || dx >= w || dy <= -h || dy >= h || dz <= -d || dz >= d) return;
        int nx = w - Math.abs(dx), ny = h - Math.abs(dy), nz = d - Math.abs(dz);
        int row = 2 * w, plane = row * h;
        int from = Math.max(dz, 0) * plane + Math.max(dy, 0) * row + 2 * Math.max(dx, 0);
        int to = Math.max(-dz, 0) * plane + Math.max(-dy, 0) * row + 2 * Math.max(-dx, 0);
        if (dx == 0 && dy == 0) {
            dst.put(to, src, from, nz * plane);
            return;
        }
        // Absolute ByteBuffer.put handles an overlapping row. Visit rows in memmove
        // order too, so a shift toward higher addresses never overwrites unread rows.
        int rows = dx == 0 ? 1 : ny;
        int length = dx == 0 ? ny * row : 2 * nx;
        boolean backwards = to > from;
        for (int z = 0; z < nz; z++) {
            int base = (backwards ? nz - 1 - z : z) * plane;
            for (int y = 0; y < rows; y++) {
                int offset = base + (backwards ? rows - 1 - y : y) * row;
                dst.put(to + offset, src, from + offset, length);
            }
        }
    }
}
