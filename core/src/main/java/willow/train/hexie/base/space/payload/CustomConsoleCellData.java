package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;

/**
 * Pure-Java SSOT {@link CellPayload} for the Customizable Driving Console ({@code hexie:custom_driving_console}).
 *
 * <p>Persists the live {@link ConsoleCellData} cab/control state alongside the opaque binary-encoded
 * {@code CustomConsoleConfig} bytes and content-addressed {@link AssetHash} references (for custom-model
 * desks so {@code ContentAssetStore} leases and {@code .crh} archives bundle custom desks automatically).</p>
 */
public record CustomConsoleCellData(
        ConsoleCellData cabState,
        byte[] configBytes,
        Set<AssetHash> assetHashes
) implements CellPayload {

    public static final int MAX_CONFIG_BYTES = 256 * 1024;
    public static final int MAX_ASSETS = 128;

    public static final CustomConsoleCellData EMPTY = new CustomConsoleCellData(
            ConsoleCellData.NEUTRAL, new byte[0], Set.of());

    public CustomConsoleCellData {
        cabState = cabState != null ? cabState : ConsoleCellData.NEUTRAL;
        if (configBytes == null) {
            configBytes = new byte[0];
        } else {
            if (configBytes.length > MAX_CONFIG_BYTES) {
                throw new IllegalArgumentException("CustomConsole config exceeds max bytes: " + configBytes.length);
            }
            configBytes = configBytes.clone();
        }
        if (assetHashes == null || assetHashes.isEmpty()) {
            assetHashes = Set.of();
        } else {
            if (assetHashes.size() > MAX_ASSETS) {
                throw new IllegalArgumentException("Too many CustomConsole asset hashes: " + assetHashes.size());
            }
            Set<AssetHash> copy = new LinkedHashSet<>(assetHashes.size());
            for (AssetHash h : assetHashes) {
                if (h != null) copy.add(h);
            }
            assetHashes = Set.copyOf(copy);
        }
    }

    @Override
    public byte[] configBytes() {
        return configBytes.clone();
    }

    @Override
    public int typeTag() {
        return TAG_CUSTOM_CONSOLE;
    }

    @Override
    public Set<AssetHash> referencedAssets() {
        return assetHashes;
    }

    public CustomConsoleCellData withCabState(ConsoleCellData nextCab) {
        return new CustomConsoleCellData(nextCab, configBytes, assetHashes);
    }

    public CustomConsoleCellData withConfigBytes(byte[] nextBytes, Set<AssetHash> nextAssets) {
        return new CustomConsoleCellData(cabState, nextBytes, nextAssets);
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof CustomConsoleCellData that
                && cabState.equals(that.cabState)
                && Arrays.equals(configBytes, that.configBytes)
                && assetHashes.equals(that.assetHashes);
    }

    @Override
    public int hashCode() {
        int h = Objects.hash(cabState, assetHashes);
        return 31 * h + Arrays.hashCode(configBytes);
    }

    @Override
    public String toString() {
        return "CustomConsoleCellData[cab=" + cabState + ", configBytes=" + configBytes.length
                + ", assets=" + assetHashes.size() + "]";
    }
}
