package willow.train.hexie.mc.neoforge1211.custom;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/** Server-thread transaction shared by world blocks and the train's live cell map. */
public final class LuggageRackInteraction {
    private LuggageRackInteraction() {}

    static void useWorld(Player player, InteractionHand hand, BlockPos pos, BlockHitResult hit) {
        if (!(player instanceof ServerPlayer server) || player.isSpectator() || !player.isAlive()) return;
        Level level = player.level();
        if (!(level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)) return;
        double reach = player.blockInteractionRange() + .5;
        if (SableCompatHooks.logicalDistanceSquared(level, player.getEyePosition(), pos, hit.getLocation()) > reach * reach) return;
        var point = hit.getLocation();
        transfer(server, hand, be.rackData(), new Vec(point.x - pos.getX(), point.y - pos.getY(), point.z - pos.getZ()),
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
        if (transfer(player, hand, data, point.subtract(new Vec(cell.x(), cell.y(), cell.z())),
                next -> state.equals(space.getBlock(cell)) && space.setBlock(cell, state.withPayload(next)))) {
            NeoForgeHexieServerState.markSavedDirty();
            NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, revision, List.of(cell));
        }
        return true;
    }

    private static boolean transfer(ServerPlayer player, InteractionHand hand, FreePlaceCellData data, Vec hit,
                                    Predicate<FreePlaceCellData> commit) {
        var pose = FreePlaceConfig.fromCellData(FreePlaceModel.LUGGAGE_RACK.blockId(), data);
        if (!LuggageRack.canHit(pose, data, hit)) return false;
        boolean left = LuggageRack.leftAt(pose, hit);
        ItemStack held = player.getItemInHand(hand);
        var exchange = prepare(held, LuggageRack.contents(data, left), player.registryAccess());
        if (exchange.warning() != null) return warn(player, exchange.warning());
        if (exchange.replacement() == null) return false;
        // No inventory edits before the authoritative slot change succeeds.
        if (!commit.test(LuggageRack.replace(data, left, exchange.replacement()))) return warn(player, "failed");
        if (held.isEmpty()) player.setItemInHand(hand, exchange.taken());
        else if (!player.getAbilities().instabuild) held.shrink(1);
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
                return stored.isEmpty() ? Exchange.unchanged(null) : new Exchange("", stored, null);
            }
            if (!stored.isEmpty()) {
                if (!ItemStack.isSameItemSameComponents(stored, held)) return Exchange.unchanged("occupied");
                if (stored.getCount() >= stored.getMaxStackSize()) return Exchange.unchanged("full");
            }
            var next = held.copyWithCount(stored.getCount() + 1);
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
                Block.popResource(level, pos, LuggageRackStorage.decode(cargo, level.registryAccess()));
            } catch (IllegalArgumentException invalid) {
                com.mojang.logging.LogUtils.getLogger().warn("Could not read luggage rack item at {}", pos, invalid);
            }
        }
    }
}
