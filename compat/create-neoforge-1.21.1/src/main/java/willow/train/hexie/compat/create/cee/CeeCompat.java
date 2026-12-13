package willow.train.hexie.compat.create.cee;

import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.Train;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

/**
 * Zero-CEE-import facade guarding optional Create: Electro Energetics ({@code electroenergetics})
 * equipment, traction power, and electric motor sound synchronization.
 *
 * Geometry for low roofs is handled separately by PantographMounting.
 */
public final class CeeCompat {
    private static final String MOD_ID = "electroenergetics";

    private CeeCompat() {}

    public static void release(Train train) {
        if (isLoaded()) CeeShadowTrainBridge.release(train);
    }

    public static void restore(willow.train.hexie.compat.create.shadow.HexieShadowTrain previous,
                               willow.train.hexie.compat.create.shadow.HexieShadowTrain replacement) {
        if (isLoaded()) CeeShadowTrainBridge.restore(previous, replacement);
    }

    public static boolean isLoaded() {
        return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
    }

    /** Returns {@code true} if {@code state} is a CEE pantograph, motor, accumulator, creative source, or sound modifier. */
    public static boolean isCeeManagedBlock(BlockState state) {
        return state != null && isLoaded() && CeeShadowTrainBridge.isCeeManagedBlock(state);
    }

    /** Mirrors CEE equipment and sound-modifier blocks from a shadow/client contraption onto the carriage &amp; train. */
    public static void bindCarriage(Contraption contraption, Carriage carriage) {
        if (isLoaded() && contraption != null && carriage != null) {
            CeeShadowTrainBridge.bind(contraption, carriage);
        }
    }

    /**
     * Checks live CEE traction power for {@code train}. Returns {@code true} whenever CEE is absent or
     * the consist does not mount any CEE electric motor blocks.
     */
    public static boolean hasTractionPower(Train train) {
        if (!isLoaded() || train == null) {
            return true;
        }
        return CeeShadowTrainBridge.hasTractionPower(train);
    }
}
