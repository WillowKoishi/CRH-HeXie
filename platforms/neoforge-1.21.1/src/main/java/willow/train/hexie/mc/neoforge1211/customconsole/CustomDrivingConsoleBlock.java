package willow.train.hexie.mc.neoforge1211.customconsole;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.base.NeoForgeBaseRegistries;
import willow.train.hexie.mc.neoforge1211.compat.CustomConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.PlacedSeat;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleRuntime;

/**
 * Unified Customizable Driving Console block ({@code hexie:custom_driving_console}).
 *
 * <ul>
 *   <li>Holding {@code hexie:custom_driving_console} and right-clicking opens the Koikatsu-style 3D Studio Editor;</li>
 *   <li>All driving interactions (unseated direct click, 3D handle drag, hover captions, {@code 'E'} capture,
 *       seated mode, custom keybinds, DMI clicks, static &amp; moving carriage sync) reuse HeXie's existing
 *       driving console engine verbatim ({@code ControlSurface} / {@code CabServerSessionManager} /
 *       {@code NeoForgeCabBridge} / {@code NeoForgeCabClientController});</li>
 *   <li>All 3D visuals render via API-6 Zero-BER ({@code RenderShape.INVISIBLE}).</li>
 * </ul>
 */
public final class CustomDrivingConsoleBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final MapCodec<CustomDrivingConsoleBlock> CODEC = simpleCodec(CustomDrivingConsoleBlock::new);

    public CustomDrivingConsoleBlock(BlockBehaviour.Properties properties) {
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

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return PackCollisionShapes.get(PackCollisionShapes.DRIVING_CONSOLE, state.getValue(FACING));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return PackCollisionShapes.get(PackCollisionShapes.DRIVING_CONSOLE, state.getValue(FACING));
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of(asItem().getDefaultInstance());
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CustomDrivingConsoleBlockEntity(pos, state);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.isSpectator()) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        // The cutter uses Item.useOn. A mounted seat must not consume its click first.
        if (CustomConsoleCompatHooks.isWiringTool(stack)) {
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        // Holding hexie:custom_driving_console and right-clicking opens the Koikatsu-style 3D editor.
        if (stack.is(NeoForgeCustomRegistries.CUSTOM_DRIVING_CONSOLE_ITEM.get())) {
            if (level.isClientSide) {
                CustomConsoleClientHooks.openEditor(pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    /**
     * Only sits the player when right-clicking directly on a placed driver seat belonging to this console;
     * clicking the desk body itself NEVER auto-sits.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (player.isShiftKeyDown() || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        if (!(level.getBlockEntity(pos) instanceof CustomDrivingConsoleBlockEntity be)) {
            return InteractionResult.PASS;
        }
        CustomConsoleConfig cfg = be.config();
        if (cfg.seats().isEmpty()) {
            return InteractionResult.PASS;
        }
        Direction facing = state.getValue(FACING);
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        var picked = CustomConsoleRuntime.pickSeatWorld(
                cfg, toFace(facing), new Cell(pos.getX(), pos.getY(), pos.getZ()),
                new SurfaceRay(new Vec(eye.x, eye.y, eye.z), new Vec(look.x, look.y, look.z)), 6.5);
        if (picked.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        return sitPlayerOnPlacedSeat(level, pos, facing, cfg, picked.get().seat().uid(), player)
                ? InteractionResult.SUCCESS : InteractionResult.PASS;
    }

    /** Mounts {@code player} onto the exact placed driver seat {@code seatUid} of a static console. */
    public static boolean sitPlayerOnPlacedSeat(Level level, BlockPos consolePos, Direction facing,
                                                CustomConsoleConfig cfg, String seatUid, Player player) {
        if (level == null || level.isClientSide || consolePos == null || cfg == null || player == null) return false;
        PlacedSeat seat = cfg.findSeat(seatUid);
        int slot = cfg.seatIndex(seatUid);
        if (seat == null || slot < 0) return false;

        if (player.getVehicle() instanceof HexieSeatEntity cur
                && cur.seatAnchor().equals(consolePos) && cur.seatSlot() == slot) {
            player.stopRiding();
            return true;
        }

        Vec wpos = CustomConsoleRuntime.seatWorldPosition(
                toFace(facing), new Cell(consolePos.getX(), consolePos.getY(), consolePos.getZ()), seat);
        AABB box = new AABB(wpos.x() - 0.8, wpos.y() - 0.5, wpos.z() - 0.8,
                wpos.x() + 0.8, wpos.y() + 1.5, wpos.z() + 0.8);
        List<HexieSeatEntity> existing = level.getEntitiesOfClass(HexieSeatEntity.class, box,
                e -> !e.isRemoved() && e.attachedCarriageId().isEmpty()
                        && e.seatAnchor().equals(consolePos) && e.seatSlot() == slot);
        for (HexieSeatEntity occupied : existing) {
            if (occupied.isVehicle()) return false;
        }
        boolean fresh = existing.isEmpty();
        HexieSeatEntity entity = fresh
                ? new HexieSeatEntity(NeoForgeBaseRegistries.SEAT_ENTITY.get(), level)
                : existing.getFirst();
        entity.setPos(wpos.x(), wpos.y(), wpos.z());
        entity.setYRot((float) (facing.toYRot() + seat.yawDeg()));
        entity.setSeatAnchor(consolePos, seat.eyeHeight(), slot);
        entity.bindCab(null, null, consolePos, false);
        if (fresh) {
            level.addFreshEntity(entity);
        }
        if (!player.startRiding(entity, true)) {
            if (fresh && !entity.isVehicle() && !entity.isRemoved()) entity.discard();
            return false;
        }
        return true;
    }

    public static Face toFace(Direction dir) {
        return switch (dir) {
            case EAST -> Face.EAST;
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
            default -> Face.NORTH;
        };
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
            CustomConsoleCompatHooks.removeCreateWireless(sl, pos);
            CustomConsoleCompatHooks.clearSableChannels(sl, pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    protected boolean isSignalSource(BlockState state) {
        return true;
    }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        if (level.getBlockEntity(pos) instanceof CustomDrivingConsoleBlockEntity be) {
            return be.maxRedstoneOutput();
        }
        return 0;
    }
}
