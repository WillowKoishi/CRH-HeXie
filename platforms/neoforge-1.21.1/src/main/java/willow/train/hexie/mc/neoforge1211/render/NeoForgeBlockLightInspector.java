package willow.train.hexie.mc.neoforge1211.render;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Face;

/**
 * NeoForge 1.21.1 runtime implementation of {@link BlockLightInspector} ({@code D3-06}).
 *
 * <p>Reconstructs the real Minecraft {@link BlockState} from {@link BlockStateData#properties()}
 * (honoring {@code lit=true}, candle counts, hanging lanterns, wall-torch facing, and
 * {@link NeoForgeModelMeshCompiler#ceilingEmitterOffsetY(BlockState)}) rather than inspecting
 * {@code defaultBlockState()}. Direct 1:1 port of original {@code H:\hexie}
 * {@code CreateContraptionCasters.java:312-319, 548-607}.
 */
public final class NeoForgeBlockLightInspector implements BlockLightInspector {
    private record StateKey(BlockId blockId, Map<String, String> properties) {}

    private final NeoForgeModelMeshCompiler compiler;
    /** Strictly append-only BlockState reconstruction cache (zero chunk-unload eviction per Override #3). */
    private final ConcurrentHashMap<StateKey, BlockState> stateCache = new ConcurrentHashMap<>();

    public NeoForgeBlockLightInspector(NeoForgeModelMeshCompiler compiler) {
        this.compiler = compiler;
    }

    public static NeoForgeBlockLightInspector forConsumer(HexieV3NeoForgeRenderConsumer consumer) {
        return new NeoForgeBlockLightInspector(consumer != null ? consumer.compiler() : null);
    }

    /** Reconstructs (and append-only caches) the real Minecraft {@link BlockState} for {@code data}. */
    public BlockState resolveBlockState(BlockStateData data) {
        if (data == null || data.isAir()) {
            return Blocks.AIR.defaultBlockState();
        }
        StateKey key = new StateKey(data.blockId(), data.properties());
        BlockState cached = stateCache.get(key);
        if (cached != null) {
            return cached;
        }
        BlockState rebuilt = rebuildBlockState(data);
        BlockState prev = stateCache.putIfAbsent(key, rebuilt);
        return prev != null ? prev : rebuilt;
    }

    @Override
    public CellLightInfo inspect(BlockStateData state) {
        if (state == null || state.isAir()) {
            return CellLightInfo.NONE;
        }
        BlockState mcState = resolveBlockState(state);
        if (mcState.isAir()) {
            return CellLightInfo.NONE;
        }

        boolean solidBlocker = mcState.canOcclude() || mcState.blocksMotion();
        int emission = mcState.getLightEmission(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (emission <= 0) {
            return solidBlocker ? CellLightInfo.blocker() : CellLightInfo.NONE;
        }

        Block block = mcState.getBlock();
        double ceilingY = (compiler != null && compiler.isHeXieBlock(block))
                ? compiler.ceilingEmitterOffsetY(mcState)
                : Double.NaN;
        boolean isCeilingRoof = Double.isFinite(ceilingY);

        LightColorKind colorKind = classifyColor(mcState, isCeilingRoof);

        LampMountKind mountKind = LampMountKind.FULL_OR_STRIP;
        Face wallFacing = Face.NORTH;
        if (block instanceof TorchBlock || block instanceof RedstoneTorchBlock) {
            if (mcState.hasProperty(WallTorchBlock.FACING)) {
                mountKind = LampMountKind.WALL_TORCH;
                wallFacing = toFace(mcState.getValue(WallTorchBlock.FACING));
            } else {
                mountKind = LampMountKind.STANDING_TORCH;
            }
        } else if (block instanceof LanternBlock) {
            boolean hanging = mcState.hasProperty(LanternBlock.HANGING)
                    && mcState.getValue(LanternBlock.HANGING);
            mountKind = hanging ? LampMountKind.HANGING_LANTERN : LampMountKind.STANDING_LANTERN;
        }

        return new CellLightInfo(emission, ceilingY, mountKind, wallFacing, colorKind, solidBlocker);
    }

    private static BlockState rebuildBlockState(BlockStateData data) {
        BlockId id = data.blockId();
        ResourceLocation rl = ResourceLocation.tryBuild(id.namespace(), id.path());
        if (rl == null || !BuiltInRegistries.BLOCK.containsKey(rl)) {
            return Blocks.AIR.defaultBlockState();
        }
        Block block = BuiltInRegistries.BLOCK.get(rl);
        BlockState state = block.defaultBlockState();
        Map<String, String> props = data.properties();
        if (!props.isEmpty()) {
            var stateDef = block.getStateDefinition();
            for (Map.Entry<String, String> entry : props.entrySet()) {
                Property<?> prop = stateDef.getProperty(entry.getKey());
                if (prop != null) {
                    state = applyProperty(state, prop, entry.getValue());
                }
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> prop, String raw) {
        if (raw == null) return state;
        return prop.getValue(raw).map(v -> state.setValue(prop, v)).orElse(state);
    }

    /** Exact 5-tier color priority table verbatim from {@code CreateContraptionCasters.java:596-602}. */
    private static LightColorKind classifyColor(BlockState state, boolean isCeilingRoof) {
        if (state.is(Blocks.SOUL_TORCH) || state.is(Blocks.SOUL_WALL_TORCH)
                || state.is(Blocks.SOUL_LANTERN) || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.SOUL_FIRE)) {
            return LightColorKind.SOUL;
        }
        if (state.is(Blocks.SEA_LANTERN) || state.is(Blocks.END_ROD) || state.is(Blocks.BEACON)) {
            return LightColorKind.COOL_SEA_END;
        }
        if (state.is(Blocks.REDSTONE_TORCH) || state.is(Blocks.REDSTONE_WALL_TORCH)) {
            return LightColorKind.REDSTONE;
        }
        return isCeilingRoof ? LightColorKind.CEILING_ROOF : LightColorKind.WARM_DEFAULT;
    }

    private static Face toFace(Direction dir) {
        if (dir == null) return Face.NORTH;
        return switch (dir) {
            case NORTH -> Face.NORTH;
            case SOUTH -> Face.SOUTH;
            case EAST -> Face.EAST;
            case WEST -> Face.WEST;
            case UP -> Face.UP;
            case DOWN -> Face.DOWN;
        };
    }
}
