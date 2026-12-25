package willow.train.hexie.compat.create.shadow;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import net.createmod.catnip.nbt.NBTHelper;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import willow.train.hexie.consist.model.TrainName;

/** World-owned Create metadata. No entities, carriages, graph edges or duplicate console items. */
public final class ShadowTrainSavedData extends SavedData {
    private static final Factory<ShadowTrainSavedData> FACTORY =
            new Factory<>(ShadowTrainSavedData::new, ShadowTrainSavedData::load);

    // Live trains provide a snapshot only on world save. Detached trains retain a frozen copy.
    private final Map<UUID, Supplier<CompoundTag>> trains = new HashMap<>();

    static ShadowTrainSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "hexie_create_train_states");
    }

    static Component displayName(String name) {
        return name == null || name.isBlank() ? Component.translatable("create.train.unnamed") : Component.literal(name);
    }

    static boolean isUnnamed(Component name) {
        return name != null && name.getContents() instanceof TranslatableContents key
                && "create.train.unnamed".equals(key.getKey()) && name.getSiblings().isEmpty();
    }

    static String plainName(Component name) {
        if (name == null || isUnnamed(name)) return "";
        return TrainName.normalize(name.getString());
    }

    /** Create stores a JSON component. Some older snapshots used a plain TrainName instead. */
    public static String readTrainName(CompoundTag raw, HolderLookup.Provider registries) {
        if (raw == null) return "";
        String value = raw.getString("Name");
        if (value.isBlank()) return TrainName.normalize(raw.getString("TrainName"));
        try {
            return plainName(Component.Serializer.fromJson(value, registries));
        } catch (RuntimeException malformed) {
            return TrainName.normalize(value);
        }
    }

    static String legacyName(MinecraftServer server, UUID id) {
        if (server == null) return "";
        var source = get(server).trains.get(id);
        if (source == null) return "";
        String name = readTrainName(source.get(), server.registryAccess());
        // Old shadows generated this placeholder even for a train that had never been named.
        return name.equals("HeXie-" + id.toString().substring(0, 8)) ? "" : name;
    }

    static ShadowTrainSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new ShadowTrainSavedData();
        CompoundTag entries = tag.getCompound("Trains");
        for (String key : entries.getAllKeys()) {
            CompoundTag state = entries.getCompound(key).copy();
            data.trains.put(UUID.fromString(key), () -> state);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag entries = new CompoundTag();
        trains.forEach((id, source) -> {
            CompoundTag state = source.get();
            if (!state.isEmpty()) entries.put(id.toString(), state.copy());
        });
        tag.put("Trains", entries);
        return tag;
    }

    CompoundTag snapshot(UUID id) {
        var source = trains.get(id);
        return source == null ? new CompoundTag() : source.get().copy();
    }

    boolean wasDerailedOnCreate(UUID id) {
        var source = trains.get(id);
        return source != null && source.get().getBoolean("DerailedOnCreate");
    }

    // Use Create's SignalBlocks format. Only the world snapshot owns occupancy, never a schedule item.
    static void writeDerailment(CompoundTag state, Map<UUID, UUID> occupied) {
        state.putBoolean("DerailedOnCreate", true);
        state.put("SignalBlocks", NBTHelper.writeCompoundList(occupied.entrySet(), entry -> {
            var group = new CompoundTag();
            group.putUUID("Id", entry.getKey());
            if (entry.getValue() != null) group.putUUID("Boundary", entry.getValue());
            return group;
        }));
    }

    static void restoreOccupancy(CompoundTag state, Map<UUID, UUID> occupied) {
        NBTHelper.iterateCompoundList(state.getList("SignalBlocks", Tag.TAG_COMPOUND), group -> {
            if (group.hasUUID("Id")) {
                occupied.put(group.getUUID("Id"), group.hasUUID("Boundary") ? group.getUUID("Boundary") : null);
            }
        });
    }

    void bind(UUID id, Supplier<CompoundTag> source) {
        trains.put(id, source);
        setDirty();
    }

    void detach(UUID id) {
        CompoundTag frozen = snapshot(id);
        if (frozen.isEmpty()) remove(id);
        else bind(id, () -> frozen);
    }

    void seed(UUID id, CompoundTag state) {
        if (id == null || state == null || state.isEmpty()) return;
        CompoundTag frozen = state.copy();
        bind(id, () -> frozen);
    }

    void clearNativeSchedule(UUID id) {
        if (id == null) return;
        CompoundTag frozen = snapshot(id);
        if (frozen.isEmpty()) return;
        boolean changed = false;
        if (!frozen.getBoolean("SuspendedConsole") && frozen.contains("Runtime")) {
            frozen.remove("Runtime");
            frozen.remove("CurrentTitle");
            frozen.remove("TicksInTransit");
            frozen.remove("WaypointTransitionTicks");
            frozen.remove("Destination");
            changed = true;
        }
        if (frozen.contains("SuspendedNative")) {
            frozen.remove("SuspendedNative");
            changed = true;
        }
        if (!changed) return;
        if (frozen.isEmpty()) remove(id);
        else bind(id, () -> frozen);
    }

    void remove(UUID id) {
        if (trains.remove(id) != null) setDirty();
    }

    /** Import by the original train ID. A resumed handoff must not overwrite newer execution progress. */
    public static void importLegacyState(MinecraftServer server, CompoundTag raw, boolean derailed) {
        var data = get(server);
        var id = raw.getUUID("Id");
        if (!data.trains.containsKey(id)) {
            data.migrate(id, raw, raw.getCompound("Runtime").contains("Schedule", Tag.TAG_COMPOUND), derailed);
        }
    }

    void migrate(UUID id, CompoundTag raw, boolean ownsSchedule, boolean derailed) {
        var state = new CompoundTag();
        if (raw.hasUUID("Owner")) state.putUUID("Owner", raw.getUUID("Owner"));
        if (raw.contains("OwnerName", Tag.TAG_STRING)) {
            String ownerName = TrainName.normalize(raw.getString("OwnerName"));
            if (!ownerName.isEmpty()) state.putString("OwnerName", ownerName);
        }
        if (raw.contains("Name", Tag.TAG_STRING)) state.putString("Name", raw.getString("Name"));
        if (raw.contains("Throttle")) state.putDouble("Throttle", raw.getDouble("Throttle"));
        state.putBoolean("Backwards", raw.getBoolean("Backwards"));
        if (derailed) {
            state.putBoolean("DerailedOnCreate", true);
            state.put("SignalBlocks", raw.getList("SignalBlocks", Tag.TAG_COMPOUND).copy());
        } else {
            if (raw.hasUUID("Station")) state.putUUID("Station", raw.getUUID("Station"));
            if (raw.hasUUID("HeXieAwaitingDeparture")) {
                CompoundTag stop = new CompoundTag();
                stop.putBoolean("Waiting", true);
                stop.putString("Station", raw.getUUID("HeXieAwaitingDeparture").toString());
                stop.putString("Name", raw.getString("HeXieWaitingStationName"));
                state.put("StationStop", stop);
            }
        }
        if (ownsSchedule) {
            state.put("Runtime", raw.getCompound("Runtime").copy());
            UUID destination = destination(raw);
            if (destination != null) state.putUUID("Destination", destination);
        }
        bind(id, () -> state);
    }

    static CompoundTag readConsoleExecution(CompoundTag timetable) {
        var execution = timetable.getCompound("CabTimetableExecution").copy();
        if (execution.contains("Runtime", Tag.TAG_COMPOUND)) {
            var definition = timetable.copy();
            definition.remove("CabTimetableExecution");
            execution.getCompound("Runtime").put("Schedule", definition);
        }
        return execution;
    }

    /** Move Schedule out of a freshly serialized runtime so it occurs only once on the item. */
    static CompoundTag writeConsoleExecution(CompoundTag execution) {
        var runtime = execution.getCompound("Runtime");
        var definition = runtime.getCompound("Schedule");
        runtime.remove("Schedule");
        definition.putInt("Progress", runtime.getInt("CurrentEntry"));
        definition.put("CabTimetableExecution", execution);
        return definition;
    }

    // A path contains old graph nodes and signal reservations. Only the target is reusable.
    static UUID destination(CompoundTag source) {
        if (source.hasUUID("Destination")) return source.getUUID("Destination");
        var navigation = source.getCompound("Navigation");
        return navigation.hasUUID("Destination") ? navigation.getUUID("Destination") : null;
    }
}
