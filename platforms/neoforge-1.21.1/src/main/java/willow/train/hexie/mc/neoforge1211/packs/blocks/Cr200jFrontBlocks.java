package willow.train.hexie.mc.neoforge1211.packs.blocks;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.storage.loot.LootParams;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.packs.NeoForgePacksRegistries;

/**
 * Thin MC 1.21.1 CR200J locomotive front block and BlockEntity (1:1 to original
 * {@code CR200jFrontBlock} and {@code CR200jFrontBlockEntity}):
 * <ul>
 *   <li>{@link Cr200jFrontBlock#getStateForPlacement} strictly preserves
 *       {@code context.getHorizontalDirection().getOpposite()} ({@code P1-20});</li>
 *   <li>{@link Cr200jFrontBlockEntity} registers under {@code hexie:cr200j_front_block_entity}
 *       and persists ONLY {@code "fairing"} (default {@code false}) and {@code "wind_shield"}
 *       (default {@code true}) via {@link HeadCellData.Cr200jFront} and
 *       {@link BlockEntityPayloadCodec} — ZERO {@code HeadNumber}.</li>
 * </ul>
 */
public final class Cr200jFrontBlocks {
    private Cr200jFrontBlocks() {}

    /** CR200J front nose block (1:1 to original {@code CR200jFrontBlock}). */
    public static final class Cr200jFrontBlock extends HorizontalDirectionalBlock implements EntityBlock {
        public static final MapCodec<Cr200jFrontBlock> CODEC = simpleCodec(Cr200jFrontBlock::new);

        public Cr200jFrontBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING);
        }

        /** P1-20: Keeps verbatim {@code context.getHorizontalDirection().getOpposite()}. */
        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        @Override
        public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            return List.of(this.asItem().getDefaultInstance());
        }

        @Override
        public Cr200jFrontBlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new Cr200jFrontBlockEntity(pos, state);
        }

        @Override
        public RenderShape getRenderShape(BlockState state) {
            return RenderShape.MODEL;
        }
    }

    /**
     * CR200J front BlockEntity ({@code hexie:cr200j_front_block_entity}) persisting ONLY
     * {@code "fairing"} and {@code "wind_shield"} via {@link HeadCellData.Cr200jFront} and
     * {@link BlockEntityPayloadCodec} (1:1 to original {@code CR200jFrontBlockEntity}, NO {@code HeadNumber}).
     */
    public static final class Cr200jFrontBlockEntity extends HexieBlockEntity {
        public static final String BLOCK_ENTITY_ID = "cr200j_front_block_entity";

        public float counterFairing = 0.0f;
        public float counterWindShield = 0.0f;
        public boolean negativeDirection = false;

        private HeadCellData.Cr200jFront cellData = HeadCellData.Cr200jFront.DEFAULT;

        public Cr200jFrontBlockEntity(BlockPos pos, BlockState state) {
            super(NeoForgePacksRegistries.CR200J_FRONT_BE.get(), pos, state);
        }

        public HeadCellData.Cr200jFront cellData() {
            return cellData;
        }

        public void setCellData(HeadCellData.Cr200jFront next) {
            this.cellData = next != null ? next : HeadCellData.Cr200jFront.DEFAULT;
            notifyUpdate();
        }

        public boolean isFairingOpen() {
            return cellData.fairingOpen();
        }

        public boolean isWindShieldActive() {
            return cellData.windShieldActive();
        }

        public void setFairingOpen(boolean open) {
            this.cellData = this.cellData.withFairingOpen(open);
            notifyUpdate();
        }

        public void setWindShieldActive(boolean active) {
            this.cellData = this.cellData.withWindShieldActive(active);
            notifyUpdate();
        }

        public void switchWindShield() {
            this.cellData = this.cellData.toggleWindShield();
            notifyUpdate();
        }

        public void switchFairing() {
            this.cellData = this.cellData.toggleFairing();
            notifyUpdate();
        }

        @Override
        protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
            super.write(tag, registries, clientPacket);
            BlockEntityPayloadCodec.writeCr200jFront(tag, cellData);
        }

        @Override
        public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
            super.writeSafe(tag, registries);
            BlockEntityPayloadCodec.writeCr200jFront(tag, cellData);
        }

        @Override
        protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
            super.read(tag, registries, clientPacket);
            this.cellData = BlockEntityPayloadCodec.readCr200jFront(tag);
        }
    }
}
