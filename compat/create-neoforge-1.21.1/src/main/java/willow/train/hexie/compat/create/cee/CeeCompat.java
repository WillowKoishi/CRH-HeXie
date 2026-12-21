package willow.train.hexie.compat.create.cee;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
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

    /** CEE collectors, gauges, traction power and sound equipment. */
    public static boolean isCeeManagedBlock(BlockState state) {
        return state != null && isLoaded() && CeeShadowTrainBridge.isCeeManagedBlock(state);
    }

    /** A train sound or power tag alone must never opt a block into world interactions. */
    public static boolean isMovingEquipment(BlockState state) {
        return state != null && isLoaded() && CeeShadowTrainBridge.isMovingEquipment(state);
    }

    public static MovingInteractionBehaviour pantographInteraction() {
        return isLoaded() ? CeePantographInteraction.INSTANCE : null;
    }

    /** Mirrors CEE equipment and sound-modifier blocks from a shadow/client contraption onto the carriage &amp; train. */
    public static void bindCarriage(Contraption contraption, Carriage carriage) {
        if (isLoaded() && contraption != null && carriage != null) {
            CeeShadowTrainBridge.bind(contraption, carriage);
        }
    }

    /** Missing line power leaves the carriage at its normal wheel power. */
    public static boolean hasLinePower(Carriage carriage) {
        return carriage != null && isLoaded() && CeeShadowTrainBridge.hasLinePower(carriage);
    }
}
