package willow.train.hexie.render.display;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView;
import willow.train.hexie.render.bogey.HeadBogeyRenderer;
import willow.train.hexie.render.sign.SignTextMetrics;
import willow.train.hexie.render.sign.SignTextRenderer;

/** Decals on the authored lower side panels, below the blue stripe and ahead of the cab doors. */
public final class HeadNumberRenderer implements BlockEntityRenderer<BlockEntity> {
    public static final ResourceLocation FONT = ResourceLocation.fromNamespaceAndPath("hexie", "head_number");
    // Annotated reference: number/CRH width = 171/221, versus 331/507 in the prior game view.
    // Raise the ink above the marked door-bottom line and anchor its door-side edge at the R/H gap.
    public static final float NUMBER_WIDTH = .88f;
    public static final float NUMBER_HEIGHT = .132f;
    public static final float NUMBER_BOTTOM = 1.15f;
    public static final float NUMBER_DOOR_EDGE_Z = -2.4f;

    /** Authored lower side panel triangles (head.obj), rather than the higher blue-stripe plane. */
    private static final double[][][] PANELS = {
        {{2.15,1.3625,-3},{2.1875,1.3625,-2},{2.1875,1,-2}},
        {{2.15,1.3625,-3},{2.1875,1,-2},{2.1875,1,-3}},
        {{2.109375,1.33125,-4},{2.15,1.3625,-3},{2.1875,1,-3}},
        {{2.109375,1.33125,-4},{2.1875,1,-3},{2.1875,1,-4}}
    };
    public static double surfaceX(double y, double z) {
        for (var t : PANELS) {
            var a=t[0]; var b=t[1]; var c=t[2];
            double d=(b[1]-a[1])*(c[2]-a[2])-(c[1]-a[1])*(b[2]-a[2]);
            double u=((y-a[1])*(c[2]-a[2])-(c[1]-a[1])*(z-a[2]))/d;
            double v=((b[1]-a[1])*(z-a[2])-(y-a[1])*(b[2]-a[2]))/d;
            if (u>=-1e-6 && v>=-1e-6 && u+v<=1.000001)
                return a[0]+u*(b[0]-a[0])+v*(c[0]-a[0]);
        }
        return 2.1875; // Transparent raster padding may extend just below the panel edge.
    }
    public HeadNumberRenderer(BlockEntityRendererProvider.Context context) {}
    @Override public void render(BlockEntity blockEntity, float partialTick, PoseStack pose,
                                 MultiBufferSource buffers, int light, int overlay) {
        if (!(blockEntity instanceof CRH2HeadEntityView head)) return;
        HeadBogeyRenderer.render(head, partialTick, pose, buffers, light, overlay);
        if (head.number().isBlank() || willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass()) return;
        if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.handleHeadNumberRender(head)) return;
        var m = pose.last().pose();
        if (m.m30() * m.m30() + m.m31() * m.m31() + m.m32() * m.m32() > 80f * 80f) return;
        pose.pushPose();
        pose.translate(.5, 0, .5);
        float rotation = switch (head.asBlockEntity().getBlockState().getValue(HexieBridges.carriageBlock().crh2HeadBlock().facing())) {
            case EAST -> -90; case SOUTH -> 180; case WEST -> 90; default -> 0;
        };
        pose.mulPose(Axis.YP.rotationDegrees(rotation));
        pose.translate(-.5, 0, -.5);
        float inkHeight = SignTextMetrics.height(FONT, head.number(), NUMBER_HEIGHT, NUMBER_WIDTH);
        float inkWidth = SignTextMetrics.width(FONT, head.number(), NUMBER_HEIGHT, NUMBER_WIDTH);
        // Fix the edge nearest the door, rather than shifting it when a shorter number is entered.
        float centerZ = NUMBER_DOOR_EDGE_Z - inkWidth / 2;
        for (int side : new int[]{-1, 1}) {
            SignTextRenderer.drawLine(FONT, head.number(), pose, buffers, 0, inkHeight,
                    NUMBER_HEIGHT, NUMBER_WIDTH, 0xFF171717, light, SignTextRenderer.Alignment.CENTER, true,
                    (x, y) -> {
                        double z = centerZ - side * x, worldY = NUMBER_BOTTOM + y;
                        double rightX = surfaceX(worldY, z) + .002;
                        return new net.minecraft.world.phys.Vec3(side > 0 ? rightX : 1 - rightX, worldY, z);
                    });
        }
        pose.popPose();
    }
    @Override public AABB getRenderBoundingBox(BlockEntity head) {
        var facing = head.getBlockState().getValue(HexieBridges.carriageBlock().crh2HeadBlock().facing());
        var bounds = HexieBridges.carriageBlock().headGeometry().bounds(facing).move(head.getBlockPos());
        return ((CRH2HeadEntityView) head).bogeyEnabled()
                ? bounds.minmax(new AABB(HexieBridges.carriageBlock().headBogey().mount(head.getBlockPos(), facing)).inflate(2)) : bounds;
    }
    @Override public boolean shouldRenderOffScreen(BlockEntity head) { return false; }
}
