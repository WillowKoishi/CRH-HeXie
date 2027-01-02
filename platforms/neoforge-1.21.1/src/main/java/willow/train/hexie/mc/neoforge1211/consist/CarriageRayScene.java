package willow.train.hexie.mc.neoforge1211.consist;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.level.EmptyBlockGetter;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.animation.emitter.MovingPartRay;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.RayIndex;
import willow.train.hexie.base.spatial.SpatialPicker;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.consist.CarriagePickVolumes;
import willow.train.hexie.consist.ConsistPickTarget.HitPayload;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.signage.PanelAttachmentSurface;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.signage.PanelConversionCatalog;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.traincontrol.cab.CabCaptureController.ConsoleDescriptor;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig;

/** Index the swept carriage poses and their local owners separately. Moving the train never rebuilds local geometry. */
public final class CarriageRayScene {
    public record Hit(HitPayload payload, double distance, ClientRayPicker.ConsoleHit console) {
        public Hit(HitPayload payload, double distance) {
            this(payload, distance, null);
        }
    }

    private final RayIndex<UUID> cars = new RayIndex<>();
    private final Map<UUID, RayIndex<UUID>.Entry> entries = new HashMap<>();
    private final Map<UUID, Owners> owners = new HashMap<>();

    // Only a carriage within reach can receive an interaction. Keep its exact
    // sweep for the world index and build the local tree on the first query.
    static final class Owners {
        final double radius;
        final List<Cell> racks, tables;
        private RayIndex<Cell> tree;
        private List<Cell> animated;
        private CarriageAttachmentsMsg attachmentSnapshot;
        private List<CarriageAttachmentsMsg.AttachmentEntry> bogeys = List.of();

        private Owners(double radius, List<Cell> racks, List<Cell> tables) {
            this.tables = tables;
            this.radius = radius;
            this.racks = racks;
        }

        Owners(Map<Cell, BlockStateData> cells) {
            var mealTables = new java.util.ArrayList<Cell>();
            double x = 0, y = 0, z = 0;
            var found = new java.util.ArrayList<Cell>();
            for (var e : cells.entrySet()) {
                Cell c = e.getKey();
                if (e.getValue().blockId().isHexie() && "free_place_luggage_rack".equals(e.getValue().blockId().path())) found.add(c);
                if (e.getValue().blockId().isHexie() && "yz_table".equals(e.getValue().blockId().path())) mealTables.add(c);
                double p = padding(e.getValue());
                x = Math.max(x, Math.max(p - c.x(), c.x() + 1.0 + p));
                y = Math.max(y, Math.max(p - c.y(), c.y() + 1.0 + p));
                z = Math.max(z, Math.max(p - c.z(), c.z() + 1.0 + p));
            }
            tables = List.copyOf(mealTables);
            racks = List.copyOf(found);
            radius = Math.sqrt(x*x + y*y + z*z) + MovingPartRay.BOGEY_PICK_MARGIN;
        }

        RayIndex<Cell> index(Map<Cell, BlockStateData> cells) {
            if (tree != null) return tree;
            var index = new RayIndex<Cell>();
            for (var e : cells.entrySet()) {
                Cell c = e.getKey();
                double p = padding(e.getValue());
                index.add(new AABB(c.x()-p, c.y()-p, c.z()-p,
                        c.x()+1.0+p, c.y()+1.0+p, c.z()+1.0+p), c);
            }
            tree = index;
            return index;
        }

        // A hand pick needs bogeys too. Only scan the entire decal list on attachment changes.
        List<CarriageAttachmentsMsg.AttachmentEntry> bogeys(UUID carriageId) {
            var current = NeoForgeConsistClientBridge.attachmentsFor(carriageId).orElse(null);
            if (current != attachmentSnapshot) {
                attachmentSnapshot = current;
                bogeys = current == null ? List.of() : current.attachments().stream()
                        .filter(entry -> entry.data().payload() instanceof BogeyAttachmentPayload).toList();
            }
            return bogeys;
        }

        private static double padding(BlockStateData state) {
            String path = state.blockId().path();
            // Include offset controls and seats in both the carriage sweep and the local index.
            if (OmniConsoleCabHost.isOmniConsole(state.blockId())) return OmniConsoleConfig.PICK_PADDING;
            // Broad-phase envelopes only. Exact surfaces are evaluated at render time.
            return path.equals("model_workbench") ? 24 : path.endsWith("_head") ? 9
                    : CarriageDynamicVisualEmitter.isStandaloneBogeyBlock(state)
                    || BogeySupportResolver.isCrh2aHeadBogeyFloor(state) ? MovingPartRay.BOGEY_PICK_MARGIN
                    : path.contains("coupler") || path.contains("endface") || path.startsWith("end_face_")
                    || externalCoupler(state) ? 4
                    : path.contains("panel") || PanelDisplayLayout.mountName(state.properties()) != null ? 3
                    : path.contains("door") || path.contains("console") || path.startsWith("free_") ? 2 : 1;
        }
    }

    void prepare(UUID id, Owners scan) {
        owners.putIfAbsent(id, scan);
    }

    // Never keep the interaction tree or a world-space entry for an absent car.
    Owners boundsOnly(UUID id) {
        var parts = owners.get(id);
        return parts == null ? null : new Owners(parts.radius, parts.racks, parts.tables);
    }

    List<Cell> tableCells(UUID id) {
        var parts = owners.get(id);
        return parts == null ? List.of() : parts.tables;
    }

    List<Cell> rackCells(UUID id) {
        var parts = owners.get(id);
        return parts == null ? List.of() : parts.racks;
    }

    void remove(UUID id) {
        var entry = entries.remove(id);
        if (entry != null) entry.remove();
        owners.remove(id);
    }

    void update(UUID id, Vec previous, Vec current) {
        Owners parts = owners.get(id);
        if (parts == null) {
            var body = NeoForgeConsistClientBridge.clientBody(id).orElse(null);
            if (body == null || body.cells().isEmpty()) return;
            parts = new Owners(body.cells());
            owners.put(id, parts);
        }
        double radius = parts.radius;
        AABB sweep = new AABB(Math.min(previous.x(), current.x())-radius, Math.min(previous.y(), current.y())-radius,
                Math.min(previous.z(), current.z())-radius, Math.max(previous.x(), current.x())+radius,
                Math.max(previous.y(), current.y())+radius, Math.max(previous.z(), current.z())+radius);
        var entry = entries.get(id);
        if (entry == null) entries.put(id, cars.add(sweep, id));
        else entry.move(sweep, 1);
    }

    private static boolean externalCoupler(BlockStateData state) {
        return !state.blockId().isHexie() && !CouplerCatalog.instance().definitionsForBlock(state.blockId()).isEmpty();
    }

    /** Only independently posed parts need a cell lookup. The rigid shell comes from the renderer. */
    List<Cell> animatedCells(UUID id) {
        var parts = owners.get(id);
        if (parts != null && parts.animated != null) return parts.animated;
        var body = NeoForgeConsistClientBridge.clientBody(id).orElse(null);
        if (body == null) return List.of();
        var result = new java.util.ArrayList<Cell>();
        body.layout().cells().forEach((cell, state) -> {
            String path = state.blockId().path();
            if (state.blockId().isHexie() ? WorldVisualEmitter.hasAnimatedModelParts(path)
                    || EndFaceDeformEmitter.isSupportedEndFace(path) || "model_workbench".equals(path)
                    || CarriageDynamicVisualEmitter.isBlockStateDoor(path) : externalCoupler(state)) result.add(cell);
        });
        if (parts != null) parts.animated = List.copyOf(result);
        return result;
    }

    double radius(UUID id) {
        var parts = owners.get(id);
        return parts == null ? Double.POSITIVE_INFINITY : parts.radius;
    }

    public Hit pick(SurfaceRay worldRay, double reach, float partial, long tick, ConsistVisualOrchestrator orch) {
        return pick(worldRay, reach, partial, tick, orch, null);
    }

    Hit pick(SurfaceRay worldRay, double reach, float partial, long tick, ConsistVisualOrchestrator orch,
             UUID wrenchCarriage) {
        boolean wrench = orch != null && ClientRayPicker.targetsBogey(true);
        return cars.nearest(worldRay, reach, (id, limit) -> {
            var car = NeoForgeConsistClientBridge.latestCarriagePose(id).orElse(null);
            var body = NeoForgeConsistClientBridge.clientBody(id).orElse(null);
            if (car == null || body == null) return null;
            var pose = NeoForgeConsistClientBridge.interpolatedSpatialPose(id, partial)
                    .orElseGet(() -> NeoForgeConsistClientBridge.toSpatialPose(car.bodyPose()));
            var pick = new LocalPick(car, body.cells(), worldRay.local(pose), partial, tick, orch,
                    wrench, id.equals(wrenchCarriage));
            return pick.nearest(owners.get(id), limit);
        }, Hit::distance);
    }

    /** The inverse pose and live coupler lookup are shared by every candidate cell in this carriage. */
    private record LocalPick(ClientCarriagePose car, Map<Cell, BlockStateData> cells, SurfaceRay ray,
                             float partial, long tick, ConsistVisualOrchestrator orch,
                             boolean wrench, boolean skipDecorations)
            implements RayIndex.Intersection<Cell, Hit>, ConsistPickTarget.CouplerPoseLookup {
        Hit nearest(Owners owners, double limit) {
            Hit best = owners.index(cells).nearest(ray, limit, this, Hit::distance);
            for (var entry : owners.bogeys(car.carriageId())) {
                var bp = (BogeyAttachmentPayload) entry.data().payload();
                // Plates can be selected by hand. Other bogeys still require a wrench.
                boolean plate = BuiltinBogeyModel.isArticulatedPlate(bp.bogey().bogeyTypeId());
                if (!wrench && !plate) continue;
                var top = BogeySupportResolver.effectiveAttachedBogeyState(bp.bogey(), bp.xAxis(), null);
                double max = best == null ? limit : best.distance();
                Hit gear = bogey(entry.anchorCell(), bp.bogey(), bp.xAxis(), top, max,
                        plate ? PickSubPart.COUPLER_HEAD : PickSubPart.DEFAULT);
                if (plate && gear == null) gear = plateCap(entry.anchorCell(), bp, max);
                if (gear != null) best = gear;
            }
            return best;
        }

        @Override
        public Hit hit(Cell at, double max) {
            BlockStateData state = cells.get(at);
            if (state == null || state.isAir()) return null;
            if (skipDecorations && NeoForgeConsistClientBridge.isWrenchDecoration(car.carriageId(), at, state)) {
                return null;
            }
            String path = state.blockId().path();
            if (state.blockId().isHexie() && DrivingConsoleVisualEmitter.isConsoleBlockPath(path)) {
                ConsoleKind kind = ConsoleKind.fromBlockPath(path);
                if (kind != ConsoleKind.CRH2A_STANDARD) {
                    Face facing = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
                    var desc = new ConsoleDescriptor(true, car.trainId(), car.carriageId(), at, facing, kind, false);
                    var hit = ClientRayPicker.pickConsole(desc, state, ray, partial, max);
                    // A miss must leave the ray clear for other cells behind gaps in the desk.
                    if (hit == null) return null;
                    return new Hit(new HitPayload(car.trainId(), car.carriageId(), at,
                            hit.face(), hit.point(), hit.subPart()), hit.distance(), hit);
                }
            }
            Hit best = wrench ? mountedBogey(at, state, max) : null;
            if (best != null) max = best.distance();

            boolean head = state.blockId().isHexie() && (path.equals("ss7d_head") || path.equals("crh1a_head"));
            boolean endFace25 = state.blockId().isHexie() && path.equals("carriage25g_endface_dc600");
            MovingPartRay moving = orch != null && animated(state, head)
                    ? orch.pickMovingParts(car.carriageId(), at, state, ray, max, partial) : null;
            boolean liveCoupler = moving != null && moving.hasCouplerSurface();
            boolean liveDoor = moving != null && moving.hasDoorSurface();
            if (moving != null && moving.nearest() != null) {
                best = movingHit(at, state, moving.nearest());
                max = best.distance();
            }

            // Exact head controls own the click. Only fall back to the solid body on a complete miss.
            if (head || (endFace25 && !liveDoor && !liveCoupler)) {
                Hit exact = head(car, at, state, ray, max, tick + partial, liveCoupler);
                if (exact != null) return exact;
                if (best != null) return best;
            }
            if (PanelConversionCatalog.hasMountedPassengerDisplay(state)) {
                Hit display = display(at, state, max);
                if (display != null) {
                    best = display;
                    max = best.distance();
                }
            }

            Float progress = orch != null && "model_workbench".equals(path)
                    ? orch.workbenchDoorProgress(car.carriageId(), at, state, partial) : null;
            var volumes = CarriagePickVolumes.forOwner(cells, at, state, progress, liveCoupler);
            if (head) volumes.removeIf(volume -> volume.subPart() != PickSubPart.DEFAULT);
            if (endFace25 && liveDoor) volumes.removeIf(v -> v.subPart() == PickSubPart.ENDFACE_DOOR);
            var body = ConsistPickTarget.raycastVolumes(car.trainId(), car.carriageId(), SpatialPicker.IDENTITY,
                    volumes, cells, orch == null ? null : this, ray.origin(), ray.direction(), max).orElse(null);
            return body == null ? best : new Hit(body, body.localPoint().subtract(ray.origin()).length());
        }

        @Override
        public ConsistPickTarget.LiveCouplerPose resolve(Cell cell, BlockStateData state) {
            var live = orch.liveCouplerPose(car.carriageId(), cell, state, partial, tick);
            return new ConsistPickTarget.LiveCouplerPose(live.floorOffset(), live.coverProgress(),
                    live.armYawRadians(), live.rescueKnuckleProgress());
        }

        private static boolean animated(BlockStateData state, boolean head) {
            if (!state.blockId().isHexie()) return externalCoupler(state);
            String path = state.blockId().path();
            return head || EndFaceDeformEmitter.isSupportedEndFace(path)
                    || CarriageDynamicVisualEmitter.isCustomRenderedDoorPath(path)
                    || CarriageDynamicVisualEmitter.isBlockStateDoor(path)
                    || CarriageDynamicVisualEmitter.isObjEndFacePath(path) || path.equals("model_workbench");
        }

        private Hit mountedBogey(Cell at, BlockStateData state, double max) {
            if (BogeySupportResolver.isCrh2aHeadBogeyFloor(state)) {
                Face facing = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
                if (facing == null) return null;
                var root = cells.get(BogeySupportResolver.crh2aHeadRootFromMount(at, facing));
                if (root == null || !(root.payload().orElse(null) instanceof HeadCellData.Crh2Head h)
                        || !h.bogeyEnabled()) return null;
                return bogey(at, h.bogey(), facing.dx() != 0, null, max, PickSubPart.DEFAULT);
            }
            if (!CarriageDynamicVisualEmitter.isStandaloneBogeyBlock(state)) return null;
            var data = state.payloadAs(BogeyCellData.class)
                    .orElseGet(() -> BogeySupportResolver.defaultStandaloneBogeyData(state, null));
            return bogey(at, data, "x".equals(state.propertyOrDefault("axis", "z")), state, max, PickSubPart.DEFAULT);
        }

        private Hit bogey(Cell at, BogeyCellData data, boolean xAxis, BlockStateData top, double max, PickSubPart part) {
            if (data == null || orch == null) return null;
            var gear = orch.pickBogey(car.carriageId(), at, data, xAxis, top, ray, max, partial);
            return gear == null ? null : new Hit(new HitPayload(car.trainId(), car.carriageId(), at,
                    gear.face(), gear.point(), part), gear.distance());
        }

        private Hit plateCap(Cell at, BogeyAttachmentPayload bp, double max) {
            // A bogey attachment has no block cell of its own. Keep the cap selectable even
            // while the mesh or its first interpolated support pose is still loading.
            var cap = ConsistPickTarget.raycastVolumes(car.trainId(), car.carriageId(), SpatialPicker.IDENTITY,
                    CarriagePickVolumes.articulatedPlate(at, bp),
                    ray.origin(), ray.direction(), max).orElse(null);
            return cap == null ? null : new Hit(cap, cap.localPoint().subtract(ray.origin()).length());
        }

        private Hit movingHit(Cell at, BlockStateData state, MovingPartRay.Hit part) {
            Cell target = at;
            if (part.part() == PickSubPart.DOOR_LEAF && "lower".equals(state.properties().get("half"))
                    && part.point().y() >= at.y() + 1) {
                Cell upper = new Cell(at.x(), at.y() + 1, at.z());
                var upperState = cells.get(upper);
                if (upperState != null && state.blockId().equals(upperState.blockId())) target = upper;
            }
            return new Hit(new HitPayload(car.trainId(), car.carriageId(), target,
                    part.face(), part.point(), part.part()), part.distance());
        }

        private Hit display(Cell at, BlockStateData state, double max) {
            var surface = PanelAttachmentSurface.pick(EmptyBlockGetter.INSTANCE, NeoForgeLevelBlockSpace.toBlockPos(at),
                    BlockStateCodec.resolveOrAir(state), NeoForgeRayPickBridge.toVec3(ray.origin()),
                    NeoForgeRayPickBridge.toVec3(ray.origin().add(ray.direction().scale(max))));
            if (surface == null || surface.control() == PanelAttachmentSurface.Control.PANEL) return null;
            var point = NeoForgeRayPickBridge.toVec(surface.hit().getLocation());
            var face = NeoForgeLevelBlockSpace.toFace(surface.hit().getDirection());
            return new Hit(new HitPayload(car.trainId(), car.carriageId(), at, face, point,
                    PickSubPart.SIGNAGE_SURFACE), point.subtract(ray.origin()).length());
        }
    }

    private static Hit head(ClientCarriagePose car, Cell at, BlockStateData state, SurfaceRay ray, double max, double time,
                            boolean liveCoupler) {
        if (liveCoupler && state.blockId().path().equals("crh1a_head")) return null;
        Vec base = new Vec(at.x(), at.y(), at.z());
        Vec from = ray.origin().subtract(base), to = from.add(ray.direction().scale(max));
        Face facing = BlockStateData.parseHorizontalFace(state.propertyOrDefault("facing", "north"));
        boolean open = state.booleanProperty("open", false);
        var exact = switch (state.blockId().path()) {
            case "ss7d_head" -> PackHeadGeometryCatalog.pickSs7dHead(
                    PackHeadGeometryCatalog.ss7dAuthored().orElse(null),
                    liveCoupler ? null : PackHeadGeometryCatalog.ss7dCouplerAuthored().orElse(null), facing,
                    state.payloadAs(HeadCellData.Ss7dHead.class).orElse(HeadCellData.Ss7dHead.DEFAULT).hasSidePlates(),
                    state.booleanProperty("open", true) ? 1f : 0f, from, to);
            case "crh1a_head" -> PackHeadGeometryCatalog.pickCrh1aHead(facing,
                    state.payloadAs(HeadCellData.Crh1Head.class).orElse(HeadCellData.Crh1Head.DEFAULT).progress(open, time), from, to);
            default -> PackHeadGeometryCatalog.pickCarriage25gEndFace(facing, open,
                    state.payloadAs(CouplerCellData.class).flatMap(CouplerCellData::adapter).isPresent(), from, to);
        };
        if (exact.isEmpty()) return null;
        var h = exact.get();
        PickSubPart part = switch (h.partTag()) {
            case PackHeadGeometryCatalog.TAG_COUPLER_FLOOR -> PickSubPart.COUPLER_FLOOR;
            case PackHeadGeometryCatalog.TAG_COUPLER_ADAPTER -> PickSubPart.COUPLER_ADAPTER;
            case PackHeadGeometryCatalog.TAG_COUPLER_HEAD -> PickSubPart.COUPLER_HEAD;
            case PackHeadGeometryCatalog.TAG_COVER -> PickSubPart.COUPLER_COVER;
            case PackHeadGeometryCatalog.TAG_NUMBER_PLATE -> PickSubPart.SIGNAGE_SURFACE;
            case PackHeadGeometryCatalog.TAG_DOOR -> PickSubPart.ENDFACE_DOOR;
            default -> PickSubPart.DEFAULT;
        };
        var normal = h.normal();
        var face = net.minecraft.core.Direction.getNearest(normal.x(), normal.y(), normal.z());
        return new Hit(new HitPayload(car.trainId(), car.carriageId(), at, Face.valueOf(face.name()),
                base.add(h.point()), part), Math.sqrt(h.distanceSq()));
    }
}
