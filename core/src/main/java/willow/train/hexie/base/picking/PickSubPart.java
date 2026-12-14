package willow.train.hexie.base.picking;

/**
 * Pure-Java 17 logical sub-part discriminator for unified client-side range-based carriage picking.
 *
 * <p>Shared across couplers, mounted rescue adapters, nose covers, end-faces, doors, driving consoles,
 * seats, signage surfaces, and normal cells with zero Minecraft/VoxelShape dependency.
 */
public enum PickSubPart {
    DEFAULT,
    COUPLER_HEAD,
    COUPLER_COVER,
    COUPLER_ADAPTER,
    ENDFACE_DOOR,
    DOOR_LEAF,
    CONSOLE,
    SEAT,
    SIGNAGE_SURFACE,
    COUPLER_FLOOR;

    public boolean isCouplerTarget() {
        return this == COUPLER_HEAD || this == COUPLER_ADAPTER || this == COUPLER_FLOOR;
    }
}
