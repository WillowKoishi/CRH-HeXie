package willow.train.hexie.mc.neoforge1211.running;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.neoforged.neoforge.common.Tags;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;

/**
 * Shared MC 1.21.1 block contract for every coupler and vehicle end-face block backed by
 * {@link UniversalCouplerBlockEntity} ({@code hexie:coupler}) that participates in reversible
 * coupler adapter mounting/unmounting (including standalone couplers and 25G DC600V end-faces).
 */
public interface AdapterMountableCoupler extends UniversalCouplerBlockEntity.CouplerModelSource {

    /**
     * Canonical coupler model ID exposed by this block when no adapter is mounted
     * (e.g. {@code "hexie:knuckle"}, {@code "hexie:crh2_auto"}, {@code "hexie:scharfenberg"}).
     */
    default String couplerModelId(@Nullable BlockState state) {
        return CouplerAdapterRules.canonicalizeModelId(defaultCouplerModelId());
    }

    /** Whether reversible coupler adapters (such as {@link RescueCouplerItem}) may be mounted onto this block. */
    default boolean allowsAdapters(@Nullable BlockState state) {
        return allowsCouplerAdapters();
    }

    /** True if this block represents an assembled carriage coupler where static mounting/unmounting is locked. */
    default boolean isCouplerAssembled(@Nullable BlockState state) {
        return state != null
                && state.hasProperty(UniversalCouplerBlock.ASSEMBLED)
                && state.getValue(UniversalCouplerBlock.ASSEMBLED);
    }

    /** Horizontal facing of the coupler head (defaults to {@code HORIZONTAL_FACING} or {@code NORTH}). */
    default Direction couplerFacing(@Nullable BlockState state) {
        if (state != null && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            if (facing.getAxis().isHorizontal()) {
                return facing;
            }
        }
        return Direction.NORTH;
    }

    /** Integrated blocks restrict adapter operations to their coupler part. */
    default boolean acceptsCouplerHit(BlockPos pos) {
        return true;
    }

    /** Optional exported coupler geometry; {@code null} for end-faces without standalone coupler JSON geometry. */
    default @Nullable CouplerGeometryLoader.CouplerShapeSet couplerGeometry() {
        return null;
    }

    /** Optional pure-Java surface mesh for exact cover-vs-head hit classification. */
    default @Nullable CouplerAdapterRules.CouplerSurfaceMesh couplerSurfaceMesh() {
        return null;
    }

    /** True only for couplers with an articulated protective nose cover controlled by {@code OPEN} (e.g. {@code crh2a_auto_coupler}). */
    default boolean hasCoverToggle() {
        CouplerGeometryLoader.CouplerShapeSet geom = couplerGeometry();
        return geom != null && geom.data().hasCovers();
    }

    /**
     * True only for standalone knuckle-equipped Janney couplers whose {@code OPEN} property drives the movable
     * knuckle tongue (never gangway doors on end-faces such as {@code carriage25g_endface_dc600}).
     */
    default boolean hasMovableKnuckle() {
        CouplerGeometryLoader.CouplerShapeSet geom = couplerGeometry();
        return geom != null && geom.data().hasKnuckle();
    }

    /** True when the coupler mating head is uncovered and reachable for adapter mounting. */
    default boolean isCoverOpen(@Nullable BlockState state) {
        if (!hasCoverToggle()) {
            return true;
        }
        return state != null
                && state.hasProperty(BlockStateProperties.OPEN)
                && state.getValue(BlockStateProperties.OPEN);
    }

    /** Toggles the coupler's protective nose cover when {@link #hasCoverToggle()} is true and {@code OPEN} exists. */
    default boolean toggleCouplerCover(Level level, BlockPos pos, BlockState state) {
        if (!hasCoverToggle() || state == null || !state.hasProperty(BlockStateProperties.OPEN)) {
            return false;
        }
        return level.isClientSide || level.setBlock(pos, state.cycle(BlockStateProperties.OPEN), Block.UPDATE_ALL);
    }

    /**
     * Shared sneak + empty-hand adapter removal handler for coverless {@link AdapterMountableCoupler} hosts
     * (such as 25G DC600V end-faces), delegating unmount policy to {@link CouplerAdapterRules} and
     * unconditionally returning the removed adapter item even in Creative mode.
     */
    static InteractionResult tryUnmountOuterAdapter(
            AdapterMountableCoupler coupler,
            BlockState state,
            Level level,
            BlockPos pos,
            Player player) {
        if (coupler == null || state == null || level == null || pos == null || player == null) {
            return InteractionResult.PASS;
        }
        ItemStack mainHand = player.getMainHandItem();
        if (HexieWrenchable.isHarmonyWrench(mainHand) || mainHand.is(Tags.Items.TOOLS_WRENCH)) {
            return InteractionResult.PASS;
        }
        if (!player.isShiftKeyDown() || !mainHand.isEmpty() || player.isSpectator()
                || !player.mayBuild() || !level.mayInteract(player, pos)
                || coupler.isCouplerAssembled(state)) {
            return InteractionResult.PASS;
        }
        if (!(level.getBlockEntity(pos) instanceof UniversalCouplerBlockEntity entity)
                || entity.adapter() == null) {
            return InteractionResult.PASS;
        }
        CouplerAdapterRules.UnmountOutcome outcome = CouplerAdapterRules.evaluateUnmount(
                entity.adapterItemId(), coupler.isCouplerAssembled(state), player.getAbilities().instabuild);
        if (!outcome.allowed()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            CouplerCellData.AdapterRecord removed = entity.removeOuter();
            if (removed != null && outcome.returnItemToPlayer()) {
                ItemStack item = RescueCouplerItem.stack(removed);
                if (!item.isEmpty() && !player.getInventory().add(item)) {
                    player.drop(item, false);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Appends every mounted adapter layer stored on {@link UniversalCouplerBlockEntity} to block break drops. */
    static void appendAdapterDrops(LootParams.Builder params, List<ItemStack> drops) {
        if (params == null || drops == null) {
            return;
        }
        if (params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof UniversalCouplerBlockEntity coupler
                && coupler.adapter() != null) {
            for (CouplerCellData.AdapterRecord layer : coupler.adapter().items()) {
                ItemStack adapter = RescueCouplerItem.stack(layer);
                if (!adapter.isEmpty()) {
                    drops.add(adapter);
                }
            }
        }
    }
}
