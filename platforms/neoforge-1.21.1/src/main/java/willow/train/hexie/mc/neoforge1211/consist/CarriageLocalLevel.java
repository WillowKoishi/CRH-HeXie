package willow.train.hexie.mc.neoforge1211.consist;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;

/** A short-lived view for mounted storage and local interactions. Never resolves cells in terrain. */
public final class CarriageLocalLevel extends Level {
    private final ServerLevel server;
    private final CarriageBlockSpace space;
    private final Map<BlockPos, BlockEntity> blockEntities = new HashMap<>();
    private final Map<BlockPos, BlockState> edits = new LinkedHashMap<>();
    private final LevelEntityGetter<Entity> entities = new LevelEntityGetterAdapter<>(new EntityLookup<>(),
            new EntitySectionStorage<>(Entity.class, ignored -> Visibility.HIDDEN));
    private final ChunkSource chunks = new ChunkSource() {
        private final LevelLightEngine light = new LevelLightEngine(this, false, false);
        @Override public Level getLevel() { return CarriageLocalLevel.this; }
        @Override public LevelLightEngine getLightEngine() { return light; }
        @Override public int getLoadedChunksCount() { return 0; }
        @Override public String gatherStats() { return "carriage"; }
        @Override public void tick(BooleanSupplier hasTime, boolean tickChunks) {}
        @Override public LevelChunk getChunk(int x, int z, ChunkStatus status, boolean load) { return null; }
    };

    public CarriageLocalLevel(ServerLevel server, CarriageBlockSpace space) {
        super((WritableLevelData) server.getLevelData(), server.dimension(), server.registryAccess(),
                server.dimensionTypeRegistration(), server.getProfilerSupplier(), false, false, 0L, 0);
        this.server = server;
        this.space = space;
    }

    static Cell cell(BlockPos pos) { return new Cell(pos.getX(), pos.getY(), pos.getZ()); }

    @Override public BlockState getBlockState(BlockPos pos) {
        BlockState edited = edits.get(pos);
        if (edited != null) return edited;
        BlockStateData data = space.getBlock(cell(pos));
        return data.isAir() ? Blocks.AIR.defaultBlockState() : BlockEntityEditMenu.resolveBlockState(data);
    }

    @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    @Override public BlockEntity getBlockEntity(BlockPos pos) { return blockEntities.get(pos); }
    @Override public void setBlockEntity(BlockEntity entity) {
        blockEntities.put(entity.getBlockPos().immutable(), entity);
        entity.setLevel(this);
    }
    @Override public void removeBlockEntity(BlockPos pos) { blockEntities.remove(pos); }
    @Override public void blockEntityChanged(BlockPos pos) {}
    @Override public void updateNeighbourForOutputSignal(BlockPos pos, Block block) {}
    @Override public void updateNeighborsAt(BlockPos pos, Block block) {}
    @Override public void updateNeighborsAtExceptFromFacing(BlockPos pos, Block block, Direction face) {}

    private int buttonDelay = 20;
    int buttonDelay() { return buttonDelay; }

    @Override public void scheduleTick(BlockPos pos, Block block, int delay) {
        if (block instanceof net.minecraft.world.level.block.ButtonBlock) buttonDelay = delay;
    }

    // Only state transitions are permitted here. Placement and destruction require separate handling.
    @Override public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursionLeft) {
        BlockState old = getBlockState(pos);
        if (old == state || old.isAir() || !old.is(state.getBlock())) return false;
        edits.put(pos.immutable(), state);
        return true;
    }

    /** Preserve payloads and properties owned by other modules. */
    public static BlockStateData mergeState(BlockStateData original, BlockState state) {
        Map<String, String> properties = new HashMap<>();
        for (var property : state.getProperties()) {
            properties.put(property.getName(), valueName(state, property));
        }
        return original.withProperties(properties);
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    void commit() {
        space.runBulkStructureEdit(() -> edits.forEach((pos, state) -> {
            Cell cell = cell(pos);
            space.setBlock(cell, mergeState(space.getBlock(cell), state));
        }));
    }

    @Override public void playSeededSound(Player player, double x, double y, double z, Holder<SoundEvent> sound,
                                          SoundSource source, float volume, float pitch, long seed) {
        Vec world = space.worldPose().transform(new Vec(x, y, z));
        server.playSeededSound(null, world.x(), world.y(), world.z(), sound, source, volume, pitch, seed);
    }

    @Override public void playSeededSound(Player player, Entity entity, Holder<SoundEvent> sound,
                                          SoundSource source, float volume, float pitch, long seed) {
        server.playSeededSound(null, entity, sound, source, volume, pitch, seed);
    }

    @Override public MinecraftServer getServer() { return server.getServer(); }
    @Override public ChunkSource getChunkSource() { return chunks; }
    @Override public String gatherChunkSourceStats() { return chunks.gatherStats(); }
    @Override public int getBrightness(LightLayer layer, BlockPos pos) { return 15; }
    @Override public int getRawBrightness(BlockPos pos, int skyDarken) { return 15; }
    @Override public float getShade(Direction face, boolean shade) { return 1; }
    @Override public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
        Vec p = space.worldPose().transform(new Vec(x * 4.0, y * 4.0, z * 4.0));
        return server.getUncachedNoiseBiome((int) Math.floor(p.x() / 4), (int) Math.floor(p.y() / 4), (int) Math.floor(p.z() / 4));
    }
    @Override public int getBlockTint(BlockPos pos, ColorResolver resolver) {
        Vec p = space.worldPose().transform(new Vec(pos.getX(), pos.getY(), pos.getZ()));
        return server.getBlockTint(BlockPos.containing(p.x(), p.y(), p.z()), resolver);
    }
    @Override public FeatureFlagSet enabledFeatures() { return server.enabledFeatures(); }
    @Override public RecipeManager getRecipeManager() { return server.getRecipeManager(); }
    @Override public PotionBrewing potionBrewing() { return server.potionBrewing(); }
    @Override public Scoreboard getScoreboard() { return server.getScoreboard(); }
    @Override public TickRateManager tickRateManager() { return server.tickRateManager(); }
    @Override public float getDayTimeFraction() { return server.getDayTimeFraction(); }
    @Override public float getDayTimePerTick() { return server.getDayTimePerTick(); }
    @Override public void setDayTimeFraction(float fraction) {}
    @Override public void setDayTimePerTick(float speed) {}

    @Override protected LevelEntityGetter<Entity> getEntities() { return entities; }
    @Override public Entity getEntity(int id) { return null; }
    @Override public List<? extends Player> players() { return List.of(); }
    @Override public LevelTickAccess<Block> getBlockTicks() { return BlackholeTickAccess.emptyLevelList(); }
    @Override public LevelTickAccess<Fluid> getFluidTicks() { return BlackholeTickAccess.emptyLevelList(); }
    @Override public MapItemSavedData getMapData(MapId id) { return null; }
    @Override public MapId getFreeMapId() { return new MapId(0); }
    @Override public void setMapData(MapId id, MapItemSavedData data) {}
    @Override public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {}
    @Override public void destroyBlockProgress(int breaker, BlockPos pos, int progress) {}
    @Override public void levelEvent(Player player, int type, BlockPos pos, int data) {}
    @Override public void gameEvent(Holder<GameEvent> event, Vec3 pos, GameEvent.Context context) {}
}
