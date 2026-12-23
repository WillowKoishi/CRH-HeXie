package willow.train.hexie.mc.neoforge1211.traincontrol;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.traincontrol.spi.AutomationConfig;
import willow.train.hexie.traincontrol.spi.AutomationConfig.Selection;
import willow.train.hexie.traincontrol.spi.TrainControlSystem;

/** Server-side equipment and automation choices. No world or train ids are shared across saves. */
public final class TrainAutomation extends SavedData {
    private static final Factory<TrainAutomation> FACTORY = new Factory<>(TrainAutomation::new, TrainAutomation::load);
    private final Map<UUID, AutomationConfig> configs = new HashMap<>();
    private final Map<UUID, String> equipment = new HashMap<>();
    private final Map<UUID, UUID> incumbents = new HashMap<>();

    public static TrainAutomation get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Train settings require the server thread");
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "hexie_train_automation");
    }

    public AutomationConfig configuration(UUID carriageId) { return configs.get(carriageId); }

    public void configure(UUID carriageId, AutomationConfig config) {
        Objects.requireNonNull(carriageId);
        var old = config == null ? configs.remove(carriageId) : configs.put(carriageId, config);
        if (!Objects.equals(old, config)) setDirty();
    }

    public String equipment(UUID carriageId) { return equipment.get(carriageId); }

    public void equip(UUID carriageId, String systemId) {
        Objects.requireNonNull(carriageId);
        if (systemId != null && HexieCore.trainControls().find(systemId).isEmpty())
            throw new IllegalArgumentException("Unregistered train control: " + systemId);
        var old = systemId == null ? equipment.remove(carriageId) : equipment.put(carriageId, systemId);
        if (!Objects.equals(old, systemId)) setDirty();
    }

    TrainControlSystem control(ConsistTopology train, UUID deskCar) {
        return HexieCore.trainControls().equipped(train.orderedCarriages(), deskCar, equipment::get);
    }

    public Selection selection(ConsistTopology train) {
        if (configs.isEmpty()) return Selection.UNCONFIGURED;
        var result = AutomationConfig.select(train.orderedCarriages(), configs, incumbents.get(train.trainId()));
        if (result.owner() == null) incumbents.remove(train.trainId());
        else incumbents.put(train.trainId(), result.owner());
        return result;
    }

    void forgetRemovedTrains() {
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (sim != null) incumbents.keySet().removeIf(id -> sim.consists().consist(id).isEmpty());
    }

    private static Selection selected(UUID trainId) {
        var server = ServerLifecycleHooks.getCurrentServer();
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (server == null || sim == null || !server.isSameThread()) return Selection.UNCONFIGURED;
        var train = sim.consists().consist(trainId).orElse(null);
        return train == null ? Selection.UNCONFIGURED : get(server).selection(train);
    }

    public static UUID owner(UUID trainId) { return selected(trainId).owner(); }

    public static boolean selectsSchedule(UUID trainId, String sourceId) {
        var config = selected(trainId).config();
        return config == null || config.scheduleSource().equals(sourceId);
    }

    public static boolean allowsSchedule(UUID trainId, String sourceId) {
        return selected(trainId).allowsSchedule(sourceId);
    }

    /** Selects an optional cab receiver only. Native track occupancy and reservations are unconditional. */
    public static boolean selectsReceiver(UUID trainId, String sourceId) {
        var config = selected(trainId).config();
        return config != null && config.signalSource().equals(sourceId);
    }

    public static String band(UUID trainId) {
        var config = selected(trainId).config();
        return config == null ? "" : config.band();
    }

    private static TrainAutomation load(CompoundTag root, HolderLookup.Provider registries) {
        var store = new TrainAutomation();
        for (Tag item : root.getList("Cars", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) item;
            if (!tag.hasUUID("Id")) continue;
            UUID id = tag.getUUID("Id");
            if (tag.contains("Equipment", Tag.TAG_STRING)) store.equipment.put(id, tag.getString("Equipment"));
            if (tag.contains("Enabled")) store.configs.put(id, new AutomationConfig(tag.getBoolean("Enabled"),
                    tag.getInt("Priority"), tag.getString("Schedule"), tag.getString("Signal"), tag.getString("Band")));
        }
        return store;
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        var cars = new ListTag();
        var ids = new java.util.LinkedHashSet<>(equipment.keySet());
        ids.addAll(configs.keySet());
        for (UUID id : ids) {
            var tag = new CompoundTag();
            tag.putUUID("Id", id);
            if (equipment.containsKey(id)) tag.putString("Equipment", equipment.get(id));
            var config = configs.get(id);
            if (config != null) {
                tag.putBoolean("Enabled", config.enabled());
                tag.putInt("Priority", config.priority());
                tag.putString("Schedule", config.scheduleSource());
                tag.putString("Signal", config.signalSource());
                tag.putString("Band", config.band());
            }
            cars.add(tag);
        }
        root.put("Cars", cars);
        return root;
    }
}
