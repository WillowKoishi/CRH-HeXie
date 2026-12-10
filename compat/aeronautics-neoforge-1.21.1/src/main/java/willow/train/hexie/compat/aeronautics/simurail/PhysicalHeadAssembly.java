package willow.train.hexie.compat.aeronautics.simurail;

import dev.simulated_team.simulated.index.SimBlockMovementChecks;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.packs.blocks.HeadFloor45Block;

/** Keep one CRH2A physical fishhead together when Simulated discovers its movable structure. */
public final class PhysicalHeadAssembly {
    private static boolean registered;

    private PhysicalHeadAssembly() {}

    public static void register() {
        if (registered) return;
        registered = true;
        SimBlockMovementChecks.registerAdditionalBlocks(PhysicalHeadAssembly::additionalBlocks);
    }

    private static Iterable<BlockPos> additionalBlocks(BlockState state, Level level, BlockPos pos, Set<BlockPos> visited) {
        if (!candidate(state)) return List.of();
        PartStructures.Root root = PartStructures.resolve(level, pos, state);
        if (root == null || !(root.structure() instanceof PhysicalHeadBlock)) return List.of();

        List<BlockPos> members = new ArrayList<>();
        for (var cell : root.structure().partCells(level, root.pos(), root.state()).entrySet()) {
            if (!visited.contains(cell.getKey()) && level.hasChunkAt(cell.getKey())
                    && root.structure().ownsCell(level, root.pos(), root.state(), cell.getKey(), cell.getValue())) {
                members.add(cell.getKey());
            }
        }
        return members;
    }

    /** Reject a damaged or partly unloaded head before Simulated starts moving any of its cells. */
    public static boolean movementAllowed(BlockState state, Level level, BlockPos pos) {
        if (!candidate(state)) return true;
        PartStructures.Root root = PartStructures.resolve(level, pos, state);
        if (root == null) {
            return !(state.getBlock() instanceof PhysicalHeadBlock)
                    && !(state.getBlock() instanceof PhysicalHeadBogeyBlock);
        }
        return !(root.structure() instanceof PhysicalHeadBlock)
                || PartInstallation.complete(level, root.pos(), root.state(), root.structure());
    }

    private static boolean candidate(BlockState state) {
        return state.getBlock() instanceof PhysicalHeadBlock
                || state.getBlock() instanceof PhysicalHeadBogeyBlock
                || state.getBlock() instanceof HeadFloor45Block;
    }
}
