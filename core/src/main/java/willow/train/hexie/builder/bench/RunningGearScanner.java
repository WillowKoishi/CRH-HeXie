package willow.train.hexie.builder.bench;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.running.bogey.BogeyModel;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.coupler.ArticulatedCouplers;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;

/**
 * Builds the running gear of a canonical, north-facing archive. Attachments take priority over
 * standalone bogeys, then integrated heads. Only the winning mount contributes a floor height.
 */
public final class RunningGearScanner {
    private static final Map<String, String> COUPLER_BLOCK_DEFAULTS = Map.of(
            "general_janney_coupler", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "scharfenberg_coupler", CouplerAdapterRules.SCHARFENBERG_MODEL,
            "crh1a_head", CouplerAdapterRules.SCHARFENBERG_MODEL,
            "crh2a_auto_coupler", CouplerAdapterRules.AUTO_MODEL,
            "crh2a_endface", CouplerAdapterRules.CRH2_SEMIAUTO_MODEL,
            "crh1a_endface", CouplerAdapterRules.CRH1A_SEMIPERMANENT_MODEL,
            "carriage25g_endface_dc600", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "ss7d_head", CouplerCellData.CANONICAL_KNUCKLE_MODEL
    );

    public record Result(List<CrhArchive.BogeySnapshot> bogeys, List<CrhArchive.CouplerSnapshot> couplers,
                         Integer tunedHeight, boolean tunedHeightsConsistent) {
        public Result {
            bogeys = List.copyOf(bogeys);
            couplers = List.copyOf(couplers);
        }

        public int floorHeightOr(int fallback) {
            return tunedHeightsConsistent && tunedHeight != null ? tunedHeight : fallback;
        }
    }

    private final BogeyRegistry bogeyRegistry;
    private final CouplerRegistry couplerRegistry;
    private final Set<Cell> occupied = new HashSet<>();
    private final List<CrhArchive.BogeySnapshot> bogeys = new ArrayList<>();
    private final List<CrhArchive.CouplerSnapshot> couplers = new ArrayList<>();
    private Integer tunedHeight;
    private boolean consistent = true;

    private RunningGearScanner(BogeyRegistry bogeys, CouplerRegistry couplers) {
        this.bogeyRegistry = bogeys;
        this.couplerRegistry = couplers;
    }

    /** Prefabs and schematics may contain the head root without its generated floor blocks. */
    public static Result fromTemplate(Map<Cell, BlockStateData> blocks, Map<Cell, List<AttachmentData>> attachments,
                                      BogeyRegistry bogeys, CouplerRegistry couplers) {
        return new RunningGearScanner(bogeys, couplers).scan(blocks, attachments, 0, false);
    }

    /** Bench captures require the matching floor. Raw world attachments still need rotation to north. */
    static Result fromBench(Map<Cell, BlockStateData> blocks, Map<Cell, List<AttachmentData>> attachments,
                            int attachmentRotation, CouplerRegistry couplers) {
        return new RunningGearScanner(null, couplers).scan(blocks, attachments, attachmentRotation, true);
    }

    private Result scan(Map<Cell, BlockStateData> blocks, Map<Cell, List<AttachmentData>> attachments,
                        int attachmentRotation, boolean requireHeadFloor) {
        attachments.forEach((cell, values) -> {
            BogeyAttachmentPayload attached = BogeySupportResolver.findBogeyAttachment(values);
            if (attached != null) {
                BogeyAttachmentPayload local = attached.rotateCW(attachmentRotation, cell);
                addBogey(cell, local.bogey(), local.xAxis(), null, null);
                if (BuiltinBogeyModel.byId(local.bogey().bogeyTypeId()) == BuiltinBogeyModel.ARTICULATED_PLATE) {
                    addArticulation(cell, ArticulatedCouplers.PLATE,
                            BogeyTuning.longitudinalDisplacement(local.xAxis(), local.bogey().longitudinal()));
                }
            }
        });

        List<Cell> heads = new ArrayList<>();
        blocks.forEach((cell, state) -> {
            if (state == null || state.isAir()) return;
            BlockId id = state.blockId();
            BuiltinBogeyModel builtin = BuiltinBogeyModel.forBlock(id);
            BogeyType type = bogeyRegistry == null ? null : bogeyRegistry.findByBlockId(id).orElse(null);
            BogeyCellData data = state.payloadAs(BogeyCellData.class).orElse(null);
            if (builtin != null || type != null || data != null) {
                addBogey(cell, data, "x".equalsIgnoreCase(state.properties().get("axis")), type, builtin);
                return;
            }
            if (BogeySupportResolver.CRH2A_HEAD_BLOCK.equals(id)) heads.add(cell);
            addCouplers(cell, state);
        });

        for (Cell cell : heads) {
            BlockStateData state = blocks.get(cell);
            HeadCellData.Crh2Head head = state.payloadAs(HeadCellData.Crh2Head.class).orElse(null);
            if (head == null || !head.bogeyEnabled()) continue;
            Face facing = BlockStateRotator.normalizeHorizontal(BlockStateData.parseHorizontalFace(
                    state.properties().get("facing")));
            Cell mount = BogeySupportResolver.crh2aHeadMountCell(cell, facing);
            if (requireHeadFloor && !matchesFloor(blocks.get(mount), facing)) continue;
            addBogey(mount, head.bogey(), BogeyTuning.isXAxis(facing), null, BuiltinBogeyModel.DT206);
        }
        return new Result(bogeys, couplers, tunedHeight, consistent);
    }

    private static boolean matchesFloor(BlockStateData floor, Face facing) {
        return BogeySupportResolver.isCrh2aHeadBogeyFloor(floor)
                && BlockStateData.parseHorizontalFace(floor.properties().get("facing")) == facing;
    }

    private void addBogey(Cell mount, BogeyCellData data, boolean xAxis,
                          BogeyType registered, BuiltinBogeyModel builtin) {
        if (!occupied.add(mount)) return;
        String modelId = BuiltinBogeyModel.resolveModelId(
                data == null ? null : data.bogeyTypeId(), registered, builtin, BuiltinBogeyModel.CW2.id());
        int height = data == null ? BogeyTuning.defaultFloorHeightFor(modelId) : data.floorHeight();
        if (tunedHeight == null) tunedHeight = height;
        else if (tunedHeight != height) consistent = false;

        // Archive positions are unshifted block centers. Floor height is applied at deployment.
        Point3 offset = BogeyTuning.longitudinalDisplacement(xAxis, data == null ? 0 : data.longitudinal());
        Point3 point = center(mount).plus(offset);
        BogeyType selected = registered;
        if (bogeyRegistry != null && modelId.indexOf(':') > 0) {
            try {
                selected = bogeyRegistry.find(BlockId.parse(modelId)).orElse(registered);
            } catch (IllegalArgumentException ignored) {
                // Legacy free-form IDs use the host block's profile.
            }
        }
        BogeyModel model = selected == null ? null : selected.model();
        BuiltinBogeyModel named = BuiltinBogeyModel.byId(modelId);
        BuiltinBogeyProfile profile = named != null ? named.profile()
                : builtin == null ? BuiltinBogeyProfile.CW2 : builtin.profile();
        bogeys.add(new CrhArchive.BogeySnapshot(modelId, -point.z(),
                model == null ? profile.mountType() : model.type(), point,
                model == null ? profile.lateralLimit() : model.lateralLimit(), data != null && data.reversed()));
    }

    // Facing identifies the consist end only. The pin sits on the actual bogey axis,
    // while the owning cell stays fixed for clicks, including +/- half-block tuning.
    private void addArticulation(Cell cell, CouplerType half, Point3 offset) {
        boolean front = cell.z() < 0;
        Point3 contact = half.complete().plus(front ? offset : offset.scale(-1));
        couplers.add(new CrhArchive.CouplerSnapshot(front ? CouplingFacing.NORTH : CouplingFacing.SOUTH,
                center(cell), contact.x(), contact.z(), half.kind(), 0, half.model(),
                contact, contact, null, null));
    }

    private void addCouplers(Cell cell, BlockStateData state) {
        BlockId id = state.blockId();
        if (id.equals(ArticulatedCouplers.SEAT.id())) {
            addArticulation(cell, ArticulatedCouplers.SEAT, new Point3(0, 0, 0));
            return;
        }
        if (id.isHexie() && "model_workbench".equals(id.path())) {
            ModelWorkbenchCellData scene = state.payloadAs(ModelWorkbenchCellData.class).orElse(null);
            if (scene != null && scene.hasCouplerRoots()) {
                for (var root : scene.roots()) {
                    if (!root.visible() || root.couplerSpec() == null) continue;
                    var spec = root.couplerSpec();
                    Face face = spec.effectiveFacing();
                    Point3 pivot = BlockStateRotator.rotatePoint(
                            new Point3(spec.pivotX(), spec.pivotY() - 0.5, spec.pivotZ()),
                            BlockStateRotator.cwStepsToNorth(face));
                    couplers.add(new CrhArchive.CouplerSnapshot(BlockStateRotator.toCouplingFacing(face),
                            center(cell), pivot.x(), pivot.z(), CouplingKind.RIGID, spec.maxExtension(),
                            CouplerCellData.canonicalizeCouplerModel(spec.couplerModelId())));
                }
                return;
            }
        }
        CouplerType type = couplerRegistry == null ? null : couplerRegistry.findType(id).orElse(null);
        if (type != null) {
            couplers.add(new CrhArchive.CouplerSnapshot(facing(cell, state), center(cell),
                    type.axis().x(), type.axis().z(), type.kind(), type.maxExtension(),
                    CouplerCellData.canonicalizeCouplerModel(type.model())));
            return;
        }
        CouplerCatalog.ResolvedDefinition definition = null;
        try {
            definition = CouplerCatalog.instance().resolve(state).orElse(null);
        } catch (IllegalArgumentException ignored) {
            // Unknown property combinations can still have a built-in fallback.
        }
        if (definition != null) {
            couplers.add(new CrhArchive.CouplerSnapshot(BlockStateRotator.toCouplingFacing(definition.direction()),
                    center(cell), definition.axis().x(), definition.axis().z(), CouplingKind.RIGID,
                    definition.maxExtension(), CouplerCellData.canonicalizeCouplerModel(definition.model())));
            return;
        }
        String model = id.isHexie() ? COUPLER_BLOCK_DEFAULTS.get(id.path()) : null;
        if (model == null) {
            if (!id.path().contains("coupler") && state.payloadAs(CouplerCellData.class).isEmpty()) return;
            model = CouplerCellData.CANONICAL_KNUCKLE_MODEL;
        }
        couplers.add(new CrhArchive.CouplerSnapshot(facing(cell, state), center(cell), 0, 0,
                CouplingKind.RIGID, 0, CouplerCellData.canonicalizeCouplerModel(model)));
    }

    private static Point3 center(Cell cell) {
        return new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }

    private static CouplingFacing facing(Cell cell, BlockStateData state) {
        Face facing = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
        if (facing != null) return BlockStateRotator.toCouplingFacing(facing);
        return cell.z() <= 0 ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
    }

    public static BlockStateData withAssembled(BlockStateData state, boolean assembled) {
        if (state == null || state.isAir() || !hasAssembledProperty(state)) {
            return state;
        }
        String value = Boolean.toString(assembled);
        return value.equals(state.properties().get("assembled")) ? state : state.withProperty("assembled", value);
    }

    private static boolean hasAssembledProperty(BlockStateData state) {
        if (state.properties().containsKey("assembled")) {
            return true;
        }
        if (!state.blockId().isHexie()) {
            return false;
        }
        return switch (state.blockId().path()) {
            case "crh2a_endface", "crh1a_endface", "carriage25g_endface_dc600",
                    "general_janney_coupler", "scharfenberg_coupler", "crh2a_auto_coupler" -> true;
            default -> false;
        };
    }
}
