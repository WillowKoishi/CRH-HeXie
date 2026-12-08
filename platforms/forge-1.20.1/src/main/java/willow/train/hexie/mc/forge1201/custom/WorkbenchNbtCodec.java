package willow.train.hexie.mc.forge1201.custom;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Save-compatible MC 1.21.1 NBT &amp; network codecs for `:core` {@link SceneConfig},
 * {@link Node}, {@link Keyframe}, and {@link CollisionBox}, matching {@code H:\hexie} verbatim.
 */
public final class WorkbenchNbtCodec {
    private WorkbenchNbtCodec() {}

    public static void writeScene(CompoundTag tag, SceneConfig cfg) {
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        tag.putInt("wb_ver", c.version());
        ListTag list = new ListTag();
        int limit = Math.min(c.roots().size(), SceneConfig.MAX_ROOTS);
        for (int i = 0; i < limit; i++) list.add(writeNode(c.roots().get(i), 0));
        tag.put("wb_roots", list);
    }

    public static SceneConfig readScene(CompoundTag tag) {
        if (tag == null || !tag.contains("wb_roots", Tag.TAG_LIST)) return SceneConfig.EMPTY;
        int ver = tag.contains("wb_ver") ? tag.getInt("wb_ver") : SceneConfig.CURRENT_VERSION;
        ListTag list = tag.getList("wb_roots", Tag.TAG_COMPOUND);
        List<Node> roots = new ArrayList<>(list.size());
        for (int i = 0; i < list.size() && i < SceneConfig.MAX_ROOTS; i++) {
            roots.add(readNode(list.getCompound(i), 0));
        }
        return new SceneConfig(roots, ver);
    }

    public static CompoundTag writeNode(Node n, int depth) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", n.id());
        tag.putString("name", n.name());
        tag.putBoolean("grp", n.group());
        tag.putBoolean("vis", n.visible());
        if (n.locked()) tag.putBoolean("lck", true);
        tag.putFloat("px", n.posX()); tag.putFloat("py", n.posY()); tag.putFloat("pz", n.posZ());
        tag.putFloat("rx", n.rotX()); tag.putFloat("ry", n.rotY()); tag.putFloat("rz", n.rotZ());
        tag.putFloat("sx", n.scaleX()); tag.putFloat("sy", n.scaleY()); tag.putFloat("sz", n.scaleZ());
        tag.putFloat("vx", n.pivotX()); tag.putFloat("vy", n.pivotY()); tag.putFloat("vz", n.pivotZ());
        if (!n.meshHash().isEmpty()) tag.putString("mh", n.meshHash());
        if (!n.textureHash().isEmpty()) tag.putString("th", n.textureHash());
        if (!n.sourceFormat().isEmpty()) tag.putString("fmt", n.sourceFormat());
        if (n.nodeType() != NodeType.STATIC) tag.putString("type", n.nodeType().id());
        if (n.doorDurationTicks() != 20) tag.putInt("dur", n.doorDurationTicks());
        if (!n.doorKeyframes().isEmpty()) {
            ListTag kfList = new ListTag();
            for (Keyframe kf : n.doorKeyframes()) kfList.add(writeKeyframe(kf));
            tag.put("kfs", kfList);
        }
        if (!n.collisionBoxes().isEmpty()) {
            ListTag cbList = new ListTag();
            for (CollisionBox cb : n.collisionBoxes()) cbList.add(writeBox(cb));
            tag.put("cbs", cbList);
        }
        if (!n.children().isEmpty() && depth < Node.MAX_DEPTH) {
            ListTag chList = new ListTag();
            int limit = Math.min(n.children().size(), Node.MAX_CHILDREN);
            for (int i = 0; i < limit; i++) chList.add(writeNode(n.children().get(i), depth + 1));
            tag.put("ch", chList);
        }
        return tag;
    }

    public static Node readNode(CompoundTag tag, int depth) {
        if (tag == null) return Node.createCube("模型");
        boolean grp = tag.getBoolean("grp");
        boolean vis = !tag.contains("vis") || tag.getBoolean("vis");
        float sx = tag.contains("sx") ? tag.getFloat("sx") : 1f;
        float sy = tag.contains("sy") ? tag.getFloat("sy") : 1f;
        float sz = tag.contains("sz") ? tag.getFloat("sz") : 1f;

        List<Keyframe> kfs = new ArrayList<>();
        if (tag.contains("kfs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("kfs", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && i < 64; i++) kfs.add(readKeyframe(list.getCompound(i)));
        }
        List<CollisionBox> cbs = new ArrayList<>();
        if (tag.contains("cbs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("cbs", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && i < 64; i++) cbs.add(readBox(list.getCompound(i)));
        }
        List<Node> ch = new ArrayList<>();
        if (depth < Node.MAX_DEPTH && tag.contains("ch", Tag.TAG_LIST)) {
            ListTag list = tag.getList("ch", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && i < Node.MAX_CHILDREN; i++) ch.add(readNode(list.getCompound(i), depth + 1));
        }

        return new Node(
                tag.getString("id"), tag.getString("name"), grp, vis, tag.getBoolean("lck"),
                tag.getFloat("px"), tag.getFloat("py"), tag.getFloat("pz"),
                tag.getFloat("rx"), tag.getFloat("ry"), tag.getFloat("rz"),
                sx, sy, sz,
                tag.getFloat("vx"), tag.getFloat("vy"), tag.getFloat("vz"),
                tag.getString("mh"), tag.getString("th"), tag.getString("fmt"),
                ch, NodeType.fromId(tag.getString("type")),
                tag.contains("dur") ? tag.getInt("dur") : 20, kfs, cbs);
    }

    private static CompoundTag writeKeyframe(Keyframe kf) {
        CompoundTag t = new CompoundTag();
        t.putFloat("t", kf.time());
        t.putFloat("px", kf.posX()); t.putFloat("py", kf.posY()); t.putFloat("pz", kf.posZ());
        t.putFloat("rx", kf.rotX()); t.putFloat("ry", kf.rotY()); t.putFloat("rz", kf.rotZ());
        return t;
    }

    private static Keyframe readKeyframe(CompoundTag t) {
        if (t == null) return new Keyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f);
        return new Keyframe(t.getFloat("t"), t.getFloat("px"), t.getFloat("py"), t.getFloat("pz"),
                t.getFloat("rx"), t.getFloat("ry"), t.getFloat("rz"));
    }

    private static CompoundTag writeBox(CollisionBox cb) {
        CompoundTag t = new CompoundTag();
        t.putString("id", cb.id());
        t.putString("name", cb.name());
        t.putFloat("x0", cb.minX()); t.putFloat("y0", cb.minY()); t.putFloat("z0", cb.minZ());
        t.putFloat("x1", cb.maxX()); t.putFloat("y1", cb.maxY()); t.putFloat("z1", cb.maxZ());
        t.putBoolean("en", cb.enabled());
        return t;
    }

    private static CollisionBox readBox(CompoundTag t) {
        if (t == null) return CollisionBox.createDefault("碰撞箱");
        return new CollisionBox(t.getString("id"), t.getString("name"),
                t.getFloat("x0"), t.getFloat("y0"), t.getFloat("z0"),
                t.getFloat("x1"), t.getFloat("y1"), t.getFloat("z1"),
                !t.contains("en") || t.getBoolean("en"));
    }

    public static void writeSceneBuf(FriendlyByteBuf buf, SceneConfig cfg) {
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        buf.writeVarInt(c.version());
        int limit = Math.min(c.roots().size(), SceneConfig.MAX_ROOTS);
        buf.writeVarInt(limit);
        for (int i = 0; i < limit; i++) writeNodeBuf(buf, c.roots().get(i), 0);
    }

    public static SceneConfig readSceneBuf(FriendlyByteBuf buf) {
        int ver = buf.readVarInt();
        int count = Math.min(SceneConfig.MAX_ROOTS, Math.max(0, buf.readVarInt()));
        List<Node> roots = new ArrayList<>(count);
        for (int i = 0; i < count; i++) roots.add(readNodeBuf(buf, 0));
        return new SceneConfig(roots, ver);
    }

    private static void writeNodeBuf(FriendlyByteBuf buf, Node n, int depth) {
        buf.writeUtf(n.id(), 48);
        buf.writeUtf(n.name(), 128);
        buf.writeBoolean(n.group());
        buf.writeBoolean(n.visible());
        buf.writeBoolean(n.locked());
        buf.writeFloat(n.posX()); buf.writeFloat(n.posY()); buf.writeFloat(n.posZ());
        buf.writeFloat(n.rotX()); buf.writeFloat(n.rotY()); buf.writeFloat(n.rotZ());
        buf.writeFloat(n.scaleX()); buf.writeFloat(n.scaleY()); buf.writeFloat(n.scaleZ());
        buf.writeFloat(n.pivotX()); buf.writeFloat(n.pivotY()); buf.writeFloat(n.pivotZ());
        buf.writeUtf(n.meshHash(), 80);
        buf.writeUtf(n.textureHash(), 80);
        buf.writeUtf(n.sourceFormat(), 24);
        buf.writeUtf(n.nodeType().id(), 24);
        buf.writeVarInt(n.doorDurationTicks());
        buf.writeVarInt(n.doorKeyframes().size());
        for (Keyframe kf : n.doorKeyframes()) {
            buf.writeFloat(kf.time());
            buf.writeFloat(kf.posX()); buf.writeFloat(kf.posY()); buf.writeFloat(kf.posZ());
            buf.writeFloat(kf.rotX()); buf.writeFloat(kf.rotY()); buf.writeFloat(kf.rotZ());
        }
        buf.writeVarInt(n.collisionBoxes().size());
        for (CollisionBox cb : n.collisionBoxes()) {
            buf.writeUtf(cb.id(), 48);
            buf.writeUtf(cb.name(), 96);
            buf.writeFloat(cb.minX()); buf.writeFloat(cb.minY()); buf.writeFloat(cb.minZ());
            buf.writeFloat(cb.maxX()); buf.writeFloat(cb.maxY()); buf.writeFloat(cb.maxZ());
            buf.writeBoolean(cb.enabled());
        }
        int chCount = depth < Node.MAX_DEPTH ? Math.min(n.children().size(), Node.MAX_CHILDREN) : 0;
        buf.writeVarInt(chCount);
        for (int i = 0; i < chCount; i++) writeNodeBuf(buf, n.children().get(i), depth + 1);
    }

    private static Node readNodeBuf(FriendlyByteBuf buf, int depth) {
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
        NodeType type = NodeType.fromId(buf.readUtf(24));
        int dur = buf.readVarInt();
        int kfCount = Math.min(64, Math.max(0, buf.readVarInt()));
        List<Keyframe> kfs = new ArrayList<>(kfCount);
        for (int i = 0; i < kfCount; i++) {
            kfs.add(new Keyframe(buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat()));
        }
        int cbCount = Math.min(64, Math.max(0, buf.readVarInt()));
        List<CollisionBox> cbs = new ArrayList<>(cbCount);
        for (int i = 0; i < cbCount; i++) {
            cbs.add(new CollisionBox(buf.readUtf(48), buf.readUtf(96),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readBoolean()));
        }
        int chCount = Math.min(Node.MAX_CHILDREN, Math.max(0, buf.readVarInt()));
        List<Node> ch = new ArrayList<>(chCount);
        for (int i = 0; i < chCount; i++) {
            if (depth < Node.MAX_DEPTH) ch.add(readNodeBuf(buf, depth + 1));
            else readNodeBuf(buf, depth + 1);
        }
        return new Node(id, name, grp, vis, lck, px, py, pz, rx, ry, rz, sx, sy, sz, vx, vy, vz,
                mh, th, fmt, ch, type, dur, kfs, cbs);
    }
}
