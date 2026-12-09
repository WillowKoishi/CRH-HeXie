package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllItems;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.content.trains.schedule.Schedule;
import com.simibubi.create.content.trains.schedule.ScheduleItem;
import com.simibubi.create.foundation.utility.CreateLang;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import willow.train.hexie.mc.neoforge1211.packs.blocks.PackDrivingConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;

/**
 * Bridges Create {@link ScheduleItem} insertion/extraction onto both static world driving consoles
 * and running V3 carriage consoles, and routes moving-carriage right-clicks on Create-managed blocks
 * (Blaze Burners, mounted containers, Create sliding doors, Conductors, etc.) into the carriage's
 * {@link ShadowCarriageEntity} through HeXie's single picking raycast.
 */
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
        if (!(event.getLevel().getBlockEntity(event.getPos()) instanceof PackDrivingConsoleBlockEntity console)) {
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
        console.readTimetable(replacement);
        exchangeItems(player, hand, inserting, returned);
        exchangeMessage(player, inserting);
    }

    /** Drops stored ScheduleItem when breaking a static driving console that owns one. */
    private static void onStaticConsoleDrops(BlockDropsEvent event) {
        if (!(event.getBlockEntity() instanceof PackDrivingConsoleBlockEntity console)) {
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

    /**
     * Intercepts moving-carriage right-clicks for:
     * <ol>
     *   <li>Create {@link ScheduleItem} insertion/extraction on HeXie driving consoles;</li>
     *   <li>Create-managed functional blocks (Blaze Burners, mounted chests/vaults/tanks,
     *       Create sliding doors, seats, Steam 'n' Rails conductors, third-party interactors).</li>
     * </ol>
     */
    private static boolean onMovingCarriageInteract(
            ServerPlayer player,
            TrainSimulationWorld sim,
            CarriageBlockSpace space,
            InteractMsg msg,
            BlockStateData blockState) {
        if (player == null || sim == null || space == null || msg == null || blockState == null) {
            return false;
        }
        InteractionHand hand = msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack held = player.getItemInHand(hand);

        // 1. ScheduleItem insertion/extraction on a moving HeXie driving console
        if (CabServerSessionManager.isDrivingConsoleBlock(blockState)) {
            if (hand == InteractionHand.MAIN_HAND
                    && held.isEmpty()
                    && player.getOffhandItem().getItem() instanceof ScheduleItem) {
                hand = InteractionHand.OFF_HAND;
                held = player.getOffhandItem();
            }
            if (!acceptsScheduleInteraction(player, hand)) {
                return false;
            }
            Optional<ConsistTopology> topoOpt = sim.consists().consistOfCarriage(msg.carriageId());
            if (topoOpt.isEmpty()) {
                return false;
            }
            ConsistTopology topo = topoOpt.get();
            Cell cell = msg.localCell();
            ConsoleCellData cellData = blockState.payloadAs(ConsoleCellData.class).orElse(ConsoleCellData.NEUTRAL);
            CompoundTag stored = decodeTimetableTag(cellData.pendingTimetableOpaque());
            boolean inserting = !held.isEmpty();
            // Empty hand on a console without a stored schedule falls through normally.
            if (!inserting && stored.isEmpty()) {
                return false;
            }
            if (player.isSpectator() || !player.mayBuild()) {
                return true;
            }
            Schedule next = inserting ? readScheduleItem(player, hand) : null;
            if (inserting && next == null) {
                return true;
            }

            HolderLookup.Provider registries = player.registryAccess();
            List<ConsistConsoleSlot> allConsoles = enumerateConsistConsoles(sim, topo);
            boolean conflicting = hasDistinctTimetables(allConsoles);
            List<ItemStack> returned = new ArrayList<>();

            if (inserting) {
                // Replacement publishes one shared timetable across all consoles on the consist,
                // returning every previously owned ScheduleItem so no item is ever lost or duplicated.
                for (ConsistConsoleSlot slot : allConsoles) {
                    if (ownsStoredItem(slot.stored())) {
                        Schedule prev = Schedule.fromTag(registries, slot.stored());
                        if (prev != null) {
                            returned.add(timetableItem(prev, registries));
                        }
                    }
                }
                CompoundTag baseTag = next.write(registries);
                byte[] ownerBytes = encodeTimetableTag(markSharedCopy(baseTag, false));
                byte[] copyBytes = encodeTimetableTag(markSharedCopy(baseTag, true));
                for (ConsistConsoleSlot slot : allConsoles) {
                    boolean isClicked = slot.carriageId().equals(msg.carriageId()) && slot.cell().equals(cell);
                    NeoForgeCabBridge.persistCarriagePendingTimetable(
                            sim, topo.dimensionId(), slot.carriageId(), slot.cell(),
                            isClicked ? ownerBytes : copyBytes);
                }
                CreateShadowTrainManager.onConsistSharedScheduleReplaced(
                        topo.trainId(), msg.carriageId(), cell, next, registries);
            } else {
                // Extraction:
                // - During a timetable conflict, eject ONLY the consoles matching the clicked definition
                //   (matching H:\hexie CreateSharedCabTimetables.exchangeShared).
                // - Otherwise, eject the shared timetable across all consoles and return the single owned item.
                CompoundTag clickedDef = definitionTag(stored);
                List<ConsistConsoleSlot> remainingWithSchedule = new ArrayList<>();
                for (ConsistConsoleSlot slot : allConsoles) {
                    boolean matchesTarget = !conflicting
                            || (!slot.stored().isEmpty() && definitionTag(slot.stored()).equals(clickedDef));
                    if (matchesTarget) {
                        if (ownsStoredItem(slot.stored())) {
                            Schedule prev = Schedule.fromTag(registries, slot.stored());
                            if (prev != null) {
                                returned.add(timetableItem(prev, registries));
                            }
                        }
                        if (!slot.stored().isEmpty()) {
                            NeoForgeCabBridge.persistCarriagePendingTimetable(
                                    sim, topo.dimensionId(), slot.carriageId(), slot.cell(), new byte[0]);
                        }
                    } else if (!slot.stored().isEmpty()) {
                        remainingWithSchedule.add(slot);
                    }
                }

                if (!conflicting || remainingWithSchedule.isEmpty()) {
                    CreateShadowTrainManager.onConsistSharedScheduleCleared(topo.trainId());
                } else if (!hasDistinctTimetables(remainingWithSchedule)) {
                    // Conflict resolved down to one unique surviving schedule: re-share it to empty consoles!
                    ConsistConsoleSlot survivor = remainingWithSchedule.get(0);
                    for (ConsistConsoleSlot s : remainingWithSchedule) {
                        if (ownsStoredItem(s.stored())) {
                            survivor = s;
                            break;
                        }
                    }
                    byte[] survivorCopyBytes = encodeTimetableTag(markSharedCopy(survivor.stored(), true));
                    for (ConsistConsoleSlot slot : allConsoles) {
                        boolean stillPresent = false;
                        for (ConsistConsoleSlot r : remainingWithSchedule) {
                            if (r.carriageId().equals(slot.carriageId()) && r.cell().equals(slot.cell())) {
                                stillPresent = true;
                                break;
                            }
                        }
                        if (!stillPresent) {
                            NeoForgeCabBridge.persistCarriagePendingTimetable(
                                    sim, topo.dimensionId(), slot.carriageId(), slot.cell(), survivorCopyBytes);
                        }
                    }
                    CreateShadowTrainManager.onConsistConflictResolved(
                            topo.trainId(), survivor.carriageId(), survivor.cell(), survivor.stored(), registries);
                }
            }

            exchangeItems(player, hand, inserting, returned);
            exchangeMessage(player, inserting);
            return true;
        }

        // 2. Non-HeXie Create-managed block interaction inside a moving carriage (Blaze Burner, Chest, Vault, Door, etc.)
        if (!blockState.blockId().isHexie()) {
            return CreateShadowTrainManager.handleCreateBlockInteraction(
                    player, sim, space, msg.carriageId(), msg.localCell(), hand);
        }
        return false;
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

    public record ConsistConsoleSlot(UUID carriageId, Cell cell, CompoundTag stored) {}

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
                ConsoleCellData data = st.payloadAs(ConsoleCellData.class).orElse(ConsoleCellData.NEUTRAL);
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
        if (returned != null) {
            for (ItemStack item : returned) {
                if (item == null || item.isEmpty()) continue;
                if (player.getItemInHand(hand).isEmpty()) {
                    player.setItemInHand(hand, item);
                } else {
                    player.getInventory().placeItemBackInInventory(item);
                }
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

    /** Convenience helper invoked by {@link CreateShadowTrainManager} for non-HeXie moving block interactions. */
    static boolean dispatchMovingInteractor(
            ServerPlayer player,
            InteractionHand hand,
            BlockPos localPos,
            ShadowCarriageEntity entity,
            ShadowCarriageContraption contraption) {
        if (entity == null || contraption == null) return false;
        MovingInteractionBehaviour interactor = contraption.getInteractors().get(localPos);
        if (interactor != null) {
            return interactor.handlePlayerInteraction(player, hand, localPos, entity);
        }
        return false;
    }
}
