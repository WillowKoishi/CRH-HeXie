package willow.train.hexie.mc.forge1201.custom;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.workbench.WorkbenchModels;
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
    public static final String KEY_GZIP = "wb_gz";

    private WorkbenchNbtCodec() {}

    public static void writeScene(CompoundTag tag, SceneConfig cfg) {
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        if (CustomBinaryCodec.shouldUseCompactWorkbenchNbt(c)) {
            writeSceneCompact(tag, c);
            return;
        }
        tag.remove(KEY_GZIP);
        tag.putInt("wb_ver", c.version());
        ListTag list = new ListTag();
        int limit = c.roots().size();
        for (int i = 0; i < limit; i++) list.add(writeNode(c.roots().get(i), 0));
        tag.put("wb_roots", list);
    }

    public static void writeSceneCompact(CompoundTag tag, SceneConfig cfg) {
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        tag.putInt("wb_ver", c.version());
        if (c.isEmpty()) {
            tag.remove(KEY_GZIP);
            tag.put("wb_roots", new ListTag());
            return;
        }
        tag.remove("wb_roots");
        tag.putByteArray(KEY_GZIP, CustomBinaryCodec.encodeWorkbenchGzip(c));
    }

    public static SceneConfig readScene(CompoundTag tag) {
        if (tag == null) return SceneConfig.EMPTY;
        if (tag.contains(KEY_GZIP, Tag.TAG_BYTE_ARRAY)) {
            byte[] gz = tag.getByteArray(KEY_GZIP);
            if (gz.length > 0) {
                return CustomBinaryCodec.decodeWorkbenchGzip(gz);
            }
        }
        if (!tag.contains("wb_roots", Tag.TAG_LIST)) return SceneConfig.EMPTY;
        int ver = tag.contains("wb_ver") ? tag.getInt("wb_ver") : SceneConfig.CURRENT_VERSION;
        ListTag list = tag.getList("wb_roots", Tag.TAG_COMPOUND);
        List<Node> roots = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            roots.add(readNode(list.getCompound(i), 0));
        }
        return new SceneConfig(roots, ver);
    }

    public static CompoundTag writeNode(Node n, int depth) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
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
        if (n.nodeType() != NodeType.STATIC) {
            tag.putString("type", n.nodeType().id());
            if (n.nodeType() == NodeType.DOOR) {
                WorkbenchModels.DoorPreset dp = n.doorPreset();
                if (dp != null) {
                    tag.putString("dm", dp.motionType().id());
                    tag.putString("dd", dp.moveDirection().id());
                    tag.putString("do", dp.outwardDirection().id());
                }
            } else if (n.nodeType() == NodeType.COUPLER && n.couplerSpec() != null) {
                tag.put("cp", writeCouplerSpec(n.couplerSpec()));
            }
        }
        if (n.renderLayer() != WorkbenchModels.RenderLayer.AUTO) {
            tag.putString("rl", n.renderLayer().id());
        }
        if (Math.abs(n.glassOpacity() - Node.DEFAULT_GLASS_OPACITY) > 1e-4f) {
            tag.putFloat("ga", n.glassOpacity());
        }
        if (n.lampSpec() != null && n.lampSpec().isEnabled()) {
            tag.putString("lm", n.lampSpec().mode().id());
            tag.putFloat("li", n.lampSpec().intensity());
        }
        if (n.doorDurationTicks() != 20) tag.putInt("dur", n.doorDurationTicks());
        if (!n.doorKeyframes().isEmpty()) {
            ListTag kfList = new ListTag();
            int kfLimit = n.doorKeyframes().size();
            for (int i = 0; i < kfLimit; i++) kfList.add(writeKeyframe(n.doorKeyframes().get(i)));
            tag.put("kfs", kfList);
        }
        if (!n.collisionBoxes().isEmpty()) {
            ListTag cbList = new ListTag();
            int cbLimit = n.collisionBoxes().size();
            for (int i = 0; i < cbLimit; i++) cbList.add(writeBox(n.collisionBoxes().get(i)));
            tag.put("cbs", cbList);
        }
        if (!n.doorInteractBoxes().isEmpty()) {
            ListTag dibList = new ListTag();
            int dibLimit = n.doorInteractBoxes().size();
            for (int i = 0; i < dibLimit; i++) dibList.add(writeBox(n.doorInteractBoxes().get(i)));
            tag.put("dibs", dibList);
        }
        if (!n.children().isEmpty() && depth < Node.MAX_DEPTH) {
            ListTag chList = new ListTag();
            int limit = n.children().size();
            for (int i = 0; i < limit; i++) chList.add(writeNode(n.children().get(i), depth + 1));
            tag.put("ch", chList);
        }
        return tag;
    }

    public static Node readNode(CompoundTag tag, int depth) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        if (tag == null) return Node.createCube("模型");
        boolean grp = tag.getBoolean("grp");
        boolean vis = !tag.contains("vis") || tag.getBoolean("vis");
        float sx = tag.contains("sx") ? tag.getFloat("sx") : 1f;
        float sy = tag.contains("sy") ? tag.getFloat("sy") : 1f;
        float sz = tag.contains("sz") ? tag.getFloat("sz") : 1f;

        List<Keyframe> kfs = new ArrayList<>();
        if (tag.contains("kfs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("kfs", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) kfs.add(readKeyframe(list.getCompound(i)));
        }
        List<CollisionBox> cbs = new ArrayList<>();
        if (tag.contains("cbs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("cbs", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) cbs.add(readBox(list.getCompound(i)));
        }
        List<CollisionBox> dibs = new ArrayList<>();
        if (tag.contains("dibs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("dibs", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) dibs.add(readBox(list.getCompound(i)));
        }
        List<Node> ch = new ArrayList<>();
        if (tag.contains("ch", Tag.TAG_LIST)) {
            ListTag list = tag.getList("ch", Tag.TAG_COMPOUND);
            if (!list.isEmpty()) {
                if (depth >= Node.MAX_DEPTH) {
                    throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
                }
                for (int i = 0; i < list.size(); i++) {
                    ch.add(readNode(list.getCompound(i), depth + 1));
                }
            }
        }

        NodeType nodeType = NodeType.fromId(tag.getString("type"));
        WorkbenchModels.DoorPreset doorPreset = null;
        if (nodeType == NodeType.DOOR && tag.contains("dm", Tag.TAG_STRING)) {
            WorkbenchModels.DoorMotionType mt = WorkbenchModels.DoorMotionType.fromId(tag.getString("dm"));
            WorkbenchModels.DoorDirection mv = WorkbenchModels.DoorDirection.fromId(
                    tag.getString("dd"),
                    mt == WorkbenchModels.DoorMotionType.FOLDING
                            ? WorkbenchModels.DoorDirection.POS_Y
                            : WorkbenchModels.DoorDirection.POS_X);
            WorkbenchModels.DoorDirection out = WorkbenchModels.DoorDirection.fromId(
                    tag.getString("do"), mv.defaultOutwardForSlide());
            doorPreset = new WorkbenchModels.DoorPreset(mt, mv, out);
        }

        WorkbenchModels.RenderLayer renderLayer = tag.contains("rl", Tag.TAG_STRING)
                ? WorkbenchModels.RenderLayer.fromId(tag.getString("rl"))
                : WorkbenchModels.RenderLayer.AUTO;
        float glassOpacity = tag.contains("ga") ? tag.getFloat("ga") : Node.DEFAULT_GLASS_OPACITY;
        WorkbenchModels.LampSpec lampSpec = tag.contains("lm", Tag.TAG_STRING)
                ? new WorkbenchModels.LampSpec(
                        WorkbenchModels.LampMode.fromId(tag.getString("lm")),
                        tag.contains("li") ? tag.getFloat("li") : WorkbenchModels.LampSpec.DEFAULT_INTENSITY)
                : WorkbenchModels.LampSpec.NONE;
        WorkbenchModels.CouplerSpec couplerSpec = null;
        if (nodeType == NodeType.COUPLER) {
            couplerSpec = tag.contains("cp", Tag.TAG_COMPOUND)
                    ? readCouplerSpec(tag.getCompound("cp"))
                    : WorkbenchModels.CouplerSpec.DEFAULT;
        }

        return new Node(
                tag.getString("id"), tag.getString("name"), grp, vis, tag.getBoolean("lck"),
                tag.getFloat("px"), tag.getFloat("py"), tag.getFloat("pz"),
                tag.getFloat("rx"), tag.getFloat("ry"), tag.getFloat("rz"),
                sx, sy, sz,
                tag.getFloat("vx"), tag.getFloat("vy"), tag.getFloat("vz"),
                tag.getString("mh"), tag.getString("th"), tag.getString("fmt"),
                ch, nodeType,
                tag.contains("dur") ? tag.getInt("dur") : 20, kfs, cbs, dibs,
                WorkbenchModels.AnchorTag.NONE, doorPreset, renderLayer, couplerSpec, lampSpec, glassOpacity);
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

    private static CompoundTag writeCouplerSpec(WorkbenchModels.CouplerSpec cs) {
        CompoundTag t = new CompoundTag();
        t.putString("id", cs.couplerModelId());
        t.putString("f", cs.facing().name());
        t.putFloat("px", cs.pivotX()); t.putFloat("py", cs.pivotY()); t.putFloat("pz", cs.pivotZ());
        t.putFloat("cx", cs.contactX()); t.putFloat("cy", cs.contactY()); t.putFloat("cz", cs.contactZ());
        t.putFloat("ext", cs.maxExtension());
        return t;
    }

    private static WorkbenchModels.CouplerSpec readCouplerSpec(CompoundTag t) {
        if (t == null) return WorkbenchModels.CouplerSpec.DEFAULT;
        Face facing = parseHorizontalFace(t.getString("f"));
        return new WorkbenchModels.CouplerSpec(
                t.getString("id"), facing,
                t.contains("px") ? t.getFloat("px") : 0f,
                t.contains("py") ? t.getFloat("py") : 0.5f,
                t.contains("pz") ? t.getFloat("pz") : 0f,
                t.contains("cx") ? t.getFloat("cx") : 0f,
                t.contains("cy") ? t.getFloat("cy") : 0.5f,
                t.contains("cz") ? t.getFloat("cz") : -0.75f,
                t.contains("ext") ? t.getFloat("ext") : WorkbenchModels.CouplerSpec.DEFAULT_MAX_EXTENSION);
    }

    private static Face parseHorizontalFace(String raw) {
        if (raw == null || raw.isEmpty()) return Face.NORTH;
        for (Face f : Face.values()) {
            if (f.name().equalsIgnoreCase(raw)) {
                return WorkbenchModels.AnchorTag.normalizeHorizontal(f);
            }
        }
        return Face.NORTH;
    }

    // Keep the original FriendlyByteBuf VarInt + UTF-8 layout without fixed character limits.
    private static void writeString(FriendlyByteBuf buf, String text) {
        buf.writeByteArray(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String readString(FriendlyByteBuf buf) {
        return new String(buf.readByteArray(buf.readableBytes()), java.nio.charset.StandardCharsets.UTF_8);
    }

    public static void writeSceneBuf(FriendlyByteBuf buf, SceneConfig cfg) {
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        int wireVer = c.version();
        if (hasAnyDoorPreset(c.roots(), 0) || hasAnyDoorInteractBoxes(c.roots(), 0)) {
            wireVer = Math.max(2, wireVer);
        }
        if (hasAnyRenderLayer(c.roots(), 0)) {
            wireVer = Math.max(3, wireVer);
        }
        if (hasAnyV5Features(c.roots(), 0)) {
            wireVer = Math.max(4, wireVer);
        }
        buf.writeVarInt(wireVer);
        int limit = c.roots().size();
        buf.writeVarInt(limit);
        for (int i = 0; i < limit; i++) writeNodeBuf(buf, c.roots().get(i), 0, wireVer);
    }

    public static SceneConfig readSceneBuf(FriendlyByteBuf buf) {
        int wireVer = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > buf.readableBytes() / 48) {
            throw new IllegalArgumentException("Invalid workbench root count: " + count);
        }
        List<Node> roots = count == 0 ? List.of() : new ArrayList<>(Math.min(count, 64));
        for (int i = 0; i < count; i++) roots.add(readNodeBuf(buf, 0, wireVer));
        return new SceneConfig(roots, wireVer <= 4 ? SceneConfig.CURRENT_VERSION : wireVer);
    }

    private static boolean hasAnyDoorPreset(List<Node> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > Node.MAX_DEPTH) return false;
        for (Node n : nodes) {
            if (n.nodeType() == NodeType.DOOR && n.doorPreset() != null) return true;
            if (hasAnyDoorPreset(n.children(), depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAnyDoorInteractBoxes(List<Node> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > Node.MAX_DEPTH) return false;
        for (Node n : nodes) {
            if (!n.doorInteractBoxes().isEmpty()) return true;
            if (hasAnyDoorInteractBoxes(n.children(), depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAnyRenderLayer(List<Node> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > Node.MAX_DEPTH) return false;
        for (Node n : nodes) {
            if (n.renderLayer() != WorkbenchModels.RenderLayer.AUTO) return true;
            if (hasAnyRenderLayer(n.children(), depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAnyV5Features(List<Node> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > Node.MAX_DEPTH) return false;
        for (Node n : nodes) {
            if (n.nodeType() == NodeType.COUPLER) return true;
            if (n.lampSpec() != null && n.lampSpec().isEnabled()) return true;
            if (Math.abs(n.glassOpacity() - Node.DEFAULT_GLASS_OPACITY) > 1e-4f) return true;
            if (hasAnyV5Features(n.children(), depth + 1)) return true;
        }
        return false;
    }

    private static void writeNodeBuf(FriendlyByteBuf buf, Node n, int depth, int wireVer) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        writeString(buf, n.id());
        writeString(buf, n.name());
        buf.writeBoolean(n.group());
        buf.writeBoolean(n.visible());
        buf.writeBoolean(n.locked());
        buf.writeFloat(n.posX()); buf.writeFloat(n.posY()); buf.writeFloat(n.posZ());
        buf.writeFloat(n.rotX()); buf.writeFloat(n.rotY()); buf.writeFloat(n.rotZ());
        buf.writeFloat(n.scaleX()); buf.writeFloat(n.scaleY()); buf.writeFloat(n.scaleZ());
        buf.writeFloat(n.pivotX()); buf.writeFloat(n.pivotY()); buf.writeFloat(n.pivotZ());
        writeString(buf, n.meshHash());
        writeString(buf, n.textureHash());
        writeString(buf, n.sourceFormat());
        writeString(buf, n.nodeType().id());
        buf.writeVarInt(n.doorDurationTicks());
        int kfLim = n.doorKeyframes().size();
        buf.writeVarInt(kfLim);
        for (int i = 0; i < kfLim; i++) {
            Keyframe kf = n.doorKeyframes().get(i);
            buf.writeFloat(kf.time());
            buf.writeFloat(kf.posX()); buf.writeFloat(kf.posY()); buf.writeFloat(kf.posZ());
            buf.writeFloat(kf.rotX()); buf.writeFloat(kf.rotY()); buf.writeFloat(kf.rotZ());
        }
        int cbLim = n.collisionBoxes().size();
        buf.writeVarInt(cbLim);
        for (int i = 0; i < cbLim; i++) {
            CollisionBox cb = n.collisionBoxes().get(i);
            writeString(buf, cb.id());
            writeString(buf, cb.name());
            buf.writeFloat(cb.minX()); buf.writeFloat(cb.minY()); buf.writeFloat(cb.minZ());
            buf.writeFloat(cb.maxX()); buf.writeFloat(cb.maxY()); buf.writeFloat(cb.maxZ());
            buf.writeBoolean(cb.enabled());
        }
        if (wireVer >= 2) {
            int dibLim = n.doorInteractBoxes().size();
            buf.writeVarInt(dibLim);
            for (int i = 0; i < dibLim; i++) {
                CollisionBox cb = n.doorInteractBoxes().get(i);
                writeString(buf, cb.id());
                writeString(buf, cb.name());
                buf.writeFloat(cb.minX()); buf.writeFloat(cb.minY()); buf.writeFloat(cb.minZ());
                buf.writeFloat(cb.maxX()); buf.writeFloat(cb.maxY()); buf.writeFloat(cb.maxZ());
                buf.writeBoolean(cb.enabled());
            }
            WorkbenchModels.DoorPreset dp = n.nodeType() == NodeType.DOOR ? n.doorPreset() : null;
            if (dp != null) {
                buf.writeBoolean(true);
                buf.writeByte(dp.motionType().ordinal());
                buf.writeByte(dp.moveDirection().ordinal());
                buf.writeByte(dp.outwardDirection().ordinal());
            } else {
                buf.writeBoolean(false);
            }
        }
        if (wireVer >= 3) {
            buf.writeByte(n.renderLayer().ordinal());
        }
        if (wireVer >= 4) {
            buf.writeFloat(n.glassOpacity());
            WorkbenchModels.LampSpec ls = n.lampSpec() != null ? n.lampSpec() : WorkbenchModels.LampSpec.NONE;
            buf.writeByte(ls.mode().ordinal());
            buf.writeFloat(ls.intensity());
            WorkbenchModels.CouplerSpec cs = n.nodeType() == NodeType.COUPLER ? n.couplerSpec() : null;
            if (cs != null) {
                buf.writeBoolean(true);
                writeString(buf, cs.couplerModelId());
                buf.writeByte(cs.facing().ordinal());
                buf.writeFloat(cs.pivotX()); buf.writeFloat(cs.pivotY()); buf.writeFloat(cs.pivotZ());
                buf.writeFloat(cs.contactX()); buf.writeFloat(cs.contactY()); buf.writeFloat(cs.contactZ());
                buf.writeFloat(cs.maxExtension());
            } else {
                buf.writeBoolean(false);
            }
        }
        int chCount = depth < Node.MAX_DEPTH ? n.children().size() : 0;
        buf.writeVarInt(chCount);
        for (int i = 0; i < chCount; i++) writeNodeBuf(buf, n.children().get(i), depth + 1, wireVer);
    }

    private static Node readNodeBuf(FriendlyByteBuf buf, int depth, int wireVer) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        String id = readString(buf);
        String name = readString(buf);
        boolean grp = buf.readBoolean();
        boolean vis = buf.readBoolean();
        boolean lck = buf.readBoolean();
        float px = buf.readFloat(), py = buf.readFloat(), pz = buf.readFloat();
        float rx = buf.readFloat(), ry = buf.readFloat(), rz = buf.readFloat();
        float sx = buf.readFloat(), sy = buf.readFloat(), sz = buf.readFloat();
        float vx = buf.readFloat(), vy = buf.readFloat(), vz = buf.readFloat();
        String mh = readString(buf);
        String th = readString(buf);
        String fmt = readString(buf);
        NodeType type = NodeType.fromId(readString(buf));
        int dur = buf.readVarInt();
        int kfCount = buf.readVarInt();
        if (kfCount < 0 || kfCount > buf.readableBytes() / 28) {
            throw new IllegalArgumentException("Invalid workbench keyframe count: " + kfCount);
        }
        List<Keyframe> kfs = kfCount == 0 ? List.of() : new ArrayList<>(Math.min(kfCount, 64));
        for (int i = 0; i < kfCount; i++) {
            kfs.add(new Keyframe(buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat()));
        }
        int cbCount = buf.readVarInt();
        if (cbCount < 0 || cbCount > buf.readableBytes() / 27) {
            throw new IllegalArgumentException("Invalid workbench collision box count: " + cbCount);
        }
        List<CollisionBox> cbs = cbCount == 0 ? List.of() : new ArrayList<>(Math.min(cbCount, 64));
        for (int i = 0; i < cbCount; i++) {
            cbs.add(new CollisionBox(readString(buf), readString(buf),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readBoolean()));
        }
        List<CollisionBox> dibs = List.of();
        WorkbenchModels.DoorPreset doorPreset = null;
        if (wireVer >= 2) {
            int dibCount = buf.readVarInt();
            if (dibCount < 0 || dibCount > buf.readableBytes() / 27) {
                throw new IllegalArgumentException("Invalid workbench door interact box count: " + dibCount);
            }
            dibs = dibCount == 0 ? List.of() : new ArrayList<>(Math.min(dibCount, 64));
            for (int i = 0; i < dibCount; i++) {
                dibs.add(new CollisionBox(readString(buf), readString(buf),
                        buf.readFloat(), buf.readFloat(), buf.readFloat(),
                        buf.readFloat(), buf.readFloat(), buf.readFloat(),
                        buf.readBoolean()));
            }
            if (buf.readBoolean()) {
                WorkbenchModels.DoorMotionType mt = readEnumBuf(
                        buf, WorkbenchModels.DoorMotionType.values(), "DoorMotionType");
                WorkbenchModels.DoorDirection mv = readEnumBuf(
                        buf, WorkbenchModels.DoorDirection.values(), "DoorDirection");
                WorkbenchModels.DoorDirection out = readEnumBuf(
                        buf, WorkbenchModels.DoorDirection.values(), "DoorDirection");
                if (type == NodeType.DOOR) {
                    doorPreset = new WorkbenchModels.DoorPreset(mt, mv, out);
                }
            }
        }
        WorkbenchModels.RenderLayer renderLayer = WorkbenchModels.RenderLayer.AUTO;
        if (wireVer >= 3) {
            renderLayer = readEnumBuf(buf, WorkbenchModels.RenderLayer.values(), "RenderLayer");
        }
        float glassOpacity = Node.DEFAULT_GLASS_OPACITY;
        WorkbenchModels.LampSpec lampSpec = WorkbenchModels.LampSpec.NONE;
        WorkbenchModels.CouplerSpec couplerSpec = null;
        if (wireVer >= 4) {
            glassOpacity = buf.readFloat();
            WorkbenchModels.LampMode lm = readEnumBuf(buf, WorkbenchModels.LampMode.values(), "LampMode");
            float lampIntensity = buf.readFloat();
            lampSpec = new WorkbenchModels.LampSpec(lm, lampIntensity);
            if (buf.readBoolean()) {
                String modelId = readString(buf);
                Face facing = readEnumBuf(buf, Face.values(), "Face");
                float cpx = buf.readFloat(), cpy = buf.readFloat(), cpz = buf.readFloat();
                float ccx = buf.readFloat(), ccy = buf.readFloat(), ccz = buf.readFloat();
                float maxExt = buf.readFloat();
                if (type == NodeType.COUPLER) {
                    couplerSpec = new WorkbenchModels.CouplerSpec(modelId, facing, cpx, cpy, cpz, ccx, ccy, ccz, maxExt);
                }
            }
        }
        int chCount = buf.readVarInt();
        if (chCount < 0 || chCount > buf.readableBytes() / 48) {
            throw new IllegalArgumentException("Invalid workbench child count: " + chCount);
        }
        if (depth >= Node.MAX_DEPTH && chCount > 0) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        List<Node> ch = chCount == 0 ? List.of() : new ArrayList<>(Math.min(chCount, 64));
        for (int i = 0; i < chCount; i++) {
            ch.add(readNodeBuf(buf, depth + 1, wireVer));
        }
        return new Node(id, name, grp, vis, lck, px, py, pz, rx, ry, rz, sx, sy, sz, vx, vy, vz,
                mh, th, fmt, ch, type, dur, kfs, cbs, dibs, WorkbenchModels.AnchorTag.NONE, doorPreset, renderLayer,
                couplerSpec, lampSpec, glassOpacity);
    }

    private static <E extends Enum<E>> E readEnumBuf(FriendlyByteBuf buf, E[] values, String label) {
        int ord = buf.readUnsignedByte();
        if (ord < 0 || ord >= values.length) {
            throw new IllegalArgumentException("Invalid " + label + " ordinal: " + ord);
        }
        return values[ord];
    }
}
