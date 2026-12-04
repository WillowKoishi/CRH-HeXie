package willow.train.hexie.core.modelworkbench;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Tree node inside the Model Workbench outliner: either a Group folder (containing multiple models / sub-groups)
 * or a Model leaf (referencing an imported external mesh hash or built-in primitive cube).
 * <p>
 * Top-level nodes additionally carry a {@link WorkbenchNodeType} ({@code STATIC} or {@code DOOR}),
 * custom {@link DoorKeyframe}s for moving doors, and cross-block {@link CollisionBoxEntry}s.
 */
public record WorkbenchNode(
        String id,
        String name,
        boolean group,
        boolean visible,
        boolean locked,
        float posX, float posY, float posZ,
        float rotX, float rotY, float rotZ,
        float scaleX, float scaleY, float scaleZ,
        float pivotX, float pivotY, float pivotZ,
        String meshHash,
        String textureHash,
        String sourceFormat,
        List<WorkbenchNode> children,
        WorkbenchNodeType nodeType,
        int doorDurationTicks,
        List<DoorKeyframe> doorKeyframes,
        List<CollisionBoxEntry> collisionBoxes
) {
    public static final String BUILTIN_CUBE_HASH = "builtin:cube";
    public static final float MAX_POS = 32.0f;
    public static final float MAX_SCALE = 32.0f;
    public static final int MAX_DEPTH = 12;
    public static final int MAX_CHILDREN = 256;

    public WorkbenchNode {
        id = (id == null || id.isBlank()) ? newId(group ? "grp_" : "mdl_") : id;
        name = (name == null || name.isBlank()) ? (group ? "新建组" : "模型") : name;
        posX = clamp(posX, -MAX_POS, MAX_POS);
        posY = clamp(posY, -MAX_POS, MAX_POS);
        posZ = clamp(posZ, -MAX_POS, MAX_POS);
        rotX = clamp(rotX, -720f, 720f);
        rotY = clamp(rotY, -720f, 720f);
        rotZ = clamp(rotZ, -720f, 720f);
        scaleX = clampScale(scaleX);
        scaleY = clampScale(scaleY);
        scaleZ = clampScale(scaleZ);
        pivotX = clamp(pivotX, -MAX_POS, MAX_POS);
        pivotY = clamp(pivotY, -MAX_POS, MAX_POS);
        pivotZ = clamp(pivotZ, -MAX_POS, MAX_POS);
        meshHash = meshHash == null ? "" : meshHash;
        textureHash = textureHash == null ? "" : textureHash;
        sourceFormat = sourceFormat == null ? "" : sourceFormat;
        children = children == null ? List.of() : List.copyOf(children);
        nodeType = nodeType == null ? WorkbenchNodeType.STATIC : nodeType;
        doorDurationTicks = Math.max(2, Math.min(200, doorDurationTicks <= 0 ? 20 : doorDurationTicks));
        doorKeyframes = doorKeyframes == null ? List.of() : List.copyOf(doorKeyframes);
        collisionBoxes = collisionBoxes == null ? List.of() : List.copyOf(collisionBoxes);
    }

    public static WorkbenchNode createGroup(String name) {
        return new WorkbenchNode(
                newId("grp_"), name, true, true, false,
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                "", "", "", List.of(),
                WorkbenchNodeType.STATIC, 20, List.of(), List.of());
    }

    public static WorkbenchNode createCube(String name) {
        return new WorkbenchNode(
                newId("cub_"), name, false, true, false,
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                BUILTIN_CUBE_HASH, "", "cube", List.of(),
                WorkbenchNodeType.STATIC, 20, List.of(), List.of());
    }

    public static WorkbenchNode createImportedModel(String name, String meshHash, String textureHash, String sourceFormat) {
        return new WorkbenchNode(
                newId("mdl_"), name, false, true, false,
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                meshHash, textureHash == null ? "" : textureHash, sourceFormat == null ? "" : sourceFormat,
                List.of(), WorkbenchNodeType.STATIC, 20, List.of(), List.of());
    }

    /** Computes this node's local TRS matrix (pivot-aware, matching Blockbench convention: T(pos+pivot) * R(ZYX) * S * T(-pivot)). */
    public Matrix4f localMatrix() {
        return composeTransform(posX, posY, posZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ);
    }

    /** Computes door keyframe delta matrix around this root node's pivot at normalized progress [0..1]. */
    public Matrix4f doorAnimationMatrix(float progress) {
        if (nodeType != WorkbenchNodeType.DOOR || doorKeyframes.isEmpty()) {
            return new Matrix4f();
        }
        DoorKeyframe kf = DoorKeyframe.sample(doorKeyframes, progress);
        return composeTransform(kf.posX(), kf.posY(), kf.posZ(),
                kf.rotX(), kf.rotY(), kf.rotZ(),
                1f, 1f, 1f,
                pivotX + posX, pivotY + posY, pivotZ + posZ);
    }

    public static Matrix4f composeTransform(float px, float py, float pz,
                                            float rxDeg, float ryDeg, float rzDeg,
                                            float sx, float sy, float sz,
                                            float pivX, float pivY, float pivZ) {
        Matrix4f m = new Matrix4f();
        m.translate(px + pivX, py + pivY, pz + pivZ);
        if (rxDeg != 0f || ryDeg != 0f || rzDeg != 0f) {
            Quaternionf q = new Quaternionf().rotationZYX(
                    (float) Math.toRadians(rzDeg),
                    (float) Math.toRadians(ryDeg),
                    (float) Math.toRadians(rxDeg));
            m.rotate(q);
        }
        if (sx != 1f || sy != 1f || sz != 1f) {
            m.scale(sx, sy, sz);
        }
        if (pivX != 0f || pivY != 0f || pivZ != 0f) {
            m.translate(-pivX, -pivY, -pivZ);
        }
        return m;
    }

    public WorkbenchNode withName(String next) {
        return new WorkbenchNode(id, next, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withVisible(boolean next) {
        return new WorkbenchNode(id, name, group, next, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withLocked(boolean next) {
        return new WorkbenchNode(id, name, group, visible, next, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withPos(float x, float y, float z) {
        return new WorkbenchNode(id, name, group, visible, locked, x, y, z, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withRot(float rx, float ry, float rz) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rx, ry, rz,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withScale(float sx, float sy, float sz) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                sx, sy, sz, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withPivot(float x, float y, float z) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, x, y, z, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withTextureHash(String nextTexHash) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, nextTexHash == null ? "" : nextTexHash,
                sourceFormat, children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withChildren(List<WorkbenchNode> nextChildren) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                nextChildren, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withNodeType(WorkbenchNodeType nextType) {
        List<DoorKeyframe> kfs = nextType == WorkbenchNodeType.DOOR && doorKeyframes.isEmpty()
                ? DoorKeyframe.defaultDoorKeyframes()
                : doorKeyframes;
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nextType, doorDurationTicks, kfs, collisionBoxes);
    }

    public WorkbenchNode withDoorDurationTicks(int ticks) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, ticks, doorKeyframes, collisionBoxes);
    }

    public WorkbenchNode withDoorKeyframes(List<DoorKeyframe> nextKeyframes) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, DoorKeyframe.sorted(nextKeyframes), collisionBoxes);
    }

    public WorkbenchNode withCollisionBoxes(List<CollisionBoxEntry> nextBoxes) {
        return new WorkbenchNode(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                children, nodeType, doorDurationTicks, doorKeyframes, nextBoxes);
    }

    public WorkbenchNode duplicateWithNewIds() {
        var dupChildren = new ArrayList<WorkbenchNode>(children.size());
        for (var c : children) dupChildren.add(c.duplicateWithNewIds());
        var dupBoxes = new ArrayList<CollisionBoxEntry>(collisionBoxes.size());
        for (var b : collisionBoxes) dupBoxes.add(b.duplicate());
        return new WorkbenchNode(newId(group ? "grp_" : "mdl_"), name + "_copy", group, visible, false,
                posX, posY, posZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ,
                meshHash, textureHash, sourceFormat, dupChildren, nodeType, doorDurationTicks, doorKeyframes, dupBoxes);
    }

    public void collectAssetHashes(Set<String> out) {
        if (!meshHash.isEmpty() && !meshHash.startsWith("builtin:")) out.add(meshHash);
        if (!textureHash.isEmpty()) out.add(textureHash);
        for (var c : children) c.collectAssetHashes(out);
    }

    public long renderSignature() {
        long h = 17L;
        h = h * 31L + (group ? 1 : 0);
        h = h * 31L + (visible ? 1 : 0);
        h = h * 31L + Float.floatToIntBits(posX);
        h = h * 31L + Float.floatToIntBits(posY);
        h = h * 31L + Float.floatToIntBits(posZ);
        h = h * 31L + Float.floatToIntBits(rotX);
        h = h * 31L + Float.floatToIntBits(rotY);
        h = h * 31L + Float.floatToIntBits(rotZ);
        h = h * 31L + Float.floatToIntBits(scaleX);
        h = h * 31L + Float.floatToIntBits(scaleY);
        h = h * 31L + Float.floatToIntBits(scaleZ);
        h = h * 31L + Float.floatToIntBits(pivotX);
        h = h * 31L + Float.floatToIntBits(pivotY);
        h = h * 31L + Float.floatToIntBits(pivotZ);
        h = h * 31L + meshHash.hashCode();
        h = h * 31L + textureHash.hashCode();
        h = h * 31L + nodeType.ordinal();
        h = h * 31L + doorDurationTicks;
        for (var kf : doorKeyframes) h = h * 31L + kf.signature();
        for (var c : children) h = h * 31L + c.renderSignature();
        return h;
    }

    public CompoundTag writeNbt(int depth) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.putString("name", name);
        tag.putBoolean("grp", group);
        tag.putBoolean("vis", visible);
        if (locked) tag.putBoolean("lck", true);
        tag.putFloat("px", posX); tag.putFloat("py", posY); tag.putFloat("pz", posZ);
        tag.putFloat("rx", rotX); tag.putFloat("ry", rotY); tag.putFloat("rz", rotZ);
        tag.putFloat("sx", scaleX); tag.putFloat("sy", scaleY); tag.putFloat("sz", scaleZ);
        tag.putFloat("vx", pivotX); tag.putFloat("vy", pivotY); tag.putFloat("vz", pivotZ);
        if (!meshHash.isEmpty()) tag.putString("mh", meshHash);
        if (!textureHash.isEmpty()) tag.putString("th", textureHash);
        if (!sourceFormat.isEmpty()) tag.putString("fmt", sourceFormat);
        if (nodeType != WorkbenchNodeType.STATIC) tag.putString("type", nodeType.id());
        if (doorDurationTicks != 20) tag.putInt("dur", doorDurationTicks);
        if (!doorKeyframes.isEmpty()) {
            ListTag kfList = new ListTag();
            for (var kf : doorKeyframes) kfList.add(kf.writeNbt());
            tag.put("kfs", kfList);
        }
        if (!collisionBoxes.isEmpty()) {
            ListTag cbList = new ListTag();
            for (var cb : collisionBoxes) cbList.add(cb.writeNbt());
            tag.put("cbs", cbList);
        }
        if (!children.isEmpty() && depth < MAX_DEPTH) {
            ListTag chList = new ListTag();
            int limit = Math.min(children.size(), MAX_CHILDREN);
            for (int i = 0; i < limit; i++) chList.add(children.get(i).writeNbt(depth + 1));
            tag.put("ch", chList);
        }
        return tag;
    }

    public static WorkbenchNode readNbt(CompoundTag tag, int depth) {
        if (tag == null) return createCube("模型");
        boolean grp = tag.getBoolean("grp");
        boolean vis = !tag.contains("vis") || tag.getBoolean("vis");
        float sx = tag.contains("sx") ? tag.getFloat("sx") : 1f;
        float sy = tag.contains("sy") ? tag.getFloat("sy") : 1f;
        float sz = tag.contains("sz") ? tag.getFloat("sz") : 1f;

        var kfs = new ArrayList<DoorKeyframe>();
        if (tag.contains("kfs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("kfs", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && i < 64; i++) kfs.add(DoorKeyframe.readNbt(list.getCompound(i)));
        }

        var cbs = new ArrayList<CollisionBoxEntry>();
        if (tag.contains("cbs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("cbs", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && i < 64; i++) cbs.add(CollisionBoxEntry.readNbt(list.getCompound(i)));
        }

        var ch = new ArrayList<WorkbenchNode>();
        if (depth < MAX_DEPTH && tag.contains("ch", Tag.TAG_LIST)) {
            ListTag list = tag.getList("ch", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && i < MAX_CHILDREN; i++) ch.add(readNbt(list.getCompound(i), depth + 1));
        }

        return new WorkbenchNode(
                tag.getString("id"),
                tag.getString("name"),
                grp, vis, tag.getBoolean("lck"),
                tag.getFloat("px"), tag.getFloat("py"), tag.getFloat("pz"),
                tag.getFloat("rx"), tag.getFloat("ry"), tag.getFloat("rz"),
                sx, sy, sz,
                tag.getFloat("vx"), tag.getFloat("vy"), tag.getFloat("vz"),
                tag.getString("mh"),
                tag.getString("th"),
                tag.getString("fmt"),
                ch,
                WorkbenchNodeType.fromId(tag.getString("type")),
                tag.contains("dur") ? tag.getInt("dur") : 20,
                kfs, cbs);
    }

    public void writeBuf(FriendlyByteBuf buf, int depth) {
        buf.writeUtf(id, 48);
        buf.writeUtf(name, 128);
        buf.writeBoolean(group);
        buf.writeBoolean(visible);
        buf.writeBoolean(locked);
        buf.writeFloat(posX); buf.writeFloat(posY); buf.writeFloat(posZ);
        buf.writeFloat(rotX); buf.writeFloat(rotY); buf.writeFloat(rotZ);
        buf.writeFloat(scaleX); buf.writeFloat(scaleY); buf.writeFloat(scaleZ);
        buf.writeFloat(pivotX); buf.writeFloat(pivotY); buf.writeFloat(pivotZ);
        buf.writeUtf(meshHash, 80);
        buf.writeUtf(textureHash, 80);
        buf.writeUtf(sourceFormat, 24);
        buf.writeUtf(nodeType.id(), 24);
        buf.writeVarInt(doorDurationTicks);
        buf.writeVarInt(doorKeyframes.size());
        for (var kf : doorKeyframes) kf.writeBuf(buf);
        buf.writeVarInt(collisionBoxes.size());
        for (var cb : collisionBoxes) cb.writeBuf(buf);
        int chCount = depth < MAX_DEPTH ? Math.min(children.size(), MAX_CHILDREN) : 0;
        buf.writeVarInt(chCount);
        for (int i = 0; i < chCount; i++) children.get(i).writeBuf(buf, depth + 1);
    }

    public static WorkbenchNode readBuf(FriendlyByteBuf buf, int depth) {
        String id = buf.readUtf(48);
        String name = buf.readUtf(128);
        boolean grp = buf.readBoolean();
        boolean vis = buf.readBoolean();
        boolean lck = buf.readBoolean();
        float px = buf.readFloat(), py = buf.readFloat(), pz = buf.readFloat();
        float rx = buf.readFloat(), ry = buf.readFloat(), rz = buf.readFloat();
        float sx = buf.readFloat(), sy = buf.readFloat(), sz = buf.readFloat();
        float vx = buf.readFloat(), vy = buf.readFloat(), vz = buf.readFloat();
        String mh = buf.readUtf(80);
        String th = buf.readUtf(80);
        String fmt = buf.readUtf(24);
        WorkbenchNodeType type = WorkbenchNodeType.fromId(buf.readUtf(24));
        int dur = buf.readVarInt();
        int kfCount = Math.min(64, Math.max(0, buf.readVarInt()));
        var kfs = new ArrayList<DoorKeyframe>(kfCount);
        for (int i = 0; i < kfCount; i++) kfs.add(DoorKeyframe.readBuf(buf));
        int cbCount = Math.min(64, Math.max(0, buf.readVarInt()));
        var cbs = new ArrayList<CollisionBoxEntry>(cbCount);
        for (int i = 0; i < cbCount; i++) cbs.add(CollisionBoxEntry.readBuf(buf));
        int chCount = Math.min(MAX_CHILDREN, Math.max(0, buf.readVarInt()));
        var ch = new ArrayList<WorkbenchNode>(chCount);
        for (int i = 0; i < chCount; i++) {
            if (depth < MAX_DEPTH) ch.add(readBuf(buf, depth + 1));
            else readBuf(buf, depth + 1); // drain safely
        }
        return new WorkbenchNode(id, name, grp, vis, lck, px, py, pz, rx, ry, rz, sx, sy, sz, vx, vy, vz,
                mh, th, fmt, ch, type, dur, kfs, cbs);
    }

    private static float clamp(float v, float min, float max) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(min, Math.min(max, v));
    }

    private static float clampScale(float v) {
        if (!Float.isFinite(v)) return 1f;
        if (Math.abs(v) < 0.001f) return v < 0 ? -0.001f : 0.001f;
        return Math.max(-MAX_SCALE, Math.min(MAX_SCALE, v));
    }

    private static String newId(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }
}
