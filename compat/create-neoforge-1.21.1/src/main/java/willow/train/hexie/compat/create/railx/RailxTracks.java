package willow.train.hexie.compat.create.railx;

import com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlock;
import com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackMaterial;
import com.lhwdev.minecraft.railx.registry.AllBlockEntityTypes;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackMaterial;
import com.simibubi.create.foundation.data.CreateRegistrate;
import com.tterrag.registrate.util.entry.BlockEntry;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent;
import willow.train.hexie.compat.create.HexieCreateCompatBootstrap;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;

/**
 * Registers RailX hidden flexible track placement variants for HeXie's three Create tracks
 * while retaining HeXie materials, rail models, and original track items.
 */
public final class RailxTracks {
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final Map<ResourceLocation, Entry> ENTRIES = new LinkedHashMap<>();

    public record Entry(
            ResourceLocation materialId,
            ResourceLocation originalBlockId,
            BlockEntry<RailxTrackBlock> block) {}

    private RailxTracks() {}

    /** The placed block is authoritative even when RailX connected it without the flexible key. */
    public static boolean isFlexible(BlockState state) {
        return state != null && state.getBlock() instanceof FlexiTrackBlock;
    }

    public static void registerAll(IEventBus modBus) {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        CreateRegistrate registrate = HexieCreateCompatBootstrap.registrate();
        addTrack(registrate, CreateTrackRegistries.STANDARD_MATERIAL, CreateTrackRegistries.STANDARD_TRACK);
        addTrack(registrate, CreateTrackRegistries.BALLASTLESS_MATERIAL, CreateTrackRegistries.BALLASTLESS_TRACK);
        addTrack(registrate, CreateTrackRegistries.TIELESS_MATERIAL, CreateTrackRegistries.TIELESS_TRACK);
        // Resolve RailX's FlexiTrack block entity registry only after both mods register their block entities.
        modBus.addListener(RailxTracks::addValidBlocks);
    }

    private static synchronized void addTrack(
            CreateRegistrate registrate, TrackMaterial material, BlockEntry<TrackBlock> original) {
        ResourceLocation id = railxBlockId(material.id);
        if (ENTRIES.containsKey(id)) {
            throw new IllegalArgumentException("Duplicate RailX railway: " + id);
        }
        BlockEntry<RailxTrackBlock> entry = registrate
                .block(id.getPath(), properties -> new RailxTrackBlock(properties, material))
                .initialProperties(() -> Blocks.STONE)
                .properties(properties -> properties.mapColor(MapColor.METAL)
                        .strength(0.8F)
                        .sound(SoundType.METAL)
                        .noOcclusion()
                        .forceSolidOn())
                .register();
        FlexiTrackMaterial.INSTANCE.addMaterial(original, entry);
        ENTRIES.put(id, new Entry(material.id, original.getId(), entry));
    }

    public static ResourceLocation railxBlockId(ResourceLocation materialId) {
        return materialId.withPath("railx_" + materialId.getPath() + "_track");
    }

    public static synchronized Map<ResourceLocation, Entry> entries() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(ENTRIES));
    }

    public static synchronized Block[] allTrackBlocks() {
        return ENTRIES.values().stream()
                .map(entry -> entry.block().get())
                .toArray(Block[]::new);
    }

    private static void addValidBlocks(BlockEntityTypeAddBlocksEvent event) {
        Block[] blocks = allTrackBlocks();
        if (blocks.length > 0) {
            event.modify(AllBlockEntityTypes.INSTANCE.getFlexiTrack().get(), blocks);
        }
    }
}
