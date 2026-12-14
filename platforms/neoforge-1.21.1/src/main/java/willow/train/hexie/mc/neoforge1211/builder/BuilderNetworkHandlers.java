package willow.train.hexie.mc.neoforge1211.builder;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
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
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.Half;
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
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.DeploymentRoute;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchItem;
import willow.train.hexie.mc.neoforge1211.custom.WorkbenchNbtCodec;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Pure-V3 API-1 network handlers for Z6 Builder ({@link McIntosh128KMenu} bidirectional chunked
 * {@code .crh} transfer, server blueprint preview fetch, CarriageFlow block picking, media
 * appearance editing, plus {@link AssemblyBenchMenu} capture bounds / floor height / pack &amp;
 * eject controls).
 *
 * <p>Pre-authenticates {@code containerMenu instanceof McIntosh128KMenu/AssemblyBenchMenu &&
 * stillValid && !isSpectator} strictly BEFORE upload staging or {@code listBlueprints}, clears
 * transient chunk staging ONLY on {@link PlayerEvent.PlayerLoggedOutEvent},
 * {@link ServerStoppingEvent}, and client {@code LoggingOut} (NEVER {@code ChunkEvent.Unload}),
 * and strictly obeys Negative Ban #6: zero raw archive bytes ever touch ItemStack NBT.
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

    /** 256 KiB per streaming chunk (4x below NetworkChannel 1 MiB frame limit, ~10.6x fewer packets than 24 KiB). */
    public static final int STREAM_CHUNK_BYTES = 256 * 1024;
    private static final int WINDOW_CHUNKS = 4;       // <= 1 MiB in flight per peer
    private static final int ACK_INTERVAL = 2;        // ACK every 2 chunks to keep sliding window saturated
    private static final int MAX_CHUNKS_PER_TICK = 4; // <= 1 MiB/tick (~20 MiB/s smooth, no Netty buffer blowup)
    private static final long TRANSFER_IDLE_TIMEOUT_MS = 60_000L;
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

    /** Server-side incoming C2S upload stream or client-side incoming S2C download stream (backed by temp file + incremental SHA-256). */
    private static final class IncomingFileTransfer {
        final long transferId;
        final int containerId;
        final String fileName;
        final AssetHash expectedHash;
        final long totalSize;
        final int chunkSize;
        final int totalChunks;
        final Path tempFile;
        final boolean previewOnly;
        boolean deployment;
        final OutputStream out;
        final MessageDigest sha256;
        int nextExpectedChunk;
        long bytesWritten;
        long lastActivityMs;

        IncomingFileTransfer(long transferId, int containerId, String fileName, AssetHash expectedHash,
                             long totalSize, int chunkSize, int totalChunks, Path tempFile) throws IOException {
            this(transferId, containerId, fileName, expectedHash, totalSize, chunkSize, totalChunks, tempFile, false);
        }

        IncomingFileTransfer(long transferId, int containerId, String fileName, AssetHash expectedHash,
                             long totalSize, int chunkSize, int totalChunks, Path tempFile,
                             boolean previewOnly) throws IOException {
            this.transferId = transferId;
            this.containerId = containerId;
            this.fileName = fileName;
            this.expectedHash = expectedHash;
            this.totalSize = totalSize;
            this.chunkSize = chunkSize;
            this.totalChunks = totalChunks;
            this.tempFile = tempFile;
            this.previewOnly = previewOnly;
            this.out = new BufferedOutputStream(Files.newOutputStream(tempFile, StandardOpenOption.WRITE), 64 * 1024);
            this.sha256 = AssetHash.newSha256();
            this.nextExpectedChunk = 0;
            this.bytesWritten = 0L;
            this.lastActivityMs = System.currentTimeMillis();
        }

        void closeQuietly(boolean deleteTemp) {
            try {
                out.close();
            } catch (IOException ignored) {}
            if (deleteTemp) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {}
            }
        }
    }

    /** Outgoing streaming sender reading 256 KiB slices lazily from disk (or byte[]) within receiver ACK window. */
    private static final class OutgoingFileTransfer {
        final long transferId;
        final String fileName;
        final AssetHash hash;
        final long totalSize;
        final int chunkSize;
        final int totalChunks;
        final Path sourceFile;
        final FileChannel channel;
        final byte[] memoryFallback;
        final boolean deleteSourceOnClose;
        final boolean previewOnly;
        boolean deployment;
        int nextChunkToSend;
        int ackedNextChunk;
        int windowChunks;
        boolean started;
        long lastActivityMs;

        OutgoingFileTransfer(long transferId, String fileName, AssetHash hash, long totalSize,
                             int chunkSize, Path sourceFile, boolean deleteSourceOnClose) throws IOException {
            this(transferId, fileName, hash, totalSize, chunkSize, sourceFile, deleteSourceOnClose, false);
        }

        OutgoingFileTransfer(long transferId, String fileName, AssetHash hash, long totalSize,
                             int chunkSize, Path sourceFile, boolean deleteSourceOnClose,
                             boolean previewOnly) throws IOException {
            this.transferId = transferId;
            this.fileName = fileName;
            this.hash = hash;
            this.totalSize = totalSize;
            this.chunkSize = chunkSize;
            this.totalChunks = (int) ((totalSize + (long) chunkSize - 1L) / (long) chunkSize);
            this.sourceFile = sourceFile;
            this.channel = FileChannel.open(sourceFile, StandardOpenOption.READ);
            this.memoryFallback = null;
            this.deleteSourceOnClose = deleteSourceOnClose;
            this.previewOnly = previewOnly;
            this.nextChunkToSend = 0;
            this.ackedNextChunk = 0;
            this.windowChunks = 0;
            this.started = false;
            this.lastActivityMs = System.currentTimeMillis();
        }

        OutgoingFileTransfer(long transferId, String fileName, AssetHash hash, int chunkSize, byte[] bytes) {
            this.transferId = transferId;
            this.fileName = fileName;
            this.hash = hash;
            this.totalSize = bytes.length;
            this.chunkSize = chunkSize;
            this.totalChunks = (int) (((long) bytes.length + (long) chunkSize - 1L) / (long) chunkSize);
            this.sourceFile = null;
            this.channel = null;
            this.memoryFallback = bytes;
            this.deleteSourceOnClose = false;
            this.previewOnly = false;
            this.nextChunkToSend = 0;
            this.ackedNextChunk = 0;
            this.windowChunks = 0;
            this.started = false;
            this.lastActivityMs = System.currentTimeMillis();
        }

        boolean canSendMore() {
            return started
                    && nextChunkToSend < totalChunks
                    && nextChunkToSend < ackedNextChunk + windowChunks;
        }

        byte[] readChunk(int chunkIdx) throws IOException {
            long offset = (long) chunkIdx * (long) chunkSize;
            int len = (int) Math.min((long) chunkSize, totalSize - offset);
            byte[] buf = new byte[len];
            if (channel != null) {
                ByteBuffer bb = ByteBuffer.wrap(buf);
                long pos = offset;
                while (bb.hasRemaining()) {
                    int n = channel.read(bb, pos);
                    if (n < 0) throw new IOException("Unexpected EOF while reading blueprint chunk " + chunkIdx);
                    pos += n;
                }
            } else {
                System.arraycopy(memoryFallback, (int) offset, buf, 0, len);
            }
            return buf;
        }

        void closeQuietly() {
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException ignored) {}
            }
            if (deleteSourceOnClose && sourceFile != null) {
                try {
                    Files.deleteIfExists(sourceFile);
                } catch (IOException ignored) {}
            }
        }
    }

    private static final AtomicLong NEXT_TRANSFER_ID = new AtomicLong(1L);
    private static final Map<UUID, IncomingFileTransfer> SERVER_INCOMING_UPLOADS = new ConcurrentHashMap<>();
    private static final Map<UUID, OutgoingFileTransfer> SERVER_OUTGOING_DOWNLOADS = new ConcurrentHashMap<>();
    private static final Object CLIENT_TRANSFER_LOCK = new Object();
    private static IncomingFileTransfer clientIncomingDownload;
    private static OutgoingFileTransfer clientOutgoingUpload;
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
        IncomingFileTransfer in = SERVER_INCOMING_UPLOADS.remove(playerId);
        if (in != null) in.closeQuietly(true);
        OutgoingFileTransfer out = SERVER_OUTGOING_DOWNLOADS.remove(playerId);
        if (out != null) out.closeQuietly();
    }

    /** Clears all transient server-side upload/download staging (called on server stop, NEVER chunk unload). */
    public static void clearAllServerUploadStaging() {
        for (IncomingFileTransfer in : SERVER_INCOMING_UPLOADS.values()) {
            in.closeQuietly(true);
        }
        SERVER_INCOMING_UPLOADS.clear();
        for (OutgoingFileTransfer out : SERVER_OUTGOING_DOWNLOADS.values()) {
            out.closeQuietly();
        }
        SERVER_OUTGOING_DOWNLOADS.clear();
    }

    /** Clears transient client-side staging and resets sink (called on client disconnect, NEVER chunk unload). */
    public static void clearClientDownloadStaging() {
        synchronized (CLIENT_TRANSFER_LOCK) {
            if (clientIncomingDownload != null) {
                clientIncomingDownload.closeQuietly(true);
                clientIncomingDownload = null;
            }
            if (clientOutgoingUpload != null) {
                clientOutgoingUpload.closeQuietly();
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
        HexieCore.network().register(PacketDirection.S2C, DEPLOY_ROUTE, (ctx, payload) -> {
            if (FMLEnvironment.dist == Dist.CLIENT) ClientSideHooks.receiveRoute(payload);
        });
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

        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_LIST_S2C, (ctx, payload) -> {
            List<BlueprintEntry> entries = decodeBlueprintList(payload);
            clientSink.onBlueprintList(entries);
        });
        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_DOWNLOAD_INIT_S2C, (ctx, payload) -> {
            handleBlueprintDownloadInitClient(payload);
        });
        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_DOWNLOAD_CHUNK_S2C, (ctx, payload) -> {
            handleBlueprintDownloadChunkClient(payload);
        });
        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_TRANSFER_ACK_S2C, (ctx, payload) -> {
            handleUploadAckFromServer(payload);
        });
        HexieCore.network().register(PacketDirection.S2C, BUILDER_STATUS_S2C, (ctx, payload) -> {
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                boolean ok = in.readBoolean();
                boolean translatable = in.readBoolean();
                String keyOrMsg = in.readUTF();
                int argCount = Math.max(0, Math.min(8, in.readUnsignedByte()));
                Object[] args = new Object[argCount];
                for (int i = 0; i < argCount; i++) args[i] = in.readUTF();
                Component comp = translatable
                        ? Component.translatable(keyOrMsg, args)
                        : Component.literal(keyOrMsg);
                clientSink.onStatusMessage(ok, comp);
            } catch (IOException ex) {
                LOGGER.debug("Failed to decode builder status payload", ex);
            }
        });
        HexieCore.network().register(PacketDirection.S2C, BENCH_STATE_S2C, (ctx, payload) -> {
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                int ord = in.readUnsignedByte();
                CarriageAssemblyBench.SlotState[] states = CarriageAssemblyBench.SlotState.values();
                CarriageAssemblyBench.SlotState st = ord < states.length ? states[ord] : CarriageAssemblyBench.SlotState.EMPTY;
                int conflicts = in.readInt();
                String title = in.readUTF();
                int floorH = in.readInt();
                int wx = in.readInt();
                int hy = in.readInt();
                int lz = in.readInt();
                boolean xAxis = in.available() > 0 && in.readBoolean();
                String trainName = in.available() > 0 ? TrainName.normalize(in.readUTF()) : "";
                int ox = 0;
                int oy = 0;
                int oz = 0;
                if (in.available() >= 12) {
                    ox = Math.max(CarriageAssemblyBench.MIN_OFFSET, Math.min(CarriageAssemblyBench.MAX_OFFSET, in.readInt()));
                    oy = Math.max(CarriageAssemblyBench.MIN_OFFSET, Math.min(CarriageAssemblyBench.MAX_OFFSET, in.readInt()));
                    oz = Math.max(CarriageAssemblyBench.MIN_OFFSET, Math.min(CarriageAssemblyBench.MAX_OFFSET, in.readInt()));
                }
                clientSink.onBenchState(st, conflicts, title, floorH, wx, hy, lz, xAxis, trainName, ox, oy, oz);
            } catch (IOException ex) {
                LOGGER.debug("Failed to decode bench state payload", ex);
            }
        });
        HexieCore.network().register(PacketDirection.S2C, BENCH_OVERWRITE_CONFIRM_S2C, (ctx, payload) -> {
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                int containerId = in.readInt();
                BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
                int requestId = in.readInt();
                int occupiedCount = Math.max(0, in.readInt());
                int confirmKind = in.available() > 0 ? in.readUnsignedByte() : CONFIRM_KIND_OVERWRITE_TWO_CLICK;
                clientSink.onBenchOverwriteConfirm(containerId, pos, requestId, occupiedCount, confirmKind);
            } catch (IOException ex) {
                LOGGER.debug("Failed to decode bench overwrite confirm payload", ex);
            }
        });
        HexieCore.network().register(PacketDirection.S2C, BENCH_CREATE_MORPH_S2C, (ctx, payload) -> {
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                int containerId = in.readInt();
                BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
                clientSink.onBenchCreateMorph(containerId, pos);
            } catch (IOException ex) {
                LOGGER.debug("Failed to decode bench create morph payload", ex);
            }
        });

        HexieCore.network().register(PacketDirection.C2S, MEDIA_FLIP_DEPLOY_C2S, (ctx, payload) -> {
            if (payload == null || payload.length < 1 || ctx.senderPlayerId().isEmpty()) return;
            boolean offhand = payload[0] != 0;
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            UUID senderId = ctx.senderPlayerId().get();
            server.execute(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(senderId);
                if (player == null || player.isSpectator()) return;
                ItemStack held = offhand ? player.getOffhandItem() : player.getMainHandItem();
                if (held.getItem() instanceof HarmonyMediaItem media && media.isLoadedOrPrefab(held)) {
                    boolean reversed = HarmonyMediaItem.toggleDeployReversed(held);
                    player.displayClientMessage(
                            Component.translatable(reversed
                                    ? "gui.hexie.media.deploy_direction.reversed"
                                    : "gui.hexie.media.deploy_direction.forward"),
                            true);
                }
            });
        });

        // Override #3: clear transient chunk staging ONLY on logout / server stop / client disconnect (NEVER chunk unload).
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
        if (previous != null && (!previous.deployment || previous.hash.equals(hash))) return;
        var store = NeoForgeHexieServerState.assetStore().orElse(null);
        if (store == null || store.meta(hash).filter(meta -> meta.kind() == AssetKind.CRH_ARCHIVE).isEmpty()) return;
        try {
            Path file = store.blobFilePath(hash).orElse(null);
            if (file == null) return;
            var transfer = new OutgoingFileTransfer(NEXT_TRANSFER_ID.getAndIncrement(), hash.hex() + ".crh",
                    hash, Files.size(file), STREAM_CHUNK_BYTES, file, false, true);
            transfer.deployment = true;
            SERVER_OUTGOING_DOWNLOADS.put(player.getUUID(), transfer);
            if (previous != null) previous.closeQuietly();
            sendDownloadInit(player, transfer);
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
                out.writeLong(key);
                out.writeDouble(path.anchorRouteDistanceM());
                if (known != key) DeploymentRoute.write(out, network, path);
            }
            byte[] data = bytes.toByteArray();
            for (int offset = 0; offset < data.length; offset += STREAM_CHUNK_BYTES) {
                int size = Math.min(STREAM_CHUNK_BYTES, data.length - offset);
                byte[] packet = ByteBuffer.allocate(16 + size).putLong(session).putInt(offset)
                        .putInt(data.length).put(data, offset, size).array();
                HexieCore.network().sendToPlayer(player.getUUID(), DEPLOY_ROUTE, packet);
            }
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

        if (FMLEnvironment.dist == Dist.CLIENT && !ClientSideHooks.ensurePickedItemAssetsUploaded(stack)) return;

        byte[] compressedNbt = encodeWhitelistedPickCustomData(stack);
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

    private static byte[] encodeWhitelistedPickCustomData(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        Item item = stack.getItem();
        CompoundTag filtered = new CompoundTag();
        if (item instanceof ModelWorkbenchItem) {
            CompoundTag copy = ItemData.getTagElement(stack, ModelWorkbenchItem.COPIED_SCENE_KEY);
            if (copy != null && !copy.isEmpty()) {
                filtered.put(ModelWorkbenchItem.COPIED_SCENE_KEY, copy.copy());
            }
        } else if (item instanceof FreePaintPanelBlockItem) {
            CompoundTag panel = ItemData.getTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY);
            if (panel != null && !panel.isEmpty()) {
                filtered.put(FreePaintNbtCodec.PANEL_NBT_KEY, panel.copy());
            }
        } else if (item instanceof FreePaintRoofBlockItem) {
            CompoundTag roof = ItemData.getTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY);
            if (roof != null && !roof.isEmpty()) {
                filtered.put(FreePaintNbtCodec.ROOF_NBT_KEY, roof.copy());
            }
        } else if (item instanceof FreePaintOmniBlockItem) {
            CompoundTag omni = ItemData.getTagElement(stack, FreePaintNbtCodec.OMNI_NBT_KEY);
            if (omni != null && !omni.isEmpty()) {
                filtered.put(FreePaintNbtCodec.OMNI_NBT_KEY, omni.copy());
            }
        } else if (item instanceof FreePlaceItem) {
            CompoundTag copy = ItemData.getTagElement(stack, FreePlaceNbtCodec.COPIED_CONFIG_TAG);
            if (copy != null && !copy.isEmpty()) {
                filtered.put(FreePlaceNbtCodec.COPIED_CONFIG_TAG, copy.copy());
            }
        }
        if (filtered.isEmpty()) return null;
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
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("Blueprint file does not exist");
        }
        long size = Files.size(file);
        if (size <= 0L) {
            throw new IOException("Blueprint file is empty");
        }
        AssetHash hash = AssetHash.ofFile(file);
        long transferId = NEXT_TRANSFER_ID.getAndIncrement();
        String safeName = (fileName == null || fileName.isBlank()) ? file.getFileName().toString() : fileName.trim();
        OutgoingFileTransfer next = new OutgoingFileTransfer(
                transferId, safeName, hash, size, STREAM_CHUNK_BYTES, file, false);
        synchronized (CLIENT_TRANSFER_LOCK) {
            if (clientOutgoingUpload != null) {
                clientOutgoingUpload.closeQuietly();
            }
            clientOutgoingUpload = next;
        }
        sendToServer(BLUEPRINT_UPLOAD_INIT_C2S, out -> {
            out.writeLong(transferId);
            out.writeInt(containerId);
            out.writeUTF(safeName);
            out.writeUTF(hash.hex());
            out.writeLong(size);
            out.writeInt(STREAM_CHUNK_BYTES);
            out.writeInt(next.totalChunks);
        });
    }

    /** Backwards-compatible byte[] entry point delegating to ACK-windowed chunked upload. */
    public static void uploadLocalBlueprintChunked(int containerId, String fileName, byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.file_too_large"));
            return;
        }
        AssetHash hash = AssetHash.ofBytes(rawBytes);
        long transferId = NEXT_TRANSFER_ID.getAndIncrement();
        String safeName = (fileName == null || fileName.isBlank()) ? "upload.crh" : fileName.trim();
        OutgoingFileTransfer next = new OutgoingFileTransfer(
                transferId, safeName, hash, STREAM_CHUNK_BYTES, rawBytes);
        synchronized (CLIENT_TRANSFER_LOCK) {
            if (clientOutgoingUpload != null) {
                clientOutgoingUpload.closeQuietly();
            }
            clientOutgoingUpload = next;
        }
        sendToServer(BLUEPRINT_UPLOAD_INIT_C2S, out -> {
            out.writeLong(transferId);
            out.writeInt(containerId);
            out.writeUTF(safeName);
            out.writeUTF(hash.hex());
            out.writeLong(next.totalSize);
            out.writeInt(STREAM_CHUNK_BYTES);
            out.writeInt(next.totalChunks);
        });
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
        sendToServer(BENCH_CONFIG_C2S, out -> {
            out.writeInt(containerId);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
            out.writeUTF(title == null ? "" : title.trim());
            out.writeInt(floorHeight);
            out.writeInt(widthX);
            out.writeInt(heightY);
            out.writeInt(lengthZ);
            out.writeBoolean(xAxis);
            out.writeUTF(TrainName.normalize(trainName));
            out.writeInt(Math.max(CarriageAssemblyBench.MIN_OFFSET, Math.min(CarriageAssemblyBench.MAX_OFFSET, offsetX)));
            out.writeInt(Math.max(CarriageAssemblyBench.MIN_OFFSET, Math.min(CarriageAssemblyBench.MAX_OFFSET, offsetY)));
            out.writeInt(Math.max(CarriageAssemblyBench.MIN_OFFSET, Math.min(CarriageAssemblyBench.MAX_OFFSET, offsetZ)));
            out.writeBoolean(immediateOffsetOnly);
        });
    }

    public static void sendBenchEject(int containerId, BlockPos pos) {
        sendToServer(BENCH_EJECT_C2S, out -> {
            out.writeInt(containerId);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
        });
    }

    public static void sendBenchClearConflicts(int containerId, BlockPos pos) {
        sendToServer(BENCH_CLEAR_CONFLICTS_C2S, out -> {
            out.writeInt(containerId);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
        });
    }

    public static void sendBenchOverwriteResponse(int containerId, BlockPos pos, int requestId, boolean confirmed) {
        sendToServer(BENCH_OVERWRITE_RESPONSE_C2S, out -> {
            out.writeInt(containerId);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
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

    private static AssemblyBenchMenu requireBenchMenu(ServerPlayer player, int containerId, BlockPos pos) {
        AssemblyBenchMenu menu = requireBenchMenu(player);
        return (menu != null && menu.containerId == containerId && menu.benchPos().equals(pos)) ? menu : null;
    }

    // ---- Server-side handlers ----

    public static void sendBlueprintList(ServerPlayer player) {
        if (requireMcIntoshMenu(player) == null) return;
        try {
            List<BlueprintEntry> entries = NeoForgeHexieServerState.blueprintService().listBlueprints();
            byte[] encoded = encodeBlueprintList(entries);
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

    /**
     * Strictly parses and re-encodes ONLY whitelisted HeXie custom block item data (ModelWorkbench,
     * FreePaint Panel/Roof/Omni, FreePlace) so arbitrary client NBT can never be smuggled onto items.
     */
    private static ItemStack buildSanitizedPickedPrototype(Item item, CompoundTag customTag) {
        if (customTag == null || customTag.isEmpty()) {
            return new ItemStack(item);
        }
        try {
            if (item instanceof ModelWorkbenchItem
                    && customTag.contains(ModelWorkbenchItem.COPIED_SCENE_KEY, Tag.TAG_COMPOUND)) {
                CompoundTag copyTag = customTag.getCompound(ModelWorkbenchItem.COPIED_SCENE_KEY);
                SceneConfig scene = WorkbenchNbtCodec.readScene(copyTag);
                if (scene != null && !scene.isEmpty()) {
                    Direction d = Direction.byName(copyTag.getString(ModelWorkbenchItem.SRC_FACING_KEY));
                    Direction srcFacing = (d != null && d.getAxis().isHorizontal()) ? d : Direction.NORTH;
                    Half srcHalf = copyTag.getBoolean(ModelWorkbenchItem.SRC_HALF_KEY) ? Half.TOP : Half.BOTTOM;
                    return ModelWorkbenchItem.withConfig(item, scene, srcFacing, srcHalf);
                }
            } else if (item instanceof FreePaintPanelBlockItem
                    && customTag.contains(FreePaintNbtCodec.PANEL_NBT_KEY, Tag.TAG_COMPOUND)) {
                PanelConfig cfg = FreePaintNbtCodec.readPanel(customTag.getCompound(FreePaintNbtCodec.PANEL_NBT_KEY));
                return FreePaintPanelBlockItem.withConfig(item, cfg);
            } else if (item instanceof FreePaintRoofBlockItem
                    && customTag.contains(FreePaintNbtCodec.ROOF_NBT_KEY, Tag.TAG_COMPOUND)) {
                RoofConfig cfg = FreePaintNbtCodec.readRoof(customTag.getCompound(FreePaintNbtCodec.ROOF_NBT_KEY));
                return FreePaintRoofBlockItem.withConfig(item, cfg);
            } else if (item instanceof FreePaintOmniBlockItem
                    && customTag.contains(FreePaintNbtCodec.OMNI_NBT_KEY, Tag.TAG_COMPOUND)) {
                OmniConfig cfg = FreePaintNbtCodec.readOmni(customTag.getCompound(FreePaintNbtCodec.OMNI_NBT_KEY));
                return FreePaintOmniBlockItem.withConfig(item, cfg);
            } else if (item instanceof FreePlaceItem
                    && customTag.contains(FreePlaceNbtCodec.COPIED_CONFIG_TAG, Tag.TAG_COMPOUND)) {
                FreePlaceConfig cfg = FreePlaceNbtCodec.readNbt(customTag.getCompound(FreePlaceNbtCodec.COPIED_CONFIG_TAG));
                ItemStack stack = new ItemStack(item);
                FreePlaceNbtCodec.writeCopiedConfig(stack, cfg);
                return stack;
            }
        } catch (RuntimeException ex) {
            LOGGER.debug("Rejected malformed custom NBT on blueprint pick for {}", item, ex);
        }
        return new ItemStack(item);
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
        if (player == null || fileName == null || fileName.isBlank() || file == null || !Files.isRegularFile(file)) {
            return;
        }
        try {
            long size = Files.size(file);
            if (size <= 0L) return;
            AssetHash hash = AssetHash.ofFile(file);
            long transferId = NEXT_TRANSFER_ID.getAndIncrement();
            OutgoingFileTransfer transfer = new OutgoingFileTransfer(
                    transferId, fileName, hash, size, STREAM_CHUNK_BYTES, file, false, previewOnly);
            OutgoingFileTransfer prev = SERVER_OUTGOING_DOWNLOADS.put(player.getUUID(), transfer);
            if (prev != null) prev.closeQuietly();
            sendDownloadInit(player, transfer);
        } catch (IOException ex) {
            LOGGER.warn("Failed starting blueprint download '{}'", fileName, ex);
        }
    }

    /** Backwards-compatible byte[] download entry point using ACK-windowed 256 KiB streaming. */
    public static void sendBlueprintDownloadChunks(ServerPlayer player, String fileName, byte[] rawBytes) {
        if (player == null || fileName == null || fileName.isBlank()
                || rawBytes == null || rawBytes.length == 0) {
            return;
        }
        AssetHash hash = AssetHash.ofBytes(rawBytes);
        long transferId = NEXT_TRANSFER_ID.getAndIncrement();
        OutgoingFileTransfer transfer = new OutgoingFileTransfer(
                transferId, fileName, hash, STREAM_CHUNK_BYTES, rawBytes);
        OutgoingFileTransfer prev = SERVER_OUTGOING_DOWNLOADS.put(player.getUUID(), transfer);
        if (prev != null) prev.closeQuietly();
        sendDownloadInit(player, transfer);
    }

    private static void sendDownloadInit(ServerPlayer player, OutgoingFileTransfer transfer) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(160);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeLong(transfer.transferId);
            out.writeUTF(transfer.fileName);
            out.writeUTF(transfer.hash.hex());
            out.writeLong(transfer.totalSize);
            out.writeInt(transfer.chunkSize);
            out.writeInt(transfer.totalChunks);
            out.writeBoolean(transfer.previewOnly);
            out.writeBoolean(transfer.deployment);
            HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_DOWNLOAD_INIT_S2C, baos.toByteArray());
        } catch (IOException ex) {
            LOGGER.warn("Failed sending blueprint download init {}", transfer.fileName, ex);
            SERVER_OUTGOING_DOWNLOADS.remove(player.getUUID(), transfer);
            transfer.closeQuietly();
        }
    }

    private static void sendAckToPlayer(ServerPlayer player, long transferId, int nextChunk, int windowChunks) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(24);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeLong(transferId);
            out.writeInt(nextChunk);
            out.writeInt(windowChunks);
            HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_TRANSFER_ACK_S2C, baos.toByteArray());
        } catch (IOException ignored) {}
    }

    private static void sendAckToServer(long transferId, int nextChunk, int windowChunks) {
        sendToServer(BLUEPRINT_TRANSFER_ACK_C2S, out -> {
            out.writeLong(transferId);
            out.writeInt(nextChunk);
            out.writeInt(windowChunks);
        });
    }

    private static void handleBlueprintImport(ServerPlayer player, byte[] payload) {
        if (requireMcIntoshMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            McIntosh128KMenu menu = requireMcIntoshMenu(player, containerId);
            if (menu == null) return;
            String fileName = in.readUTF();
            ItemStack mediaStack = menu.mediaStack();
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
            mediaItem.writeRef(mediaStack, imported);
            menu.updateMediaInPlace(player, mediaStack);
            menu.broadcastChanges();
            McIntoshDriveSounds.playStepperSeek(player.level(), menu.tablePos(), mediaItem.mediaKind());
            sendStatusKey(player, true, "message.hexie.builder.import_ok",
                    imported.mediaKind().name(), imported.title().isBlank() ? fileName : imported.title());
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.import_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintUploadInit(ServerPlayer player, byte[] payload) {
        // Pre-authenticate containerMenu instanceof McIntosh128KMenu && stillValid && !isSpectator
        // strictly BEFORE allocating temp staging files!
        if (requireMcIntoshMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            long transferId = in.readLong();
            int containerId = in.readInt();
            McIntosh128KMenu menu = requireMcIntoshMenu(player, containerId);
            if (menu == null) {
                sendAckToPlayer(player, transferId, -1, 0);
                return;
            }
            ItemStack mediaStack = menu.mediaStack();
            if (!(mediaStack.getItem() instanceof HarmonyMediaItem mediaItem)) {
                sendStatusKey(player, false, "message.hexie.builder.insert_media");
                sendAckToPlayer(player, transferId, -1, 0);
                return;
            }
            Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
            if (storeOpt.isEmpty()) {
                sendStatusKey(player, false, "message.hexie.builder.upload_failed", "Asset store unavailable");
                sendAckToPlayer(player, transferId, -1, 0);
                return;
            }
            ContentAssetStore store = storeOpt.get();
            String fileName = in.readUTF();
            String hashHex = in.readUTF();
            if (!AssetHash.isValidHex(hashHex)) {
                sendAckToPlayer(player, transferId, -1, 0);
                return;
            }
            AssetHash expectedHash = new AssetHash(hashHex);
            long totalSize = in.readLong();
            int chunkSize = in.readInt();
            int totalChunks = in.readInt();
            int maxChunk = NetworkChannel.MAX_PAYLOAD_BYTES - 1024;
            if (totalSize <= 0L || chunkSize <= 0 || chunkSize > maxChunk) {
                sendAckToPlayer(player, transferId, -1, 0);
                return;
            }
            long expectedChunks = (totalSize + (long) chunkSize - 1L) / (long) chunkSize;
            if (expectedChunks <= 0L || expectedChunks > Integer.MAX_VALUE || totalChunks != (int) expectedChunks) {
                sendAckToPlayer(player, transferId, -1, 0);
                return;
            }

            // SHA-256 deduplication: if server already stores this exact .crh blob, bind immediately (0 bytes transferred!)
            if (store.exists(expectedHash)) {
                try {
                    CrhArchive archive;
                    Optional<Path> existingFile = store.blobFilePath(expectedHash);
                    if (existingFile.isPresent()) {
                        archive = CrhArchiveCodec.decode(existingFile.get());
                    } else {
                        Optional<byte[]> existingBytes = store.get(expectedHash);
                        archive = existingBytes.isPresent() ? CrhArchiveCodec.decode(existingBytes.get()) : null;
                    }
                    if (archive != null) {
                        if (mediaItem.mediaKind() == StorageMediaRef.MediaKind.FLOPPY
                                && archive.kind() != CrhArchive.Kind.CARRIAGE) {
                            sendStatusKey(player, false, "message.hexie.builder.floppy_carriage_only");
                            sendAckToPlayer(player, transferId, -1, 0);
                            return;
                        }
                        for (var e : archive.embeddedAssets().entrySet()) {
                            store.putVerified(e.getValue().kind(), e.getKey(), e.getValue().bytes());
                            store.retain(e.getKey());
                        }
                        store.retain(expectedHash);
                        StorageMediaRef ref = StorageMediaRef.fromArchive(mediaItem.mediaKind(), expectedHash, archive);
                        mediaItem.writeRef(mediaStack, ref);
                        menu.updateMediaInPlace(player, mediaStack);
                        menu.broadcastChanges();
                        McIntoshDriveSounds.playStepperSeek(player.level(), menu.tablePos(), mediaItem.mediaKind());
                        sendStatusKey(player, true, "message.hexie.builder.upload_ok",
                                ref.title().isBlank() ? fileName : ref.title());
                        sendAckToPlayer(player, transferId, -1, 0);
                        return;
                    }
                } catch (Exception ignored) {
                    // Fall through to fresh upload if existing blob could not be decoded
                }
            }

            Path tempFile = Files.createTempFile("hexie-bp-up-", ".part");
            IncomingFileTransfer incoming = new IncomingFileTransfer(
                    transferId, containerId, fileName, expectedHash, totalSize, chunkSize, totalChunks, tempFile);
            IncomingFileTransfer prev = SERVER_INCOMING_UPLOADS.put(player.getUUID(), incoming);
            if (prev != null) prev.closeQuietly(true);
            sendAckToPlayer(player, transferId, 0, WINDOW_CHUNKS);
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.upload_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintUploadChunk(ServerPlayer player, byte[] payload) {
        if (requireMcIntoshMenu(player) == null) return;
        IncomingFileTransfer incoming = SERVER_INCOMING_UPLOADS.get(player.getUUID());
        if (incoming == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            long transferId = in.readLong();
            if (transferId != incoming.transferId) return;
            McIntosh128KMenu menu = requireMcIntoshMenu(player, incoming.containerId);
            if (menu == null) {
                SERVER_INCOMING_UPLOADS.remove(player.getUUID(), incoming);
                incoming.closeQuietly(true);
                sendAckToPlayer(player, transferId, -1, 0);
                return;
            }
            int chunkIdx = in.readInt();
            int sliceLen = in.readInt();
            if (chunkIdx != incoming.nextExpectedChunk) {
                throw new IOException("Out-of-order upload chunk " + chunkIdx + " != " + incoming.nextExpectedChunk);
            }
            long expectedLen = Math.min((long) incoming.chunkSize, incoming.totalSize - incoming.bytesWritten);
            if (sliceLen <= 0 || sliceLen != expectedLen) {
                throw new IOException("Invalid upload chunk size " + sliceLen + " != " + expectedLen);
            }
            byte[] slice = in.readNBytes(sliceLen);
            if (slice.length != sliceLen) {
                throw new IOException("Truncated upload chunk payload");
            }

            incoming.out.write(slice);
            incoming.sha256.update(slice);
            incoming.bytesWritten += sliceLen;
            incoming.nextExpectedChunk++;
            incoming.lastActivityMs = System.currentTimeMillis();

            if (incoming.nextExpectedChunk < incoming.totalChunks) {
                if (incoming.nextExpectedChunk % ACK_INTERVAL == 0
                        || incoming.totalChunks - incoming.nextExpectedChunk <= WINDOW_CHUNKS) {
                    sendAckToPlayer(player, transferId, incoming.nextExpectedChunk, WINDOW_CHUNKS);
                }
                return;
            }

            // Final chunk received: flush, verify SHA-256, decode & store from disk without full-file byte[]!
            SERVER_INCOMING_UPLOADS.remove(player.getUUID(), incoming);
            incoming.out.close();
            try {
                if (incoming.bytesWritten != incoming.totalSize) {
                    throw new IOException("Size mismatch: " + incoming.bytesWritten + " != " + incoming.totalSize);
                }
                AssetHash actual = AssetHash.ofDigest(incoming.sha256);
                if (!actual.equals(incoming.expectedHash)) {
                    throw new IOException("SHA-256 mismatch: expected " + incoming.expectedHash + ", got " + actual);
                }
                ItemStack mediaStack = menu.mediaStack();
                if (!(mediaStack.getItem() instanceof HarmonyMediaItem mediaItem)) {
                    sendStatusKey(player, false, "message.hexie.builder.insert_media");
                    return;
                }
                Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
                if (storeOpt.isEmpty()) {
                    sendStatusKey(player, false, "message.hexie.builder.upload_failed", "Asset store unavailable");
                    return;
                }
                CrhArchive archive = CrhArchiveCodec.decode(incoming.tempFile);
                if (mediaItem.mediaKind() == StorageMediaRef.MediaKind.FLOPPY
                        && archive.kind() != CrhArchive.Kind.CARRIAGE) {
                    sendStatusKey(player, false, "message.hexie.builder.floppy_carriage_only");
                    return;
                }
                ContentAssetStore store = storeOpt.get();
                List<AssetHash> retained = new ArrayList<>();
                try {
                    for (var e : archive.embeddedAssets().entrySet()) {
                        store.putVerified(e.getValue().kind(), e.getKey(), e.getValue().bytes());
                        store.retain(e.getKey());
                        retained.add(e.getKey());
                    }
                    AssetHash hash = store.putFromFile(AssetKind.CRH_ARCHIVE, incoming.expectedHash, incoming.tempFile);
                    store.retain(hash);
                    retained.add(hash);
                    StorageMediaRef ref = StorageMediaRef.fromArchive(mediaItem.mediaKind(), hash, archive);
                    mediaItem.writeRef(mediaStack, ref);
                    menu.updateMediaInPlace(player, mediaStack);
                    menu.broadcastChanges();
                    McIntoshDriveSounds.playStepperSeek(player.level(), menu.tablePos(), mediaItem.mediaKind());
                    sendStatusKey(player, true, "message.hexie.builder.upload_ok",
                            ref.title().isBlank() ? incoming.fileName : ref.title());
                } catch (Exception inner) {
                    store.releaseAll(retained);
                    throw inner;
                }
            } finally {
                Files.deleteIfExists(incoming.tempFile);
            }
        } catch (Exception ex) {
            SERVER_INCOMING_UPLOADS.remove(player.getUUID(), incoming);
            incoming.closeQuietly(true);
            sendAckToPlayer(player, incoming.transferId, -1, 0);
            sendStatusKey(player, false, "message.hexie.builder.upload_failed", safeMsg(ex));
        }
    }

    private static void handleDownloadAckFromClient(ServerPlayer player, byte[] payload) {
        OutgoingFileTransfer out = SERVER_OUTGOING_DOWNLOADS.get(player.getUUID());
        if (out == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            long transferId = in.readLong();
            int nextChunk = in.readInt();
            int window = in.readInt();
            if (transferId != out.transferId) return;
            if (nextChunk < 0 || window <= 0) {
                SERVER_OUTGOING_DOWNLOADS.remove(player.getUUID(), out);
                out.closeQuietly();
                return;
            }
            out.started = true;
            out.ackedNextChunk = Math.max(out.ackedNextChunk, nextChunk);
            out.windowChunks = Math.min(WINDOW_CHUNKS, window);
            out.lastActivityMs = System.currentTimeMillis();
            pumpServerDownload(player, out);
        } catch (IOException ignored) {}
    }

    private static void tickServerTransfers() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        long now = System.currentTimeMillis();

        if (!SERVER_OUTGOING_DOWNLOADS.isEmpty()) {
            for (var entry : SERVER_OUTGOING_DOWNLOADS.entrySet()) {
                UUID playerId = entry.getKey();
                OutgoingFileTransfer out = entry.getValue();
                if (now - out.lastActivityMs > TRANSFER_IDLE_TIMEOUT_MS) {
                    if (SERVER_OUTGOING_DOWNLOADS.remove(playerId, out)) {
                        out.closeQuietly();
                    }
                    continue;
                }
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                if (player == null) {
                    if (SERVER_OUTGOING_DOWNLOADS.remove(playerId, out)) {
                        out.closeQuietly();
                    }
                    continue;
                }
                pumpServerDownload(player, out);
            }
        }

        if (++serverTickCounter >= 20) {
            serverTickCounter = 0;
            for (var entry : SERVER_INCOMING_UPLOADS.entrySet()) {
                IncomingFileTransfer in = entry.getValue();
                if (now - in.lastActivityMs > TRANSFER_IDLE_TIMEOUT_MS) {
                    if (SERVER_INCOMING_UPLOADS.remove(entry.getKey(), in)) {
                        in.closeQuietly(true);
                    }
                }
            }
        }
    }

    private static void pumpServerDownload(ServerPlayer player, OutgoingFileTransfer out) {
        int sent = 0;
        while (sent < MAX_CHUNKS_PER_TICK && out.canSendMore()) {
            int idx = out.nextChunkToSend;
            try {
                byte[] slice = out.readChunk(idx);
                ByteArrayOutputStream baos = new ByteArrayOutputStream(slice.length + 24);
                try (DataOutputStream dos = new DataOutputStream(baos)) {
                    dos.writeLong(out.transferId);
                    dos.writeInt(idx);
                    dos.writeInt(slice.length);
                    dos.write(slice);
                }
                HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_DOWNLOAD_CHUNK_S2C, baos.toByteArray());
                out.nextChunkToSend++;
                out.lastActivityMs = System.currentTimeMillis();
                sent++;
            } catch (IOException ex) {
                LOGGER.warn("Failed sending blueprint download chunk {} of {}", idx, out.fileName, ex);
                SERVER_OUTGOING_DOWNLOADS.remove(player.getUUID(), out);
                out.closeQuietly();
                return;
            }
        }
        if (out.nextChunkToSend >= out.totalChunks) {
            SERVER_OUTGOING_DOWNLOADS.remove(player.getUUID(), out);
            out.closeQuietly();
        }
    }

    private static void handleUploadAckFromServer(byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            long transferId = in.readLong();
            int nextChunk = in.readInt();
            int window = in.readInt();
            synchronized (CLIENT_TRANSFER_LOCK) {
                OutgoingFileTransfer out = clientOutgoingUpload;
                if (out == null || out.transferId != transferId) return;
                if (nextChunk < 0 || window <= 0) {
                    out.closeQuietly();
                    clientOutgoingUpload = null;
                    return;
                }
                out.started = true;
                out.ackedNextChunk = Math.max(out.ackedNextChunk, nextChunk);
                out.windowChunks = Math.min(WINDOW_CHUNKS, window);
                out.lastActivityMs = System.currentTimeMillis();
            }
            tickClientTransfers();
        } catch (IOException ignored) {}
    }

    private static void tickClientTransfers() {
        long now = System.currentTimeMillis();
        synchronized (CLIENT_TRANSFER_LOCK) {
            if (clientIncomingDownload != null
                    && now - clientIncomingDownload.lastActivityMs > TRANSFER_IDLE_TIMEOUT_MS) {
                clientIncomingDownload.closeQuietly(true);
                clientIncomingDownload = null;
            }
            OutgoingFileTransfer out = clientOutgoingUpload;
            if (out == null) return;
            if (now - out.lastActivityMs > TRANSFER_IDLE_TIMEOUT_MS) {
                out.closeQuietly();
                clientOutgoingUpload = null;
                return;
            }
            int sent = 0;
            while (sent < MAX_CHUNKS_PER_TICK && out.canSendMore()) {
                int idx = out.nextChunkToSend;
                try {
                    byte[] slice = out.readChunk(idx);
                    sendToServer(BLUEPRINT_UPLOAD_CHUNK_C2S, dos -> {
                        dos.writeLong(out.transferId);
                        dos.writeInt(idx);
                        dos.writeInt(slice.length);
                        dos.write(slice);
                    });
                    out.nextChunkToSend++;
                    out.lastActivityMs = now;
                    sent++;
                } catch (IOException ex) {
                    LOGGER.warn("Failed reading local blueprint chunk {} of {}", idx, out.fileName, ex);
                    out.closeQuietly();
                    clientOutgoingUpload = null;
                    clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.local_read_failed",
                            safeMsg(ex)));
                    return;
                }
            }
            if (out.nextChunkToSend >= out.totalChunks) {
                out.closeQuietly();
                clientOutgoingUpload = null;
            }
        }
    }

    private static void handleBlueprintDownloadInitClient(byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            long transferId = in.readLong();
            String fileName = in.readUTF();
            String hashHex = in.readUTF();
            if (!AssetHash.isValidHex(hashHex)) {
                sendAckToServer(transferId, -1, 0);
                return;
            }
            AssetHash expectedHash = new AssetHash(hashHex);
            long totalSize = in.readLong();
            int chunkSize = in.readInt();
            int totalChunks = in.readInt();
            boolean previewOnly = in.available() > 0 && in.readBoolean();
            boolean deployment = previewOnly && in.available() > 0 && in.readBoolean();
            int maxChunk = NetworkChannel.MAX_PAYLOAD_BYTES - 1024;
            if (totalSize <= 0L || chunkSize <= 0 || chunkSize > maxChunk) {
                sendAckToServer(transferId, -1, 0);
                return;
            }
            long expectedChunks = (totalSize + (long) chunkSize - 1L) / (long) chunkSize;
            if (expectedChunks <= 0L || expectedChunks > Integer.MAX_VALUE || totalChunks != (int) expectedChunks) {
                sendAckToServer(transferId, -1, 0);
                return;
            }

            if (previewOnly) {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    Path cachedOrLocal = deployment ? cachedDeployArchive(expectedHash)
                            : ClientSideHooks.findCachedOrLocalPreview(fileName, totalSize, expectedHash);
                    if (cachedOrLocal != null) {
                        sendAckToServer(transferId, -1, 0);
                        if (!deployment) clientSink.onServerBlueprintPreviewReady(fileName, cachedOrLocal);
                        return;
                    }
                }
                Path tempFile = Files.createTempFile("hexie-bp-preview-", ".crh");
                tempFile.toFile().deleteOnExit();
                IncomingFileTransfer incoming = new IncomingFileTransfer(
                        transferId, -1, fileName, expectedHash, totalSize, chunkSize, totalChunks, tempFile, true);
                incoming.deployment = deployment;
                synchronized (CLIENT_TRANSFER_LOCK) {
                    if (clientIncomingDownload != null) {
                        clientIncomingDownload.closeQuietly(true);
                    }
                    clientIncomingDownload = incoming;
                }
                sendAckToServer(transferId, 0, WINDOW_CHUNKS);
                return;
            }

            // Local SHA-256 deduplication: skip transfer if client already has the exact file locally
            if (FMLEnvironment.dist == Dist.CLIENT
                    && ClientSideHooks.hasMatchingLocalBlueprint(fileName, totalSize, expectedHash)) {
                sendAckToServer(transferId, -1, 0);
                clientSink.onBlueprintDownloadedFile(fileName);
                return;
            }

            Path tempFile = Files.createTempFile("hexie-bp-dl-", ".part");
            IncomingFileTransfer incoming = new IncomingFileTransfer(
                    transferId, -1, fileName, expectedHash, totalSize, chunkSize, totalChunks, tempFile, false);
            synchronized (CLIENT_TRANSFER_LOCK) {
                if (clientIncomingDownload != null) {
                    clientIncomingDownload.closeQuietly(true);
                }
                clientIncomingDownload = incoming;
            }
            sendAckToServer(transferId, 0, WINDOW_CHUNKS);
        } catch (Exception ex) {
            LOGGER.warn("Failed handling blueprint download init", ex);
        }
    }

    private static void handleBlueprintDownloadChunkClient(byte[] payload) {
        IncomingFileTransfer incoming;
        synchronized (CLIENT_TRANSFER_LOCK) {
            incoming = clientIncomingDownload;
        }
        if (incoming == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            long transferId = in.readLong();
            if (transferId != incoming.transferId) return;
            int chunkIdx = in.readInt();
            int sliceLen = in.readInt();
            if (chunkIdx != incoming.nextExpectedChunk) {
                throw new IOException("Out-of-order download chunk " + chunkIdx + " != " + incoming.nextExpectedChunk);
            }
            long expectedLen = Math.min((long) incoming.chunkSize, incoming.totalSize - incoming.bytesWritten);
            if (sliceLen <= 0 || sliceLen != expectedLen) {
                throw new IOException("Invalid download chunk size " + sliceLen + " != " + expectedLen);
            }
            byte[] slice = in.readNBytes(sliceLen);
            if (slice.length != sliceLen) {
                throw new IOException("Truncated download chunk payload");
            }

            incoming.out.write(slice);
            incoming.sha256.update(slice);
            incoming.bytesWritten += sliceLen;
            incoming.nextExpectedChunk++;
            incoming.lastActivityMs = System.currentTimeMillis();

            if (incoming.nextExpectedChunk < incoming.totalChunks) {
                if (incoming.nextExpectedChunk % ACK_INTERVAL == 0
                        || incoming.totalChunks - incoming.nextExpectedChunk <= WINDOW_CHUNKS) {
                    sendAckToServer(transferId, incoming.nextExpectedChunk, WINDOW_CHUNKS);
                }
                return;
            }

            synchronized (CLIENT_TRANSFER_LOCK) {
                if (clientIncomingDownload == incoming) {
                    clientIncomingDownload = null;
                }
            }
            incoming.out.close();
            boolean keepPreviewTemp = false;
            try {
                if (incoming.bytesWritten != incoming.totalSize) {
                    throw new IOException("Download size mismatch: " + incoming.bytesWritten + " != " + incoming.totalSize);
                }
                AssetHash actual = AssetHash.ofDigest(incoming.sha256);
                if (!actual.equals(incoming.expectedHash)) {
                    throw new IOException("Download SHA-256 mismatch: expected " + incoming.expectedHash + ", got " + actual);
                }
                CrhArchiveCodec.readHeader(incoming.tempFile);
                if (incoming.previewOnly) {
                    Path previewFile = incoming.tempFile;
                    if (FMLEnvironment.dist == Dist.CLIENT) {
                        ClientSideHooks.registerPreviewFile(incoming.expectedHash, previewFile);
                    }
                    keepPreviewTemp = true;
                    if (!incoming.deployment) clientSink.onServerBlueprintPreviewReady(incoming.fileName, previewFile);
                } else {
                    if (FMLEnvironment.dist == Dist.CLIENT) {
                        ClientSideHooks.moveLocalBlueprint(incoming.fileName, incoming.tempFile);
                    }
                    clientSink.onBlueprintDownloadedFile(incoming.fileName);
                }
            } finally {
                if (!keepPreviewTemp) {
                    Files.deleteIfExists(incoming.tempFile);
                }
            }
        } catch (Exception ex) {
            synchronized (CLIENT_TRANSFER_LOCK) {
                if (clientIncomingDownload == incoming) {
                    clientIncomingDownload = null;
                }
            }
            incoming.closeQuietly(true);
            sendAckToServer(incoming.transferId, -1, 0);
            LOGGER.warn("Failed decoding blueprint download chunk", ex);
            clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.local_save_failed",
                    safeMsg(ex)));
        }
    }

    private static void handleBenchConfig(ServerPlayer player, byte[] payload) {
        if (player.containerMenu instanceof McIntosh128KMenu menu) {
            handleMediaEdit(player, menu, payload);
            return;
        }
        if (requireBenchMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            if (requireBenchMenu(player, containerId, pos) == null) return;
            String title = in.readUTF();
            if (title.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > CrhArchiveCodec.MAX_TITLE_BYTES) return;
            int floorH = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT,
                    Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, in.readInt()));
            int widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X,
                    Math.min(CarriageAssemblyBench.MAX_WIDTH_X, in.readInt()));
            int heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y,
                    Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, in.readInt()));
            int lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z,
                    Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, in.readInt()));
            Boolean requestedXAxis = in.available() > 0 ? in.readBoolean() : null;
            String trainName = in.available() > 0 ? in.readUTF() : null;
            Integer requestedOffsetX = null;
            Integer requestedOffsetY = null;
            Integer requestedOffsetZ = null;
            if (in.available() >= 12) {
                requestedOffsetX = Math.max(CarriageAssemblyBench.MIN_OFFSET,
                        Math.min(CarriageAssemblyBench.MAX_OFFSET, in.readInt()));
                requestedOffsetY = Math.max(CarriageAssemblyBench.MIN_OFFSET,
                        Math.min(CarriageAssemblyBench.MAX_OFFSET, in.readInt()));
                requestedOffsetZ = Math.max(CarriageAssemblyBench.MIN_OFFSET,
                        Math.min(CarriageAssemblyBench.MAX_OFFSET, in.readInt()));
            }
            boolean immediateOffsetOnly = in.available() > 0 && in.readBoolean();
            if (in.available() != 0 || (trainName != null && !trainName.strip().equals(TrainName.normalize(trainName)))) return;

            if (!(player.level().getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be)) return;
            CarriageAssemblyBench currentBench = be.bench();
            int ox = requestedOffsetX != null ? requestedOffsetX : currentBench.offsetX();
            int oy = requestedOffsetY != null ? requestedOffsetY : currentBench.offsetY();
            int oz = requestedOffsetZ != null ? requestedOffsetZ : currentBench.offsetZ();
            Direction curDir = be.facing();
            Direction nextDir = curDir;
            if (requestedXAxis != null) {
                Direction.Axis targetAxis = requestedXAxis ? Direction.Axis.X : Direction.Axis.Z;
                if (curDir.getAxis() != targetAxis) {
                    nextDir = targetAxis == Direction.Axis.X
                            ? (curDir == Direction.SOUTH ? Direction.WEST : Direction.EAST)
                            : (curDir == Direction.WEST ? Direction.SOUTH : Direction.NORTH);
                }
            }
            Face targetFace = NeoForgeLevelBlockSpace.toFace(nextDir);
            if (currentBench.wouldContainBenchPos(targetFace, widthX, heightY, lengthZ, ox, oy, oz)) {
                sendBenchState(player, currentBench);
                sendStatusKey(player, false, "message.hexie.builder.bench_offset_self_overlap");
                return;
            }
            be.snapshotVoidHelpersBeforeGeometryChange(player.level());
            if (requestedXAxis != null) {
                be.setAxis(player.level(), requestedXAxis ? Direction.Axis.X : Direction.Axis.Z);
            }
            CarriageAssemblyBench bench = be.bench();
            bench.configure(title, floorH, widthX, heightY, lengthZ, ox, oy, oz);
            if (trainName != null) bench.setTrainName(trainName);
            be.alignBogeysInBox(player.level());
            be.reconcileVoidHelpers(player.level(), false);
            be.syncToClients();
            sendBenchState(player, bench);
            if (!immediateOffsetOnly) {
                sendStatusKey(player, true, "message.hexie.builder.bench_saved",
                        Integer.toString(widthX), Integer.toString(heightY), Integer.toString(lengthZ), Integer.toString(floorH));
            }
        } catch (Exception ex) {
            LOGGER.warn("Invalid bench config packet from {}", player.getGameProfile().getName(), ex);
            sendStatusKey(player, false, "message.hexie.builder.save_failed", safeMsg(ex));
        }
    }

    private static void handleBenchEject(ServerPlayer player, byte[] payload) {
        if (requireBenchMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            if (requireBenchMenu(player, containerId, pos) == null) return;
            if (!(player.level().getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be)) return;
            CarriageAssemblyBench bench = be.bench();
            if (bench.slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                sendBenchState(player, bench);
                sendStatusKey(player, false, "message.hexie.builder.bench_no_floppy");
                return;
            }
            var res = be.extractFloppyStack(player.level(), player.getGameProfile().getName());
            if (res.success() && !res.floppy().isEmpty()) {
                ItemStack out = res.floppy();
                if (!player.getInventory().add(out)) {
                    player.drop(out, false);
                }
                if (player.containerMenu instanceof AssemblyBenchMenu activeMenu) {
                    activeMenu.syncFloppySlotFromBench();
                    activeMenu.broadcastFullState();
                }
                sendBenchState(player, bench);
                sendStatus(player, true, res.message());
            } else {
                sendBenchState(player, bench);
                sendStatus(player, false, res.message());
            }
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.eject_failed", safeMsg(ex));
        }
    }

    private static void handleBenchClearConflicts(ServerPlayer player, byte[] payload) {
        if (requireBenchMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            if (requireBenchMenu(player, containerId, pos) == null) return;
            if (!(player.level().getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be)) return;
            be.bench().clearConflicts();
            be.syncToClients();
            sendBenchState(player, be.bench());
            sendStatusKey(player, true, "message.hexie.builder.conflicts_cleared");
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.action_failed", safeMsg(ex));
        }
    }

    private static void handleBenchOverwriteResponse(ServerPlayer player, byte[] payload) {
        if (requireBenchMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            AssemblyBenchMenu menu = requireBenchMenu(player, containerId, pos);
            if (menu == null) return;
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
        ByteArrayOutputStream baos = new ByteArrayOutputStream(36);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeInt(containerId);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
            out.writeInt(requestId);
            out.writeInt(Math.max(0, occupiedCount));
            out.writeByte(confirmKind & 0xFF);
        } catch (IOException ex) {
            LOGGER.debug("Failed to encode bench overwrite confirm", ex);
            return;
        }
        HexieCore.network().sendToPlayer(player.getUUID(), BENCH_OVERWRITE_CONFIRM_S2C, baos.toByteArray());
    }

    static void sendBenchCreateMorph(ServerPlayer player, int containerId, BlockPos pos) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(20);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeInt(containerId);
            out.writeInt(pos.getX());
            out.writeInt(pos.getY());
            out.writeInt(pos.getZ());
        } catch (IOException ex) {
            LOGGER.debug("Failed to encode bench create morph", ex);
            return;
        }
        HexieCore.network().sendToPlayer(player.getUUID(), BENCH_CREATE_MORPH_S2C, baos.toByteArray());
    }

    static void sendBenchState(ServerPlayer player, CarriageAssemblyBench bench) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeByte(bench.slotState().ordinal());
            out.writeInt(bench.lastConflicts().size());
            out.writeUTF(bench.carriageTitle() == null ? "" : bench.carriageTitle());
            out.writeInt(bench.floorHeight());
            out.writeInt(bench.widthX());
            out.writeInt(bench.heightY());
            out.writeInt(bench.lengthZ());
            out.writeBoolean(AssemblyBenchMenu.isXAxis(bench.benchFacing()));
            out.writeUTF(bench.trainName());
            out.writeInt(bench.offsetX());
            out.writeInt(bench.offsetY());
            out.writeInt(bench.offsetZ());
        } catch (IOException ex) {
            LOGGER.debug("Failed to encode bench state update", ex);
            return;
        }
        HexieCore.network().sendToPlayer(player.getUUID(), BENCH_STATE_S2C, baos.toByteArray());
    }

    private static String safeMsg(Throwable ex) {
        return ex == null || ex.getMessage() == null ? "" : ex.getMessage();
    }

    static void sendStatusKey(ServerPlayer player, boolean success, String key, String... args) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeBoolean(success);
            out.writeBoolean(true);
            out.writeUTF(key == null ? "" : key);
            int n = args == null ? 0 : Math.min(8, args.length);
            out.writeByte(n);
            for (int i = 0; i < n; i++) out.writeUTF(args[i] == null ? "" : args[i]);
        } catch (IOException ex) {
            LOGGER.debug("Failed to encode builder status key", ex);
        }
        HexieCore.network().sendToPlayer(player.getUUID(), BUILDER_STATUS_S2C, baos.toByteArray());
    }

    static void sendStatus(ServerPlayer player, boolean success, String message) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeBoolean(success);
            out.writeBoolean(false);
            out.writeUTF(message == null ? "" : message);
            out.writeByte(0);
        } catch (IOException ex) {
            LOGGER.debug("Failed to encode builder status message", ex);
        }
        HexieCore.network().sendToPlayer(player.getUUID(), BUILDER_STATUS_S2C, baos.toByteArray());
    }

    private static byte[] encodeBlueprintList(List<BlueprintEntry> entries) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeInt(entries.size());
            for (BlueprintEntry e : entries) {
                out.writeUTF(e.fileName());
                out.writeByte(e.kind().ordinal());
                out.writeUTF(e.title() == null ? "" : e.title());
                out.writeInt(e.carriageCount());
                out.writeLong(e.fileSizeBytes());
            }
            // Optional trailing credits preserve the original per-entry layout.
            for (BlueprintEntry e : entries) {
                out.writeUTF(e.author());
            }
        }
        return baos.toByteArray();
    }

    private static List<BlueprintEntry> decodeBlueprintList(byte[] payload) {
        List<BlueprintEntry> list = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int total = in.readInt();
            int count = Math.max(0, Math.min(2048, total));
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                int kindOrd = in.readUnsignedByte();
                CrhArchive.Kind kind = kindOrd < CrhArchive.Kind.values().length
                        ? CrhArchive.Kind.values()[kindOrd] : CrhArchive.Kind.CARRIAGE;
                String title = in.readUTF();
                int cars = in.readInt();
                long size = in.readLong();
                list.add(new BlueprintEntry(name, kind, title, "", cars, size));
            }
            if (in.available() > 0 && count == total) {
                for (int i = 0; i < count; i++) {
                    BlueprintEntry e = list.get(i);
                    list.set(i, new BlueprintEntry(e.fileName(), e.kind(), e.title(), in.readUTF(),
                            e.carriageCount(), e.fileSizeBytes()));
                }
            }
        } catch (IOException ex) {
            LOGGER.debug("Failed to decode blueprint list payload", ex);
        }
        return list;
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

    private static void sendToServer(PacketId id, Writer writer) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writer.write(out);
            out.flush();
            HexieCore.network().sendToServer(id, baos.toByteArray());
        } catch (IOException ex) {
            LOGGER.error("Failed encoding builder packet {}", id, ex);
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

        private static boolean isPngMagic(byte[] bytes) {
            return bytes != null && bytes.length >= 8
                    && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50
                    && bytes[2] == 0x4E && bytes[3] == 0x47
                    && bytes[4] == 0x0D && bytes[5] == 0x0A
                    && bytes[6] == 0x1A && bytes[7] == 0x0A;
        }

        private static boolean isGzipMagic(byte[] bytes) {
            return bytes != null && bytes.length >= 2
                    && (bytes[0] & 0xFF) == 0x1F && (bytes[1] & 0xFF) == 0x8B;
        }

        /**
         * Ensures any client-cached ModelWorkbench (.hxmb + nested .png) or FreePaint (.png) blobs
         * referenced by a picked CarriageFlow item are uploaded to the server before placement.
         */
        static boolean ensurePickedItemAssetsUploaded(ItemStack stack) {
            if (stack == null || stack.isEmpty()) return true;
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null || mc.player == null || !mc.player.isCreative()) return true;

            Item item = stack.getItem();
            if (item instanceof ModelWorkbenchItem && ModelWorkbenchItem.hasCopiedScene(stack)) {
                SceneConfig cfg = ModelWorkbenchItem.readCopiedScene(stack);
                if (cfg == null || cfg.isEmpty()) return true;
                for (String hash : cfg.referencedAssetHashes()) {
                    if (hash == null || hash.isEmpty()) continue;
                    byte[] bytes = willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache.getCachedBlob(hash);
                    if (bytes == null || bytes.length == 0) continue;
                    if (isPngMagic(bytes)) {
                        if (!CustomNetworkHandlers.sendAssetUpload(AssetKind.WORKBENCH_PNG, hash, bytes)) return false;
                    } else {
                        if (!CustomNetworkHandlers.sendAssetUpload(AssetKind.WORKBENCH_MESH, hash, bytes)) return false;
                        if (isGzipMagic(bytes)) {
                            try {
                                WorkbenchMeshData mesh = WorkbenchMeshData.decodeGzip(bytes);
                                for (String texHash : mesh.referencedTextureHashes()) {
                                    if (texHash == null || texHash.isEmpty()) continue;
                                    byte[] texBytes = willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache
                                            .getCachedBlob(texHash);
                                    if (texBytes != null && texBytes.length > 0
                                            && !CustomNetworkHandlers.sendAssetUpload(AssetKind.WORKBENCH_PNG, texHash, texBytes)) {
                                        return false;
                                    }
                                }
                            } catch (Exception ex) {
                                LOGGER.debug("Could not inspect nested workbench textures for {}", hash, ex);
                            }
                        }
                    }
                }
                return true;
            }

            Set<String> paintHashes = null;
            if (item instanceof FreePaintPanelBlockItem) {
                CompoundTag tag = ItemData.getTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY);
                if (tag != null && !tag.isEmpty()) {
                    paintHashes = FreePaintNbtCodec.readPanel(tag).allReferencedHashes();
                }
            } else if (item instanceof FreePaintRoofBlockItem) {
                CompoundTag tag = ItemData.getTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY);
                if (tag != null && !tag.isEmpty()) {
                    paintHashes = FreePaintNbtCodec.readRoof(tag).allReferencedHashes();
                }
            } else if (item instanceof FreePaintOmniBlockItem) {
                CompoundTag tag = ItemData.getTagElement(stack, FreePaintNbtCodec.OMNI_NBT_KEY);
                if (tag != null && !tag.isEmpty()) {
                    paintHashes = FreePaintNbtCodec.readOmni(tag).allReferencedHashes();
                }
            }
            if (paintHashes != null && !paintHashes.isEmpty()) {
                for (String hash : paintHashes) {
                    if (hash == null || hash.isEmpty()) continue;
                    if (willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache.serverKnowsHash(hash)) {
                        continue;
                    }
                    byte[] png = willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache
                            .getVerifiedPaintBlob(hash);
                    if (png == null) {
                        png = willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache.getCachedBlob(hash);
                    }
                    if (png != null && png.length > 0
                            && !CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, hash, png)) return false;
                }
            }
            return true;
        }

        private static BlueprintTableService localService() {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            Path dir = (mc != null && mc.gameDirectory != null) ? mc.gameDirectory.toPath() : Path.of(".");
            return new BlueprintTableService(dir);
        }

        static Path findCachedOrLocalPreview(String fileName, long expectedSize, AssetHash expectedHash) {
            Path cached = PREVIEW_CACHE.get(expectedHash);
            if (cached != null) {
                try {
                    if (Files.isRegularFile(cached) && Files.size(cached) == expectedSize) {
                        return cached;
                    }
                } catch (IOException ignored) {}
                PREVIEW_CACHE.remove(expectedHash, cached);
            }
            try {
                Path target = localService().resolveSafeFile(fileName);
                if (Files.isRegularFile(target) && Files.size(target) == expectedSize
                        && AssetHash.ofFile(target).equals(expectedHash)) {
                    return target;
                }
            } catch (Exception ignored) {}
            return null;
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

        static boolean hasMatchingLocalBlueprint(String fileName, long expectedSize, AssetHash expectedHash) {
            try {
                Path target = localService().resolveSafeFile(fileName);
                if (!Files.isRegularFile(target) || Files.size(target) != expectedSize) {
                    return false;
                }
                return AssetHash.ofFile(target).equals(expectedHash);
            } catch (Exception ignored) {
                return false;
            }
        }

        static void moveLocalBlueprint(String fileName, Path tempFile) throws IOException {
            BlueprintTableService local = localService();
            Files.createDirectories(local.blueprintsDirectory());
            Path out = local.resolveSafeFile(fileName);
            try {
                Files.move(tempFile, out, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveFailed) {
                Files.copy(tempFile, out, StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(tempFile);
            }
        }
    }
}
