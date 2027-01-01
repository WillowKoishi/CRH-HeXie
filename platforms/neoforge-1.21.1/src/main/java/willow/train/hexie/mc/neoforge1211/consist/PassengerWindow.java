package willow.train.hexie.mc.neoforge1211.consist;

import java.util.UUID;
import willow.train.hexie.base.collision.WindowLeanPath.Aperture;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/** Read-only view in world or carriage-local coordinates. Never changes block or attachment state. */
public interface PassengerWindow {
    UUID carriage();
    Cell anchor();
    Aperture pane();

    /** Return this snapshot when unchanged, or null if its original host has gone away. */
    PassengerWindow refresh();

    default boolean inwardPositive(Vec eye) {
        return eye.sub(pane().center()).dot(pane().normal()) > 0;
    }

    default boolean clear(Vec point, double margin) { return true; }
}
