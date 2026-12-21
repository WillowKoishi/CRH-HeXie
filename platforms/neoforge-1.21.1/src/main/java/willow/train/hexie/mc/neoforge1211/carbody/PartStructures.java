package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Resolves the owning root cell of any multi-block vehicle part before dispatching installation,
 * editing, or assembly. Pack-specific sub-blocks (e.g. CRH2 HeadFloorBlock / HeadBogey) register
 * custom {@link OwnerResolver}s without introducing circular dependencies from Z7 into Z11 packs.
 */
public final class PartStructures {
    @FunctionalInterface
    public interface OwnerResolver {
        /** Returns owning root BlockPos if {@code state} is a special member block, or {@code null} to pass. */
        BlockPos resolveOwner(BlockGetter level, BlockPos pos, BlockState state);
    }

    public record Root(BlockPos pos, BlockState state, PartStructure structure) {}

    private static final List<OwnerResolver> OWNER_RESOLVERS = new CopyOnWriteArrayList<>();

    private PartStructures() {}

    public static void registerOwnerResolver(OwnerResolver resolver) {
        OWNER_RESOLVERS.add(Objects.requireNonNull(resolver, "resolver"));
    }

    public static Root resolve(BlockGetter level, BlockPos pos) {
        if (level instanceof Level world && !world.isLoaded(pos)) return null;
        return resolve(level, pos, level.getBlockState(pos));
    }

    /** Explicit state also validates removals after the member cell has already changed to air. */
    public static Root resolve(BlockGetter level, BlockPos pos, BlockState state) {
        BlockPos root = pos;
        if (state.getBlock() instanceof PartMemberBlock) {
            root = PartMemberBlock.owner(pos, state);
        } else {
            BlockPos customRoot = null;
            for (OwnerResolver resolver : OWNER_RESOLVERS) {
                customRoot = resolver.resolveOwner(level, pos, state);
                if (customRoot != null) break;
            }
            if (customRoot != null) {
                root = customRoot;
            } else if (state.getBlock() instanceof PartStructure part) {
                root = part.partRoot(level, pos, state);
            }
        }
        if (root == null) return null;
        if (level instanceof Level world && !world.isLoaded(root)) return null;
        BlockState owner = level.getBlockState(root);
        if (!(owner.getBlock() instanceof PartStructure part) || !part.partRoot(level, root, owner).equals(root)) {
            return null;
        }
        BlockState expected = part.partCells(level, root, owner).get(pos);
        return expected != null && part.matchesCell(root, owner, pos, expected, state)
                ? new Root(root, owner, part) : null;
    }
}
