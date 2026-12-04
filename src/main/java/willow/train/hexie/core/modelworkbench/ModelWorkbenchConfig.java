package willow.train.hexie.core.modelworkbench;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Complete hierarchical scene configuration stored on a Model Workbench ("忘了") BlockEntity.
 */
public record ModelWorkbenchConfig(
        List<WorkbenchNode> roots,
        int version
) {
    public static final int CURRENT_VERSION = 1;
    public static final int MAX_ROOTS = 128;
    public static final ModelWorkbenchConfig EMPTY = new ModelWorkbenchConfig(List.of(), CURRENT_VERSION);

    public ModelWorkbenchConfig {
        roots = roots == null ? List.of() : List.copyOf(roots);
        version = version <= 0 ? CURRENT_VERSION : version;
    }

    public boolean isEmpty() {
        return roots.isEmpty();
    }

    public ModelWorkbenchConfig withRoots(List<WorkbenchNode> nextRoots) {
        return new ModelWorkbenchConfig(nextRoots, CURRENT_VERSION);
    }

    public boolean hasDoorRoots() {
        for (var r : roots) {
            if (r.nodeType() == WorkbenchNodeType.DOOR) return true;
        }
        return false;
    }

    public int doorDurationTicks() {
        int max = 20;
        boolean found = false;
        for (var r : roots) {
            if (r.nodeType() == WorkbenchNodeType.DOOR) {
                if (!found) { max = r.doorDurationTicks(); found = true; }
                else max = Math.max(max, r.doorDurationTicks());
            }
        }
        return max;
    }

    public List<CollisionBoxEntry> staticCollisionBoxes() {
        var out = new ArrayList<CollisionBoxEntry>();
        for (var r : roots) {
            if (r.nodeType() != WorkbenchNodeType.DOOR) {
                for (var cb : r.collisionBoxes()) {
                    if (cb.enabled()) out.add(cb);
                }
            }
        }
        return out;
    }

    public List<CollisionBoxEntry> doorCollisionBoxes() {
        var out = new ArrayList<CollisionBoxEntry>();
        for (var r : roots) {
            if (r.nodeType() == WorkbenchNodeType.DOOR) {
                for (var cb : r.collisionBoxes()) {
                    if (cb.enabled()) out.add(cb);
                }
            }
        }
        return out;
    }

    /** Returns all active collision boxes for the given door-open state (doors release collision when open). */
    public List<CollisionBoxEntry> activeCollisionBoxes(boolean doorOpen) {
        var out = new ArrayList<CollisionBoxEntry>();
        for (var r : roots) {
            if (doorOpen && r.nodeType() == WorkbenchNodeType.DOOR) continue;
            for (var cb : r.collisionBoxes()) {
                if (cb.enabled()) out.add(cb);
            }
        }
        return out;
    }

    public List<CollisionBoxEntry> allCollisionBoxesIncludingDoors() {
        var out = new ArrayList<CollisionBoxEntry>();
        for (var r : roots) {
            for (var cb : r.collisionBoxes()) {
                if (cb.enabled()) out.add(cb);
            }
        }
        return out;
    }

    public Set<String> referencedAssetHashes() {
        var out = new LinkedHashSet<String>();
        for (var r : roots) r.collectAssetHashes(out);
        return out;
    }

    public long renderSignature() {
        long h = 31L + version;
        for (var r : roots) h = h * 31L + r.renderSignature();
        return h;
    }

    public long collisionSignature() {
        long h = 17L;
        for (var r : roots) {
            h = h * 31L + r.nodeType().ordinal();
            for (var cb : r.collisionBoxes()) h = h * 31L + cb.signature();
        }
        return h;
    }

    public void writeNbt(CompoundTag tag) {
        tag.putInt("wb_ver", version);
        ListTag list = new ListTag();
        int limit = Math.min(roots.size(), MAX_ROOTS);
        for (int i = 0; i < limit; i++) {
            list.add(roots.get(i).writeNbt(0));
        }
        tag.put("wb_roots", list);
    }

    public static ModelWorkbenchConfig readNbt(CompoundTag tag) {
        if (tag == null || !tag.contains("wb_roots", Tag.TAG_LIST)) return EMPTY;
        int ver = tag.contains("wb_ver") ? tag.getInt("wb_ver") : CURRENT_VERSION;
        ListTag list = tag.getList("wb_roots", Tag.TAG_COMPOUND);
        var roots = new ArrayList<WorkbenchNode>(list.size());
        for (int i = 0; i < list.size() && i < MAX_ROOTS; i++) {
            roots.add(WorkbenchNode.readNbt(list.getCompound(i), 0));
        }
        return new ModelWorkbenchConfig(roots, ver);
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeVarInt(version);
        int limit = Math.min(roots.size(), MAX_ROOTS);
        buf.writeVarInt(limit);
        for (int i = 0; i < limit; i++) {
            roots.get(i).writeBuf(buf, 0);
        }
    }

    public static ModelWorkbenchConfig readBuf(FriendlyByteBuf buf) {
        int ver = buf.readVarInt();
        int count = Math.min(MAX_ROOTS, Math.max(0, buf.readVarInt()));
        var roots = new ArrayList<WorkbenchNode>(count);
        for (int i = 0; i < count; i++) {
            roots.add(WorkbenchNode.readBuf(buf, 0));
        }
        return new ModelWorkbenchConfig(roots, ver);
    }
}
