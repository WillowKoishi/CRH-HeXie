package willow.train.hexie.mc.neoforge1211.packs.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;
import willow.train.hexie.mc.neoforge1211.packs.blocks.StaticPlayerShellBlock;

/**
 * Pure-client static head and end-face collision provider ({@code P1-21}) wiring all 6
 * {@link StaticPlayerShellBlock} roots ({@code crh2a_head}, {@code crh2a_endface},
 * {@code crh1a_head}, {@code crh1a_endface}, {@code ss7d_head}, {@code carriage25g_endface_dc600})
 * directly into {@link ClientCarriagePhysicsController}'s pure-Java 3D SAT pipeline.
 *
 * <p>Uses stateless chunk-section palette pre-filtering ({@link LevelChunkSection#maybeHas})
 * without any persistent chunk cache, server-side collision hook, or Minecraft collision mixin.
 */
public final class StaticHeadShellCollisionHook {
    /**
     * Covers maximum horizontal overhang across all 6 static shells in all 4 cardinal facings
     * (CRH1A head reaches +3.15 blocks east/south; CRH2A head extends 9 blocks via floor members).
     */
    private static final int SEARCH_HORIZONTAL_MARGIN = 3;
    /** Covers maximum shell height above root (25G non-AC roof cap reaches +4.135 blocks). */
    private static final int SEARCH_BELOW_MARGIN = 5;
    /** Covers shells extending below root Y (CRH2A end-face skirt reaches -0.0875 blocks). */
    private static final int SEARCH_ABOVE_MARGIN = 1;

    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static final Predicate<BlockState> SHELL_CANDIDATE_PREDICATE =
            StaticHeadShellCollisionHook::isShellCandidateCell;
    private static final ClientCarriagePhysicsController.StaticShellProvider PROVIDER =
            StaticHeadShellCollisionHook::collectWorldBoxes;

    private StaticHeadShellCollisionHook() {}

    /** Registers this pure-client static shell provider once with {@link ClientCarriagePhysicsController}. */
    public static void install() {
        if (INSTALLED.compareAndSet(false, true)) {
            ClientCarriagePhysicsController.registerStaticShellProvider(PROVIDER);
        }
    }

    /**
     * Collects all world-space {@link AABB} shell boxes intersecting {@code queryWorldAabb} from
     * nearby loaded {@link StaticPlayerShellBlock} roots (discovered directly or via multi-block
     * head floor {@link PartStructure} members).
     */
    public static List<AABB> collectWorldBoxes(ClientLevel level, AABB queryWorldAabb) {
        if (level == null || queryWorldAabb == null) {
            return List.of();
        }
        double qMinX = queryWorldAabb.minX();
        double qMinY = queryWorldAabb.minY();
        double qMinZ = queryWorldAabb.minZ();
        double qMaxX = queryWorldAabb.maxX();
        double qMaxY = queryWorldAabb.maxY();
        double qMaxZ = queryWorldAabb.maxZ();
        if (!Double.isFinite(qMinX) || !Double.isFinite(qMinY) || !Double.isFinite(qMinZ)
                || !Double.isFinite(qMaxX) || !Double.isFinite(qMaxY) || !Double.isFinite(qMaxZ)) {
            return List.of();
        }

        int minX = Mth.floor(qMinX) - SEARCH_HORIZONTAL_MARGIN;
        int maxX = Mth.floor(qMaxX) + SEARCH_HORIZONTAL_MARGIN;
        int minY = Math.max(level.getMinBuildHeight(), Mth.floor(qMinY) - SEARCH_BELOW_MARGIN);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, Mth.floor(qMaxY) + SEARCH_ABOVE_MARGIN);
        int minZ = Mth.floor(qMinZ) - SEARCH_HORIZONTAL_MARGIN;
        int maxZ = Mth.floor(qMaxZ) + SEARCH_HORIZONTAL_MARGIN;
        if (minY > maxY) {
            return List.of();
        }

        Set<BlockPos> roots = null;
        BlockPos.MutableBlockPos cursor = null;
        int minChunkX = minX >> 4;
        int maxChunkX = maxX >> 4;
        int minChunkZ = minZ >> 4;
        int maxChunkZ = maxZ >> 4;
        int minSectionY = minY >> 4;
        int maxSectionY = maxY >> 4;

        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            int chunkMinX = cx << 4;
            int x0 = Math.max(minX, chunkMinX);
            int x1 = Math.min(maxX, chunkMinX + 15);
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                // Never load or generate missing chunks on the client.
                BlockGetter source = level.getChunkForCollisions(cx, cz);
                if (source == null) {
                    continue;
                }
                int chunkMinZ = cz << 4;
                int z0 = Math.max(minZ, chunkMinZ);
                int z1 = Math.min(maxZ, chunkMinZ + 15);
                if (source instanceof ChunkAccess chunk) {
                    LevelChunkSection[] sections = chunk.getSections();
                    for (int sy = minSectionY; sy <= maxSectionY; sy++) {
                        int sectionIndex = chunk.getSectionIndex(sy << 4);
                        if (sectionIndex < 0 || sectionIndex >= sections.length) {
                            continue;
                        }
                        LevelChunkSection section = sections[sectionIndex];
                        if (section == null || section.hasOnlyAir() || !section.maybeHas(SHELL_CANDIDATE_PREDICATE)) {
                            continue;
                        }
                        int sectionMinY = sy << 4;
                        int y0 = Math.max(minY, sectionMinY);
                        int y1 = Math.min(maxY, sectionMinY + 15);
                        for (int y = y0; y <= y1; y++) {
                            int ly = y & 15;
                            for (int z = z0; z <= z1; z++) {
                                int lz = z & 15;
                                for (int x = x0; x <= x1; x++) {
                                    BlockState state = section.getBlockState(x & 15, ly, lz);
                                    Block block = state.getBlock();
                                    if (block instanceof StaticPlayerShellBlock) {
                                        if (roots == null) {
                                            roots = new HashSet<>();
                                        }
                                        roots.add(new BlockPos(x, y, z));
                                    } else if (block instanceof PartStructure part && part.isPartMember()) {
                                        if (cursor == null) {
                                            cursor = new BlockPos.MutableBlockPos();
                                        }
                                        cursor.set(x, y, z);
                                        roots = resolvePartMemberRoot(level, cursor, state, part, roots);
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (cursor == null) {
                        cursor = new BlockPos.MutableBlockPos();
                    }
                    for (int y = minY; y <= maxY; y++) {
                        for (int z = z0; z <= z1; z++) {
                            for (int x = x0; x <= x1; x++) {
                                cursor.set(x, y, z);
                                BlockState state = source.getBlockState(cursor);
                                Block block = state.getBlock();
                                if (block instanceof StaticPlayerShellBlock) {
                                    if (roots == null) {
                                        roots = new HashSet<>();
                                    }
                                    roots.add(cursor.immutable());
                                } else if (block instanceof PartStructure part && part.isPartMember()) {
                                    roots = resolvePartMemberRoot(level, cursor, state, part, roots);
                                }
                            }
                        }
                    }
                }
            }
        }

        if (roots == null || roots.isEmpty()) {
            return List.of();
        }

        List<AABB> result = null;
        for (BlockPos root : roots) {
            if (!level.hasChunkAt(root)) {
                continue;
            }
            BlockState rootState = level.getBlockState(root);
            if (!(rootState.getBlock() instanceof StaticPlayerShellBlock shell)) {
                continue;
            }
            List<net.minecraft.world.phys.AABB> localBoxes = shell.playerCollisionBoxes(rootState);
            if (localBoxes == null || localBoxes.isEmpty()) {
                continue;
            }
            int rx = root.getX();
            int ry = root.getY();
            int rz = root.getZ();
            for (int i = 0; i < localBoxes.size(); i++) {
                net.minecraft.world.phys.AABB local = localBoxes.get(i);
                if (local == null) {
                    continue;
                }
                double boxMinX = local.minX + rx;
                double boxMinY = local.minY + ry;
                double boxMinZ = local.minZ + rz;
                double boxMaxX = local.maxX + rx;
                double boxMaxY = local.maxY + ry;
                double boxMaxZ = local.maxZ + rz;
                if (boxMinX <= boxMaxX && boxMinY <= boxMaxY && boxMinZ <= boxMaxZ
                        && boxMinX < qMaxX && boxMaxX > qMinX
                        && boxMinY < qMaxY && boxMaxY > qMinY
                        && boxMinZ < qMaxZ && boxMaxZ > qMinZ) {
                    if (result == null) {
                        result = new ArrayList<>();
                    }
                    result.add(new AABB(boxMinX, boxMinY, boxMinZ, boxMaxX, boxMaxY, boxMaxZ));
                }
            }
        }
        return result == null ? List.of() : result;
    }

    private static boolean isShellCandidateCell(BlockState state) {
        Block block = state.getBlock();
        return block instanceof StaticPlayerShellBlock
                || (block instanceof PartStructure part && part.isPartMember());
    }

    private static Set<BlockPos> resolvePartMemberRoot(
            ClientLevel level,
            BlockPos memberPos,
            BlockState memberState,
            PartStructure part,
            Set<BlockPos> roots) {
        BlockPos root = part.partRoot(level, memberPos, memberState);
        if (root == null || (roots != null && roots.contains(root)) || !level.hasChunkAt(root)) {
            return roots;
        }
        BlockState rootState = level.getBlockState(root);
        if (!isMatchingShellOwner(memberState, rootState)) {
            return roots;
        }
        if (roots == null) {
            roots = new HashSet<>();
        }
        roots.add(root.immutable());
        return roots;
    }

    private static boolean isMatchingShellOwner(BlockState memberState, BlockState rootState) {
        if (!(rootState.getBlock() instanceof StaticPlayerShellBlock shell)) {
            return false;
        }
        if (!(rootState.getBlock() instanceof PartStructure)) {
            return false;
        }
        if (memberState.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return shell.shellFacing(rootState) == memberState.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        return true;
    }
}
