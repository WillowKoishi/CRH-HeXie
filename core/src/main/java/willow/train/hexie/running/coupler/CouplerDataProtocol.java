package willow.train.hexie.running.coupler;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.network.NetworkChannel;
import willow.train.hexie.base.network.NetworkRegistry;
import willow.train.hexie.base.network.PacketCodec;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketHandler;
import willow.train.hexie.base.network.PacketId;

/**
 * Pure-Java API-1 network protocol for syncing datapack coupler definitions from server to client
 * (verbatim replacement for original {@code CouplerDefinitionsPacket}).
 */
public final class CouplerDataProtocol {
    /** Exact maximum UTF-8 JSON payload length (256 KiB), matching original {@code CouplerDefinitionsPacket}. */
    public static final int MAX_LENGTH = 262_144;

    public static final PacketId SYNC_DEFINITIONS_S2C = PacketId.hexie("coupler_definitions");

    private CouplerDataProtocol() {}

    /** S2C payload carrying deterministic combined coupler definitions JSON. */
    public record SyncDefinitionsMsg(String json) {
        public SyncDefinitionsMsg {
            Objects.requireNonNull(json, "json");
            byte[] utf8 = json.getBytes(StandardCharsets.UTF_8);
            if (utf8.length > MAX_LENGTH) {
                throw new IllegalArgumentException(
                        "Coupler definitions JSON exceeds MAX_LENGTH (" + MAX_LENGTH + " bytes): " + utf8.length);
            }
        }
    }

    public static final PacketCodec<SyncDefinitionsMsg> SYNC_DEFINITIONS_CODEC = new PacketCodec<>() {
        @Override
        public byte[] encode(SyncDefinitionsMsg msg) {
            Objects.requireNonNull(msg, "msg");
            byte[] utf8 = msg.json().getBytes(StandardCharsets.UTF_8);
            if (utf8.length > MAX_LENGTH) {
                throw new IllegalArgumentException(
                        "Coupler definitions JSON exceeds MAX_LENGTH (" + MAX_LENGTH + " bytes): " + utf8.length);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream(4 + utf8.length);
            try (DataOutputStream out = new DataOutputStream(baos)) {
                out.writeInt(utf8.length);
                out.write(utf8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return baos.toByteArray();
        }

        @Override
        public SyncDefinitionsMsg decode(byte[] payload) {
            Objects.requireNonNull(payload, "payload");
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                int len = in.readInt();
                if (len < 0 || len > MAX_LENGTH) {
                    throw new IllegalArgumentException(
                            "Coupler definitions payload length out of bounds (0.." + MAX_LENGTH + "): " + len);
                }
                if (len != in.available()) {
                    throw new IllegalArgumentException(
                            "Coupler definitions payload length mismatch: declared=" + len + ", available=" + in.available());
                }
                byte[] utf8 = in.readNBytes(len);
                String json = decodeStrictUtf8(utf8);
                return new SyncDefinitionsMsg(json);
            } catch (IOException e) {
                throw new IllegalArgumentException("Invalid coupler definitions sync packet", e);
            }
        }
    };

    /** Creates the pure-Java S2C handler that decodes and atomically installs synced definitions into {@code catalog}. */
    public static PacketHandler clientHandler(CouplerCatalog catalog) {
        return clientHandler(catalog, null);
    }

    /**
     * Creates the pure-Java S2C handler that decodes and atomically installs synced definitions into
     * {@code catalog}, invoking {@code onInstalled} afterwards if non-null.
     */
    public static PacketHandler clientHandler(CouplerCatalog catalog, Runnable onInstalled) {
        Objects.requireNonNull(catalog, "catalog");
        return (context, payload) -> {
            SyncDefinitionsMsg msg = SYNC_DEFINITIONS_CODEC.decode(payload);
            catalog.installSyncedJson(msg.json());
            if (onInstalled != null) {
                onInstalled.run();
            }
        };
    }

    /** Registers the S2C handler on {@code channel} installing into {@link CouplerCatalog#instance()}. */
    public static void installClientHandler(NetworkChannel channel) {
        installClientHandler(channel, CouplerCatalog.instance(), null);
    }

    /** Registers the S2C handler on {@code channel} installing into {@code catalog}. */
    public static void installClientHandler(NetworkChannel channel, CouplerCatalog catalog, Runnable onInstalled) {
        Objects.requireNonNull(channel, "channel");
        channel.register(PacketDirection.S2C, SYNC_DEFINITIONS_S2C, clientHandler(catalog, onInstalled));
    }

    /** Registers the S2C handler on {@code registry} installing into {@link CouplerCatalog#instance()}. */
    public static void installClientHandler(NetworkRegistry registry) {
        installClientHandler(registry, CouplerCatalog.instance(), null);
    }

    /** Registers the S2C handler on {@code registry} installing into {@code catalog}. */
    public static void installClientHandler(NetworkRegistry registry, CouplerCatalog catalog, Runnable onInstalled) {
        Objects.requireNonNull(registry, "registry");
        registry.register(PacketDirection.S2C, SYNC_DEFINITIONS_S2C, clientHandler(catalog, onInstalled));
    }

    /** Encodes {@code catalog.synchronizedJson()} into an S2C wire frame. */
    public static byte[] encodeSyncPayload(CouplerCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog");
        return SYNC_DEFINITIONS_CODEC.encode(new SyncDefinitionsMsg(catalog.synchronizedJson()));
    }

    /** Sends {@link #SYNC_DEFINITIONS_S2C} with {@code catalog.synchronizedJson()} to a single player. */
    public static void sendToPlayer(NetworkChannel channel, UUID playerId, CouplerCatalog catalog) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(playerId, "playerId");
        channel.sendToPlayer(playerId, SYNC_DEFINITIONS_S2C, encodeSyncPayload(catalog));
    }

    /** Broadcasts {@link #SYNC_DEFINITIONS_S2C} with {@code catalog.synchronizedJson()} to all players. */
    public static void sendToAll(NetworkChannel channel, CouplerCatalog catalog) {
        Objects.requireNonNull(channel, "channel");
        channel.sendToAll(SYNC_DEFINITIONS_S2C, encodeSyncPayload(catalog));
    }

    private static String decodeStrictUtf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }
}
