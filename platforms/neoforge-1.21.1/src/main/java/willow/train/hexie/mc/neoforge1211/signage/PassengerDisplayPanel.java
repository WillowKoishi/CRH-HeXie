package willow.train.hexie.mc.neoforge1211.signage;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.signage.SignDataModels;

/**
 * A carriage panel that can retain both electronic display components in its own block state.
 * Implements {@link HorizontalBlockBase.DisplayMountSupport} so Z7 carbody blocks need zero Z8 imports.
 */
public interface PassengerDisplayPanel extends EntityBlock, HorizontalBlockBase.DisplayMountSupport {

    default boolean supportsPassengerDisplay() {
        return true;
    }

    /** Multi-cell panel blocks only emit display drops from their root cell (matching {@code PassengerDisplayInstallation.isRoot}). */
    default boolean isDisplayRoot(BlockState state) {
        if (this instanceof PartStructure part) {
            return part.partRoot(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, state).equals(BlockPos.ZERO);
        }
        return true;
    }

    static boolean supports(Block block) {
        return block instanceof PassengerDisplayPanel panel && panel.supportsPassengerDisplay();
    }

    static boolean isRoot(BlockState state) {
        if (state.getBlock() instanceof PassengerDisplayPanel panel) {
            return panel.isDisplayRoot(state);
        }
        return true;
    }

    @Override
    default void addDisplayProperties(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(PanelDisplayMount.PROPERTY, PanelDisplayColumn.PROPERTY);
    }

    @Override
    default BlockState mirrorDisplay(BlockState state, Mirror mirror) {
        return PanelDisplayColumn.mirror(state, mirror);
    }

    @Override
    default List<ItemStack> appendDisplayDrops(BlockState state, List<ItemStack> baseDrops) {
        return withDisplayDrops(state, baseDrops);
    }

    static List<ItemStack> withDisplayDrops(BlockState state, List<ItemStack> base) {
        if (!supports(state.getBlock()) || !state.hasProperty(PanelDisplayMount.PROPERTY) || !isRoot(state)) {
            return base;
        }
        PanelDisplayMount mount = PanelDisplayMount.get(state);
        if (!mount.hasNumber() && !mount.hasSign()) return base;
        List<ItemStack> drops = new ArrayList<>(base);
        if (mount.hasNumber()) {
            drops.add(NeoForgeSignageRegistries.CRH2A_CARRIAGE_NUMBER_DISPLAY.get().asItem().getDefaultInstance());
        }
        if (mount.hasSign()) {
            drops.add(NeoForgeSignageRegistries.CRH2A_ELECTRONIC_SIGNAGE.get().asItem().getDefaultInstance());
        }
        return List.copyOf(drops);
    }

    @Override
    default BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return supports(state.getBlock()) ? new PassengerPanelEntity(pos, state) : null;
    }

    /** Read-only source of live timetable/train text for electronic passenger displays. */
    @FunctionalInterface
    public interface PassengerDisplaySource {
        SignDataModels.PassengerDisplayInfo read();
    }

    /** Block-entity host for electronic passenger destination signage and carriage-number display. */
    public interface PassengerDisplayHost {
        void passengerDisplaySource(PassengerDisplaySource source);

        SignDataModels.PassengerDisplayInfo passengerDisplay();

        String carriageNumber();

        void setCarriageNumber(String number);
    }
}
