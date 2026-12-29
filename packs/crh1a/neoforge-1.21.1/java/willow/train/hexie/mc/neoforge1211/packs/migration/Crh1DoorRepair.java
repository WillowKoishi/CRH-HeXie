package willow.train.hexie.mc.neoforge1211.packs.migration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartMemberBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks;
import willow.train.hexie.mc.neoforge1211.packs.crh1a.Crh1aPackRegistries;

/**
 * Restore legacy CRH1A door ownership without replacing either visible half or unrelated blocks.
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID)
public final class Crh1DoorRepair {
    public enum Result { COMPLETE, REPAIRED, DEFERRED, BLOCKED, NOT_APPLICABLE }

    private Crh1DoorRepair() {}

    /** Idempotent no-op: {@link #onChunkLoad(ChunkEvent.Load)} is registered via {@link EventBusSubscriber}. */
    public static void registerEvents() {}

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel world) || !(event.getChunk() instanceof LevelChunk chunk)) {
            return;
        }
        var roots = new ArrayList<BlockPos>();
        for (BlockPos pos : chunk.getBlockEntitiesPos()) {
            BlockState state = chunk.getBlockState(pos);
            if (state.getBlock() instanceof Crh1AndCrh2DoorBlocks.Crh1DoorBlock
                    && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER) {
                roots.add(pos.immutable());
            }
        }
        if (!roots.isEmpty()) {
            world.getServer().execute(() -> roots.forEach(p -> schedule(world, p)));
        }
    }

    /** Healthy doors never receive a repair tick; neighbour changes retry a previously blocked layout. */
    public static void schedule(ServerLevel world, BlockPos root) {
        if (PartInstallation.mutating() || !world.isLoaded(root) || world.isOutsideBuildHeight(root.above())) {
            return;
        }
        BlockState state = world.getBlockState(root);
        if (!(state.getBlock() instanceof Crh1AndCrh2DoorBlocks.Crh1DoorBlock door)
                || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) {
            return;
        }
        BlockPos right = root.relative(state.getValue(DoorBlock.FACING).getClockWise());
        Block memberBlock = Crh1aPackRegistries.CRH1A_PSG_DOOR_MEMBER.get();
        for (BlockPos pos : new BlockPos[]{right, right.above()}) {
            if (!world.isLoaded(pos)) {
                world.scheduleTick(root, door, 20);
                return;
            }
            BlockState member = world.getBlockState(pos);
            if (!member.is(memberBlock) || !PartMemberBlock.owner(pos, member).equals(root)) {
                world.scheduleTick(root, door, 1);
                return;
            }
        }
    }

    /** Validate both destinations before atomically restoring only the second column. */
    public static Result repair(ServerLevel world, BlockPos root) {
        if (PartInstallation.mutating() || !world.isLoaded(root)) {
            return Result.DEFERRED;
        }
        BlockState state = world.getBlockState(root);
        if (!(state.getBlock() instanceof Crh1AndCrh2DoorBlocks.Crh1DoorBlock door)
                || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) {
            return Result.NOT_APPLICABLE;
        }
        if (!world.getBlockState(root.above()).equals(state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))) {
            return Result.NOT_APPLICABLE;
        }
        Block memberBlock = Crh1aPackRegistries.CRH1A_PSG_DOOR_MEMBER.get();
        Map<BlockPos, BlockState> previous = new LinkedHashMap<>();
        Map<BlockPos, BlockState> expected = new LinkedHashMap<>();
        boolean changed = false;
        for (var entry : door.partCells(world, root, state).entrySet()) {
            if (!entry.getValue().is(memberBlock)) {
                continue;
            }
            BlockPos pos = entry.getKey();
            if (!world.isLoaded(pos)) {
                return Result.DEFERRED;
            }
            BlockState current = world.getBlockState(pos);
            previous.put(pos, current);
            expected.put(pos, entry.getValue());
            if (current.equals(entry.getValue())) {
                continue;
            }
            changed = true;
            if (world.getBlockEntity(pos) != null) {
                return Result.BLOCKED;
            }
            if (current.isAir()) {
                continue;
            }
            if (!current.is(memberBlock)) {
                return Result.BLOCKED;
            }
            if (PartMemberBlock.waitingForOwner(world, pos, current)) {
                return Result.DEFERRED;
            }
            if (PartStructures.resolve(world, pos, current) != null) {
                return Result.BLOCKED;
            }
        }
        if (!changed) {
            return Result.COMPLETE;
        }
        return PartInstallation.replace(world, previous, expected, p -> false, p -> true)
                ? Result.REPAIRED
                : Result.BLOCKED;
    }
}
