package willow.train.hexie.compat.create.blocks;

import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.compat.create.HexieCreateCompatMod;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries.TrackBed;

/** C2S request to paint a curved track's ballast bed using the block held in the player's main hand. */
public record TrackBallastPacket(BlockPos origin, BlockPos target, int segment) implements CustomPacketPayload {
    public static final Type<TrackBallastPacket> TYPE =
            new Type<>(HexieCreateCompatMod.hexieId("track_ballast"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TrackBallastPacket> CODEC = StreamCodec.of(
            (buf, packet) -> {
                buf.writeBlockPos(packet.origin);
                buf.writeBlockPos(packet.target);
                buf.writeVarInt(packet.segment);
            },
            buf -> new TrackBallastPacket(buf.readBlockPos(), buf.readBlockPos(), buf.readVarInt()));

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            var level = player.serverLevel();
            var texture = TrackBallast.fillState(player, player.getMainHandItem());
            if (texture == null || !level.hasChunkAt(origin) || !level.hasChunkAt(target)
                    || !level.mayInteract(player, origin) || !level.mayInteract(player, target)
                    || !(level.getBlockEntity(origin) instanceof TrackBlockEntity track)) {
                return;
            }
            var curve = track.getConnections().get(target);
            if (curve == null || CreateTrackRegistries.bed(curve.getMaterial()) != TrackBed.BALLAST
                    || segment < 0 || segment > curve.getSegmentCount()) {
                return;
            }
            var hit = curve.getPosition(curve.getSegmentT(segment))
                    .add(0, CreateTrackRegistries.surfaceHeight(curve.getMaterial()), 0);
            if (!player.canInteractWithBlock(BlockPos.containing(hit), 1)) {
                return;
            }
            var eye = player.getEyePosition();
            var delta = hit.subtract(eye);
            if (delta.lengthSqr() > 1e-6 && player.getLookAngle().dot(delta.normalize()) < 0.7) {
                return;
            }
            var obstruction = level.clip(new ClipContext(
                    eye, hit, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (obstruction.getType() != HitResult.Type.MISS
                    && obstruction.getLocation().distanceTo(eye) + 1 < delta.length()) {
                return;
            }
            TrackBallast.paint(track, target, texture);
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
