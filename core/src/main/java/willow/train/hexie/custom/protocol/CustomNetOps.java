package willow.train.hexie.custom.protocol;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Opcodes, wire limits and typed messages for paint, stickers, FreePlace and the model workbench.
 * Contains the payload limits and reach checks for static and moving targets.
 */
public final class CustomNetOps {
    private CustomNetOps() {}

    // -------------------------------------------------------------------------
    // Multiplexed channel PacketIds (optional 1-byte opcode framing)
    // -------------------------------------------------------------------------

    public static final PacketId CHANNEL_C2S = PacketId.hexie("custom/c2s");
    public static final PacketId CHANNEL_S2C = PacketId.hexie("custom/s2c");

    // -------------------------------------------------------------------------
    // Opcode byte table (SSOT across client & server)
    // -------------------------------------------------------------------------

    // Group 1: FreePaint world & preset sync (10 ops)
    public static final byte OP_PAINT_APPLY_PANEL       = 0x01;
    public static final byte OP_PAINT_APPLY_ROOF        = 0x02;
    public static final byte OP_PAINT_PRESET_SAVE_PANEL = 0x03;
    public static final byte OP_PAINT_PRESET_SAVE_ROOF  = 0x04;
    public static final byte OP_PAINT_PRESET_DELETE     = 0x05;
    public static final byte OP_PAINT_MANIFEST          = 0x06;
    public static final byte OP_PAINT_MANIFEST_DELTA    = 0x07;
    public static final byte OP_PAINT_ACK               = 0x08;
    public static final byte OP_PAINT_BATCH_REQUEST     = 0x09;
    public static final byte OP_PAINT_BATCH_DATA        = 0x0A;
    public static final byte OP_PAINT_APPLY_OMNI        = 0x0B;
    public static final byte OP_PAINT_PRESET_SAVE_OMNI  = 0x0C;
    public static final byte OP_PAINT_MISSING           = 0x0D;
    public static final byte OP_PAINT_RESTORE           = 0x0E;
    public static final byte OP_PAINT_MANIFEST_REQUEST  = 0x0F;
    public static final byte OP_PAINT_EDIT_CHUNK        = 0x10;

    // Group 2: FreeSticker world & image sync (10 ops)
    public static final byte OP_STICKER_UPSERT          = 0x11;
    public static final byte OP_STICKER_REMOVE          = 0x12;
    public static final byte OP_STICKER_CHUNK_SYNC      = 0x13;
    public static final byte OP_STICKER_IMAGE_UP        = 0x14;
    public static final byte OP_STICKER_IMAGE_REQ       = 0x15;
    public static final byte OP_STICKER_IMAGE_SYNC      = 0x16;
    public static final byte OP_STICKER_IMAGE_MISSING   = 0x17;
    public static final byte OP_STICKER_IMAGE_RESTORE   = 0x18;
    public static final byte OP_DECAL_PROJECTION        = 0x19;
    public static final byte OP_DECAL_ERASE             = 0x1A;

    // Group 3: FreePlace (2 ops)
    public static final byte OP_FREE_PLACE_PLACE        = 0x21;
    public static final byte OP_FREE_PLACE_UPDATE       = 0x22;

    // Group 4: ModelWorkbench & chunked asset transfer (5 ops)
    public static final byte OP_WORKBENCH_APPLY         = 0x31;
    public static final byte OP_ASSET_CHUNK_UP          = 0x32;
    public static final byte OP_ASSET_CHUNK_DN          = 0x33;
    public static final byte OP_ASSET_REQUEST           = 0x34;
    public static final byte OP_ASSET_STORED            = 0x35;

    // Group 5: Moving-carriage custom authoring operations
    /** Unified moving-carriage FreePaint panel-or-roof C2S apply. */
    public static final byte OP_PAINT_CARRIAGE_APPLY       = 0x40;
    /** Moving-carriage FreePaint 6-face panel C2S apply (verbatim to CreateFreePaintApplyC2SPacket). */
    public static final byte OP_CARRIAGE_PAINT_APPLY_PANEL = 0x41;
    /** Moving-carriage FreePaint 9-slot roof C2S apply (verbatim to CreateFreePaintRoofApplyC2SPacket). */
    public static final byte OP_CARRIAGE_PAINT_APPLY_ROOF  = 0x42;
    /** Moving-carriage FreePaint 6-face panel S2C sync (verbatim to CreateFreePaintSyncS2CPacket). */
    public static final byte OP_CARRIAGE_PAINT_SYNC_PANEL  = 0x43;
    /** Moving-carriage FreePaint 9-slot roof S2C sync (verbatim to CreateFreePaintRoofSyncS2CPacket). */
    public static final byte OP_CARRIAGE_PAINT_SYNC_ROOF   = 0x44;
    /** Moving-carriage FreeSticker C2S upsert (window or decal + optional inline PNG). */
    public static final byte OP_STICKER_CARRIAGE_UPSERT    = 0x45;
    /** Moving-carriage FreeSticker C2S white-brush removal. */
    public static final byte OP_STICKER_CARRIAGE_REMOVE    = 0x46;
    /** Moving-carriage ModelWorkbench C2S scene apply. */
    public static final byte OP_WORKBENCH_CARRIAGE_APPLY   = 0x47;
    /** Moving-carriage FreePaint Omni C2S apply. */
    public static final byte OP_CARRIAGE_PAINT_APPLY_OMNI  = 0x48;
    /** Moving-carriage FreePaint Omni S2C sync. */
    public static final byte OP_CARRIAGE_PAINT_SYNC_OMNI   = 0x49;

    // -------------------------------------------------------------------------
    // Per-operation PacketIds (for direct HexieCore.network() registration)
    // -------------------------------------------------------------------------

    public static final PacketId PAINT_APPLY_PANEL_C2S          = PacketId.hexie("custom/paint_panel_apply");
    public static final PacketId PAINT_APPLY_ROOF_C2S           = PacketId.hexie("custom/paint_roof_apply");
    public static final PacketId PAINT_APPLY_OMNI_C2S           = PacketId.hexie("custom/paint_omni_apply");
    public static final PacketId PAINT_PRESET_SAVE_PANEL_C2S    = PacketId.hexie("custom/paint_preset_save_panel");
    public static final PacketId PAINT_PRESET_SAVE_ROOF_C2S     = PacketId.hexie("custom/paint_preset_save_roof");
    public static final PacketId PAINT_PRESET_SAVE_OMNI_C2S     = PacketId.hexie("custom/paint_preset_save_omni");
    public static final PacketId PAINT_PRESET_DELETE_C2S        = PacketId.hexie("custom/paint_preset_delete");
    public static final PacketId PAINT_MANIFEST_REQUEST_C2S     = PacketId.hexie("custom/paint_manifest_req");
    public static final PacketId PAINT_MANIFEST_S2C             = PacketId.hexie("custom/paint_manifest");
    public static final PacketId PAINT_MANIFEST_DELTA_S2C       = PacketId.hexie("custom/paint_manifest_delta");
    public static final PacketId PAINT_SYNC_ACK_C2S             = PacketId.hexie("custom/paint_sync_ack");
    public static final PacketId PAINT_BATCH_REQUEST_C2S        = PacketId.hexie("custom/paint_batch_req");
    public static final PacketId PAINT_BATCH_DATA_S2C           = PacketId.hexie("custom/paint_batch_data");
    public static final PacketId PAINT_MISSING_S2C              = PacketId.hexie("custom/paint_missing");
    public static final PacketId PAINT_RESTORE_C2S              = PacketId.hexie("custom/paint_restore");
    public static final PacketId PAINT_EDIT_CHUNK_C2S          = PacketId.hexie("custom/paint_edit_chunk");

    public static final PacketId STICKER_UPSERT_C2S             = PacketId.hexie("custom/sticker_upsert");
    public static final PacketId DECAL_PROJECTION_C2S           = PacketId.hexie("custom/decal_projection");
    public static final PacketId DECAL_ERASE_C2S                = PacketId.hexie("custom/decal_erase");
    public static final PacketId STICKER_REMOVE_C2S             = PacketId.hexie("custom/sticker_remove");
    public static final PacketId STICKER_CHUNK_SYNC_S2C         = PacketId.hexie("custom/sticker_chunk_sync");
    public static final PacketId STICKER_IMAGE_UP_C2S           = PacketId.hexie("custom/sticker_image_up");
    public static final PacketId STICKER_IMAGE_REQ_C2S          = PacketId.hexie("custom/sticker_image_req");
    public static final PacketId STICKER_IMAGE_SYNC_S2C         = PacketId.hexie("custom/sticker_image_sync");
    public static final PacketId STICKER_IMAGE_MISSING_S2C      = PacketId.hexie("custom/sticker_image_missing");
    public static final PacketId STICKER_IMAGE_RESTORE_C2S      = PacketId.hexie("custom/sticker_image_restore");

    public static final PacketId FREE_PLACE_PLACE_C2S           = PacketId.hexie("custom/freeplace_place");
    public static final PacketId FREE_PLACE_UPDATE_C2S          = PacketId.hexie("custom/freeplace_update");

    public static final PacketId WORKBENCH_APPLY_C2S            = PacketId.hexie("custom/workbench_apply");
    public static final PacketId ASSET_CHUNK_UP_C2S             = PacketId.hexie("custom/asset_chunk_up");
    public static final PacketId ASSET_CHUNK_DN_S2C             = PacketId.hexie("custom/asset_chunk_dn");
    public static final PacketId ASSET_REQUEST_C2S              = PacketId.hexie("custom/asset_request");
    public static final PacketId ASSET_STORED_S2C               = PacketId.hexie("custom/asset_stored");

    public static final PacketId CARRIAGE_PAINT_APPLY_C2S       = PacketId.hexie("custom/carriage_paint_apply");
    public static final PacketId CARRIAGE_PAINT_APPLY_PANEL_C2S = PacketId.hexie("custom/carriage_paint_panel_apply");
    public static final PacketId CARRIAGE_PAINT_APPLY_ROOF_C2S  = PacketId.hexie("custom/carriage_paint_roof_apply");
    public static final PacketId CARRIAGE_PAINT_APPLY_OMNI_C2S  = PacketId.hexie("custom/carriage_paint_omni_apply");
    public static final PacketId CARRIAGE_PAINT_SYNC_PANEL_S2C  = PacketId.hexie("custom/carriage_paint_panel_sync");
    public static final PacketId CARRIAGE_PAINT_SYNC_ROOF_S2C   = PacketId.hexie("custom/carriage_paint_roof_sync");
    public static final PacketId CARRIAGE_PAINT_SYNC_OMNI_S2C   = PacketId.hexie("custom/carriage_paint_omni_sync");
    public static final PacketId CARRIAGE_STICKER_UPSERT_C2S    = PacketId.hexie("custom/carriage_sticker_upsert");
    public static final PacketId CARRIAGE_STICKER_REMOVE_C2S    = PacketId.hexie("custom/carriage_sticker_remove");
    public static final PacketId CARRIAGE_WORKBENCH_APPLY_C2S   = PacketId.hexie("custom/carriage_workbench_apply");

    // -------------------------------------------------------------------------
    // Payload, chunk, batch and string limits
    // -------------------------------------------------------------------------

    /** Maximum inline PNG blobs carried in a single paint apply or preset save packet. */
    public static final int MAX_INLINE_BLOBS = 16;
    /** Original 6-face panel inline upload cap ({@code FreePaintApplyC2SPacket.MAX_UPLOAD_BLOBS}). */
    public static final int MAX_PANEL_UPLOAD_BLOBS = 6;
    /** Original 9-slot roof inline upload cap ({@code FreePaintRoofApplyC2SPacket.MAX_UPLOAD_BLOBS}). */
    public static final int MAX_ROOF_UPLOAD_BLOBS = 12;

    /** Exact FreePaint 16x16 / 32x32 RGBA PNG byte limit ({@code PaintLimits.MAX_PNG_BYTES = 16 KiB}). */
    public static final int MAX_PNG_BYTES = 16 * 1024;
    /** Explicit alias for {@link #MAX_PNG_BYTES} (16 KiB). */
    public static final int MAX_PAINT_PNG_BYTES = MAX_PNG_BYTES;

    /** Exact FreePaint lazy batch request &amp; batch data blob cap ({@code PaintLimits.MAX_BATCH_REQUEST = 16}). */
    public static final int MAX_BATCH_REQUEST = 16;

    /** Exact FreeSticker client-side downscale target ({@code StickerToolState.MAX_BYTES = 768 KiB}). */
    public static final int MAX_STICKER_CLIENT_PNG_BYTES = 768 * 1024;
    /** Exact FreeSticker wire/store PNG cap ({@code StickerImageUploadPacket.MAX_BYTES = 2 MiB}). */
    public static final int MAX_STICKER_WIRE_BYTES = 2 * 1024 * 1024;
    /** Exact FreeSticker max source dimension ({@code StickerToolState.MAX_DIMENSION = 1024}). */
    public static final int MAX_STICKER_DIMENSION = 1024;
    /** The chunk snapshot includes each individual owner of a projected image. */
    public static final int MAX_STICKERS_PER_CHUNK = 65_536;

    /** Exact ModelWorkbench chunk slice size ({@code ModelWorkbenchAssetChunkC2SPacket.CHUNK_SIZE = 64 KiB}). */
    public static final int MAX_CHUNK_BYTES = 64 * 1024;
    /** Exact ModelWorkbench per-chunk wire slack ({@code CHUNK_SIZE + 1024 = 65 KiB}). */
    public static final int MAX_CHUNK_WIRE_BYTES = MAX_CHUNK_BYTES + 1024;
    /** Exact ModelWorkbench max chunk count ({@code ModelWorkbenchAssetChunkC2SPacket.MAX_CHUNKS = 256}). */
    public static final int MAX_CHUNKS = 256;
    /** Exact ModelWorkbench reassembled blob cap ({@code WorkbenchMeshData.MAX_BLOB_BYTES = 16 MiB}). */
    public static final int MAX_WORKBENCH_BLOB_BYTES = 16 * 1024 * 1024;
    /** Exact ModelWorkbench in-flight chunk assembly idle expiry ({@code 60_000L} ms). */
    public static final long CHUNK_IDLE_EXPIRE_MS = 60_000L;

    /** Exact preset catalog &amp; manifest wire limits. */
    public static final int MAX_PRESETS = 256;
    public static final int MAX_MANIFEST_HASHES = 65_536;
    public static final int MAX_MANIFEST_PRESETS = 1_024;
    public static final int MAX_DELTA_HASHES = 4_096;
    public static final int MAX_DELTA_PRESETS = 256;

    /** Exact wire string character caps matching original {@code FriendlyByteBuf.readUtf} bounds. */
    public static final int MAX_SHA256_HEX_LENGTH = 64;
    public static final int MAX_PRESET_ID_LENGTH = 64;
    public static final int MAX_PRESET_NAME_LENGTH = 32;
    public static final int MAX_AUTHOR_NAME_LENGTH = 64;
    public static final int MAX_ASSET_HASH_LENGTH = 80;
    public static final int MAX_STICKER_HASH_LENGTH = 128;
    public static final int MAX_DIMENSION_ID_LENGTH = 128;
    public static final int MAX_MODEL_ID_LENGTH = 64;

    /** Exact workbench tree &amp; collider caps matching original {@code WorkbenchNode} / {@code ModelWorkbenchConfig}. */
    public static final int MAX_WORKBENCH_ROOTS = ModelWorkbenchCellData.MAX_ROOTS;
    public static final int MAX_WORKBENCH_DEPTH = ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH;
    public static final int MAX_WORKBENCH_CHILDREN = ModelWorkbenchCellData.WorkbenchNode.MAX_CHILDREN;
    public static final int MAX_WORKBENCH_KEYFRAMES = ModelWorkbenchCellData.WorkbenchNode.MAX_KEYFRAMES;
    public static final int MAX_WORKBENCH_COLLISION_BOXES = ModelWorkbenchCellData.WorkbenchNode.MAX_COLLISION_BOXES;
    public static final int MAX_WORKBENCH_SPAWNED_COLLIDERS = ModelWorkbenchCellData.MAX_SPAWNED_COLLIDERS;
    public static final int MAX_WORKBENCH_COLLIDER_BOXES = WorkbenchColliderCellData.MAX_BOXES;

    /** Exact original fallback preset names when client submits a blank preset name. */
    public static final String DEFAULT_PANEL_PRESET_NAME = "Custom Livery";
    public static final String DEFAULT_ROOF_PRESET_NAME = "Custom Roof";
    public static final String DEFAULT_OMNI_PRESET_NAME = "Custom Omni";

    // -------------------------------------------------------------------------
    // Squared interaction distances in blocks
    // -------------------------------------------------------------------------

    /** {@code FreePlacePlacePacket}: {@code distanceToSqr <= 100.0} (10 blocks). */
    public static final double REACH_FREE_PLACE_PLACE_SQ = 100.0;
    /** {@code FreePlaceUpdatePacket}: {@code distanceToSqr <= 144.0} (12 blocks). */
    public static final double REACH_FREE_PLACE_UPDATE_SQ = 144.0;
    /** {@code ModelWorkbenchApplyC2SPacket}: {@code distanceToSqr <= 4096.0} (64 blocks). */
    public static final double REACH_WORKBENCH_APPLY_SQ = 4096.0;
    /** World FreeSticker edit reach: {@code distanceToSqr <= 4096.0} (64 blocks, covers free-cam). */
    public static final double REACH_STICKER_EDIT_SQ = 4096.0;
    /** {@code FreePaintApplyC2SPacket} / {@code FreePaintRoofApplyC2SPacket}: {@code distanceToSqr <= 16384.0} (128 blocks). */
    public static final double REACH_FREE_PAINT_APPLY_SQ = 16384.0;
    /** Moving-carriage edit reach ({@code CreateFreePaint*ApplyC2SPacket}): {@code distanceToSqr <= 16384.0} (128 blocks). */
    public static final double REACH_CARRIAGE_APPLY_SQ = 16384.0;
    /** Maximum sticker client raycast reach ({@code MAX_STICKER_REACH = 28} blocks). */
    public static final double MAX_STICKER_REACH_BLOCKS = 28.0;

    // -------------------------------------------------------------------------
    // Pure-Java interaction hand enum (replaces MC InteractionHand in :core)
    // -------------------------------------------------------------------------

    public enum HandSlot {
        MAIN_HAND,
        OFF_HAND;

        public static HandSlot fromOrdinal(int ordinal) {
            return switch (ordinal) {
                case 0 -> MAIN_HAND;
                case 1 -> OFF_HAND;
                default -> throw new IllegalArgumentException("Invalid HandSlot ordinal: " + ordinal);
            };
        }
    }

    // -------------------------------------------------------------------------
    // Immutable per-opcode metadata table (for Z9B-C19 pre-auth & routing)
    // -------------------------------------------------------------------------

    public record OpSpec(
            byte opcode,
            String name,
            PacketId packetId,
            PacketDirection direction,
            boolean requiresBuildPermission,
            double maxReachSq
    ) {
        public OpSpec {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(packetId, "packetId");
            Objects.requireNonNull(direction, "direction");
        }

        public boolean hasReachLimit() {
            return Double.isFinite(maxReachSq);
        }
    }

    private static final Map<Byte, OpSpec> SPECS_BY_OP;
    private static final Map<PacketId, OpSpec> SPECS_BY_ID;

    static {
        Map<Byte, OpSpec> byOp = new LinkedHashMap<>();
        Map<PacketId, OpSpec> byId = new LinkedHashMap<>();
        registerSpec(byOp, byId, OP_PAINT_APPLY_PANEL, "OP_PAINT_APPLY_PANEL",
                PAINT_APPLY_PANEL_C2S, PacketDirection.C2S, true, REACH_FREE_PAINT_APPLY_SQ);
        registerSpec(byOp, byId, OP_PAINT_APPLY_ROOF, "OP_PAINT_APPLY_ROOF",
                PAINT_APPLY_ROOF_C2S, PacketDirection.C2S, true, REACH_FREE_PAINT_APPLY_SQ);
        registerSpec(byOp, byId, OP_PAINT_APPLY_OMNI, "OP_PAINT_APPLY_OMNI",
                PAINT_APPLY_OMNI_C2S, PacketDirection.C2S, true, REACH_FREE_PAINT_APPLY_SQ);
        registerSpec(byOp, byId, OP_PAINT_PRESET_SAVE_PANEL, "OP_PAINT_PRESET_SAVE_PANEL",
                PAINT_PRESET_SAVE_PANEL_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_PRESET_SAVE_ROOF, "OP_PAINT_PRESET_SAVE_ROOF",
                PAINT_PRESET_SAVE_ROOF_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_PRESET_SAVE_OMNI, "OP_PAINT_PRESET_SAVE_OMNI",
                PAINT_PRESET_SAVE_OMNI_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_PRESET_DELETE, "OP_PAINT_PRESET_DELETE",
                PAINT_PRESET_DELETE_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_MANIFEST, "OP_PAINT_MANIFEST",
                PAINT_MANIFEST_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_MANIFEST_DELTA, "OP_PAINT_MANIFEST_DELTA",
                PAINT_MANIFEST_DELTA_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_ACK, "OP_PAINT_ACK",
                PAINT_SYNC_ACK_C2S, PacketDirection.C2S, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_BATCH_REQUEST, "OP_PAINT_BATCH_REQUEST",
                PAINT_BATCH_REQUEST_C2S, PacketDirection.C2S, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_BATCH_DATA, "OP_PAINT_BATCH_DATA",
                PAINT_BATCH_DATA_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_MISSING, "OP_PAINT_MISSING",
                PAINT_MISSING_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_RESTORE, "OP_PAINT_RESTORE",
                PAINT_RESTORE_C2S, PacketDirection.C2S, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_MANIFEST_REQUEST, "OP_PAINT_MANIFEST_REQUEST",
                PAINT_MANIFEST_REQUEST_C2S, PacketDirection.C2S, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_PAINT_EDIT_CHUNK, "OP_PAINT_EDIT_CHUNK",
                PAINT_EDIT_CHUNK_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);

        registerSpec(byOp, byId, OP_STICKER_UPSERT, "OP_STICKER_UPSERT",
                STICKER_UPSERT_C2S, PacketDirection.C2S, true, REACH_STICKER_EDIT_SQ);
        registerSpec(byOp, byId, OP_DECAL_PROJECTION, "OP_DECAL_PROJECTION",
                DECAL_PROJECTION_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_DECAL_ERASE, "OP_DECAL_ERASE",
                DECAL_ERASE_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_STICKER_REMOVE, "OP_STICKER_REMOVE",
                STICKER_REMOVE_C2S, PacketDirection.C2S, true, REACH_STICKER_EDIT_SQ);
        registerSpec(byOp, byId, OP_STICKER_CHUNK_SYNC, "OP_STICKER_CHUNK_SYNC",
                STICKER_CHUNK_SYNC_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_STICKER_IMAGE_UP, "OP_STICKER_IMAGE_UP",
                STICKER_IMAGE_UP_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_STICKER_IMAGE_REQ, "OP_STICKER_IMAGE_REQ",
                STICKER_IMAGE_REQ_C2S, PacketDirection.C2S, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_STICKER_IMAGE_SYNC, "OP_STICKER_IMAGE_SYNC",
                STICKER_IMAGE_SYNC_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_STICKER_IMAGE_MISSING, "OP_STICKER_IMAGE_MISSING",
                STICKER_IMAGE_MISSING_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_STICKER_IMAGE_RESTORE, "OP_STICKER_IMAGE_RESTORE",
                STICKER_IMAGE_RESTORE_C2S, PacketDirection.C2S, false, Double.POSITIVE_INFINITY);

        registerSpec(byOp, byId, OP_FREE_PLACE_PLACE, "OP_FREE_PLACE_PLACE",
                FREE_PLACE_PLACE_C2S, PacketDirection.C2S, true, REACH_FREE_PLACE_PLACE_SQ);
        registerSpec(byOp, byId, OP_FREE_PLACE_UPDATE, "OP_FREE_PLACE_UPDATE",
                FREE_PLACE_UPDATE_C2S, PacketDirection.C2S, true, REACH_FREE_PLACE_UPDATE_SQ);

        registerSpec(byOp, byId, OP_WORKBENCH_APPLY, "OP_WORKBENCH_APPLY",
                WORKBENCH_APPLY_C2S, PacketDirection.C2S, true, REACH_WORKBENCH_APPLY_SQ);
        registerSpec(byOp, byId, OP_ASSET_CHUNK_UP, "OP_ASSET_CHUNK_UP",
                ASSET_CHUNK_UP_C2S, PacketDirection.C2S, true, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_ASSET_CHUNK_DN, "OP_ASSET_CHUNK_DN",
                ASSET_CHUNK_DN_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_ASSET_REQUEST, "OP_ASSET_REQUEST",
                ASSET_REQUEST_C2S, PacketDirection.C2S, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_ASSET_STORED, "OP_ASSET_STORED",
                ASSET_STORED_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);

        registerSpec(byOp, byId, OP_PAINT_CARRIAGE_APPLY, "OP_PAINT_CARRIAGE_APPLY",
                CARRIAGE_PAINT_APPLY_C2S, PacketDirection.C2S, true, REACH_CARRIAGE_APPLY_SQ);
        registerSpec(byOp, byId, OP_CARRIAGE_PAINT_APPLY_PANEL, "OP_CARRIAGE_PAINT_APPLY_PANEL",
                CARRIAGE_PAINT_APPLY_PANEL_C2S, PacketDirection.C2S, true, REACH_CARRIAGE_APPLY_SQ);
        registerSpec(byOp, byId, OP_CARRIAGE_PAINT_APPLY_ROOF, "OP_CARRIAGE_PAINT_APPLY_ROOF",
                CARRIAGE_PAINT_APPLY_ROOF_C2S, PacketDirection.C2S, true, REACH_CARRIAGE_APPLY_SQ);
        registerSpec(byOp, byId, OP_CARRIAGE_PAINT_APPLY_OMNI, "OP_CARRIAGE_PAINT_APPLY_OMNI",
                CARRIAGE_PAINT_APPLY_OMNI_C2S, PacketDirection.C2S, true, REACH_CARRIAGE_APPLY_SQ);
        registerSpec(byOp, byId, OP_CARRIAGE_PAINT_SYNC_PANEL, "OP_CARRIAGE_PAINT_SYNC_PANEL",
                CARRIAGE_PAINT_SYNC_PANEL_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_CARRIAGE_PAINT_SYNC_ROOF, "OP_CARRIAGE_PAINT_SYNC_ROOF",
                CARRIAGE_PAINT_SYNC_ROOF_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_CARRIAGE_PAINT_SYNC_OMNI, "OP_CARRIAGE_PAINT_SYNC_OMNI",
                CARRIAGE_PAINT_SYNC_OMNI_S2C, PacketDirection.S2C, false, Double.POSITIVE_INFINITY);
        registerSpec(byOp, byId, OP_STICKER_CARRIAGE_UPSERT, "OP_STICKER_CARRIAGE_UPSERT",
                CARRIAGE_STICKER_UPSERT_C2S, PacketDirection.C2S, true, REACH_CARRIAGE_APPLY_SQ);
        registerSpec(byOp, byId, OP_STICKER_CARRIAGE_REMOVE, "OP_STICKER_CARRIAGE_REMOVE",
                CARRIAGE_STICKER_REMOVE_C2S, PacketDirection.C2S, true, REACH_CARRIAGE_APPLY_SQ);
        registerSpec(byOp, byId, OP_WORKBENCH_CARRIAGE_APPLY, "OP_WORKBENCH_CARRIAGE_APPLY",
                CARRIAGE_WORKBENCH_APPLY_C2S, PacketDirection.C2S, true, REACH_WORKBENCH_APPLY_SQ);

        SPECS_BY_OP = Collections.unmodifiableMap(byOp);
        SPECS_BY_ID = Collections.unmodifiableMap(byId);
    }

    private static void registerSpec(Map<Byte, OpSpec> byOp, Map<PacketId, OpSpec> byId,
                                     byte op, String name, PacketId id, PacketDirection dir,
                                     boolean requiresBuild, double maxReachSq) {
        OpSpec spec = new OpSpec(op, name, id, dir, requiresBuild, maxReachSq);
        if (byOp.put(op, spec) != null) {
            throw new IllegalStateException("Duplicate custom opcode: 0x" + Integer.toHexString(op & 0xFF));
        }
        if (byId.put(id, spec) != null) {
            throw new IllegalStateException("Duplicate custom PacketId: " + id);
        }
    }

    public static boolean isKnownOp(byte opcode) {
        return SPECS_BY_OP.containsKey(opcode);
    }

    public static OpSpec spec(byte opcode) {
        OpSpec spec = SPECS_BY_OP.get(opcode);
        if (spec == null) {
            throw new IllegalArgumentException("Unknown CustomNetOps opcode: 0x" + Integer.toHexString(opcode & 0xFF));
        }
        return spec;
    }

    public static OpSpec spec(PacketId packetId) {
        OpSpec spec = SPECS_BY_ID.get(Objects.requireNonNull(packetId, "packetId"));
        if (spec == null) {
            throw new IllegalArgumentException("Unknown CustomNetOps PacketId: " + packetId);
        }
        return spec;
    }

    public static PacketId packetId(byte opcode) {
        return spec(opcode).packetId();
    }

    public static PacketDirection direction(byte opcode) {
        return spec(opcode).direction();
    }

    public static boolean requiresBuildPermission(byte opcode) {
        return spec(opcode).requiresBuildPermission();
    }

    public static double maxReachSq(byte opcode) {
        return spec(opcode).maxReachSq();
    }

    public static String opName(byte opcode) {
        OpSpec spec = SPECS_BY_OP.get(opcode);
        return spec != null ? spec.name() : "UNKNOWN(0x" + Integer.toHexString(opcode & 0xFF) + ")";
    }

    public static List<OpSpec> allSpecs() {
        return List.copyOf(SPECS_BY_OP.values());
    }

    // -------------------------------------------------------------------------
    // Pure-Java validation helpers (shared by Z9B-C01, Z9B-C02, Z9B-C19)
    // -------------------------------------------------------------------------

    public static boolean isWithinReachSq(double distanceSq, double maxReachSq) {
        if (!Double.isFinite(distanceSq) || distanceSq < 0.0) {
            return false;
        }
        return !Double.isFinite(maxReachSq) || distanceSq <= maxReachSq;
    }

    public static boolean isValidSha256Hex(String hash) {
        return AssetHash.isValidHex(hash);
    }

    public static boolean isValidPaintBlobSize(int byteLength) {
        return byteLength > 0 && byteLength <= MAX_PAINT_PNG_BYTES;
    }

    public static boolean isValidStickerClientSize(int byteLength) {
        return byteLength > 0 && byteLength <= MAX_STICKER_CLIENT_PNG_BYTES;
    }

    public static boolean isValidStickerWireSize(int byteLength) {
        return byteLength > 0 && byteLength <= MAX_STICKER_WIRE_BYTES;
    }

    public static boolean isValidChunkHeader(int chunkIndex, int totalChunks, int dataLength) {
        return totalChunks >= 1 && totalChunks <= MAX_CHUNKS
                && chunkIndex >= 0 && chunkIndex < totalChunks
                && dataLength > 0 && dataLength <= MAX_CHUNK_WIRE_BYTES;
    }

    // -------------------------------------------------------------------------
    // Typed message records
    // -------------------------------------------------------------------------

    /** The wire records keep their individual opcodes and config types. */
    public interface PaintEdit<C extends PaintConfig> {
        C config();
        Map<String, byte[]> newBlobs();
    }

    public interface WorldPaintEdit<C extends PaintConfig> extends PaintEdit<C> {
        Cell pos();
    }

    public interface CarriagePaintEdit extends PaintEdit<PaintConfig> {
        UUID carriageId();
        Cell localCell();
    }

    public interface PaintPresetSave extends PaintEdit<PaintConfig> {
        String presetId();
        String presetName();
    }

    /** {@link #OP_PAINT_APPLY_PANEL} (C2S): apply 6-face panel config + up to {@link #MAX_INLINE_BLOBS} inline PNGs. */
    public record PaintApplyPanelMsg(Cell pos, PanelConfig config, Map<String, byte[]> newBlobs)
            implements WorldPaintEdit<PanelConfig> {
        public PaintApplyPanelMsg {
            Objects.requireNonNull(pos, "pos");
            config = config != null ? config : PanelConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintApplyPanelMsg other
                    && pos.equals(other.pos)
                    && config.equals(other.config)
                    && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(pos, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_PAINT_APPLY_ROOF} (C2S): apply 9-slot roof config + up to {@link #MAX_INLINE_BLOBS} inline PNGs. */
    public record PaintApplyRoofMsg(Cell pos, RoofConfig config, Map<String, byte[]> newBlobs)
            implements WorldPaintEdit<RoofConfig> {
        public PaintApplyRoofMsg {
            Objects.requireNonNull(pos, "pos");
            config = config != null ? config : RoofConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintApplyRoofMsg other
                    && pos.equals(other.pos)
                    && config.equals(other.config)
                    && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(pos, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_PAINT_PRESET_SAVE_PANEL} (C2S): save a 6-face panel livery preset + inline PNGs. */
    public record PaintPresetSavePanelMsg(String presetId, String presetName, PanelConfig config, Map<String, byte[]> newBlobs)
            implements PaintPresetSave {
        public PaintPresetSavePanelMsg {
            presetId = sanitizeMax(presetId, MAX_PRESET_ID_LENGTH);
            presetName = sanitizeMax(presetName, MAX_PRESET_NAME_LENGTH);
            config = config != null ? config : PanelConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintPresetSavePanelMsg other
                    && presetId.equals(other.presetId)
                    && presetName.equals(other.presetName)
                    && config.equals(other.config)
                    && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(presetId, presetName, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_PAINT_PRESET_SAVE_ROOF} (C2S): save a 9-slot roof livery preset + inline PNGs. */
    public record PaintPresetSaveRoofMsg(String presetId, String presetName, RoofConfig config, Map<String, byte[]> newBlobs)
            implements PaintPresetSave {
        public PaintPresetSaveRoofMsg {
            presetId = sanitizeMax(presetId, MAX_PRESET_ID_LENGTH);
            presetName = sanitizeMax(presetName, MAX_PRESET_NAME_LENGTH);
            config = config != null ? config : RoofConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintPresetSaveRoofMsg other
                    && presetId.equals(other.presetId)
                    && presetName.equals(other.presetName)
                    && config.equals(other.config)
                    && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(presetId, presetName, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_PAINT_PRESET_DELETE} (C2S): delete a saved livery preset by id. */
    public record PaintPresetDeleteMsg(String presetId) {
        public PaintPresetDeleteMsg {
            presetId = sanitizeMax(presetId, MAX_PRESET_ID_LENGTH);
        }
    }

    /** {@link #OP_PAINT_MANIFEST} (S2C): login manifest of active paint hashes and saved presets. */
    public record PaintManifestMsg(long manifestVersion, Set<String> activeHashes, List<PaintPresetEntry> presets) {
        public PaintManifestMsg {
            activeHashes = activeHashes == null ? Set.of() : Set.copyOf(activeHashes);
            presets = presets == null ? List.of() : List.copyOf(presets);
        }
    }

    /** {@link #OP_PAINT_MANIFEST_DELTA} (S2C): incremental texture/preset add/evict broadcast. */
    public record PaintManifestDeltaMsg(
            long manifestVersion,
            List<String> addedHashes,
            List<String> removedHashes,
            List<PaintPresetEntry> upsertedPresets,
            List<String> removedPresetIds
    ) {
        public PaintManifestDeltaMsg {
            addedHashes = addedHashes == null ? List.of() : List.copyOf(addedHashes);
            removedHashes = removedHashes == null ? List.of() : List.copyOf(removedHashes);
            upsertedPresets = upsertedPresets == null ? List.of() : List.copyOf(upsertedPresets);
            removedPresetIds = removedPresetIds == null ? List.of() : List.copyOf(removedPresetIds);
        }
    }

    /** {@link #OP_PAINT_ACK} (C2S): client login manifest acknowledgement + up to {@link #MAX_BATCH_REQUEST} missing hashes. */
    public record PaintSyncAckMsg(long manifestVersion, List<String> missingHashes) {
        public PaintSyncAckMsg {
            missingHashes = missingHashes == null ? List.of() : List.copyOf(missingHashes);
        }
    }

    /** {@link #OP_PAINT_BATCH_REQUEST} (C2S): lazy on-demand request for up to {@link #MAX_BATCH_REQUEST} hashes. */
    public record PaintBatchRequestMsg(List<String> hashes) {
        public PaintBatchRequestMsg {
            hashes = hashes == null ? List.of() : List.copyOf(hashes);
        }
    }

    /** {@link #OP_PAINT_BATCH_DATA} (S2C): batch delivery of up to {@link #MAX_BATCH_REQUEST} paint PNGs. */
    public record PaintBatchDataMsg(Map<String, byte[]> blobs) {
        public PaintBatchDataMsg {
            blobs = copyBlobs(blobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintBatchDataMsg other && blobsEqual(blobs, other.blobs);
        }

        @Override
        public int hashCode() {
            return blobsHashCode(blobs);
        }
    }

    /** {@link #OP_PAINT_MISSING} (S2C): reports hashes missing on server; optionally requests peer recovery. */
    public record PaintMissingMsg(List<String> missingHashes, boolean requestRecovery) {
        public PaintMissingMsg {
            missingHashes = missingHashes == null ? List.of() : List.copyOf(missingHashes);
        }

        public PaintMissingMsg(List<String> missingHashes) {
            this(missingHashes, false);
        }
    }

    /** {@link #OP_PAINT_RESTORE} (C2S): peer restoration of a single registered paint PNG (&lt;= 16 KiB). */
    public record PaintRestoreMsg(String hash, byte[] pngBytes) {
        public PaintRestoreMsg {
            hash = sanitizeMax(hash, MAX_SHA256_HEX_LENGTH);
            Objects.requireNonNull(pngBytes, "pngBytes");
            pngBytes = pngBytes.clone();
        }

        @Override
        public byte[] pngBytes() {
            return pngBytes.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintRestoreMsg other
                    && hash.equals(other.hash)
                    && Arrays.equals(pngBytes, other.pngBytes);
        }

        @Override
        public int hashCode() {
            return 31 * hash.hashCode() + Arrays.hashCode(pngBytes);
        }
    }

    /** {@link #OP_STICKER_UPSERT} (C2S): place or update a world window/decal sticker. */
    public record StickerUpsertMsg(StickerEntry entry) {
        public StickerUpsertMsg {
            Objects.requireNonNull(entry, "entry");
        }
    }

    /** {@link #OP_STICKER_REMOVE} (C2S): white-brush removal of world stickers touching {@code (pos, facing)}. */
    public record StickerRemoveMsg(Cell pos, Face facing) {
        public StickerRemoveMsg {
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(facing, "facing");
        }
    }

    /** {@link #OP_STICKER_CHUNK_SYNC} (S2C): dimension- and revision-scoped authoritative sticker snapshot. */
    public record StickerChunkSyncMsg(
            String dimensionId,
            int chunkX,
            int chunkZ,
            long revision,
            List<StickerEntry> entries
    ) {
        public StickerChunkSyncMsg {
            dimensionId = (dimensionId == null || dimensionId.isBlank())
                    ? "minecraft:overworld"
                    : sanitizeMax(dimensionId, MAX_DIMENSION_ID_LENGTH);
            revision = Math.max(0L, revision);
            entries = entries == null ? List.of() : List.copyOf(entries);
        }

        public StickerChunkSyncMsg(int chunkX, int chunkZ, List<StickerEntry> entries) {
            this("minecraft:overworld", chunkX, chunkZ, 0L, entries);
        }
    }

    /** {@link #OP_STICKER_IMAGE_UP} (C2S): upload decal PNG bytes (up to {@link #MAX_STICKER_WIRE_BYTES}). */
    public record StickerImageUploadMsg(byte[] pngBytes) {
        public StickerImageUploadMsg {
            Objects.requireNonNull(pngBytes, "pngBytes");
            pngBytes = pngBytes.clone();
        }

        @Override
        public byte[] pngBytes() {
            return pngBytes.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof StickerImageUploadMsg other && Arrays.equals(pngBytes, other.pngBytes);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(pngBytes);
        }
    }

    /** {@link #OP_STICKER_IMAGE_REQ} (C2S): lazy fallback request for a missing decal PNG by SHA-256 hash. */
    public record StickerImageRequestMsg(String hash) {
        public StickerImageRequestMsg {
            hash = sanitizeMax(hash, MAX_STICKER_HASH_LENGTH);
        }
    }

    /** {@link #OP_STICKER_IMAGE_SYNC} (S2C): deliver decal PNG bytes to dimension/watching/requesting clients. */
    public record StickerImageSyncMsg(String hash, byte[] pngBytes) {
        public StickerImageSyncMsg {
            hash = sanitizeMax(hash, MAX_STICKER_HASH_LENGTH);
            Objects.requireNonNull(pngBytes, "pngBytes");
            pngBytes = pngBytes.clone();
        }

        @Override
        public byte[] pngBytes() {
            return pngBytes.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof StickerImageSyncMsg other
                    && hash.equals(other.hash)
                    && Arrays.equals(pngBytes, other.pngBytes);
        }

        @Override
        public int hashCode() {
            return 31 * hash.hashCode() + Arrays.hashCode(pngBytes);
        }
    }

    /** {@link #OP_STICKER_IMAGE_MISSING} (S2C): requests a verified peer copy of a missing sticker decal PNG. */
    public record StickerImageMissingMsg(String hash) {
        public StickerImageMissingMsg {
            hash = sanitizeMax(hash, MAX_SHA256_HEX_LENGTH);
        }
    }

    /** {@link #OP_STICKER_IMAGE_RESTORE} (C2S): peer restoration of a server-requested sticker decal PNG. */
    public record StickerImageRestoreMsg(String hash, byte[] pngBytes) {
        public StickerImageRestoreMsg {
            hash = sanitizeMax(hash, MAX_SHA256_HEX_LENGTH);
            Objects.requireNonNull(pngBytes, "pngBytes");
            pngBytes = pngBytes.clone();
        }

        @Override
        public byte[] pngBytes() {
            return pngBytes.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof StickerImageRestoreMsg other
                    && hash.equals(other.hash)
                    && Arrays.equals(pngBytes, other.pngBytes);
        }

        @Override
        public int hashCode() {
            return 31 * hash.hashCode() + Arrays.hashCode(pngBytes);
        }
    }

    /** {@link #OP_FREE_PLACE_PLACE} (C2S): place FreePlace block with exact yaw/pitch/roll and 16x16 fine offset. */
    public record FreePlacePlaceMsg(Cell placePos, HandSlot hand, FreePlaceConfig config) {
        public FreePlacePlaceMsg {
            Objects.requireNonNull(placePos, "placePos");
            hand = hand != null ? hand : HandSlot.MAIN_HAND;
            config = config != null ? config : FreePlaceConfig.DEFAULT;
        }
    }

    /** {@link #OP_FREE_PLACE_UPDATE} (C2S): update pose/offset of placed FreePlace block (server locks {@code modelId}). */
    public record FreePlaceUpdateMsg(Cell pos, FreePlaceConfig config) {
        public FreePlaceUpdateMsg {
            Objects.requireNonNull(pos, "pos");
            config = config != null ? config : FreePlaceConfig.DEFAULT;
        }
    }

    /** A null source orientation leaves the existing block's placement reference untouched. */
    public record WorkbenchApplyMsg(Cell pos, SceneConfig config, AnchorOrientation sourceOrientation) {
        public WorkbenchApplyMsg(Cell pos, SceneConfig config) {
            this(pos, config, null);
        }

        public WorkbenchApplyMsg {
            Objects.requireNonNull(pos, "pos");
            config = config != null ? config : SceneConfig.EMPTY;
        }
    }

    /** {@link #OP_ASSET_CHUNK_UP} (C2S): upload one 64 KiB chunk of a workbench/custom asset blob. */
    public record AssetChunkUploadMsg(AssetKind kind, String hash, int chunkIndex, int totalChunks, byte[] data) {
        public AssetChunkUploadMsg {
            kind = kind != null ? kind : AssetKind.WORKBENCH_MESH;
            hash = sanitizeMax(hash, MAX_ASSET_HASH_LENGTH);
            Objects.requireNonNull(data, "data");
            data = data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof AssetChunkUploadMsg other
                    && kind == other.kind
                    && hash.equals(other.hash)
                    && chunkIndex == other.chunkIndex
                    && totalChunks == other.totalChunks
                    && Arrays.equals(data, other.data);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(kind, hash, chunkIndex, totalChunks) + Arrays.hashCode(data);
        }
    }

    /** {@link #OP_ASSET_CHUNK_DN} (S2C): deliver one 64 KiB chunk of a requested asset blob to a client. */
    public record AssetChunkDownloadMsg(String hash, int chunkIndex, int totalChunks, byte[] data) {
        public AssetChunkDownloadMsg {
            hash = sanitizeMax(hash, MAX_ASSET_HASH_LENGTH);
            Objects.requireNonNull(data, "data");
            data = data.clone();
        }

        @Override
        public byte[] data() {
            return data.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof AssetChunkDownloadMsg other
                    && hash.equals(other.hash)
                    && chunkIndex == other.chunkIndex
                    && totalChunks == other.totalChunks
                    && Arrays.equals(data, other.data);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(hash, chunkIndex, totalChunks) + Arrays.hashCode(data);
        }
    }

    /** Acknowledged only after hash verification and persistence on the server. */
    public record AssetStoredMsg(AssetKind kind, String hash) {}

    /** {@link #OP_ASSET_REQUEST} (C2S): request a missing workbench/custom asset blob by SHA-256 hash. */
    public record AssetRequestMsg(String hash) {
        public AssetRequestMsg {
            hash = sanitizeMax(hash, MAX_ASSET_HASH_LENGTH);
        }
    }

    /** {@link #OP_PAINT_CARRIAGE_APPLY} (C2S): unified moving-carriage panel-or-roof apply + inline PNGs. */
    public record CarriagePaintApplyMsg(
            UUID carriageId,
            Cell localCell,
            boolean roof,
            PanelConfig panelConfig,
            RoofConfig roofConfig,
            Map<String, byte[]> newBlobs
    ) implements CarriagePaintEdit {
        @Override
        public PaintConfig config() {
            return roof ? roofConfig : panelConfig;
        }

        public CarriagePaintApplyMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            panelConfig = roof ? null : (panelConfig != null ? panelConfig : PanelConfig.DEFAULT);
            roofConfig = roof ? (roofConfig != null ? roofConfig : RoofConfig.DEFAULT) : null;
            newBlobs = copyBlobs(newBlobs);
        }

        public static CarriagePaintApplyMsg ofPanel(UUID carriageId, Cell localCell, PanelConfig config, Map<String, byte[]> newBlobs) {
            return new CarriagePaintApplyMsg(carriageId, localCell, false, config, null, newBlobs);
        }

        public static CarriagePaintApplyMsg ofRoof(UUID carriageId, Cell localCell, RoofConfig config, Map<String, byte[]> newBlobs) {
            return new CarriagePaintApplyMsg(carriageId, localCell, true, null, config, newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof CarriagePaintApplyMsg other
                    && carriageId.equals(other.carriageId)
                    && localCell.equals(other.localCell)
                    && roof == other.roof
                    && Objects.equals(panelConfig, other.panelConfig)
                    && Objects.equals(roofConfig, other.roofConfig)
                    && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(carriageId, localCell, roof, panelConfig, roofConfig) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_CARRIAGE_PAINT_APPLY_PANEL} (C2S): moving-carriage 6-face panel apply + inline PNGs. */
    public record CarriagePaintApplyPanelMsg(UUID carriageId, Cell localCell, PanelConfig config, Map<String, byte[]> newBlobs)
            implements CarriagePaintEdit {
        public CarriagePaintApplyPanelMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            config = config != null ? config : PanelConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof CarriagePaintApplyPanelMsg other
                    && carriageId.equals(other.carriageId)
                    && localCell.equals(other.localCell)
                    && config.equals(other.config)
                    && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(carriageId, localCell, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_CARRIAGE_PAINT_APPLY_ROOF} (C2S): moving-carriage 9-slot roof apply + inline PNGs. */
    public record CarriagePaintApplyRoofMsg(UUID carriageId, Cell localCell, RoofConfig config, Map<String, byte[]> newBlobs)
            implements CarriagePaintEdit {
        public CarriagePaintApplyRoofMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            config = config != null ? config : RoofConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof CarriagePaintApplyRoofMsg other
                    && carriageId.equals(other.carriageId)
                    && localCell.equals(other.localCell)
                    && config.equals(other.config)
                    && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(carriageId, localCell, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_CARRIAGE_PAINT_SYNC_PANEL} (S2C): moving-carriage 6-face panel sync to tracking clients. */
    public record CarriagePaintSyncPanelMsg(UUID carriageId, Cell localCell, PanelConfig config) {
        public CarriagePaintSyncPanelMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            config = config != null ? config : PanelConfig.DEFAULT;
        }
    }

    /** {@link #OP_CARRIAGE_PAINT_SYNC_ROOF} (S2C): moving-carriage 9-slot roof sync to tracking clients. */
    public record CarriagePaintSyncRoofMsg(UUID carriageId, Cell localCell, RoofConfig config) {
        public CarriagePaintSyncRoofMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            config = config != null ? config : RoofConfig.DEFAULT;
        }
    }

    /** {@link #OP_STICKER_CARRIAGE_UPSERT} (C2S): upsert sticker on a moving carriage + optional inline decal PNG. */
    public record CarriageStickerUpsertMsg(UUID carriageId, StickerEntry entry, byte[] optionalDecalPng) {
        public CarriageStickerUpsertMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(entry, "entry");
            optionalDecalPng = (optionalDecalPng != null && optionalDecalPng.length > 0) ? optionalDecalPng.clone() : null;
        }

        public boolean hasDecalPng() {
            return optionalDecalPng != null && optionalDecalPng.length > 0;
        }

        @Override
        public byte[] optionalDecalPng() {
            return optionalDecalPng == null ? null : optionalDecalPng.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof CarriageStickerUpsertMsg other
                    && carriageId.equals(other.carriageId)
                    && entry.equals(other.entry)
                    && Arrays.equals(optionalDecalPng, other.optionalDecalPng);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(carriageId, entry) + Arrays.hashCode(optionalDecalPng);
        }
    }

    /** {@link #OP_STICKER_CARRIAGE_REMOVE} (C2S): white-brush sticker removal on a moving carriage. */
    public record CarriageStickerRemoveMsg(UUID carriageId, Cell localCell, Face facing) {
        public CarriageStickerRemoveMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            Objects.requireNonNull(facing, "facing");
        }
    }

    /** {@link #OP_WORKBENCH_CARRIAGE_APPLY} (C2S): apply edited {@link SceneConfig} to a moving carriage cell. */
    public record CarriageWorkbenchApplyMsg(UUID carriageId, Cell localCell, SceneConfig config) {
        public CarriageWorkbenchApplyMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            config = config != null ? config : SceneConfig.EMPTY;
        }
    }

    /** {@link #OP_PAINT_APPLY_OMNI} (C2S): apply 6-face omni block config + inline PNGs. */
    public record PaintApplyOmniMsg(Cell pos, OmniConfig config, Map<String, byte[]> newBlobs)
            implements WorldPaintEdit<OmniConfig> {
        public PaintApplyOmniMsg {
            Objects.requireNonNull(pos, "pos");
            config = config != null ? config : OmniConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintApplyOmniMsg other
                    && pos.equals(other.pos) && config.equals(other.config) && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(pos, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_PAINT_PRESET_SAVE_OMNI} (C2S): save a 6-face omni preset + inline PNGs. */
    public record PaintPresetSaveOmniMsg(String presetId, String presetName, OmniConfig config, Map<String, byte[]> newBlobs)
            implements PaintPresetSave {
        public PaintPresetSaveOmniMsg {
            presetId = sanitizeMax(presetId, MAX_PRESET_ID_LENGTH);
            presetName = sanitizeMax(presetName, MAX_PRESET_NAME_LENGTH);
            config = config != null ? config : OmniConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof PaintPresetSaveOmniMsg other
                    && presetId.equals(other.presetId) && presetName.equals(other.presetName)
                    && config.equals(other.config) && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(presetId, presetName, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_CARRIAGE_PAINT_APPLY_OMNI} (C2S): moving-carriage 6-face omni block apply + inline PNGs. */
    public record CarriagePaintApplyOmniMsg(UUID carriageId, Cell localCell, OmniConfig config, Map<String, byte[]> newBlobs)
            implements CarriagePaintEdit {
        public CarriagePaintApplyOmniMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            config = config != null ? config : OmniConfig.DEFAULT;
            newBlobs = copyBlobs(newBlobs);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof CarriagePaintApplyOmniMsg other
                    && carriageId.equals(other.carriageId) && localCell.equals(other.localCell)
                    && config.equals(other.config) && blobsEqual(newBlobs, other.newBlobs);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(carriageId, localCell, config) + blobsHashCode(newBlobs);
        }
    }

    /** {@link #OP_CARRIAGE_PAINT_SYNC_OMNI} (S2C): moving-carriage 6-face omni block sync to tracking clients. */
    public record CarriagePaintSyncOmniMsg(UUID carriageId, Cell localCell, OmniConfig config) {
        public CarriagePaintSyncOmniMsg {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            config = config != null ? config : OmniConfig.DEFAULT;
        }
    }

    // -------------------------------------------------------------------------
    // Internal sanitization helpers
    // -------------------------------------------------------------------------

    private static String sanitizeMax(String raw, int maxChars) {
        if (raw == null) return "";
        String t = raw.trim();
        return t.length() > maxChars ? t.substring(0, maxChars) : t;
    }

    private static Map<String, byte[]> copyBlobs(Map<String, byte[]> raw) {
        if (raw == null || raw.isEmpty()) return Map.of();
        Map<String, byte[]> copy = new LinkedHashMap<>(Math.min(raw.size(), MAX_INLINE_BLOBS));
        for (Map.Entry<String, byte[]> e : raw.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                copy.put(e.getKey(), e.getValue().clone());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static boolean blobsEqual(Map<String, byte[]> a, Map<String, byte[]> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (Map.Entry<String, byte[]> e : a.entrySet()) {
            byte[] other = b.get(e.getKey());
            if (other == null && !b.containsKey(e.getKey())) return false;
            if (!Arrays.equals(e.getValue(), other)) return false;
        }
        return true;
    }

    private static int blobsHashCode(Map<String, byte[]> m) {
        if (m == null || m.isEmpty()) return 0;
        int h = 0;
        for (Map.Entry<String, byte[]> e : m.entrySet()) {
            h += Objects.hashCode(e.getKey()) ^ Arrays.hashCode(e.getValue());
        }
        return h;
    }
}
