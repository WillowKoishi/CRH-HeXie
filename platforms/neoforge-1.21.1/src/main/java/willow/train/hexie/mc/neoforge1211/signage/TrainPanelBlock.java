package willow.train.hexie.mc.neoforge1211.signage;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.signage.SignageToolService;

/** Editable 25-series carriage type &amp; serial number sign panel ({@code train_bottom_panel_block}). */
public class TrainPanelBlock extends SignBlockBase implements HexieWrenchable {
    public static final MapCodec<TrainPanelBlock> CODEC = simpleCodec(TrainPanelBlock::new);
    public static final EnumProperty<DoorHingeSide> HINGE = BlockStateProperties.DOOR_HINGE;
    public static final BooleanProperty MIRROR = BlockStateProperties.OPEN;
    public static final EnumProperty<PanelTypes> TYPE = EnumProperty.create("type", PanelTypes.class);

    public TrainPanelBlock(BlockBehaviour.Properties properties) {
        super(properties);
        this.registerDefaultState(this.defaultBlockState()
                .setValue(HINGE, DoorHingeSide.LEFT)
                .setValue(TYPE, PanelTypes.P25G)
                .setValue(MIRROR, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SignCollision.panelShape(state);
    }

    public DoorHingeSide getHinge(BlockPlaceContext context) {
        return computeHinge(context);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Player player = context.getPlayer();
        BlockState base = super.getStateForPlacement(context);
        DoorHingeSide hinge = getHinge(context);
        if (player != null) {
            ItemStack stack = player.getItemInHand(context.getHand());
            if (stack.is(NeoForgeSignageRegistries.TRAIN_BOTTOM_PANEL_BLOCK.get().asItem())) {
                CompoundTag tag = ItemData.getTagElement(stack, "type");
                if (tag == null) tag = ItemData.getOrCreateTagElement(stack, "type");
                if (!tag.contains("type")) tag.putString("type", PanelTypes.P25B.getSerializedName());
                return base.setValue(HINGE, hinge)
                        .setValue(TYPE, PanelTypes.encode(tag.getString("type")))
                        .setValue(MIRROR, false);
            }
        }
        return base.setValue(HINGE, hinge).setValue(TYPE, PanelTypes.P25G).setValue(MIRROR, false);
    }

    public BlockState getStateForPlacement(BlockPlaceContext context, PanelTypes type, DoorHingeSide hinge) {
        return super.getStateForPlacement(context)
                .setValue(HINGE, hinge)
                .setValue(TYPE, type)
                .setValue(MIRROR, false);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(HINGE, TYPE, MIRROR);
    }

    @Override
    public void destroy(LevelAccessor level, BlockPos pos, BlockState state) {
        super.destroy(level, pos, state);
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null) be.setRemoved();
    }

    @Override
    public void wasExploded(Level level, BlockPos pos, Explosion explosion) {
        super.wasExploded(level, pos, explosion);
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null) be.setRemoved();
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CarriageTypeSignEntity(pos, state);
    }

    public boolean isMirrored(BlockState state) {
        return state.getValue(MIRROR);
    }

    public InteractionResult interact(BlockState state, Level level, BlockPos pos,
                                      Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.getItemInHand(hand).is(NeoForgeSignageRegistries.COLORED_BRUSH.get())) {
            if (!SignageToolService.canOpenEditor(
                    SignageToolService.SignageEditorKind.CARRIAGE_TYPE_SIGN,
                    SignageToolService.SignageTool.COLORED_BRUSH,
                    SignageToolService.SignageTool.OTHER,
                    player.isShiftKeyDown(),
                    false,
                    player.mayBuild(),
                    player.isSpectator(),
                    false)) {
                return InteractionResult.FAIL;
            }
            if (!level.isClientSide && player instanceof ServerPlayer server) {
                if (!(level.getBlockEntity(pos) instanceof CarriageTypeSignEntity sign)
                        || !CarriageTypeSignEditMenu.openStatic(server, sign)) {
                    return InteractionResult.FAIL;
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (player.getMainHandItem().isEmpty()) {
            BlockState cycled = state.cycle(MIRROR);
            level.setBlock(pos, cycled, 10);
            level.gameEvent(player, isMirrored(cycled) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            BlockEntity be = level.getBlockEntity(pos);
            if (be != null) be.setChanged();
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return interact(state, level, pos, player, InteractionHand.MAIN_HAND, hit);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        ItemInteractionResult ext = PanelExtensionBridge.tryExtend(stack, state, level, pos, player, hand, hit);
        if (ext != null) return ext;
        return InteractionResults.toItemResult(interact(state, level, pos, player, hand, hit));
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        return PanelConversionRegistry.matchBottomType(state.getValue(TYPE), this).asItem().getDefaultInstance();
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of(PanelConversionRegistry.matchBottomType(state.getValue(TYPE), this).asItem().getDefaultInstance());
    }
}
