package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * Atomically upgrades loaded legacy single-root multi-cell parts and prunes orphaned
 * {@link PartMemberBlock} cells on chunk load, matching original {@code PartLayoutMigration}.
 */
public final class PartLayoutMigration {
    private static final Map<ServerLevel, LinkedHashSet<BlockPos>> PENDING = new WeakHashMap<>();

    private PartLayoutMigration() {}

    public static void registerEvents() {
        NeoForge.EVENT_BUS.addListener(PartLayoutMigration::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(PartLayoutMigration::onLevelTick);
    }

    private static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        LinkedHashSet<BlockPos> pending = PENDING.computeIfAbsent(level, ignored -> new LinkedHashSet<>());
        LevelChunkSection[] sections = chunk.getSections();
        BlockPos origin = chunk.getPos().getWorldPosition();
        for (int index = 0; index < sections.length; index++) {
            LevelChunkSection section = sections[index];
            if (section == null || section.hasOnlyAir()) continue;
            if (!section.maybeHas(s -> s.getBlock() instanceof PartStructure || s.getBlock() instanceof PartMemberBlock)) {
                continue;
            }
            int baseY = chunk.getSectionYFromSectionIndex(index) * 16;
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        BlockState state = section.getBlockState(x, y, z);
                        var blk = state.getBlock();
                        if (blk instanceof PartMemberBlock) {
                            pending.add(new BlockPos(origin.getX() + x, baseY + y, origin.getZ() + z));
                            continue;
                        }
                        if (!(blk instanceof PartStructure part) || part.isPartMember()) continue;
                        BlockPos pos = new BlockPos(origin.getX() + x, baseY + y, origin.getZ() + z);
                        if (!part.partRoot(level, pos, state).equals(pos)) continue;
                        if (LegacyPartLayout.supports(state) || part.requiresLayoutMigration()) {
                            pending.add(pos);
                        }
                    }
                }
            }
        }
    }

    private static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 20 != 0) return;
        LinkedHashSet<BlockPos> pending = PENDING.get(level);
        if (pending == null || pending.isEmpty()) return;
        var batch = pending.stream().limit(64).toList();
        pending.removeAll(batch);
        for (BlockPos pos : batch) {
            if (!level.hasChunkAt(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof PartMemberBlock) {
                if (!PartMemberBlock.checkOwner(level, pos, state)) pending.add(pos);
                continue;
            }
            if (!(state.getBlock() instanceof PartStructure part)
                    || part.isPartMember()
                    || !part.partRoot(level, pos, state).equals(pos)) {
                continue;
            }
            BlockState target = LegacyPartLayout.placed(state);
            if (!PartInstallation.install(level, part.partCells(level, pos, target), pos::equals, at -> true)) {
                pending.add(pos);
            }
        }
    }
}
