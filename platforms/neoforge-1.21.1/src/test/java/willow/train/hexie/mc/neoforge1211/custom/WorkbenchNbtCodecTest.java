package willow.train.hexie.mc.neoforge1211.custom;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.workbench.CouplerTypeDirectory;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.CouplerSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorDirection;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorPreset;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

import static org.junit.jupiter.api.Assertions.*;

class WorkbenchNbtCodecTest {

    /** Exact Minecraft ClientboundLevelChunkPacketData / BlockEntityInfo NbtAccounter limit (2 MiB). */
    private static final long MC_CHUNK_PACKET_NBT_LIMIT = 2_097_152L;

    @Test
    void smallSceneUsesClassicWbRootsWhileCompactUsesWbGzAndLegacyDecodesLosslessly() {
        Node root = Node.createGroup("body")
                .withChildren(List.of(
                        Node.createCube("panel").withPos(0.5f, 1.0f, -0.25f).withRenderLayer(RenderLayer.GLASS).withGlassOpacity(0.55f),
                        Node.createCube("lamp").withLampSpec(new LampSpec(LampMode.ALWAYS, 1.4f))));
        SceneConfig small = new SceneConfig(List.of(root), SceneConfig.CURRENT_VERSION);

        // Classic writeScene for small scenes (< 64) retains wb_roots and omits wb_gz
        CompoundTag classicTag = new CompoundTag();
        WorkbenchNbtCodec.writeScene(classicTag, small);
        assertTrue(classicTag.contains(WorkbenchNbtCodec.KEY_ROOTS, Tag.TAG_LIST));
        assertFalse(classicTag.contains(WorkbenchNbtCodec.KEY_GZIP));
        assertEquals(small, WorkbenchNbtCodec.readScene(classicTag));

        // Explicit writeSceneCompact (used by getUpdateTag/clientPacket) switches to wb_gz and removes wb_roots
        WorkbenchNbtCodec.writeSceneCompact(classicTag, small);
        assertTrue(classicTag.contains(WorkbenchNbtCodec.KEY_GZIP, Tag.TAG_BYTE_ARRAY));
        assertFalse(classicTag.contains(WorkbenchNbtCodec.KEY_ROOTS));
        assertEquals(small, WorkbenchNbtCodec.readScene(classicTag));

        // Empty scene compact write produces clean empty wb_roots without wb_gz
        CompoundTag emptyTag = new CompoundTag();
        WorkbenchNbtCodec.writeSceneCompact(emptyTag, SceneConfig.EMPTY);
        assertFalse(emptyTag.contains(WorkbenchNbtCodec.KEY_GZIP));
        assertTrue(emptyTag.contains(WorkbenchNbtCodec.KEY_ROOTS, Tag.TAG_LIST));
        assertTrue(WorkbenchNbtCodec.readScene(emptyTag).isEmpty());

        // Legacy wb_roots-only CompoundTag (written by older mod versions) still decodes losslessly
        CompoundTag legacyTag = new CompoundTag();
        legacyTag.putInt(WorkbenchNbtCodec.KEY_VERSION, small.version());
        ListTag rootsList = new ListTag();
        for (Node r : small.roots()) {
            rootsList.add(WorkbenchNbtCodec.writeNodeTag(r, 0));
        }
        legacyTag.put(WorkbenchNbtCodec.KEY_ROOTS, rootsList);
        assertEquals(small, WorkbenchNbtCodec.readScene(legacyTag));
    }

    @Test
    void huge2000NodeSceneAutoCompactsAndPassesMinecraft2MiBNbtAccounterWithHugeMargin() throws IOException {
        SceneConfig hugeScene = buildMultiThousandNodeScene();

        // 1) writeScene auto-switches to wb_gz for large scenes (protecting saves & copied WorkbenchItem stacks)
        CompoundTag saveTag = new CompoundTag();
        WorkbenchNbtCodec.writeScene(saveTag, hugeScene);
        assertTrue(saveTag.contains(WorkbenchNbtCodec.KEY_GZIP, Tag.TAG_BYTE_ARRAY));
        assertFalse(saveTag.contains(WorkbenchNbtCodec.KEY_ROOTS));

        // 2) writeSceneCompact (used for BlockEntity.getUpdateTag chunk sync) also emits compact wb_gz
        CompoundTag updateTag = new CompoundTag();
        WorkbenchNbtCodec.writeSceneCompact(updateTag, hugeScene);
        assertTrue(updateTag.contains(WorkbenchNbtCodec.KEY_GZIP, Tag.TAG_BYTE_ARRAY));
        assertFalse(updateTag.contains(WorkbenchNbtCodec.KEY_ROOTS));

        // 3) Verify BOTH tags serialize & decode strictly inside Minecraft's 2 MiB NbtAccounter limit
        for (CompoundTag tag : List.of(saveTag, updateTag)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (DataOutputStream dos = new DataOutputStream(baos)) {
                NbtIo.write(tag, dos);
            }
            byte[] wireBytes = baos.toByteArray();
            assertTrue(wireBytes.length < 128 * 1024,
                    "Expected compact NBT < 128 KiB (32x under 2 MiB cap), got " + wireBytes.length + " bytes");

            NbtAccounter accounter = NbtAccounter.create(MC_CHUNK_PACKET_NBT_LIMIT);
            CompoundTag decodedTag;
            try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(wireBytes))) {
                decodedTag = NbtIo.read(dis, accounter);
            }
            assertTrue(accounter.getUsage() < 256 * 1024,
                    "Expected NbtAccounter usage < 256 KiB, got " + accounter.getUsage());
            assertEquals(hugeScene, WorkbenchNbtCodec.readScene(decodedTag));
        }
    }

    private static SceneConfig buildMultiThousandNodeScene() {
        List<Node> roots = new ArrayList<>();
        String meshHash = "11223344556677889900aabbccddeeff11223344556677889900aabbccddeeff";
        String texHash = "ffeeddccbbaa00998877665544332211ffeeddccbbaa00998877665544332211";
        for (int g = 0; g < 20; g++) {
            List<Node> subGroups = new ArrayList<>(5);
            for (int s = 0; s < 5; s++) {
                List<Node> leaves = new ArrayList<>(20);
                for (int l = 0; l < 20; l++) {
                    leaves.add(Node.createImportedModel("mesh_" + g + "_" + s + "_" + l, meshHash, texHash, "bbmodel")
                            .withPos((l - 10) * 0.125f, s * 0.25f, g * 0.5f)
                            .withRot(0f, (l % 4) * 90f, 0f));
                }
                subGroups.add(Node.createGroup("sub_" + g + "_" + s).withChildren(leaves));
            }
            roots.add(Node.createGroup("grp_" + g)
                    .withChildren(subGroups)
                    .withCollisionBoxes(List.of(new CollisionBox(
                            "cb_" + g, "cb_" + g, 0.0f, 0.0f, g * 0.5f, 1.0f, 1.0f, g * 0.5f + 1.0f, true))));
        }
        roots.add(Node.createGroup("door_root")
                .withNodeType(NodeType.DOOR)
                .applyDoorPreset(new DoorPreset(DoorMotionType.PLUG, DoorDirection.POS_Z, DoorDirection.POS_X))
                .withChildren(List.of(Node.createCube("door_leaf"))));
        roots.add(Node.createGroup("coupler_root")
                .withNodeType(NodeType.COUPLER)
                .withCouplerSpec(new CouplerSpec(CouplerTypeDirectory.ID_KNUCKLE, Face.SOUTH, 0f, 0.5f, -0.2f, 0f, 0.5f, 0.6f, 0.5f))
                .withChildren(List.of(Node.createCube("coupler_leaf"))));
        return new SceneConfig(roots, SceneConfig.CURRENT_VERSION);
    }
}
