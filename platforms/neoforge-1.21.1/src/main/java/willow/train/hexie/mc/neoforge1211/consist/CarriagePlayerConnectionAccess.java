package willow.train.hexie.mc.neoforge1211.consist;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Mixin duck interface on {@code ServerGamePacketListenerImpl} preserving the
 * {@code CarriedPlayerConnection} contract while delegating handoff state to {@code :core}
 * {@code ServerCarriagePlayerTracker}.
 */
public interface CarriagePlayerConnectionAccess {
    /** Drives vanilla's pending-teleport resend timer; true while awaiting a vanilla teleport ACK. */
    boolean hexie$updateAwaitingTeleport();

    /** True iff not awaiting vanilla teleport ACK and not awaiting carriage login restore ACK. */
    boolean hexie$canCarry();

    /** Resets vanilla floating / above-ground anti-kick counters. */
    void hexie$grounded();

    /**
     * Accepts client-resolved carriage movement onto the server player (zero server collision
     * validation): applies {@code absMoveTo}, {@code setDeltaMovement(worldMovement)},
     * {@code setKnownMovement(worldMovement)}, {@code setOnGround(onGround)},
     * {@code mainSupportingBlockPos = Optional.empty()}, {@code onGroundNoBlocks = onGround},
     * relative fall distance/damage, jump/movement stats, chunk-tracker move,
     * {@code resetPosition()}, and {@link #hexie$grounded()}.
     */
    boolean hexie$acceptCarriageMovement(
            Vec3 worldPos,
            Vec3 localMovement,
            Vec3 worldMovement,
            float worldYaw,
            float pitch,
            boolean onGround);

    /**
     * Lightweight rigid server-tick pose projection keeping an idle standing player's world
     * position and chunk tracker aligned with a moving carriage (zero collision validation).
     */
    void hexie$projectIdleCarriagePose(Vec3 worldPos, float worldYaw);

    /** Arms seat-dismount handoff for {@code carriageId} and resets anti-kick counters. */
    void hexie$beginCarriageDismount(UUID carriageId);

    /** Completes a pending login restore handoff when {@code token} matches. */
    void hexie$acknowledgeCarriageRestore(long token);

    /** True iff {@code ServerCarriagePlayerTracker} remembers {@code carriageId} for this player. */
    boolean hexie$wasCarriedBy(UUID carriageId);

    /** Clears standing carriage following and remembered exit grants on this connection. */
    void hexie$forgetCarriage();

    /** True iff this connection is awaiting a login carriage restore acknowledgement. */
    boolean hexie$isAwaitingRestore();

    /** Marks a server-initiated restore teleport so the teleport hook does not cancel restoration. */
    void hexie$setRestoreTeleporting(boolean active);

    /** True iff a server-initiated restore teleport is currently in flight on this connection. */
    boolean hexie$isRestoreTeleporting();
}
