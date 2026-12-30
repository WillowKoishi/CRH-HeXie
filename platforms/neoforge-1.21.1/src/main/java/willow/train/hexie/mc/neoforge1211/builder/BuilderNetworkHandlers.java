package willow.train.hexie.mc.neoforge1211.builder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.asset.HxmbHeader;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.DeploymentRoute;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.builder.BuilderMessages.Menu;
import willow.train.hexie.mc.neoforge1211.builder.BuilderMessages.Offset;
import willow.train.hexie.mc.neoforge1211.builder.BuilderMessages.Settings;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.builder.BlueprintTransfer.Header;
import willow.train.hexie.mc.neoforge1211.builder.BlueprintTransfer.Incoming;
import willow.train.hexie.mc.neoforge1211.builder.BlueprintTransfer.Mode;
import willow.train.hexie.mc.neoforge1211.builder.BlueprintTransfer.Outgoing;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Pure-V3 API-1 network handlers for Z6 Builder ({@link McIntosh128KMenu} bidirectional chunked
 * {@code .crh} transfer, server blueprint preview fetch, CarriageFlow block picking, media
 * appearance editing, plus {@link AssemblyBenchMenu} capture bounds / floor height / pack &amp;
 * eject controls).
 *
 * <p>Checks the active menu, interaction distance and spectator state before staging
 * an upload or listing blueprints. A transfer survives chunk unloads and ends on logout,
 * disconnect or server shutdown. Items carry only the reference and summary metadata.
 */
public final class BuilderNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Builder-Net");

    private static final PacketId DEPLOY_AIM = PacketId.hexie("builder/deploy_aim");
    private static final PacketId DEPLOY_ROUTE = PacketId.hexie("builder/deploy_route");
    private static final PacketId DEPLOY_ARCHIVE = PacketId.hexie("builder/deploy_archive");

    public static final PacketId BLUEPRINT_LIST_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_list_c2s");
    public static final PacketId BLUEPRINT_LIST_S2C = new PacketId(HexieCore.MOD_ID, "builder/blueprint_list_s2c");
    public static final PacketId BLUEPRINT_EXPORT_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_export_c2s");
    public static final PacketId BLUEPRINT_IMPORT_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_import_c2s");
    public static final PacketId BLUEPRINT_UPLOAD_INIT_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_upload_init_c2s");
    public static final PacketId BLUEPRINT_UPLOAD_CHUNK_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_upload_chunk_c2s");
    public static final PacketId BLUEPRINT_DOWNLOAD_INIT_S2C = new PacketId(HexieCore.MOD_ID, "builder/blueprint_download_init_s2c");
    public static final PacketId BLUEPRINT_DOWNLOAD_CHUNK_S2C = new PacketId(HexieCore.MOD_ID, "builder/blueprint_download_chunk_s2c");
    public static final PacketId BLUEPRINT_TRANSFER_ACK_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_transfer_ack_c2s");
    public static final PacketId BLUEPRINT_TRANSFER_ACK_S2C = new PacketId(HexieCore.MOD_ID, "builder/blueprint_transfer_ack_s2c");
    public static final PacketId BLUEPRINT_PICK_BLOCK_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_pick_block_c2s");
    public static final PacketId BLUEPRINT_DISCARD_CARRIED_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_discard_carried_c2s");
    public static final PacketId BLUEPRINT_PREVIEW_REQ_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_preview_req_c2s");
    public static final PacketId BUILDER_STATUS_S2C = new PacketId(HexieCore.MOD_ID, "builder/status_s2c");

    public static final PacketId BENCH_CONFIG_C2S = new PacketId(HexieCore.MOD_ID, "builder/bench_config_c2s");
    public static final PacketId BENCH_EJECT_C2S = new PacketId(HexieCore.MOD_ID, "builder/bench_eject_c2s");
    public static final PacketId BENCH_CLEAR_CONFLICTS_C2S = new PacketId(HexieCore.MOD_ID, "builder/bench_clear_conflicts_c2s");
    public static final PacketId BENCH_STATE_S2C = new PacketId(HexieCore.MOD_ID, "builder/bench_state_s2c");
    public static final PacketId BENCH_OVERWRITE_CONFIRM_S2C = new PacketId(HexieCore.MOD_ID, "builder/bench_overwrite_confirm_s2c");
    public static final PacketId BENCH_OVERWRITE_RESPONSE_C2S = new PacketId(HexieCore.MOD_ID, "builder/bench_overwrite_response_c2s");
    public static final PacketId BENCH_CREATE_MORPH_S2C = new PacketId(HexieCore.MOD_ID, "builder/bench_create_morph_s2c");
    public static final PacketId MEDIA_FLIP_DEPLOY_C2S = new PacketId(HexieCore.MOD_ID, "builder/media_flip_deploy_c2s");

    public static final int CONFIRM_KIND_OVERWRITE_TWO_CLICK = 0;
    public static final int CONFIRM_KIND_CREATE_CONVERT = 1;
    public static final int CONFIRM_KIND_MISSING_BLOCKS = 2;

    /** 256 KiB per streaming chunk (4x below NetworkChannel 1 MiB frame limit, ~10.6x fewer packets than 24 KiB). */
    public static final int STREAM_CHUNK_BYTES = 256 * 1024;
    private static final int MAX_PICK_CUSTOM_NBT_BYTES = 262_144;
    private static final long MAX_PICK_UNCOMPRESSED_NBT_BYTES = 1_048_576L;

    public interface ClientSink {
        void onBlueprintList(List<BlueprintEntry> entries);
        void onStatusMessage(boolean success, Component message);
        default void onBlueprintDownloaded(String fileName, byte[] rawCrhBytes) {}
        default void onBlueprintDownloadedFile(String fileName) {}
        default void onServerBlueprintPreviewReady(String fileName, Path file) {}
        default void onBenchState(CarriageAssemblyBench.SlotState slotState, int conflictCount,
                                  String title, int floorHeight, int widthX, int heightY, int lengthZ,
                                  boolean xAxis, String trainName) {}
        default void onBenchState(CarriageAssemblyBench.SlotState slotState, int conflictCount,
                                  String title, int floorHeight, int widthX, int heightY, int lengthZ,
                                  boolean xAxis, String trainName, int offsetX, int offsetY, int offsetZ) {
            onBenchState(slotState, conflictCount, title, floorHeight, widthX, heightY, lengthZ, xAxis, trainName);
        }
        default void onBenchOverwriteConfirm(int containerId, BlockPos benchPos, int requestId, int occupiedCount) {}
        default void onBenchOverwriteConfirm(int containerId, BlockPos benchPos, int requestId, int occupiedCount,
                                             int confirmKind) {
            onBenchOverwriteConfirm(containerId, benchPos, requestId, occupiedCount);
        }
        default void onBenchCreateMorph(int containerId, BlockPos benchPos) {}
    }

    /** A menu id can be reused after closing, and a new disk can occupy the very same slot. */
    private record ServerUpload(McIntosh128KMenu menu, int revision, Incoming stream) {
        boolean stillCurrent(ServerPlayer player) {
            return requireMcIntoshMenu(player) == menu && menu.revision() == revision;
        }
    }

    private static final AtomicLong NEXT_TRANSFER_ID = new AtomicLong(1L);
    private static final Map<UUID, ServerUpload> SERVER_INCOMING_UPLOADS = new ConcurrentHashMap<>();
    private static final Map<UUID, Outgoing> SERVER_OUTGOING_DOWNLOADS = new ConcurrentHashMap<>();
    private static final Object CLIENT_TRANSFER_LOCK = new Object();
    private static Incoming clientIncomingDownload;
    private static Outgoing clientOutgoingUpload;
    private static int serverTickCounter = 0;

    private static final ClientSink NOOP_SINK = new ClientSink() {
        @Override public void onBlueprintList(List<BlueprintEntry> entries) {}
        @Override public void onStatusMessage(boolean success, Component message) {}
    };
    private static volatile ClientSink clientSink = NOOP_SINK;
    private static volatile boolean registered;

    private BuilderNetworkHandlers() {}

    public static void setClientSink(ClientSink sink) {
        clientSink = sink != null ? sink : NOOP_SINK;
    }

    public static void clearClientSink(ClientSink expected) {
        if (expected == null || clientSink == expected) {
            clientSink = NOOP_SINK;
        }
    }

    /** Clears transient upload/download staging for one departing player (called on logout, NEVER chunk unload). */
    public static void clearPlayerUploadStaging(UUID playerId) {
        if (playerId == null) return;
        cancelUpload(playerId);
        Outgoing out = SERVER_OUTGOING_DOWNLOADS.remove(playerId);
        if (out != null) out.close();
    }

    /** Clears all transient server-side upload/download staging (called on server stop, NEVER chunk unload). */
    public static void clearAllServerUploadStaging() {
        SERVER_INCOMING_UPLOADS.values().forEach(upload -> upload.stream().close());
        SERVER_INCOMING_UPLOADS.clear();
        SERVER_OUTGOING_DOWNLOADS.values().forEach(Outgoing::close);
        SERVER_OUTGOING_DOWNLOADS.clear();
    }

    /** Clears transient client-side staging and resets sink (called on client disconnect, NEVER chunk unload). */
    public static void clearClientDownloadStaging() {
        synchronized (CLIENT_TRANSFER_LOCK) {
            if (clientIncomingDownload != null) {
                clientIncomingDownload.close();
                clientIncomingDownload = null;
            }
            if (clientOutgoingUpload != null) {
                clientOutgoingUpload.close();
                clientOutgoingUpload = null;
            }
        }
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientSideHooks.clearPreviewCache();
        }
        clientSink = NOOP_SINK;
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        registerC2S(DEPLOY_AIM, BuilderNetworkHandlers::handleDeployAim);
        registerC2S(DEPLOY_ARCHIVE, BuilderNetworkHandlers::handleDeployArchive);
        registerC2S(BLUEPRINT_LIST_C2S, (player, payload) -> sendBlueprintList(player));
        registerC2S(BLUEPRINT_EXPORT_C2S, BuilderNetworkHandlers::handleBlueprintExport);
        registerC2S(BLUEPRINT_IMPORT_C2S, BuilderNetworkHandlers::handleBlueprintImport);
        registerC2S(BLUEPRINT_UPLOAD_INIT_C2S, BuilderNetworkHandlers::handleBlueprintUploadInit);
        registerC2S(BLUEPRINT_UPLOAD_CHUNK_C2S, BuilderNetworkHandlers::handleBlueprintUploadChunk);
        registerC2S(BLUEPRINT_TRANSFER_ACK_C2S, BuilderNetworkHandlers::handleDownloadAckFromClient);
        registerC2S(BLUEPRINT_PICK_BLOCK_C2S, (player, payload) ->
                CustomNetworkHandlers.afterPlayerUploads(player, payload.length, () -> handleBlueprintPickBlock(player, payload)));
        registerC2S(BLUEPRINT_DISCARD_CARRIED_C2S, BuilderNetworkHandlers::handleBlueprintDiscardCarried);
        registerC2S(BLUEPRINT_PREVIEW_REQ_C2S, BuilderNetworkHandlers::handleBlueprintPreviewReq);
        registerC2S(BENCH_CONFIG_C2S, BuilderNetworkHandlers::handleBenchConfig);
        registerC2S(BENCH_EJECT_C2S, BuilderNetworkHandlers::handleBenchEject);
        registerC2S(BENCH_CLEAR_CONFLICTS_C2S, BuilderNetworkHandlers::handleBenchClearConflicts);
        registerC2S(BENCH_OVERWRITE_RESPONSE_C2S, BuilderNetworkHandlers::handleBenchOverwriteResponse);
        registerC2S(MEDIA_FLIP_DEPLOY_C2S, BuilderNetworkHandlers::handleMediaFlip);

        registerClient(BLUEPRINT_LIST_S2C, BuilderMessages::readList);
        registerClient(BUILDER_STATUS_S2C, BuilderMessages::readStatus);
        registerClient(BENCH_STATE_S2C, BuilderMessages::readState);
        registerClient(BENCH_OVERWRITE_CONFIRM_S2C, BuilderMessages::readConfirm);
        registerClient(BENCH_CREATE_MORPH_S2C, BuilderMessages::readMorph);
        HexieCore.network().register(PacketDirection.S2C, DEPLOY_ROUTE, (ctx, payload) -> {
            if (FMLEnvironment.dist == Dist.CLIENT) ClientSideHooks.receiveRoute(payload);
        });
        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_DOWNLOAD_INIT_S2C,
                (ctx, payload) -> handleBlueprintDownloadInitClient(payload));
        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_DOWNLOAD_CHUNK_S2C,
                (ctx, payload) -> handleBlueprintDownloadChunkClient(payload));
        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_TRANSFER_ACK_S2C,
                (ctx, payload) -> handleUploadAckFromServer(payload));
        installEvents();
    }

    private static void handleMediaFlip(ServerPlayer player, byte[] payload) {
        if (payload.length != 1 || player.isSpectator()) return;
        ItemStack held = payload[0] == 0 ? player.getMainHandItem() : player.getOffhandItem();
        if (!(held.getItem() instanceof HarmonyMediaItem media) || !media.isLoadedOrPrefab(held)) return;
        boolean reversed = HarmonyMediaItem.toggleDeployReversed(held);
        player.displayClientMessage(Component.translatable(reversed
                ? "gui.hexie.media.deploy_direction.reversed"
                : "gui.hexie.media.deploy_direction.forward"), true);
    }

    private static void installEvents() {
        // Keep partial uploads through chunk unloads. A session ending releases them.
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent ev) -> {
            if (ev.getEntity() != null) {
                clearPlayerUploadStaging(ev.getEntity().getUUID());
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent ev) -> clearAllServerUploadStaging());
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post ev) -> tickServerTransfers());
        NeoForge.EVENT_BUS.addListener((BlockEvent.BreakEvent ev) -> {
            if (!ev.isCanceled() && ev.getLevel() instanceof net.minecraft.server.level.ServerLevel sl) {
                BlockPos pos = ev.getPos().immutable();
                sl.getServer().execute(() -> CarriageAssemblyBenchBlockEntity.reconcileBenchesAt(sl, pos));
            }
        });
        NeoForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent ev) -> {
            if (!ev.isCanceled()
                    && ev.getLevel() instanceof net.minecraft.server.level.ServerLevel sl
                    && !ev.getPlacedBlock().is(NeoForgeBuilderRegistries.BENCH_VOID_HELPER.get())) {
                CarriageAssemblyBenchBlockEntity.onRealBlockPlaced(sl, ev.getPos());
            }
        });
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientSideHooks.installClientHooks();
        }
    }

    /** Use the held reference only. A preview request cannot select an arbitrary server archive. */
    private static void handleDeployArchive(ServerPlayer player, byte[] payload) {
        if (payload.length != 1 || player.isSpectator() || !player.mayBuild()) return;
        ItemStack held = payload[0] == 0 ? player.getMainHandItem() : player.getOffhandItem();
        if (!(held.getItem() instanceof HarmonyMediaItem media)) return;
        AssetHash hash = media.readRef(held).archiveHash();
        if (hash == null) return;
        var previous = SERVER_OUTGOING_DOWNLOADS.get(player.getUUID());
        if (previous != null && (previous.header.mode() != Mode.DEPLOYMENT || previous.header.hash().equals(hash))) return;
        var store = NeoForgeHexieServerState.assetStore().orElse(null);
        if (store == null || store.meta(hash).filter(meta -> meta.kind() == AssetKind.CRH_ARCHIVE).isEmpty()) return;
        try {
            Path file = store.blobFilePath(hash).orElse(null);
            if (file == null) return;
            startDownload(player, Outgoing.file(NEXT_TRANSFER_ID.getAndIncrement(), hash.hex() + ".crh",
                    file, Mode.DEPLOYMENT, hash));
        } catch (IOException ex) {
            LOGGER.debug("Cannot stream held train archive", ex);
        }
    }

    public static Path cachedDeployArchive(AssetHash hash) {
        Path cached = ClientSideHooks.PREVIEW_CACHE.get(hash);
        if (cached != null && !Files.isRegularFile(cached)) {
            ClientSideHooks.PREVIEW_CACHE.remove(hash, cached);
            return null;
        }
        return cached;
    }

    public static void requestDeployArchive(boolean offhand) {
        HexieCore.network().sendToServer(DEPLOY_ARCHIVE, new byte[]{(byte) (offhand ? 1 : 0)});
    }

    public static void requestDeployRoute(long session, boolean offhand, boolean reversed,
                                          double lookahead, long knownRoute) {
        sendToServer(DEPLOY_AIM, out -> {
            out.writeLong(session);
            out.writeBoolean(offhand);
            out.writeBoolean(reversed);
            out.writeDouble(lookahead);
            out.writeLong(knownRoute);
        });
    }

    private static void handleDeployAim(ServerPlayer player, byte[] payload) {
        if (payload.length != 26 || player.isSpectator() || !player.mayBuild()) return;
        var query = ByteBuffer.wrap(payload);
        long session = query.getLong();
        ItemStack held = query.get() == 0 ? player.getMainHandItem() : player.getOffhandItem();
        boolean reversed = query.get() != 0;
        double lookahead = query.getDouble();
        long known = query.getLong();
        if (!(held.getItem() instanceof HarmonyMediaItem media) || !media.isLoadedOrPrefab(held)
                || HarmonyMediaItem.isDeployReversed(held) != reversed || !Double.isFinite(lookahead)) return;
        var level = player.serverLevel();
        var network = NeoForgeHexieServerState.trackNetwork(level);
        try {
            var target = player.pick(player.blockInteractionRange(), 1.0f, false);
            var block = target instanceof net.minecraft.world.phys.BlockHitResult hit
                    && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK ? hit : null;
            boolean track = block != null && HarmonyMediaItem.isTrackBlock(level.getBlockState(block.getBlockPos()));
            var rail = HarmonyMediaItem.pickDeployment(player, held, network,
                    block == null ? null : block.getLocation(), track);
            if (network == null || rail == null || !network.hasEdge(rail.edge().edgeId())) {
                sendRouteMiss(player, session);
                return;
            }
            StorageMediaRef ref = media.readRef(held);
            double maxRange = Math.max(512, ref.totalLengthMeters() + ref.carriageCount() * 4.0 + 128);
            double range = Math.clamp(lookahead, 1.0, maxRange);
            var path = network.buildConnectedRoute(rail.edge(), rail.arcOffsetMeters(), range, range);
            long key = DeploymentRoute.signature(network, path);
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(bytes)) {
                out.writeLong(session);
                out.writeLong(key);
                out.writeDouble(path.anchorRouteDistanceM());
                if (known != key) DeploymentRoute.write(out, network, path);
            }
            HexieCore.network().sendToPlayer(player.getUUID(), DEPLOY_ROUTE, bytes.toByteArray());
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Cannot resolve deployment route", e);
            sendRouteMiss(player, session);
        }
    }

    private static void sendRouteMiss(ServerPlayer player, long session) {
        HexieCore.network().sendToPlayer(player.getUUID(), DEPLOY_ROUTE,
                ByteBuffer.allocate(8).putLong(session).array());
    }

    // ---- Client-side senders ----

    public static void requestBlueprintList() {
        HexieCore.network().sendToServer(BLUEPRINT_LIST_C2S, new byte[0]);
    }

    public static void sendMediaFlipDeploy(boolean offhand) {
        HexieCore.network().sendToServer(MEDIA_FLIP_DEPLOY_C2S, new byte[]{ (byte) (offhand ? 1 : 0) });
    }

    public static void sendBlueprintExport(int containerId, String fileName) {
        sendToServer(BLUEPRINT_EXPORT_C2S, out -> {
            out.writeInt(containerId);
            out.writeUTF(fileName == null ? "" : fileName.trim());
        });
    }

    public static void sendBlueprintImport(int containerId, String fileName) {
        sendToServer(BLUEPRINT_IMPORT_C2S, out -> {
            out.writeInt(containerId);
            out.writeUTF(fileName == null ? "" : fileName.trim());
        });
    }

    /** Requests a server-side {@code .crh} blueprint file to be streamed to a client preview temp file. */
    public static void requestServerBlueprintPreview(int containerId, String fileName) {
        sendToServer(BLUEPRINT_PREVIEW_REQ_C2S, out -> {
            out.writeInt(containerId);
            out.writeUTF(fileName == null ? "" : fileName.trim());
        });
    }

    /** Picks a single block (or full stack when {@code fullStack} is true in creative) from CarriageFlow preview. */
    public static void sendPickBlueprintBlock(int containerId, String blockId, boolean fullStack) {
        if (blockId == null || blockId.isBlank()) return;
        sendToServer(BLUEPRINT_PICK_BLOCK_C2S, out -> {
            out.writeInt(containerId);
            out.writeUTF(blockId.trim());
            out.writeBoolean(fullStack);
            out.writeInt(0);
        });
    }

    /**
     * Picks an {@link ItemStack} from the CarriageFlow variant palette, preserving whitelisted
     * custom-model / FreePaint / FreePlace NBT ({@code WorkbenchCopy}, {@code FreePaintPanel},
     * {@code FreePaintRoof}, {@code FreePaintOmni}, {@code FreePlaceCopy}) and uploading any
     * referenced client-cached assets to the server in Creative mode beforehand.
     */
    public static void sendPickBlueprintBlock(int containerId, ItemStack stack, boolean fullStack) {
        if (stack == null || stack.isEmpty()) return;
        Item item = stack.getItem();
        if (item == Items.AIR) return;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) return;

        BlueprintPick type = BlueprintPick.forItem(item);
        CompoundTag data = type.copy(stack);
        if (data != null && FMLEnvironment.dist == Dist.CLIENT && !ClientSideHooks.uploadAssets(type, data)) return;
        byte[] compressedNbt = compressPick(data);
        CustomNetworkHandlers.afterAssetUploads(() -> sendToServer(BLUEPRINT_PICK_BLOCK_C2S, out -> {
            out.writeInt(containerId);
            out.writeUTF(id.toString());
            out.writeBoolean(fullStack);
            if (compressedNbt != null && compressedNbt.length > 0 && compressedNbt.length <= MAX_PICK_CUSTOM_NBT_BYTES) {
                out.writeInt(compressedNbt.length);
                out.write(compressedNbt);
            } else {
                out.writeInt(0);
            }
        }));
    }

    private static byte[] compressPick(CompoundTag filtered) {
        if (filtered == null) return null;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(512);
            NbtIo.writeCompressed(filtered, baos);
            byte[] compressed = baos.toByteArray();
            if (compressed.length > MAX_PICK_CUSTOM_NBT_BYTES) {
                LOGGER.warn("Picked custom NBT exceeded {} byte limit ({} bytes); dropping custom data",
                        MAX_PICK_CUSTOM_NBT_BYTES, compressed.length);
                return null;
            }
            return compressed;
        } catch (IOException ex) {
            LOGGER.debug("Failed compressing picked custom NBT", ex);
            return null;
        }
    }

    /** Creative-only: destroys the cursor-carried ItemStack when dropped into the CarriageFlow picker area. */
    public static void sendDiscardCarried(int containerId) {
        sendToServer(BLUEPRINT_DISCARD_CARRIED_C2S, out -> out.writeInt(containerId));
    }

    /**
     * Streams a client-local {@code hexie_blueprints/*.crh} file directly from disk to the server
     * using SHA-256 deduplication handshake + ACK-windowed 256 KiB chunked transfer (~256 KiB RAM).
     */
    public static void uploadLocalBlueprintFile(int containerId, String fileName, Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) throw new IOException("Blueprint file does not exist");
        String name = fileName == null || fileName.isBlank() ? file.getFileName().toString() : fileName.trim();
        startUpload(containerId, Outgoing.file(NEXT_TRANSFER_ID.getAndIncrement(), name, file, Mode.FILE, null));
    }

    /** Backwards-compatible byte[] entry point using the same send window as files. */
    public static void uploadLocalBlueprintChunked(int containerId, String fileName, byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.file_too_large"));
            return;
        }
        String name = fileName == null || fileName.isBlank() ? "upload.crh" : fileName.trim();
        try {
            startUpload(containerId, Outgoing.memory(NEXT_TRANSFER_ID.getAndIncrement(), name, rawBytes));
        } catch (IOException ex) {
            clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.local_read_failed", safeMsg(ex)));
        }
    }

    private static void startUpload(int containerId, Outgoing next) throws IOException {
        try {
            byte[] init = next.header.encode(containerId);
            synchronized (CLIENT_TRANSFER_LOCK) {
                if (clientOutgoingUpload != null) clientOutgoingUpload.close();
                clientOutgoingUpload = next;
            }
            HexieCore.network().sendToServer(BLUEPRINT_UPLOAD_INIT_C2S, init);
        } catch (IOException | RuntimeException ex) {
            synchronized (CLIENT_TRANSFER_LOCK) {
                if (clientOutgoingUpload == next) clientOutgoingUpload = null;
            }
            next.close();
            throw ex;
        }
    }

    // The active server menu determines the configuration schema. No per-keystroke messages.
    public static void sendMediaEdit(McIntosh128KMenu menu, McIntosh128KMenu.MediaEdit edit) {
        sendToServer(BENCH_CONFIG_C2S, out -> {
            out.writeInt(menu.containerId);
            out.writeLong(menu.tablePos().asLong());
            out.writeShort(edit.revision());
            out.writeUTF(edit.name());
            out.writeBoolean(edit.suffix());
            out.writeUTF(edit.title());
            out.writeUTF(edit.author());
            out.writeByte(edit.shell());
            out.writeByte(edit.surface());
            out.writeByte(edit.accent());
            if (edit.trainName() != null) out.writeUTF(edit.trainName());
        });
    }

    private static void handleMediaEdit(ServerPlayer player, McIntosh128KMenu menu, byte[] payload) {
        if (player == null || player.isSpectator()) return;
        boolean saved = false;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            if (payload.length > 2048 || !menu.stillValid(player) || in.readInt() != menu.containerId
                    || in.readLong() != menu.tablePos().asLong()) return;
            var edit = new McIntosh128KMenu.MediaEdit(in.readUnsignedShort(), in.readUTF(), in.readBoolean(),
                    in.readUTF(), in.readUTF(), in.readByte(), in.readByte(), in.readByte(),
                    in.available() > 0 ? in.readUTF() : null);
            saved = in.available() == 0 && menu.applyMediaEdit(player, edit);
        } catch (IOException | RuntimeException ex) {
            LOGGER.debug("Could not apply media edit", ex);
        }
        sendStatusKey(player, saved, saved ? "gui.hexie.media.saved" : "gui.hexie.media.failed");
    }

    public static void sendBenchConfig(int containerId, BlockPos pos, String title,
                                       int floorHeight, int widthX, int heightY, int lengthZ,
                                       boolean xAxis, String trainName) {
        sendBenchConfig(containerId, pos, title, floorHeight, widthX, heightY, lengthZ,
                xAxis, trainName, 0, 0, 0, false);
    }

    public static void sendBenchConfig(int containerId, BlockPos pos, String title,
                                       int floorHeight, int widthX, int heightY, int lengthZ,
                                       boolean xAxis, String trainName,
                                       int offsetX, int offsetY, int offsetZ,
                                       boolean immediateOffsetOnly) {
        sendBenchConfig(containerId, pos, Settings.edit(title, floorHeight, widthX, heightY, lengthZ,
                xAxis, trainName, new Offset(offsetX, offsetY, offsetZ)), immediateOffsetOnly);
    }

    static void sendBenchConfig(int containerId, BlockPos pos, Settings settings, boolean quiet) {
        sendToServer(BENCH_CONFIG_C2S, out -> {
            new Menu(containerId, pos).write(out);
            settings.write(out);
            out.writeBoolean(quiet);
        });
    }

    public static void sendBenchEject(int containerId, BlockPos pos) {
        sendToServer(BENCH_EJECT_C2S, new Menu(containerId, pos)::write);
    }

    public static void sendBenchClearConflicts(int containerId, BlockPos pos) {
        sendToServer(BENCH_CLEAR_CONFLICTS_C2S, new Menu(containerId, pos)::write);
    }

    public static void sendBenchOverwriteResponse(int containerId, BlockPos pos, int requestId, boolean confirmed) {
        sendToServer(BENCH_OVERWRITE_RESPONSE_C2S, out -> {
            new Menu(containerId, pos).write(out);
            out.writeInt(requestId);
            out.writeBoolean(confirmed);
        });
    }

    // ---- Server-side pre-authentication helpers ----

    private static McIntosh128KMenu requireMcIntoshMenu(ServerPlayer player) {
        if (player == null || player.isSpectator()) return null;
        if (!(player.containerMenu instanceof McIntosh128KMenu menu)) return null;
        return menu.stillValid(player) ? menu : null;
    }

    private static McIntosh128KMenu requireMcIntoshMenu(ServerPlayer player, int containerId) {
        McIntosh128KMenu menu = requireMcIntoshMenu(player);
        return (menu != null && menu.containerId == containerId) ? menu : null;
    }

    private static AssemblyBenchMenu requireBenchMenu(ServerPlayer player) {
        if (player == null || player.isSpectator()) return null;
        if (!(player.containerMenu instanceof AssemblyBenchMenu menu)) return null;
        return menu.stillValid(player) ? menu : null;
    }

    private static AssemblyBenchMenu readBenchMenu(ServerPlayer player, DataInputStream in) throws IOException {
        var menu = requireBenchMenu(player);
        if (menu == null) return null;
        Menu key = Menu.read(in);
        return menu.containerId == key.id() && menu.benchPos().equals(key.pos()) ? menu : null;
    }

    // ---- Server-side handlers ----

    public static void sendBlueprintList(ServerPlayer player) {
        if (requireMcIntoshMenu(player) == null) return;
        try {
            var files = NeoForgeHexieServerState.blueprintService().listBlueprints();
            byte[] encoded = encode(out -> BuilderMessages.writeList(out, files));
            HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_LIST_S2C, encoded);
        } catch (IOException ex) {
            sendStatusKey(player, false, "message.hexie.builder.list_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintExport(ServerPlayer player, byte[] payload) {
        if (requireMcIntoshMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            McIntosh128KMenu menu = requireMcIntoshMenu(player, containerId);
            if (menu == null) return;
            String requestedName = in.readUTF();
            ItemStack mediaStack = menu.mediaStack();
            if (!(mediaStack.getItem() instanceof HarmonyMediaItem mediaItem)) {
                sendStatusKey(player, false, "message.hexie.builder.insert_media");
                return;
            }
            Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
            if (storeOpt.isEmpty()) {
                sendStatusKey(player, false, "message.hexie.builder.export_failed", "Asset store unavailable");
                return;
            }
            ContentAssetStore store = storeOpt.get();
            StorageMediaRef ref = mediaItem.readRef(mediaStack);
            if (ref.isEmpty() && mediaItem.mediaKind() == StorageMediaRef.MediaKind.FLOPPY) {
                boolean taggedPrefab = HarmonyMediaItem.hasPrefabSchematic(mediaStack);
                Optional<StorageMediaRef> prefabOpt = CarriageFlowPrefabBridge.resolveIfPrefab(
                        mediaStack, store, HexieCore.bogeys(), HexieCore.couplers());
                if (prefabOpt.isPresent() && prefabOpt.get().isLoaded()) {
                    ref = prefabOpt.get();
                } else if (taggedPrefab) {
                    sendStatusKey(player, false, "message.hexie.builder.export_failed", "Invalid prefab carriage schematic");
                    return;
                }
            }
            if (ref.isEmpty()) {
                sendStatusKey(player, false, "message.hexie.builder.media_empty");
                return;
            }
            String fileName = requestedName.isBlank()
                    ? McIntosh128KBlock.sanitizeDefaultFileName(ref.title(), ref.archiveHash().hex())
                    : requestedName;
            Path outPath = NeoForgeHexieServerState.blueprintService().exportToFile(ref, fileName, store);
            McIntoshDriveSounds.playStepperSeek(player.level(), menu.tablePos(), mediaItem.mediaKind());
            // Stream verified .crh directly from disk back to client via ACK-windowed 256 KiB transfer
            sendBlueprintDownloadFile(player, outPath.getFileName().toString(), outPath);
            sendStatusKey(player, true, "message.hexie.builder.export_ok", outPath.getFileName().toString());
            sendBlueprintList(player);
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.export_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintPreviewReq(ServerPlayer player, byte[] payload) {
        if (requireMcIntoshMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            McIntosh128KMenu menu = requireMcIntoshMenu(player, containerId);
            if (menu == null) return;
            String fileName = in.readUTF();
            if (fileName == null || fileName.isBlank() || fileName.length() > 256) return;
            Path file = NeoForgeHexieServerState.blueprintService().resolveSafeFile(fileName);
            if (!Files.isRegularFile(file) || Files.size(file) <= 0L) {
                sendStatusKey(player, false, "message.hexie.builder.import_failed", "File not found");
                return;
            }
            McIntoshDriveSounds.playStepperSeek(player.level(), menu.tablePos(),
                    McIntoshDriveSounds.resolveMediaKind(menu.mediaStack()));
            sendBlueprintDownloadFile(player, file.getFileName().toString(), file, true);
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.import_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintPickBlock(ServerPlayer player, byte[] payload) {
        if (requireMcIntoshMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            McIntosh128KMenu menu = requireMcIntoshMenu(player, containerId);
            if (menu == null) return;
            String blockId = in.readUTF();
            boolean fullStack = in.readBoolean();
            if (blockId == null || blockId.isBlank() || blockId.length() > 256) return;
            ResourceLocation rl = ResourceLocation.tryParse(blockId.trim());
            if (rl == null) return;
            Item item = BuiltInRegistries.BLOCK.getOptional(rl)
                    .map(Block::asItem)
                    .filter(i -> i != Items.AIR)
                    .orElseGet(() -> BuiltInRegistries.ITEM.getOptional(rl).orElse(Items.AIR));
            if (item == Items.AIR) return;

            CompoundTag customTag = null;
            if (in.available() >= 4) {
                int nbtLen = in.readInt();
                if (nbtLen < 0 || nbtLen > MAX_PICK_CUSTOM_NBT_BYTES) return;
                if (nbtLen > 0) {
                    byte[] nbtBytes = in.readNBytes(nbtLen);
                    if (nbtBytes.length != nbtLen) return;
                    customTag = NbtIo.readCompressed(
                            new ByteArrayInputStream(nbtBytes),
                            NbtAccounter.create(MAX_PICK_UNCOMPRESSED_NBT_BYTES));
                }
            }

            ItemStack prototype = buildSanitizedPickedPrototype(item, customTag);
            if (prototype.isEmpty()) return;
            boolean hasCustomComponents = customTag != null && !customTag.isEmpty() && ItemData.hasTag(prototype);

            if (player.isCreative()) {
                int count = fullStack ? prototype.getMaxStackSize() : 1;
                ItemStack give = prototype.copyWithCount(count);
                ItemStack carried = menu.getCarried();
                if (carried.isEmpty()) {
                    menu.setCarried(give);
                } else if (!fullStack && ItemStack.isSameItemSameComponents(carried, give)
                        && carried.getCount() < carried.getMaxStackSize()) {
                    ItemStack updated = carried.copy();
                    updated.grow(1);
                    menu.setCarried(updated);
                } else {
                    player.getInventory().add(give);
                    player.getInventory().setChanged();
                }
                menu.broadcastChanges();
                sendStatusKey(player, true, "gui.hexie.mcintosh128k.picked_block", give.getHoverName().getString());
                return;
            }

            // Survival / adventure: never conjure free blocks; only pull an existing matching stack from inventory.
            if (menu.getCarried().isEmpty()) {
                var inv = player.getInventory();
                int matchIdx = -1;
                for (int i = 0; i < inv.items.size(); i++) {
                    ItemStack invStack = inv.items.get(i);
                    if (!invStack.isEmpty() && ItemStack.isSameItemSameComponents(invStack, prototype)) {
                        matchIdx = i;
                        break;
                    }
                }
                if (matchIdx < 0 && !hasCustomComponents) {
                    for (int i = 0; i < inv.items.size(); i++) {
                        ItemStack invStack = inv.items.get(i);
                        if (!invStack.isEmpty() && ItemStack.isSameItem(invStack, prototype)) {
                            matchIdx = i;
                            break;
                        }
                    }
                }
                if (matchIdx >= 0) {
                    ItemStack taken = inv.removeItemNoUpdate(matchIdx);
                    menu.setCarried(taken);
                    inv.setChanged();
                    menu.broadcastChanges();
                    sendStatusKey(player, true, "gui.hexie.mcintosh128k.pick_from_inventory",
                            taken.getHoverName().getString());
                    return;
                }
            }
            sendStatusKey(player, false, "gui.hexie.mcintosh128k.pick_creative_only");
        } catch (Exception ex) {
            LOGGER.debug("Invalid blueprint pick block packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    private static ItemStack buildSanitizedPickedPrototype(Item item, CompoundTag customTag) {
        try {
            return BlueprintPick.forItem(item).restore(item, customTag);
        } catch (RuntimeException ex) {
            LOGGER.debug("Rejected malformed custom NBT on blueprint pick for {}", item, ex);
            return new ItemStack(item);
        }
    }

    private static void handleBlueprintDiscardCarried(ServerPlayer player, byte[] payload) {
        if (requireMcIntoshMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            McIntosh128KMenu menu = requireMcIntoshMenu(player, containerId);
            if (menu == null || !player.isCreative()) return;
            menu.setCarried(ItemStack.EMPTY);
            menu.broadcastChanges();
        } catch (Exception ex) {
            LOGGER.debug("Invalid blueprint discard carried packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    /**
     * Streams a {@code .crh} file directly from disk to {@code player} using SHA-256 deduplication
     * handshake + ACK-windowed 256 KiB chunks (zero full-file heap allocation, no Netty buffer flood).
     */
    public static void sendBlueprintDownloadFile(ServerPlayer player, String fileName, Path file) {
        sendBlueprintDownloadFile(player, fileName, file, false);
    }

    private static void sendBlueprintDownloadFile(ServerPlayer player, String fileName, Path file, boolean previewOnly) {
        if (player == null || fileName == null || fileName.isBlank() || file == null || !Files.isRegularFile(file)) return;
        try {
            startDownload(player, Outgoing.file(NEXT_TRANSFER_ID.getAndIncrement(), fileName, file,
                    previewOnly ? Mode.PREVIEW : Mode.FILE, null));
        } catch (IOException ex) {
            LOGGER.warn("Failed starting blueprint download '{}'", fileName, ex);
        }
    }

    public static void sendBlueprintDownloadChunks(ServerPlayer player, String fileName, byte[] rawBytes) {
        if (player == null || fileName == null || fileName.isBlank() || rawBytes == null || rawBytes.length == 0) return;
        startDownload(player, Outgoing.memory(NEXT_TRANSFER_ID.getAndIncrement(), fileName, rawBytes));
    }

    private static void startDownload(ServerPlayer player, Outgoing next) {
        UUID id = player.getUUID();
        try {
            byte[] init = next.header.encode(null);
            Outgoing previous = SERVER_OUTGOING_DOWNLOADS.put(id, next);
            if (previous != null) previous.close();
            HexieCore.network().sendToPlayer(id, BLUEPRINT_DOWNLOAD_INIT_S2C, init);
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("Failed sending blueprint download init {}", next.header.fileName(), ex);
            SERVER_OUTGOING_DOWNLOADS.remove(id, next);
            next.close();
        }
    }

    private static void handleBlueprintImport(ServerPlayer player, byte[] payload) {
        if (requireMcIntoshMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            McIntosh128KMenu menu = requireMcIntoshMenu(player, containerId);
            if (menu == null) return;
            String fileName = in.readUTF();
            ItemStack mediaStack = menu.mediaStack();
            if (MediaRackCargo.hasReceipt(mediaStack)) {
                sendStatusKey(player, false, "message.hexie.media.luggage_occupied");
                return;
            }
            if (!(mediaStack.getItem() instanceof HarmonyMediaItem mediaItem)) {
                sendStatusKey(player, false, "message.hexie.builder.insert_media");
                return;
            }
            Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
            if (storeOpt.isEmpty()) {
                sendStatusKey(player, false, "message.hexie.builder.import_failed", "Asset store unavailable");
                return;
            }
            StorageMediaRef imported = NeoForgeHexieServerState.blueprintService().importFromFile(
                    fileName, mediaItem.mediaKind(), storeOpt.get());
            writeMedia(player, menu, mediaItem, imported);
            sendStatusKey(player, true, "message.hexie.builder.import_ok",
                    imported.mediaKind().name(), imported.title().isBlank() ? fileName : imported.title());
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.import_failed", safeMsg(ex));
        }
    }

    private static void writeMedia(ServerPlayer player, McIntosh128KMenu menu,
                                   HarmonyMediaItem media, StorageMediaRef ref) {
        ItemStack next = menu.mediaStack().copy();
        media.writeRef(next, ref);
        menu.updateMediaInPlace(player, next);
        menu.broadcastChanges();
        McIntoshDriveSounds.playStepperSeek(player.level(), menu.tablePos(), media.mediaKind());
    }

    private static void handleBlueprintUploadInit(ServerPlayer player, byte[] payload) {
        if (payload.length < Long.BYTES) return;
        long id = ByteBuffer.wrap(payload).getLong();
        try (DataInputStream in = new DataInputStream(
                new ByteArrayInputStream(payload, Long.BYTES, payload.length - Long.BYTES))) {
            McIntosh128KMenu menu = requireMcIntoshMenu(player, in.readInt());
            if (menu == null) {
                stopUpload(player, id);
                return;
            }
            // A new selection invalidates the old one even if this archive is already cached.
            cancelUpload(player.getUUID());
            if (MediaRackCargo.hasReceipt(menu.mediaStack())) {
                sendStatusKey(player, false, "message.hexie.media.luggage_occupied");
                stopUpload(player, id);
                return;
            }
            if (!(menu.mediaStack().getItem() instanceof HarmonyMediaItem media)) {
                sendStatusKey(player, false, "message.hexie.builder.insert_media");
                stopUpload(player, id);
                return;
            }
            var header = Header.read(id, in, false);
            ContentAssetStore store = uploadStore();
            if (store.exists(header.hash())) {
                StorageMediaRef ref = BlueprintTableService.importStored(header.hash(), media.mediaKind(), store);
                finishUpload(player, menu, media, ref, header.fileName());
                stopUpload(player, id);
                return;
            }
            Incoming stream = new Incoming(header, null);
            SERVER_INCOMING_UPLOADS.put(player.getUUID(), new ServerUpload(menu, menu.revision(), stream));
            HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_TRANSFER_ACK_S2C, stream.ack());
        } catch (Exception ex) {
            discardUpload(player.getUUID(), id);
            uploadFailed(player, id, ex);
        }
    }

    private static ContentAssetStore uploadStore() throws IOException {
        return NeoForgeHexieServerState.assetStore().orElseThrow(() -> new IOException("Asset store unavailable"));
    }

    private static void finishUpload(ServerPlayer player, McIntosh128KMenu menu, HarmonyMediaItem media,
                                     StorageMediaRef ref, String name) {
        writeMedia(player, menu, media, ref);
        sendStatusKey(player, true, "message.hexie.builder.upload_ok", ref.title().isBlank() ? name : ref.title());
    }

    private static void uploadFailed(ServerPlayer player, long id, Exception ex) {
        stopUpload(player, id);
        if (ex instanceof BlueprintTableService.IncompatibleMediaException) {
            sendStatusKey(player, false, "message.hexie.builder.floppy_carriage_only");
        } else {
            sendStatusKey(player, false, "message.hexie.builder.upload_failed", safeMsg(ex));
        }
    }

    private static void stopUpload(ServerPlayer player, long id) {
        HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_TRANSFER_ACK_S2C,
                BlueprintTransfer.acknowledgement(id, -1));
    }

    private static void cancelUpload(UUID playerId) {
        ServerUpload old = SERVER_INCOMING_UPLOADS.remove(playerId);
        if (old != null) old.stream().close();
    }

    private static void discardUpload(UUID playerId, long transferId) {
        ServerUpload current = SERVER_INCOMING_UPLOADS.get(playerId);
        if (current != null && current.stream().header.id() == transferId
                && SERVER_INCOMING_UPLOADS.remove(playerId, current)) current.stream().close();
    }

    private static void handleBlueprintUploadChunk(ServerPlayer player, byte[] payload) {
        UUID playerId = player.getUUID();
        ServerUpload upload = SERVER_INCOMING_UPLOADS.get(playerId);
        if (upload == null) return;
        Incoming stream = upload.stream();
        Header header = stream.header;
        try {
            if (!upload.stillCurrent(player) || !(upload.menu().mediaStack().getItem() instanceof HarmonyMediaItem media)) {
                discardUpload(playerId, header.id());
                stopUpload(player, header.id());
                return;
            }
            switch (stream.accept(payload)) {
                case IGNORED, PENDING -> {}
                case ACKNOWLEDGE -> HexieCore.network().sendToPlayer(playerId, BLUEPRINT_TRANSFER_ACK_S2C, stream.ack());
                case COMPLETE -> {
                    if (!SERVER_INCOMING_UPLOADS.remove(playerId, upload)) return;
                    try (stream) {
                        StorageMediaRef ref = BlueprintTableService.importFromPath(
                                stream.verifiedFile(), header.hash(), media.mediaKind(), uploadStore());
                        finishUpload(player, upload.menu(), media, ref, header.fileName());
                    }
                }
            }
        } catch (Exception ex) {
            discardUpload(playerId, header.id());
            uploadFailed(player, header.id(), ex);
        }
    }

    private static void handleDownloadAckFromClient(ServerPlayer player, byte[] payload) {
        Outgoing out = SERVER_OUTGOING_DOWNLOADS.get(player.getUUID());
        if (out == null) return;
        switch (out.acknowledge(payload)) {
            case IGNORED -> {}
            case CANCEL -> endDownload(player.getUUID(), out);
            case SEND -> pumpServerDownload(player, out);
        }
    }

    private static void endDownload(UUID playerId, Outgoing out) {
        if (SERVER_OUTGOING_DOWNLOADS.remove(playerId, out)) out.close();
    }

    private static void tickServerTransfers() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        long now = System.nanoTime();
        SERVER_OUTGOING_DOWNLOADS.forEach((playerId, out) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player == null || out.expired(now)) {
                endDownload(playerId, out);
            } else {
                out.beginTick();
                pumpServerDownload(player, out);
            }
        });
        if (++serverTickCounter < 20) return;
        serverTickCounter = 0;
        SERVER_INCOMING_UPLOADS.forEach((playerId, upload) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player == null || upload.stream().expired(now) || !upload.stillCurrent(player)) {
                if (SERVER_INCOMING_UPLOADS.remove(playerId, upload)) upload.stream().close();
            }
        });
    }

    private static void pumpServerDownload(ServerPlayer player, Outgoing out) {
        UUID playerId = player.getUUID();
        try {
            if (!out.pump(bytes -> HexieCore.network().sendToPlayer(playerId, BLUEPRINT_DOWNLOAD_CHUNK_S2C, bytes))) {
                return;
            }
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("Failed sending blueprint '{}'", out.header.fileName(), ex);
        }
        endDownload(playerId, out);
    }

    private static void handleUploadAckFromServer(byte[] payload) {
        synchronized (CLIENT_TRANSFER_LOCK) {
            Outgoing out = clientOutgoingUpload;
            if (out == null) return;
            switch (out.acknowledge(payload)) {
                case IGNORED -> {}
                case CANCEL -> endUpload(out);
                case SEND -> pumpClientUpload(out);
            }
        }
    }

    private static void endUpload(Outgoing out) {
        if (clientOutgoingUpload == out) clientOutgoingUpload = null;
        out.close();
    }

    private static void pumpClientUpload(Outgoing out) {
        try {
            if (out.pump(bytes -> HexieCore.network().sendToServer(BLUEPRINT_UPLOAD_CHUNK_C2S, bytes))) endUpload(out);
        } catch (IOException | RuntimeException ex) {
            endUpload(out);
            LOGGER.warn("Failed uploading blueprint '{}'", out.header.fileName(), ex);
            clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.local_read_failed", safeMsg(ex)));
        }
    }

    private static void tickClientTransfers() {
        long now = System.nanoTime();
        synchronized (CLIENT_TRANSFER_LOCK) {
            if (clientIncomingDownload != null && clientIncomingDownload.expired(now)) {
                clientIncomingDownload.close();
                clientIncomingDownload = null;
            }
            Outgoing out = clientOutgoingUpload;
            if (out == null) return;
            if (out.expired(now)) {
                endUpload(out);
                return;
            }
            out.beginTick();
            pumpClientUpload(out);
        }
    }

    private static void handleBlueprintDownloadInitClient(byte[] payload) {
        if (payload.length < Long.BYTES || FMLEnvironment.dist != Dist.CLIENT) return;
        long id = ByteBuffer.wrap(payload).getLong();
        try (DataInputStream in = new DataInputStream(
                new ByteArrayInputStream(payload, Long.BYTES, payload.length - Long.BYTES))) {
            Header header = Header.read(id, in, true);
            synchronized (CLIENT_TRANSFER_LOCK) {
                if (clientIncomingDownload != null) clientIncomingDownload.close();
                clientIncomingDownload = null;
                Path cached = ClientSideHooks.matchingFile(header);
                if (cached != null) {
                    stopDownload(id);
                    notifyDownload(header, cached);
                    return;
                }
                var target = header.mode() == Mode.FILE
                        ? ClientSideHooks.localService().beginWrite(header.fileName()) : null;
                clientIncomingDownload = new Incoming(header, target);
                HexieCore.network().sendToServer(BLUEPRINT_TRANSFER_ACK_C2S, clientIncomingDownload.ack());
            }
        } catch (Exception ex) {
            downloadFailed(id, ex);
        }
    }

    private static void stopDownload(long id) {
        HexieCore.network().sendToServer(BLUEPRINT_TRANSFER_ACK_C2S, BlueprintTransfer.acknowledgement(id, -1));
    }

    private static void downloadFailed(long id, Exception ex) {
        synchronized (CLIENT_TRANSFER_LOCK) {
            if (clientIncomingDownload != null && clientIncomingDownload.header.id() == id) {
                clientIncomingDownload.close();
                clientIncomingDownload = null;
            }
        }
        stopDownload(id);
        LOGGER.warn("Failed receiving blueprint", ex);
        clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.local_save_failed", safeMsg(ex)));
    }

    private static void notifyDownload(Header header, Path file) {
        switch (header.mode()) {
            case FILE -> clientSink.onBlueprintDownloadedFile(header.fileName());
            case PREVIEW -> clientSink.onServerBlueprintPreviewReady(header.fileName(), file);
            case DEPLOYMENT -> {} // cachedDeployArchive supplies it to the deployment preview.
        }
    }

    private static void handleBlueprintDownloadChunkClient(byte[] payload) {
        synchronized (CLIENT_TRANSFER_LOCK) {
            Incoming incoming = clientIncomingDownload;
            if (incoming == null) return;
            Header header = incoming.header;
            try {
                switch (incoming.accept(payload)) {
                    case IGNORED, PENDING -> {}
                    case ACKNOWLEDGE -> HexieCore.network().sendToServer(BLUEPRINT_TRANSFER_ACK_C2S, incoming.ack());
                    case COMPLETE -> {
                        clientIncomingDownload = null;
                        try (incoming) {
                            Path file;
                            if (header.mode() == Mode.FILE) {
                                file = incoming.verifiedFile();
                            } else {
                                file = incoming.takePreview();
                                ClientSideHooks.registerPreviewFile(header.hash(), file);
                            }
                            notifyDownload(header, file);
                        }
                    }
                }
            } catch (Exception ex) {
                downloadFailed(header.id(), ex);
            }
        }
    }

    private static void handleBenchConfig(ServerPlayer player, byte[] payload) {
        if (player.containerMenu instanceof McIntosh128KMenu menu) {
            handleMediaEdit(player, menu, payload);
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            var menu = readBenchMenu(player, in);
            if (menu == null) return;
            var settings = Settings.read(in);
            boolean immediate = in.available() > 0 && in.readBoolean();
            if (in.available() != 0 || !settings.validEdit()) return;
            if (player.level().getBlockEntity(menu.benchPos()) instanceof CarriageAssemblyBenchBlockEntity be) {
                applyBenchConfig(player, be, settings, immediate);
            }
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("Invalid bench config packet from {}", player.getGameProfile().getName(), ex);
            sendStatusKey(player, false, "message.hexie.builder.save_failed", safeMsg(ex));
        }
    }

    private static void applyBenchConfig(ServerPlayer player, CarriageAssemblyBenchBlockEntity be,
                                         Settings settings, boolean immediate) {
        var bench = be.bench();
        Offset offset = settings.offset() != null ? settings.offset() : Offset.of(bench);
        Direction.Axis axis = settings.xAxis() == null ? be.facing().getAxis()
                : settings.xAxis() ? Direction.Axis.X : Direction.Axis.Z;
        Direction resolvedDir = be.resolveFacingForAxis(player.level(), axis);
        if (resolvedDir == null) {
            sendBenchState(player, bench);
            sendStatusKey(player, false, "message.hexie.builder.save_failed", "Adjacent space blocked");
            return;
        }
        Face facing = NeoForgeLevelBlockSpace.toFace(resolvedDir);
        if (be.wouldOverlapBench(facing, settings.width(), settings.height(), settings.length(),
                offset.x(), offset.y(), offset.z())) {
            sendBenchState(player, bench);
            sendStatusKey(player, false, "message.hexie.builder.bench_offset_self_overlap");
            return;
        }
        if (resolvedDir == be.facing()) {
            be.snapshotVoidHelpersBeforeGeometryChange(player.level());
        } else if (!be.setFacing(player.level(), resolvedDir)) {
            sendBenchState(player, bench);
            sendStatusKey(player, false, "message.hexie.builder.save_failed", "Adjacent space blocked");
            return;
        }
        bench.configure(settings.title(), settings.floor(), settings.width(), settings.height(), settings.length(),
                offset.x(), offset.y(), offset.z());
        if (settings.trainName() != null) bench.setTrainName(settings.trainName());
        if (CarriageAssemblyBenchBlock.isLegacy(be.getBlockState())) {
            be.tryUpgradeLegacyBench(player.serverLevel());
        }
        be.alignBogeysInBox(player.level());
        be.reconcileVoidHelpers(player.level(), false);
        be.syncToClients();
        sendBenchState(player, bench);
        if (!immediate) {
            sendStatusKey(player, true, "message.hexie.builder.bench_saved",
                    Integer.toString(settings.width()), Integer.toString(settings.height()), Integer.toString(settings.length()));
        }
    }

    private static void handleBenchEject(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            var menu = readBenchMenu(player, in);
            if (menu == null || in.available() > 0) return;
            if (!(player.level().getBlockEntity(menu.benchPos()) instanceof CarriageAssemblyBenchBlockEntity be)) return;
            CarriageAssemblyBench bench = be.bench();
            if (bench.slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                sendBenchState(player, bench);
                sendStatusKey(player, false, "message.hexie.builder.bench_no_floppy");
                return;
            }
            menu.ejectToInventory(player, be);
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.eject_failed", safeMsg(ex));
        }
    }

    private static void handleBenchClearConflicts(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            var menu = readBenchMenu(player, in);
            if (menu == null || in.available() > 0) return;
            if (!(player.level().getBlockEntity(menu.benchPos()) instanceof CarriageAssemblyBenchBlockEntity be)) return;
            be.bench().clearConflicts();
            be.syncToClients();
            sendBenchState(player, be.bench());
            sendStatusKey(player, true, "message.hexie.builder.conflicts_cleared");
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.action_failed", safeMsg(ex));
        }
    }

    private static void handleBenchOverwriteResponse(ServerPlayer player, byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            var menu = readBenchMenu(player, in);
            if (menu == null || in.available() != Integer.BYTES + 1) return;
            int requestId = in.readInt();
            boolean confirmed = in.readBoolean();
            menu.handleOverwriteResponse(player, requestId, confirmed);
        } catch (Exception ex) {
            LOGGER.debug("Invalid bench overwrite response packet from {}", player.getGameProfile().getName(), ex);
        }
    }

    static void sendBenchOverwriteConfirm(
            ServerPlayer player, int containerId, BlockPos pos, int requestId, int occupiedCount) {
        sendBenchOverwriteConfirm(player, containerId, pos, requestId, occupiedCount, CONFIRM_KIND_OVERWRITE_TWO_CLICK);
    }

    static void sendBenchOverwriteConfirm(
            ServerPlayer player, int containerId, BlockPos pos, int requestId, int occupiedCount, int confirmKind) {
        sendToPlayer(player, BENCH_OVERWRITE_CONFIRM_S2C, out -> {
            new Menu(containerId, pos).write(out);
            out.writeInt(requestId);
            out.writeInt(Math.max(0, occupiedCount));
            out.writeByte(confirmKind);
        });
    }

    static void sendBenchCreateMorph(ServerPlayer player, int containerId, BlockPos pos) {
        sendToPlayer(player, BENCH_CREATE_MORPH_S2C, new Menu(containerId, pos)::write);
    }

    static void sendBenchState(ServerPlayer player, CarriageAssemblyBench bench) {
        sendToPlayer(player, BENCH_STATE_S2C, out -> {
            out.writeByte(bench.slotState().ordinal());
            out.writeInt(bench.lastConflicts().size());
            Settings.of(bench).write(out);
        });
    }

    private static String safeMsg(Throwable ex) {
        return ex == null || ex.getMessage() == null ? "" : ex.getMessage();
    }

    static void sendStatusKey(ServerPlayer player, boolean success, String key, String... args) {
        sendToPlayer(player, BUILDER_STATUS_S2C, out -> BuilderMessages.writeStatus(out, success, true, key, args));
    }

    static void sendStatus(ServerPlayer player, boolean success, String message) {
        sendToPlayer(player, BUILDER_STATUS_S2C, out -> BuilderMessages.writeStatus(out, success, false, message, null));
    }

    @FunctionalInterface
    private interface ClientReader {
        void read(ClientSink sink, DataInputStream data) throws IOException;
    }

    private static void registerClient(PacketId id, ClientReader reader) {
        HexieCore.network().register(PacketDirection.S2C, id, (ctx, payload) -> {
            try (var in = new DataInputStream(new ByteArrayInputStream(payload))) {
                reader.read(clientSink, in);
            } catch (IOException ex) {
                LOGGER.debug("Could not decode builder packet {}", id, ex);
            }
        });
    }

    @FunctionalInterface
    private interface PlayerHandler {
        void handle(ServerPlayer player, byte[] payload);
    }

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static void registerC2S(PacketId id, PlayerHandler handler) {
        HexieCore.network().register(PacketDirection.C2S, id, (ctx, payload) -> {
            UUID sender = ctx.senderPlayerId().orElse(null);
            if (sender == null) return;
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            ServerPlayer player = server.getPlayerList().getPlayer(sender);
            if (player != null) handler.handle(player, payload);
        });
    }

    private static byte[] encode(Writer writer) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            writer.write(out);
        }
        return bytes.toByteArray();
    }

    private static void sendToServer(PacketId id, Writer writer) {
        try {
            HexieCore.network().sendToServer(id, encode(writer));
        } catch (IOException ex) {
            LOGGER.error("Failed encoding builder packet {}", id, ex);
        }
    }

    private static void sendToPlayer(ServerPlayer player, PacketId id, Writer writer) {
        try {
            HexieCore.network().sendToPlayer(player.getUUID(), id, encode(writer));
        } catch (IOException ex) {
            LOGGER.debug("Failed encoding builder packet {}", id, ex);
        }
    }

    /**
     * Client-only helper isolated in a lazily loaded nested class so dedicated servers never load
     * {@code net.minecraft.client.*} or {@code net.neoforged.neoforge.client.event.*}.
     */
    private static final class ClientSideHooks {
        private static final Map<AssetHash, Path> PREVIEW_CACHE = new ConcurrentHashMap<>();

        private ClientSideHooks() {}

        static void receiveRoute(byte[] payload) {
            willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge.receiveDeploymentRoute(payload);
        }

        static void installClientHooks() {
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut ev) ->
                    clearClientDownloadStaging());
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientTickEvent.Post ev) ->
                    tickClientTransfers());
        }

        static boolean uploadAssets(BlueprintPick type, CompoundTag data) {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null || mc.player == null || !mc.player.isCreative()) return true;
            Set<String> hashes = type.assets(data);
            if (type == BlueprintPick.WORKBENCH) return uploadWorkbench(hashes);
            for (String hash : hashes) {
                if (CustomClientAssetCache.serverKnowsHash(hash)) continue;
                byte[] png = CustomClientAssetCache.getVerifiedPaintBlob(hash);
                if (png == null) png = CustomClientAssetCache.getCachedBlob(hash);
                if (!uploadCached(AssetKind.PAINT_PNG, hash, png)) return false;
            }
            return true;
        }

        private static boolean uploadWorkbench(Set<String> hashes) {
            Set<String> queued = new HashSet<>();
            for (String hash : hashes) {
                if (!queued.add(hash)) continue;
                byte[] bytes = CustomClientAssetCache.getCachedBlob(hash);
                if (bytes == null || bytes.length == 0) continue;
                if (!CustomNetworkHandlers.sendAssetUpload(AssetKind.workbenchKind(bytes), hash, bytes)) return false;
                for (String texture : HxmbHeader.textureHashes(bytes)) {
                    if (!queued.add(texture)) continue;
                    byte[] png = CustomClientAssetCache.getCachedBlob(texture);
                    if (!uploadCached(AssetKind.WORKBENCH_PNG, texture, png)) return false;
                }
            }
            return true;
        }

        // Assets absent from this client's cache can already exist on the server.
        private static boolean uploadCached(AssetKind kind, String hash, byte[] bytes) {
            return bytes == null || bytes.length == 0 || CustomNetworkHandlers.sendAssetUpload(kind, hash, bytes);
        }

        private static BlueprintTableService localService() {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            Path dir = (mc != null && mc.gameDirectory != null) ? mc.gameDirectory.toPath() : Path.of(".");
            return new BlueprintTableService(dir);
        }

        private static boolean matches(Header header, Path file) {
            try {
                if (!Files.isRegularFile(file) || Files.size(file) != header.size()) return false;
                CrhArchiveCodec.readVerifiedHeader(file, header.hash());
                return true;
            } catch (IOException ignored) {
                return false;
            }
        }

        static Path matchingFile(Header header) {
            if (header.mode() != Mode.FILE) {
                Path cached = cachedDeployArchive(header.hash());
                if (cached != null) {
                    if (matches(header, cached)) return cached;
                    if (PREVIEW_CACHE.remove(header.hash(), cached)) {
                        try { Files.deleteIfExists(cached); } catch (IOException ignored) {}
                    }
                }
                if (header.mode() == Mode.DEPLOYMENT) return null;
            }
            try {
                Path target = localService().resolveSafeFile(header.fileName());
                return matches(header, target) ? target : null;
            } catch (IOException ignored) {
                return null;
            }
        }

        static void registerPreviewFile(AssetHash hash, Path tempFile) {
            if (hash == null || tempFile == null) return;
            Path previous = PREVIEW_CACHE.put(hash, tempFile);
            if (previous != null && !previous.equals(tempFile)) {
                try {
                    Files.deleteIfExists(previous);
                } catch (IOException ignored) {}
            }
        }

        static void clearPreviewCache() {
            for (Path p : PREVIEW_CACHE.values()) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {}
            }
            PREVIEW_CACHE.clear();
        }
    }
}
