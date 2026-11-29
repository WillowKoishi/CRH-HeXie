package willow.train.hexie.render.coupler;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLConstructModEvent;
import org.joml.Vector3f;
import willow.train.hexie.bridge.compat.CreateCarriageBridge.SnapshotCouplerAnimationParametersView;
import willow.train.hexie.bridge.compat.CreateCarriageBridge.SnapshotCouplerAnimationPartnerPoseView;
import willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;
import willow.train.hexie.core.util.BlockRotation;

/**
 * Renders the 25G DC600V end face's Janney coupler arm, deformable gangway bellows,
 * outward-swinging end door, and coupled inter-car electrical cables & brake air hose.
 */
@EventBusSubscriber(modid = HexieConstants.MOD_ID, value = Dist.CLIENT)
public final class Carriage25EndFaceRenderer implements CouplerModelParts {
    private static final String ENDFACE_BLOCK_ID = "hexie:carriage25g_endface_dc600";
    private static final double PIVOT_X = 0.5;
    private static final double PIVOT_Y = 0.6265625;
    private static final double PIVOT_Z = 0.0515625;
    private static final double BELLOWS_SIDE_BASE_Z = -0.3125;
    private static final double BELLOWS_BOTTOM_BASE_Z = -0.0625;
    private static final double BELLOWS_FRONT_Z = -0.540625;
    private static final double BELLOWS_TOP_FRONT_Z = -0.546875;
    private static final double BELLOWS_MAX_REACH_Z = -0.665625;
    private static final double DOOR_HINGE_X = 0.95;
    private static final double DOOR_HINGE_Z = -0.1640625;
    private static final float DOOR_OPEN_ANGLE = -90f;
    private static final AABB ATTACHED_BOUNDS_NORTH = new AABB(-1.10, -0.10, -1.10, 2.10, 4.18, 1.05);

    private static final PartialModel COUPLER = part("coupler");
    private static final PartialModel DOOR = part("door");
    private static final PartialModel BELLOWS_LEFT = part("bellows_left");
    private static final PartialModel BELLOWS_RIGHT = part("bellows_right");
    private static final PartialModel BELLOWS_TOP = part("bellows_top");
    private static final PartialModel BELLOWS_BOTTOM = part("bellows_bottom");
    private static final PartialModel CABLE_EMPTY = part("cable_empty");
    private static final PartialModel CABLE_DC600 = part("cable_dc600");
    private static final PartialModel CABLE_CONTROL = part("cable_control");
    private static final PartialModel CABLE_110V = part("cable_110v");
    private static final PartialModel AIR_HOSE = part("air_hose");

    private final PartialCouplerRenderer coupler;

    private Carriage25EndFaceRenderer(PartialCouplerRenderer coupler) {
        this.coupler = coupler;
    }

    private static PartialModel part(String name) {
        return PartialModel.of(HexieConstants.asResource("block/carriage25/25g/endface/" + name));
    }

    /** Forces PartialModel registration during mod construction, before ModelEvent.RegisterAdditional. */
    @SubscribeEvent
    public static void onConstruct(FMLConstructModEvent event) {
        // Accessing static fields ensures Flywheel collects all 11 PartialModels before baking.
        if (COUPLER == null) throw new IllegalStateException("25G end-face partial models failed to initialize");
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            var block = BuiltInRegistries.BLOCK.get(HexieConstants.asResource("carriage25g_endface_dc600"));
            if (block == Blocks.AIR) return;
            double sideMax = BELLOWS_SIDE_BASE_Z - BELLOWS_MAX_REACH_Z;
            double bottomMax = BELLOWS_BOTTOM_BASE_Z - BELLOWS_MAX_REACH_Z;
            var bellows = List.of(
                    new PartialCouplerRenderer.BellowsPart(BELLOWS_LEFT, BELLOWS_SIDE_BASE_Z, BELLOWS_FRONT_Z, sideMax),
                    new PartialCouplerRenderer.BellowsPart(BELLOWS_RIGHT, BELLOWS_SIDE_BASE_Z, BELLOWS_FRONT_Z, sideMax),
                    new PartialCouplerRenderer.BellowsPart(BELLOWS_TOP, BELLOWS_SIDE_BASE_Z, BELLOWS_TOP_FRONT_Z, sideMax),
                    new PartialCouplerRenderer.BellowsPart(BELLOWS_BOTTOM, BELLOWS_BOTTOM_BASE_Z, BELLOWS_FRONT_Z, bottomMax)
            );
            var partial = new PartialCouplerRenderer(
                    COUPLER,
                    new Vec3(PIVOT_X, PIVOT_Y, PIVOT_Z),
                    null,
                    bellows,
                    0.5,
                    state -> BlockRotation.rotate(ATTACHED_BOUNDS_NORTH,
                            state.getOptionalValue(HorizontalDirectionalBlock.FACING).orElse(Direction.NORTH)),
                    new BellowsGeometry.ContactSpan(1.0, 3.0)
            );
            SnapshotCouplerRenderer.register(block, new Carriage25EndFaceRenderer(partial));
        });
    }

    @Override public void arm(PoseStack pose, Sink sink) { coupler.arm(pose, sink); }
    @Override public void base(PoseStack pose, Sink sink) { coupler.base(pose, sink); }
    @Override public AABB attachedBounds(BlockState state) { return coupler.attachedBounds(state); }

    @Override public boolean hasOverlay() { return true; }

    @Override public void renderOverlay(BlockState state, BlockEntity blockEntity, float partialTick,
                                        PoseStack stack, MultiBufferSource buffers, int light, int overlay) {
        renderOverlay(state, blockEntity, null, partialTick, stack, buffers, light, overlay);
    }

    @Override public void renderOverlay(BlockState state, BlockEntity blockEntity, CompoundTag blockNbt,
                                        float partialTick, PoseStack stack, MultiBufferSource buffers, int light, int overlay) {
        CompoundTag tag = blockEntity instanceof CouplerBlockEntityView couplerBe ? couplerBe.endFaceMarkings() : null;
        if ((tag == null || tag.isEmpty()) && blockNbt != null && blockNbt.contains(Carriage25EndFaceMarkings.NBT_KEY, Tag.TAG_COMPOUND)) {
            tag = blockNbt.getCompound(Carriage25EndFaceMarkings.NBT_KEY);
        }
        Carriage25EndFaceMarkingsRenderer.render(Carriage25EndFaceMarkings.fromTag(tag), stack, buffers, light);
    }

    @Override public void attached(BlockState state, BlockEntity display, SnapshotCouplerAnimationParametersView parameters,
                                   float partialTick, boolean inWorld, PoseStack pose, Sink sink) {
        // 1. Deformable gangway bellows (free in world/uncoupled; shared contact plane when coupled).
        coupler.attached(state, display, parameters, partialTick, inWorld, pose, sink);

        // 2. Swingable endface door hinged on the +X (left-from-outside) edge, swinging outward toward -Z.
        float rawProgress = display instanceof CouplerBlockEntityView entity
                ? entity.coverProgress(partialTick)
                : (state.getOptionalValue(BlockStateProperties.OPEN).orElse(false) ? 1f : 0f);
        float progress = rawProgress * rawProgress * (3f - 2f * rawProgress);
        pose.pushPose();
        pose.translate(DOOR_HINGE_X, 0, DOOR_HINGE_Z);
        pose.mulPose(Axis.YP.rotationDegrees(DOOR_OPEN_ANGLE * progress));
        pose.translate(-DOOR_HINGE_X, 0, -DOOR_HINGE_Z);
        sink.drawShell(DOOR, pose);
        pose.popPose();

        // 3. Inter-car electrical cables and brake air hose: hidden before assembly;
        //    shown automatically when assembled and coupled to another 25G DC600V end face.
        if (inWorld || parameters == null || !parameters.coupled() || parameters.partnerPose() == null) return;
        var partner = parameters.partnerPose();
        if (partner.state() == null || !ENDFACE_BLOCK_ID.equals(partner.state().block())) return;

        // Each coupled end face renders its own 4 side cables from its -X sockets across to the
        // facing partner's +X sockets, so both left and right sides of the gap carry full cabling.
        renderCable(CABLE_EMPTY, Carriage25EndFaceCableGeometry.EMPTY, partner, pose, sink);
        renderCable(CABLE_DC600, Carriage25EndFaceCableGeometry.DC600, partner, pose, sink);
        renderCable(CABLE_CONTROL, Carriage25EndFaceCableGeometry.CONTROL, partner, pose, sink);
        renderCable(CABLE_110V, Carriage25EndFaceCableGeometry.POWER_110V, partner, pose, sink);

        // The single central brake air hose is rendered once by one stable owner.
        if (parameters.endpoint().compareTo(partner.endpoint()) < 0) {
            renderCable(AIR_HOSE, Carriage25EndFaceCableGeometry.AIR_HOSE, partner, pose, sink);
        }
    }

    private static void renderCable(PartialModel model, CableDeformation.RestShape shape,
                                    SnapshotCouplerAnimationPartnerPoseView partner, PoseStack pose, Sink sink) {
        var start = shape.start();
        var rotation = partner.rotation();
        var origin = partner.origin();
        // Mirror across X = 0.5 in partner's north-facing model space to land on the opposite-side socket.
        Vector3f partnerSocket = new Vector3f(1f - start.position().x(), start.position().y(), start.position().z());
        Vector3f endPosition = partnerSocket.rotate(rotation)
                .add((float) origin.x(), (float) origin.y(), (float) origin.z());
        Vector3f endUp = new Vector3f(shape.end().up()).rotateY(-(float) Math.PI).rotate(rotation);
        var end = new CableDeformation.Endpoint(
                endPosition,
                new Vector3f(start.tangent()).rotate(rotation).negate(),
                endUp);
        Vector3f sag = shape.sagDirection();
        Vector3f sharedSag = new Vector3f(sag).add(new Vector3f(sag).rotateY(-(float) Math.PI).rotate(rotation));
        if (sharedSag.lengthSquared() > 1e-8f) sag = sharedSag.normalize();
        sink.cable(model, pose, CableDeformation.solve(shape, start, end, sag));
    }
}
