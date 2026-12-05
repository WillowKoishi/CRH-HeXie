package willow.train.hexie.compat.create.interaction;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import java.util.ArrayList;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH1DoorBlockView;
import willow.train.hexie.compat.create.itrains.CreateiTrainsConsistResolver;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.core.api.interaction.BlockControlUse;

/** Server-side consist-wide passenger-door operation using the existing block/actor sync path. */
public final class CRH1CabDoorControl {
    private record Door(AbstractContraptionEntity carrier, StructureBlockInfo lower, StructureBlockInfo upper) {}

    private CRH1CabDoorControl() {}

    /** Rotate a source-local side into another carriage's consist coordinate basis. */
    public static Direction sideFor(Direction side, Direction sourceForward, Direction targetForward) {
        int turns = Math.floorMod(targetForward.get2DDataValue() - sourceForward.get2DDataValue(), 4);
        for (int i = 0; i < turns; i++) side = side.getClockWise();
        return side;
    }

    public static InteractionResult toggle(BlockControlUse use, Direction side) {
        if (!(use.target().carrier() instanceof AbstractContraptionEntity source)
                || source.isRemoved() || source.getContraption() == null
                || source.level().isClientSide || source.level() != use.player().level())
            return InteractionResult.FAIL;
        var doors = new ArrayList<Door>();
        for (var carrier : CreateiTrainsConsistResolver.resolveTrainCarriers(source)) {
            Direction facing = sideFor(side, forward(source), forward(carrier));
            var blocks = carrier.getContraption().getBlocks();
            for (var info : blocks.values()) {
                var state = info.state();
                if (!(state.getBlock() instanceof CRH1DoorBlockView)
                        || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                        || state.getValue(DoorBlock.FACING) != facing) continue;
                var upper = blocks.get(info.pos().above());
                if (upper != null && upper.state().is(state.getBlock())
                        && upper.state().getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER)
                    doors.add(new Door(carrier, info, upper));
            }
        }
        if (doors.isEmpty()) return InteractionResult.FAIL;
        boolean open = doors.stream().anyMatch(door -> !door.lower.state().getValue(DoorBlock.OPEN));
        for (var door : doors) {
            setOpen(door.carrier, door.lower, open);
            setOpen(door.carrier, door.upper, open);
        }
        source.level().playSound(null, source.blockPosition(), open ? SoundEvents.IRON_DOOR_OPEN
                : SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1, .9f);
        return InteractionResult.SUCCESS;
    }

    private static Direction forward(AbstractContraptionEntity carrier) {
        if (carrier instanceof SnapshotCarriageEntity snapshot)
            return snapshot.motion() != null ? snapshot.motion().forward(snapshot.getUUID()) : snapshot.originalForward();
        return carrier.getContraption() instanceof CarriageContraption carriage
                ? carriage.getAssemblyDirection() : Direction.NORTH;
    }

    static void setOpen(AbstractContraptionEntity carrier, StructureBlockInfo info, boolean open) {
        if (info.state().getValue(DoorBlock.OPEN) == open) return;
        var next = new StructureBlockInfo(info.pos(), info.state().setValue(DoorBlock.OPEN, open), info.nbt());
        carrier.setBlock(info.pos(), next);
        var actor = carrier.getContraption().getActorAt(info.pos());
        if (actor != null) {
            actor.left = next;
            if (actor.right != null) actor.right.state = next.state();
        }
        carrier.getContraption().invalidateColliders();
    }
}
