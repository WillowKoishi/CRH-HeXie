package willow.train.hexie.mc.neoforge1211.codec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.space.payload.StationDeviceCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceBlock;
import willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.WorkbenchNbtCodec;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;
import willow.train.hexie.mc.neoforge1211.station.ElectricFenceDoorEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.bogey.BogeyStyleMigration;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.traincontrol.cab.TrainControl;

/**
 * Single outermost MC 1.21.1 NBT &lt;-&gt; {@code :core} {@link CellPayload} boundary codec covering all
 * 29 HeXie BlockEntities plus gzipped binary {@link OpaqueNbtFallback} for unrecognized vanilla/modded
 * BlockEntities (ZERO raw SNBT string stitching or text-NBT parsing).
 *
 * <p>Preserves 100% original {@code H:\hexie} save NBT keys verbatim:
 * <ul>
 *   <li>Nested {@code "BogeyData"} ({@code HexieFloorHeight}, {@code HexieBogeyLongitudinal},
 *       {@code HexieBogeyReversed}, {@code BogeyStyle}) + legacy {@code HexieFloorMode} +
 *       {@link BogeyStyleMigration} on NBT load;</li>
 *   <li>{@code "HeadBogeyEnabled"} (with legacy {@code "BogeyEnabled"} read fallback) +
 *       {@code "HeadNumber"} + {@code "PhysicalBogeyData"};</li>
 *   <li>{@code "HexieCouplerAdapter"} with legacy {@code "railways:knuckle" -> "hexie:knuckle"}
 *       read-alias + {@code HexieRescueKnuckle*} + {@code "EndFaceMarkings"};</li>
 *   <li>{@code CarriageNoSign} {@code "left"} (NOT {@code "open"});</li>
 *   <li>{@code CabControls} v0..v5 migration (+ {@code "TestControls"} read fallback) +
 *       {@code "PendingTimetable"};</li>
 *   <li>Custom BE codecs delegated to {@link FreePaintNbtCodec}, {@link FreePlaceNbtCodec},
 *       and {@link WorkbenchNbtCodec} (preserving {@code wb_anchor} world-pos &lt;-&gt; relative
 *       {@code anchorOffset} conversion);</li>
 *   <li>Extensible {@link #registerSubCodec} hooks so {@code SignageNbtCodec} ({@code Z8-C06}),
 *       {@code StationNbtCodec} ({@code Z10-C03}), and custom codecs plug in cleanly.</li>
 * </ul>
 */
public final class BlockEntityPayloadCodec {

    /** Maximum decompressed NBT size permitted when reading binary {@link OpaqueNbtFallback} blobs (8 MiB). */
    public static final long MAX_OPAQUE_DECOMPRESSED_BYTES = 8L * 1024L * 1024L;

    // ---- Canonical BlockEntityType IDs for all 29 HeXie BlockEntities ----

    public static final BlockId BE_HX_STANDARD_BOGEY = BlockId.hexie("hx_standard_bogey");
    public static final BlockId BE_DF11G_BOGEY = BlockId.hexie("df11g_bogey");
    public static final BlockId BE_SS7D_BOGEY = BlockId.hexie("ss7d_bogey");
    public static final BlockId BE_CRH_BOGEY = BlockId.hexie("crh_bogey");

    public static final BlockId BE_CRH2A_HEAD = BlockId.hexie("crh2a_head");
    public static final BlockId BE_CRH1A_HEAD = BlockId.hexie("crh1a_head");
    public static final BlockId BE_SS7D_HEAD = BlockId.hexie("ss7d_head");
    public static final BlockId BE_CR200J_FRONT = BlockId.hexie("cr200j_front_block_entity");

    public static final BlockId BE_COUPLER = BlockId.hexie("coupler");
    public static final BlockId BE_CUSTOM_RENDERED_DOOR = BlockId.hexie("custom_rendered_door_entity");
    public static final BlockId BE_DRIVING_CONSOLE = BlockId.hexie("driving_console");

    public static final BlockId BE_CARRIAGE_TYPE_SIGN = BlockId.hexie("carriage_type_sign");
    public static final BlockId BE_CARRIAGE_NO_SIGN = BlockId.hexie("carriage_no_sign");
    public static final BlockId BE_LAQUERED_BOARD = BlockId.hexie("laquered_board");
    public static final BlockId BE_TRAIN_SPEED_SIGN = BlockId.hexie("carriage_speed_level_sign");
    public static final BlockId BE_CRH2A_PART = BlockId.hexie("crh2a_part");
    public static final BlockId BE_PASSENGER_PANEL = BlockId.hexie("passenger_panel");
    public static final BlockId BE_GROUND_STATION_SIGN = BlockId.hexie("ground_station_sign");

    public static final BlockId BE_FREE_PAINT_PANEL = BlockId.hexie("free_paint_panel");
    public static final BlockId BE_FREE_PAINT_ROOF = BlockId.hexie("free_paint_roof");
    public static final BlockId BE_FREE_PAINT_OMNI = BlockId.hexie("free_paint_omni");
    public static final BlockId BE_FREE_PLACE = BlockId.hexie("free_place");
    public static final BlockId BE_MODEL_WORKBENCH = BlockId.hexie("model_workbench");
    public static final BlockId BE_MODEL_WORKBENCH_COLLIDER = BlockId.hexie("model_workbench_collider");

    public static final BlockId BE_TURNS_A = BlockId.hexie("turns_a");
    public static final BlockId BE_TURNS_B = BlockId.hexie("turns_b");
    public static final BlockId BE_TICKET_VENDOR = BlockId.hexie("ticket_vendor");
    public static final BlockId BE_MEGAPHONE = BlockId.hexie("megaphone_block_entity");
    public static final BlockId BE_ELECTRIC_FENCE_DOOR = BlockId.hexie("electric_fence_door");
    public static final BlockId BE_OBJ_RENDERABLE_END_FACE = BlockId.hexie("obj_renderable_end_face_block_entity");

    // ---- Exact original H:\hexie NBT keys ----

    public static final String KEY_BOGEY_DATA = BogeyTuning.KEY_BOGEY_DATA;
    public static final String KEY_BOGEY_TYPE_ID = "HexieBogeyTypeId";
    public static final String KEY_BOGEY_STYLE = "BogeyStyle";
    public static final String KEY_BOGEY_SIZE = "BogeySize";
    public static final String KEY_UPSIDE_DOWN = "UpsideDown";
    public static final String KEY_FLOOR_HEIGHT = BogeyTuning.KEY_FLOOR_HEIGHT;
    public static final String KEY_LEGACY_FLOOR_MODE = BogeyTuning.KEY_LEGACY_FLOOR_MODE;
    public static final String KEY_LONGITUDINAL = BogeyTuning.KEY_LONGITUDINAL;
    public static final String KEY_REVERSED = BogeyTuning.KEY_REVERSED;

    public static final String KEY_HEAD_NUMBER = "HeadNumber";
    public static final String KEY_HEAD_BOGEY_ENABLED = BogeyTuning.KEY_HEAD_BOGEY_ENABLED;
    public static final String KEY_LEGACY_BOGEY_ENABLED = "BogeyEnabled";
    public static final String KEY_PHYSICAL_BOGEY_DATA = "PhysicalBogeyData";

    public static final String KEY_CRH1_ANIM_FROM = "CRH1HeadAnimationFrom";
    public static final String KEY_CRH1_ANIM_START = "CRH1HeadAnimationStart";
    public static final String KEY_CRH1_ANIM_TARGET = "CRH1HeadAnimationTarget";

    public static final String KEY_SS7D_NUMBER = "SS7DNumber";
    public static final String KEY_SS7D_BUREAU = "SS7DBureau";
    public static final String KEY_SS7D_DEPOT = "SS7DDepot";
    public static final String KEY_SS7D_DEPOT_VISIBLE = "SS7DDepotVisible";
    public static final String KEY_SS7D_SECOND_END = "SS7DSecondEnd";

    public static final String KEY_CR200J_FAIRING = "fairing";
    public static final String KEY_CR200J_WIND_SHIELD = "wind_shield";

    public static final String KEY_COUPLER_ADAPTER = "HexieCouplerAdapter";
    public static final String KEY_LEGACY_ADAPTER_ITEM = "AdapterItemId";
    public static final String KEY_RESCUE_OPEN = "HexieRescueKnuckleOpen";
    public static final String KEY_RESCUE_FROM = "HexieRescueKnuckleFrom";
    public static final String KEY_RESCUE_START = "HexieRescueKnuckleChangedAt";
    public static final String KEY_RESCUE_EXPOSED = "HexieRescueKnuckleExposed";
    public static final String KEY_RESCUE_COUPLED = "HexieRescueKnuckleCoupled";
    public static final String KEY_END_FACE_MARKINGS = "EndFaceMarkings";

    public static final String KEY_PASSENGER_FRAME = "PassengerFrame";
    public static final String KEY_REVERSE_SLIDE = "ReverseSlide";

    public static final String KEY_CAB_CONTROLS = "CabControls";
    public static final String KEY_LEGACY_TEST_CONTROLS = "TestControls";
    public static final String KEY_PENDING_TIMETABLE = "PendingTimetable";

    private static final String[] CARRIAGE_TYPE_FIELD_KEYS = {"a", "b", "c", "d", "e"};
    private static final String[] GROUND_STATION_KEYS = {"StationName", "Pinyin", "PreviousStation", "NextStation"};
    private static final List<String> RESCUE_KNUCKLE_KEYS = List.of(
            KEY_RESCUE_OPEN, KEY_RESCUE_FROM, KEY_RESCUE_START, KEY_RESCUE_EXPOSED, KEY_RESCUE_COUPLED);

    /** Pluggable sub-domain NBT codec adapter registered by Z8/Z9B/Z10 modules. */
    public interface PayloadSubCodec<T extends CellPayload> {
        T read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos);

        void write(CompoundTag target, T payload, @Nullable BlockState state, @Nullable BlockPos pos);
    }

    private static final Map<BlockId, PayloadSubCodec<? extends CellPayload>> SUB_CODECS_BY_ID = new ConcurrentHashMap<>();
    private static final Map<Class<? extends CellPayload>, PayloadSubCodec<? extends CellPayload>> SUB_CODECS_BY_CLASS =
            new ConcurrentHashMap<>();
    private static final Map<BlockId, BlockId> BLOCK_ID_TO_BE_ID_ALIASES = new ConcurrentHashMap<>();
    private static final Map<Block, Optional<BlockId>> LIVE_BLOCK_BE_CACHE = new ConcurrentHashMap<>();

    static {
        registerDefaultCodecs();
        registerDefaultBlockAliases();
    }

    private BlockEntityPayloadCodec() {}

    /**
     * Registers or overrides a sub-domain NBT codec for a specific BlockEntityType ID and/or {@link CellPayload} class
     * (used by {@code SignageNbtCodec}, {@code StationNbtCodec}, and custom {@code *NbtCodec}).
     */
    public static <T extends CellPayload> void registerSubCodec(
            @Nullable BlockId blockOrBeId,
            @Nullable Class<T> payloadClass,
            PayloadSubCodec<T> codec) {
        Objects.requireNonNull(codec, "codec");
        if (blockOrBeId != null) {
            SUB_CODECS_BY_ID.put(blockOrBeId, codec);
        }
        if (payloadClass != null) {
            SUB_CODECS_BY_CLASS.put(payloadClass, codec);
        }
    }

    /** Registers a static Block ID -&gt; BlockEntityType ID alias for offline NBT decoding without a live BlockState. */
    public static void registerBlockAlias(BlockId blockId, BlockId blockEntityTypeId) {
        Objects.requireNonNull(blockId, "blockId");
        Objects.requireNonNull(blockEntityTypeId, "blockEntityTypeId");
        BLOCK_ID_TO_BE_ID_ALIASES.put(blockId, blockEntityTypeId);
    }

    // =========================================================================
    // Primary 4-Method Platform Boundary Contract + Ergonomic Overloads
    // =========================================================================

    /**
     * Converts a live Minecraft {@link BlockEntity} into a strong-typed {@link CellPayload}
     * (or {@link OpaqueNbtFallback} via gzipped {@link NbtIo} ONLY for unrecognized vanilla/modded BEs).
     */
    public static Optional<CellPayload> fromBlockEntity(@Nullable BlockEntity be, HolderLookup.Provider registries) {
        if (be == null) {
            return Optional.empty();
        }
        Objects.requireNonNull(registries, "registries");
        BlockState state = be.getBlockState();
        BlockPos pos = be.getBlockPos();
        ResourceLocation beRl = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
        BlockId beId = beRl != null ? new BlockId(beRl.getNamespace(), beRl.getPath()) : null;

        // Direct O(1) fast paths avoiding per-sweep saveWithoutMetadata() + NBT round-trips
        if (be instanceof FreePaintPanelBlockEntity fp) {
            return Optional.of(fp.config().toCellData());
        }
        if (be instanceof FreePaintRoofBlockEntity fr) {
            return Optional.of(fr.config().toCellData());
        }
        if (be instanceof FreePaintOmniBlockEntity fo) {
            return Optional.of(fo.config().toCellData());
        }
        if (be instanceof ElectricFenceDoorEntity fence) {
            return Optional.of(StationDeviceCellData.electricFenceDoor(fence.xOffset));
        }
        if (be instanceof OBJRenderableEndFaceEntity endFace) {
            boolean open = state != null && state.hasProperty(DoorBlock.OPEN)
                    ? state.getValue(DoorBlock.OPEN)
                    : endFace.isDoorOpen;
            boolean rotate = state != null && state.getBlock() instanceof OBJRenderableEndFaceBlock b
                    ? b.isRotateDoor()
                    : endFace.isRotateDoor;
            return Optional.of(StationDeviceCellData.objEndFace(open, rotate, endFace.counter));
        }

        CompoundTag tag = be.saveWithoutMetadata(registries);
        if (beId != null) {
            PayloadSubCodec<?> sub = SUB_CODECS_BY_ID.get(beId);
            if (sub != null) {
                return Optional.ofNullable(sub.read(tag, state, pos));
            }
        }
        BlockId resolved = resolveBeId(beId, tag, state);
        if (resolved != null) {
            PayloadSubCodec<?> sub = SUB_CODECS_BY_ID.get(resolved);
            if (sub != null) {
                return Optional.ofNullable(sub.read(tag, state, pos));
            }
        }
        return encodeOpaqueFallback(beRl != null ? beRl.toString() : "", tag);
    }

    /** Decodes a Minecraft {@link CompoundTag} for {@code blockOrBeId} into a strong-typed {@link CellPayload}. */
    public static Optional<CellPayload> fromCompoundTag(@Nullable BlockId blockOrBeId, @Nullable CompoundTag tag) {
        return fromCompoundTag(blockOrBeId, tag, null, null);
    }

    /** Context-aware decode from a Minecraft {@link CompoundTag} with optional {@link BlockState} and {@link BlockPos}. */
    public static Optional<CellPayload> fromCompoundTag(
            @Nullable BlockId blockOrBeId,
            @Nullable CompoundTag tag,
            @Nullable BlockState state,
            @Nullable BlockPos pos) {
        if (tag == null) {
            return Optional.empty();
        }
        BlockId resolved = resolveBeId(blockOrBeId, tag, state);
        if (resolved != null) {
            PayloadSubCodec<?> sub = SUB_CODECS_BY_ID.get(resolved);
            if (sub != null) {
                return Optional.ofNullable(sub.read(tag, state, pos));
            }
        }
        String opaqueTypeId = tag.contains("id", Tag.TAG_STRING)
                ? tag.getString("id")
                : (resolved != null ? resolved.toString() : (blockOrBeId != null ? blockOrBeId.toString() : ""));
        return encodeOpaqueFallback(opaqueTypeId, tag);
    }

    /** Convenience read helper for StructureTemplate / static discovery callers with a live {@link BlockState}. */
    public static Optional<CellPayload> read(@Nullable BlockState state, @Nullable CompoundTag tag) {
        return read(state, tag, null);
    }

    /** Convenience read helper with {@link BlockState}, {@link CompoundTag}, and optional {@link BlockPos}. */
    public static Optional<CellPayload> read(
            @Nullable BlockState state, @Nullable CompoundTag tag, @Nullable BlockPos pos) {
        if (tag == null) {
            return Optional.empty();
        }
        BlockId blockId = blockIdOf(state);
        return fromCompoundTag(blockId, tag, state, pos);
    }

    /** Convenience read helper for callers holding a live {@link BlockEntity}. */
    public static Optional<CellPayload> read(
            @Nullable BlockState state, @Nullable BlockEntity be, HolderLookup.Provider registries) {
        return fromBlockEntity(be, registries);
    }

    /** Encodes a strong-typed {@link CellPayload} into a save-compatible Minecraft {@link CompoundTag}. */
    public static CompoundTag toCompoundTag(@Nullable BlockId blockOrBeId, CellPayload payload) {
        return toCompoundTag(blockOrBeId, payload, null, null);
    }

    /** Context-aware encode of a strong-typed {@link CellPayload} into a fresh {@link CompoundTag}. */
    public static CompoundTag toCompoundTag(
            @Nullable BlockId blockOrBeId,
            CellPayload payload,
            @Nullable BlockState state,
            @Nullable BlockPos pos) {
        Objects.requireNonNull(payload, "payload");
        CompoundTag out = new CompoundTag();
        writeInto(out, blockOrBeId, payload, state, pos);
        return out;
    }

    /** Encodes {@code payload} into a fresh {@link CompoundTag} without a BlockState/BlockPos context. */
    public static CompoundTag toCompoundTag(CellPayload payload) {
        return toCompoundTag(null, payload, null, null);
    }

    /** Encodes {@code payload} into a fresh {@link CompoundTag} with optional {@link BlockState} and {@link BlockPos}. */
    public static CompoundTag toCompoundTag(
            CellPayload payload, @Nullable BlockState state, @Nullable BlockPos pos) {
        return toCompoundTag(blockIdOf(state), payload, state, pos);
    }

    /** Convenience alias for {@link #toCompoundTag(CellPayload, BlockState, BlockPos)}. */
    public static CompoundTag write(CellPayload payload, @Nullable BlockState state, @Nullable BlockPos pos) {
        return toCompoundTag(payload, state, pos);
    }

    /**
     * Merge-preserving write: writes {@code payload} into {@code target} without clobbering unrelated
     * custom/third-party NBT keys already present on {@code target}.
     */
    @SuppressWarnings("unchecked")
    public static CompoundTag writeInto(
            CompoundTag target,
            @Nullable BlockId blockOrBeId,
            CellPayload payload,
            @Nullable BlockState state,
            @Nullable BlockPos pos) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(payload, "payload");

        if (payload instanceof OpaqueNbtFallback opaque) {
            CompoundTag decoded = decodeTagGzip(opaque.gzippedNbt());
            if (decoded != null) {
                stripPositionKeys(decoded);
                for (String key : decoded.getAllKeys()) {
                    Tag child = decoded.get(key);
                    if (child != null) {
                        target.put(key, child.copy());
                    }
                }
            }
            return target;
        }

        PayloadSubCodec<CellPayload> byClass =
                (PayloadSubCodec<CellPayload>) SUB_CODECS_BY_CLASS.get(payload.getClass());
        if (byClass != null) {
            byClass.write(target, payload, state, pos);
            return target;
        }

        BlockId resolved = resolveBeId(blockOrBeId, target, state);
        if (resolved != null) {
            PayloadSubCodec<CellPayload> byId = (PayloadSubCodec<CellPayload>) SUB_CODECS_BY_ID.get(resolved);
            if (byId != null) {
                byId.write(target, payload, state, pos);
                return target;
            }
        }
        return target;
    }

    /**
     * Applies a strong-typed {@link CellPayload} onto a live Minecraft {@link BlockEntity}, preserving
     * unrelated NBT keys on merge and stripping absolute {@code x}/{@code y}/{@code z} coordinates safely.
     */
    public static void applyToBlockEntity(
            BlockEntity be, CellPayload payload, HolderLookup.Provider registries) {
        Objects.requireNonNull(be, "be");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(registries, "registries");

        BlockState state = be.getBlockState();
        BlockPos pos = be.getBlockPos();

        if (be instanceof ElectricFenceDoorEntity fence
                && payload instanceof StationDeviceCellData device
                && device.kind() == StationDeviceCellData.DeviceKind.ELECTRIC_FENCE_DOOR) {
            fence.xOffset = device.xOffset();
            fence.setChanged();
            return;
        }
        if (be instanceof OBJRenderableEndFaceEntity endFace
                && payload instanceof StationDeviceCellData device
                && device.kind() == StationDeviceCellData.DeviceKind.OBJ_RENDERABLE_END_FACE) {
            endFace.isDoorOpen = device.isDoorOpen();
            endFace.isRotateDoor = device.isRotateDoor();
            endFace.counter = device.progress();
            endFace.setChanged();
            return;
        }

        ResourceLocation beRl = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
        BlockId beId = beRl != null ? new BlockId(beRl.getNamespace(), beRl.getPath()) : null;

        CompoundTag tag;
        if (payload instanceof OpaqueNbtFallback opaque) {
            CompoundTag decoded = decodeTagGzip(opaque.gzippedNbt());
            if (decoded == null) {
                return;
            }
            stripPositionKeys(decoded);
            tag = decoded;
        } else {
            // Merge-preserving write so any unrelated third-party/addon NBT on this BE is preserved verbatim
            tag = be.saveWithoutMetadata(registries);
            stripPositionKeys(tag);
            writeInto(tag, beId, payload, state, pos);
        }

        be.loadWithComponents(tag, registries);
        be.setChanged();
    }

    // =========================================================================
    // Dedicated Typed Sub-Codecs (Bogey, Heads, Coupler, Door, Console, Signage, Station)
    // =========================================================================

    /**
     * Verbatim port of original {@code BogeyStyleMigration.normalizeData(CompoundTag, String, ResourceLocation)}
     * delegating mapping rules to {@code :core} {@link BogeyStyleMigration}.
     */
    public static void normalizeBogeyStyleNbt(
            CompoundTag data, String styleKey, @Nullable ResourceLocation size) {
        if (data == null || styleKey == null || size == null || !data.contains(styleKey, Tag.TAG_STRING)) {
            return;
        }
        String saved = data.getString(styleKey);
        String normalized = BogeyStyleMigration.normalizeStyleId(saved, size.toString());
        if (normalized != null && !normalized.equals(saved)) {
            data.putString(styleKey, normalized);
        }
    }

    /**
     * Reads {@link BogeyCellData} from nested {@code "BogeyData"} (exact {@code BogeyFloorData} schema)
     * with transparent fallback for legacy {@code HexieFloorMode}, legacy flat keys, and
     * {@link BogeyStyleMigration}.
     */
    public static BogeyCellData readBogey(@Nullable CompoundTag tag, @Nullable BlockState state) {
        if (tag == null) {
            return defaultBogeyForState(state);
        }
        CompoundTag bogeyData = tag.contains(KEY_BOGEY_DATA, Tag.TAG_COMPOUND)
                ? tag.getCompound(KEY_BOGEY_DATA)
                : new CompoundTag();

        String style = firstNonEmpty(
                tag.getString(KEY_BOGEY_TYPE_ID),
                bogeyData.getString(KEY_BOGEY_TYPE_ID),
                bogeyData.getString(KEY_BOGEY_STYLE),
                tag.getString(KEY_BOGEY_STYLE),
                tag.getString("BogeyType"),
                tag.getString("BogeyTypeId"));
        if (style.isEmpty() && state != null && state.getBlock() instanceof StandaloneBogeyBlock sb) {
            style = sb.defaultBogeyTypeId();
        }
        String sizeId = firstNonEmpty(
                bogeyData.getString(KEY_BOGEY_SIZE),
                tag.getString(KEY_BOGEY_SIZE),
                inferBogeySizeId(state));
        if (!style.isEmpty() && !sizeId.isEmpty()) {
            style = BogeyStyleMigration.normalizeStyleId(style, sizeId);
        }

        int floorHeight = readFloorHeight(bogeyData, tag, BogeyCellData.defaultFloorHeightFor(style));
        int longitudinal = readLongitudinal(bogeyData, tag, 0);
        boolean reversed = readReversed(bogeyData, tag);
        boolean upsideDown = bogeyData.getBoolean(KEY_UPSIDE_DOWN) || tag.getBoolean(KEY_UPSIDE_DOWN);

        boolean headMounted = false;
        if (state != null) {
            Boolean propVal = booleanPropertyByName(state, "head_mounted");
            if (propVal != null) {
                headMounted = propVal;
            }
        }
        if (!headMounted) {
            headMounted = bogeyData.getBoolean("HeadMounted") || tag.getBoolean("HeadMounted");
        }

        return new BogeyCellData(style, floorHeight, longitudinal, reversed, headMounted, upsideDown);
    }

    /**
     * Writes {@link BogeyCellData} into {@code target} using the exact original nested {@code "BogeyData"}
     * schema (removing legacy {@code "HexieFloorMode"} verbatim to {@code BogeyFloorData.writeHeight}).
     */
    public static void writeBogey(CompoundTag target, BogeyCellData data) {
        Objects.requireNonNull(target, "target");
        BogeyCellData d = data != null ? data : BogeyCellData.DEFAULT;

        CompoundTag bogeyData = target.contains(KEY_BOGEY_DATA, Tag.TAG_COMPOUND)
                ? target.getCompound(KEY_BOGEY_DATA).copy()
                : new CompoundTag();
        bogeyData.putInt(KEY_FLOOR_HEIGHT, d.floorHeight());
        bogeyData.remove(KEY_LEGACY_FLOOR_MODE);
        bogeyData.putInt(KEY_LONGITUDINAL, d.longitudinal());
        bogeyData.putBoolean(KEY_REVERSED, d.reversed());
        if (!d.bogeyTypeId().isEmpty()) {
            bogeyData.putString(KEY_BOGEY_STYLE, d.bogeyTypeId());
            target.putString(KEY_BOGEY_TYPE_ID, d.bogeyTypeId());
        }
        if (d.upsideDown() || bogeyData.contains(KEY_UPSIDE_DOWN)) {
            bogeyData.putBoolean(KEY_UPSIDE_DOWN, d.upsideDown());
        }
        target.put(KEY_BOGEY_DATA, bogeyData);
    }

    /** Reads {@link HeadCellData.Crh2Head} preserving {@code HeadNumber}, {@code HeadBogeyEnabled}+{@code BogeyEnabled}, nested {@code BogeyData}, and {@code PhysicalBogeyData}. */
    public static HeadCellData.Crh2Head readCrh2Head(@Nullable CompoundTag tag, @Nullable BlockState state) {
        Face facing = horizontalFaceOf(state, Face.NORTH);
        if (tag == null) {
            return new HeadCellData.Crh2Head("", false, BogeyCellData.defaultHeadBogey(facing), new byte[0]);
        }
        String number = HeadCellData.Crh2Head.clean(tag.getString(KEY_HEAD_NUMBER));
        boolean bogeyEnabled = tag.contains(KEY_HEAD_BOGEY_ENABLED)
                ? tag.getBoolean(KEY_HEAD_BOGEY_ENABLED)
                : tag.getBoolean(KEY_LEGACY_BOGEY_ENABLED);

        CompoundTag bogeyTag = tag.contains(KEY_BOGEY_DATA, Tag.TAG_COMPOUND)
                ? tag.getCompound(KEY_BOGEY_DATA)
                : new CompoundTag();

        String style = bogeyTag.contains(KEY_BOGEY_STYLE, Tag.TAG_STRING)
                ? bogeyTag.getString(KEY_BOGEY_STYLE)
                : HeadCellData.Crh2Head.DEFAULT_BOGEY_STYLE;
        String sizeId = bogeyTag.getString(KEY_BOGEY_SIZE);
        if (!style.isEmpty() && !sizeId.isEmpty()) {
            style = BogeyStyleMigration.normalizeStyleId(style, sizeId);
        }
        boolean upsideDown = bogeyTag.contains(KEY_UPSIDE_DOWN, Tag.TAG_ANY_NUMERIC)
                && bogeyTag.getBoolean(KEY_UPSIDE_DOWN);
        int floorHeight = readFloorHeight(bogeyTag, new CompoundTag());
        int defaultLongitudinal = BogeyTuning.defaultHeadLongitudinal(facing);
        int longitudinal = readLongitudinal(bogeyTag, new CompoundTag(), defaultLongitudinal);
        boolean reversed = bogeyTag.getBoolean(KEY_REVERSED);
        BogeyCellData bogey = new BogeyCellData(style, floorHeight, longitudinal, reversed, true, upsideDown);

        byte[] physicalOpaque = new byte[0];
        if (tag.contains(KEY_PHYSICAL_BOGEY_DATA, Tag.TAG_COMPOUND)) {
            CompoundTag phys = tag.getCompound(KEY_PHYSICAL_BOGEY_DATA);
            if (!phys.isEmpty()) {
                physicalOpaque = encodeTagGzip(phys);
            }
        }
        return new HeadCellData.Crh2Head(number, bogeyEnabled, bogey, physicalOpaque);
    }

    /** Writes {@link HeadCellData.Crh2Head} using exact original {@code CRH2HeadEntity} / {@code HeadBogey} keys. */
    public static void writeCrh2Head(
            CompoundTag target, HeadCellData.Crh2Head data, @Nullable BlockState state) {
        Objects.requireNonNull(target, "target");
        HeadCellData.Crh2Head d = data != null ? data : HeadCellData.Crh2Head.DEFAULT;
        target.putString(KEY_HEAD_NUMBER, d.number());
        target.putBoolean(KEY_HEAD_BOGEY_ENABLED, d.bogeyEnabled());
        target.remove(KEY_LEGACY_BOGEY_ENABLED);

        CompoundTag bogeyTag = target.contains(KEY_BOGEY_DATA, Tag.TAG_COMPOUND)
                ? target.getCompound(KEY_BOGEY_DATA).copy()
                : new CompoundTag();
        bogeyTag.putString(KEY_BOGEY_STYLE, d.bogeyStyle());
        bogeyTag.putBoolean(KEY_UPSIDE_DOWN, d.upsideDown());
        bogeyTag.putInt(KEY_FLOOR_HEIGHT, d.bogey().floorHeight());
        bogeyTag.remove(KEY_LEGACY_FLOOR_MODE);
        bogeyTag.putInt(KEY_LONGITUDINAL, d.bogey().longitudinal());
        bogeyTag.putBoolean(KEY_REVERSED, d.bogey().reversed());
        target.put(KEY_BOGEY_DATA, bogeyTag);

        if (d.hasPhysicalBogeyOpaque()) {
            CompoundTag phys = decodeTagGzip(d.physicalBogeyOpaque());
            if (phys != null && !phys.isEmpty()) {
                target.put(KEY_PHYSICAL_BOGEY_DATA, phys);
            } else {
                target.remove(KEY_PHYSICAL_BOGEY_DATA);
            }
        } else {
            target.remove(KEY_PHYSICAL_BOGEY_DATA);
        }
    }

    /** Reads {@link HeadCellData.Crh1Head} verbatim to {@code CRH1HeadEntity} / {@code CRH1HeadAnimation}. */
    public static HeadCellData.Crh1Head readCrh1Head(@Nullable CompoundTag tag, @Nullable BlockState state) {
        boolean stateOpen = state != null
                && state.hasProperty(BlockStateProperties.OPEN)
                && state.getValue(BlockStateProperties.OPEN);
        if (tag == null) {
            return new HeadCellData.Crh1Head(false, 0f, 0L, stateOpen);
        }
        boolean hasFrom = tag.contains(KEY_CRH1_ANIM_FROM, Tag.TAG_ANY_NUMERIC);
        boolean hasStart = tag.contains(KEY_CRH1_ANIM_START, Tag.TAG_ANY_NUMERIC);
        boolean hasTarget = tag.contains(KEY_CRH1_ANIM_TARGET, Tag.TAG_BYTE);
        boolean hasAnim = hasFrom && hasStart;
        float from = hasFrom ? tag.getFloat(KEY_CRH1_ANIM_FROM) : 0f;
        long start = hasStart ? tag.getLong(KEY_CRH1_ANIM_START) : 0L;
        boolean targetOpen = hasTarget ? tag.getBoolean(KEY_CRH1_ANIM_TARGET) : stateOpen;
        return new HeadCellData.Crh1Head(hasAnim, from, start, targetOpen);
    }

    /** Writes {@link HeadCellData.Crh1Head} verbatim to {@code CRH1HeadEntity.writeData}. */
    public static void writeCrh1Head(CompoundTag target, HeadCellData.Crh1Head data) {
        Objects.requireNonNull(target, "target");
        HeadCellData.Crh1Head d = data != null ? data : HeadCellData.Crh1Head.DEFAULT;
        if (d.hasAnimation()) {
            target.putFloat(KEY_CRH1_ANIM_FROM, d.animFrom());
            target.putLong(KEY_CRH1_ANIM_START, d.animStartTick());
            target.putBoolean(KEY_CRH1_ANIM_TARGET, d.animTargetOpen());
        } else {
            target.remove(KEY_CRH1_ANIM_FROM);
            target.remove(KEY_CRH1_ANIM_START);
            target.remove(KEY_CRH1_ANIM_TARGET);
        }
        // Verbatim CRH1HeadEntity.writeData cleanup
        target.remove(KEY_HEAD_BOGEY_ENABLED);
        target.remove(KEY_BOGEY_DATA);
    }

    /** Reads {@link HeadCellData.Ss7dHead} verbatim to {@code SS7DHeadEntity}. */
    public static HeadCellData.Ss7dHead readSs7dHead(@Nullable CompoundTag tag) {
        if (tag == null) {
            return HeadCellData.Ss7dHead.DEFAULT;
        }
        String digits = tag.getString(KEY_SS7D_NUMBER);
        String bureau = tag.getString(KEY_SS7D_BUREAU);
        String depot = tag.getString(KEY_SS7D_DEPOT);
        boolean depotVisible = !tag.contains(KEY_SS7D_DEPOT_VISIBLE, Tag.TAG_BYTE)
                || tag.getBoolean(KEY_SS7D_DEPOT_VISIBLE);
        boolean secondEnd = tag.getBoolean(KEY_SS7D_SECOND_END);
        return new HeadCellData.Ss7dHead(digits, bureau, depot, depotVisible, secondEnd);
    }

    /** Writes {@link HeadCellData.Ss7dHead} verbatim to {@code SS7DHeadEntity}. */
    public static void writeSs7dHead(CompoundTag target, HeadCellData.Ss7dHead data) {
        Objects.requireNonNull(target, "target");
        HeadCellData.Ss7dHead d = data != null ? data : HeadCellData.Ss7dHead.DEFAULT;
        target.putString(KEY_SS7D_NUMBER, d.digits());
        target.putString(KEY_SS7D_BUREAU, d.bureau());
        target.putString(KEY_SS7D_DEPOT, d.depot());
        target.putBoolean(KEY_SS7D_DEPOT_VISIBLE, d.depotVisible());
        target.putBoolean(KEY_SS7D_SECOND_END, d.secondEnd());
    }

    /** Reads {@link HeadCellData.Cr200jFront} verbatim to {@code CR200jFrontBlockEntity}. */
    public static HeadCellData.Cr200jFront readCr200jFront(@Nullable CompoundTag tag) {
        if (tag == null) {
            return HeadCellData.Cr200jFront.DEFAULT;
        }
        boolean fairing = tag.contains(KEY_CR200J_FAIRING) && tag.getBoolean(KEY_CR200J_FAIRING);
        boolean windShield = !tag.contains(KEY_CR200J_WIND_SHIELD) || tag.getBoolean(KEY_CR200J_WIND_SHIELD);
        return new HeadCellData.Cr200jFront(fairing, windShield);
    }

    /** Writes {@link HeadCellData.Cr200jFront} verbatim to {@code CR200jFrontBlockEntity}. */
    public static void writeCr200jFront(CompoundTag target, HeadCellData.Cr200jFront data) {
        Objects.requireNonNull(target, "target");
        HeadCellData.Cr200jFront d = data != null ? data : HeadCellData.Cr200jFront.DEFAULT;
        target.putBoolean(KEY_CR200J_FAIRING, d.fairingOpen());
        target.putBoolean(KEY_CR200J_WIND_SHIELD, d.windShieldActive());
    }

    /**
     * Reads {@link CouplerCellData} verbatim to {@code CouplerBlockEntityBase}, {@code CouplerAdapterData},
     * {@code RescueCouplerState}, and {@code Carriage25EndFaceMarkings}, aliasing legacy
     * {@code "railways:knuckle" -> "hexie:knuckle"} cleanly.
     */
    public static CouplerCellData readCoupler(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return CouplerCellData.EMPTY;
        }
        Optional<CouplerCellData.AdapterRecord> adapter = Optional.ofNullable(readCouplerAdapter(tag));
        Optional<CouplerCellData.RescueKnuckleState> rescue = readRescueKnuckle(tag);
        Optional<CouplerCellData.EndFace25gMarkingsData> endFace =
                tag.contains(KEY_END_FACE_MARKINGS, Tag.TAG_COMPOUND)
                        && !tag.getCompound(KEY_END_FACE_MARKINGS).isEmpty()
                        ? Optional.of(readEndFace25g(tag.getCompound(KEY_END_FACE_MARKINGS)))
                        : Optional.empty();
        return new CouplerCellData(adapter, rescue, endFace);
    }

    /** Writes {@link CouplerCellData} verbatim to {@code CouplerBlockEntityBase}. */
    public static void writeCoupler(CompoundTag target, CouplerCellData data) {
        Objects.requireNonNull(target, "target");
        CouplerCellData d = data != null ? data : CouplerCellData.EMPTY;
        writeCouplerAdapter(target, d.adapter().orElse(null));
        writeRescueKnuckle(target, d.rescueKnuckle().orElse(null));
        if (d.endFace25g().isPresent()) {
            target.put(KEY_END_FACE_MARKINGS, writeEndFace25g(d.endFace25g().get()));
        } else {
            target.remove(KEY_END_FACE_MARKINGS);
        }
    }

    /**
     * Decodes a {@link CouplerCellData.AdapterRecord} from {@code "HexieCouplerAdapter"}
     * (canonicalizing {@code "railways:knuckle" -> "hexie:knuckle"}), with read fallback for
     * legacy early-V3 {@code "AdapterItemId"} / {@code "Items"} saves.
     */
    public static @Nullable CouplerCellData.AdapterRecord readCouplerAdapter(@Nullable CompoundTag root) {
        if (root == null) {
            return null;
        }
        if (root.contains(KEY_COUPLER_ADAPTER, Tag.TAG_COMPOUND)) {
            CompoundTag adapterTag = root.getCompound(KEY_COUPLER_ADAPTER);
            try {
                return decodeCouplerAdapterTag(adapterTag);
            } catch (IllegalArgumentException ignored) {
                // Fallback for early-V3 simplified {"Items":[{"Item":"..."}]} schema
                if (adapterTag.contains("Items", Tag.TAG_LIST)) {
                    ListTag items = adapterTag.getList("Items", Tag.TAG_COMPOUND);
                    if (!items.isEmpty()) {
                        CouplerCellData.AdapterRecord legacy = legacyAdapterByItemId(items.getCompound(0).getString("Item"));
                        if (legacy != null) return legacy;
                    }
                }
            }
        }
        String legacyItem = root.getString(KEY_LEGACY_ADAPTER_ITEM);
        return legacyItem.isEmpty() ? null : legacyAdapterByItemId(legacyItem);
    }

    /** Encodes a {@link CouplerCellData.AdapterRecord} verbatim to {@code CouplerAdapterData.write}. */
    public static void writeCouplerAdapter(
            CompoundTag root, @Nullable CouplerCellData.AdapterRecord adapter) {
        Objects.requireNonNull(root, "root");
        root.remove(KEY_LEGACY_ADAPTER_ITEM);
        if (adapter == null) {
            root.remove(KEY_COUPLER_ADAPTER);
            return;
        }
        root.put(KEY_COUPLER_ADAPTER, encodeCouplerAdapterTag(adapter));
    }

    /** Reads {@link CouplerCellData.EndFace25gMarkingsData} verbatim to {@code Carriage25EndFaceMarkings.fromTag}. */
    public static CouplerCellData.EndFace25gMarkingsData readEndFace25g(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return CouplerCellData.EndFace25gMarkingsData.DEFAULT;
        }
        int rows = CouplerCellData.EndFace25gMarkingsData.REPAIR_ROWS;
        String[] dates = new String[rows];
        String[] units = new String[rows];
        Arrays.fill(dates, "");
        Arrays.fill(units, "");
        ListTag dateList = tag.getList("RepairDates", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(rows, dateList.size()); i++) {
            dates[i] = dateList.getString(i);
        }
        ListTag unitList = tag.getList("RepairUnits", Tag.TAG_STRING);
        for (int i = 0; i < Math.min(rows, unitList.size()); i++) {
            units[i] = unitList.getString(i);
        }
        int color = tag.contains("EmblemColor", Tag.TAG_INT)
                ? tag.getInt("EmblemColor")
                : CouplerCellData.EndFace25gMarkingsData.DEFAULT_RED;
        return new CouplerCellData.EndFace25gMarkingsData(
                tag.getString("Depot"),
                tag.getString("Capacity"),
                tag.getString("TareWeight"),
                tag.getString("LoadWeight"),
                tag.getString("TotalLength"),
                tag.getString("ConversionLength"),
                tag.getString("EndNumber"),
                List.of(dates),
                List.of(units),
                color);
    }

    /** Writes {@link CouplerCellData.EndFace25gMarkingsData} verbatim to {@code Carriage25EndFaceMarkings.toTag}. */
    public static CompoundTag writeEndFace25g(CouplerCellData.EndFace25gMarkingsData m) {
        CouplerCellData.EndFace25gMarkingsData d = m != null ? m : CouplerCellData.EndFace25gMarkingsData.DEFAULT;
        CompoundTag tag = new CompoundTag();
        tag.putString("Depot", d.depot());
        tag.putString("Capacity", d.capacity());
        tag.putString("TareWeight", d.tareWeight());
        tag.putString("LoadWeight", d.loadWeight());
        tag.putString("TotalLength", d.totalLength());
        tag.putString("ConversionLength", d.conversionLength());
        tag.putString("EndNumber", d.endNumber());
        ListTag dates = new ListTag();
        for (String s : d.repairDates()) dates.add(StringTag.valueOf(s));
        tag.put("RepairDates", dates);
        ListTag units = new ListTag();
        for (String s : d.repairUnits()) units.add(StringTag.valueOf(s));
        tag.put("RepairUnits", units);
        tag.putInt("EmblemColor", d.emblemColor());
        return tag;
    }

    /** Reads {@link DoorCellData} verbatim to {@code CustomRenderedDoorEntity}. */
    public static DoorCellData readDoor(@Nullable CompoundTag tag, @Nullable BlockState state) {
        boolean supportsFrame = state == null
                || !(state.getBlock() instanceof CustomRenderedDoorBlock door)
                || door.supportsPassengerFrame();
        boolean lower = state == null
                || !state.hasProperty(DoorBlock.HALF)
                || state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER;
        boolean open = state != null
                && state.hasProperty(DoorBlock.OPEN)
                && state.getValue(DoorBlock.OPEN);
        if (tag == null) {
            return new DoorCellData(supportsFrame, false, open);
        }
        boolean passengerFrame = supportsFrame
                && (!tag.contains(KEY_PASSENGER_FRAME) || tag.getBoolean(KEY_PASSENGER_FRAME));
        boolean reverseSlide = supportsFrame && lower && tag.getBoolean(KEY_REVERSE_SLIDE);
        return new DoorCellData(passengerFrame, reverseSlide, open);
    }

    /** Writes {@link DoorCellData} verbatim to {@code CustomRenderedDoorEntity.writeAppearance}. */
    public static void writeDoor(CompoundTag target, DoorCellData data, @Nullable BlockState state) {
        Objects.requireNonNull(target, "target");
        DoorCellData d = data != null ? data : DoorCellData.DEFAULT;
        boolean supportsFrame = state == null
                || !(state.getBlock() instanceof CustomRenderedDoorBlock door)
                || door.supportsPassengerFrame();
        if (!supportsFrame) {
            return;
        }
        target.putBoolean(KEY_PASSENGER_FRAME, d.passengerFrame());
        boolean lower = state == null
                || !state.hasProperty(DoorBlock.HALF)
                || state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER;
        if (lower) {
            target.putBoolean(KEY_REVERSE_SLIDE, d.reverseSlide());
        } else {
            target.remove(KEY_REVERSE_SLIDE);
        }
    }

    /**
     * Reads {@link ConsoleCellData} verbatim to {@code DrivingConsoleEntity} + {@code CabModuleNbt} v0..v5
     * (including {@code "TestControls"} fallback and {@code "PendingTimetable"} opaque bytes).
     */
    public static ConsoleCellData readConsole(@Nullable CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return ConsoleCellData.NEUTRAL;
        }
        byte[] pendingTimetable = new byte[0];
        if (tag.contains(KEY_PENDING_TIMETABLE, Tag.TAG_COMPOUND)) {
            CompoundTag tt = tag.getCompound(KEY_PENDING_TIMETABLE);
            if (!tt.isEmpty()) {
                pendingTimetable = encodeTagGzip(tt);
            }
        }

        CompoundTag cabTag = tag.contains(KEY_CAB_CONTROLS, Tag.TAG_COMPOUND)
                ? tag.getCompound(KEY_CAB_CONTROLS)
                : tag.getCompound(KEY_LEGACY_TEST_CONTROLS);
        if (cabTag.isEmpty()) {
            return ConsoleCellData.NEUTRAL.withPendingTimetableOpaque(pendingTimetable);
        }

        try {
            return readCabModuleNbt(cabTag, pendingTimetable);
        } catch (IllegalArgumentException ex) {
            HexieNeoForgeMod.LOGGER.debug("Falling back to neutral ConsoleCellData for malformed CabControls tag", ex);
            return ConsoleCellData.NEUTRAL.withPendingTimetableOpaque(pendingTimetable);
        }
    }

    /** Writes {@link ConsoleCellData} verbatim to {@code DrivingConsoleEntity} + {@code CabModuleNbt} v5. */
    public static void writeConsole(CompoundTag target, ConsoleCellData data) {
        Objects.requireNonNull(target, "target");
        ConsoleCellData d = data != null ? data : ConsoleCellData.NEUTRAL;

        CompoundTag cab = new CompoundTag();
        cab.putInt("CabVersion", 5);
        cab.putBoolean("Enabled", d.enabled());
        cab.putBoolean("Simple", d.simple());
        cab.putDouble("Power", d.power());
        cab.putDouble("Brake", d.brake());
        cab.putInt("Reverser", d.reverser());
        cab.putBoolean("Automatic", d.automatic());
        cab.putDouble("ServiceBrake", d.serviceBrake());
        cab.putBoolean("Parking", d.parking());
        cab.putBoolean("EmergencyHandle", d.emergencyHandle());
        cab.putBoolean("Emergency", d.emergencyLatched());
        cab.putBoolean("Released", d.brakeReleased());
        if (!d.controlValues().isEmpty()) {
            CompoundTag positions = new CompoundTag();
            d.controlValues().forEach(positions::putInt);
            cab.put("HandlePositions", positions);
        }
        target.put(KEY_CAB_CONTROLS, cab);
        target.remove(KEY_LEGACY_TEST_CONTROLS);

        if (d.hasPendingTimetable()) {
            CompoundTag tt = decodeTagGzip(d.pendingTimetableOpaque());
            if (tt != null && !tt.isEmpty()) {
                target.put(KEY_PENDING_TIMETABLE, tt);
            } else {
                target.remove(KEY_PENDING_TIMETABLE);
            }
        } else {
            target.remove(KEY_PENDING_TIMETABLE);
        }
    }

    // =========================================================================
    // Binary NbtIo Gzip Helpers (Zero SNBT)
    // =========================================================================

    /** Serializes a {@link CompoundTag} to gzipped binary NBT bytes via {@link NbtIo#writeCompressed}. */
    public static byte[] encodeTagGzip(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return new byte[0];
        }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
            NbtIo.writeCompressed(tag, baos);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to gzip-encode CompoundTag", e);
        }
    }

    /** Deserializes gzipped binary NBT bytes via bounded {@link NbtIo#readCompressed} (null on empty/corrupt input). */
    public static @Nullable CompoundTag decodeTagGzip(byte[] gzippedBytes) {
        if (gzippedBytes == null || gzippedBytes.length == 0) {
            return null;
        }
        try {
            return NbtIo.readCompressed(
                    new ByteArrayInputStream(gzippedBytes),
                    NbtAccounter.create(MAX_OPAQUE_DECOMPRESSED_BYTES));
        } catch (IOException | RuntimeException e) {
            HexieNeoForgeMod.LOGGER.debug("Failed to decode gzipped opaque NBT payload ({} bytes)", gzippedBytes.length, e);
            return null;
        }
    }

    // =========================================================================
    // Default Sub-Codec Registration (All 29 HeXie BEs)
    // =========================================================================

    private static void registerDefaultCodecs() {
        // 1. Bogeys (4 BE families)
        PayloadSubCodec<BogeyCellData> bogeyCodec = new PayloadSubCodec<>() {
            @Override
            public BogeyCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readBogey(tag, state);
            }

            @Override
            public void write(CompoundTag target, BogeyCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeBogey(target, payload);
            }
        };
        registerSubCodec(BE_HX_STANDARD_BOGEY, BogeyCellData.class, bogeyCodec);
        registerSubCodec(BE_DF11G_BOGEY, null, bogeyCodec);
        registerSubCodec(BE_SS7D_BOGEY, null, bogeyCodec);
        registerSubCodec(BE_CRH_BOGEY, null, bogeyCodec);

        // 2. Heads (4 BEs)
        registerSubCodec(BE_CRH2A_HEAD, HeadCellData.Crh2Head.class, new PayloadSubCodec<>() {
            @Override
            public HeadCellData.Crh2Head read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readCrh2Head(tag, state);
            }

            @Override
            public void write(CompoundTag target, HeadCellData.Crh2Head payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeCrh2Head(target, payload, state);
            }
        });
        registerSubCodec(BE_CRH1A_HEAD, HeadCellData.Crh1Head.class, new PayloadSubCodec<>() {
            @Override
            public HeadCellData.Crh1Head read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readCrh1Head(tag, state);
            }

            @Override
            public void write(CompoundTag target, HeadCellData.Crh1Head payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeCrh1Head(target, payload);
            }
        });
        registerSubCodec(BE_SS7D_HEAD, HeadCellData.Ss7dHead.class, new PayloadSubCodec<>() {
            @Override
            public HeadCellData.Ss7dHead read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readSs7dHead(tag);
            }

            @Override
            public void write(CompoundTag target, HeadCellData.Ss7dHead payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeSs7dHead(target, payload);
            }
        });
        registerSubCodec(BE_CR200J_FRONT, HeadCellData.Cr200jFront.class, new PayloadSubCodec<>() {
            @Override
            public HeadCellData.Cr200jFront read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readCr200jFront(tag);
            }

            @Override
            public void write(CompoundTag target, HeadCellData.Cr200jFront payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeCr200jFront(target, payload);
            }
        });

        // 3. Coupler (1 BE)
        registerSubCodec(BE_COUPLER, CouplerCellData.class, new PayloadSubCodec<>() {
            @Override
            public CouplerCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readCoupler(tag);
            }

            @Override
            public void write(CompoundTag target, CouplerCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeCoupler(target, payload);
            }
        });

        // 4. Custom Rendered Door (1 BE)
        registerSubCodec(BE_CUSTOM_RENDERED_DOOR, DoorCellData.class, new PayloadSubCodec<>() {
            @Override
            public DoorCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readDoor(tag, state);
            }

            @Override
            public void write(CompoundTag target, DoorCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeDoor(target, payload, state);
            }
        });

        // 5. Driving Console (1 BE)
        registerSubCodec(BE_DRIVING_CONSOLE, ConsoleCellData.class, new PayloadSubCodec<>() {
            @Override
            public ConsoleCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readConsole(tag);
            }

            @Override
            public void write(CompoundTag target, ConsoleCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeConsole(target, payload);
            }
        });

        // 6. Signage (7 BEs — default 1:1 H:\hexie codecs; SignageNbtCodec / StationNbtCodec may override via registerSubCodec)
        registerSubCodec(BE_CARRIAGE_TYPE_SIGN, SignageCellData.CarriageTypeSign.class, new PayloadSubCodec<>() {
            @Override
            public SignageCellData.CarriageTypeSign read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readCarriageTypeSign(tag, state);
            }

            @Override
            public void write(CompoundTag target, SignageCellData.CarriageTypeSign payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeCarriageTypeSign(target, payload);
            }
        });
        registerSubCodec(BE_CARRIAGE_NO_SIGN, SignageCellData.CarriageNoSign.class, new PayloadSubCodec<>() {
            @Override
            public SignageCellData.CarriageNoSign read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readCarriageNoSign(tag);
            }

            @Override
            public void write(CompoundTag target, SignageCellData.CarriageNoSign payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeCarriageNoSign(target, payload);
            }
        });
        registerSubCodec(BE_LAQUERED_BOARD, SignageCellData.LacqueredBoard.class, new PayloadSubCodec<>() {
            @Override
            public SignageCellData.LacqueredBoard read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readLacqueredBoard(tag);
            }

            @Override
            public void write(CompoundTag target, SignageCellData.LacqueredBoard payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeLacqueredBoard(target, payload);
            }
        });
        registerSubCodec(BE_TRAIN_SPEED_SIGN, SignageCellData.TrainSpeedSign.class, new PayloadSubCodec<>() {
            @Override
            public SignageCellData.TrainSpeedSign read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readTrainSpeedSign(tag);
            }

            @Override
            public void write(CompoundTag target, SignageCellData.TrainSpeedSign payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeTrainSpeedSign(target, payload);
            }
        });
        registerSubCodec(BE_CRH2A_PART, SignageCellData.VehicleMarkingPanel.class, new PayloadSubCodec<>() {
            @Override
            public SignageCellData.VehicleMarkingPanel read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readVehicleMarkingPanel(tag, state);
            }

            @Override
            public void write(CompoundTag target, SignageCellData.VehicleMarkingPanel payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeVehicleMarkingPanel(target, payload);
            }
        });
        registerSubCodec(BE_PASSENGER_PANEL, SignageCellData.PassengerPanel.class, new PayloadSubCodec<>() {
            @Override
            public SignageCellData.PassengerPanel read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return new SignageCellData.PassengerPanel(tag.getString("PassengerCarriageNumber"));
            }

            @Override
            public void write(CompoundTag target, SignageCellData.PassengerPanel payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writePassengerCarriageNumber(target, payload.carriageNumber());
            }
        });
        registerSubCodec(BE_GROUND_STATION_SIGN, SignageCellData.GroundStationSign.class, new PayloadSubCodec<>() {
            @Override
            public SignageCellData.GroundStationSign read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return readGroundStationSign(tag);
            }

            @Override
            public void write(CompoundTag target, SignageCellData.GroundStationSign payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeGroundStationSign(target, payload);
            }
        });

        // 7. Custom Systems (5 BEs — directly delegated to Z9B-C13 *NbtCodecs!)
        registerSubCodec(BE_FREE_PAINT_PANEL, FreePaintPanelCellData.class, new PayloadSubCodec<>() {
            @Override
            public FreePaintPanelCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return FreePaintNbtCodec.readPanelCellData(tag);
            }

            @Override
            public void write(CompoundTag target, FreePaintPanelCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                FreePaintNbtCodec.writePanelBlockEntityTag(target, payload);
            }
        });
        registerSubCodec(BE_FREE_PAINT_ROOF, FreePaintRoofCellData.class, new PayloadSubCodec<>() {
            @Override
            public FreePaintRoofCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return FreePaintNbtCodec.readRoofCellData(tag);
            }

            @Override
            public void write(CompoundTag target, FreePaintRoofCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                FreePaintNbtCodec.writeRoofBlockEntityTag(target, payload);
            }
        });
        registerSubCodec(BE_FREE_PAINT_OMNI, FreePaintOmniCellData.class, new PayloadSubCodec<>() {
            @Override
            public FreePaintOmniCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return FreePaintNbtCodec.readOmniCellData(tag);
            }

            @Override
            public void write(CompoundTag target, FreePaintOmniCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                FreePaintNbtCodec.writeOmniBlockEntityTag(target, payload);
            }
        });
        registerSubCodec(BE_FREE_PLACE, FreePlaceCellData.class, new PayloadSubCodec<>() {
            @Override
            public FreePlaceCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return FreePlaceNbtCodec.readCellData(tag);
            }

            @Override
            public void write(CompoundTag target, FreePlaceCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                FreePlaceNbtCodec.writeCellData(target, payload);
            }
        });
        registerSubCodec(BE_MODEL_WORKBENCH, ModelWorkbenchCellData.class, new PayloadSubCodec<>() {
            @Override
            public ModelWorkbenchCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                boolean open = state != null
                        && state.hasProperty(BlockStateProperties.OPEN)
                        && state.getValue(BlockStateProperties.OPEN);
                return WorkbenchNbtCodec.readWorkbenchCellData(tag, open, pos);
            }

            @Override
            public void write(CompoundTag target, ModelWorkbenchCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                target.remove(WorkbenchNbtCodec.KEY_COLLIDERS);
                WorkbenchNbtCodec.writeWorkbenchCellData(target, payload, pos);
            }
        });
        registerSubCodec(BE_MODEL_WORKBENCH_COLLIDER, WorkbenchColliderCellData.class, new PayloadSubCodec<>() {
            @Override
            public WorkbenchColliderCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return WorkbenchNbtCodec.readColliderCellData(tag, pos);
            }

            @Override
            public void write(CompoundTag target, WorkbenchColliderCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                target.remove(WorkbenchNbtCodec.KEY_COLLIDER_ANCHOR);
                target.remove(WorkbenchNbtCodec.KEY_COLLIDER_STATIC_BOXES);
                target.remove(WorkbenchNbtCodec.KEY_COLLIDER_DOOR_BOXES);
                WorkbenchNbtCodec.writeColliderCellData(target, payload, pos);
            }
        });

        // 8. Station Devices & Misc (6 BEs — default 1:1 H:\hexie codecs; StationNbtCodec may override via registerSubCodec)
        PayloadSubCodec<StationDeviceCellData> stationWriter = new PayloadSubCodec<>() {
            @Override
            public StationDeviceCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return StationDeviceCellData.turnstile(tag.getInt("timer"), tag.getBoolean("exit"));
            }

            @Override
            public void write(CompoundTag target, StationDeviceCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeStationDevice(target, payload);
            }
        };
        registerSubCodec(BE_TURNS_A, StationDeviceCellData.class, stationWriter);
        registerSubCodec(BE_TURNS_B, null, new PayloadSubCodec<StationDeviceCellData>() {
            @Override
            public StationDeviceCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return StationDeviceCellData.turnstileCr(tag.getInt("timer"), tag.getBoolean("exit"));
            }

            @Override
            public void write(CompoundTag target, StationDeviceCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                writeStationDevice(target, payload);
            }
        });
        registerSubCodec(BE_TICKET_VENDOR, null, new PayloadSubCodec<StationDeviceCellData>() {
            @Override
            public StationDeviceCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return StationDeviceCellData.ticketVendor();
            }

            @Override
            public void write(CompoundTag target, StationDeviceCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                // TicketVendorEntity persists no NBT keys verbatim to H:\hexie
            }
        });
        registerSubCodec(BE_MEGAPHONE, null, new PayloadSubCodec<StationDeviceCellData>() {
            @Override
            public StationDeviceCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return StationDeviceCellData.megaphone(tag.getInt("timer"));
            }

            @Override
            public void write(CompoundTag target, StationDeviceCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                // MegaphoneBlockEntity persists no NBT keys verbatim to H:\hexie
            }
        });
        registerSubCodec(BE_ELECTRIC_FENCE_DOOR, null, new PayloadSubCodec<StationDeviceCellData>() {
            @Override
            public StationDeviceCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                return StationDeviceCellData.electricFenceDoor(tag.contains("x_offset") ? tag.getFloat("x_offset") : 0f);
            }

            @Override
            public void write(CompoundTag target, StationDeviceCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                // ElectricFenceDoorEntity persists no NBT keys verbatim to H:\hexie
            }
        });
        registerSubCodec(BE_OBJ_RENDERABLE_END_FACE, null, new PayloadSubCodec<StationDeviceCellData>() {
            @Override
            public StationDeviceCellData read(CompoundTag tag, @Nullable BlockState state, @Nullable BlockPos pos) {
                boolean open = state != null && state.hasProperty(DoorBlock.OPEN) && state.getValue(DoorBlock.OPEN);
                boolean rotate = state != null && state.getBlock() instanceof OBJRenderableEndFaceBlock b && b.isRotateDoor();
                return StationDeviceCellData.objEndFace(open, rotate, open ? 1f : 0f);
            }

            @Override
            public void write(CompoundTag target, StationDeviceCellData payload, @Nullable BlockState state, @Nullable BlockPos pos) {
                // OBJRenderableEndFaceEntity persists no NBT keys verbatim to H:\hexie
            }
        });
    }

    private static void registerDefaultBlockAliases() {
        // Signage block IDs -> BE IDs
        registerBlockAlias(BlockId.hexie("train_bottom_panel_block"), BE_CARRIAGE_TYPE_SIGN);
        registerBlockAlias(BlockId.hexie("train_no_block"), BE_CARRIAGE_NO_SIGN);
        registerBlockAlias(BlockId.hexie("laquered_board_block"), BE_LAQUERED_BOARD);
        registerBlockAlias(BlockId.hexie("train_speed_block"), BE_TRAIN_SPEED_SIGN);

        // Station block IDs -> BE IDs
        registerBlockAlias(BlockId.hexie("turns_a_block"), BE_TURNS_A);
        registerBlockAlias(BlockId.hexie("turns_b_block"), BE_TURNS_B);
        registerBlockAlias(BlockId.hexie("megaphone"), BE_MEGAPHONE);
        registerBlockAlias(BlockId.hexie("electric_fence_door_block"), BE_ELECTRIC_FENCE_DOOR);

        // Head / Console / Coupler / Custom block IDs -> BE IDs
        registerBlockAlias(BlockId.hexie("cr200j_front"), BE_CR200J_FRONT);
        registerBlockAlias(BlockId.hexie("crh1a_driving_console"), BE_DRIVING_CONSOLE);
        registerBlockAlias(BlockId.hexie("crh2a_driving_console"), BE_DRIVING_CONSOLE);
        registerBlockAlias(BlockId.hexie("crh2a_nonstandard_driving_console"), BE_DRIVING_CONSOLE);
        registerBlockAlias(BlockId.hexie("general_janney_coupler"), BE_COUPLER);
        registerBlockAlias(BlockId.hexie("scharfenberg_coupler"), BE_COUPLER);
        registerBlockAlias(BlockId.hexie("crh2a_auto_coupler"), BE_COUPLER);
        registerBlockAlias(BlockId.hexie("universal_coupler"), BE_COUPLER);
        registerBlockAlias(BlockId.hexie("carriage25g_endface_dc600"), BE_COUPLER);
        registerBlockAlias(BlockId.hexie("crh2a_endface"), BE_COUPLER);
        registerBlockAlias(BlockId.hexie("crh1a_endface"), BE_COUPLER);
        registerBlockAlias(BlockId.hexie("carriage25g_ac_kld29"), BE_FREE_PLACE);
        registerBlockAlias(BlockId.hexie("carriage25g_ac_kld40"), BE_FREE_PLACE);

        // Standalone bogey block IDs -> BE IDs
        registerBlockAlias(BlockId.hexie("dt206_bogey"), BE_CRH_BOGEY);
        registerBlockAlias(BlockId.hexie("sktb200_bogey"), BE_CRH_BOGEY);
        registerBlockAlias(BlockId.hexie("crh1a_motor_bogey"), BE_CRH_BOGEY);
        registerBlockAlias(BlockId.hexie("crh1a_trailer_bogey"), BE_CRH_BOGEY);
        registerBlockAlias(BlockId.hexie("df11g_backward_bogey"), BE_DF11G_BOGEY);
        registerBlockAlias(BlockId.hexie("qj_bogey"), BE_DF11G_BOGEY);
        registerBlockAlias(BlockId.hexie("qj_backward_bogey"), BE_DF11G_BOGEY);
        registerBlockAlias(BlockId.hexie("ss7d_front_bogey"), BE_SS7D_BOGEY);
        registerBlockAlias(BlockId.hexie("pk209p_bogey"), BE_HX_STANDARD_BOGEY);
        registerBlockAlias(BlockId.hexie("pk209p_no_motor_bogey"), BE_HX_STANDARD_BOGEY);
        registerBlockAlias(BlockId.hexie("pk209p_backward_bogey"), BE_HX_STANDARD_BOGEY);
        registerBlockAlias(BlockId.hexie("sw160_bogey"), BE_HX_STANDARD_BOGEY);
        registerBlockAlias(BlockId.hexie("sw220k_bogey"), BE_HX_STANDARD_BOGEY);
        registerBlockAlias(BlockId.hexie("sw220k_backward_bogey"), BE_HX_STANDARD_BOGEY);
    }

    // =========================================================================
    // Internal Helper Implementations (100% H:\hexie Parity)
    // =========================================================================

    private static @Nullable BlockId resolveBeId(
            @Nullable BlockId blockOrBeId, @Nullable CompoundTag tag, @Nullable BlockState state) {
        if (tag != null && tag.contains("id", Tag.TAG_STRING)) {
            String rawId = tag.getString("id");
            if (!rawId.isEmpty()) {
                try {
                    BlockId parsed = BlockId.parse(rawId);
                    if (SUB_CODECS_BY_ID.containsKey(parsed)) {
                        return parsed;
                    }
                    BlockId aliased = BLOCK_ID_TO_BE_ID_ALIASES.get(parsed);
                    if (aliased != null) {
                        return aliased;
                    }
                } catch (IllegalArgumentException ignored) {
                    // Malformed "id" tag; continue to blockOrBeId / BlockState lookup
                }
            }
        }
        if (blockOrBeId != null) {
            if (SUB_CODECS_BY_ID.containsKey(blockOrBeId)) {
                return blockOrBeId;
            }
            BlockId aliased = BLOCK_ID_TO_BE_ID_ALIASES.get(blockOrBeId);
            if (aliased != null) {
                return aliased;
            }
        }
        if (state != null && state.hasBlockEntity()) {
            Optional<BlockId> live = LIVE_BLOCK_BE_CACHE.computeIfAbsent(state.getBlock(), block -> {
                BlockState def = block.defaultBlockState();
                for (BlockEntityType<?> type : BuiltInRegistries.BLOCK_ENTITY_TYPE) {
                    if (type.isValid(def)) {
                        ResourceLocation rl = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type);
                        if (rl != null) {
                            return Optional.of(new BlockId(rl.getNamespace(), rl.getPath()));
                        }
                    }
                }
                return Optional.empty();
            });
            if (live.isPresent()) {
                return live.get();
            }
        }
        return blockOrBeId;
    }

    private static Optional<CellPayload> encodeOpaqueFallback(String beTypeId, CompoundTag tag) {
        if (tag == null) {
            return Optional.empty();
        }
        CompoundTag cleaned = tag.copy();
        stripPositionKeys(cleaned);
        if (cleaned.isEmpty() && (beTypeId == null || beTypeId.isBlank())) {
            return Optional.empty();
        }
        byte[] gzipped = encodeTagGzip(cleaned);
        if (gzipped.length == 0 && (beTypeId == null || beTypeId.isBlank())) {
            return Optional.empty();
        }
        return Optional.of(new OpaqueNbtFallback(beTypeId == null ? "" : beTypeId, gzipped));
    }

    private static void stripPositionKeys(CompoundTag tag) {
        tag.remove("x");
        tag.remove("y");
        tag.remove("z");
    }

    private static String inferBogeySizeId(@Nullable BlockState state) {
        BlockId bid = blockIdOf(state);
        if (bid == null || !bid.isHexie()) {
            return "";
        }
        return switch (bid.path()) {
            case "qj_bogey" -> BogeyStyleMigration.QJ.toString();
            case "qj_backward_bogey" -> BogeyStyleMigration.QJ_BACKWARD.toString();
            case "df11g_bogey" -> BogeyStyleMigration.DF11G.toString();
            case "df11g_backward_bogey" -> BogeyStyleMigration.DF11G_BACKWARD.toString();
            default -> "";
        };
    }

    private static BogeyCellData defaultBogeyForState(@Nullable BlockState state) {
        String style = (state != null && state.getBlock() instanceof StandaloneBogeyBlock sb)
                ? sb.defaultBogeyTypeId()
                : "";
        boolean headMounted = state != null && Boolean.TRUE.equals(booleanPropertyByName(state, "head_mounted"));
        return new BogeyCellData(style, BogeyCellData.DEFAULT_HEIGHT, 0, false, headMounted, false);
    }

    private static int readFloorHeight(CompoundTag bogeyData, CompoundTag rootTag) {
        return readFloorHeight(bogeyData, rootTag, BogeyCellData.DEFAULT_HEIGHT);
    }

    private static int readFloorHeight(CompoundTag bogeyData, CompoundTag rootTag, int fallbackHeight) {
        if (bogeyData.contains(KEY_FLOOR_HEIGHT, Tag.TAG_ANY_NUMERIC)) {
            int h = bogeyData.getInt(KEY_FLOOR_HEIGHT);
            return BogeyCellData.validHeight(h) ? h : fallbackHeight;
        }
        if (bogeyData.contains(KEY_LEGACY_FLOOR_MODE, Tag.TAG_ANY_NUMERIC)) {
            return BogeyCellData.legacyModeToHeight(bogeyData.getInt(KEY_LEGACY_FLOOR_MODE));
        }
        if (rootTag.contains(KEY_FLOOR_HEIGHT, Tag.TAG_ANY_NUMERIC)) {
            int h = rootTag.getInt(KEY_FLOOR_HEIGHT);
            return BogeyCellData.validHeight(h) ? h : fallbackHeight;
        }
        if (rootTag.contains("FloorHeight", Tag.TAG_ANY_NUMERIC)) {
            int h = rootTag.getInt("FloorHeight");
            return BogeyCellData.validHeight(h) ? h : fallbackHeight;
        }
        if (rootTag.contains(KEY_LEGACY_FLOOR_MODE, Tag.TAG_ANY_NUMERIC)) {
            return BogeyCellData.legacyModeToHeight(rootTag.getInt(KEY_LEGACY_FLOOR_MODE));
        }
        return fallbackHeight;
    }

    private static int readLongitudinal(CompoundTag bogeyData, CompoundTag rootTag, int fallback) {
        if (bogeyData.contains(KEY_LONGITUDINAL, Tag.TAG_ANY_NUMERIC)) {
            int v = bogeyData.getInt(KEY_LONGITUDINAL);
            return BogeyCellData.validLongitudinal(v) ? v : fallback;
        }
        if (rootTag.contains(KEY_LONGITUDINAL, Tag.TAG_ANY_NUMERIC)) {
            int v = rootTag.getInt(KEY_LONGITUDINAL);
            return BogeyCellData.validLongitudinal(v) ? v : fallback;
        }
        if (rootTag.contains("Longitudinal", Tag.TAG_ANY_NUMERIC)) {
            int v = rootTag.getInt("Longitudinal");
            return BogeyCellData.validLongitudinal(v) ? v : fallback;
        }
        return fallback;
    }

    private static boolean readReversed(CompoundTag bogeyData, CompoundTag rootTag) {
        if (bogeyData.contains(KEY_REVERSED)) {
            return bogeyData.getBoolean(KEY_REVERSED);
        }
        if (rootTag.contains(KEY_REVERSED)) {
            return rootTag.getBoolean(KEY_REVERSED);
        }
        return rootTag.getBoolean("Reversed");
    }

    private static CouplerCellData.AdapterRecord decodeCouplerAdapterTag(CompoundTag tag) {
        List<CouplerCellData.AdapterRecord> layers = new ArrayList<>();
        if (tag.contains("Layers", Tag.TAG_LIST)) {
            for (Tag layer : tag.getList("Layers", Tag.TAG_COMPOUND)) {
                layers.add(decodeCouplerAdapterTag((CompoundTag) layer));
            }
        }
        String item = tag.getString("Item");
        String firstModel = CouplerCellData.canonicalizeCouplerModel(tag.getString("FirstModel"));
        String secondModel = CouplerCellData.canonicalizeCouplerModel(tag.getString("SecondModel"));
        double thickness = tag.getDouble("Thickness");
        if (!tag.contains("Offset")) {
            return new CouplerCellData.AdapterRecord(item, firstModel, secondModel, thickness, layers);
        }
        if (!tag.contains("Offset", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid adapter offset");
        }
        CompoundTag offset = tag.getCompound("Offset");
        for (String key : List.of("X", "Y", "Z")) {
            if (!offset.contains(key, Tag.TAG_DOUBLE)) {
                throw new IllegalArgumentException("Missing adapter offset " + key);
            }
        }
        Point3 pt = new Point3(offset.getDouble("X"), offset.getDouble("Y"), offset.getDouble("Z"));
        return new CouplerCellData.AdapterRecord(item, firstModel, secondModel, thickness, pt, layers);
    }

    private static CompoundTag encodeCouplerAdapterTag(CouplerCellData.AdapterRecord adapter) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Item", adapter.itemId());
        tag.putString("FirstModel", adapter.firstModel());
        tag.putString("SecondModel", adapter.secondModel());
        tag.putDouble("Thickness", adapter.thickness());
        if (adapter.offset().x() != 0.0 || adapter.offset().y() != 0.0) {
            CompoundTag offset = new CompoundTag();
            offset.putDouble("X", adapter.offset().x());
            offset.putDouble("Y", adapter.offset().y());
            offset.putDouble("Z", adapter.offset().z());
            tag.put("Offset", offset);
        }
        if (!adapter.layers().isEmpty()) {
            ListTag layers = new ListTag();
            for (CouplerCellData.AdapterRecord layer : adapter.layers()) {
                layers.add(encodeCouplerAdapterTag(layer));
            }
            tag.put("Layers", layers);
        }
        return tag;
    }

    private static @Nullable CouplerCellData.AdapterRecord legacyAdapterByItemId(String itemId) {
        if (CouplerAdapterRules.RESCUE_COUPLER_ID.equals(itemId)) {
            return new CouplerCellData.AdapterRecord(
                    CouplerAdapterRules.RESCUE_COUPLER_ID,
                    CouplerAdapterRules.AUTO_MODEL,
                    CouplerAdapterRules.KNUCKLE_MODEL,
                    CouplerAdapterRules.RESCUE_ADAPTER_THICKNESS,
                    CouplerAdapterRules.RESCUE_ADAPTER_OFFSET);
        }
        return null;
    }

    private static Optional<CouplerCellData.RescueKnuckleState> readRescueKnuckle(CompoundTag tag) {
        boolean anyPresent = false;
        for (String key : RESCUE_KNUCKLE_KEYS) {
            if (tag.contains(key)) {
                anyPresent = true;
                break;
            }
        }
        if (!anyPresent) {
            return Optional.empty();
        }
        boolean open = !tag.contains(KEY_RESCUE_OPEN) || tag.getBoolean(KEY_RESCUE_OPEN);
        boolean hasTransition = tag.contains(KEY_RESCUE_FROM, Tag.TAG_ANY_NUMERIC)
                && tag.contains(KEY_RESCUE_START, Tag.TAG_ANY_NUMERIC);
        float from = hasTransition ? tag.getFloat(KEY_RESCUE_FROM) : (open ? 1f : 0f);
        long changedAt = hasTransition ? tag.getLong(KEY_RESCUE_START) : 0L;
        boolean hasSyncFlags = tag.contains(KEY_RESCUE_EXPOSED) && tag.contains(KEY_RESCUE_COUPLED);
        boolean exposed = hasSyncFlags && tag.getBoolean(KEY_RESCUE_EXPOSED);
        boolean coupled = hasSyncFlags && tag.getBoolean(KEY_RESCUE_COUPLED);
        return Optional.of(new CouplerCellData.RescueKnuckleState(
                open, hasTransition, from, changedAt, hasSyncFlags, exposed, coupled));
    }

    private static void writeRescueKnuckle(
            CompoundTag target, @Nullable CouplerCellData.RescueKnuckleState rescue) {
        if (rescue == null) {
            for (String key : RESCUE_KNUCKLE_KEYS) {
                target.remove(key);
            }
            return;
        }
        target.putBoolean(KEY_RESCUE_OPEN, rescue.open());
        if (rescue.hasTransition()) {
            target.putFloat(KEY_RESCUE_FROM, rescue.from());
            target.putLong(KEY_RESCUE_START, rescue.changedAt());
        } else {
            target.remove(KEY_RESCUE_FROM);
            target.remove(KEY_RESCUE_START);
        }
        if (rescue.hasSyncFlags()) {
            target.putBoolean(KEY_RESCUE_EXPOSED, rescue.exposed());
            target.putBoolean(KEY_RESCUE_COUPLED, rescue.coupled());
        } else {
            target.remove(KEY_RESCUE_EXPOSED);
            target.remove(KEY_RESCUE_COUPLED);
        }
    }

    /** Exact verbatim port of {@code CabModuleNbt.read(CompoundTag)} (versions 0..5). */
    private static ConsoleCellData readCabModuleNbt(CompoundTag tag, byte[] pendingTimetable) {
        if (tag.contains("CabVersion") && !tag.contains("CabVersion", Tag.TAG_INT)) {
            throw new IllegalArgumentException("Invalid cab version type");
        }
        int version = tag.contains("CabVersion") ? tag.getInt("CabVersion") : 0;
        if (version < 0 || version > 5) {
            throw new IllegalArgumentException("Unsupported cab version " + version);
        }
        requireTag(tag, "Power", version == 0 ? Tag.TAG_INT : Tag.TAG_DOUBLE);
        requireTag(tag, "Reverser", Tag.TAG_INT);
        requireTag(tag, "Automatic", Tag.TAG_BYTE);
        requireTag(tag, "Parking", Tag.TAG_BYTE);
        requireTag(tag, "Emergency", Tag.TAG_BYTE);
        if (version == 0) {
            requireTag(tag, "Brake", Tag.TAG_INT);
        } else {
            requireTag(tag, "ServiceBrake", Tag.TAG_DOUBLE);
            requireTag(tag, "EmergencyHandle", Tag.TAG_BYTE);
        }
        if (version >= 2) {
            requireTag(tag, "Brake", Tag.TAG_DOUBLE);
            requireTag(tag, "Released", Tag.TAG_BYTE);
        }
        if (version >= 3) {
            requireTag(tag, "Enabled", Tag.TAG_BYTE);
        }
        if (version >= 4) {
            requireTag(tag, "Simple", Tag.TAG_BYTE);
        }
        if (version == 4) {
            requireTag(tag, "DetailedEnabled", Tag.TAG_BYTE);
        }
        int legacyBrake = version == 0 ? tag.getInt("Brake") : 0;
        if (version == 0 && (legacyBrake < 0 || legacyBrake > 11)) {
            throw new IllegalArgumentException("Invalid legacy brake notch");
        }
        double power = version == 0 ? tag.getInt("Power") / 10.0 : tag.getDouble("Power");
        double service = version == 0 ? Math.min(10, legacyBrake) / 10.0 : tag.getDouble("ServiceBrake");
        if (version < 2) {
            if (!Double.isFinite(service) || service < 0.0 || service > 1.0) {
                throw new IllegalArgumentException("Invalid legacy service brake");
            }
            service *= TrainControl.Source.CAB_MANUAL.serviceBrakeLimit();
        }
        boolean emergencyHandle = version == 0 ? legacyBrake == 11 : tag.getBoolean("EmergencyHandle");
        boolean emergency = tag.getBoolean("Emergency") || (version < 2 && emergencyHandle);
        boolean parking = tag.getBoolean("Parking");
        double brake = version >= 2 ? tag.getDouble("Brake") : (emergency || parking ? 1.0 : service);
        boolean released = version >= 2 && tag.getBoolean("Released");
        int reverser = tag.getInt("Reverser");
        boolean enabled = version >= 3 ? tag.getBoolean("Enabled") : reverser != 0;
        boolean simple = version >= 4 && tag.getBoolean("Simple");
        if (version == 4 && simple) {
            enabled &= tag.getBoolean("DetailedEnabled");
        }
        boolean automatic = tag.getBoolean("Automatic");
        Map<String, Integer> positions = new LinkedHashMap<>();
        if (tag.contains("HandlePositions")) {
            requireTag(tag, "HandlePositions", Tag.TAG_COMPOUND);
            CompoundTag savedPositions = tag.getCompound("HandlePositions");
            for (String key : savedPositions.getAllKeys()) {
                requireTag(savedPositions, key, Tag.TAG_INT);
                positions.put(key, savedPositions.getInt(key));
            }
        }
        return new ConsoleCellData(
                enabled, automatic, simple,
                power, brake, reverser,
                service, parking, emergencyHandle, emergency, released,
                positions, pendingTimetable);
    }

    private static void requireTag(CompoundTag tag, String key, int expectedType) {
        if (!tag.contains(key, expectedType)) {
            throw new IllegalArgumentException("Missing or invalid cab field " + key);
        }
    }

    // ---- Default Signage Sub-Codecs (1:1 H:\hexie keys) ----

    private static SignageCellData.CarriageTypeSign readCarriageTypeSign(
            CompoundTag tag, @Nullable BlockState state) {
        int color = tag.contains("Color") ? tag.getInt("Color") : defaultCarriageTypeColor(state);
        String[] fields = SignageCellData.CarriageTypeSign.DEFAULT_FIELDS.toArray(String[]::new);
        for (int i = 0; i < CARRIAGE_TYPE_FIELD_KEYS.length; i++) {
            String key = CARRIAGE_TYPE_FIELD_KEYS[i];
            if (tag.contains(key)) {
                fields[i] = tag.getString(key);
            }
        }
        return new SignageCellData.CarriageTypeSign(List.of(fields), color);
    }

    private static void writeCarriageTypeSign(CompoundTag target, SignageCellData.CarriageTypeSign data) {
        for (int i = 0; i < CARRIAGE_TYPE_FIELD_KEYS.length; i++) {
            target.putString(CARRIAGE_TYPE_FIELD_KEYS[i], data.fields().get(i));
        }
        target.putInt("Color", data.color());
    }

    private static int defaultCarriageTypeColor(@Nullable BlockState state) {
        String typeVal = state != null ? stringPropertyByName(state, "type") : null;
        if (typeVal == null) {
            return SignageCellData.COLOR_YELLOW;
        }
        return switch (typeVal.toUpperCase(Locale.ROOT)) {
            case "P25B", "P25BM" -> SignageCellData.COLOR_YELLOW2;
            case "P25G", "P25GM" -> SignageCellData.COLOR_RED;
            case "P25ZA", "P25ZB", "P25ZC" -> SignageCellData.COLOR_BLUE2;
            case "P25TA", "P25TB", "P25TM" -> SignageCellData.COLOR_BLUE3;
            case "P25KA", "P25KB", "P25KC", "P25KM" -> SignageCellData.COLOR_BLUE;
            default -> SignageCellData.COLOR_YELLOW;
        };
    }

    private static SignageCellData.CarriageNoSign readCarriageNoSign(CompoundTag tag) {
        String msg = tag.contains("message") ? tag.getString("message") : "0";
        // Exact H:\hexie key: "left" (NOT "open"!)
        boolean left = !tag.contains("left") || tag.getBoolean("left");
        int color = tag.contains("color") ? tag.getInt("color") : SignageCellData.COLOR_RED;
        return new SignageCellData.CarriageNoSign(msg, left, color);
    }

    private static void writeCarriageNoSign(CompoundTag target, SignageCellData.CarriageNoSign data) {
        target.putString("message", data.message());
        target.putBoolean("left", data.leftSide());
        target.putInt("color", data.color());
    }

    private static SignageCellData.LacqueredBoard readLacqueredBoard(CompoundTag tag) {
        int type = tag.getInt("type");
        String[] messages = new String[SignageCellData.LacqueredBoard.SLOT_COUNT];
        Arrays.fill(messages, "");
        for (int i = 0; i < messages.length; i++) {
            String key = "content " + i;
            if (tag.contains(key)) {
                messages[i] = tag.getString(key);
            }
        }
        int beltColor = tag.contains("beltColor")
                ? tag.getInt("beltColor")
                : SignageCellData.LacqueredBoard.DEFAULT_BELT_COLOR;
        int textColor = tag.contains("textColor")
                ? tag.getInt("textColor")
                : SignageCellData.LacqueredBoard.DEFAULT_TEXT_COLOR;
        int pinyinColor = tag.contains("pinyinColor")
                ? tag.getInt("pinyinColor")
                : SignageCellData.LacqueredBoard.DEFAULT_PINYIN_COLOR;
        double xOffset = tag.contains("x_offset")
                ? tag.getDouble("x_offset")
                : SignageCellData.LacqueredBoard.DEFAULT_X_OFFSET;
        return new SignageCellData.LacqueredBoard(type, List.of(messages), xOffset, beltColor, textColor, pinyinColor);
    }

    private static void writeLacqueredBoard(CompoundTag target, SignageCellData.LacqueredBoard data) {
        target.putInt("type", data.boardType());
        for (int i = 0; i < SignageCellData.LacqueredBoard.SLOT_COUNT; i++) {
            target.putString("content " + i, data.messages().get(i));
        }
        target.putInt("beltColor", data.beltColor());
        target.putInt("textColor", data.textColor());
        target.putInt("pinyinColor", data.pinyinColor());
        target.putDouble("x_offset", data.xOffset());
    }

    private static SignageCellData.TrainSpeedSign readTrainSpeedSign(CompoundTag tag) {
        String content = tag.contains("content")
                ? tag.getString("content")
                : SignageCellData.TrainSpeedSign.DEFAULT_CONTENT;
        int color = tag.contains("color") ? tag.getInt("color") : SignageCellData.COLOR_RED;
        float xOffset = tag.contains("x_offset") ? tag.getFloat("x_offset") : 0f;
        float yOffset = tag.contains("y_offset") ? tag.getFloat("y_offset") : 0f;
        boolean xRevert = tag.contains("x_revert") && tag.getBoolean("x_revert");
        boolean yRevert = tag.contains("y_revert") && tag.getBoolean("y_revert");
        return new SignageCellData.TrainSpeedSign(content, color, xOffset, yOffset, xRevert, yRevert);
    }

    private static void writeTrainSpeedSign(CompoundTag target, SignageCellData.TrainSpeedSign data) {
        target.putString("content", data.content());
        target.putInt("color", data.color());
        target.putFloat("x_offset", data.xOffset());
        target.putFloat("y_offset", data.yOffset());
        target.putBoolean("x_revert", data.xRevert());
        target.putBoolean("y_revert", data.yRevert());
    }

    private static SignageCellData.VehicleMarkingPanel readVehicleMarkingPanel(
            CompoundTag tag, @Nullable BlockState state) {
        String carriageNumber = SignageCellData.cleanPassengerCarriageNumber(
                tag.getString("PassengerCarriageNumber"));

        String[] emuFields = new String[SignageCellData.VehicleMarkingPanel.EMU_FIELD_COUNT];
        boolean hasLegacyText = false;
        for (int i = 0; i < emuFields.length; i++) {
            emuFields[i] = SignageCellData.GroundStationSign.clean(tag.getString("CarriageMarking" + i));
            if (!emuFields[i].isBlank()) hasLegacyText = true;
        }

        String[] series25Fields = new String[SignageCellData.VehicleMarkingPanel.SERIES25_FIELD_COUNT];
        boolean hasSeries25Text = false;
        for (int i = 0; i < series25Fields.length; i++) {
            String key = "CarriageMarking25_" + i;
            series25Fields[i] = tag.contains(key, Tag.TAG_STRING)
                    ? SignageCellData.GroundStationSign.clean(tag.getString(key))
                    : "";
            if (!series25Fields[i].isBlank()) hasSeries25Text = true;
        }

        SignageCellData.MarkingStyle defaultStyle = defaultMarkingStyle(state);
        SignageCellData.MarkingStyle style;
        if (tag.contains("CarriageMarkingStyle", Tag.TAG_STRING)) {
            style = SignageCellData.MarkingStyle.fromName(tag.getString("CarriageMarkingStyle"), defaultStyle);
        } else if (hasLegacyText) {
            style = SignageCellData.MarkingStyle.EMU_3;
        } else if (hasSeries25Text) {
            style = SignageCellData.MarkingStyle.SERIES_25;
        } else {
            style = defaultStyle;
        }

        int color;
        if (tag.contains("CarriageMarkingColor", Tag.TAG_ANY_NUMERIC)) {
            color = tag.getInt("CarriageMarkingColor") & 0xFFFFFF;
        } else {
            color = hasLegacyText && !hasSeries25Text
                    ? SignageCellData.COLOR_EMU_DARK
                    : defaultMarkingColor(state);
        }

        boolean descriptionLeft = tag.getBoolean("DescriptionLeft");
        int markingSlot = Math.max(0, Math.min(1, tag.getInt("CarriageMarkingSlot")));

        int[] logos = tag.getIntArray("HarmonyLogos");
        int h0 = logos.length > 0 && logos[0] >= 1 && logos[0] <= 2 ? logos[0] : 0;
        int h1 = logos.length > 1 && logos[1] >= 1 && logos[1] <= 2 ? logos[1] : 0;

        SignageCellData.PanelTextRecord label0 = tag.contains("PanelText0", Tag.TAG_COMPOUND)
                ? readPanelTextRecord(tag.getCompound("PanelText0"))
                : SignageCellData.PanelTextRecord.EMPTY;
        SignageCellData.PanelTextRecord label1 = tag.contains("PanelText1", Tag.TAG_COMPOUND)
                ? readPanelTextRecord(tag.getCompound("PanelText1"))
                : SignageCellData.PanelTextRecord.EMPTY;

        return new SignageCellData.VehicleMarkingPanel(
                carriageNumber, List.of(emuFields), List.of(series25Fields),
                style, color, descriptionLeft, markingSlot, h0, h1, label0, label1);
    }

    private static void writeVehicleMarkingPanel(
            CompoundTag target, SignageCellData.VehicleMarkingPanel data) {
        writePassengerCarriageNumber(target, data.carriageNumber());
        for (int i = 0; i < SignageCellData.VehicleMarkingPanel.EMU_FIELD_COUNT; i++) {
            target.putString("CarriageMarking" + i, data.fields().get(i));
        }
        for (int i = 0; i < SignageCellData.VehicleMarkingPanel.SERIES25_FIELD_COUNT; i++) {
            target.putString("CarriageMarking25_" + i, data.series25Fields().get(i));
        }
        target.putString("CarriageMarkingStyle", data.markingStyle().serializedName());
        target.putInt("CarriageMarkingColor", data.markingColor());
        target.putBoolean("DescriptionLeft", data.descriptionLeft());
        target.putInt("CarriageMarkingSlot", data.markingSlot());
        target.putIntArray("HarmonyLogos", new int[]{data.harmony0(), data.harmony1()});
        writeOptionalPanelText(target, "PanelText0", data.label0());
        writeOptionalPanelText(target, "PanelText1", data.label1());
    }

    private static SignageCellData.PanelTextRecord readPanelTextRecord(CompoundTag tag) {
        float size = tag.contains("FontSize")
                ? tag.getFloat("FontSize")
                : SignageCellData.PanelTextRecord.legacySizeFromInt(tag.getInt("Size"));
        return new SignageCellData.PanelTextRecord(
                tag.getString("Text"), size, tag.getInt("X"), tag.getInt("Y"),
                tag.getString("Font"), tag.getInt("Spacing"));
    }

    private static void writeOptionalPanelText(
            CompoundTag target, String key, SignageCellData.PanelTextRecord rec) {
        if (rec == null || rec.text().isEmpty()) {
            target.remove(key);
            return;
        }
        CompoundTag t = new CompoundTag();
        t.putString("Text", rec.text());
        t.putFloat("FontSize", rec.size());
        t.putInt("X", rec.x());
        t.putInt("Y", rec.y());
        t.putString("Font", rec.font());
        t.putInt("Spacing", rec.spacing());
        target.put(key, t);
    }

    private static void writePassengerCarriageNumber(CompoundTag target, String value) {
        String clean = SignageCellData.cleanPassengerCarriageNumber(value);
        if (clean.isEmpty()) {
            target.remove("PassengerCarriageNumber");
        } else {
            target.putString("PassengerCarriageNumber", clean);
        }
    }

    private static SignageCellData.MarkingStyle defaultMarkingStyle(@Nullable BlockState state) {
        if (state != null && state.getBlock() instanceof VehicleMarkingSurface surface) {
            return surface.defaultMarkingStyle() == PanelMarkingStyle.SERIES_25
                    ? SignageCellData.MarkingStyle.SERIES_25
                    : SignageCellData.MarkingStyle.EMU_3;
        }
        return SignageCellData.MarkingStyle.EMU_3;
    }

    private static int defaultMarkingColor(@Nullable BlockState state) {
        if (state != null && state.getBlock() instanceof VehicleMarkingSurface surface) {
            return surface.defaultMarkingColor() & 0xFFFFFF;
        }
        return SignageCellData.COLOR_EMU_DARK;
    }

    private static SignageCellData.GroundStationSign readGroundStationSign(CompoundTag tag) {
        int savedStyle = tag.getInt("FontStyle");
        int fontStyle = (savedStyle >= 0 && savedStyle < SignageCellData.GroundStationSign.FONT_COUNT) ? savedStyle : 0;
        String[] fields = new String[GROUND_STATION_KEYS.length];
        for (int i = 0; i < GROUND_STATION_KEYS.length; i++) {
            String key = GROUND_STATION_KEYS[i];
            fields[i] = tag.contains(key)
                    ? SignageCellData.GroundStationSign.clean(tag.getString(key))
                    : SignageCellData.GroundStationSign.DEFAULT_TEXT;
        }
        return new SignageCellData.GroundStationSign(fontStyle, List.of(fields));
    }

    private static void writeGroundStationSign(CompoundTag target, SignageCellData.GroundStationSign data) {
        target.putInt("FontStyle", data.fontStyle());
        for (int i = 0; i < GROUND_STATION_KEYS.length; i++) {
            target.putString(GROUND_STATION_KEYS[i], data.fields().get(i));
        }
    }

    private static void writeStationDevice(CompoundTag target, StationDeviceCellData data) {
        if (data.kind() == StationDeviceCellData.DeviceKind.TURNSTILE
                || data.kind() == StationDeviceCellData.DeviceKind.TURNSTILE_CR) {
            target.putInt("timer", data.timer());
            target.putBoolean("exit", data.isExit());
        }
    }

    // ---- BlockState Property Helpers ----

    private static @Nullable BlockId blockIdOf(@Nullable BlockState state) {
        if (state == null) return null;
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return rl != null ? new BlockId(rl.getNamespace(), rl.getPath()) : null;
    }

    private static Face horizontalFaceOf(@Nullable BlockState state, Face fallback) {
        if (state != null && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction d = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            return NeoForgeLevelBlockSpace.toFace(d);
        }
        return fallback;
    }

    private static @Nullable Boolean booleanPropertyByName(BlockState state, String name) {
        for (Property<?> prop : state.getProperties()) {
            if (name.equals(prop.getName()) && state.getValue(prop) instanceof Boolean b) {
                return b;
            }
        }
        return null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static @Nullable String stringPropertyByName(BlockState state, String name) {
        for (Property prop : state.getProperties()) {
            if (name.equals(prop.getName())) {
                return prop.getName(state.getValue(prop));
            }
        }
        return null;
    }

    private static String firstNonEmpty(String... candidates) {
        for (String s : candidates) {
            if (s != null && !s.isBlank()) {
                return s.trim();
            }
        }
        return "";
    }
}
