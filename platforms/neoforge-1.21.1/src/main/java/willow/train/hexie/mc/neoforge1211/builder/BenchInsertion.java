package willow.train.hexie.mc.neoforge1211.builder;

import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.mc.neoforge1211.builder.CarriageAssemblyBenchBlockEntity.FloppyOpResult;
import willow.train.hexie.mc.neoforge1211.builder.CreateSchematicBridge.ConversionResult;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** One proposed drive insertion. No preview state stays on the shared bench between replies. */
final class BenchInsertion {
    private record Area(Face facing, int width, int height, int length, int x, int y, int z) {
        Area(CarriageAssemblyBench bench) {
            this(bench.benchFacing(), bench.widthX(), bench.heightY(), bench.lengthZ(),
                    bench.offsetX(), bench.offsetY(), bench.offsetZ());
        }

        void fit(CarriageAssemblyBench bench, ConversionResult shape) {
            int w = Math.clamp(shape.envelopeWidthX(), CarriageAssemblyBench.MIN_WIDTH_X, CarriageAssemblyBench.MAX_WIDTH_X);
            int h = Math.clamp(shape.envelopeHeightY(), CarriageAssemblyBench.MIN_HEIGHT_Y, CarriageAssemblyBench.MAX_HEIGHT_Y);
            int l = Math.clamp(shape.envelopeLengthZ(), CarriageAssemblyBench.MIN_LENGTH_Z, CarriageAssemblyBench.MAX_LENGTH_Z);
            if (bench.wouldContainBenchPos(facing, w, h, l, x, y, z)) bench.restoreCaptureOffset(0, 0, 0);
            bench.setCaptureBounds(w, h, l);
        }

        void restore(CarriageAssemblyBench bench) {
            bench.setCaptureBounds(width, height, length);
            bench.restoreCaptureOffset(x, y, z);
        }
    }

    // A chest can gain items while its block state and block-entity instance both stay the same.
    private record Conflict(BlockPos pos, BlockState state, @Nullable BlockEntity entity, @Nullable CompoundTag data) {
        static Conflict capture(Level level, Cell cell) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
            var entity = level.getBlockEntity(pos);
            var data = entity == null ? null : entity.saveWithoutMetadata(level.registryAccess()).copy();
            return new Conflict(pos, level.getBlockState(pos), entity, data);
        }
    }

    private final CarriageAssemblyBenchBlockEntity owner;
    private final Area area;
    private final ItemStack expected;
    private final ContentAssetStore store;
    private List<Conflict> conflicts;
    private boolean missingBlocksApproved;
    @Nullable final Slot source; // null denotes the stack on the cursor
    @Nullable final ConversionResult conversion;

    BenchInsertion(CarriageAssemblyBenchBlockEntity owner, @Nullable Slot source, ItemStack stack,
                   ContentAssetStore store, @Nullable ConversionResult conversion) {
        this.owner = owner;
        this.area = new Area(owner.bench());
        this.source = source;
        this.expected = stack.copyWithCount(1);
        this.store = store;
        this.conversion = conversion;
    }

    boolean matches(CarriageAssemblyBenchBlockEntity target, ItemStack item) {
        return target == owner && !owner.isRemoved()
                && owner.bench().slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING
                && area.equals(new Area(owner.bench()))
                && NeoForgeHexieServerState.assetStore().orElse(null) == store
                && !item.isEmpty() && ItemStack.isSameItemSameComponents(item, expected)
                && (conversion == null ? AssemblyBenchMenu.isHarmonyFloppy(item) : CreateSchematicBridge.isCreateSchematic(item));
    }

    boolean missingBlocksApproved() {
        return missingBlocksApproved;
    }

    void approveMissingBlocks() {
        missingBlocksApproved = true;
    }

    /** First pass records the prompt. A changed target requires a fresh confirmation. */
    boolean approved(Level level, List<Cell> occupied) {
        List<Conflict> current = new ArrayList<>(occupied.size());
        for (Cell cell : occupied) current.add(Conflict.capture(level, cell));
        if (current.equals(conflicts)) return true;
        conflicts = current;
        return false;
    }

    FloppyOpResult apply(ServerPlayer player, ItemStack item) {
        if (conversion == null) return owner.insertFromMenu(player.level(), item, this);
        var bench = owner.bench();
        owner.snapshotVoidHelpersBeforeGeometryChange(player.level());
        boolean installed = false;
        try {
            area.fit(bench, conversion);
            var result = owner.insertFromMenu(player.level(), item, this);
            installed = result.success();
            if (result.requiresOverwriteConfirm() || result.requiresMissingBlockConfirm()) {
                BuilderNetworkHandlers.sendBenchState(player, bench);
            }
            return result;
        } finally {
            if (!installed) area.restore(bench);
        }
    }

    void cancel() {
        if (conversion != null) store.releaseAll(conversion.retainedAssets());
    }
}
