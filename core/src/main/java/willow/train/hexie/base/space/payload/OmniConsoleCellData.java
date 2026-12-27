package willow.train.hexie.base.space.payload;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;

/**
 * Pure-Java SSOT {@link CellPayload} for the Omni Console ({@code hexie:omni_console}).
 *
 * <p>Persists the live {@link ConsoleCellData} cab/control state alongside the opaque binary-encoded
 * {@code OmniConsoleConfig} bytes and content-addressed {@link AssetHash} references (for custom-model
 * desks so {@code ContentAssetStore} leases and {@code .crh} archives bundle custom desks automatically).</p>
 */
public record OmniConsoleCellData(
        ConsoleCellData cabState,
        byte[] configBytes,
        Set<AssetHash> assetHashes
) implements CellPayload {

    public static final OmniConsoleCellData EMPTY = new OmniConsoleCellData(
            ConsoleCellData.NEUTRAL, new byte[0], Set.of());

    public OmniConsoleCellData {
        cabState = cabState != null ? cabState : ConsoleCellData.NEUTRAL;
        if (configBytes == null) {
            configBytes = new byte[0];
        } else {
            configBytes = configBytes.clone();
        }
        if (assetHashes == null || assetHashes.isEmpty()) {
            assetHashes = Set.of();
        } else {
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
        return TAG_OMNI_CONSOLE;
    }

    @Override
    public Set<AssetHash> referencedAssets() {
        return assetHashes;
    }

    public OmniConsoleCellData withCabState(ConsoleCellData nextCab) {
        return new OmniConsoleCellData(nextCab, configBytes, assetHashes);
    }

    public OmniConsoleCellData withConfigBytes(byte[] nextBytes, Set<AssetHash> nextAssets) {
        return new OmniConsoleCellData(cabState, nextBytes, nextAssets);
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof OmniConsoleCellData that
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
        return "OmniConsoleCellData[cab=" + cabState + ", configBytes=" + configBytes.length
                + ", assets=" + assetHashes.size() + "]";
    }
}
