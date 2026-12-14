package willow.train.hexie.mc.neoforge1211.host;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.carrier.DeployAndPickupService;
import willow.train.hexie.builder.carrier.DeploymentGhost;
import willow.train.hexie.builder.carrier.DeploymentRoute;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.flow.PrefabCarriageArchiveBuilder;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.builder.BuilderNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.builder.HarmonyMediaItem;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.flow.CrhBlueprintFlowAdapter;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.graph.TrackRoute;

/** One held medium. Only the server picks a rail, and only the client owns this detached visual tree. */
final class MediaDeployPreview {
    private static long nextSession;

    record Key(AssetHash hash, ResourceLocation prefab, boolean offhand) {
        static Key of(HarmonyMediaItem item, ItemStack held, boolean offhand) {
            AssetHash hash = item.readRef(held).archiveHash();
            return new Key(hash, hash == null ? CarriageFlowPrefabBridge.prefabSchematicId(held) : null,
                    offhand);
        }
    }

    private record Aim(long key, TrackRoute route, double distance) {}
    private record Placement(Aim aim, Solution solution) {}

    final Key key;
    private long session = ++nextSession;
    private boolean reversed;
    private final SyncClientCache<Void> bodies = new SyncClientCache<>();
    private final ConsistVisualOrchestrator visuals;
    private CompletableFuture<DeploymentGhost> loading;
    private CompletableFuture<Placement> solving;
    private DeploymentGhost ghost;
    private Vec3 eye, look;
    private long nextDownload, nextRefresh, lastReply, assetGeneration;
    private final ByteArrayOutputStream response = new ByteArrayOutputStream();
    private final ArcLengthTable.Cache tables = new ArcLengthTable.Cache(2048);
    private TrackRoute route;
    private long routeKey;
    private Aim aim;
    private Placement shown;
    private List<ActionGroupFrame> groups = List.of();

    MediaDeployPreview(Key key, HexieV3NeoForgeRenderConsumer renderer,
                       CarriageDynamicVisualEmitter.AssetAvailability assets,
                       CarriageDynamicVisualEmitter.MountedDisplayLayoutLookup layouts) {
        this.key = key;
        visuals = new ConsistVisualOrchestrator(bodies, renderer.blockLightInspector(),
                CarriageDynamicVisualEmitter.RainProbe.NEVER, CarriageDynamicVisualEmitter.HandleLookup.NEUTRAL,
                assets, layouts, renderer.partTriangleSource());
    }

    private DeploymentGhost load(Path file) {
        try {
            CrhArchive archive;
            if (file != null) {
                archive = CrhArchiveCodec.decode(file);
            } else {
                var id = key.prefab();
                var root = CarriageFlowPrefabBridge.validateCompressedSchematic(id,
                        CarriageFlowPrefabBridge.readBundledPrefabBytes(id));
                var cells = CarriageFlowPrefabBridge.parseStructureCells(root, id);
                try (var assets = new ContentAssetStore(null)) {
                    archive = PrefabCarriageArchiveBuilder.buildArchive(id.toString(), cells, BogeyTuning.DEFAULT_HEIGHT,
                            assets, HexieCore.bogeys(), HexieCore.couplers());
                }
            }
            var train = DeployAndPickupService.preparePreview(archive, HexieCore.archives(),
                    HexieCore.bogeys(), HexieCore.couplers());
            CrhBlueprintFlowAdapter.seedEmbeddedAssets(archive);
            return new DeploymentGhost(train, bodies, visuals);
        } catch (IOException e) {
            throw new CompletionException(e);
        }
    }

    void tick(Player player, long tick, boolean flipped) {
        if (flipped != reversed) {
            reversed = flipped;
            session = ++nextSession;
            hide(tick);
            aim = null;
            nextRefresh = 0;
            solving = null;
        }
        if (ghost == null && loading == null) {
            if (key.hash() == null && key.prefab() == null) return;
            Path file = key.hash() == null ? null : BuilderNetworkHandlers.cachedDeployArchive(key.hash());
            if (key.hash() != null && file == null) {
                if (tick >= nextDownload) {
                    BuilderNetworkHandlers.requestDeployArchive(key.offhand());
                    nextDownload = tick + 40;
                }
                return;
            }
            loading = CompletableFuture.supplyAsync(() -> load(file));
            loading.whenComplete((v, ex) -> {
                if (ex instanceof CompletionException) HexieNeoForgeMod.LOGGER.warn("Failed to read held train", ex);
            });
        }
        if (ghost == null) {
            if (!loading.isDone() || loading.isCompletedExceptionally()) return;
            ghost = loading.join();
            loading = null;
        }
        if (tick >= nextRefresh || !player.getEyePosition().equals(eye) || !player.getLookAngle().equals(look)) {
            eye = player.getEyePosition();
            look = player.getLookAngle();
            nextRefresh = tick + 10;
            BuilderNetworkHandlers.requestDeployRoute(session, key.offhand(), reversed,
                    TrainSimulationWorld.requiredRouteLookahead(ghost.topology()), routeKey);
        }
        if (aim == null || player.tickCount - lastReply > 40) {
            solving = null;
            hide(tick);
            return;
        }
        if (solving != null && solving.isDone()) {
            var result = solving.join();
            solving = null;
            if (result.aim().key() == aim.key()) draw(result, tick);
        }
        solveIfNeeded();
        if (shown != null && assetGeneration != CustomClientAssetCache.generation()) {
            visuals.markAllTrainsDirty();
            draw(shown, tick);
        }
    }

    private void solveIfNeeded() {
        if (solving == null && (shown == null || !aim.equals(shown.aim()))) {
            Aim target = aim;
            solving = CompletableFuture.supplyAsync(() -> {
                try {
                    return new Placement(target, TrainSimulationWorld.solveDeployment(
                            ghost.topology(), target.route(), target.distance()));
                } catch (RuntimeException invalid) {
                    HexieNeoForgeMod.LOGGER.debug("Track cannot accommodate the preview", invalid);
                    return new Placement(target, null);
                }
            });
        }
    }

    void receive(byte[] packet) {
        var in = ByteBuffer.wrap(packet);
        if (in.remaining() < 8 || in.getLong() != session) return;
        if (!in.hasRemaining()) {
            aim = null;
            if (solving != null) solving.cancel(false);
            solving = null;
            return;
        }
        if (in.remaining() < 8) return;
        int offset = in.getInt(), size = in.getInt();
        if (offset == 0) response.reset();
        if (offset != response.size() || size < 16 || size > 64 * 1024 * 1024 || in.remaining() > size - offset) return;
        response.write(packet, in.position(), in.remaining());
        if (response.size() != size) return;
        try (var data = new DataInputStream(new ByteArrayInputStream(response.toByteArray()))) {
            long id = data.readLong();
            double distance = data.readDouble();
            if (id != routeKey || route == null) {
                if (data.available() == 0) {
                    // An earlier request still advertised a route that has since been replaced.
                    routeKey = 0;
                    nextRefresh = 0;
                    return;
                }
                route = DeploymentRoute.read(data, tables);
                routeKey = id;
            }
            if (!Double.isFinite(distance)) return;
            aim = new Aim(id, route, distance);
            // Start between ticks and keep displaying the last pose until its replacement is ready.
            solveIfNeeded();
            var player = net.minecraft.client.Minecraft.getInstance().player;
            if (player != null) lastReply = player.tickCount;
        } catch (IOException | RuntimeException invalid) {
            aim = null;
            routeKey = 0;
            HexieNeoForgeMod.LOGGER.debug("Invalid deployment route", invalid);
        }
    }

    private void draw(Placement placement, long tick) {
        shown = placement;
        assetGeneration = CustomClientAssetCache.generation();
        var target = placement.aim();
        var next = ghost.render(target.route(), target.distance(), placement.solution(), reversed, tick);
        HexieCore.renderer().submit(next);
        groups = next.groups();
    }

    private void hide(long tick) {
        if (shown == null) return;
        var out = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tick, 1);
        for (var group : groups) out.removeGroup(group.groupId());
        out.addGizmoOverlay(new GizmoOverlaySubmission(DeploymentGhost.CHANNEL, ActionGroupFrame.ROOT_PARENT,
                RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(out.build());
        shown = null;
        groups = List.of();
    }

    void close(long tick) {
        hide(tick);
        if (loading != null) loading.cancel(false);
        if (solving != null) solving.cancel(false);
    }
}
