package willow.train.hexie.mc.neoforge1211.custom;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import io.netty.buffer.Unpooled;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.FaceInfo;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.LoadingModList;
import org.joml.Vector3f;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.LayoutMember;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRackMesh;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackVisual;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;
import static willow.train.hexie.mc.neoforge1211.custom.LuggageRackInteraction.prepare;

/** Exercise native stack codecs and the right-click rules in a standalone JVM, without a client or world. */
public final class LuggageRackItemChecks {
    private static final ResourceLocation SHELF = ResourceLocation.parse("hexie:textures/block/lead_beyond/ceilin_shelf.png");

    /** Compare the unsplit grating, rails and hooks to Minecraft's own model reader and face convention. */
    @SuppressWarnings("deprecation")
    private static void authoredRack() throws IOException {
        assert LuggageRackMesh.MATERIAL_ID.equals("tex:" + SHELF + ":cutout");
        try (var json = LuggageRackItemChecks.class.getResourceAsStream("/assets/hexie/models/block/lead_beyond/ceilin_shelf.json");
             var png = LuggageRackItemChecks.class.getResourceAsStream("/assets/hexie/" + SHELF.getPath())) {
            assert json != null && png != null : "Missing original shelf model or texture";
            var elements = BlockModel.fromStream(new InputStreamReader(json, StandardCharsets.UTF_8)).getElements();
            var texture = ImageIO.read(png);
            assert texture.getWidth() == 256 && texture.getHeight() == 256 : "Hooks need one-pixel UVs on the 256px sheet";
            var triangles = LuggageRackMesh.of(RackProfile.FLAT).triangles();
            // Skip ceiling and lamps. Original indices 8–23 are slats, 24–28 rails, 29–36 the two hooks.
            assert elements.size() == 37 && triangles.size() == (16 + 5 + 8) * 12;
            int index = 0;
            for (int part = 8; part < elements.size(); part++) {
                var box = elements.get(part);
                for (var side : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN)) {
                    var uv = box.faces.get(side).uv();
                    var face = FaceInfo.fromFacing(side);
                    var first = triangles.get(index++);
                    var second = triangles.get(index++);
                    checkCorner(box, face, uv, 0, first.ax(), first.ay(), first.az(), first.au(), first.av());
                    checkCorner(box, face, uv, 1, first.bx(), first.by(), first.bz(), first.bu(), first.bv());
                    checkCorner(box, face, uv, 2, first.cx(), first.cy(), first.cz(), first.cu(), first.cv());
                    checkCorner(box, face, uv, 0, second.ax(), second.ay(), second.az(), second.au(), second.av());
                    checkCorner(box, face, uv, 2, second.bx(), second.by(), second.bz(), second.bu(), second.bv());
                    checkCorner(box, face, uv, 3, second.cx(), second.cy(), second.cz(), second.cu(), second.cv());
                    checkCoverage(texture, uv, part, side);
                }
            }
        }
    }

    private static void checkCorner(BlockElement box, FaceInfo face, BlockFaceUV uv, int i,
                                    double x, double y, double z, double u, double v) {
        var corner = face.getVertexInfo(i);
        var source = new Vector3f(corner.xFace == FaceInfo.Constants.MIN_X ? box.from.x : box.to.x,
                corner.yFace == FaceInfo.Constants.MIN_Y ? box.from.y : box.to.y,
                corner.zFace == FaceInfo.Constants.MIN_Z ? box.from.z : box.to.z);
        if (box.rotation != null && box.rotation.angle() != 0) {
            assert box.rotation.axis() == Direction.Axis.X;
            var pivot = new Vector3f(box.rotation.origin()).mul(16);
            source.sub(pivot).rotateX((float) Math.toRadians(box.rotation.angle())).add(pivot);
        }
        // Back-project the flat profile to the original Blockbench pixel coordinates.
        assert source.distance((float) (16 * x), (float) (1.03492 + (y - RackProfile.DECK) / RackProfile.UNIT_Y),
                (float) (16 - (1 - z) * (16 - 2.06075) / RackProfile.FLAT.depth())) < 1e-4f : face + " corner " + i;
        assert u == uv.getU(i) / 16 && v == uv.getV(i) / 16 : face + " UV " + i;
    }

    private static void checkCoverage(BufferedImage texture, BlockFaceUV uv, int part, Direction side) {
        // The original artist left only these internal contact faces unpainted.
        boolean hidden = switch (part) {
            case 25, 28 -> side == Direction.UP;
            case 26 -> side == Direction.UP || side.getAxis() == Direction.Axis.Z;
            case 29, 33 -> side == Direction.DOWN;
            case 31, 35 -> side.getAxis() == Direction.Axis.Y;
            default -> false;
        };
        int u0 = Math.round(uv.getU(0) * 16), u1 = Math.round(uv.getU(2) * 16);
        int v0 = Math.round(uv.getV(0) * 16), v1 = Math.round(uv.getV(2) * 16);
        assert u0 != u1 && v0 != v1;
        for (int x = Math.min(u0, u1); x < Math.max(u0, u1); ++x) {
            for (int y = Math.min(v0, v1); y < Math.max(v0, v1); ++y) {
                assert (texture.getRGB(x, y) >>> 24) == (hidden ? 0 : 255) : part + " " + side + " pixel " + x + "," + y;
            }
        }
    }

    /** Read back the native quads as ABC, ACD, including the UV of the fourth vertex. */
    private static void rackVertices() {
        var format = DefaultVertexFormat.NEW_ENTITY;
        int stride = format.getVertexSize();
        try (var memory = new ByteBufferBuilder(8192)) {
            for (var profile : List.of(RackProfile.STANDARD, RackProfile.DUPLEX, RackProfile.FLAT,
                    new RackProfile(.20f, 18, 0), new RackProfile(.80f, 18, .6f))) {
                var triangles = LuggageRackMesh.of(profile).triangles();
                var out = new BufferBuilder(memory, VertexFormat.Mode.QUADS, format);
                LuggageRackVisual.draw(profile, new PoseStack(), type -> {
                    assert type == RenderType.entityCutoutNoCull(SHELF) : "mesh holes must remain open from both sides";
                    return out;
                }, 0xf000f0, 0);
                try (var mesh = out.buildOrThrow()) {
                    var data = mesh.vertexBuffer();
                    int index = 0;
                    for (int i = 0; i < mesh.drawState().vertexCount(); i += 4) {
                        int a = i * stride, b = a + stride, c = b + stride, d = c + stride;
                        checkTriangle(data, a, b, c, triangles.get(index++));
                        if (data.getFloat(c) != data.getFloat(d) || data.getFloat(c + 4) != data.getFloat(d + 4)
                                || data.getFloat(c + 8) != data.getFloat(d + 8)) {
                            checkTriangle(data, a, c, d, triangles.get(index++));
                        }
                    }
                    assert index == triangles.size();
                }
            }
        }
    }

    private static void checkTriangle(ByteBuffer data, int a, int b, int c, Tri t) {
        assert t.materialId().equals(LuggageRackMesh.MATERIAL_ID) && !t.translucent();
        checkVertex(data, a, t.ax(), t.ay(), t.az(), t.au(), t.av());
        checkVertex(data, b, t.bx(), t.by(), t.bz(), t.bu(), t.bv());
        checkVertex(data, c, t.cx(), t.cy(), t.cz(), t.cu(), t.cv());
    }

    private static void checkVertex(ByteBuffer data, int offset, double x, double y, double z, double u, double v) {
        int uv = offset + DefaultVertexFormat.NEW_ENTITY.getOffset(VertexFormatElement.UV0);
        assert data.getFloat(offset) == (float) x && data.getFloat(offset + 4) == (float) y
                && data.getFloat(offset + 8) == (float) z;
        assert data.getFloat(uv) == (float) u && data.getFloat(uv + 4) == (float) v;
    }

    public static void main(String[] args) throws IOException {
        if (!LuggageRackItemChecks.class.desiredAssertionStatus()) throw new AssertionError("Enable assertions");
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        ModList.of(List.of(), List.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        authoredRack();
        rackVertices();
        willow.train.hexie.mc.neoforge1211.render.ItemMeshChecks.run();
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.set(DataComponents.CUSTOM_NAME, Component.literal("行李架 · 车票"));
        sword.setDamageValue(73);
        var apples = new ItemStack(Items.APPLE, 64);
        var box = new ItemStack(Items.BLUE_SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(sword, apples)));
        var empty = new FreePlaceCellData(FreePlaceModel.ID_LUGGAGE_RACK, 90, 0, 0, .5f, 0, 0);
        UUID group = UUID.randomUUID();
        var linked = empty.withMember(new LayoutMember(group, 1, 2, "")).withRackProfile(RackProfile.DUPLEX);
        var profile = FreePlaceConfig.fromCellData(linked);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var cfg : List.of(FreePlaceConfig.DEFAULT, profile, profile.withRackProfile(RackProfile.FLAT))) {
                FreePlaceNbtCodec.writeBuf(buf, cfg);
                assert cfg.equals(FreePlaceNbtCodec.readBuf(buf)) && !buf.isReadable();
            }
        } finally {
            buf.release();
        }
        var clone = new ItemStack(Items.BOOK);
        FreePlaceNbtCodec.writeCopiedConfig(clone, profile);
        var copiedProfile = FreePlaceNbtCodec.readCopiedConfig(clone).orElseThrow();
        assert copiedProfile.equals(profile) && copiedProfile.toCellData().member() == null;
        var offset = copiedProfile.withOffset(.125f, .1f, .30f).withRotation(90, 3, 6);
        var opposite = FreePlaceNbtCodec.applyCopiedPoseForPlacement(offset, 270, 0, 0, 0, false);
        assert opposite.equals(offset.transform(FreePlaceConfig.MirrorMode.FRONT_BACK, 0));
        var transverse = offset.withRotation(0, 3, 6);
        assert FreePlaceNbtCodec.applyCopiedPoseForPlacement(transverse, 180, 0, 0, 0, false)
                .equals(transverse.transform(FreePlaceConfig.MirrorMode.LEFT_RIGHT, 0));
        assert FreePlaceNbtCodec.applyCopiedPoseForPlacement(offset, 270, 0, .125f, -.25f, true)
                .equals(offset.withRotation(270, 3, 6).withOffset(0, .125f, -.25f));
        assert FreePlaceNbtCodec.applyCopiedPoseForPlacement(offset, 180, 0, 0, 0, false).equals(offset.rotateCW(1));
        for (boolean fine : List.of(false, true)) {
            var adjusted = FreePlaceNbtCodec.applyCopiedPoseForPlacement(copiedProfile, 180, 0, .125f, 0, fine);
            assert adjusted.rackProfile().equals(RackProfile.DUPLEX);
        }
        var window = new StickerData.StickerEntry(UUID.randomUUID(), new Cell(1, 2, 3), Face.WEST,
                StickerData.StickerMode.WINDOW, null, null, 1).withMember(new LayoutMember(group, 0, 2, "行李架"));
        assert window.equals(StickerNbtCodec.loadEntry(StickerNbtCodec.saveEntry(window)));
        var settings = new StructurePlaceSettings().setRotation(Rotation.CLOCKWISE_90);
        for (var stack : List.of(ItemStack.EMPTY, sword, box, apples)) {
            String saved = LuggageRackStorage.encode(stack, registries);
            assert ItemStack.matches(stack, LuggageRackStorage.decode(saved, registries));
            var tag = new CompoundTag();
            var full = linked.withCargo(saved, saved);
            FreePlaceNbtCodec.writeCellData(tag, full);
            assert full.equals(FreePlaceNbtCodec.readCellData(tag));
            var copies = new java.util.HashMap<UUID, UUID>();
            var copied = FreePlaceNbtCodec.readCellData(TemplateStickers.copyLayoutPart(tag, settings, copies));
            assert copied.member().equals(linked.member().copy(copies));
            assert copied.rackProfile().equals(RackProfile.DUPLEX);
            assert !copied.hasCargo() && copied.yaw() == 180 && copied.offsetX() == 0 && copied.offsetZ() == .5f : copied;
            assert !copied.member().group().equals(group);
            assert full.equals(FreePlaceNbtCodec.readCellData(tag));
            FreePlaceNbtCodec.writeCellData(tag, full.withMember(null));
            var isolated = FreePlaceNbtCodec.readCellData(TemplateStickers.copyLayoutPart(tag, settings, copies));
            assert isolated.equals(copied.withMember(null));
            FreePlaceNbtCodec.writeCellData(tag, empty);
            assert empty.equals(FreePlaceNbtCodec.readCellData(tag));
        }
        assert prepare(ItemStack.EMPTY, "", registries).replacement() == null;
        String slot = "";
        for (int count = 1; count <= 64; count++) {
            slot = prepare(apples, slot, registries).replacement();
            assert LuggageRackStorage.decode(slot, registries).getCount() == count;
        }
        assert apples.getCount() == 64 : "Planning cannot decrement the hand before the commit";
        assert "full".equals(prepare(apples, slot, registries).warning());
        assert "occupied".equals(prepare(sword, slot, registries).warning());
        var renamed = apples.copy();
        renamed.set(DataComponents.CUSTOM_NAME, Component.literal("B"));
        assert "occupied".equals(prepare(renamed, slot, registries).warning());
        var taken = prepare(ItemStack.EMPTY, slot, registries);
        assert taken.replacement().isEmpty() && ItemStack.matches(apples, taken.taken());
        String single = prepare(box, "", registries).replacement();
        assert "full".equals(prepare(box, single, registries).warning());
        assert ItemStack.matches(box, prepare(ItemStack.EMPTY, single, registries).taken());
        assert "failed".equals(prepare(ItemStack.EMPTY, "bad", registries).warning());
        assert prepare(apples, "bad", registries).replacement() == null;
        var huge = apples.copy();
        huge.set(DataComponents.CUSTOM_NAME, Component.literal("x".repeat(30_000)));
        assert "failed".equals(prepare(huge, "", registries).warning());
        System.out.println("Rack item checks passed");
    }
}
