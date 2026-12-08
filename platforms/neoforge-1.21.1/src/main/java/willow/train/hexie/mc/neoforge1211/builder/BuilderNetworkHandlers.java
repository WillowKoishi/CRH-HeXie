package willow.train.hexie.mc.neoforge1211.builder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetChunkTransfer;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.blueprint.BlueprintTableService;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Pure-V3 API-1 network handlers for Z6 Builder ({@link BlueprintTableMenu} bidirectional chunked
 * {@code .crh} transfer over Z0 {@link AssetChunkTransfer} + {@code ContentAssetStore}, plus
 * {@link AssemblyBenchMenu} capture bounds / floor height / pack &amp; eject controls).
 *
 * <p>Pre-authenticates {@code containerMenu instanceof BlueprintTableMenu/AssemblyBenchMenu &&
 * stillValid && !isSpectator} strictly BEFORE upload staging or {@code listBlueprints}, clears
 * transient chunk staging ONLY on {@link PlayerEvent.PlayerLoggedOutEvent},
 * {@link ServerStoppingEvent}, and client {@code LoggingOut} (NEVER {@code ChunkEvent.Unload}),
 * and strictly obeys Negative Ban #6: zero raw archive bytes ever touch ItemStack NBT.
 */
public final class BuilderNetworkHandlers {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Builder-Net");

    public static final PacketId BLUEPRINT_LIST_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_list_c2s");
    public static final PacketId BLUEPRINT_LIST_S2C = new PacketId(HexieCore.MOD_ID, "builder/blueprint_list_s2c");
    public static final PacketId BLUEPRINT_EXPORT_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_export_c2s");
    public static final PacketId BLUEPRINT_IMPORT_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_import_c2s");
    public static final PacketId BLUEPRINT_UPLOAD_CHUNK_C2S = new PacketId(HexieCore.MOD_ID, "builder/blueprint_upload_chunk_c2s");
    public static final PacketId BLUEPRINT_DOWNLOAD_CHUNK_S2C = new PacketId(HexieCore.MOD_ID, "builder/blueprint_download_chunk_s2c");
    public static final PacketId BUILDER_STATUS_S2C = new PacketId(HexieCore.MOD_ID, "builder/status_s2c");

    public static final PacketId BENCH_CONFIG_C2S = new PacketId(HexieCore.MOD_ID, "builder/bench_config_c2s");
    public static final PacketId BENCH_EJECT_C2S = new PacketId(HexieCore.MOD_ID, "builder/bench_eject_c2s");
    public static final PacketId BENCH_CLEAR_CONFLICTS_C2S = new PacketId(HexieCore.MOD_ID, "builder/bench_clear_conflicts_c2s");
    public static final PacketId BENCH_STATE_S2C = new PacketId(HexieCore.MOD_ID, "builder/bench_state_s2c");
    public static final PacketId MEDIA_FLIP_DEPLOY_C2S = new PacketId(HexieCore.MOD_ID, "builder/media_flip_deploy_c2s");

    public interface ClientSink {
        void onBlueprintList(List<BlueprintEntry> entries);
        void onStatusMessage(boolean success, Component message);
        default void onBlueprintDownloaded(String fileName, byte[] rawCrhBytes) {}
        default void onBenchState(CarriageAssemblyBench.SlotState slotState, int conflictCount,
                                  String title, int floorHeight, int widthX, int heightY, int lengthZ) {}
    }

    private static final Map<UUID, AssetChunkTransfer> SERVER_UPLOAD_TRANSFERS = new ConcurrentHashMap<>();
    private static final AssetChunkTransfer CLIENT_DOWNLOAD_TRANSFER = new AssetChunkTransfer();
    private static final AssetChunkTransfer CHUNK_SPLITTER = new AssetChunkTransfer();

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

    /** Clears transient upload staging for one departing player (called on logout, NEVER chunk unload). */
    public static void clearPlayerUploadStaging(UUID playerId) {
        if (playerId == null) return;
        AssetChunkTransfer transfer = SERVER_UPLOAD_TRANSFERS.remove(playerId);
        if (transfer != null) {
            transfer.clear();
        }
    }

    /** Clears all transient server-side upload staging (called on server stop, NEVER chunk unload). */
    public static void clearAllServerUploadStaging() {
        for (AssetChunkTransfer transfer : SERVER_UPLOAD_TRANSFERS.values()) {
            transfer.clear();
        }
        SERVER_UPLOAD_TRANSFERS.clear();
    }

    /** Clears transient client-side download staging and resets sink (called on client disconnect, NEVER chunk unload). */
    public static void clearClientDownloadStaging() {
        CLIENT_DOWNLOAD_TRANSFER.clear();
        clientSink = NOOP_SINK;
    }

    public static synchronized void register() {
        if (registered) return;
        registered = true;

        registerC2S(BLUEPRINT_LIST_C2S, (player, payload) -> sendBlueprintList(player));
        registerC2S(BLUEPRINT_EXPORT_C2S, BuilderNetworkHandlers::handleBlueprintExport);
        registerC2S(BLUEPRINT_IMPORT_C2S, BuilderNetworkHandlers::handleBlueprintImport);
        registerC2S(BLUEPRINT_UPLOAD_CHUNK_C2S, BuilderNetworkHandlers::handleBlueprintUploadChunk);
        registerC2S(BENCH_CONFIG_C2S, BuilderNetworkHandlers::handleBenchConfig);
        registerC2S(BENCH_EJECT_C2S, BuilderNetworkHandlers::handleBenchEject);
        registerC2S(BENCH_CLEAR_CONFLICTS_C2S, BuilderNetworkHandlers::handleBenchClearConflicts);

        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_LIST_S2C, (ctx, payload) -> {
            List<BlueprintEntry> entries = decodeBlueprintList(payload);
            clientSink.onBlueprintList(entries);
        });
        HexieCore.network().register(PacketDirection.S2C, BLUEPRINT_DOWNLOAD_CHUNK_S2C, (ctx, payload) -> {
            handleBlueprintDownloadChunkClient(payload);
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
                clientSink.onBenchState(st, conflicts, title, floorH, wx, hy, lz);
            } catch (IOException ex) {
                LOGGER.debug("Failed to decode bench state payload", ex);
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
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientSideHooks.installDisconnectHook();
        }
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

    /**
     * Streams a client-local {@code hexie_blueprints/*.crh} file to the server in verified 24 KiB chunks
     * via Z0 {@link AssetChunkTransfer} so dedicated-server players can write local blueprints onto media.
     */
    public static void uploadLocalBlueprintChunked(int containerId, String fileName, byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0 || rawBytes.length > AssetKind.CRH_ARCHIVE.maxBytes()) {
            clientSink.onStatusMessage(false, Component.translatable("message.hexie.builder.file_too_large"));
            return;
        }
        List<AssetChunkTransfer.Chunk> chunks = CHUNK_SPLITTER.split(AssetKind.CRH_ARCHIVE, rawBytes);
        for (AssetChunkTransfer.Chunk c : chunks) {
            sendToServer(BLUEPRINT_UPLOAD_CHUNK_C2S, out -> {
                out.writeInt(containerId);
                out.writeUTF(fileName == null ? "upload.crh" : fileName.trim());
                out.writeUTF(c.expectedHash().hex());
                out.writeInt(c.totalSize());
                out.writeInt(c.chunkIndex());
                out.writeInt(c.totalChunks());
                byte[] slice = c.data();
                out.writeInt(slice.length);
                out.write(slice);
            });
        }
    }

    public static void sendBenchConfig(int containerId, BlockPos pos, String title,
                                       int floorHeight, int widthX, int heightY, int lengthZ) {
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

    // ---- Server-side pre-authentication helpers ----

    private static BlueprintTableMenu requireBlueprintMenu(ServerPlayer player) {
        if (player == null || player.isSpectator()) return null;
        if (!(player.containerMenu instanceof BlueprintTableMenu menu)) return null;
        return menu.stillValid(player) ? menu : null;
    }

    private static BlueprintTableMenu requireBlueprintMenu(ServerPlayer player, int containerId) {
        BlueprintTableMenu menu = requireBlueprintMenu(player);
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
        if (requireBlueprintMenu(player) == null) return;
        try {
            List<BlueprintEntry> entries = NeoForgeHexieServerState.blueprintService().listBlueprints();
            byte[] encoded = encodeBlueprintList(entries);
            HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_LIST_S2C, encoded);
        } catch (IOException ex) {
            sendStatusKey(player, false, "message.hexie.builder.list_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintExport(ServerPlayer player, byte[] payload) {
        if (requireBlueprintMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlueprintTableMenu menu = requireBlueprintMenu(player, containerId);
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
                    ? BlueprintTableBlock.sanitizeDefaultFileName(ref.title(), ref.archiveHash().hex())
                    : requestedName;
            Path outPath = NeoForgeHexieServerState.blueprintService().exportToFile(ref, fileName, store);
            // Stream verified .crh bytes back to client via chunked AssetChunkTransfer for client-local saving
            byte[] rawBytes = Files.readAllBytes(outPath);
            sendBlueprintDownloadChunks(player, outPath.getFileName().toString(), rawBytes);
            sendStatusKey(player, true, "message.hexie.builder.export_ok", outPath.getFileName().toString());
            sendBlueprintList(player);
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.export_failed", safeMsg(ex));
        }
    }

    /**
     * Streams verified {@code .crh} archive bytes to {@code player} in 24 KiB SHA-256-verified chunks
     * over {@link #BLUEPRINT_DOWNLOAD_CHUNK_S2C} for client-local {@code hexie_blueprints/} saving
     * (used by both {@link BlueprintTableMenu} GUI export and {@link BlueprintTableBlock} Shift+RMB sneak-export).
     */
    public static void sendBlueprintDownloadChunks(ServerPlayer player, String fileName, byte[] rawBytes) {
        if (player == null || fileName == null || fileName.isBlank()
                || rawBytes == null || rawBytes.length == 0 || rawBytes.length > AssetKind.CRH_ARCHIVE.maxBytes()) {
            return;
        }
        List<AssetChunkTransfer.Chunk> chunks = CHUNK_SPLITTER.split(AssetKind.CRH_ARCHIVE, rawBytes);
        for (AssetChunkTransfer.Chunk c : chunks) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(c.data().length + 96);
            try (DataOutputStream out = new DataOutputStream(baos)) {
                out.writeUTF(fileName);
                out.writeUTF(c.expectedHash().hex());
                out.writeInt(c.totalSize());
                out.writeInt(c.chunkIndex());
                out.writeInt(c.totalChunks());
                byte[] slice = c.data();
                out.writeInt(slice.length);
                out.write(slice);
                HexieCore.network().sendToPlayer(player.getUUID(), BLUEPRINT_DOWNLOAD_CHUNK_S2C, baos.toByteArray());
            } catch (IOException ex) {
                LOGGER.warn("Failed sending blueprint download chunk {}", fileName, ex);
                return;
            }
        }
    }

    private static void handleBlueprintImport(ServerPlayer player, byte[] payload) {
        if (requireBlueprintMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlueprintTableMenu menu = requireBlueprintMenu(player, containerId);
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
            menu.setMediaStack(mediaStack);
            menu.broadcastChanges();
            sendStatusKey(player, true, "message.hexie.builder.import_ok",
                    imported.mediaKind().name(), imported.title().isBlank() ? fileName : imported.title());
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.import_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintUploadChunk(ServerPlayer player, byte[] payload) {
        // Pre-authenticate containerMenu instanceof BlueprintTableMenu && stillValid && !isSpectator
        // strictly BEFORE decoding chunk payload or allocating per-player upload staging!
        if (requireBlueprintMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlueprintTableMenu menu = requireBlueprintMenu(player, containerId);
            if (menu == null) return;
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
            ContentAssetStore store = storeOpt.get();

            String fileName = in.readUTF();
            String hashHex = in.readUTF();
            if (!AssetHash.isValidHex(hashHex)) return;
            AssetHash expectedHash = new AssetHash(hashHex);
            int totalSize = in.readInt();
            int chunkIdx = in.readInt();
            int totalChunks = in.readInt();
            int sliceLen = in.readInt();
            if (totalSize <= 0 || totalSize > AssetKind.CRH_ARCHIVE.maxBytes()) return;
            if (sliceLen <= 0 || sliceLen > AssetChunkTransfer.DEFAULT_CHUNK_BYTES) return;
            byte[] slice = in.readNBytes(sliceLen);
            if (slice.length != sliceLen) return;

            AssetChunkTransfer transfer = SERVER_UPLOAD_TRANSFERS.computeIfAbsent(
                    player.getUUID(), id -> new AssetChunkTransfer());
            Optional<AssetChunkTransfer.CompletedAsset> done = transfer.accept(
                    new AssetChunkTransfer.Chunk(AssetKind.CRH_ARCHIVE, expectedHash, totalSize, chunkIdx, totalChunks, slice));
            if (done.isEmpty()) return;

            byte[] raw = done.get().bytes();
            CrhArchive archive = CrhArchiveCodec.decode(raw);
            if (mediaItem.mediaKind() == StorageMediaRef.MediaKind.FLOPPY && archive.kind() != CrhArchive.Kind.CARRIAGE) {
                sendStatusKey(player, false, "message.hexie.builder.floppy_carriage_only");
                return;
            }
            List<AssetHash> retained = new ArrayList<>();
            try {
                for (var e : archive.embeddedAssets().entrySet()) {
                    store.putVerified(e.getValue().kind(), e.getKey(), e.getValue().bytes());
                    store.retain(e.getKey());
                    retained.add(e.getKey());
                }
                AssetHash hash = store.put(AssetKind.CRH_ARCHIVE, raw);
                store.retain(hash);
                retained.add(hash);
                StorageMediaRef ref = StorageMediaRef.fromArchive(mediaItem.mediaKind(), hash, archive);
                mediaItem.writeRef(mediaStack, ref);
                menu.setMediaStack(mediaStack);
                menu.broadcastChanges();
                sendStatusKey(player, true, "message.hexie.builder.upload_ok", ref.title().isBlank() ? fileName : ref.title());
            } catch (Exception inner) {
                store.releaseAll(retained);
                throw inner;
            }
        } catch (Exception ex) {
            sendStatusKey(player, false, "message.hexie.builder.upload_failed", safeMsg(ex));
        }
    }

    private static void handleBlueprintDownloadChunkClient(byte[] payload) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            String fileName = in.readUTF();
            String hashHex = in.readUTF();
            if (!AssetHash.isValidHex(hashHex)) return;
            AssetHash expectedHash = new AssetHash(hashHex);
            int totalSize = in.readInt();
            int chunkIdx = in.readInt();
            int totalChunks = in.readInt();
            int sliceLen = in.readInt();
            if (totalSize <= 0 || totalSize > AssetKind.CRH_ARCHIVE.maxBytes()) return;
            if (sliceLen <= 0 || sliceLen > AssetChunkTransfer.DEFAULT_CHUNK_BYTES) return;
            byte[] slice = in.readNBytes(sliceLen);
            if (slice.length != sliceLen) return;

            Optional<AssetChunkTransfer.CompletedAsset> done = CLIENT_DOWNLOAD_TRANSFER.accept(
                    new AssetChunkTransfer.Chunk(AssetKind.CRH_ARCHIVE, expectedHash, totalSize, chunkIdx, totalChunks, slice));
            if (done.isEmpty()) return;
            byte[] rawBytes = done.get().bytes();
            CrhArchiveCodec.decode(rawBytes);
            ClientSink sink = clientSink;
            if (sink == NOOP_SINK) {
                if (FMLEnvironment.dist == Dist.CLIENT) {
                    ClientSideHooks.saveLocalBlueprint(fileName, rawBytes);
                }
            } else {
                sink.onBlueprintDownloaded(fileName, rawBytes);
            }
        } catch (Exception ex) {
            LOGGER.warn("Failed decoding blueprint download chunk", ex);
        }
    }

    private static void handleBenchConfig(ServerPlayer player, byte[] payload) {
        if (requireBenchMenu(player) == null) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int containerId = in.readInt();
            BlockPos pos = new BlockPos(in.readInt(), in.readInt(), in.readInt());
            if (requireBenchMenu(player, containerId, pos) == null) return;
            String title = in.readUTF();
            int floorH = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT,
                    Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, in.readInt()));
            int widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X,
                    Math.min(CarriageAssemblyBench.MAX_WIDTH_X, in.readInt()));
            int heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y,
                    Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, in.readInt()));
            int lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z,
                    Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, in.readInt()));

            if (!(player.level().getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be)) return;
            CarriageAssemblyBench bench = be.bench();
            bench.configure(title, floorH, widthX, heightY, lengthZ);
            be.syncToClients();
            sendBenchState(player, bench);
            sendStatusKey(player, true, "message.hexie.builder.bench_saved",
                    Integer.toString(widthX), Integer.toString(heightY), Integer.toString(lengthZ), Integer.toString(floorH));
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
            Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
            if (storeOpt.isEmpty()) {
                sendBenchState(player, bench);
                sendStatusKey(player, false, "message.hexie.builder.eject_failed", "Asset store unavailable");
                return;
            }
            var res = bench.extractPackAndClear(
                    new NeoForgeLevelBlockSpace(player.level()),
                    storeOpt.get(),
                    HexieCore.archives(),
                    HexieCore.couplers(),
                    player.getGameProfile().getName(),
                    System.currentTimeMillis(),
                    "3.0.0");
            if (res.success() && res.floppyRef() != null) {
                ItemStack out = new ItemStack(NeoForgeBuilderRegistries.HARMONY_FLOPPY.get());
                NeoForgeMediaItemCodec.write(out, res.floppyRef());
                if (!player.getInventory().add(out)) {
                    player.drop(out, false);
                }
                be.syncToClients();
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

    private static void sendBenchState(ServerPlayer player, CarriageAssemblyBench bench) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeByte(bench.slotState().ordinal());
            out.writeInt(bench.lastConflicts().size());
            out.writeUTF(bench.carriageTitle() == null ? "" : bench.carriageTitle());
            out.writeInt(bench.floorHeight());
            out.writeInt(bench.widthX());
            out.writeInt(bench.heightY());
            out.writeInt(bench.lengthZ());
        } catch (IOException ex) {
            LOGGER.debug("Failed to encode bench state update", ex);
            return;
        }
        HexieCore.network().sendToPlayer(player.getUUID(), BENCH_STATE_S2C, baos.toByteArray());
    }

    private static String safeMsg(Throwable ex) {
        return ex == null || ex.getMessage() == null ? "" : ex.getMessage();
    }

    private static void sendStatusKey(ServerPlayer player, boolean success, String key, String... args) {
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

    private static void sendStatus(ServerPlayer player, boolean success, String message) {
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
        }
        return baos.toByteArray();
    }

    private static List<BlueprintEntry> decodeBlueprintList(byte[] payload) {
        List<BlueprintEntry> list = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            int count = Math.max(0, Math.min(2048, in.readInt()));
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                int kindOrd = in.readUnsignedByte();
                CrhArchive.Kind kind = kindOrd < CrhArchive.Kind.values().length
                        ? CrhArchive.Kind.values()[kindOrd] : CrhArchive.Kind.CARRIAGE;
                String title = in.readUTF();
                int cars = in.readInt();
                long size = in.readLong();
                list.add(new BlueprintEntry(name, kind, title, cars, size));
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
        private ClientSideHooks() {}

        static void installDisconnectHook() {
            NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut ev) ->
                    clearClientDownloadStaging());
        }

        static void saveLocalBlueprint(String fileName, byte[] rawCrhBytes) {
            try {
                net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                Path dir = (mc != null && mc.gameDirectory != null) ? mc.gameDirectory.toPath() : Path.of(".");
                BlueprintTableService local = new BlueprintTableService(dir);
                Files.createDirectories(local.blueprintsDirectory());
                Path out = local.resolveSafeFile(fileName);
                Files.write(out, rawCrhBytes);
            } catch (Exception ex) {
                LOGGER.warn("Failed saving downloaded blueprint '{}' locally", fileName, ex);
            }
        }
    }
}
