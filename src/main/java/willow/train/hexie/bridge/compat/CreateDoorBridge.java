package willow.train.hexie.bridge.compat;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.Contraption;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import willow.train.hexie.bridge.world.CarriageBlockBridge;
import willow.train.hexie.core.api.interaction.BlockControlUse;

public interface CreateDoorBridge {
    InteractionResult toggleCRH1CabDoors(BlockControlUse use, Direction side);

    MovingInteractionBehaviour createCRH1DoorMemberInteraction();

    CRH1DoorMovementOperations crh1DoorMovement();

    interface CRH1DoorMovementOperations {
        CRH1DoorMovementView create();
        boolean fullyOpen(Contraption contraption, BlockPos lower, CarriageBlockBridge.CRH1DoorBlockView door);
    }

    CRH2DoorMovementOperations crh2DoorMovement();

    interface CRH2DoorMovementOperations {
        CRH2DoorMovementView create();
        boolean fullyOpen(Contraption contraption, BlockPos lower, CarriageBlockBridge.CRH2DoorBlockView door);
    }

    interface CRH1DoorMovementView extends MovementBehaviour {}

    interface CRH2DoorMovementView extends MovementBehaviour {}
}
