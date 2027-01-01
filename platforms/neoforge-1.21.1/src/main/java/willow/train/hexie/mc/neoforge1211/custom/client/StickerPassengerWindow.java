package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.UUID;
import willow.train.hexie.base.collision.WindowLeanPath.Aperture;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowView;
import willow.train.hexie.mc.neoforge1211.consist.PassengerWindow;
import willow.train.hexie.mc.neoforge1211.render.WindowTrackDepth;

record StickerPassengerWindow(UUID carriage, StickerEntry entry, WindowTrackDepth track,
                              Aperture pane) implements PassengerWindow {
    static StickerPassengerWindow of(UUID carriage, StickerEntry entry) {
        var track = WindowTrackDepth.lookup(carriage, entry);
        if (track == null || track.aperture() == null || track.aperture().isEmpty()) return null;
        var pane = StickerWindowView.aperture(entry, track.front(), track.back());
        return pane == null ? null : new StickerPassengerWindow(carriage, entry, track, pane);
    }

    @Override public Cell anchor() { return entry.anchorCell(); }

    @Override public PassengerWindow refresh() {
        var current = WindowInteractionClient.lookup(carriage, entry);
        if (current == null || !current.anchorKey().equals(entry.anchorKey())) return null;
        return WindowTrackDepth.lookup(carriage, current) == track && current.window().equals(entry.window())
                ? this : of(carriage, current);
    }

    @Override public boolean inwardPositive(Vec eye) {
        return carriage == null ? PassengerWindow.super.inwardPositive(eye) : entry.window().motion().inwardPositive();
    }

    @Override public boolean clear(Vec point, double margin) {
        var uv = StickerPlaneMath.project(anchor(), entry.facing(), point);
        double u = uv.u() - entry.window().offsetU(), v = uv.v() - entry.window().offsetV();
        if (margin == 0) return track.contains(u, v);
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                if (!track.contains(u + x * margin, v + y * margin)) return false;
            }
        }
        return true;
    }
}
