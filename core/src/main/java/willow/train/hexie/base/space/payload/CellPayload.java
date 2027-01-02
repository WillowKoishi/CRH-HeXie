package willow.train.hexie.base.space.payload;

import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;

/**
 * Pure-Java sealed Single Source of Truth (SSOT) for all block-entity payloads inside
 * {@code BlockSpace}, running carriages, network packets, and {@code .crh} v3 archives.
 *
 * <p>Zero Minecraft, loader, JOML, LWJGL, or SNBT dependencies live inside {@code :core}.
 * Conversion to and from Minecraft NBT exists solely at the platform codec boundary
 * ({@code BlockEntityPayloadCodec}).
 */
public sealed interface CellPayload permits
        BogeyCellData,
        HeadCellData,
        CouplerCellData,
        DoorCellData,
        ConsoleCellData,
        OmniConsoleCellData,
        SignageCellData,
        FreePaintPanelCellData,
        FreePaintRoofCellData,
        FreePaintOmniCellData,
        FreePlaceCellData,
        ModelWorkbenchCellData,
        WorkbenchColliderCellData,
        StationDeviceCellData,
        SuitcaseCellData,
        TableMealData,
        OpaqueNbtFallback {

    int TAG_BOGEY = 0x01;
    int TAG_HEAD = 0x02;
    int TAG_COUPLER = 0x03;
    int TAG_DOOR = 0x04;
    int TAG_CONSOLE = 0x05;
    int TAG_SIGNAGE = 0x06;
    int TAG_FREE_PAINT_PANEL = 0x07;
    int TAG_FREE_PAINT_ROOF = 0x08;
    int TAG_FREE_PLACE = 0x09;
    int TAG_MODEL_WORKBENCH = 0x0A;
    int TAG_WORKBENCH_COLLIDER = 0x0B;
    int TAG_STATION_DEVICE = 0x0C;
    int TAG_OPAQUE_NBT = 0x0D;
    int TAG_FREE_PAINT_OMNI = 0x0E;
    int TAG_OMNI_CONSOLE = 0x0F;
    int TAG_LOADED_RACK = 0x10;
    int TAG_LINKED_FREE_PLACE = 0x11;
    int TAG_PROFILED_RACK = 0x12;
    int TAG_SUITCASE = 0x13;
    int TAG_TABLE_MEAL = 0x14;

    /** Binary wire/storage discriminant tag for {@link CellPayloadBinaryCodec}. */
    int typeTag();

    /**
     * Pure-Java horizontal clockwise 90-degree rotation ({@code steps} normalized mod 4 into {@code 0..3}).
     */
    default CellPayload rotateCW(int steps) {
        return this;
    }

    /**
     * All content-addressed SHA-256 {@link AssetHash}es referenced by this cell payload
     * (used for owner-keyed leases in {@code ContentAssetStore} and {@code .crh} archive bundling).
     */
    default Set<AssetHash> referencedAssets() {
        return Set.of();
    }

    /** Normalizes any signed integer quarter-turn count into {@code [0, 3]}. */
    static int normalizeQuarterTurns(int steps) {
        return Math.floorMod(steps, 4);
    }
}
