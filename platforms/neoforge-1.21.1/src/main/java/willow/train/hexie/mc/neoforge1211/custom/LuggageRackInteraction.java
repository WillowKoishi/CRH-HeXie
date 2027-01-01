package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import java.util.Random;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.luggage.SuitcaseRackPose;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseCarriageInteraction;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/** Server-thread transaction shared by world blocks and the train's live cell map. */
public final class LuggageRackInteraction {
    private static final Random RACK_POSE_RNG = new Random();

    private LuggageRackInteraction() {}

    static boolean tryOpenWorldRackSuitcase(Player player, BlockPos pos, BlockHitResult hit) {
        if (player.isSpectator() || !player.isAlive()) return false;
        Level level = player.level();
        if (!(level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)) return false;
        FreePlaceCellData data = be.rackData();
        if (!data.hasCargo()) return false;
        var pose = FreePlaceConfig.fromCellData(FreePlaceModel.LUGGAGE_RACK.blockId(), data);
        var point = hit.getLocation();
        Vec rel = new Vec(point.x - pos.getX(), point.y - pos.getY(), point.z - pos.getZ());
        if (!LuggageRack.canHit(pose, data, rel)) return false;
        boolean left = LuggageRack.leftAt(pose, rel);
        String encoded = LuggageRack.contents(data, left);
        if (encoded.isEmpty()) return false;
        if (level.isClientSide) {
            try {
                return SuitcaseDataComponents.isSuitcase(LuggageRackStorage.decode(encoded, level.registryAccess()));
            } catch (IllegalArgumentException ignored) {
                return false;
            }
        }
        if (!(player instanceof ServerPlayer server)) return false;
        double reach = player.blockInteractionRange() + .5;
        if (SableCompatHooks.logicalDistanceSquared(level, player.getEyePosition(), pos, point) > reach * reach) {
            return false;
        }
        Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
        return SuitcaseCarriageInteraction.openRackSuitcase(
                server, level, cell, left, new Vec(point.x, point.y, point.z),
                () -> {
                    if (be.isRemoved() || level.getBlockEntity(pos) != be) return "";
                    return LuggageRack.contents(be.rackData(), left);
                },
                nextEncoded -> {
                    if (be.isRemoved() || level.getBlockEntity(pos) != be) return;
                    be.setRackData(LuggageRack.replace(be.rackData(), left, nextEncoded));
                });
    }

    static void useWorld(Player player, InteractionHand hand, BlockPos pos, BlockHitResult hit) {
        if (!(player instanceof ServerPlayer server) || player.isSpectator() || !player.isAlive()) return;
        Level level = player.level();
        if (!(level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)) return;
        double reach = player.blockInteractionRange() + .5;
        if (SableCompatHooks.logicalDistanceSquared(level, player.getEyePosition(), pos, hit.getLocation()) > reach * reach) return;
        var point = hit.getLocation();
        Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
        transfer(server, hand, level, cell, new Vec(point.x, point.y, point.z),
                be.rackData(), new Vec(point.x - pos.getX(), point.y - pos.getY(), point.z - pos.getZ()),
                next -> {
                    if (be.isRemoved() || level.getBlockEntity(pos) != be) return false;
                    be.setRackData(next);
                    return true;
                });
    }

    public static boolean useCarriage(ServerPlayer player, CarriageBlockSpace space, InteractMsg msg, BlockStateData state) {
        if (!FreePlaceModel.LUGGAGE_RACK.blockId().equals(state.blockId())) return false;
        var hand = msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (FreePlaceBlock.reservedTool(player.getItemInHand(hand)) || msg.sneaking()) return false;
        if (!player.isAlive() || player.isSpectator()) return true;
        var cell = msg.localCell();
        var point = msg.localHitPoint();
        var world = space.worldPose().transform(point);
        // Allow the small difference between the server tick and the interpolated passenger frame.
        double reach = player.blockInteractionRange() + 1.0;
        if (player.getEyePosition().distanceToSqr(world.x(), world.y(), world.z()) > reach * reach) return true;
        var data = state.payloadAs(FreePlaceCellData.class).orElseGet(() ->
                FreePlaceConfig.fromCellData(state.blockId(), null).toCellData());
        long revision = space.revision();
        if (transfer(player, hand, space, cell, world, data, point.subtract(new Vec(cell.x(), cell.y(), cell.z())),
                next -> state.equals(space.getBlock(cell)) && space.setBlock(cell, state.withPayload(next)))) {
            NeoForgeHexieServerState.markSavedDirty();
            NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, revision, List.of(cell));
        }
        return true;
    }

    private static boolean transfer(ServerPlayer player, InteractionHand requestedHand, Object rackOwner, Cell cell,
                                    Vec soundWorldPos, FreePlaceCellData data, Vec hit,
                                    Predicate<FreePlaceCellData> commit) {
        var pose = FreePlaceConfig.fromCellData(FreePlaceModel.LUGGAGE_RACK.blockId(), data);
        if (!LuggageRack.canHit(pose, data, hit)) return false;
        boolean left = LuggageRack.leftAt(pose, hit);
        String current = LuggageRack.contents(data, left);

        // If main hand is empty and the targeted slot is empty, allow placing a suitcase held in the offhand.
        InteractionHand hand = requestedHand;
        ItemStack held = player.getItemInHand(hand);
        if (hand == InteractionHand.MAIN_HAND && held.isEmpty() && current.isEmpty()) {
            ItemStack offhand = player.getOffhandItem();
            if (SuitcaseDataComponents.isSuitcase(offhand)) {
                hand = InteractionHand.OFF_HAND;
                held = offhand;
            }
        }

        boolean placingSuitcase = SuitcaseDataComponents.isSuitcase(held);
        var exchange = prepare(held, current, player.registryAccess());
        if (exchange.warning() != null) return warn(player, exchange.warning());
        if (exchange.replacement() == null) return false;
        // No inventory edits before the authoritative slot change succeeds.
        if (!commit.test(LuggageRack.replace(data, left, exchange.replacement()))) return warn(player, "failed");
        if (held.isEmpty()) {
            SuitcaseCarriageInteraction.retireRackSlot(rackOwner, cell, left);
            player.setItemInHand(hand, exchange.taken());
        } else if (!player.getAbilities().instabuild) {
            held.shrink(1);
        }
        if (placingSuitcase && soundWorldPos != null) {
            player.serverLevel().playSound(null, soundWorldPos.x(), soundWorldPos.y(), soundWorldPos.z(),
                    SoundEvents.NETHERITE_BLOCK_STEP, SoundSource.BLOCKS, 0.55f, 1.25f);
        }
        player.inventoryMenu.broadcastChanges();
        return true;
    }

    /** A null replacement leaves both the player's inventory and the current slot untouched. */
    record Exchange(String replacement, ItemStack taken, String warning) {
        static Exchange unchanged(String warning) { return new Exchange(null, ItemStack.EMPTY, warning); }
    }

    static Exchange prepare(ItemStack held, String current, HolderLookup.Provider registries) {
        try {
            ItemStack stored = LuggageRackStorage.decode(current, registries);
            if (held.isEmpty()) {
                if (stored.isEmpty()) return Exchange.unchanged(null);
                if (SuitcaseDataComponents.isSuitcase(stored)) {
                    SuitcaseDataComponents.clearRackPose(stored);
                }
                return new Exchange("", stored, null);
            }
            if (!stored.isEmpty()) {
                if (!ItemStack.isSameItemSameComponents(stored, held)) return Exchange.unchanged("occupied");
                if (stored.getCount() >= stored.getMaxStackSize()) return Exchange.unchanged("full");
            }
            var next = held.copyWithCount(stored.getCount() + 1);
            if (SuitcaseDataComponents.isSuitcase(next)) {
                SuitcaseDataComponents.setRackPose(next, SuitcaseRackPose.random(RACK_POSE_RNG));
            }
            return new Exchange(LuggageRackStorage.encode(next, registries), ItemStack.EMPTY, null);
        } catch (IllegalArgumentException invalid) {
            return Exchange.unchanged("failed");
        }
    }

    private static boolean warn(Player player, String key) {
        player.displayClientMessage(Component.translatable("hud.hexie.rack." + key), true);
        return false;
    }

    static void dropContents(Level level, BlockPos pos, FreePlaceBlockEntity rack) {
        FreePlaceCellData data = rack.rackData();
        if (!data.hasCargo()) return;
        for (String cargo : List.of(data.leftCargo(), data.rightCargo())) {
            if (cargo.isEmpty()) continue;
            try {
                ItemStack stack = LuggageRackStorage.decode(cargo, level.registryAccess());
                if (SuitcaseDataComponents.isSuitcase(stack)) {
                    SuitcaseDataComponents.clearRackPose(stack);
                }
                Block.popResource(level, pos, stack);
            } catch (IllegalArgumentException invalid) {
                com.mojang.logging.LogUtils.getLogger().warn("Could not read luggage rack item at {}", pos, invalid);
            }
        }
    }
}
