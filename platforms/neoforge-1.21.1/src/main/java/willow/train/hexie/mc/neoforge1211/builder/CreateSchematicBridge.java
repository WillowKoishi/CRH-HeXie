package willow.train.hexie.mc.neoforge1211.builder;

import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * Create-free soft-compatibility SPI bridging Create schematics ({@code create:schematic}) into
 * the HeXie Carriage Assembly Bench.
 *
 * <p>The {@code hexie_create} Jar-in-Jar compat module registers a {@link Provider} during
 * {@code FMLCommonSetupEvent} only when Create is installed; otherwise every method safely no-ops.</p>
 */
public final class CreateSchematicBridge {
    private static volatile @Nullable Provider provider;

    private CreateSchematicBridge() {}

    /**
     * Outcome of inspecting and converting a Create schematic item into a Harmony Floppy
     * {@link StorageMediaRef} backed by a {@code .crh} v3.1 archive in {@link ContentAssetStore}.
     */
    public record ConversionResult(
            boolean success,
            @Nullable String errorKey,
            @Nullable String errorArg,
            @Nullable StorageMediaRef floppyRef,
            int envelopeWidthX,
            int envelopeHeightY,
            int envelopeLengthZ,
            List<AssetHash> retainedAssets
    ) {
        public ConversionResult {
            retainedAssets = retainedAssets == null ? List.of() : List.copyOf(retainedAssets);
        }

        public static ConversionResult fail(String errorKey, @Nullable String errorArg) {
            return new ConversionResult(false, errorKey, errorArg, null, 0, 0, 0, List.of());
        }
    }

    /** Optional Create-backed implementation registered by {@code hexie_create}. */
    public interface Provider {
        boolean isCreateSchematic(ItemStack stack);

        boolean isEmptyCreateSchematic(ItemStack stack);

        ConversionResult inspectAndConvert(
                ServerLevel level,
                ItemStack schematicStack,
                ContentAssetStore assetStore);

        ItemStack createDisplaySchematicIcon();
    }

    public static void register(@Nullable Provider nextProvider) {
        provider = nextProvider;
    }

    public static boolean isAvailable() {
        return provider != null;
    }

    public static boolean isCreateSchematic(@Nullable ItemStack stack) {
        Provider p = provider;
        return p != null && stack != null && !stack.isEmpty() && p.isCreateSchematic(stack);
    }

    public static boolean isEmptyCreateSchematic(@Nullable ItemStack stack) {
        Provider p = provider;
        return p != null && stack != null && !stack.isEmpty() && p.isEmptyCreateSchematic(stack);
    }

    public static ConversionResult inspectAndConvert(
            ServerLevel level,
            ItemStack schematicStack,
            ContentAssetStore assetStore) {
        Provider p = provider;
        if (p == null) {
            return ConversionResult.fail("message.hexie.builder.create_schematic_missing_file", null);
        }
        return p.inspectAndConvert(level, schematicStack, assetStore);
    }

    public static ItemStack createDisplaySchematicIcon() {
        Provider p = provider;
        return p == null ? ItemStack.EMPTY : p.createDisplaySchematicIcon();
    }
}
