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
        for (int z = 0; z < nz; z++, from += plane, to += plane) {
            if (dx == 0) {
                dst.put(to, src, from, ny * row);
            } else {
                for (int y = 0; y < ny; y++) {
                    dst.put(to + y * row, src, from + y * row, 2 * nx);
                }
            }
        }
    }
}
