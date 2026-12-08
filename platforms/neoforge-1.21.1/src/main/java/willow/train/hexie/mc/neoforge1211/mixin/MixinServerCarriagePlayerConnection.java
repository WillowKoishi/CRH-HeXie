package willow.train.hexie.mc.neoforge1211.mixin;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.stats.Stats;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.CarriagePlayerConnectionAccess;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;

/**
 * Trusting server connection hook for pure-client carriage collision/following (zero server collision checks):
 * delegates handoff suppression, teleport cancellation, and restore/dismount state strictly to
 * {@link ServerCarriagePlayerManager} / {@code :core ServerCarriagePlayerTracker}, while applying
 * client-resolved carriage movement and vanilla anti-kick resets cleanly on {@link ServerGamePacketListenerImpl}.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MixinServerCarriagePlayerConnection implements CarriagePlayerConnectionAccess {
    @Shadow public ServerPlayer player;
    @Shadow private int aboveGroundTickCount;
    @Shadow private boolean clientIsFloating;
    @Shadow public abstract void resetPosition();
    @Shadow private boolean updateAwaitingTeleport() { throw new AssertionError(); }

    @Unique private boolean hexie$restoreTeleporting;

    @Unique
    private boolean hexie$isOnCarriageOrSeat() {
        return player != null && (ServerCarriagePlayerManager.isCarried(player.getUUID())
                || (player.getVehicle() instanceof HexieSeatEntity seat && seat.attachedCarriageId().isPresent()));
    }

    @Inject(method = "tick()V", at = @At("HEAD"))
    private void hexie$resetFloatingHead(CallbackInfo ci) {
        if (hexie$isOnCarriageOrSeat()) {
            aboveGroundTickCount = 0;
            clientIsFloating = false;
        }
    }

    @Inject(method = "tick()V", at = @At("TAIL"))
    private void hexie$resetFloatingTail(CallbackInfo ci) {
        if (hexie$isOnCarriageOrSeat()) {
            aboveGroundTickCount = 0;
            clientIsFloating = false;
        }
    }

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
            shift = At.Shift.AFTER), cancellable = true)
    private void hexie$ordinaryMovement(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        if (ServerCarriagePlayerManager.onVanillaMovePacket(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "teleport(DDDFFLjava/util/Set;)V", at = @At("HEAD"))
    private void hexie$endCarriageMovement(double x, double y, double z, float yaw, float pitch,
                                           Set<RelativeMovement> relative, CallbackInfo ci) {
        ServerCarriagePlayerManager.onServerTeleport(player, hexie$restoreTeleporting);
    }

    @Override
    public boolean hexie$updateAwaitingTeleport() {
        return updateAwaitingTeleport();
    }

    @Override
    public boolean hexie$canCarry() {
        // Custom movement replaces handleMovePlayer, so it must also drive vanilla's
        // pending-teleport resend timer while waiting for its normal acknowledgement.
        return ServerCarriagePlayerManager.canCarry(player.getUUID(), updateAwaitingTeleport());
    }

    @Override
    public void hexie$grounded() {
        aboveGroundTickCount = 0;
        clientIsFloating = false;
    }

    @Override
    public boolean hexie$acceptCarriageMovement(Vec3 worldPos, Vec3 localMovement, Vec3 worldMovement,
                                                float worldYaw, float pitch, boolean onGround) {
        if (!hexie$canCarry()) return false;
        boolean jumped = player.onGround() && !onGround && localMovement.y > 0.0;
        player.absMoveTo(worldPos.x, worldPos.y, worldPos.z, Mth.wrapDegrees(worldYaw), Mth.wrapDegrees(pitch));
        player.setDeltaMovement(localMovement);
        player.setKnownMovement(worldMovement);
        player.setOnGround(onGround);
        player.mainSupportingBlockPos = Optional.empty();
        ((EntityAccessor) player).hexie$setOnGroundNoBlocks(onGround);
        if (onGround && player.isFallFlying()) {
            player.stopFallFlying();
        }

        if (onGround) {
            if (player.fallDistance > 0.0f) {
                player.causeFallDamage(player.fallDistance, 1.0f, player.damageSources().fall());
            }
            player.resetFallDistance();
        } else if (localMovement.y < 0.0) {
            player.fallDistance -= (float) localMovement.y;
        }
        if (!player.isAlive() || player.isChangingDimension() || !hexie$canCarry()) return false;
        if (localMovement.y > 0.0) player.resetFallDistance();
        if (onGround) player.tryResetCurrentImpulseContext();
        if (jumped) {
            player.awardStat(Stats.JUMP);
            player.causeFoodExhaustion(player.isSprinting() ? 0.2f : 0.05f);
            CommonHooks.onLivingJump(player);
        }
        player.checkMovementStatistics(localMovement.x, localMovement.y, localMovement.z);
        if (!player.isAlive() || player.isChangingDimension() || !hexie$canCarry()) return false;

        player.serverLevel().getChunkSource().move(player);
        resetPosition();
        hexie$grounded();
        return true;
    }

    @Override
    public void hexie$projectIdleCarriagePose(Vec3 worldPos, float worldYaw) {
        if (!hexie$canCarry()) return;
        player.absMoveTo(worldPos.x, worldPos.y, worldPos.z, Mth.wrapDegrees(worldYaw), player.getXRot());
        player.serverLevel().getChunkSource().move(player);
        resetPosition();
        hexie$grounded();
    }

    @Override
    public void hexie$beginCarriageDismount(UUID carriageId) {
        ServerCarriagePlayerManager.onPlayerDismountedSeat(player, carriageId, null, null);
    }

    @Override
    public void hexie$acknowledgeCarriageRestore(long token) {
        ServerCarriagePlayerManager.handleRestoreAck(player, token);
    }

    @Override
    public boolean hexie$wasCarriedBy(UUID carriageId) {
        return ServerCarriagePlayerManager.wasCarriedBy(player.getUUID(), carriageId);
    }

    @Override
    public void hexie$forgetCarriage() {
        ServerCarriagePlayerManager.detachPlayer(player, true);
    }

    @Override
    public boolean hexie$isAwaitingRestore() {
        return ServerCarriagePlayerManager.isAwaitingRestore(player.getUUID());
    }

    @Override
    public void hexie$setRestoreTeleporting(boolean active) {
        hexie$restoreTeleporting = active;
    }

    @Override
    public boolean hexie$isRestoreTeleporting() {
        return hexie$restoreTeleporting;
    }
}
