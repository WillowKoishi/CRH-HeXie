package willow.train.hexie.mc.neoforge1211.packs.migration;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.carbody.PartCellLayoutCatalog;

/**
 * Removes obsolete CRH2A skirt helper cells ({@code part != 0}) written by legacy saves on chunk load.
 */
@EventBusSubscriber(modid = HexieCore.MOD_ID)
public final class Crh2RemoteShapeMigration {
    private static final String PART_PROPERTY_NAME = "part";

    private Crh2RemoteShapeMigration() {}

    /** No-op: {@link #loaded(ChunkEvent.Load)} is registered via {@link EventBusSubscriber}. */
    public static void registerEvents() {}

    /** Remove only the obsolete helper cells written by the previous skirt implementation. */
    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        var chunk = event.getChunk();
        List<BlockPos> stale = new ArrayList<>();
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir() || !section.maybeHas(Crh2RemoteShapeMigration::isObsoleteRemoteCell)) {
                continue;
            }
            int baseY = chunk.getMinBuildHeight() + i * 16;
            for (int x = 0; x < 16; x++) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (isObsoleteRemoteCell(state)) {
                            stale.add(new BlockPos(
                                    chunk.getPos().getMinBlockX() + x,
                                    baseY + y,
                                    chunk.getPos().getMinBlockZ() + z));
                        }
                    }
                }
            }
        }
        if (!stale.isEmpty()) {
            level.getServer().execute(() -> stale.forEach(pos -> {
                if (!level.hasChunkAt(pos)) {
                    return;
                }
                BlockState state = level.getBlockState(pos);
                if (isObsoleteRemoteCell(state)) {
                    level.removeBlock(pos, false);
                }
            }));
        }
    }

    private static final java.util.Map<net.minecraft.world.level.block.Block, IntegerProperty> OBSOLETE_PART_PROP_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final IntegerProperty NOT_OBSOLETE_SENTINEL = IntegerProperty.create("hexie_none", 0, 1);

    public static boolean isObsoleteRemoteCell(BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        IntegerProperty partProp = OBSOLETE_PART_PROP_CACHE.computeIfAbsent(state.getBlock(), block -> {
            if (!(block.getStateDefinition().getProperty(PART_PROPERTY_NAME) instanceof IntegerProperty prop)) {
                return NOT_OBSOLETE_SENTINEL;
            }
            ResourceLocation key = BuiltInRegistries.BLOCK.getKey(block);
            if (key == null || !HexieCore.MOD_ID.equals(key.getNamespace())) {
                return NOT_OBSOLETE_SENTINEL;
            }
            return PartCellLayoutCatalog.load(key.getPath()).remote() ? prop : NOT_OBSOLETE_SENTINEL;
        });
        return partProp != NOT_OBSOLETE_SENTINEL && state.getValue(partProp) != 0;
    }
}
