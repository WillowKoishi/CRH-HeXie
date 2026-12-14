package willow.train.hexie.builder.carrier;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.model.VehicleKind;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.running.bogey.BogeyModel;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.builder.bench.BlockStateRotator;
import willow.train.hexie.running.coupler.CouplerType;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Z6 unified deployment and pickup service for Harmony Floppy (single carriage) and Harmony Magneto-Optical Disc (whole consist).
 *
 * <h3>Locked V3 Rules</h3>
 * <ul>
 *   <li>Manual relocation and derailment recovery happen EXCLUSIVELY through Empty Floppy (single carriage)
 *       or Empty Magneto-Optical Disc (whole consist) right-click pickup and subsequent rail deployment.</li>
 *   <li>Rail targeting supports {@link #MAX_FLOATING_RAIL_RAYCAST_METERS} = 4.5m floating-rail raycast
 *       directly against Z1 {@link TrackNetwork} edges without requiring a solid block underneath.</li>
 *   <li>Deployment mints brand-new train/carriage/bogey/endpoint/attachment UUIDs and NEVER performs
 *       36m auto-coupling.</li>
 *   <li><strong>Zero double-shift floor height invariant:</strong> {@link CrhArchive.CarriageEntry} stores
 *       per-carriage canonical integer {@code floorHeight} ({@code 10..30}) and canonical <em>unshifted</em>
 *       {@link CarriageDefinition#baseBogeys()} coordinates; {@link BogeyTuning#floorOffset(int)} is applied
 *       once per carriage via {@link CarriageDefinition} so repeated pickup/deploy cycles incur
 *       {@code deltaY == 0.0}.</li>
 *   <li><strong>Zero SNBT / zero regex:</strong> Coupler adapters and archive participant sections flow
 *       through {@link CouplerCatalog} and API-4
 *       {@link ArchiveParticipant.SectionData}.</li>
 * </ul>
 */
public final class DeployAndPickupService {
    private static final Logger LOG = Logger.getLogger(DeployAndPickupService.class.getName());
    /** Exact 4.5-meter raycast reach allowing deployment onto floating rails with air underneath. */
    public static final double MAX_FLOATING_RAIL_RAYCAST_METERS = 4.5;
    private static final double RAIL_HIT_RADIUS_METERS = 0.75;
    private static final double DEFAULT_BLOCK_CENTER_HEIGHT = 1.5 - BogeyTuning.RAIL_SURFACE_HEIGHT;

    public record RailHit(DirectedEdge edge, double arcOffsetMeters, Point3 hitPoint) {}

    public record DeployResult(boolean success, ConsistTopology spawnedConsist, String message) {}

    public record PickupResult(boolean success, StorageMediaRef populatedMedia, CrhArchive archive, String message) {}

    private DeployAndPickupService() {}

    private static Collection<Long> nearbyCandidates(TrackNetwork network, Collection<Long> known, Vec center,
                                                     double radius) {
        if (known.size() < 64) return known;
        var local = new ArrayList<>(network.edgesNear(new Point3(center.x(), center.y(), center.z()), radius));
        local.retainAll(known);
        return local;
    }

    /**
     * Raycasts up to {@link #MAX_FLOATING_RAIL_RAYCAST_METERS} (4.5m) directly against Z1 track edge polylines,
     * supporting floating rails with no underlying terrain block.
     */
    public static Optional<RailHit> raycastFloatingRail(TrackNetwork network, Vec eyeOrigin, Vec rayDirUnit,
                                                        Collection<Long> candidateEdgeIds) {
        return raycastFloatingRail(network, eyeOrigin, rayDirUnit, candidateEdgeIds, MAX_FLOATING_RAIL_RAYCAST_METERS);
    }

    /**
     * Raycasts up to {@code maxDistanceMeters} directly against Z1 track edge polylines,
     * supporting floating rails with no underlying terrain block as well as full creative block reach.
     */
    public static Optional<RailHit> raycastFloatingRail(TrackNetwork network, Vec eyeOrigin, Vec rayDirUnit,
                                                        Collection<Long> candidateEdgeIds,
                                                        double maxDistanceMeters) {
        Objects.requireNonNull(network, "network");
        Objects.requireNonNull(eyeOrigin, "eyeOrigin");
        Objects.requireNonNull(rayDirUnit, "rayDirUnit");
        if (candidateEdgeIds == null || candidateEdgeIds.isEmpty()) return Optional.empty();
        if (!Double.isFinite(maxDistanceMeters) || maxDistanceMeters <= 0.0) return Optional.empty();
        double dirLen = rayDirUnit.length();
        if (dirLen < 1e-9) return Optional.empty();
        Vec dir = rayDirUnit.scale(1.0 / dirLen);

        double bestDistToRay = RAIL_HIT_RADIUS_METERS;
        double bestRayT = Double.POSITIVE_INFINITY;
        RailHit best = null;

        for (Long edgeId : nearbyCandidates(network, candidateEdgeIds, eyeOrigin, maxDistanceMeters + RAIL_HIT_RADIUS_METERS)) {
            if (edgeId == null || !network.hasEdge(edgeId)) continue;
            EdgeGeometry geom = network.graph().geometry(edgeId);
            List<Point3> pts = geom.samples();
            double edgeArcLen = network.arcLength(edgeId).length();
            double cumArc = 0.0;
            for (int i = 0; i < pts.size() - 1; i++) {
                Point3 a = pts.get(i);
                Point3 b = pts.get(i + 1);
                Vec va = new Vec(a.x(), a.y(), a.z());
                Vec vb = new Vec(b.x(), b.y(), b.z());
                Vec seg = vb.subtract(va);
                double segLen = seg.length();
                if (segLen < 1e-9) continue;

                ClosestRaySeg closest = closestRaySegment(eyeOrigin, dir, maxDistanceMeters, va, seg);
                if (closest.distance <= bestDistToRay
                        && (closest.distance < bestDistToRay - 1e-4 || closest.rayT < bestRayT)) {
                    bestDistToRay = closest.distance;
                    bestRayT = closest.rayT;
                    Vec hitVec = va.add(seg.scale(closest.segU));
                    double align = seg.x() * dir.x() + seg.y() * dir.y() + seg.z() * dir.z();
                    Direction travelDir = align >= 0.0 ? Direction.FORWARD : Direction.BACKWARD;
                    double arcOffset = travelDir == Direction.FORWARD
                            ? cumArc + closest.segU * segLen
                            : Math.max(0.0, edgeArcLen - (cumArc + closest.segU * segLen));
                    best = new RailHit(new DirectedEdge(edgeId, travelDir), arcOffset,
                            new Point3(hitVec.x(), hitVec.y(), hitVec.z()));
                }
                cumArc += segLen;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Finds the nearest point on any Z1 track edge polyline within {@code maxRadiusMeters} of a clicked
     * world position (e.g., when clicking the wide sleeper edge of a Create track block).
     */
    public static Optional<RailHit> findNearestRailPoint(TrackNetwork network, Vec targetPoint, Vec rayDirUnit,
                                                         Collection<Long> candidateEdgeIds,
                                                         double maxRadiusMeters) {
        Objects.requireNonNull(network, "network");
        Objects.requireNonNull(targetPoint, "targetPoint");
        Objects.requireNonNull(rayDirUnit, "rayDirUnit");
        if (candidateEdgeIds == null || candidateEdgeIds.isEmpty()) return Optional.empty();
        if (!Double.isFinite(maxRadiusMeters) || maxRadiusMeters <= 0.0) return Optional.empty();
        double dirLen = rayDirUnit.length();
        Vec dir = dirLen >= 1e-9 ? rayDirUnit.scale(1.0 / dirLen) : new Vec(0.0, 0.0, -1.0);

        double bestDistSq = maxRadiusMeters * maxRadiusMeters;
        RailHit best = null;
        for (Long edgeId : nearbyCandidates(network, candidateEdgeIds, targetPoint, maxRadiusMeters)) {
            if (edgeId == null || !network.hasEdge(edgeId)) continue;
            EdgeGeometry geom = network.graph().geometry(edgeId);
            List<Point3> pts = geom.samples();
            double edgeArcLen = network.arcLength(edgeId).length();
            double cumArc = 0.0;
            for (int i = 0; i < pts.size() - 1; i++) {
                Point3 a = pts.get(i);
                Point3 b = pts.get(i + 1);
                Vec va = new Vec(a.x(), a.y(), a.z());
                Vec vb = new Vec(b.x(), b.y(), b.z());
                Vec seg = vb.subtract(va);
                double segLenSq = seg.lengthSquared();
                if (segLenSq < 1e-18) continue;
                double segLen = Math.sqrt(segLenSq);
                double u = Math.max(0.0, Math.min(1.0, targetPoint.subtract(va).dot(seg) / segLenSq));
                Vec closestPt = va.add(seg.scale(u));
                double distSq = closestPt.subtract(targetPoint).lengthSquared();
                if (distSq <= bestDistSq) {
                    bestDistSq = distSq;
                    double align = seg.x() * dir.x() + seg.y() * dir.y() + seg.z() * dir.z();
                    Direction travelDir = align >= 0.0 ? Direction.FORWARD : Direction.BACKWARD;
                    double arcOffset = travelDir == Direction.FORWARD
                            ? cumArc + u * segLen
                            : Math.max(0.0, edgeArcLen - (cumArc + u * segLen));
                    best = new RailHit(new DirectedEdge(edgeId, travelDir), arcOffset,
                            new Point3(closestPt.x(), closestPt.y(), closestPt.z()));
                }
                cumArc += segLen;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Picks up ONE carriage ({@code ON_TRACK}, {@code AT_TRACK_END}, or {@code DERAILED}) into an empty
     * Harmony Floppy.
     *
     * <p>Packs and encodes the {@code .crh} archive BEFORE mutating {@link ConsistManager} so any I/O
     * failure leaves the live train untouched. Delegates removal to
     * {@link ConsistManager#removeCarriageSplitting(UUID)} so single-carriage consists dissolve cleanly,
     * end pickups shrink in place, and interior pickups split cleanly into two independent consists.
     */
    public static PickupResult pickUpCarriageWithFloppy(
            UUID carriageId,
            ConsistManager consistManager,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            String title, String author, long nowMs, String modVersion) throws IOException {
        Objects.requireNonNull(carriageId, "carriageId");
        Objects.requireNonNull(consistManager, "consistManager");
        Objects.requireNonNull(assetStore, "assetStore");
        Objects.requireNonNull(participants, "participants");

        Optional<ConsistTopology> existing = consistManager.consistOfCarriage(carriageId);
        if (existing.isEmpty()) {
            return new PickupResult(false, null, null, "Carriage not found in ConsistManager: " + carriageId);
        }
        CarriageDefinition def = existing.get().definitions().get(carriageId);
        Optional<CarriageBlockSpace> spaceOpt = consistManager.blockSpace(carriageId);
        if (def == null || spaceOpt.isEmpty()) {
            return new PickupResult(false, null, null, "Missing CarriageDefinition or CarriageBlockSpace");
        }

        Set<AssetHash> refs = new LinkedHashSet<>();
        CrhArchive.CarriageEntry entry = packSingleCarriage(def, spaceOpt.get(), false, participants, refs);
        Map<AssetHash, CrhArchive.EmbeddedAsset> embedded = gatherEmbeddedAssets(refs, assetStore);
        CrhArchive archive = new CrhArchive(
                CrhArchive.Kind.CARRIAGE, title, author, existing.get().trainName(), nowMs, modVersion,
                entry.floorHeight(), List.of(entry), List.of(), embedded);
        byte[] encoded = CrhArchiveCodec.encode(archive);
        AssetHash hash = assetStore.put(AssetKind.CRH_ARCHIVE, encoded);
        assetStore.retain(hash);

        ConsistManager.RemovalOutcome removal;
        try {
            removal = consistManager.removeCarriageSplitting(carriageId);
        } catch (RuntimeException ex) {
            assetStore.release(hash);
            throw ex;
        }

        String msg;
        if (removal instanceof ConsistManager.RemovalOutcome.ConsistSplit split) {
            msg = "Carriage picked up into Harmony Floppy (consist split into "
                    + split.head().carriageCount() + " + " + split.tail().carriageCount() + " carriage(s))";
        } else if (removal instanceof ConsistManager.RemovalOutcome.ConsistShrunk shrunk) {
            msg = "Carriage picked up into Harmony Floppy (consist shrunk to "
                    + shrunk.remaining().carriageCount() + " carriage(s))";
        } else {
            msg = "Carriage picked up into Harmony Floppy";
        }

        StorageMediaRef ref = StorageMediaRef.fromArchive(StorageMediaRef.MediaKind.FLOPPY, hash, archive);
        return new PickupResult(true, ref, archive, msg);
    }

    /**
     * Picks up an ENTIRE consist ({@code ON_TRACK}, {@code AT_TRACK_END}, or {@code DERAILED}) into an empty
     * Harmony Magneto-Optical Disc, preserving carriage ordering, relative reversals, distinct per-carriage floor heights,
     * canonical unshifted bogey mounts, normalized coupling specs, and deduplicated assets across all cars.
     */
    public static PickupResult pickUpConsistWithMagnetoOpticalDisc(
            UUID trainId,
            ConsistManager consistManager,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            String title, String author, long nowMs, String modVersion) throws IOException {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(consistManager, "consistManager");
        Objects.requireNonNull(assetStore, "assetStore");
        Objects.requireNonNull(participants, "participants");

        Optional<ConsistTopology> existing = consistManager.consist(trainId);
        if (existing.isEmpty()) {
            return new PickupResult(false, null, null, "Consist not found in ConsistManager: " + trainId);
        }
        ConsistTopology topology = existing.get();

        List<CrhArchive.CarriageEntry> entries = new ArrayList<>(topology.carriageCount());
        record EndpointRef(int car, int slot, CouplingKind kind) {}
        Map<UUID, EndpointRef> endpointRefs = new HashMap<>();
        Set<AssetHash> refs = new LinkedHashSet<>();

        for (int i = 0; i < topology.orderedCarriages().size(); i++) {
            UUID cid = topology.orderedCarriages().get(i);
            boolean rev = Boolean.TRUE.equals(topology.reversed().get(i));
            CarriageDefinition def = topology.definitions().get(cid);
            Optional<CarriageBlockSpace> spaceOpt = consistManager.blockSpace(cid);
            if (def == null || spaceOpt.isEmpty()) {
                return new PickupResult(false, null, null, "Missing live space for carriage " + cid);
            }
            for (int slot = 0; slot < def.baseCouplings().size(); slot++) {
                CouplingEndpoint ep = def.baseCouplings().get(slot);
                endpointRefs.put(ep.id(), new EndpointRef(i, slot, ep.kind()));
            }
            entries.add(packSingleCarriage(def, spaceOpt.get(), rev, participants, refs));
        }

        List<CrhArchive.CouplingSpec> couplings = new ArrayList<>();
        for (CouplingConnection conn : topology.connections()) {
            var a = endpointRefs.get(conn.first());
            var b = endpointRefs.get(conn.second());
            if (a == null || b == null || a.car() == b.car())
                return new PickupResult(false, null, null, "Broken consist connection " + conn);
            var front = a.car() < b.car() ? a : b;
            var rear = a.car() < b.car() ? b : a;
            couplings.add(new CrhArchive.CouplingSpec(front.car(), rear.car(), front.kind(), front.slot(), rear.slot()));
        }

        Map<AssetHash, CrhArchive.EmbeddedAsset> embedded = gatherEmbeddedAssets(refs, assetStore);
        CrhArchive archive = new CrhArchive(
                CrhArchive.Kind.CONSIST, title, author, topology.trainName(), nowMs, modVersion,
                entries.get(0).floorHeight(), entries, couplings, embedded);
        byte[] encoded = CrhArchiveCodec.encode(archive);
        AssetHash hash = assetStore.put(AssetKind.CRH_ARCHIVE, encoded);
        assetStore.retain(hash);

        try {
            consistManager.pickUpConsistWithMagnetoOpticalDisc(trainId);
        } catch (RuntimeException ex) {
            assetStore.release(hash);
            throw ex;
        }

        StorageMediaRef ref = StorageMediaRef.fromArchive(StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC, hash, archive);
        return new PickupResult(true, ref, archive, "Consist picked up into Harmony Magneto-Optical Disc");
    }

    /**
     * Deploys a loaded Harmony Floppy (single carriage) or Harmony Magneto-Optical Disc (whole consist)
     * onto a targeted Z1 track position in the default dimension ({@value ConsistTopology#DEFAULT_DIMENSION_ID}).
     *
     * <p>Mints brand-new train/carriage/bogey/endpoint/attachment UUIDs and NEVER performs 36m auto-coupling.
     */
    public static DeployResult deployOntoRail(
            StorageMediaRef media,
            RailHit targetRail,
            ConsistManager consistManager,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            BogeyRegistry bogeyRegistry) throws IOException {
        return deployOntoRail(media, targetRail, consistManager, assetStore, participants,
                bogeyRegistry, null, ConsistTopology.DEFAULT_DIMENSION_ID);
    }

    /**
     * Deploys a loaded Harmony Floppy or Harmony Magneto-Optical Disc onto a targeted Z1 track position
     * using {@code couplerRegistry} in the default dimension ({@value ConsistTopology#DEFAULT_DIMENSION_ID}).
     */
    public static DeployResult deployOntoRail(
            StorageMediaRef media,
            RailHit targetRail,
            ConsistManager consistManager,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            BogeyRegistry bogeyRegistry,
            CouplerRegistry couplerRegistry) throws IOException {
        return deployOntoRail(media, targetRail, consistManager, assetStore, participants,
                bogeyRegistry, couplerRegistry, ConsistTopology.DEFAULT_DIMENSION_ID);
    }

    /**
     * Dimension-aware deployment of a loaded Harmony Floppy or Harmony Magneto-Optical Disc onto a targeted Z1
     * track position.
     *
     * <p>Applies each carriage's own {@link CrhArchive.CarriageEntry#floorHeight()} exactly once via
     * canonical {@link CarriageDefinition}, restores coupler adapters from native and
     * add-on payloads via {@link CouplerCatalog}, expands API-4 {@link ArchiveParticipant.SectionData} atomically
     * before registering the consist in {@link ConsistManager}, mints brand-new UUIDs, and NEVER performs
     * 36m auto-coupling.
     */
    public static DeployResult deployOntoRail(
            StorageMediaRef media,
            RailHit targetRail,
            ConsistManager consistManager,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            BogeyRegistry bogeyRegistry,
            CouplerRegistry couplerRegistry,
            String dimensionId) throws IOException {
        Objects.requireNonNull(media, "media");
        Objects.requireNonNull(targetRail, "targetRail");
        Objects.requireNonNull(consistManager, "consistManager");
        Objects.requireNonNull(assetStore, "assetStore");
        Objects.requireNonNull(participants, "participants");
        Objects.requireNonNull(bogeyRegistry, "bogeyRegistry");

        String effectiveDimension = (dimensionId == null || dimensionId.isBlank())
                ? ConsistTopology.DEFAULT_DIMENSION_ID
                : dimensionId.trim();

        if (media.isEmpty()) {
            return new DeployResult(false, null, "Cannot deploy empty storage media");
        }
        CrhArchive archive;
        Optional<Path> blobFile = assetStore.blobFilePath(media.archiveHash());
        if (blobFile.isPresent()) {
            archive = CrhArchiveCodec.decode(blobFile.get());
        } else {
            Optional<byte[]> rawOpt = assetStore.get(media.archiveHash());
            if (rawOpt.isEmpty()) {
                return new DeployResult(false, null, "Missing .crh archive bytes: " + media.archiveHash());
            }
            archive = CrhArchiveCodec.decode(rawOpt.get());
        }

        List<AssetHash> retainedAssets = new ArrayList<>(archive.embeddedAssets().size());
        try {
            for (var e : archive.embeddedAssets().entrySet()) {
                assetStore.putVerified(e.getValue().kind(), e.getKey(), e.getValue().bytes());
                assetStore.retain(e.getKey());
                retainedAssets.add(e.getKey());
            }

            ConsistTopology spawned = instantiate(archive, consistManager, participants, bogeyRegistry,
                    couplerRegistry, effectiveDimension);
            return new DeployResult(true, spawned,
                    "Deployed " + spawned.orderedCarriages().size() + " carriage(s) standalone onto edge " + targetRail.edge().edgeId());
        } catch (MissingLegacyCoupling failure) {
            assetStore.releaseAll(retainedAssets);
            return new DeployResult(false, null, failure.getMessage());
        } catch (IOException | RuntimeException | Error failure) {
            assetStore.releaseAll(retainedAssets);
            throw failure;
        }
    }

    /** Builds identical local spaces and running gear without publishing a train or leasing any assets. */
    public static PreviewConsist preparePreview(CrhArchive archive, ArchiveParticipant.Registry participants,
                                                BogeyRegistry bogeys, CouplerRegistry couplers) throws IOException {
        ConsistManager isolated = new ConsistManager();
        ConsistTopology topology = instantiate(archive, isolated, participants, bogeys, couplers,
                ConsistTopology.DEFAULT_DIMENSION_ID);
        return new PreviewConsist(topology, topology.orderedCarriages().stream()
                .map(id -> isolated.blockSpace(id).orElseThrow()).toList());
    }

    public record PreviewConsist(ConsistTopology topology, List<CarriageBlockSpace> spaces) {}

    private static final class MissingLegacyCoupling extends IOException {
        MissingLegacyCoupling(String message) { super(message); }
    }

    private static ConsistTopology instantiate(CrhArchive archive, ConsistManager consistManager,
                                                ArchiveParticipant.Registry participants, BogeyRegistry bogeyRegistry,
                                                CouplerRegistry couplerRegistry, String effectiveDimension) throws IOException {
        UUID freshTrainId = UUID.randomUUID();
        List<CrhArchive.CarriageEntry> carEntries = archive.carriages();
        List<UUID> orderedIds = new ArrayList<>(carEntries.size());
        List<Boolean> reversedList = new ArrayList<>(carEntries.size());
        Map<UUID, CarriageDefinition> definitionsById = new LinkedHashMap<>(carEntries.size() * 2);
        Map<UUID, CarriageBlockSpace> spacesByCarriage = new LinkedHashMap<>(carEntries.size() * 2);
        List<List<CouplingEndpoint>> endpointsPerCarriage = new ArrayList<>(carEntries.size());

        for (CrhArchive.CarriageEntry car : carEntries) {
            UUID freshCarriageId = UUID.randomUUID();
            orderedIds.add(freshCarriageId);
            reversedList.add(car.reversedInConsist());

            // Build CarriageBlockSpace and expand strong-typed API-4 sections BEFORE consist creation
            // so listeners/sync immediately observe complete blocks + attachments and failures stay atomic.
            CarriageBlockSpace space = new CarriageBlockSpace(freshCarriageId, 1L, markAssembledBlocks(car.blocks()));
            Map<String, ArchiveParticipant.SectionData> sections = car.participantSections();
            if (!sections.isEmpty()) {
                space.runBulkStructureEdit(() ->
                        participants.expandAll(ArchiveParticipant.ExpandContext.ofCanonical(space), sections));
            }
            spacesByCarriage.put(freshCarriageId, space);

            // Per-carriage canonical integer floorHeight (applied ONCE on read inside CarriageDefinition)
            int carFloorHeight = CrhArchive.clampFloorHeight(car.floorHeight());
            space.runBulkStructureEdit(() ->
                    BogeySupportResolver.writeCarriageFloorHeight(space, carFloorHeight, bogeyRegistry));

            List<BogeyDefinition> bogeys = buildCanonicalBogeys(car, space, bogeyRegistry);
            List<CouplingEndpoint> endpoints = buildCanonicalCouplings(car, space, couplerRegistry,
                    archive.kind() == CrhArchive.Kind.CONSIST);
            endpointsPerCarriage.add(endpoints);

            CarriageDefinition carDef = new CarriageDefinition(
                    freshCarriageId,
                    bogeys,
                    endpoints,
                    Math.max(1.0, car.halfLengthRear()),
                    Math.max(1.0, car.halfLengthFront()),
                    carFloorHeight);
            definitionsById.put(freshCarriageId, carDef);
        }

        // Reconstruct ONLY intra-archive couplings from CONSIST archives (ZERO 36m auto-coupling!),
        // normalizing frontIdx < rearIdx and respecting each carriage's reversedInConsist flag.
        List<CouplingConnection> connections = new ArrayList<>(archive.couplings().size());
        Set<UUID> usedEndpoints = new HashSet<>();
        for (CrhArchive.CouplingSpec spec : archive.couplings()) {
            if (spec.frontEndpoint() >= 0) {
                var a = endpointsPerCarriage.get(spec.frontCarriageIndex()).get(spec.frontEndpoint());
                var b = endpointsPerCarriage.get(spec.rearCarriageIndex()).get(spec.rearEndpoint());
                if (a.kind() != spec.kind() || !a.matches(b)
                        || !usedEndpoints.add(a.id()) || !usedEndpoints.add(b.id())) {
                    throw new IOException("Invalid stored coupling " + spec);
                }
                connections.add(new CouplingConnection(a.id(), b.id()));
                continue;
            }
            int frontIdx = Math.min(spec.frontCarriageIndex(), spec.rearCarriageIndex());
            int rearIdx = Math.max(spec.frontCarriageIndex(), spec.rearCarriageIndex());
            boolean frontRev = carEntries.get(frontIdx).reversedInConsist();
            boolean rearRev = carEntries.get(rearIdx).reversedInConsist();
            var link = CouplingRules.selectConnection(
                    endpointsPerCarriage.get(frontIdx), frontRev, endpointsPerCarriage.get(rearIdx), rearRev,
                    (a, b) -> a.kind() == spec.kind()
                            && !usedEndpoints.contains(a.id()) && !usedEndpoints.contains(b.id())).orElse(null);
            if (link == null) {
                throw new MissingLegacyCoupling("Could not restore legacy disc connection between carriages "
                        + (frontIdx + 1) + " and " + (rearIdx + 1));
            }
            usedEndpoints.add(link.first());
            usedEndpoints.add(link.second());
            connections.add(link);
        }

        return consistManager.createConsist(
                freshTrainId,
                effectiveDimension,
                orderedIds,
                reversedList,
                definitionsById,
                spacesByCarriage,
                connections,
                VehicleKind.NATIVE, archive.trainName());
    }

    private static List<BogeyDefinition> buildCanonicalBogeys(
            CrhArchive.CarriageEntry car,
            CarriageBlockSpace space,
            BogeyRegistry bogeyRegistry) {
        List<BogeyDefinition> bogeys = new ArrayList<>();
        for (CrhArchive.BogeySnapshot b : car.bogeys()) {
            BogeyModel model = findBogeyModel(bogeyRegistry, b.modelId());
            BuiltinBogeyProfile profile = resolveBuiltinProfile(b.modelId());
            Point3 trackPivot = resolveTrackPivot(model);
            Point3 bodyPoint = b.canonicalLocalPosition();
            double offset = Math.abs(b.longitudinal() + bodyPoint.z()) <= 1e-9
                    ? b.longitudinal()
                    : -bodyPoint.z();
            bogeys.add(new BogeyDefinition(
                    UUID.randomUUID(),
                    b.modelId(),
                    offset,
                    model != null ? model.geometry() : profile.geometry(),
                    model != null ? model.operating() : profile.operating(),
                    new BogeyMount(bodyPoint, trackPivot, b.mountType(), b.lateralLimit()),
                    b.reversed()
            ));
        }
        if (!bogeys.isEmpty()) {
            return bogeys;
        }

        // If archive omitted BogeySnapshots, resolve real standalone/integrated bogeys via BogeySupportResolver
        // before falling back to synthetic CW2 defaults.
        for (BogeySupportResolver.ResolvedSupport support : BogeySupportResolver.enumerateSupports(space, bogeyRegistry)) {
            String modelId = resolveSupportModelId(support, bogeyRegistry);
            BogeyModel model = findBogeyModel(bogeyRegistry, modelId);
            BuiltinBogeyProfile profile = resolveBuiltinProfile(modelId);
            Point3 trackPivot = resolveTrackPivot(model);
            Cell mount = support.mountCell();
            Point3 disp = BogeyTuning.longitudinalDisplacement(support.xAxis(), support.bogeyData().longitudinal());
            Point3 bodyPoint = new Point3(mount.x() + 0.5 + disp.x(), mount.y() + 0.5, mount.z() + 0.5 + disp.z());
            bogeys.add(new BogeyDefinition(
                    UUID.randomUUID(),
                    modelId,
                    -bodyPoint.z(),
                    model != null ? model.geometry() : profile.geometry(),
                    model != null ? model.operating() : profile.operating(),
                    new BogeyMount(
                            bodyPoint,
                            trackPivot,
                            model != null ? model.type() : profile.mountType(),
                            model != null ? model.lateralLimit() : profile.lateralLimit()),
                    support.bogeyData().reversed()
            ));
        }
        if (!bogeys.isEmpty()) {
            return bogeys;
        }

        BuiltinBogeyProfile fallback = BuiltinBogeyProfile.CW2;
        double centerX = 0.5;
        double baseY = 0.5;
        double centerZ = 0.0;
        double spanZ = Math.max(2.0, car.halfLengthFront() + car.halfLengthRear());
        Map<Cell, BlockStateData> nonAirCells = space.cells();
        if (!nonAirCells.isEmpty()) {
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            boolean found = false;
            for (Map.Entry<Cell, BlockStateData> e : nonAirCells.entrySet()) {
                Cell c = e.getKey();
                BlockStateData st = e.getValue();
                if (c == null || st == null || st.isAir()) continue;
                if (c.x() < minX) minX = c.x();
                if (c.x() > maxX) maxX = c.x();
                if (c.y() < minY) minY = c.y();
                if (c.z() < minZ) minZ = c.z();
                if (c.z() > maxZ) maxZ = c.z();
                found = true;
            }
            if (found) {
                centerX = (minX + maxX + 1.0) * 0.5;
                baseY = minY + 0.5;
                centerZ = (minZ + maxZ + 1.0) * 0.5;
                spanZ = maxZ - minZ + 1.0;
            }
        }
        double halfWheelbase = Math.max(0.5, spanZ * 0.35);
        double rearZ = centerZ + halfWheelbase;
        double frontZ = centerZ - halfWheelbase;
        Point3 trackPivot = new Point3(0.0, DEFAULT_BLOCK_CENTER_HEIGHT, 0.0);
        bogeys.add(new BogeyDefinition(UUID.randomUUID(), "hexie:cw2", -rearZ,
                fallback.geometry(), fallback.operating(),
                new BogeyMount(new Point3(centerX, baseY, rearZ), trackPivot,
                        fallback.mountType(), fallback.lateralLimit())));
        bogeys.add(new BogeyDefinition(UUID.randomUUID(), "hexie:cw2", -frontZ,
                fallback.geometry(), fallback.operating(),
                new BogeyMount(new Point3(centerX, baseY, frontZ), trackPivot,
                        fallback.mountType(), fallback.lateralLimit())));
        return bogeys;
    }

    static List<CouplingEndpoint> buildCanonicalCouplings(
            CrhArchive.CarriageEntry car,
            CarriageBlockSpace space,
            CouplerRegistry couplerRegistry) {
        return buildCanonicalCouplings(car, space, couplerRegistry, false);
    }

    private static List<CouplingEndpoint> buildCanonicalCouplings(
            CrhArchive.CarriageEntry car, CarriageBlockSpace space, CouplerRegistry couplerRegistry, boolean pickedUp) {
        List<CouplingEndpoint> endpoints = new ArrayList<>(car.couplers().size());
        var catalog = CouplerCatalog.instance();
        // Archives created while the optional definitions were absent contain the blocks but no hooks.
        var captured = new java.util.HashSet<Cell>();
        Map<Cell, List<CouplingEndpoint>> workbenchHeads = new HashMap<>();
        for (CrhArchive.CouplerSnapshot c : car.couplers()) {
            Cell pivotCell = cellForPoint(c.pivotLocal());
            boolean firstForCell = captured.add(pivotCell);
            if (c.start() != null) {
                // A pickup stores one entry per live endpoint, including multiple heads in the same cell.
                endpoints.add(new CouplingEndpoint(UUID.randomUUID(), c.pivotLocal(), c.facing(),
                        new CouplingEndpoint.Axis(c.axisX(), c.axisZ()), c.start(), c.complete(),
                        c.couplingKind(), c.reachMeters(), c.profileId(), c.adapter(), c.visual()));
                continue;
            }
            BlockStateData pivotState = space.getBlock(pivotCell);
            Optional<ModelWorkbenchCellData> wbOpt = pivotState.payloadAs(ModelWorkbenchCellData.class);
            if (wbOpt.isPresent() && wbOpt.get().hasCouplerRoots()) {
                if (!pickedUp) {
                    if (firstForCell)
                        appendWorkbenchCouplerEndpoints(endpoints, wbOpt.get(), c.pivotLocal(), pivotState, couplerRegistry);
                    continue;
                }
                // Older discs have one snapshot per endpoint, including multiple heads at a single pivot.
                var candidates = workbenchHeads.computeIfAbsent(pivotCell, key -> {
                    var heads = new ArrayList<CouplingEndpoint>();
                    appendWorkbenchCouplerEndpoints(heads, wbOpt.get(), c.pivotLocal(), pivotState, couplerRegistry);
                    return heads;
                });
                var head = candidates.stream().filter(ep -> ep.facing() == c.facing()
                        && ep.model().equals(CouplerAdapter.canonicalizeModel(c.profileId()))
                        && ep.axis().x() == c.axisX() && ep.axis().z() == c.axisZ()).findFirst().orElse(null);
                if (head != null) {
                    endpoints.add(head);
                    candidates.remove(head);
                    continue;
                }
            }
            var custom = catalog.resolveExternal(pivotState).orElse(null);
            if (custom != null && !pickedUp) {
                endpoints.add(catalogEndpoint(custom, c.pivotLocal(), pivotState, couplerRegistry));
                continue;
            }
            CouplerType regType = custom != null && CouplerAdapter.canonicalizeModel(custom.type().model())
                    .equals(CouplerAdapter.canonicalizeModel(c.profileId()))
                    ? custom.type() : resolveCouplerType(couplerRegistry, pivotState, c.profileId());
            Point3 start;
            Point3 complete;
            CouplingEndpoint.Axis axis;
            CouplingKind kind;
            double maxExt;
            String modelName;
            if (regType != null) {
                start = regType.start();
                complete = regType.complete();
                axis = (Math.abs(c.axisX()) > 1e-6 || Math.abs(c.axisZ()) > 1e-6)
                        ? new CouplingEndpoint.Axis(c.axisX(), c.axisZ())
                        : regType.axis();
                kind = regType.kind();
                boolean snapshotHasCustomReach = c.reachMeters() > 0.0
                        && Math.abs(c.reachMeters() - CouplingEndpoint.DEFAULT_MAX_EXTENSION) > 1e-6;
                maxExt = snapshotHasCustomReach ? c.reachMeters() : regType.maxExtension();
                modelName = CouplerAdapter.canonicalizeModel(regType.model());
            } else {
                double reach = c.reachMeters() > 0.0 ? c.reachMeters() : CouplingEndpoint.DEFAULT_MAX_EXTENSION;
                start = new Point3(0.0, 0.5, -Math.max(0.1, reach * 0.4));
                complete = new Point3(0.0, 0.5, -reach);
                axis = new CouplingEndpoint.Axis(c.axisX(), c.axisZ());
                kind = c.couplingKind();
                maxExt = reach;
                modelName = CouplerAdapter.canonicalizeModel(c.profileId());
            }
            if (modelName == null || modelName.isBlank()) {
                modelName = CouplingEndpoint.DEFAULT_MODEL;
            }
            if (pickedUp) {
                // Old discs persisted these fields from the live consist. The registry only fills
                // the start/contact geometry that was absent from the old format.
                if (!c.profileId().isBlank()) modelName = CouplerAdapter.canonicalizeModel(c.profileId());
                kind = c.couplingKind();
                maxExt = c.reachMeters();
                axis = new CouplingEndpoint.Axis(c.axisX(), c.axisZ());
            }
            CouplerAdapter adapter = catalog.resolveMountedAdapter(pivotState, modelName, couplerRegistry);
            endpoints.add(new CouplingEndpoint(
                    UUID.randomUUID(),
                    c.pivotLocal(),
                    c.facing(),
                    axis,
                    start,
                    complete,
                    kind,
                    maxExt,
                    modelName,
                    adapter
            ));
        }
        if (pickedUp && !car.couplers().isEmpty()) return endpoints;
        for (var entry : space.cells().entrySet()) {
            Cell cell = entry.getKey();
            if (captured.contains(cell)) continue;
            BlockStateData st = entry.getValue();
            Optional<ModelWorkbenchCellData> wbOpt = st.payloadAs(ModelWorkbenchCellData.class);
            if (wbOpt.isPresent() && wbOpt.get().hasCouplerRoots()) {
                captured.add(cell);
                appendWorkbenchCouplerEndpoints(endpoints, wbOpt.get(),
                        new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5), st, couplerRegistry);
                continue;
            }
            if (!catalog.isEmpty()) {
                var custom = catalog.resolveExternal(st).orElse(null);
                if (custom != null) {
                    endpoints.add(catalogEndpoint(custom, new Point3(cell.x() + .5, cell.y() + .5, cell.z() + .5),
                            st, couplerRegistry));
                }
            }
        }
        return endpoints;
    }

    private static void appendWorkbenchCouplerEndpoints(
            List<CouplingEndpoint> out,
            ModelWorkbenchCellData wb,
            Point3 blockCenter,
            BlockStateData state,
            CouplerRegistry registry) {
        for (ModelWorkbenchCellData.WorkbenchNode root : wb.couplerRoots()) {
            if (!root.visible()) continue;
            ModelWorkbenchCellData.CouplerSpec cs = root.couplerSpec() != null
                    ? root.couplerSpec() : ModelWorkbenchCellData.CouplerSpec.DEFAULT;
            CouplingFacing facing = BlockStateRotator.toCouplingFacing(cs.effectiveFacing());
            Point3 unrotPivot = unrotateEndpointPoint(facing, cs.pivotX(), cs.pivotY() - 0.5, cs.pivotZ());
            Point3 unrotContact = unrotateEndpointPoint(facing, cs.contactX(), cs.contactY() - 0.5, cs.contactZ());
            String modelName = CouplerAdapter.canonicalizeModel(cs.couplerModelId());
            if (modelName == null || modelName.isBlank()) {
                modelName = ModelWorkbenchCellData.CouplerSpec.DEFAULT_MODEL_ID;
            }
            CouplerAdapter adapter = CouplerCatalog.instance().resolveMountedAdapter(state, modelName, registry);
            out.add(new CouplingEndpoint(
                    UUID.randomUUID(),
                    blockCenter,
                    facing,
                    new CouplingEndpoint.Axis(unrotPivot.x(), unrotPivot.z()),
                    unrotContact,
                    unrotContact,
                    CouplingKind.RIGID,
                    cs.maxExtension(),
                    modelName,
                    adapter
            ));
        }
    }

    private static Point3 unrotateEndpointPoint(CouplingFacing facing, double x, double y, double z) {
        return switch (facing) {
            case NORTH -> new Point3(x, y, z);
            case EAST -> new Point3(z, y, -x);
            case SOUTH -> new Point3(-x, y, -z);
            case WEST -> new Point3(-z, y, x);
        };
    }

    private static CouplingEndpoint catalogEndpoint(CouplerCatalog.ResolvedDefinition def, Point3 center,
                                                    BlockStateData state, CouplerRegistry registry) {
        var type = def.type();
        return new CouplingEndpoint(UUID.randomUUID(), center, BlockStateRotator.toCouplingFacing(def.direction()),
                type.axis(), type.start(), type.complete(), type.kind(), type.maxExtension(), type.model(),
                CouplerCatalog.instance().resolveMountedAdapter(state, type.model(), registry));
    }

    private static CouplerType resolveCouplerType(
            CouplerRegistry registry,
            BlockStateData pivotState,
            String profileId) {
        if (registry == null) {
            return null;
        }
        String canonicalProfile = profileId == null ? "" : CouplerAdapter.canonicalizeModel(profileId);
        // Prefer exact block-specific registration (e.g. carriage25g_endface_dc600 vs general_janney_coupler)
        // when the block's registered coupler matches profileId (or profileId is blank).
        if (pivotState != null && !pivotState.isAir()) {
            Optional<CouplerType> byBlock = registry.findType(pivotState.blockId());
            if (byBlock.isPresent()) {
                CouplerType blockType = byBlock.get();
                if (canonicalProfile.isEmpty()
                        || canonicalProfile.equals(CouplerAdapter.canonicalizeModel(blockType.model()))
                        || profileId.equals(blockType.id().toString())
                        || profileId.equals(blockType.id().path())) {
                    return blockType;
                }
            }
        }
        if (profileId == null || profileId.isBlank()) {
            return null;
        }
        try {
            Optional<CouplerType> direct = registry.findType(BlockId.parse(profileId));
            if (direct.isPresent()) {
                return direct.get();
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through to model-name match
        }
        for (CouplerType t : registry.allTypes()) {
            if (canonicalProfile.equals(CouplerAdapter.canonicalizeModel(t.model()))
                    || profileId.equals(t.model())
                    || profileId.equals(t.id().path())) {
                return t;
            }
        }
        return null;
    }

    private static BogeyModel findBogeyModel(BogeyRegistry bogeyRegistry, String modelId) {
        if (bogeyRegistry == null || modelId == null || modelId.isBlank()) {
            return null;
        }
        try {
            return bogeyRegistry.find(BlockId.parse(modelId)).map(BogeyType::model).orElse(null);
        } catch (IllegalArgumentException ex) {
            LOG.log(Level.FINE, "Non-namespaced bogey modelId '" + modelId + "', falling back to builtin profile", ex);
            return null;
        }
    }

    /** Exact {@code VehicleAssemblyPreparer} track pivot: {@code model.pivot() + (0, model.blockCenterHeight(), 0)}. */
    private static Point3 resolveTrackPivot(BogeyModel model) {
        if (model == null) {
            return new Point3(0.0, DEFAULT_BLOCK_CENTER_HEIGHT, 0.0);
        }
        return model.pivot().plus(new Point3(0.0, model.blockCenterHeight(), 0.0));
    }

    private static String resolveSupportModelId(
            BogeySupportResolver.ResolvedSupport support,
            BogeyRegistry bogeyRegistry) {
        String rawTypeId = support.bogeyData().bogeyTypeId();
        if (rawTypeId != null && !rawTypeId.isBlank()) {
            if (findBogeyModel(bogeyRegistry, rawTypeId) != null || findBuiltinModel(rawTypeId) != null) {
                return rawTypeId;
            }
        }
        BlockId blockId = support.effectiveBogeyState().blockId();
        if (bogeyRegistry != null) {
            Optional<BogeyType> byBlock = bogeyRegistry.findByBlockId(blockId);
            if (byBlock.isPresent()) {
                return byBlock.get().id().toString();
            }
        }
        if (blockId.isHexie()) {
            String path = blockId.path();
            if ("hx_standard_bogey".equals(path)) {
                return BuiltinBogeyModel.CW2.id().toString();
            }
            if (path.endsWith("_bogey")) {
                String stem = path.substring(0, path.length() - "_bogey".length());
                BuiltinBogeyModel builtin = findBuiltinModel(stem);
                if (builtin != null) {
                    return builtin.id().toString();
                }
            }
        }
        return BuiltinBogeyModel.CW2.id().toString();
    }

    private static BuiltinBogeyModel findBuiltinModel(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return null;
        }
        for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
            if (m.id().toString().equals(modelId) || m.id().path().equals(modelId)) {
                return m;
            }
        }
        return null;
    }

    private static BuiltinBogeyProfile resolveBuiltinProfile(String modelId) {
        BuiltinBogeyModel builtin = findBuiltinModel(modelId);
        return builtin != null ? builtin.profile() : BuiltinBogeyProfile.CW2;
    }

    private static CrhArchive.CarriageEntry packSingleCarriage(
            CarriageDefinition def,
            CarriageBlockSpace space,
            boolean reversedInConsist,
            ArchiveParticipant.Registry participants,
            Set<AssetHash> outRefs) {
        Map<Cell, BlockStateData> blocks = synchronizeCouplerPayloads(space.cells(), def.baseCouplings());
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell c : blocks.keySet()) {
            if (c.x() < minX) minX = c.x();
            if (c.x() > maxX) maxX = c.x();
            if (c.y() < minY) minY = c.y();
            if (c.y() > maxY) maxY = c.y();
            if (c.z() < minZ) minZ = c.z();
            if (c.z() > maxZ) maxZ = c.z();
        }
        int sx = blocks.isEmpty() ? 0 : (maxX - minX + 1);
        int sy = blocks.isEmpty() ? 0 : (maxY - minY + 1);
        int sz = blocks.isEmpty() ? 0 : (maxZ - minZ + 1);

        // Extract per-carriage canonical integer floorHeight (10..30) and canonical UNSHIFTED baseBogeys
        // so BogeySnapshot.localPosition().y() never accumulates -floorOffset across pickup/deploy cycles.
        int carFloorHeight = CrhArchive.clampFloorHeight(def.floorHeight());
        List<BogeyDefinition> canonicalBogeys = def.baseBogeys();
        List<CrhArchive.BogeySnapshot> bogeys = new ArrayList<>(canonicalBogeys.size());
        for (BogeyDefinition b : canonicalBogeys) {
            bogeys.add(new CrhArchive.BogeySnapshot(
                    b.modelId(), b.offset(), b.mount().type(),
                    b.mount().bodyPoint(), b.mount().lateralLimit(), b.reversed()));
        }

        List<CouplingEndpoint> canonicalCouplings = def.baseCouplings();
        List<CrhArchive.CouplerSnapshot> couplers = new ArrayList<>(canonicalCouplings.size());
        for (CouplingEndpoint ep : canonicalCouplings) {
            couplers.add(new CrhArchive.CouplerSnapshot(ep));
        }

        // Pure strong-typed API-4 extraction (blocks + attachments including air-cell attachments)
        Set<Cell> collectCells = new LinkedHashSet<>(blocks.keySet());
        collectCells.addAll(space.attachmentCells().values());
        ArchiveParticipant.ExtractContext extractCtx = ArchiveParticipant.ExtractContext.ofCanonical(
                space, collectCells, blocks);
        Map<String, ArchiveParticipant.SectionData> sections = participants.extractAll(extractCtx);

        Map<Cell, List<AttachmentData>> attachmentsByCell = new LinkedHashMap<>();
        for (Cell c : collectCells) {
            Collection<AttachmentData> atts = space.attachmentsAt(c);
            if (!atts.isEmpty()) {
                attachmentsByCell.put(c, List.copyOf(atts));
            }
        }
        ArchiveParticipant.AssetContext assetCtx = ArchiveParticipant.AssetContext.of(blocks, attachmentsByCell);
        outRefs.addAll(participants.collectAllAssets(assetCtx));

        CrhArchive.CarriageEntry entry = new CrhArchive.CarriageEntry(
                sx, sy, sz, def.frontExtent(), def.rearExtent(),
                reversedInConsist, carFloorHeight, blocks, bogeys, couplers, sections);
        outRefs.addAll(entry.referencedAssets());
        return entry;
    }

    /**
     * Ensures any adapter installed on canonical {@link CarriageDefinition#baseCouplings()} is
     * reflected in the corresponding coupler cell's native or add-on payload before
     * packing, preserving existing rescue-knuckle / 25G markings fields and never erasing adapters
     * already stored on the cell payload.
     */
    private static Map<Cell, BlockStateData> synchronizeCouplerPayloads(
            Map<Cell, BlockStateData> rawBlocks,
            List<CouplingEndpoint> baseCouplings) {
        if (rawBlocks.isEmpty() || baseCouplings.isEmpty()) {
            return rawBlocks;
        }
        Map<Cell, BlockStateData> updated = null;
        for (CouplingEndpoint ep : baseCouplings) {
            CouplerAdapter adapter = ep.adapter();
            if (adapter == null) {
                continue;
            }
            Cell pivotCell = cellForPoint(ep.blockCenter());
            BlockStateData current = (updated != null ? updated : rawBlocks).get(pivotCell);
            if (current == null || current.isAir()) {
                continue;
            }
            var next = CouplerCatalog.instance().withMountedAdapter(current, ep.model(), adapter);
            if (next.equals(current)) continue;
            if (updated == null) updated = new LinkedHashMap<>(rawBlocks);
            updated.put(pivotCell, next);
        }
        return updated != null ? updated : rawBlocks;
    }

    private static Map<Cell, BlockStateData> markAssembledBlocks(Map<Cell, BlockStateData> rawBlocks) {
        if (rawBlocks == null || rawBlocks.isEmpty()) {
            return Map.of();
        }
        Map<Cell, BlockStateData> updated = null;
        for (Map.Entry<Cell, BlockStateData> entry : rawBlocks.entrySet()) {
            BlockStateData state = entry.getValue();
            if (state == null || state.isAir() || !hasAssembledProperty(state)
                    || "true".equals(state.properties().get("assembled"))) {
                continue;
            }
            if (updated == null) {
                updated = new LinkedHashMap<>(rawBlocks);
            }
            updated.put(entry.getKey(), state.withProperty("assembled", "true"));
        }
        return updated != null ? updated : rawBlocks;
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

    private static Cell cellForPoint(Point3 point) {
        return new Cell(
                (int) Math.floor(point.x()),
                (int) Math.floor(point.y()),
                (int) Math.floor(point.z()));
    }

    private static Map<AssetHash, CrhArchive.EmbeddedAsset> gatherEmbeddedAssets(
            Set<AssetHash> refs, ContentAssetStore assetStore) throws IOException {
        return CrhArchiveCodec.collectEmbeddedAssets(refs, assetStore);
    }

    private record ClosestRaySeg(double rayT, double segU, double distance) {}

    private static ClosestRaySeg closestRaySegment(Vec rayOrigin, Vec rayDirUnit, double maxRayT,
                                                   Vec segStart, Vec segDelta) {
        Vec w0 = rayOrigin.subtract(segStart);
        double a = 1.0;
        double b = dot(rayDirUnit, segDelta);
        double c = dot(segDelta, segDelta);
        double d = dot(rayDirUnit, w0);
        double e = dot(segDelta, w0);
        double denom = a * c - b * b;

        double t, u;
        if (denom < 1e-12) {
            // Parallel ray & segment: test projections of both segment endpoints onto [0, maxRayT]
            // and both ray endpoints onto [0, 1], choosing minimum distance (preferring smaller rayT).
            double bestT = 0.0;
            double bestU = Math.max(0.0, Math.min(1.0, c > 1e-12 ? e / c : 0.0));
            double bestDistSq = rayOrigin.subtract(segStart.add(segDelta.scale(bestU))).lengthSquared();

            // Candidate 1: segment start (u = 0) projected onto ray
            double t0 = Math.max(0.0, Math.min(maxRayT, -d));
            double d0 = rayOrigin.add(rayDirUnit.scale(t0)).subtract(segStart).lengthSquared();
            if (d0 + 1e-12 < bestDistSq || (Math.abs(d0 - bestDistSq) <= 1e-12 && t0 < bestT)) {
                bestDistSq = d0; bestT = t0; bestU = 0.0;
            }
            // Candidate 2: segment end (u = 1) projected onto ray
            Vec segEnd = segStart.add(segDelta);
            double t1 = Math.max(0.0, Math.min(maxRayT, dot(segEnd.subtract(rayOrigin), rayDirUnit)));
            double d1 = rayOrigin.add(rayDirUnit.scale(t1)).subtract(segEnd).lengthSquared();
            if (d1 + 1e-12 < bestDistSq || (Math.abs(d1 - bestDistSq) <= 1e-12 && t1 < bestT)) {
                bestDistSq = d1; bestT = t1; bestU = 1.0;
            }
            // Candidate 3: ray far end (t = maxRayT) projected onto segment
            Vec rayEnd = rayOrigin.add(rayDirUnit.scale(maxRayT));
            double uEnd = c > 1e-12 ? Math.max(0.0, Math.min(1.0, dot(rayEnd.subtract(segStart), segDelta) / c)) : 0.0;
            double dEnd = rayEnd.subtract(segStart.add(segDelta.scale(uEnd))).lengthSquared();
            if (dEnd + 1e-12 < bestDistSq) {
                bestDistSq = dEnd; bestT = maxRayT; bestU = uEnd;
            }
            t = bestT;
            u = bestU;
        } else {
            t = (b * e - c * d) / denom;
            u = (a * e - b * d) / denom;
            t = Math.max(0.0, Math.min(maxRayT, t));
            u = Math.max(0.0, Math.min(1.0, u));
            Vec onRay = rayOrigin.add(rayDirUnit.scale(t));
            u = Math.max(0.0, Math.min(1.0, dot(onRay.subtract(segStart), segDelta) / c));
            Vec onSeg = segStart.add(segDelta.scale(u));
            t = Math.max(0.0, Math.min(maxRayT, dot(onSeg.subtract(rayOrigin), rayDirUnit)));
        }
        Vec pRay = rayOrigin.add(rayDirUnit.scale(t));
        Vec pSeg = segStart.add(segDelta.scale(u));
        return new ClosestRaySeg(t, u, pRay.subtract(pSeg).length());
    }

    private static double dot(Vec a, Vec b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }
}
