package willow.train.hexie.compat.create.cee;

import com.george_vi.electroenergetics.content.railway_electrification.pantograph.PantographBlock;
import com.george_vi.electroenergetics.mixin_interfaces.IPantographList;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.shadow.ShadowCarriageContraption;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/** Installed only in HeXie's projection, leaving native Create contraptions alone. */
final class CeePantographInteraction extends MovingInteractionBehaviour {
    static final CeePantographInteraction INSTANCE = new CeePantographInteraction();

    @Override
    public boolean handlePlayerInteraction(Player player, InteractionHand hand, BlockPos pos,
                                           AbstractContraptionEntity entity) {
        if (player.isSpectator() || !player.getItemInHand(hand).isEmpty()
                || !(entity instanceof ShadowCarriageEntity shadow)) return false;
        if (entity.level().isClientSide()) return true;
        if (!(entity.getContraption() instanceof ShadowCarriageContraption carriage)) return false;
        var block = carriage.getBlocks().get(pos);
        if (block == null || block.nbt() == null || !(block.state().getBlock() instanceof PantographBlock)) return false;

        var partner = partner(carriage, block);
        Boolean raised = null; // Sneak-use restores automatic tracking on both halves.
        if (!player.isShiftKeyDown()) {
            boolean up = block.nbt().contains(PantographMounting.CEE_RAISED)
                    ? block.nbt().getBoolean(PantographMounting.CEE_RAISED)
                    : inContact(shadow, block) || (partner != null && inContact(shadow, partner));
            raised = !up;
        }
        carriage.setCeePantograph(block, raised);
        if (partner != null) carriage.setCeePantograph(partner, raised);
        return true;
    }

    private static boolean inContact(ShadowCarriageEntity shadow, StructureBlockInfo block) {
        if (shadow.getCarriage() instanceof IPantographList list) {
            var entry = list.getPantographState(block.pos());
            if (entry != null && entry.active && entry.pos != null) return true;
        }
        // Motorless and local trains still follow wires on the client, but have no circuit.
        // Only the first click in automatic mode needs CEE's geometric test.
        var actor = shadow.getContraption().getActorAt(block.pos());
        if (actor == null || actor.right == null || actor.right.disabled
                || !(shadow.level() instanceof ServerLevel level)
                || !(MovementBehaviour.REGISTRY.get(block.state().getBlock()) instanceof PantographMounting.CeeWireProbe probe))
            return false;
        var type = ((PantographBlock) block.state().getBlock()).getPantographType(block.state());
        float halfReach = type.reach / 2;
        Vec3 local = Vec3.atLowerCornerOf(block.pos()).add(.5, type.topOffset + halfReach
                + PantographMounting.movingOffset(actor.right), .5)
                .relative(block.state().getValue(PantographBlock.FACING), -type.backOffset);
        Vec3 center = shadow.toGlobalVector(local, 1);
        var wires = InfrastructureSavedData.load(level).wireSimulationState;
        return SectionPos.cube(SectionPos.of(center), 1).anyMatch(section -> {
            for (var wire : wires.getConnectionsInSection(section.asLong()).values()) {
                if (!wire.isCatenary && wire.wireData.wireType().getSag() != 0) continue;
                if (probe.hexie$checkCatenary(wire.pos1, wire.pos2, center, actor.right, halfReach) != null) return true;
            }
            return false;
        });
    }

    private static StructureBlockInfo partner(ShadowCarriageContraption carriage, StructureBlockInfo block) {
        if (!block.state().getValue(PantographBlock.DOUBLE)) return null;
        Direction opposite = block.state().getValue(PantographBlock.FACING).getOpposite();
        var other = carriage.getBlocks().get(block.pos().relative(opposite));
        return other != null && other.nbt() != null && other.state().is(block.state().getBlock())
                && other.state().getValue(PantographBlock.DOUBLE)
                && other.state().getValue(PantographBlock.FACING) == opposite ? other : null;
    }
}
