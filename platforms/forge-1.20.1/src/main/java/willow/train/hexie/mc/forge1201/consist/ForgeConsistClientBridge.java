package willow.train.hexie.mc.forge1201.consist;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.BogeyLinkMath;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.graph.ActionGroupGraph;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;

/**
 * Thin MC 1.20.1 client consist pose receiver submitting Z4 motion-interpolated {@link ActionGroupFrame}s
 * strictly through API-6 ({@link HexieCore#renderer()}). Mirror-symmetric with NeoForge 1.21.1.
 */
public final class ForgeConsistClientBridge {
    private static final Map<UUID, ClientCarriagePose> PREV_POSES = new ConcurrentHashMap<>();
    private static final Map<UUID, ClientCarriagePose> CURR_POSES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> ACTIVE_GROUPS = new HashMap<>();
    private static long frameCounter = 0L;

    private ForgeConsistClientBridge() {}

    public static void install() {
        HexieCore.network().register(PacketDirection.S2C, TrainSimulationWorld.POSE_SYNC_S2C, (ctx, payload) -> {
            List<ClientCarriagePose> decoded = TrainSimulationWorld.decodePoseSyncPayload(payload);
            Map<UUID, ClientCarriagePose> next = new LinkedHashMap<>(decoded.size());
            for (ClientCarriagePose p : decoded) {
                next.put(p.carriageId(), p);
            }
            PREV_POSES.clear();
            PREV_POSES.putAll(CURR_POSES);
            CURR_POSES.clear();
            CURR_POSES.putAll(next);
        });
        MinecraftForge.EVENT_BUS.addListener(ForgeConsistClientBridge::onClientTick);
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> clear());
    }

    public static void clear() {
        PREV_POSES.clear();
        CURR_POSES.clear();
        ACTIVE_GROUPS.clear();
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (CURR_POSES.isEmpty() && ACTIVE_GROUPS.isEmpty()) return;
        frameCounter++;
        RenderSubmission.Builder builder = RenderSubmission.builder(RenderSubmission.SOURCE_CONSIST, frameCounter, 0.0f);

        for (ClientCarriagePose curr : CURR_POSES.values()) {
            ClientCarriagePose prev = PREV_POSES.get(curr.carriageId());
            long bodyGid = ActionGroupId.forCarriageBody(curr.carriageId());
            ACTIVE_GROUPS.put(curr.carriageId(), bodyGid);

            RenderPose currPose = ActionGroupGraph.toRenderPose(curr.bodyPose());
            Optional<RenderPose> prevPose = prev == null
                    ? Optional.empty() : Optional.of(ActionGroupGraph.toRenderPose(prev.bodyPose()));

            builder.addGroup(new ActionGroupFrame(
                    bodyGid,
                    ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.CARRIAGE_BODY,
                    1L,
                    currPose,
                    prevPose,
                    List.of(),
                    InstanceParams.DEFAULT));

            for (ClientCarriagePose.BogeySample b : curr.bogeys().values()) {
                long bogeyGid = ActionGroupId.forBogey(curr.carriageId(), b.bogeyId());
                RenderPose bCurr = bogeyPose(b);
                Optional<RenderPose> bPrev = prev != null && prev.bogeys().containsKey(b.bogeyId())
                        ? Optional.of(bogeyPose(prev.bogeys().get(b.bogeyId()))) : Optional.empty();
                Mat4 bodyInBogey = BogeyLinkMath.relativeBodyInBogey(
                        bCurr.translation(), bCurr.rotation(),
                        currPose.translation(), currPose.rotation());
                List<ModelPartRef> bParts = BogeyRenderEmitter.emitParts(
                        b.modelId(), 0.0, b.reversed(), bodyInBogey, true, curr.speedMps(), 28.0, null, false);
                builder.addGroup(new ActionGroupFrame(
                        bogeyGid,
                        ActionGroupFrame.ROOT_PARENT,
                        ActionGroupFrame.GroupKind.BOGEY,
                        frameCounter,
                        bCurr,
                        bPrev,
                        bParts,
                        InstanceParams.DEFAULT));
            }
        }

        ACTIVE_GROUPS.entrySet().removeIf(e -> {
            if (!CURR_POSES.containsKey(e.getKey())) {
                builder.removeGroup(e.getValue());
                return true;
            }
            return false;
        });

        HexieCore.renderer().submit(builder.build());
    }

    private static RenderPose bogeyPose(ClientCarriagePose.BogeySample b) {
        Vec pos = new Vec(b.position().x(), b.position().y(), b.position().z());
        Vec tan = new Vec(b.tangent().x(), b.tangent().y(), b.tangent().z());
        Vec up = new Vec(b.up().x(), b.up().y(), b.up().z());
        double tLen = tan.length();
        Vec back = tLen > 1e-9 ? tan.scale(-1.0 / tLen) : new Vec(0, 0, 1);
        double uLen = up.length();
        Vec uNorm = uLen > 1e-9 ? up.scale(1.0 / uLen) : new Vec(0, 1, 0);
        Vec rRaw = uNorm.cross(back);
        double rLen = rRaw.length();
        Vec right = rLen > 1e-9 ? rRaw.scale(1.0 / rLen) : new Vec(1, 0, 0);
        return RenderPose.rigid(pos, Quat.fromBasis(right, back.cross(right), back));
    }
}
