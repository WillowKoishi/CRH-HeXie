package willow.train.hexie.mc.neoforge1211.render;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Uses the registered block state for light, occlusion, mount and ceiling geometry. */
public final class NeoForgeBlockLightInspector implements BlockLightInspector {
    private final NeoForgeModelMeshCompiler compiler;
    private final NeoForgeModelMeshCompiler.BlockStates states;

    public NeoForgeBlockLightInspector(NeoForgeModelMeshCompiler compiler) {
        this.compiler = compiler;
        states = compiler != null ? compiler.blockStates : new NeoForgeModelMeshCompiler.BlockStates();
    }

    public static NeoForgeBlockLightInspector forConsumer(HexieV3NeoForgeRenderConsumer consumer) {
        return new NeoForgeBlockLightInspector(consumer != null ? consumer.compiler() : null);
    }

    public BlockState resolveBlockState(BlockStateData data) {
        return states.resolve(data);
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

        LightColorKind colorKind = LightColorKind.classify(state.blockId(), isCeilingRoof);

        LampMountKind mountKind = LampMountKind.FULL_OR_STRIP;
        Face wallFacing = Face.NORTH;
        if (block instanceof TorchBlock || block instanceof RedstoneTorchBlock) {
            if (mcState.hasProperty(WallTorchBlock.FACING)) {
                mountKind = LampMountKind.WALL_TORCH;
                wallFacing = NeoForgeLevelBlockSpace.toFace(mcState.getValue(WallTorchBlock.FACING));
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
}
