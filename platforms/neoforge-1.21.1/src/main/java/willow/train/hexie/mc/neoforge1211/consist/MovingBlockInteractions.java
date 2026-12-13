package willow.train.hexie.mc.neoforge1211.consist;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/** Native block use for families whose effects stay within a moving carriage. */
final class MovingBlockInteractions {
    private record Address(CarriageBlockSpace space, Cell cell) {}
    private record Release(long tick, BlockStateData pressed) {}
    private static final Map<Address, Release> BUTTONS = new HashMap<>();

    private MovingBlockInteractions() {}

    static boolean supports(BlockStateData data) {
        Block block = BlockEntityEditMenu.resolveBlockState(data).getBlock();
        return isSwitch(block) || MovingContainer.supports(block) || block == Blocks.CRAFTING_TABLE;
    }

    private static boolean isSwitch(Block block) {
        return block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof FenceGateBlock
                || block instanceof LeverBlock || block instanceof ButtonBlock;
    }

    static boolean use(ServerPlayer player, CarriageBlockSpace space, InteractMsg msg, BlockStateData data) {
        BlockState state = BlockEntityEditMenu.resolveBlockState(data);
        Block block = state.getBlock();
        if (!isSwitch(block) && !MovingContainer.supports(block) && block != Blocks.CRAFTING_TABLE) return false;
        // A native PASS (for example an iron door) must not fall through to a property-name toggle.
        if (player.isSecondaryUseActive() && (!player.getMainHandItem().isEmpty()
                || !player.getOffhandItem().isEmpty())) return true;
        Cell cell = msg.localCell();
        if (block == Blocks.CRAFTING_TABLE) {
            if (!msg.offhand()) {
                player.openMenu(new SimpleMenuProvider((id, inventory, user) ->
                        new CraftingMenu(id, inventory, ContainerLevelAccess.create(player.serverLevel(), player.blockPosition())) {
                            @Override public boolean stillValid(Player viewer) {
                                return reachable(viewer, space, cell) && space.getBlock(cell).blockId().equals(data.blockId());
                            }
                        }, block.getName()));
            }
            return true;
        }
        if (MovingContainer.supports(block)) {
            if (!msg.offhand()) MovingContainer.open(player, space, cell, state);
            return true;
        }
        if (!player.mayBuild()) return true;
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        Vec hit = msg.localHitPoint();
        BlockHitResult target = new BlockHitResult(new Vec3(hit.x(), hit.y(), hit.z()),
                Direction.valueOf(msg.hitFace().name()), pos, false);
        InteractionHand hand = msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        CarriageLocalLevel local = new CarriageLocalLevel(player.serverLevel(), space);
        BlockPos other = null;
        if (block instanceof DoorBlock) {
            DoubleBlockHalf half = state.getValue(DoorBlock.HALF);
            other = half == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
            BlockState pair = local.getBlockState(other);
            if (!pair.is(block) || pair.getValue(DoorBlock.HALF) == half) return true;
        }
        ItemInteractionResult item = state.useItemOn(player.getItemInHand(hand), local, player, hand, target);
        if (item == ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION && hand == InteractionHand.MAIN_HAND) {
            state.useWithoutItem(local, player, target);
        }
        BlockState next = local.getBlockState(pos);
        if (block instanceof FenceGateBlock && next != state && next.getValue(FenceGateBlock.OPEN)) {
            // Vanilla used the player's world direction. Compare in the carriage frame instead.
            Vec3 look = player.getLookAngle();
            var rotation = space.worldPose().rotation();
            Vec view = new Vec(look.x, look.y, look.z);
            double right = view.dot(rotation.rotate(new Vec(1, 0, 0)));
            double forward = view.dot(rotation.rotate(new Vec(0, 0, 1)));
            Direction facing = state.getValue(FenceGateBlock.FACING);
            Direction direction = Direction.getNearest(right, 0, forward);
            local.setBlock(pos, next.setValue(FenceGateBlock.FACING,
                    facing == direction.getOpposite() ? direction : facing), 3);
        }
        if (other != null && next != state) {
            local.setBlock(other, local.getBlockState(other).setValue(DoorBlock.OPEN, next.getValue(DoorBlock.OPEN)), 3);
        }
        long revision = space.revision();
        local.commit();
        if (space.revision() != revision) {
            if (block instanceof ButtonBlock && next.getValue(ButtonBlock.POWERED)) {
                int delay = local.buttonDelay();
                BUTTONS.put(new Address(space, cell),
                        new Release((long) player.server.getTickCount() + delay, space.getBlock(cell)));
            }
            NeoForgeHexieServerState.markSavedDirty();
        }
        return true;
    }

    static boolean reachable(Player player, CarriageBlockSpace space, Cell cell) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || !player.isAlive() || player.isSpectator()
                || sim.consists().blockSpace(space.spaceId()).orElse(null) != space
                || sim.consists().consistOfCarriage(space.spaceId()).filter(t ->
                    t.isInDimension(player.level().dimension().location().toString())).isEmpty()) return false;
        Vec p = space.worldPose().transform(new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));
        return player.distanceToSqr(p.x(), p.y(), p.z()) <= 64;
    }

    private static boolean release(Address key, Release pending) {
        if (!pending.pressed().equals(key.space().getBlock(key.cell()))) return false;
        return key.space().setBlock(key.cell(), pending.pressed().withProperty("powered", "false"));
    }

    static void tick(MinecraftServer server, TrainSimulationWorld sim) {
        if (BUTTONS.isEmpty()) return;
        BUTTONS.entrySet().removeIf(entry -> {
            if (server.getTickCount() < entry.getValue().tick()) return false;
            Address key = entry.getKey();
            var space = key.space();
            if (sim.consists().blockSpace(space.spaceId()).orElse(null) != space || !release(key, entry.getValue())) return true;
            NeoForgeHexieServerState.markSavedDirty();
            sim.consists().consistOfCarriage(space.spaceId()).ifPresent(train -> {
                var level = NeoForgeHexieServerState.levelByDimension(train.dimensionId());
                Cell c = key.cell();
                Vec p = space.worldPose().transform(new Vec(c.x() + .5, c.y() + .5, c.z() + .5));
                boolean wood = BlockEntityEditMenu.resolveBlockState(entry.getValue().pressed()).is(BlockTags.WOODEN_BUTTONS);
                if (level != null) level.playSound(null, p.x(), p.y(), p.z(),
                        wood ? SoundEvents.WOODEN_BUTTON_CLICK_OFF : SoundEvents.STONE_BUTTON_CLICK_OFF,
                        SoundSource.BLOCKS, .3f, .5f);
            });
            return true;
        });
    }

    static void clear() {
        BUTTONS.forEach(MovingBlockInteractions::release);
        BUTTONS.clear();
        MovingContainer.clearSessions();
    }
}
