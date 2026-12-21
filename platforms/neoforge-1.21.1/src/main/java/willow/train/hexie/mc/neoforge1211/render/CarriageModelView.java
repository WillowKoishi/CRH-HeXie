package willow.train.hexie.mc.neoforge1211.render;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.OpaqueNbtFallback;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.compat.CopycatPanels;

/** Detached carriage coordinates for culling and model data, world coordinates for biome tint. */
final class CarriageModelView implements BlockAndTintGetter {
    interface Neighbor {
        BlockState state();
        boolean dynamic();
    }

    final BlockColors colors;
    private final ClientLevel level;
    private final BlockPos anchor;
    private Map<BlockPos, ? extends Neighbor> states = Map.of();
    private Map<BlockPos, Integer> windowAxes = Map.of();
    private final BlockPos.MutableBlockPos adjacent = new BlockPos.MutableBlockPos();
    private Map<BlockPos, BlockEntity> entities;
    private Map<OpaqueNbtFallback, CompoundTag> templates;
    private int minimum;
    private int height;

    CarriageModelView(ClientLevel level, BlockPos anchor, BlockColors colors) {
        this.level = level;
        this.anchor = anchor == null ? BlockPos.ZERO : anchor;
        this.colors = colors;
        minimum = level == null ? -64 : level.getMinBuildHeight();
        height = level == null ? 384 : level.getHeight();
    }

    // A cache hit only needs the anchor above. Populate neighbors on a miss, before querying any model.
    void populate(Map<BlockPos, ? extends Neighbor> cells, Map<BlockPos, Integer> axes, int minY, int maxY) {
        states = cells;
        windowAxes = axes;
        minimum = level == null ? minY - 16 : Math.min(minY - 16, level.getMinBuildHeight());
        int maximum = level == null ? maxY + 16 : Math.max(maxY + 16, level.getMaxBuildHeight());
        height = Math.max(32, maximum - minimum);
    }

    boolean visible(BlockPos pos, BlockState state, Direction side) {
        adjacent.setWithOffset(pos, side);
        Neighbor neighbor = states.get(adjacent);
        return neighbor == null || neighbor.dynamic() || exposeWindowFace(windowAxes, pos, side, adjacent)
                || Block.shouldRenderFace(state, this, pos, side, adjacent);
    }

    // A window needs its own back face for thickness and the adjacent solid's face to close the hole.
    static boolean exposeWindowFace(Map<BlockPos, Integer> windowAxes, BlockPos pos,
                                    Direction side, BlockPos neighbor) {
        if (windowAxes.isEmpty()) return false;
        int axes = windowAxes.getOrDefault(pos, 0) | windowAxes.getOrDefault(neighbor, 0);
        return (axes & (1 << side.getAxis().ordinal())) != 0;
    }

    void restore(BlockPos pos, BlockStateData raw, BlockState state) {
        if (level == null || raw.blockId().isHexie() || !(state.getBlock() instanceof EntityBlock factory)) return;
        boolean copycat = CopycatPanels.supports(raw.blockId());
        if (!copycat && raw.payload().isEmpty()) return;
        try {
            BlockEntity entity = factory.newBlockEntity(pos, state);
            if (entity == null) return;
            if (raw.payload().isPresent()) {
                if (templates == null) templates = new HashMap<>();
                CompoundTag tag = BlockEntityPayloadCodec.carriageTag(
                        raw.blockId(), raw.payload().get(), state, pos, templates);
                if (copycat) {
                    // Disk validation can strip the consumed item from a visual snapshot.
                    try {
                        entity.handleUpdateTag(tag, level.registryAccess());
                    } catch (RuntimeException ex) {
                        HexieNeoForgeMod.LOGGER.warn("Using default copycat material for {} at {}", raw.blockId(), pos, ex);
                        entity = factory.newBlockEntity(pos, state);
                        if (entity == null) return;
                    }
                } else {
                    entity.loadWithComponents(tag, level.registryAccess());
                }
            }
            entity.setLevel(level);
            if (entities == null) entities = new HashMap<>();
            entities.put(pos, entity);
        } catch (RuntimeException | LinkageError ex) {
            HexieNeoForgeMod.LOGGER.debug("Could not restore carriage block entity {} at {}", raw.blockId(), pos, ex);
        }
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        var neighbor = states.get(pos);
        return neighbor == null ? Blocks.AIR.defaultBlockState() : neighbor.state();
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        return entities == null ? null : entities.get(pos);
    }

    @Override
    public ModelData getModelData(BlockPos pos) {
        BlockEntity be = getBlockEntity(pos);
        return be != null ? be.getModelData() : ModelData.EMPTY;
    }

    @Override
    public float getShade(Direction direction, boolean shade) {
        return level != null ? level.getShade(direction, shade) : 1.0f;
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return level != null ? level.getLightEngine() : null;
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
        if (level == null || colorResolver == null) return -1;
        return level.getBlockTint(anchor.offset(pos), colorResolver);
    }

    @Override
    public int getMinBuildHeight() {
        return minimum;
    }

    @Override
    public int getHeight() {
        return height;
    }
}
