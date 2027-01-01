package willow.train.hexie.packs;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.carbody.CarbodyVariantRegistry;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.traincontrol.spi.TrainControlRegistry;

/**
 * Z11 pure-Java rolling-stock content pack SPI and registry.
 * Every built-in pack (and future external vehicle addon) declares its blocks, bogeys, couplers,
 * cab control bindings, carbody variant families, and {@code CarriageFlow} metadata exclusively
 * through `:core` public APIs — allowing both MC 1.20.1 Forge and MC 1.21.1 NeoForge to register
 * all pack blocks dynamically from one single source of truth.
 */
public interface RollingStockPack {

    enum BlockKind {
        PANEL,
        WINDOW,
        DOOR,
        ENDFACE,
        FLOOR,
        CARPORT,
        SKIRT,
        HEAD,
        HEAD_FLOOR,
        DRIVING_CONSOLE,
        SEAT,
        LADDER,
        COUPLER,
        EQUIPMENT,
        SLAB
    }

    /** Declarative platform-neutral descriptor for one rolling-stock block owned by a pack. */
    record BlockSpec(
            BlockId id,
            BlockKind kind,
            boolean reverseFacing,
            boolean supportsPassengerDisplay,
            boolean supportsDoorToggle,
            boolean supportsHingeMirror,
            boolean supportsWindowToggle,
            int moduleType
    ) {
        public BlockSpec {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(kind, "kind");
        }

        public static BlockSpec panel(String path) {
            return new BlockSpec(BlockId.hexie(path), BlockKind.PANEL, false, true, false, true, false, 0);
        }

        public static BlockSpec panel(String path, int moduleType, boolean supportsPassengerDisplay) {
            return new BlockSpec(BlockId.hexie(path), BlockKind.PANEL, false, supportsPassengerDisplay, false, true, false, moduleType);
        }

        public static BlockSpec window(String path, boolean openable) {
            return new BlockSpec(BlockId.hexie(path), BlockKind.WINDOW, false, false, false, false, openable, 0);
        }

        public static BlockSpec door(String path, boolean mirrorable) {
            return new BlockSpec(BlockId.hexie(path), BlockKind.DOOR, false, false, true, mirrorable, false, 0);
        }

        public static BlockSpec simple(String path, BlockKind kind) {
            return new BlockSpec(BlockId.hexie(path), kind, false, false, false, false, false, 0);
        }
    }

    /** Core registries exposed to rolling-stock packs during startup initialization. */
    record RegistrationContext(
            BogeyRegistry bogeys,
            CouplerRegistry couplers,
            TrainControlRegistry trainControls,
            CarbodyVariantRegistry carbodyVariants
    ) {
        public RegistrationContext {
            Objects.requireNonNull(bogeys, "bogeys");
            Objects.requireNonNull(couplers, "couplers");
            Objects.requireNonNull(trainControls, "trainControls");
            Objects.requireNonNull(carbodyVariants, "carbodyVariants");
        }
    }

    String packId();

    String displayName();

    List<BlockSpec> blocks();

    /** Only declared glass regions participate in passenger views. Ordinary panels return null. */
    default WindowProfile windowProfile(String blockPath) { return null; }

    List<BlockId> primaryBogeys();

    void registerCoreContent(RegistrationContext ctx);

    /** Deterministic registry of all installed Z11 rolling-stock packs. */
    final class Registry {
        private final Map<String, RollingStockPack> packs = new LinkedHashMap<>();
        private final Map<BlockId, BlockSpec> blocksById = new LinkedHashMap<>();
        private final Map<BlockId, WindowProfile> windows = new LinkedHashMap<>();
        private final Map<BlockId, String> blockOwnerPack = new LinkedHashMap<>();

        public synchronized void register(RollingStockPack pack, RegistrationContext ctx) {
            Objects.requireNonNull(pack, "pack");
            Objects.requireNonNull(ctx, "ctx");
            if (packs.containsKey(pack.packId())) {
                throw new IllegalStateException("Duplicate rolling-stock pack: " + pack.packId());
            }
            for (BlockSpec spec : pack.blocks()) {
                if (blocksById.containsKey(spec.id())) {
                    throw new IllegalStateException(
                            "Duplicate pack block ID " + spec.id() + " between " + blockOwnerPack.get(spec.id()) + " and " + pack.packId());
                }
            }
            pack.registerCoreContent(ctx);
            packs.put(pack.packId(), pack);
            for (BlockSpec spec : pack.blocks()) {
                blocksById.put(spec.id(), spec);
                WindowProfile profile = pack.windowProfile(spec.id().path());
                if (profile != null) windows.put(spec.id(), profile);
                blockOwnerPack.put(spec.id(), pack.packId());
            }
        }

        public synchronized Optional<RollingStockPack> find(String packId) {
            return Optional.ofNullable(packs.get(packId));
        }

        public synchronized Optional<WindowProfile> windowProfile(BlockId id) {
            return Optional.ofNullable(windows.get(id));
        }

        public synchronized Collection<RollingStockPack> allPacks() {
            return Collections.unmodifiableCollection(List.copyOf(packs.values()));
        }

        public synchronized List<BlockSpec> allBlocks() {
            return List.copyOf(blocksById.values());
        }

        public synchronized Optional<BlockSpec> findBlock(BlockId id) {
            return Optional.ofNullable(blocksById.get(id));
        }

        public synchronized Optional<String> ownerPack(BlockId id) {
            return Optional.ofNullable(blockOwnerPack.get(id));
        }
    }
}
