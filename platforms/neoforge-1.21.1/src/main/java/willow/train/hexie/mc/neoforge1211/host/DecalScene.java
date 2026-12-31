package willow.train.hexie.mc.neoforge1211.host;

import dev.hexie.renderer.Pose;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.DecalBatch;
import willow.train.hexie.animation.emitter.MovingPartRay;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.DecalFragment;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.protocol.DecalPlacement;
import willow.train.hexie.custom.sticker.DecalDoor;
import willow.train.hexie.custom.sticker.DecalMeshes;
import willow.train.hexie.custom.sticker.DecalProjection;
import willow.train.hexie.custom.sticker.DecalProjection.Owner;
import willow.train.hexie.custom.sticker.DecalProjection.Plane;
import willow.train.hexie.custom.sticker.DecalWindows;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockType;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.mc.neoforge1211.render.ProjectionTextures;
import willow.train.hexie.mc.neoforge1211.render.WindowModelParts;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.ModelPartRef;

/** One exposure. All targets use the same world-space ray, projection plane and occlusion pass. */
public final class DecalScene {
    private static final Cell ORIGIN = new Cell(0, 0, 0);
    private static final Vec UP = new Vec(0, 1, 0), NORTH = new Vec(0, 0, -1);
    private static final double REACH = ClientRayPicker.REACH;
    private final ClientLevel level;
    private final HexieV3NeoForgeRenderConsumer renderer;
    private final ProjectionTextures textures;
    private final SurfaceRay ray;
    private final float partial;
    private final List<Space> spaces = new ArrayList<>();
    private final Map<Owner, Space> owners = new HashMap<>();
    private double closest = REACH;
    private Space aimed;
    private Cell aimedBlock;
    private Vec normal;
    private DecalProjection projection;
    private Plane plane;
    private boolean filterSurfaces = true;
    private final ProjectionIndex index;
    private boolean animated;

    boolean animated() { return animated || spaces.size() > 1; }

    record Piece(DecalPlacement.Piece data, Mat4 toWorld) {}
    record Exposure(Plane plane, List<Piece> pieces) {}

    /** Shared texture masks and mesh ranges for one editor scene, including all copies in an array.
     * Each exposure has independent geometry and depth tests in the original carriage coordinates. */
    public static final class CarriageProjector {
        private final ClientLevel level;
        private final HexieV3NeoForgeRenderConsumer renderer;
        private final UUID carriage;
        private final Set<Cell> owners;
        private final ProjectionTextures textures;
        private final ProjectionIndex index = new ProjectionIndex();

        public CarriageProjector(ClientLevel level, HexieV3NeoForgeRenderConsumer renderer,
                                 UUID carriage, Set<Cell> owners) {
            this.level = level;
            this.renderer = renderer;
            this.carriage = carriage;
            this.owners = carriage == null ? Set.copyOf(owners) : Set.of();
            this.textures = new ProjectionTextures(renderer);
        }

        public List<DecalPlacement.Piece> project(Plane plane) {
            textures.begin();
            var scene = new DecalScene(this, plane);
            return scene.expose().pieces.stream().map(Piece::data).toList();
        }
    }

    private DecalScene(CarriageProjector editor, Plane plane) {
        this.level = editor.level;
        this.renderer = editor.renderer;
        this.textures = editor.textures;
        this.index = editor.index;
        this.ray = new SurfaceRay(plane.center(), plane.normal().scale(-1));
        this.partial = 1;
        this.plane = plane;
        this.normal = plane.normal();
        var space = new Space(editor.carriage, SableCompatHooks.WORLD_FRAME, Mat4.IDENTITY);
        space.editorCells = editor.owners;
        spaces.add(space);
    }

    DecalScene(ClientLevel level, HexieV3NeoForgeRenderConsumer renderer, ProjectionTextures textures, ProjectionIndex index,
               SurfaceRay ray, float partial, double extent) {
        this(level, renderer, textures, index, ray, partial, extent, REACH);
    }

    DecalScene(ClientLevel level, HexieV3NeoForgeRenderConsumer renderer, ProjectionTextures textures, ProjectionIndex index,
               SurfaceRay ray, float partial, double extent, double reach) {
        this.level = level;
        this.renderer = renderer;
        this.textures = textures;
        this.index = index;
        this.ray = ray;
        this.partial = partial;
        this.closest = reach;
        textures.begin();
        spaces.add(new Space(null, SableCompatHooks.WORLD_FRAME, Mat4.IDENTITY));
        var from = NeoForgeRayPickBridge.toVec3(ray.origin());
        var to = NeoForgeRayPickBridge.toVec3(ray.origin().add(ray.direction().scale(reach)));
        SableCompatHooks.collectIntersectingPlots(level, from, to, extent + 2, partial, frame -> {
            var origin = BlockPos.containing(frame.toStorage(from));
            Mat4 transform = frame.poseAt(origin).toMat4().translated(-origin.getX(), -origin.getY(), -origin.getZ());
            spaces.add(new Space(null, frame, transform));
        });
        for (var car : NeoForgeConsistClientBridge.allCurrentPoses()) {
            var p = car.bodyPose().position();
            UUID id = car.carriageId();
            double range = reach + extent + NeoForgeConsistClientBridge.carriageRadius(id) + 2;
            if (new Vec(p.x(), p.y(), p.z()).subtract(ray.origin()).lengthSquared() > range * range) continue;
            var pose = NeoForgeConsistClientBridge.interpolatedRenderPose(id, partial).orElse(null);
            if (pose != null) spaces.add(new Space(id, null, pose.toMat4()));
        }
    }

    Plane aim(DecalParams image, DecalProjection.Range range, boolean filterSurfaces) {
        this.filterSurfaces = filterSurfaces;
        scanRay();
        if (aimed == null) return null;
        Vec point = ray.origin().add(ray.direction().scale(closest));
        var matrix = aimed.toWorld;
        Vec up = matrix.transformNormal(UP);
        Vec north = matrix.transformNormal(NORTH);
        if (normal.dot(up) < -.99) north = north.scale(-1);
        plane = Plane.at(point, normal, up, north, null,
                image.width(), image.height(), image.rotationDegrees(), range);
        return plane;
    }

    private void scanRay() {
        var half = ray.direction().scale(closest / 2);
        var box = new Box(ray.origin().add(half), abs(half));
        for (var space : spaces) space.scan(box);
    }

    /** Only the nearest visible triangle may support the shelf. A moving part, train,
     * existing furniture or the top of a panel still occludes a wall behind it. */
    BlockHitResult rackSurface(HitResult nativeHit) {
        scanRay();
        if (aimed == null || aimed.car != null || aimedBlock == null) return null;
        var owner = NeoForgeLevelBlockSpace.toBlockPos(aimedBlock);
        var state = level.getBlockState(owner);
        if (state.canBeReplaced() || state.getBlock() instanceof FreePlaceBlockType
                || WindowModelParts.supports(state)) return null;
        var n = aimed.inverse.transformNormal(normal);
        // The 25G eave has 45-degree bevels. Resolve ties toward the side on both
        // handed versions instead of depending on Direction's vertical-first order.
        if (Math.max(Math.abs(n.x()), Math.abs(n.z())) + 1e-6 < Math.abs(n.y())) return null;
        var side = Direction.getNearest(n.x(), 0, n.z());
        // Preserve the original block layer normal to the face: a thin wall can sit
        // outside its cell. Along the wall, prefer the actual multi-block member.
        var local = aimed.inverse.transformPosition(ray.origin().add(ray.direction().scale(closest)));
        var member = BlockPos.containing(side.getStepX() == 0 ? local.x() : owner.getX(), local.y(),
                side.getStepZ() == 0 ? local.z() : owner.getZ());
        var support = samePart(member, owner) ? member : owner;
        // Entity and non-rendered block outlines are absent from the decal mesh scan.
        // A larger outline of this same wall must not replace the real contact point.
        if (nativeHit != null && nativeHit.getType() != HitResult.Type.MISS) {
            var point = SableCompatHooks.renderHit(level, nativeHit, partial);
            if (point.distanceTo(NeoForgeRayPickBridge.toVec3(ray.origin())) + 1e-4 < closest
                    && (!(nativeHit instanceof BlockHitResult block) || !samePart(block.getBlockPos(), owner)))
                return null;
        }
        return new BlockHitResult(NeoForgeRayPickBridge.toVec3(local), side, support, false);
    }

    private boolean samePart(BlockPos candidate, BlockPos owner) {
        if (owner.equals(candidate)) return true;
        var root = PartStructures.resolve(level, candidate);
        return root != null && owner.equals(root.pos());
    }

    Exposure expose() {
        if (plane == null) return null;
        projection = new DecalProjection(plane);
        Box box = new Box(plane.volumeCenter(), plane.extent());
        for (var space : spaces) space.scan(box);
        List<Piece> pieces = new ArrayList<>();
        projection.bake().forEach((owner, mesh) -> {
            Space space = owners.get(owner);
            Mat4 world = owner.toLocal().invertAffine();
            Face facing = facing(space.inverse.transformNormal(normal));
            for (var visible : space.windows().visible(mesh, space.inverse.mul(world))) {
                pieces.add(new Piece(new DecalPlacement.Piece(owner.carriage(), owner.cell(), facing,
                        owner.partKey(), visible), world));
            }
        });
        return new Exposure(plane, List.copyOf(pieces));
    }

    private record BrushHit(UUID placement, long layer, double distance) {}

    UUID brush() {
        var hits = new ArrayList<BrushHit>();
        double limit = REACH;
        double layerRange = 0;
        for (var space : spaces) {
            var base = space.inverse == Mat4.IDENTITY ? ray : new SurfaceRay(
                    space.inverse.transformPosition(ray.origin()), space.inverse.transformDirection(ray.direction()));
            for (var entry : space.decals(base)) {
                if (entry.fragment() == null) continue;
                Cell c = entry.anchorCell();
                if (space.car == null && !space.contains(NeoForgeLevelBlockSpace.toBlockPos(c))) continue;
                Mat4 transform = null;
                String key = entry.fragment().partKey();
                if (DecalDoor.HINGE.equals(key) || key.startsWith(DecalBatch.WINDOW_PART)) {
                    var pose = DecalDoor.HINGE.equals(key) ? DecalDoor.pose(c, space.state(c))
                            : WindowModelParts.pose(c, space.state(c), key);
                    if (pose == null) continue;
                    transform = pose.toMat4();
                } else if (entry.fragment().moving()) {
                    var frame = DecalBatch.find(space::visit, c, entry.fragment().partKey());
                    if (frame == null) continue;
                    transform = MovingPartRay.interpolated(frame, partial).toMat4();
                }
                var mesh = entry.fragment().mesh();
                SurfaceRay localRay;
                if (transform == null) {
                    localRay = new SurfaceRay(base.origin().subtract(new Vec(c.x(), c.y(), c.z())), base.direction());
                } else {
                    Mat4 local = transform.invertAffine();
                    localRay = new SurfaceRay(local.transformPosition(base.origin()), local.transformDirection(base.direction()));
                }
                DecalMeshes.PixelTest pixel = (u, v) -> ProjectionTextures.visiblePixel(entry.decal().imageHash(), u, v);
                double distance = DecalMeshes.hit(localRay, mesh, limit, pixel);
                if (!Double.isFinite(distance)) continue;
                if (transform == null) transform = Mat4.translation(c.x(), c.y(), c.z());
                for (var visible : space.windows().visible(mesh, transform)) {
                    if (visible != mesh) distance = DecalMeshes.hit(localRay, visible, limit, pixel);
                    if (!Double.isFinite(distance)) continue;
                    if (hits.isEmpty()) {
                        // Only scan the real scene once a visible PNG pixel survives window clipping.
                        scanRay();
                        double incidence = normal == null ? 1 : Math.max(1e-6, Math.abs(normal.dot(ray.direction())));
                        // Different projector directions lift the same surface by up to BIAS
                        // along its normal. Allow for the tinted block overlay and fixed-point rounding.
                        double tolerance = DecalProjection.TINT_LAYER_OFFSET + .0001;
                        layerRange = (DecalProjection.BIAS + tolerance) / incidence;
                        limit = Math.min(limit, closest + .006);
                    }
                    hits.add(new BrushHit(entry.fragment().placementId(), entry.fragment().drawLayer(), distance));
                    limit = Math.min(limit, distance + layerRange);
                }
            }
        }
        // Anchor the band to the nearest hit, never to a running layer winner. Otherwise a chain
        // of almost coplanar surfaces could select a hidden picture depending on iteration order.
        BrushHit top = null;
        for (var hit : hits) {
            if (hit.distance > limit) continue;
            if (top == null || hit.layer > top.layer || hit.layer == top.layer && hit.distance < top.distance) {
                top = hit;
            }
        }
        return top == null ? null : top.placement;
    }

    private final class Space {
        final UUID car;
        final SableCompatHooks.Frame frame;
        final Mat4 toWorld, inverse;
        private List<StickerEntry> stickers;
        private DecalWindows windows;
        private Box area;
        private ProjectionIndex.Footprint footprint;
        private Map<Cell, BlockStateData> hullCells;
        private Set<Cell> editorCells;

        Space(UUID car, SableCompatHooks.Frame frame, Mat4 toWorld) {
            this.car = car;
            this.frame = frame;
            this.toWorld = toWorld;
            this.inverse = toWorld == Mat4.IDENTITY ? toWorld : toWorld.invertAffine();
        }

        private List<StickerEntry> attachments() {
            if (stickers != null) return stickers;
            stickers = new ArrayList<>();
            var msg = NeoForgeConsistClientBridge.attachmentsFor(car).orElse(null);
            if (msg != null) for (var att : msg.attachments()) {
                if (att.data().payload() instanceof StickerAttachmentPayload p
                        && (p.fragment() != null || p.kind() == StickerAttachmentPayload.Kind.WINDOW)) {
                    stickers.add(StickerEntry.fromAttachmentPayload(p).withAnchorCell(att.anchorCell()));
                }
            }
            return stickers;
        }

        List<StickerEntry> decals(SurfaceRay base) {
            if (car != null) return attachments();
            Vec from = base.origin(), to = from.add(base.direction().scale(REACH));
            // Include the same overhanging model roots considered by scanBlocks.
            int margin = 24;
            return StickerClientController.controller().index().fragmentsInChunks(
                    (int) Math.floor(Math.min(from.x(), to.x()) - margin) >> 4,
                    (int) Math.floor(Math.min(from.z(), to.z()) - margin) >> 4,
                    (int) Math.floor(Math.max(from.x(), to.x()) + margin) >> 4,
                    (int) Math.floor(Math.max(from.z(), to.z()) + margin) >> 4);
        }

        DecalWindows windows() {
            if (windows == null) windows = new DecalWindows(car == null
                    ? StickerClientController.visibleWindows() : attachments());
            return windows;
        }

        BlockStateData state(Cell cell) {
            return car == null ? BlockStateCodec.toData(level.getBlockState(NeoForgeLevelBlockSpace.toBlockPos(cell)),
                    java.util.Optional.empty()) : NeoForgeConsistClientBridge.clientBody(car)
                    .map(body -> body.cells().get(cell)).orElse(null);
        }

        void visit(Cell cell, CarriageDynamicVisualEmitter.PartVisitor sink) {
            if (car == null) NeoForgeWorldRenderBridge.visitMovingParts(cell, sink);
            else NeoForgeConsistClientBridge.visitMovingParts(car, cell, sink);
        }

        boolean contains(BlockPos pos) {
            return frame == SableCompatHooks.WORLD_FRAME ? !SableCompatHooks.contains(level, pos) : frame.contains(pos);
        }

        void scan(Box world) {
            area = world.transform(inverse);
            footprint = projection == null ? null : new ProjectionIndex.Footprint(plane, toWorld);
            if (car == null) scanBlocks();
            else scanCarriage();
        }

        private boolean nearPart(Cell cell, int margin) {
            int x = cell.x(), y = cell.y(), z = cell.z();
            return footprint == null ? area.near(x, y, z, margin)
                    : !footprint.outside(x-margin, y-margin, z-margin, x+1+margin, y+1+margin, z+1+margin);
        }

        private void scanCarriage() {
            var body = NeoForgeConsistClientBridge.clientBody(car).orElse(null);
            if (body == null) return;
            hullCells = body.cells();
            renderer.visitCarriageHull(car, this::hull);
            for (var cell : NeoForgeConsistClientBridge.animatedCells(car)) {
                if (!nearPart(cell, 24)) continue;
                var b = body.cells().get(cell);
                if (b == null || !nearPart(cell, 9)
                        && !"model_workbench".equals(b.blockId().path())) continue;
                moving(cell);
            }
        }

        private void hull(RendererBackend.Section section) {
            // Only a moving sash needs a cell on an assembled hull. All rigid surfaces share @body.
            if (section.sharedInstances().isEmpty()) {
                mesh(ORIGIN, DecalFragment.CARRIAGE_BODY, Mat4.IDENTITY, Mat4.IDENTITY, section.compiled());
            } else for (var instance : section.sharedInstances()) {
                Mat4 pose = matrix(instance.localPose());
                mesh(ORIGIN, DecalFragment.CARRIAGE_BODY, Mat4.IDENTITY, pose, instance.mesh());
            }
        }

        private void scanBlocks() {
            Vec center = area.center, radius = area.extent;
            if (radius.x() + radius.y() + radius.z() > 80) return;
            var min = BlockPos.containing(center.x()-radius.x()-1, center.y()-radius.y()-1, center.z()-radius.z()-1);
            var max = BlockPos.containing(center.x()+radius.x()+1, center.y()+radius.y()+1, center.z()+radius.z()+1);
            Set<BlockPos> visited = new HashSet<>();
            LevelChunk chunk = null;
            int chunkX = Integer.MIN_VALUE, chunkZ = Integer.MIN_VALUE;
            for (var pos : BlockPos.betweenClosed(min, max)) {
                int x = pos.getX() >> 4, z = pos.getZ() >> 4;
                if (x != chunkX || z != chunkZ) {
                    chunkX = x;
                    chunkZ = z;
                    chunk = level.getChunkSource().getChunkNow(x, z);
                }
                if (chunk == null) continue;
                var state = chunk.getBlockState(pos);
                if (state.isAir() || !contains(pos)) continue;
                BlockPos stable = pos.immutable();
                if (visited.add(stable)) block(stable, state);
                var root = PartStructures.resolve(level, stable, state);
                if (root != null && root.pos() != null && visited.add(root.pos())) block(root.pos(), root.state());
            }
            for (int x = (min.getX() >> 4) - 1; x <= (max.getX() >> 4) + 1; x++) {
                for (int z = (min.getZ() >> 4) - 1; z <= (max.getZ() >> 4) + 1; z++) {
                    if (!level.getChunkSource().hasChunk(x, z)) continue;
                    NeoForgeWorldRenderBridge.collectOverhangingOwners(x, z, pos -> {
                        if (visited.contains(pos) || !area.near(pos.getX(), pos.getY(), pos.getZ(), 16) || !contains(pos)) return;
                        var visual = NeoForgeWorldRenderBridge.visualCell(pos);
                        if (!area.near(pos.getX(), pos.getY(), pos.getZ(), 6)
                                && (visual == null || !"model_workbench".equals(visual.state().blockId().path()))) return;
                        visited.add(pos);
                        block(pos, level.getBlockState(pos));
                    });
                }
            }
        }

        private void block(BlockPos pos, BlockState state) {
            if (state == null || state.isAir()) return;
            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            if (editorCells != null && !editorCells.contains(cell)) return;
            Mat4 at = Mat4.translation(cell.x(), cell.y(), cell.z());
            if (StickerClientController.isWorldStickerSurface(state)) {
                var door = state.getBlock() instanceof DoorBlock ? DecalDoor.pose(cell, state(cell)) : null;
                mesh(cell, door == null ? "" : DecalDoor.HINGE, door == null ? at : door.toMat4(),
                        at, renderer.compiler().resolveWorldBlockMesh(level, pos, state), state);
            }
            var visual = NeoForgeWorldRenderBridge.visualCell(pos);
            if (visual == null) return;
            var raw = visual.state();
            String path = raw.blockId().path();
            if ("model_workbench".equals(path) || CarriageDynamicVisualEmitter.isFreePlaceBlock(raw)) {
                var stationary = NeoForgeWorldRenderBridge.stationaryFrame(cell, path);
                if (stationary != null) parts(cell, "", at, stationary.currentPose().toMat4(), stationary.parts());
            }
            if (CarriageDynamicVisualEmitter.supportsPassengerDoorFrame(path)
                    && !"upper".equals(raw.properties().get("half"))) {
                var facing = willow.train.hexie.base.space.BlockStateData.parseHorizontalFace(raw.propertyOrDefault("facing","north"));
                boolean left = !"right".equals(raw.properties().get("hinge"));
                boolean has = raw.payloadAs(DoorCellData.class).map(DoorCellData::passengerFrame).orElse(true);
                parts(cell, "", at, at, CarriageDynamicVisualEmitter.emitDoorFrameParts(path, facing, left, has));
            }
            moving(cell);
        }

        private void moving(Cell cell) {
            visit(cell, (channel, slot, frame) -> {
                animated = true;
                Mat4 pose = MovingPartRay.interpolated(frame, partial).toMat4();
                var door = "door".equals(channel) && car != null ? DecalDoor.pose(cell, state(cell)) : null;
                if (door != null) {
                    parts(cell, DecalDoor.HINGE, door.toMat4(), pose, frame.parts());
                } else if ("wb_static".equals(channel)) {
                    if (car != null) parts(ORIGIN, DecalFragment.CARRIAGE_BODY, Mat4.IDENTITY, pose, frame.parts());
                    else parts(cell, "", Mat4.translation(cell.x(), cell.y(), cell.z()), pose, frame.parts());
                } else {
                    parts(cell, DecalBatch.partKey(channel, slot), pose, pose, frame.parts());
                }
            });
        }

        private void parts(Cell cell, String key, Mat4 owner, Mat4 base, List<ModelPartRef> models) {
            for (var part : models) {
                var mesh = renderer.compiler().resolvePartMesh(part.geometryId(), part.materialId());
                mesh(cell, key, owner, base.mul(part.localPose().toMat4()), mesh);
            }
        }

        private void mesh(Cell cell, String key, Mat4 anchor, Mat4 pose, CompiledMesh mesh) {
            mesh(cell, key, anchor, pose, mesh, null);
        }

        private Owner createOwner(Cell cell, String key, Mat4 frame) {
            var owner = new Owner(car, cell, key, frame.invertAffine().mul(inverse));
            owners.put(owner, this);
            return owner;
        }

        private WindowModelParts windowParts(Cell cell) {
            var raw = hullCells.get(cell);
            if (raw == null || !raw.properties().containsKey("open") || !raw.blockId().path().contains("window")) return null;
            var state = BlockStateCodec.resolve(raw);
            return state != null && WindowModelParts.supports(state) ? renderer.compiler().windowParts(state) : null;
        }

        private void mesh(Cell cell, String key, Mat4 anchor, Mat4 pose, CompiledMesh mesh, BlockState block) {
            if (mesh == null || mesh.isEmpty()) return;
            var bounds = mesh.bounds().orElse(null);
            if (bounds == null || projection == null && !area.intersects(bounds, pose)) return;
            Mat4 matrix = toWorld == Mat4.IDENTITY ? pose : toWorld.mul(pose);
            ProjectionIndex.Region local = null;
            if (projection != null) {
                local = pose == Mat4.IDENTITY ? footprint : new ProjectionIndex.Footprint(plane, matrix);
                var lo = bounds.low();
                var hi = bounds.high();
                if (local.outside(lo.x(), lo.y(), lo.z(), hi.x(), hi.y(), hi.z())) return;
            }
            double determinant = matrix.determinant3x3();
            if (Math.abs(determinant) < 1e-12) return;
            boolean flip = determinant < 0;
            var runs = index.ranges(mesh);
            if (runs != null && local == null) local = area.transform(pose.invertAffine());
            var triangles = mesh.triangles();
            Owner owner = null;
            boolean hull = projection != null && car != null && DecalFragment.CARRIAGE_BODY.equals(key);
            Cell windowCell = cell;
            WindowModelParts window = null;
            if (projection != null && block != null && WindowModelParts.supports(block)) {
                window = renderer.compiler().windowParts(block);
            } else if (hull && pose != Mat4.IDENTITY) {
                Vec at = pose.extractTranslation();
                windowCell = new Cell((int) Math.round(at.x()), (int) Math.round(at.y()), (int) Math.round(at.z()));
                window = windowParts(windowCell);
            }
            Map<WindowModelParts.Part, Owner> sashes = null;
            dev.hexie.renderer.StructureRevision.Cell previous = null;
            for (int i = 0; i < triangles.size();) {
                if (runs != null) {
                    int skip = runs.skip(i, local);
                    if (skip != 0) {
                        i += skip;
                        continue;
                    }
                }
                var tri = triangles.get(i++);
                if (runs != null && local.outside(tri)) continue;
                if (tri.materialId().startsWith("decal:")) continue;
                Vec a = matrix.transformPosition(vec(tri.a().pos()));
                Vec b = matrix.transformPosition(vec((flip ? tri.c() : tri.b()).pos()));
                Vec c = matrix.transformPosition(vec((flip ? tri.b() : tri.c()).pos()));
                if (projection == null) {
                    var hit = ray.hit(a, b, c, closest);
                    if (hit == null) continue;
                    if (filterSurfaces && !textures.opaqueAt(tri, flip, hit.b(), hit.c())) continue;
                    Vec n = b.subtract(a).cross(c.subtract(a));
                    if (n.lengthSquared() < 1e-20) continue;
                    normal = n.scale(1 / n.length());
                    closest = hit.distance();
                    aimed = this;
                    aimedBlock = block != null && key.isEmpty() ? cell : null;
                } else {
                    // Shared instances are already block-local. A compiled section instead tags
                    // its triangles with the source cell and stores positions in carriage space.
                    var source = hull && pose == Mat4.IDENTITY ? tri.sourceCell() : null;
                    if (source != previous) {
                        previous = source;
                        windowCell = source == null ? ORIGIN : new Cell(source.x(), source.y(), source.z());
                        window = source == null ? null : windowParts(windowCell);
                        sashes = null;
                    }
                    var part = window == null ? null : source == null ? window.find(tri, 0, 0, 0)
                            : window.find(tri, source.x(), source.y(), source.z());
                    Owner target;
                    if (part != null) {
                        if (sashes == null) sashes = new HashMap<>();
                        target = sashes.get(part);
                        if (target == null) {
                            target = createOwner(windowCell, part.key(), part.at(windowCell));
                            sashes.put(part, target);
                        }
                    } else {
                        if (owner == null) owner = createOwner(cell, key, anchor);
                        target = owner;
                    }
                    if (filterSurfaces) {
                        var surface = textures.surface(tri, flip);
                        projection.add(target, a, b, c, surface, ProjectionTextures.layer(tri, surface));
                    } else {
                        projection.add(target, a, b, c);
                    }
                }
            }
        }
    }

    private record Box(Vec center, Vec extent) implements ProjectionIndex.Region {
        @Override
        public boolean outside(double x0, double y0, double z0, double x1, double y1, double z1) {
            return x0 > center.x()+extent.x()+1e-7 || x1 < center.x()-extent.x()-1e-7
                    || y0 > center.y()+extent.y()+1e-7 || y1 < center.y()-extent.y()-1e-7
                    || z0 > center.z()+extent.z()+1e-7 || z1 < center.z()-extent.z()-1e-7;
        }

        Box transform(Mat4 m) {
            return m == Mat4.IDENTITY ? this : new Box(m.transformPosition(center), extent(m, extent));
        }

        boolean near(int x, int y, int z, double margin) {
            return Math.abs(x + .5 - center.x()) <= extent.x() + margin
                    && Math.abs(y + .5 - center.y()) <= extent.y() + margin
                    && Math.abs(z + .5 - center.z()) <= extent.z() + margin;
        }

        boolean intersects(dev.hexie.renderer.Bounds bounds, Mat4 matrix) {
            Vec min = vec(bounds.low()), max = vec(bounds.high());
            Vec middle = matrix.transformPosition(min.add(max).scale(.5));
            Vec half = extent(matrix, max.subtract(min).scale(.5));
            return Math.abs(middle.x() - center.x()) <= half.x() + extent.x() + 1e-7
                    && Math.abs(middle.y() - center.y()) <= half.y() + extent.y() + 1e-7
                    && Math.abs(middle.z() - center.z()) <= half.z() + extent.z() + 1e-7;
        }

        private static Vec extent(Mat4 m, Vec v) {
            return new Vec(extent(m, v, 0), extent(m, v, 1), extent(m, v, 2));
        }

        private static double extent(Mat4 m, Vec v, int axis) {
            return Math.abs(m.get(axis, 0)) * v.x() + Math.abs(m.get(axis, 1)) * v.y()
                    + Math.abs(m.get(axis, 2)) * v.z();
        }
    }

    private static Vec abs(Vec v) { return new Vec(Math.abs(v.x()), Math.abs(v.y()), Math.abs(v.z())); }
    private static Vec vec(dev.hexie.renderer.Vec v) { return new Vec(v.x(), v.y(), v.z()); }

    private static Mat4 matrix(Pose pose) {
        if (pose == Pose.IDENTITY) return Mat4.IDENTITY;
        var m = pose.toLinearMatrix();
        var t = pose.translation();
        return Mat4.fromAffineRows(m.c00(), m.c01(), m.c02(), t.x(),
                m.c10(), m.c11(), m.c12(), t.y(), m.c20(), m.c21(), m.c22(), t.z());
    }

    private static Face facing(Vec n) {
        return NeoForgeLevelBlockSpace.toFace(net.minecraft.core.Direction.getNearest(n.x(), n.y(), n.z()));
    }
}
