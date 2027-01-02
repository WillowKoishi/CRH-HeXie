package willow.train.hexie.mc.neoforge1211.builder;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.carrier.RackCargo;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * A physical floppy or disc carries a one-use receipt, not copyable item data. Its contents belong
 * to the original server and archive. Keep the receipt valid until the world operation commits.
 */
final class MediaRackCargo extends SavedData {
    static final String RECEIPT = "HexieLuggageReceipt";
    private static final Factory<MediaRackCargo> FACTORY = new Factory<>(
            () -> new MediaRackCargo(new CompoundTag()), (tag, provider) -> new MediaRackCargo(tag));
    private final CompoundTag records;
    private final Set<String> reserved = new HashSet<>();

    private MediaRackCargo(CompoundTag records) {
        this.records = records;
    }

    static MediaRackCargo get(Level level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "hexie_rack_cargo");
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        return tag.merge(records);
    }

    static boolean hasReceipt(ItemStack stack) {
        if (stack == null) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.contains(RECEIPT);
    }

    void store(ItemStack stack, StorageMediaRef ref, CrhArchive archive) {
        RackCargo cargo = RackCargo.capture(archive);
        if (cargo.isEmpty()) return;
        CompoundTag record = new CompoundTag();
        record.putString("Archive", ref.archiveHash().hex());
        ListTag slots = new ListTag();
        for (var load : cargo.loads()) {
            CompoundTag slot = new CompoundTag();
            slot.putInt("Car", load.carriage());
            slot.putInt("X", load.cell().x());
            slot.putInt("Y", load.cell().y());
            slot.putInt("Z", load.cell().z());
            slot.putString("Left", load.left());
            slot.putString("Right", load.right());
            slots.add(slot);
        }
        record.put("Racks", slots);
        ListTag meals = new ListTag();
        for (var meal : cargo.meals()) {
            var tag = new CompoundTag();
            tag.putInt("Car", meal.carriage());
            tag.putInt("X", meal.cell().x());
            tag.putInt("Y", meal.cell().y());
            tag.putInt("Z", meal.cell().z());
            willow.train.hexie.mc.neoforge1211.station.MealTableEntity.write(tag, meal.data());
            meals.add(tag);
        }
        record.put("Meals", meals);
        if (!cargo.floorSuitcases().isEmpty()) {
            ListTag suitcases = new ListTag();
            for (var sc : cargo.floorSuitcases()) {
                CompoundTag st = new CompoundTag();
                st.putInt("Car", sc.carriage());
                st.putInt("X", sc.cell().x());
                st.putInt("Y", sc.cell().y());
                st.putInt("Z", sc.cell().z());
                st.putString("Style", sc.data().styleId());
                st.putFloat("Yaw", sc.data().yawDeg());
                st.putFloat("OffX", sc.data().offsetX());
                st.putFloat("OffZ", sc.data().offsetZ());
                st.putString("Item", sc.data().itemBase64());
                suitcases.add(st);
            }
            record.put("FloorSuitcases", suitcases);
        }
        UUID key = UUID.randomUUID();
        records.put(key.toString(), record);
        setDirty();
        CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.putUUID(RECEIPT, key));
    }

    private String key(ItemStack stack, StorageMediaRef ref) throws IOException {
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!tag.hasUUID(RECEIPT) || ref.isEmpty()) throw new InvalidReceipt();
        String key = tag.getUUID(RECEIPT).toString();
        if (reserved.contains(key) || !ref.archiveHash().hex().equals(records.getCompound(key).getString("Archive"))) {
            throw new InvalidReceipt();
        }
        return key;
    }

    /** An in-place rename rewrites the archive hash without changing any of its cells. */
    void rename(ItemStack stack, StorageMediaRef oldRef, StorageMediaRef next) throws IOException {
        if (!hasReceipt(stack)) return;
        records.getCompound(key(stack, oldRef)).putString("Archive", next.archiveHash().hex());
        setDirty();
    }

    static final class InvalidReceipt extends IOException {
        InvalidReceipt() { super("Luggage receipt invalid or already used in this world"); }
    }

    Claim reserve(ItemStack stack, StorageMediaRef ref) throws IOException {
        if (!hasReceipt(stack)) return new Claim(null, RackCargo.EMPTY);
        String key = key(stack, ref);
        CompoundTag rec = records.getCompound(key);
        var slots = rec.getList("Racks", Tag.TAG_COMPOUND);
        var suitcasesTag = rec.getList("FloorSuitcases", Tag.TAG_COMPOUND);
        var mealTags = rec.getList("Meals", Tag.TAG_COMPOUND);
        if (slots.isEmpty() && suitcasesTag.isEmpty() && mealTags.isEmpty()) throw new InvalidReceipt();
        var meals = new ArrayList<RackCargo.Meal>();
        for (int i = 0; i < mealTags.size(); i++) {
            var tag = mealTags.getCompound(i);
            var cell = new Cell(tag.getInt("X"), tag.getInt("Y"), tag.getInt("Z"));
            meals.add(new RackCargo.Meal(tag.getInt("Car"), cell,
                    willow.train.hexie.mc.neoforge1211.station.MealTableEntity.read(tag)));
        }
        var loads = new ArrayList<RackCargo.Load>(slots.size());
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.getCompound(i);
            if (!slot.contains("Car", Tag.TAG_INT) || !slot.contains("X", Tag.TAG_INT)
                    || !slot.contains("Y", Tag.TAG_INT) || !slot.contains("Z", Tag.TAG_INT)
                    || !slot.contains("Left", Tag.TAG_STRING) || !slot.contains("Right", Tag.TAG_STRING)
                    || (slot.getString("Left").isEmpty() && slot.getString("Right").isEmpty())) {
                throw new InvalidReceipt();
            }
            var cell = new Cell(slot.getInt("X"), slot.getInt("Y"), slot.getInt("Z"));
            loads.add(new RackCargo.Load(slot.getInt("Car"), cell, slot.getString("Left"), slot.getString("Right")));
        }
        var floorSuitcases = new ArrayList<RackCargo.FloorSuitcase>(suitcasesTag.size());
        for (int i = 0; i < suitcasesTag.size(); i++) {
            var st = suitcasesTag.getCompound(i);
            if (!st.contains("Car", Tag.TAG_INT) || !st.contains("X", Tag.TAG_INT)
                    || !st.contains("Y", Tag.TAG_INT) || !st.contains("Z", Tag.TAG_INT)) {
                throw new InvalidReceipt();
            }
            var cell = new Cell(st.getInt("X"), st.getInt("Y"), st.getInt("Z"));
            var data = new willow.train.hexie.base.space.payload.SuitcaseCellData(
                    st.getString("Style"),
                    st.getFloat("Yaw"),
                    st.getFloat("OffX"),
                    st.getFloat("OffZ"),
                    st.getString("Item"));
            floorSuitcases.add(new RackCargo.FloorSuitcase(st.getInt("Car"), cell, data));
        }
        reserved.add(key);
        return new Claim(key, new RackCargo(loads, floorSuitcases, meals));
    }

    final class Claim implements AutoCloseable {
        private final String key;
        final RackCargo cargo;

        private Claim(String key, RackCargo cargo) {
            this.key = key;
            this.cargo = cargo;
        }

        void commit() {
            if (key != null) {
                records.remove(key);
                setDirty();
            }
        }

        @Override public void close() {
            if (key != null) reserved.remove(key);
        }
    }
}
