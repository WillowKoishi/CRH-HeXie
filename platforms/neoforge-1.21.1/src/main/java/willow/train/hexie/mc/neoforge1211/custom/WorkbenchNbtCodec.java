package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Outer-boundary save-compatible MC 1.21.1 NBT &amp; buffer codecs for `:core` {@link SceneConfig} /
 * {@link ModelWorkbenchCellData} and {@link WorkbenchColliderCellData}, preserving 100% original
 * legacy HeXie world BlockEntity NBT keys ({@code wb_ver}, {@code wb_roots}, {@code wb_colliders},
 * {@code wb_anchor}, {@code wb_sb}, {@code wb_db}) verbatim with strict {@link Node#MAX_DEPTH} recursion guards.
 */
public final class WorkbenchNbtCodec {
    public static final String KEY_VERSION = "wb_ver";
    public static final String KEY_ROOTS = "wb_roots";
    public static final String KEY_GZIP = "wb_gz";
    public static final String KEY_COLLIDERS = "wb_colliders";
    public static final String KEY_COLLIDER_ANCHOR = "wb_anchor";
    public static final String KEY_COLLIDER_STATIC_BOXES = "wb_sb";
    public static final String KEY_COLLIDER_DOOR_BOXES = "wb_db";

    private WorkbenchNbtCodec() {}

    /**
     * Writes {@code cfg} into {@code tag}. Automatically switches to compact GZIP-compressed binary
     * ({@value #KEY_GZIP}) when scene complexity exceeds {@link CustomBinaryCodec#COMPACT_WORKBENCH_NBT_THRESHOLD}
     * so neither world saves nor copied {@link ModelWorkbenchItem} stacks can ever approach MC's 2 MiB
     * {@code NbtAccounter} cap; small scenes retain classic {@value #KEY_ROOTS} NBT verbatim.
     */
    public static void writeScene(CompoundTag tag, SceneConfig cfg) {
        Objects.requireNonNull(tag, "tag");
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        if (CustomBinaryCodec.shouldUseCompactWorkbenchNbt(c)) {
            writeSceneCompact(tag, c);
            return;
        }
        tag.remove(KEY_GZIP);
        tag.putInt(KEY_VERSION, c.version());
        ListTag list = new ListTag();
        int limit = Math.min(c.roots().size(), SceneConfig.MAX_ROOTS);
        for (int i = 0; i < limit; i++) list.add(writeNodeTag(c.roots().get(i), 0));
        tag.put(KEY_ROOTS, list);
    }

    /**
     * Writes {@code cfg} into {@code tag} using GZIP-compressed binary ({@value #KEY_GZIP}) when non-empty.
     * Used by {@link ModelWorkbenchBlockEntity#getUpdateTag} so chunk/BE update packets remain tens of KB
     * even for multi-thousand-node imported models.
     */
    public static void writeSceneCompact(CompoundTag tag, SceneConfig cfg) {
        Objects.requireNonNull(tag, "tag");
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        tag.putInt(KEY_VERSION, c.version());
        if (c.isEmpty()) {
            tag.remove(KEY_GZIP);
            tag.put(KEY_ROOTS, new ListTag());
            return;
        }
        tag.remove(KEY_ROOTS);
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
        if (!tag.contains(KEY_ROOTS, Tag.TAG_LIST)) return SceneConfig.EMPTY;
        int ver = tag.contains(KEY_VERSION) ? tag.getInt(KEY_VERSION) : SceneConfig.CURRENT_VERSION;
        ListTag list = tag.getList(KEY_ROOTS, Tag.TAG_COMPOUND);
        int limit = Math.min(list.size(), SceneConfig.MAX_ROOTS);
        List<Node> roots = limit == 0 ? List.of() : new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            roots.add(readNodeTag(list.getCompound(i), 0));
        }
        return new SceneConfig(roots, ver);
    }

    public static CompoundTag writeNode(Node n, int depth) {
        return writeNodeTag(n, depth);
    }

    public static CompoundTag writeNodeTag(Node n, int depth) {
        Objects.requireNonNull(n, "node");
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
            int kfLimit = Math.min(n.doorKeyframes().size(), Node.MAX_KEYFRAMES);
            for (int i = 0; i < kfLimit; i++) kfList.add(writeKeyframe(n.doorKeyframes().get(i)));
            tag.put("kfs", kfList);
        }
        if (!n.collisionBoxes().isEmpty()) {
            ListTag cbList = new ListTag();
            int cbLimit = Math.min(n.collisionBoxes().size(), Node.MAX_COLLISION_BOXES);
            for (int i = 0; i < cbLimit; i++) cbList.add(writeBox(n.collisionBoxes().get(i)));
            tag.put("cbs", cbList);
        }
        if (!n.doorInteractBoxes().isEmpty()) {
            ListTag dibList = new ListTag();
            int dibLimit = Math.min(n.doorInteractBoxes().size(), Node.MAX_COLLISION_BOXES);
            for (int i = 0; i < dibLimit; i++) dibList.add(writeBox(n.doorInteractBoxes().get(i)));
            tag.put("dibs", dibList);
        }
        if (!n.children().isEmpty() && depth < Node.MAX_DEPTH) {
            ListTag chList = new ListTag();
            int limit = Math.min(n.children().size(), Node.MAX_CHILDREN);
            for (int i = 0; i < limit; i++) chList.add(writeNodeTag(n.children().get(i), depth + 1));
            tag.put("ch", chList);
        }
        return tag;
    }

    public static Node readNode(CompoundTag tag, int depth) {
        return readNodeTag(tag, depth);
    }

    /**
     * Decodes a {@link Node} tree from NBT with strict recursion guard:
     * strictly aborts with {@link IllegalArgumentException} if {@code depth > Node.MAX_DEPTH}
     * or if non-empty {@code "ch"} children are present at {@code depth >= Node.MAX_DEPTH}.
     */
    public static Node readNodeTag(CompoundTag tag, int depth) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        if (tag == null) return Node.createCube("模型");
        boolean grp = tag.getBoolean("grp");
        boolean vis = !tag.contains("vis") || tag.getBoolean("vis");
        float sx = tag.contains("sx") ? tag.getFloat("sx") : 1f;
        float sy = tag.contains("sy") ? tag.getFloat("sy") : 1f;
        float sz = tag.contains("sz") ? tag.getFloat("sz") : 1f;

        List<Keyframe> kfs = List.of();
        if (tag.contains("kfs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("kfs", Tag.TAG_COMPOUND);
            int limit = Math.min(list.size(), Node.MAX_KEYFRAMES);
            if (limit > 0) {
                kfs = new ArrayList<>(limit);
                for (int i = 0; i < limit; i++) kfs.add(readKeyframe(list.getCompound(i)));
            }
        }
        List<CollisionBox> cbs = List.of();
        if (tag.contains("cbs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("cbs", Tag.TAG_COMPOUND);
            int limit = Math.min(list.size(), Node.MAX_COLLISION_BOXES);
            if (limit > 0) {
                cbs = new ArrayList<>(limit);
                for (int i = 0; i < limit; i++) cbs.add(readBox(list.getCompound(i)));
            }
        }
        List<CollisionBox> dibs = List.of();
        if (tag.contains("dibs", Tag.TAG_LIST)) {
            ListTag list = tag.getList("dibs", Tag.TAG_COMPOUND);
            int limit = Math.min(list.size(), Node.MAX_COLLISION_BOXES);
            if (limit > 0) {
                dibs = new ArrayList<>(limit);
                for (int i = 0; i < limit; i++) dibs.add(readBox(list.getCompound(i)));
            }
        }
        List<Node> ch = List.of();
        if (tag.contains("ch", Tag.TAG_LIST)) {
            ListTag list = tag.getList("ch", Tag.TAG_COMPOUND);
            if (!list.isEmpty()) {
                // strictly abort recursion at depth >= Node.MAX_DEPTH
                if (depth >= Node.MAX_DEPTH) {
                    throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
                }
                int limit = Math.min(list.size(), Node.MAX_CHILDREN);
                ch = new ArrayList<>(limit);
                for (int i = 0; i < limit; i++) {
                    ch.add(readNodeTag(list.getCompound(i), depth + 1));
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

    /** Writes spawned cross-block collider world positions under the exact {@code "wb_colliders"} key. */
    public static void writeSpawnedColliderPositions(CompoundTag tag, Collection<BlockPos> positions) {
        Objects.requireNonNull(tag, "tag");
        if (positions == null || positions.isEmpty()) return;
        ListTag list = new ListTag();
        int count = 0;
        for (BlockPos p : positions) {
            if (p == null) continue;
            if (count++ >= ModelWorkbenchCellData.MAX_SPAWNED_COLLIDERS) break;
            list.add(LongTag.valueOf(p.asLong()));
        }
        if (!list.isEmpty()) {
            tag.put(KEY_COLLIDERS, list);
        }
    }

    /** The saved positions are absolute. A translation need not decode the workbench scene. */
    public static void moveColliderPositions(CompoundTag tag, BlockPos from, BlockPos to, Rotation rotation) {
        if (!tag.contains(KEY_COLLIDERS)) return;
        ListTag positions = tag.getList(KEY_COLLIDERS, Tag.TAG_LONG);
        for (int i = 0; i < positions.size(); i++) {
            var offset = BlockPos.of(((LongTag) positions.get(i)).getAsLong()).subtract(from);
            positions.set(i, LongTag.valueOf(to.offset(offset.rotate(rotation)).asLong()));
        }
    }

    /** Reads spawned cross-block collider world positions from the exact {@code "wb_colliders"} key. */
    public static List<BlockPos> readSpawnedColliderPositions(CompoundTag tag) {
        if (tag == null || !tag.contains(KEY_COLLIDERS, Tag.TAG_LIST)) return List.of();
        ListTag list = tag.getList(KEY_COLLIDERS, Tag.TAG_LONG);
        int limit = Math.min(list.size(), ModelWorkbenchCellData.MAX_SPAWNED_COLLIDERS);
        if (limit == 0) return List.of();
        List<BlockPos> out = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            out.add(BlockPos.of(((LongTag) list.get(i)).getAsLong()));
        }
        return out;
    }

    /**
     * Writes Z0 SSOT {@link ModelWorkbenchCellData} into a world BlockEntity NBT tag using exact original
     * keys ({@code wb_ver}, {@code wb_roots}, and optional {@code wb_colliders} resolved from {@code anchorPos}).
     */
    public static void writeWorkbenchCellData(CompoundTag tag, ModelWorkbenchCellData data, @Nullable BlockPos anchorPos) {
        Objects.requireNonNull(tag, "tag");
        ModelWorkbenchCellData d = data != null ? data : ModelWorkbenchCellData.EMPTY;
        writeScene(tag, WorkbenchModels.fromCellData(d));
        if (anchorPos != null && !d.spawnedColliderOffsets().isEmpty()) {
            List<BlockPos> absPositions = new ArrayList<>(d.spawnedColliderOffsets().size());
            for (Cell off : d.spawnedColliderOffsets()) {
                absPositions.add(anchorPos.offset(off.x(), off.y(), off.z()));
            }
            writeSpawnedColliderPositions(tag, absPositions);
        }
    }

    /** Writes Z0 SSOT {@link ModelWorkbenchCellData} scene hierarchy ({@code wb_ver}, {@code wb_roots}) into NBT. */
    public static void writeWorkbenchCellData(CompoundTag tag, ModelWorkbenchCellData data) {
        writeWorkbenchCellData(tag, data, null);
    }

    /**
     * Reads a world {@code ModelWorkbenchBlockEntity} NBT tag into Z0 SSOT {@link ModelWorkbenchCellData},
     * converting any {@code wb_colliders} world positions into pure relative offsets ({@code pos - anchorPos}).
     */
    public static ModelWorkbenchCellData readWorkbenchCellData(CompoundTag tag, boolean doorOpen, @Nullable BlockPos anchorPos) {
        SceneConfig scene = readScene(tag);
        List<Cell> offsets = List.of();
        if (anchorPos != null && tag != null && tag.contains(KEY_COLLIDERS, Tag.TAG_LIST)) {
            List<BlockPos> abs = readSpawnedColliderPositions(tag);
            if (!abs.isEmpty()) {
                offsets = new ArrayList<>(abs.size());
                for (BlockPos p : abs) {
                    offsets.add(new Cell(
                            p.getX() - anchorPos.getX(),
                            p.getY() - anchorPos.getY(),
                            p.getZ() - anchorPos.getZ()));
                }
            }
        }
        return WorkbenchModels.toCellData(scene, doorOpen, offsets);
    }

    /** Reads a {@code ModelWorkbenchBlockEntity} NBT tag into Z0 SSOT {@link ModelWorkbenchCellData} without anchor offsets. */
    public static ModelWorkbenchCellData readWorkbenchCellData(CompoundTag tag, boolean doorOpen) {
        return readWorkbenchCellData(tag, doorOpen, null);
    }

    /** Reads a {@code ModelWorkbenchBlockEntity} NBT tag into Z0 SSOT {@link ModelWorkbenchCellData} (closed, no anchor offsets). */
    public static ModelWorkbenchCellData readWorkbenchCellData(CompoundTag tag) {
        return readWorkbenchCellData(tag, false, null);
    }

    /**
     * Writes Z0 SSOT {@link WorkbenchColliderCellData} into a world {@code ModelWorkbenchColliderBlockEntity} NBT tag
     * preserving 100% original world BE keys ({@code wb_anchor}, {@code wb_sb}, {@code wb_db}) — ZERO invented keys —
     * converting relative {@code anchorOffset} into {@code cellPos + anchorOffset} for {@code wb_anchor}.
     */
    public static void writeColliderCellData(CompoundTag tag, WorkbenchColliderCellData data, @Nullable BlockPos cellPos) {
        Objects.requireNonNull(tag, "tag");
        WorkbenchColliderCellData d = data != null ? data : WorkbenchColliderCellData.EMPTY;
        if (cellPos != null && d.anchorOffset().isPresent()) {
            Cell off = d.anchorOffset().get();
            BlockPos absAnchor = cellPos.offset(off.x(), off.y(), off.z());
            tag.putLong(KEY_COLLIDER_ANCHOR, absAnchor.asLong());
        }
        writeCoreAabbList(tag, KEY_COLLIDER_STATIC_BOXES, d.staticBoxes());
        writeCoreAabbList(tag, KEY_COLLIDER_DOOR_BOXES, d.doorBoxes());
    }

    /**
     * Reads a world {@code ModelWorkbenchColliderBlockEntity} NBT tag ({@code wb_anchor}, {@code wb_sb}, {@code wb_db})
     * into pure-relative Z0 SSOT {@link WorkbenchColliderCellData}, converting {@code anchorPos - cellPos} into
     * {@code anchorOffset} (never leaking absolute world coordinates).
     */
    public static WorkbenchColliderCellData readColliderCellData(CompoundTag tag, @Nullable BlockPos cellPos) {
        if (tag == null) return WorkbenchColliderCellData.EMPTY;
        BlockPos absAnchor = readColliderAnchor(tag);
        Optional<Cell> anchorOffset = (absAnchor != null && cellPos != null)
                ? Optional.of(new Cell(
                        absAnchor.getX() - cellPos.getX(),
                        absAnchor.getY() - cellPos.getY(),
                        absAnchor.getZ() - cellPos.getZ()))
                : Optional.empty();
        List<willow.train.hexie.base.spatial.model.AABB> staticBoxes = readCoreAabbList(tag, KEY_COLLIDER_STATIC_BOXES);
        List<willow.train.hexie.base.spatial.model.AABB> doorBoxes = readCoreAabbList(tag, KEY_COLLIDER_DOOR_BOXES);
        return new WorkbenchColliderCellData(anchorOffset, staticBoxes, doorBoxes);
    }

    /** Writes world {@code ModelWorkbenchColliderBlockEntity} fields directly using exact {@code wb_anchor}, {@code wb_sb}, {@code wb_db} keys. */
    public static void writeColliderNbt(CompoundTag tag, @Nullable BlockPos anchorPos,
                                        List<AABB> staticBoxes, List<AABB> doorBoxes) {
        Objects.requireNonNull(tag, "tag");
        if (anchorPos != null) {
            tag.putLong(KEY_COLLIDER_ANCHOR, anchorPos.asLong());
        }
        writeMcAabbList(tag, KEY_COLLIDER_STATIC_BOXES, staticBoxes);
        writeMcAabbList(tag, KEY_COLLIDER_DOOR_BOXES, doorBoxes);
    }

    /** Reads {@code wb_anchor} from a world {@code ModelWorkbenchColliderBlockEntity} tag, or {@code null} if absent. */
    public static @Nullable BlockPos readColliderAnchor(CompoundTag tag) {
        if (tag == null || !tag.contains(KEY_COLLIDER_ANCHOR)) return null;
        return BlockPos.of(tag.getLong(KEY_COLLIDER_ANCHOR));
    }

    /** Reads cell-local static boxes ({@code wb_sb}) from a world {@code ModelWorkbenchColliderBlockEntity} tag. */
    public static List<AABB> readColliderStaticBoxes(CompoundTag tag) {
        return readMcAabbList(tag, KEY_COLLIDER_STATIC_BOXES);
    }

    /** Reads cell-local door boxes ({@code wb_db}) from a world {@code ModelWorkbenchColliderBlockEntity} tag. */
    public static List<AABB> readColliderDoorBoxes(CompoundTag tag) {
        return readMcAabbList(tag, KEY_COLLIDER_DOOR_BOXES);
    }

    private static void writeCoreAabbList(CompoundTag tag, String key,
                                          List<willow.train.hexie.base.spatial.model.AABB> boxes) {
        if (boxes == null || boxes.isEmpty()) return;
        ListTag list = new ListTag();
        int limit = Math.min(boxes.size(), WorkbenchColliderCellData.MAX_BOXES);
        for (int i = 0; i < limit; i++) {
            willow.train.hexie.base.spatial.model.AABB b = boxes.get(i);
            CompoundTag bt = new CompoundTag();
            bt.putFloat("x0", (float) b.minX()); bt.putFloat("y0", (float) b.minY()); bt.putFloat("z0", (float) b.minZ());
            bt.putFloat("x1", (float) b.maxX()); bt.putFloat("y1", (float) b.maxY()); bt.putFloat("z1", (float) b.maxZ());
            list.add(bt);
        }
        tag.put(key, list);
    }

    private static List<willow.train.hexie.base.spatial.model.AABB> readCoreAabbList(CompoundTag tag, String key) {
        if (tag == null || !tag.contains(key, Tag.TAG_LIST)) return List.of();
        ListTag list = tag.getList(key, Tag.TAG_COMPOUND);
        int limit = Math.min(list.size(), WorkbenchColliderCellData.MAX_BOXES);
        if (limit == 0) return List.of();
        List<willow.train.hexie.base.spatial.model.AABB> out = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            CompoundTag bt = list.getCompound(i);
            float x0 = bt.getFloat("x0"), y0 = bt.getFloat("y0"), z0 = bt.getFloat("z0");
            float x1 = bt.getFloat("x1"), y1 = bt.getFloat("y1"), z1 = bt.getFloat("z1");
            if (!Float.isFinite(x0) || !Float.isFinite(y0) || !Float.isFinite(z0)
                    || !Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(z1)) {
                continue;
            }
            out.add(new willow.train.hexie.base.spatial.model.AABB(
                    Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                    Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1)));
        }
        return out;
    }

    private static void writeMcAabbList(CompoundTag tag, String key, List<AABB> boxes) {
        if (boxes == null || boxes.isEmpty()) return;
        ListTag list = new ListTag();
        int limit = Math.min(boxes.size(), WorkbenchColliderCellData.MAX_BOXES);
        for (int i = 0; i < limit; i++) {
            AABB b = boxes.get(i);
            CompoundTag bt = new CompoundTag();
            bt.putFloat("x0", (float) b.minX); bt.putFloat("y0", (float) b.minY); bt.putFloat("z0", (float) b.minZ);
            bt.putFloat("x1", (float) b.maxX); bt.putFloat("y1", (float) b.maxY); bt.putFloat("z1", (float) b.maxZ);
            list.add(bt);
        }
        tag.put(key, list);
    }

    private static List<AABB> readMcAabbList(CompoundTag tag, String key) {
        if (tag == null || !tag.contains(key, Tag.TAG_LIST)) return List.of();
        ListTag list = tag.getList(key, Tag.TAG_COMPOUND);
        int limit = Math.min(list.size(), WorkbenchColliderCellData.MAX_BOXES);
        if (limit == 0) return List.of();
        List<AABB> out = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            CompoundTag bt = list.getCompound(i);
            float x0 = bt.getFloat("x0"), y0 = bt.getFloat("y0"), z0 = bt.getFloat("z0");
            float x1 = bt.getFloat("x1"), y1 = bt.getFloat("y1"), z1 = bt.getFloat("z1");
            if (!Float.isFinite(x0) || !Float.isFinite(y0) || !Float.isFinite(z0)
                    || !Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(z1)) {
                continue;
            }
            out.add(new AABB(x0, y0, z0, x1, y1, z1));
        }
        return out;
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

    public static void writeSceneBuf(FriendlyByteBuf buf, SceneConfig cfg) {
        SceneConfig c = cfg != null ? cfg : SceneConfig.EMPTY;
        int wireVer = c.version();
        if (hasAnyDoorPreset(c.roots(), 0)) wireVer = Math.max(2, wireVer);
        if (hasAnyRenderLayer(c.roots(), 0)) wireVer = Math.max(3, wireVer);
        if (hasAnyV5Features(c.roots(), 0)) wireVer = Math.max(4, wireVer);
        buf.writeVarInt(wireVer);
        int limit = Math.min(c.roots().size(), SceneConfig.MAX_ROOTS);
        buf.writeVarInt(limit);
        for (int i = 0; i < limit; i++) writeNodeBuf(buf, c.roots().get(i), 0, wireVer);
    }

    public static SceneConfig readSceneBuf(FriendlyByteBuf buf) {
        int wireVer = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > SceneConfig.MAX_ROOTS) {
            throw new IllegalArgumentException("Invalid workbench root count: " + count);
        }
        List<Node> roots = count == 0 ? List.of() : new ArrayList<>(count);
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
        int kfLim = Math.min(n.doorKeyframes().size(), Node.MAX_KEYFRAMES);
        buf.writeVarInt(kfLim);
        for (int i = 0; i < kfLim; i++) {
            Keyframe kf = n.doorKeyframes().get(i);
            buf.writeFloat(kf.time());
            buf.writeFloat(kf.posX()); buf.writeFloat(kf.posY()); buf.writeFloat(kf.posZ());
            buf.writeFloat(kf.rotX()); buf.writeFloat(kf.rotY()); buf.writeFloat(kf.rotZ());
        }
        int cbLim = Math.min(n.collisionBoxes().size(), Node.MAX_COLLISION_BOXES);
        buf.writeVarInt(cbLim);
        for (int i = 0; i < cbLim; i++) {
            CollisionBox cb = n.collisionBoxes().get(i);
            buf.writeUtf(cb.id(), 48);
            buf.writeUtf(cb.name(), 96);
            buf.writeFloat(cb.minX()); buf.writeFloat(cb.minY()); buf.writeFloat(cb.minZ());
            buf.writeFloat(cb.maxX()); buf.writeFloat(cb.maxY()); buf.writeFloat(cb.maxZ());
            buf.writeBoolean(cb.enabled());
        }
        int dibLim = Math.min(n.doorInteractBoxes().size(), Node.MAX_COLLISION_BOXES);
        buf.writeVarInt(dibLim);
        for (int i = 0; i < dibLim; i++) {
            CollisionBox cb = n.doorInteractBoxes().get(i);
            buf.writeUtf(cb.id(), 48);
            buf.writeUtf(cb.name(), 96);
            buf.writeFloat(cb.minX()); buf.writeFloat(cb.minY()); buf.writeFloat(cb.minZ());
            buf.writeFloat(cb.maxX()); buf.writeFloat(cb.maxY()); buf.writeFloat(cb.maxZ());
            buf.writeBoolean(cb.enabled());
        }
        if (wireVer >= 2) {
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
                buf.writeUtf(cs.couplerModelId(), 128);
                buf.writeByte(cs.facing().ordinal());
                buf.writeFloat(cs.pivotX()); buf.writeFloat(cs.pivotY()); buf.writeFloat(cs.pivotZ());
                buf.writeFloat(cs.contactX()); buf.writeFloat(cs.contactY()); buf.writeFloat(cs.contactZ());
                buf.writeFloat(cs.maxExtension());
            } else {
                buf.writeBoolean(false);
            }
        }
        int chCount = depth < Node.MAX_DEPTH ? Math.min(n.children().size(), Node.MAX_CHILDREN) : 0;
        buf.writeVarInt(chCount);
        for (int i = 0; i < chCount; i++) writeNodeBuf(buf, n.children().get(i), depth + 1, wireVer);
    }

    private static Node readNodeBuf(FriendlyByteBuf buf, int depth, int wireVer) {
        if (depth < 0 || depth > Node.MAX_DEPTH) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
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
        int kfCount = buf.readVarInt();
        if (kfCount < 0 || kfCount > Node.MAX_KEYFRAMES) {
            throw new IllegalArgumentException("Invalid workbench keyframe count: " + kfCount);
        }
        List<Keyframe> kfs = kfCount == 0 ? List.of() : new ArrayList<>(kfCount);
        for (int i = 0; i < kfCount; i++) {
            kfs.add(new Keyframe(buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat()));
        }
        int cbCount = buf.readVarInt();
        if (cbCount < 0 || cbCount > Node.MAX_COLLISION_BOXES) {
            throw new IllegalArgumentException("Invalid workbench collision box count: " + cbCount);
        }
        List<CollisionBox> cbs = cbCount == 0 ? List.of() : new ArrayList<>(cbCount);
        for (int i = 0; i < cbCount; i++) {
            cbs.add(new CollisionBox(buf.readUtf(48), buf.readUtf(96),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readBoolean()));
        }
        int dibCount = buf.readVarInt();
        if (dibCount < 0 || dibCount > Node.MAX_COLLISION_BOXES) {
            throw new IllegalArgumentException("Invalid workbench door interact box count: " + dibCount);
        }
        List<CollisionBox> dibs = dibCount == 0 ? List.of() : new ArrayList<>(dibCount);
        for (int i = 0; i < dibCount; i++) {
            dibs.add(new CollisionBox(buf.readUtf(48), buf.readUtf(96),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readBoolean()));
        }
        WorkbenchModels.DoorPreset doorPreset = null;
        if (wireVer >= 2 && buf.readBoolean()) {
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
                String modelId = buf.readUtf(128);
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
        if (chCount < 0 || chCount > Node.MAX_CHILDREN) {
            throw new IllegalArgumentException("Invalid workbench child count: " + chCount);
        }
        // strictly abort recursion if depth >= Node.MAX_DEPTH && chCount > 0
        if (depth >= Node.MAX_DEPTH && chCount > 0) {
            throw new IllegalArgumentException("Workbench tree exceeds max depth " + Node.MAX_DEPTH);
        }
        List<Node> ch = chCount == 0 ? List.of() : new ArrayList<>(chCount);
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
