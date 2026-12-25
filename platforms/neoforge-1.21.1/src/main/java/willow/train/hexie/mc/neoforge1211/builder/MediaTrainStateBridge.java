package willow.train.hexie.mc.neoforge1211.builder;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * Create-free soft-compatibility SPI bridging live backend train state (train owner UUID/name and
 * Create native conductor schedules outside HeXie driving consoles) across storage-media pickup and deploy.
 *
 * <p>The {@code hexie_create} Jar-in-Jar compat module registers a {@link Provider} during setup only
 * when Create is installed; otherwise every operation safely no-ops.</p>
 */
public final class MediaTrainStateBridge {
    private static volatile @Nullable Provider provider;

    private MediaTrainStateBridge() {}

    /**
     * Captured train state paired with an optional post-commit action invoked ONLY after pickup
     * succeeds (for example, clearing a native schedule transferred from a multi-car consist's
     * sole conductor carriage so no schedule item is duplicated).
     */
    public record CapturedPickup(CrhArchive.TrainState trainState, @Nullable Runnable onPickupCommitted) {
        public static final CapturedPickup EMPTY = new CapturedPickup(CrhArchive.TrainState.EMPTY, null);

        public CapturedPickup {
            trainState = trainState == null ? CrhArchive.TrainState.EMPTY : trainState;
        }

        public void commit() {
            if (onPickupCommitted != null) {
                onPickupCommitted.run();
            }
        }
    }

    public interface Provider {
        CapturedPickup captureForPickup(
                @Nullable MinecraftServer server,
                @Nullable UUID trainId,
                @Nullable UUID carriageId,
                StorageMediaRef.MediaKind mediaKind);

        void restoreOnDeploy(
                @Nullable MinecraftServer server,
                @Nullable UUID trainId,
                CrhArchive.TrainState trainState,
                @Nullable UUID deployingPlayerId,
                @Nullable String deployingPlayerName);
    }

    public static void register(@Nullable Provider nextProvider) {
        provider = nextProvider;
    }

    public static CapturedPickup captureForPickup(
            @Nullable MinecraftServer server,
            @Nullable UUID trainId,
            @Nullable UUID carriageId,
            StorageMediaRef.MediaKind mediaKind) {
        Provider p = provider;
        if (p == null || server == null || trainId == null || mediaKind == null) {
            return CapturedPickup.EMPTY;
        }
        CapturedPickup captured = p.captureForPickup(server, trainId, carriageId, mediaKind);
        return captured == null ? CapturedPickup.EMPTY : captured;
    }

    public static void restoreOnDeploy(
            @Nullable MinecraftServer server,
            @Nullable UUID trainId,
            @Nullable CrhArchive.TrainState trainState,
            @Nullable UUID deployingPlayerId,
            @Nullable String deployingPlayerName) {
        Provider p = provider;
        if (p == null || server == null || trainId == null) {
            return;
        }
        p.restoreOnDeploy(server, trainId,
                trainState == null ? CrhArchive.TrainState.EMPTY : trainState,
                deployingPlayerId, deployingPlayerName);
    }
}
