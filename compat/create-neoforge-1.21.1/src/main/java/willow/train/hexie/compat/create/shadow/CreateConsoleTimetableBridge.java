package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllItems;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.trains.schedule.Schedule;
import com.simibubi.create.content.trains.schedule.ScheduleItem;
import com.simibubi.create.foundation.utility.CreateLang;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeCarriageInteractionAdapter;
import willow.train.hexie.mc.neoforge1211.traincontrol.DrivingConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ConsoleKey;

/** Handles Create schedule insertion and extraction on stationary and moving HeXie consoles. */
public final class CreateConsoleTimetableBridge {
    private static final String EXECUTION_KEY = "CabTimetableExecution";
    private static final String SHARED_COPY_KEY = "SharedTimetableCopy";
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private CreateConsoleTimetableBridge() {}

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForge.EVENT_BUS.addListener(CreateConsoleTimetableBridge::onRightClickStaticConsole);
        NeoForge.EVENT_BUS.addListener(CreateConsoleTimetableBridge::onStaticConsoleDrops);
        NeoForgeCarriageInteractionAdapter.addExternalHandler(
                CreateConsoleTimetableBridge::onMovingCarriageInteract);
    }

    /** Right-clicking a static world driving console with a Create ScheduleItem or empty hand to extract. */
    private static void onRightClickStaticConsole(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        InteractionHand hand = event.getHand();
        if (!acceptsScheduleInteraction(player, hand)) {
            return;
        }
        if (!(event.getLevel().getBlockEntity(event.getPos()) instanceof DrivingConsoleBlockEntity console)) {
            return;
        }
        CompoundTag stored = console.timetable();
        ItemStack held = event.getItemStack();
        if (held.isEmpty() && stored.isEmpty()) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (event.getLevel().isClientSide() || player.isSpectator() || !player.mayBuild()) {
            return;
        }
        boolean inserting = !held.isEmpty();
        Schedule next = inserting ? readScheduleItem(player, hand) : null;
        if (inserting && next == null) {
            return;
        }
        ItemStack returned = ownsStoredItem(stored)
                ? timetableItem(Schedule.fromTag(player.registryAccess(), stored), player.registryAccess())
                : ItemStack.EMPTY;
        CompoundTag replacement = next == null ? new CompoundTag() : next.write(player.registryAccess());
        if (next != null) rememberOwner(replacement, player);
        console.readTimetable(replacement);
        exchangeItems(player, hand, inserting, returned);
        exchangeMessage(player, inserting);
    }

    /** Drops stored ScheduleItem when breaking a static driving console that owns one. */
    private static void onStaticConsoleDrops(BlockDropsEvent event) {
        if (!(event.getBlockEntity() instanceof DrivingConsoleBlockEntity console)) {
            return;
        }
        CompoundTag data = console.timetable();
        if (!ownsStoredItem(data)) {
            return;
        }
        HolderLookup.Provider registries = event.getLevel().registryAccess();
        ItemStack item = timetableItem(Schedule.fromTag(registries, data), registries);
        BlockPos pos = event.getPos();
        event.getDrops().add(new ItemEntity(
                event.getLevel(), pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, item));
    }

    private static boolean onMovingCarriageInteract(
            ServerPlayer player,
            TrainSimulationWorld sim,
            CarriageBlockSpace space,
            InteractMsg msg,
            BlockStateData blockState) {
        if (player == null || sim == null || space == null || msg == null
                || !CabServerSessionManager.isDrivingConsoleBlock(blockState)) return false;
        InteractionHand hand = msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (hand == InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty()
                && player.getOffhandItem().getItem() instanceof ScheduleItem) {
            hand = InteractionHand.OFF_HAND;
        }
        if (!acceptsScheduleInteraction(player, hand)) return false;
        var topo = sim.consists().consistOfCarriage(msg.carriageId()).orElse(null);
        if (topo == null || !topo.trainId().equals(msg.trainId())
                || sim.consists().blockSpace(msg.carriageId()).orElse(null) != space) return false;

        // Most empty-hand cab clicks have no timetable. Check the live cell before scanning every carriage.
        var live = space.getBlock(msg.localCell());
        if (!CabServerSessionManager.isDrivingConsoleBlock(live)) return false;
        boolean inserting = !player.getItemInHand(hand).isEmpty();
        if (!inserting && !CabServerSessionManager.extractConsoleCellData(live)
                .map(ConsoleCellData::hasPendingTimetable).orElse(false)) {
            return false;
        }
        var consoles = enumerateConsistConsoles(sim, topo);
        var clicked = consoles.stream().filter(c -> c.at(msg.carriageId(), msg.localCell())).findFirst().orElse(null);
        if (clicked == null || (!inserting && clicked.stored().isEmpty())) return false;
        if (player.isSpectator() || !player.mayBuild()) return true;
        List<ItemStack> returned;
        if (inserting) {
            Schedule next = readScheduleItem(player, hand);
            if (next == null) return true;
            returned = insert(player, sim, topo, consoles, clicked, next);
        } else {
            returned = extract(player.registryAccess(), sim, topo, consoles, clicked);
        }
        exchangeItems(player, hand, inserting, returned);
        exchangeMessage(player, inserting);
        return true;
    }

    private static List<ItemStack> insert(ServerPlayer player, TrainSimulationWorld sim, ConsistTopology topo,
                                          List<ConsistConsoleSlot> consoles, ConsistConsoleSlot clicked, Schedule next) {
        var registries = player.registryAccess();
        var returned = ownedItems(consoles, registries);
        var tag = next.write(registries);
        rememberOwner(tag, player);
        byte[] owner = encodeTimetableTag(markSharedCopy(tag, false));
        byte[] copy = encodeTimetableTag(markSharedCopy(tag, true));
        for (var slot : consoles) slot.store(sim, topo.dimensionId(), slot == clicked ? owner : copy);
        CreateShadowTrainManager.onConsistSharedScheduleReplaced(
                topo.trainId(), clicked.carriageId(), clicked.cell(), next, registries, player.getUUID());
        return returned;
    }

    private static List<ItemStack> extract(HolderLookup.Provider registries, TrainSimulationWorld sim,
                                           ConsistTopology topo, List<ConsistConsoleSlot> consoles, ConsistConsoleSlot clicked) {
        // Extract all owners of the clicked definition. A single survivor can fill every vacated desk directly.
        var selected = definitionTag(clicked.stored());
        var cleared = new ArrayList<ConsistConsoleSlot>();
        var remaining = new ArrayList<ConsistConsoleSlot>();
        for (var slot : consoles) {
            if (slot.stored().isEmpty() || definitionTag(slot.stored()).equals(selected)) cleared.add(slot);
            else remaining.add(slot);
        }
        var returned = ownedItems(cleared, registries);
        var survivor = hasDistinctTimetables(remaining) ? null : source(remaining, null, null);
        byte[] replacement = survivor == null ? new byte[0] : encodeTimetableTag(markSharedCopy(survivor.stored(), true));
        for (var slot : cleared) {
            if (survivor != null || !slot.stored().isEmpty()) slot.store(sim, topo.dimensionId(), replacement);
        }
        if (remaining.isEmpty()) {
            CreateShadowTrainManager.onConsistSharedScheduleCleared(topo.trainId(), registries);
        } else if (survivor != null) {
            CreateShadowTrainManager.onConsistConflictResolved(
                    topo.trainId(), survivor.carriageId(), survivor.cell(), survivor.stored(), registries);
        }
        return returned;
    }

    private static List<ItemStack> ownedItems(List<ConsistConsoleSlot> slots, HolderLookup.Provider registries) {
        var items = new ArrayList<ItemStack>();
        for (var slot : slots) {
            if (!ownsStoredItem(slot.stored())) continue;
            Schedule schedule = Schedule.fromTag(registries, slot.stored());
            if (schedule != null) items.add(timetableItem(schedule, registries));
        }
        return items;
    }

    public static boolean acceptsScheduleInteraction(Player player, InteractionHand hand) {
        if (player == null || hand == null) return false;
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof ScheduleItem) {
            return true;
        }
        InteractionHand other = hand == InteractionHand.MAIN_HAND
                ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        return held.isEmpty() && !(player.getItemInHand(other).getItem() instanceof ScheduleItem);
    }

    public record ConsistConsoleSlot(UUID carriageId, Cell cell, CompoundTag stored) {
        boolean at(UUID carriage, Cell location) {
            return carriageId.equals(carriage) && cell.equals(location);
        }

        boolean at(ConsoleKey key) {
            return key != null && at(key.targetId(), key.cell());
        }

        void store(TrainSimulationWorld sim, String dimensionId, byte[] bytes) {
            NeoForgeCabBridge.persistCarriagePendingTimetable(sim, dimensionId, carriageId, cell, bytes);
        }
    }

    /** Prefer the previous binding, then an item owner, the selected desk, and finally the first copy. */
    static ConsistConsoleSlot source(List<ConsistConsoleSlot> slots, ConsoleKey bound, ConsoleKey active) {
        ConsistConsoleSlot owner = null, selected = null, first = null;
        for (var slot : slots) {
            if (slot.stored().isEmpty()) continue;
            if (slot.at(bound)) return slot;
            if (owner == null && ownsStoredItem(slot.stored())) owner = slot;
            if (selected == null && slot.at(active)) selected = slot;
            if (first == null) first = slot;
        }
        return owner != null ? owner : selected != null ? selected : first;
    }

    /** Enumerates every driving console across all carriages in a consist with its decoded stored timetable tag. */
    public static List<ConsistConsoleSlot> enumerateConsistConsoles(TrainSimulationWorld sim, ConsistTopology topo) {
        if (sim == null || topo == null) {
            return List.of();
        }
        List<ConsistConsoleSlot> out = new ArrayList<>();
        for (UUID carId : topo.orderedCarriages()) {
            CarriageBlockSpace space = sim.consists().blockSpace(carId).orElse(null);
            if (space == null) continue;
            for (Map.Entry<Cell, BlockStateData> entry : space.cells().entrySet()) {
                BlockStateData st = entry.getValue();
                if (!CabServerSessionManager.isDrivingConsoleBlock(st)) continue;
                ConsoleCellData data = CabServerSessionManager.extractConsoleCellData(st).orElse(ConsoleCellData.NEUTRAL);
                out.add(new ConsistConsoleSlot(carId, entry.getKey(), decodeTimetableTag(data.pendingTimetableOpaque())));
            }
        }
        return out;
    }

    /** Strips progress and runtime execution metadata to yield the canonical timetable definition for equality checks. */
    public static CompoundTag definitionTag(CompoundTag timetable) {
        if (timetable == null || timetable.isEmpty()) {
            return new CompoundTag();
        }
        CompoundTag def = timetable.copy();
        def.remove("Progress");
        def.remove(EXECUTION_KEY);
        return def;
    }

    /** Returns {@code true} when two or more consoles hold distinct non-empty timetable definitions. */
    public static boolean hasDistinctTimetables(List<ConsistConsoleSlot> consoles) {
        if (consoles == null || consoles.size() < 2) {
            return false;
        }
        CompoundTag first = null;
        for (ConsistConsoleSlot slot : consoles) {
            CompoundTag def = definitionTag(slot.stored());
            if (def.isEmpty()) continue;
            if (first == null) {
                first = def;
            } else if (!first.equals(def)) {
                return true;
            }
        }
        return false;
    }

    /** Returns a copy of {@code timetable} with {@code CabTimetableExecution.SharedTimetableCopy} set or cleared. */
    public static CompoundTag markSharedCopy(CompoundTag timetable, boolean sharedCopy) {
        if (timetable == null || timetable.isEmpty()) {
            return new CompoundTag();
        }
        CompoundTag copy = timetable.copy();
        if (sharedCopy) {
            CompoundTag exec = copy.contains(EXECUTION_KEY)
                    ? copy.getCompound(EXECUTION_KEY).copy()
                    : new CompoundTag();
            exec.putBoolean(SHARED_COPY_KEY, true);
            copy.put(EXECUTION_KEY, exec);
        } else if (copy.contains(EXECUTION_KEY)) {
            CompoundTag exec = copy.getCompound(EXECUTION_KEY).copy();
            exec.remove(SHARED_COPY_KEY);
            if (exec.isEmpty()) {
                copy.remove(EXECUTION_KEY);
            } else {
                copy.put(EXECUTION_KEY, exec);
            }
        }
        return copy;
    }

    public static boolean ownsStoredItem(CompoundTag timetable) {
        return timetable != null
                && !timetable.isEmpty()
                && !timetable.getCompound(EXECUTION_KEY).getBoolean(SHARED_COPY_KEY);
    }

    public static CompoundTag decodeTimetableTag(byte[] opaque) {
        if (opaque == null || opaque.length == 0) {
            return new CompoundTag();
        }
        CompoundTag decoded = BlockEntityPayloadCodec.decodeTagGzip(opaque);
        return decoded != null ? decoded : new CompoundTag();
    }

    public static byte[] encodeTimetableTag(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return new byte[0];
        }
        return BlockEntityPayloadCodec.encodeTagGzip(tag);
    }

    public static ItemStack timetableItem(Schedule schedule, HolderLookup.Provider registries) {
        ItemStack item = AllItems.SCHEDULE.asStack();
        item.set(AllDataComponents.TRAIN_SCHEDULE, schedule.write(registries));
        return item;
    }

    private static void rememberOwner(CompoundTag timetable, Player player) {
        var execution = new CompoundTag();
        execution.putUUID("Owner", player.getUUID());
        timetable.put(EXECUTION_KEY, execution);
    }

    private static Schedule readScheduleItem(Player player, InteractionHand hand) {
        Schedule schedule = ScheduleItem.getSchedule(player.registryAccess(), player.getItemInHand(hand));
        if (schedule == null || schedule.entries.isEmpty()) {
            AllSoundEvents.DENY.playOnServer(player.level(), player.blockPosition(), 1, 1);
            player.displayClientMessage(CreateLang.translateDirect("schedule.no_stops"), true);
            return null;
        }
        return schedule;
    }

    private static void exchangeItems(Player player, InteractionHand hand, boolean inserting, ItemStack returned) {
        exchangeItems(player, hand, inserting, returned == null || returned.isEmpty() ? List.of() : List.of(returned));
    }

    private static void exchangeItems(Player player, InteractionHand hand, boolean inserting, List<ItemStack> returned) {
        if (inserting) {
            ItemStack held = player.getItemInHand(hand);
            held.shrink(1);
            player.setItemInHand(hand, held.isEmpty() ? ItemStack.EMPTY : held);
        }
        for (ItemStack item : returned) {
            if (item == null || item.isEmpty()) continue;
            if (player.getItemInHand(hand).isEmpty()) {
                player.setItemInHand(hand, item);
            } else {
                player.getInventory().placeItemBackInInventory(item);
            }
        }
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
    }

    private static void exchangeMessage(Player player, boolean inserted) {
        if (inserted) {
            AllSoundEvents.CONFIRM.playOnServer(player.level(), player.blockPosition(), 1, 1);
            player.displayClientMessage(
                    CreateLang.translateDirect("schedule.applied_to_train").withStyle(ChatFormatting.GREEN), true);
        } else {
            AllSoundEvents.playItemPickup(player);
            player.displayClientMessage(CreateLang.translateDirect("schedule.removed_from_train"), true);
        }
    }
}
