package willow.train.hexie.running.runtime;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.CouplerCellData.RescueKnuckleState;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.running.coupler.CouplerCatalog;

/**
 * Mechanical coupling topology drives the persisted Janney knuckle block state, captured coupler
 * visual state, and Z0 {@link RescueKnuckleState} on a carriage's {@link BlockSpace}.
 *
 * <p>Pure-Java 1:1 port of {@code willow.train.hexie.compat.create.motion.JanneyCouplingState}:
 * <ul>
 *   <li>Iterates only the carriage's indexed {@link CouplingEndpoint} list and maps each
 *       {@link CouplingEndpoint#blockCenter()} into carriage space by horizontal {@code forward}.</li>
 *   <li>For {@value #GENERAL_JANNEY_COUPLER} and {@value #SS7D_HEAD}, sets {@code open = !coupled && adapter == null}
 *       when changed and updates {@link VehicleRuntime#updateCouplerVisual} strictly for those two block IDs.</li>
 *   <li>Delegates rescue adapter knuckle state and smooth transition timing exclusively to
 *       {@link CouplerCellData.RescueKnuckleState#sync} and {@link CouplerCellData.RescueKnuckleState#withOpen}.</li>
 * </ul>
 */
public final class JanneyCouplingState {
    public static final String GENERAL_JANNEY_COUPLER = "hexie:general_janney_coupler";
    public static final String SS7D_HEAD = "hexie:ss7d_head";
    public static final BlockId GENERAL_JANNEY_COUPLER_ID = BlockId.hexie("general_janney_coupler");
    public static final BlockId SS7D_HEAD_ID = BlockId.hexie("ss7d_head");
    public static final String PROPERTY_OPEN = "open";
    public static final String RESCUE_COUPLER_ID = CouplerAdapterRules.RESCUE_COUPLER_ID;

    private static final Point3 ZERO_OFFSET = new Point3(0.0, 0.0, 0.0);

    private JanneyCouplingState() {}

    /** Synchronizes Janney and rescue knuckle states for {@code carriageSpace.spaceId()} in {@code runtime}. */
    public static boolean sync(BlockSpace carriageSpace, VehicleRuntime runtime, Face forward, long gameTime) {
        Objects.requireNonNull(carriageSpace, "carriageSpace");
        return sync(carriageSpace.spaceId(), carriageSpace, runtime, forward, gameTime);
    }

    /** Synchronizes Janney and rescue knuckle states using a horizontal {@link CouplingFacing}. */
    public static boolean sync(BlockSpace carriageSpace, VehicleRuntime runtime, CouplingFacing forward, long gameTime) {
        Objects.requireNonNull(carriageSpace, "carriageSpace");
        return sync(carriageSpace.spaceId(), carriageSpace, runtime, toFace(forward), gameTime);
    }

    /** Synchronizes Janney and rescue knuckle states for {@code carriageId} using a horizontal {@link CouplingFacing}. */
    public static boolean sync(UUID carriageId, BlockSpace carriageSpace, VehicleRuntime runtime,
                               CouplingFacing forward, long gameTime) {
        return sync(carriageId, carriageSpace, runtime, toFace(forward), gameTime);
    }

    /**
     * Synchronizes all coupler endpoints of {@code carriageId} against {@code runtime} topology onto
     * {@code carriageSpace}.
     *
     * @return {@code true} if any cell state/payload or coupler visual was modified
     */
    public static boolean sync(UUID carriageId, BlockSpace carriageSpace, VehicleRuntime runtime,
                               Face forward, long gameTime) {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(carriageSpace, "carriageSpace");
        Objects.requireNonNull(runtime, "runtime");
        requireHorizontal(forward);

        CarriageDefinition definition = runtime.definition(carriageId);
        List<CouplingEndpoint> endpoints = definition.couplings();
        boolean changed = false;

        // The definition already indexes the few hooks; avoid scanning every carriage block each tick.
        for (CouplingEndpoint endpoint : endpoints) {
            Cell position = endpointCell(endpoint.blockCenter(), forward);
            BlockStateData info = carriageSpace.getBlock(position);
            if (info == null || info.isAir()) continue;

            UUID id = endpoint.id();
            boolean coupled = runtime.couplingPartner(id) != null;
            BlockStateData next = info;

            boolean integrated = SS7D_HEAD_ID.equals(info.blockId());
            boolean janney = GENERAL_JANNEY_COUPLER_ID.equals(info.blockId());
            if (janney || integrated) {
                boolean open = !coupled && endpoint.adapter() == null;
                boolean currentOpen = info.booleanProperty(PROPERTY_OPEN, true);
                if (currentOpen != open) {
                    next = next.withProperty(PROPERTY_OPEN, Boolean.toString(open));
                    CouplingEndpoint.Visual visual = endpoint.visual();
                    CouplingEndpoint.Visual nextVisual = visual == null
                            ? captureVisual(endpoint, next, integrated, definition.floorOffset())
                            : new CouplingEndpoint.Visual(
                                    visual.facing(),
                                    withOpen(visual.fixed(), open),
                                    withOpen(visual.shiftedFixed(), open),
                                    visual.moving(),
                                    visual.origin(),
                                    visual.movingOffset());
                    runtime.updateCouplerVisual(id, nextVisual);
                }
            }

            next = syncRescueKnuckle(next, endpoint.adapter(), endpoint.model(), coupled, gameTime);
            if (!next.equals(info)) {
                carriageSpace.setBlock(position, next);
                changed = true;
            }
        }
        return changed;
    }

    /** Maps a north-forward endpoint {@code blockCenter} into carriage-space cell coordinates for {@code forward}. */
    public static Cell endpointCell(Point3 blockCenter, Face forward) {
        Objects.requireNonNull(blockCenter, "blockCenter");
        requireHorizontal(forward);
        double x = blockCenter.x();
        double y = blockCenter.y();
        double z = blockCenter.z();
        double rx;
        double rz;
        switch (forward) {
            case NORTH -> {
                rx = x;
                rz = z;
            }
            case EAST -> {
                rx = -z;
                rz = x;
            }
            case SOUTH -> {
                rx = -x;
                rz = -z;
            }
            case WEST -> {
                rx = z;
                rz = -x;
            }
            default -> throw new IllegalArgumentException("Carriage forward must be horizontal");
        }
        return new Cell((int) Math.floor(rx), (int) Math.floor(y), (int) Math.floor(rz));
    }

    /** Returns {@code true} if {@code layer} is the rescue coupler adapter item. */
    public static boolean isRescueLayer(CouplerAdapter layer) {
        if (layer == null) return false;
        String id = layer.itemId();
        return RESCUE_COUPLER_ID.equals(id) || CouplerCellData.RESCUE_COUPLER_ITEM_ID.equals(id);
    }

    /** Verbatim {@code RescueCouplerState.installed}: true when any layer in {@code adapter} is a rescue coupler. */
    public static boolean isRescueInstalled(CouplerAdapter adapter) {
        return adapter != null && adapter.items().stream().anyMatch(JanneyCouplingState::isRescueLayer);
    }

    /**
     * Verbatim {@code RescueCouplerState.exposed}: true only when the outermost layer at {@code layerIndex}
     * is a rescue coupler mounted with its knuckle side facing outward.
     */
    public static boolean isRescueExposed(CouplerAdapter adapter, String baseModel, int layerIndex) {
        if (adapter == null) return false;
        List<CouplerAdapter> items = adapter.items();
        if (layerIndex != items.size() - 1) return false;
        String model = CouplerAdapter.canonicalizeModel(baseModel);
        if (model == null) return false;
        for (int i = 0; i < items.size(); i++) {
            CouplerAdapter layer = items.get(i);
            if (i == layerIndex) {
                return isRescueLayer(layer)
                        && model.equals(layer.firstModel())
                        && CouplerAdapter.CANONICAL_KNUCKLE_MODEL.equals(layer.secondModel());
            }
            model = layer.otherModel(model);
            if (model == null) return false;
        }
        return false;
    }

    /** Verbatim {@code RescueCouplerState.exposed} for the outermost layer of {@code adapter}. */
    public static boolean isRescueExposed(CouplerAdapter adapter, String baseModel) {
        return adapter != null && isRescueExposed(adapter, baseModel, adapter.items().size() - 1);
    }

    static CouplingEndpoint.RenderState withOpen(CouplingEndpoint.RenderState state, boolean open) {
        Objects.requireNonNull(state, "state");
        if (!GENERAL_JANNEY_COUPLER.equals(state.block()) && !SS7D_HEAD.equals(state.block())) {
            return state;
        }
        var properties = new HashMap<>(state.properties());
        properties.put(PROPERTY_OPEN, Boolean.toString(open));
        return new CouplingEndpoint.RenderState(state.block(), properties);
    }

    private static BlockStateData syncRescueKnuckle(BlockStateData state, CouplerAdapter adapter,
                                                    String baseModel, boolean coupled, long gameTime) {
        Optional<CellPayload> rawPayload = state.payload();
        if (!isRescueInstalled(adapter)) {
            if (rawPayload.isPresent()
                    && rawPayload.get() instanceof CouplerCellData couplerData
                    && couplerData.rescueKnuckle().isPresent()) {
                CouplerCellData cleared = couplerData.withRescueKnuckle(null);
                return cleared.isEmpty() ? state.withoutPayload() : state.withPayload(cleared);
            }
            return state;
        }
        if (rawPayload.isPresent() && !(rawPayload.get() instanceof CouplerCellData)) {
            return state;
        }
        CouplerCellData existing = rawPayload.map(p -> (CouplerCellData) p).orElse(CouplerCellData.EMPTY);
        boolean exposed = isRescueExposed(adapter, baseModel);
        RescueKnuckleState current = existing.rescueKnuckle().orElse(RescueKnuckleState.DEFAULT);
        RescueKnuckleState synced = current.sync(exposed, coupled, gameTime);
        synced = synced.withOpen(exposed && !coupled, gameTime);
        CouplerCellData updated = existing.withRescueKnuckle(synced);
        return rawPayload.isPresent() && updated.equals(existing) ? state : state.withPayload(updated);
    }

    private static CouplingEndpoint.Visual captureVisual(CouplingEndpoint endpoint, BlockStateData state,
                                                         boolean integrated, double floorOffset) {
        CouplingFacing facing = parseCouplingFacing(state.property("facing").orElse(null), endpoint.facing());
        Point3 origin = endpoint.axis().atHeight(endpoint.complete().y() + floorOffset);
        Optional<CouplerCatalog.Definition> catalogDef = CouplerCatalog.instance().find(state);
        if (catalogDef.isPresent()) {
            CouplerCatalog.Definition def = catalogDef.get();
            CouplingFacing resolvedFacing = (def.facing().property() == null
                    || state.properties().containsKey(def.facing().property()))
                    ? toCouplingFacing(def.resolveFacing(state))
                    : facing;
            CouplingEndpoint.RenderState fixed = toRenderState(def.resolveStationary(state));
            CouplingEndpoint.RenderState moving = toRenderState(def.resolveMoving(state));
            return new CouplingEndpoint.Visual(resolvedFacing, fixed, fixed, moving, origin, def.movingOffset());
        }
        if (integrated) {
            CouplingEndpoint.RenderState render = toRenderState(state);
            return new CouplingEndpoint.Visual(facing, render, render, null, origin, ZERO_OFFSET);
        }
        CouplingEndpoint.RenderState fixed = toRenderState(state.withProperty("assembled", "true"));
        CouplingEndpoint.RenderState shiftedFixed = new CouplingEndpoint.RenderState(BlockId.AIR.toString(), Map.of());
        return new CouplingEndpoint.Visual(facing, fixed, shiftedFixed, null, origin, ZERO_OFFSET);
    }

    private static CouplingEndpoint.RenderState toRenderState(BlockStateData state) {
        return new CouplingEndpoint.RenderState(state.blockId().toString(), state.properties());
    }

    private static void requireHorizontal(Face forward) {
        Objects.requireNonNull(forward, "forward");
        if (forward != Face.NORTH && forward != Face.EAST && forward != Face.SOUTH && forward != Face.WEST) {
            throw new IllegalArgumentException("Carriage forward must be horizontal");
        }
    }

    private static Face toFace(CouplingFacing facing) {
        Objects.requireNonNull(facing, "forward");
        return switch (facing) {
            case NORTH -> Face.NORTH;
            case EAST -> Face.EAST;
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
        };
    }

    private static CouplingFacing toCouplingFacing(Face face) {
        return switch (face) {
            case NORTH -> CouplingFacing.NORTH;
            case EAST -> CouplingFacing.EAST;
            case SOUTH -> CouplingFacing.SOUTH;
            case WEST -> CouplingFacing.WEST;
            default -> throw new IllegalArgumentException("Carriage forward must be horizontal");
        };
    }

    private static CouplingFacing parseCouplingFacing(String raw, CouplingFacing fallback) {
        if (raw == null) return fallback;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "north" -> CouplingFacing.NORTH;
            case "east" -> CouplingFacing.EAST;
            case "south" -> CouplingFacing.SOUTH;
            case "west" -> CouplingFacing.WEST;
            default -> fallback;
        };
    }
}
