               package willow.train.hexie.world.blockinteract;

import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.api.interaction.BlockControl;
import willow.train.hexie.core.api.interaction.BlockControlUse;
import willow.train.hexie.core.api.interaction.ControlState;
import willow.train.hexie.world.blocks.emu.CRH1DoorBlock;
import willow.train.hexie.world.itrains.StaticCarriageDiscovery;

/** Each press sets all passenger doors on one side to the same open/closed state. */
public enum CRH1CabDoorButton implements BlockControl.Button {
    LEFT("left"), RIGHT("right");

    private final String side;

    CRH1CabDoorButton(String side) { this.side = side; }

    @Override public String id() { return "crh1a_" + side + "_door_button"; }
    @Override public boolean showTooltip() { return true; }
    @Override public Component nameText() { return Component.translatable("gui.hexie.cab.crh1_" + side + "_door_button"); }
    @Override public Component valueText(ControlState state) { return Component.empty(); }

    public Direction side(Direction cabFacing) {
        return this == LEFT ? cabFacing.getCounterClockWise() : cabFacing.getClockWise();
    }

    public InteractionResult operate(BlockControlUse use, Direction cabFacing) {
        var player = use.player();
        if (!player.isAlive() || player.isSpectator() || !player.mayBuild()) return InteractionResult.FAIL;
        if (player.level().isClientSide) return InteractionResult.SUCCESS;
        Direction facing = side(cabFacing);
        if (use.target().carrier() != null)
            return HexieBridges.createDoor().toggleCRH1CabDoors(use, facing);
        if (!(use.target().blocks() instanceof ServerLevel level) || player.level() != level)
            return InteractionResult.FAIL;
        var doors = StaticCarriageDiscovery.discover(level, use.target().position()).blocks().stream()
                .filter(pos -> level.getBlockState(pos).getBlock() instanceof CRH1DoorBlock)
                .filter(pos -> level.getBlockState(pos).getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                        && level.getBlockState(pos).getValue(DoorBlock.FACING) == facing).toList();
        if (doors.isEmpty() || doors.stream().anyMatch(pos -> !level.mayInteract(player, pos)))
            return InteractionResult.FAIL;
        boolean open = doors.stream().anyMatch(pos -> !level.getBlockState(pos).getValue(DoorBlock.OPEN));
        for (var pos : doors) {
            var state = level.getBlockState(pos);
            ((DoorBlock) state.getBlock()).setOpen(player, level, state, pos, open);
        }
        return InteractionResult.SUCCESS;
    }
}
