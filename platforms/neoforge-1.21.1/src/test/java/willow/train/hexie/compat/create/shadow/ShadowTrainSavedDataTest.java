package willow.train.hexie.compat.create.shadow;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

class ShadowTrainSavedDataTest {
    private static CompoundTag source(UUID owner, UUID station, UUID destination) {
        var raw = new CompoundTag();
        raw.putUUID("Owner", owner);
        raw.putUUID("Station", station);
        raw.putUUID("HeXieAwaitingDeparture", station);
        raw.putString("HeXieWaitingStationName", "111");
        raw.putString("Name", "\"D1145\"");
        var navigation = new CompoundTag();
        navigation.putUUID("Destination", destination);
        navigation.putUUID("BlockingSignal", UUID.randomUUID());
        navigation.putDouble("DistanceToDestination", 42);
        raw.put("Navigation", navigation);
        var runtime = new CompoundTag();
        var schedule = new CompoundTag();
        schedule.putBoolean("Cyclic", true);
        runtime.put("Schedule", schedule);
        runtime.putString("State", "POST_TRANSIT");
        runtime.putInt("CurrentEntry", 2);
        runtime.putBoolean("Paused", true);
        runtime.putIntArray("ConditionProgress", new int[] {1});
        var delay = new CompoundTag();
        delay.putInt("Time", 47);
        var conditions = new ListTag();
        conditions.add(delay);
        runtime.put("ConditionContext", conditions);
        runtime.putIntArray("TransitTimes", new int[] {-1, 479, 478});
        raw.put("Runtime", runtime);
        return raw;
    }

    private static ShadowTrainSavedData reload(ShadowTrainSavedData data) {
        return ShadowTrainSavedData.load(data.save(new CompoundTag(), null), null);
    }

    @Test void migratedTrainSurvivesSaveBeforeAnyShadowExists() {
        UUID train = UUID.randomUUID(), owner = UUID.randomUUID(), station = UUID.randomUUID();
        var raw = source(owner, station, UUID.randomUUID());
        var data = new ShadowTrainSavedData();
        data.migrate(train, raw, true, false);
        CompoundTag expected = raw.getCompound("Runtime").copy();
        raw.getCompound("Runtime").remove("Schedule");
        var restored = reload(reload(data)).snapshot(train);
        assertEquals(expected, restored.getCompound("Runtime"));
        assertEquals(owner, restored.getUUID("Owner"));
        assertEquals(station, restored.getUUID("Station"));
        assertEquals(station.toString(), restored.getCompound("StationStop").getString("Station"));
        assertEquals("\"D1145\"", restored.getString("Name"));
    }

    @Test void derailedTrainKeepsScheduleAndTargetWithoutStationOrStalePath() {
        UUID id = UUID.randomUUID(), destination = UUID.randomUUID();
        var raw = source(UUID.randomUUID(), UUID.randomUUID(), destination);
        var runtime = raw.getCompound("Runtime");
        runtime.putString("State", "IN_TRANSIT");
        runtime.putBoolean("Paused", false);
        var data = new ShadowTrainSavedData();
        data.migrate(id, raw, true, true);
        var restored = reload(data).snapshot(id);
        assertEquals(runtime, restored.getCompound("Runtime"));
        assertEquals(destination, ShadowTrainSavedData.destination(raw));
        assertEquals(destination, ShadowTrainSavedData.destination(restored));
        assertFalse(restored.contains("Navigation"));
        assertFalse(restored.contains("StationStop"));
        assertFalse(restored.contains("Station"));
    }

    @Test void splitDoesNotCloneNativeScheduleAndRollbackClearsOnlyItsTrain() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var data = new ShadowTrainSavedData();
        var raw = source(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        data.migrate(first, raw, true, false);
        data.migrate(second, raw, false, false);
        assertFalse(data.snapshot(second).contains("Runtime"));
        assertNull(ShadowTrainSavedData.destination(data.snapshot(second)));
        data.remove(second);
        var restored = reload(data);
        assertTrue(restored.snapshot(second).isEmpty());
        assertTrue(restored.snapshot(first).getCompound("Runtime").contains("Schedule"));
    }

    @Test void worldSaveSamplesLiveProgressAndDetachFreezesBeforeNavigationIsCancelled() {
        UUID id = UUID.randomUUID();
        var data = new ShadowTrainSavedData();
        var current = new CompoundTag();
        data.bind(id, () -> current);
        current.putInt("TicksInTransit", 277);
        var first = reload(data);
        current.putInt("TicksInTransit", 330);
        data.detach(id);
        current.remove("TicksInTransit");
        assertEquals(277, first.snapshot(id).getInt("TicksInTransit"));
        assertEquals(330, reload(data).snapshot(id).getInt("TicksInTransit"));
        data.bind(id, CompoundTag::new);
        assertTrue(reload(data).snapshot(id).isEmpty());
    }

    @Test void consoleKeepsTheSameTargetAndClockWithoutNestingAnotherSchedule() {
        var target = UUID.randomUUID();
        var execution = source(UUID.randomUUID(), UUID.randomUUID(), target);
        execution.putInt("TicksInTransit", 277);
        execution.putString("CurrentTitle", "D1145");
        var runtime = execution.getCompound("Runtime");
        runtime.putString("State", "IN_TRANSIT");
        runtime.putBoolean("Paused", false);
        var item = ShadowTrainSavedData.writeConsoleExecution(execution.copy());
        for (int i = 0; i < 3; i++) {
            assertEquals(2, item.getInt("Progress"));
            assertFalse(item.getCompound("CabTimetableExecution").getCompound("Runtime").contains("Schedule"));
            var restored = ShadowTrainSavedData.readConsoleExecution(item);
            assertEquals(target, ShadowTrainSavedData.destination(restored));
            assertEquals(277, restored.getInt("TicksInTransit"));
            assertEquals("D1145", restored.getString("CurrentTitle"));
            assertFalse(restored.getCompound("Runtime").getCompound("Schedule").contains("CabTimetableExecution"));
            assertEquals(item, ShadowTrainSavedData.writeConsoleExecution(restored));
        }
    }
}
