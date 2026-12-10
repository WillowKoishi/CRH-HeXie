package willow.train.hexie.compat.aeronautics.simurail;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import java.util.HashSet;
import java.util.LinkedHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.carbody.PartInstallation;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.packs.blocks.HeadFloor45Block;

/** Ordinary Sable assembly selects complete physical fishheads; explicit shatter commands keep their own semantics. */
public final class PhysicalHeadCommandAssembly {
    private static final DynamicCommandExceptionType INCOMPLETE = new DynamicCommandExceptionType(pos ->
            Component.translatableWithFallback("hexie.command.physical_head.incomplete",
                    "The physical fishhead at %s is incomplete or not fully loaded.", pos));

    public record Selection(Iterable<BlockPos> blocks, BoundingBox3ic bounds) {}

    private PhysicalHeadCommandAssembly() {}

    public static Selection includeWholeHeads(ServerLevel level, Iterable<BlockPos> blocks, BoundingBox3ic bounds)
            throws CommandSyntaxException {
        var selected = new LinkedHashSet<BlockPos>();
        blocks.forEach(pos -> selected.add(pos.immutable()));
        var expanded = new LinkedHashSet<>(selected);
        var checkedRoots = new HashSet<BlockPos>();
        var expandedBounds = new BoundingBox3i(bounds);
        for (BlockPos pos : selected) {
            if (!level.hasChunkAt(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof PhysicalHeadBlock)
                    && !(state.getBlock() instanceof PhysicalHeadBogeyBlock)
                    && !(state.getBlock() instanceof HeadFloor45Block)) {
                continue;
            }
            PartStructures.Root root = PartStructures.resolve(level, pos, state);
            if (root == null) {
                if (state.getBlock() instanceof PhysicalHeadBlock || state.getBlock() instanceof PhysicalHeadBogeyBlock) {
                    throw INCOMPLETE.create(pos.toShortString());
                }
                continue;
            }
            if (!(root.structure() instanceof PhysicalHeadBlock) || !checkedRoots.add(root.pos())) continue;
            if (!PartInstallation.complete(level, root.pos(), root.state(), root.structure())) {
                throw INCOMPLETE.create(root.pos().toShortString());
            }
            for (BlockPos member : root.structure().partCells(level, root.pos(), root.state()).keySet()) {
                if (expanded.add(member)) {
                    expandedBounds.expandTo(member.getX(), member.getY(), member.getZ());
                }
            }
        }
        return new Selection(expanded, expandedBounds);
    }
}
