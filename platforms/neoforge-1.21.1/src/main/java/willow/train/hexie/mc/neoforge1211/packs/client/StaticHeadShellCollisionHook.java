package willow.train.hexie.mc.neoforge1211.packs.client;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog.HeadShellKind;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;
import willow.train.hexie.mc.neoforge1211.packs.blocks.StaticPlayerShellBlock;

/** Loaded-section collision query for the client-side train head and end-face shells. */
public final class StaticHeadShellCollisionHook {
    // All shells fit within three horizontal cells except the eight-block CRH2A nose.
    private static final int NEAR = 3;
    private static final int LONG = 8;
    private static final Predicate<BlockState> SHELL = state -> state.getBlock() instanceof StaticPlayerShellBlock;
    private static final Predicate<BlockState> NORTH = nose(Direction.NORTH);
    private static final Predicate<BlockState> SOUTH = nose(Direction.SOUTH);
    private static final Predicate<BlockState> EAST = nose(Direction.EAST);
    private static final Predicate<BlockState> WEST = nose(Direction.WEST);

    private static Predicate<BlockState> nose(Direction facing) {
        return state -> state.getBlock() instanceof StaticPlayerShellBlock shell
                && shell.headShellKind() == HeadShellKind.CRH2A_HEAD && shell.shellFacing(state) == facing;
    }

    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static final ClientCarriagePhysicsController.StaticShellProvider PROVIDER =
            StaticHeadShellCollisionHook::collectWorldBoxes;

    private StaticHeadShellCollisionHook() {}

    /** Registers this pure-client static shell provider once with {@link ClientCarriagePhysicsController}. */
    public static void install() {
        if (INSTALLED.compareAndSet(false, true)) {
            ClientCarriagePhysicsController.registerStaticShellProvider(PROVIDER);
        }
    }

    /** Search the owners directly. Floor members can be absent while a structure is being loaded. */
    public static List<AABB> collectWorldBoxes(ClientLevel level, AABB query) {
        if (level == null || query == null || !finite(query)) return List.of();
        // The tallest roof extends to +4.135, the lowest skirt to -0.0875 relative to its owner.
        int minY = Math.max(level.getMinBuildHeight(), floor(query.minY() - 4));
        int maxY = Math.min(level.getMaxBuildHeight() - 1, floor(query.maxY() + 1));
        if (minY > maxY) return List.of();
        int maxChunkX = floor(query.maxX() + LONG) >> 4;
        int maxChunkZ = floor(query.maxZ() + LONG) >> 4;
        List<AABB> found = null;
        for (int cx = floor(query.minX() - LONG) >> 4; cx <= maxChunkX; cx++) {
            for (int cz = floor(query.minZ() - LONG) >> 4; cz <= maxChunkZ; cz++) {
                BlockGetter source = level.getChunkForCollisions(cx, cz);
                if (source == null) continue;
                for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
                    LevelChunkSection section = null;
                    if (source instanceof ChunkAccess chunk) {
                        int index = chunk.getSectionIndex(sy << 4);
                        if (index < 0 || index >= chunk.getSectionsCount()) continue;
                        section = chunk.getSection(index);
                        if (section.hasOnlyAir() || !section.maybeHas(SHELL)) continue;
                    }
                    int y = sy << 4;
                    found = scan(query, source, section, cx << 4, cz << 4,
                            Math.max(minY, y), Math.min(maxY, y + 15), found);
                }
            }
        }
        return found == null ? List.of() : found;
    }

    private static boolean finite(AABB box) {
        return Double.isFinite(box.minX()) && Double.isFinite(box.maxX())
                && Double.isFinite(box.minY()) && Double.isFinite(box.maxY())
                && Double.isFinite(box.minZ()) && Double.isFinite(box.maxZ());
    }

    private static int floor(double position) {
        return (int) Math.floor(position);
    }

    private static int reach(LevelChunkSection section, Predicate<BlockState> facing) {
        return section == null || section.maybeHas(facing) ? LONG : NEAR;
    }

    private static List<AABB> scan(AABB query, BlockGetter source, LevelChunkSection section, int originX, int originZ,
                                   int minY, int maxY, List<AABB> found) {
        int x0 = Math.max(originX, floor(query.minX() - reach(section, EAST)));
        int x1 = Math.min(originX + 15, floor(query.maxX() + reach(section, WEST)));
        int z0 = Math.max(originZ, floor(query.minZ() - reach(section, SOUTH)));
        int z1 = Math.min(originZ + 15, floor(query.maxZ() + reach(section, NORTH)));
        if (x0 > x1 || z0 > z1) return found;
        BlockPos.MutableBlockPos cursor = section == null ? new BlockPos.MutableBlockPos() : null;
        for (int y = minY; y <= maxY; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    BlockState state = section != null ? section.getBlockState(x & 15, y & 15, z & 15)
                            : source.getBlockState(cursor.set(x, y, z));
                    if (state.getBlock() instanceof StaticPlayerShellBlock shell) {
                        found = intersect(query, x, y, z, shell.playerCollisionBoxes(state), found);
                    }
                }
            }
        }
        return found;
    }

    private static List<AABB> intersect(AABB query, int x, int y, int z,
                                        List<net.minecraft.world.phys.AABB> boxes, List<AABB> found) {
        if (boxes == null) return found;
        for (int i = 0; i < boxes.size(); i++) {
            var box = boxes.get(i);
            if (box == null || box.minX + x >= query.maxX() || box.maxX + x <= query.minX()
                    || box.minY + y >= query.maxY() || box.maxY + y <= query.minY()
                    || box.minZ + z >= query.maxZ() || box.maxZ + z <= query.minZ()) continue;
            if (found == null) found = new ArrayList<>();
            found.add(new AABB(box.minX + x, box.minY + y, box.minZ + z,
                    box.maxX + x, box.maxY + y, box.maxZ + z));
        }
        return found;
    }
}
