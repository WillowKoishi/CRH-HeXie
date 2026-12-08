package willow.train.hexie.running.bogey;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.text.TextSpec;

/**
 * Pure-Java server-authoritative Harmony Wrench session controller and client hold/slider state machine,
 * faithfully porting {@code FloorSwitcherItem}, {@code FloorSwitcherSettings}, {@code FloorSwitcherTargets},
 * {@code FloorHeightPacket}, {@code FloorSwitcherClient}, and {@code FloorHeightSettingsScreen}.
 *
 * <h3>Server-Authoritative Security Model (Directive 4)</h3>
 * <ul>
 *   <li>Server-side {@code pending} and {@code configuring} maps are keyed by player {@link UUID} and own
 *       the authoritative {@link PendingTarget} (hand, hotbar slot, tool identity, dimension, optional
 *       running {@code carriageId}, {@code targetCell}, {@link Slider}, and {@code doorTarget}).</li>
 *   <li>Incoming {@link WrenchProtocol.ApplyMsg} packets NEVER supply {@code carriageId} or
 *       {@code targetCell}; every confirmation/cancellation validates dimension, hand, hotbar slot,
 *       tool identity, mode, value bounds, and platform reach/chunk/permission checks via
 *       {@link TargetAccessValidator}.</li>
 *   <li>{@link #onPlayerDisconnect(UUID)} and {@link #onServerStopping()} / {@link #clearAll()} clear
 *       all per-player entries cleanly ({@code D4-7}).</li>
 *   <li>ZERO coupling to {@code CarriageAssemblyBench}.</li>
 * </ul>
 */
public final class WrenchSessionController {
    /** Exact hold duration in ticks before opening the value slider ({@code FloorSwitcherItem.HOLD_TICKS}). */
    public static final int HOLD_TICKS = 10;
    /** Exact item use duration in ticks ({@code FloorSwitcherItem.USE_DURATION}). */
    public static final int USE_DURATION = 72000;
    /** Vanilla offhand inventory slot index ({@code Inventory.SLOT_OFFHAND}). */
    public static final int SLOT_OFFHAND = 40;
    public static final int MIN_HOTBAR_SLOT = 0;
    public static final int MAX_HOTBAR_SLOT = 8;

    /** Reach padding for static block targets ({@code player.canInteractWithBlock(pos, 1)}). */
    public static final double STATIC_REACH_MARGIN = 1.0;
    /** Reach radius for running carriage bogey targets ({@code SnapshotFloorInteraction}: {@code 4.0}). */
    public static final double CARRIAGE_REACH_BLOCKS = 4.0;

    /** Sentinel value indicating tool stack identity check is omitted (e.g., synthetic tests). */
    public static final int NO_TOOL_IDENTITY = 0;

    public static final TextSpec LONGITUDINAL_FAILED_MESSAGE =
            TextSpec.translatable("gui.hexie.bogey_offset.failed");

    /**
     * Harmony Wrench modes matching {@code FloorSwitcherItemMode} verbatim.
     * Persisted tool cycle on Shift+Right-Click is strictly {@code HEIGHT -> LONGITUDINAL -> REVERSE -> HEIGHT};
     * {@link #DOOR_DIRECTION} is transient for CRH2A passenger doors only.
     */
    public enum Mode {
        HEIGHT,
        LONGITUDINAL,
        DOOR_DIRECTION,
        REVERSE;

        /** Shift+Right-Click tool cycle: {@code HEIGHT -> LONGITUDINAL -> REVERSE -> HEIGHT}. */
        public Mode nextToolMode() {
            return switch (this) {
                case HEIGHT -> LONGITUDINAL;
                case LONGITUDINAL -> REVERSE;
                case REVERSE, DOOR_DIRECTION -> HEIGHT;
            };
        }

        public boolean isSliderMode() {
            return this == HEIGHT || this == LONGITUDINAL || this == DOOR_DIRECTION;
        }

        public int sliderModeOrdinal() {
            return switch (this) {
                case HEIGHT -> WrenchProtocol.MODE_HEIGHT;
                case LONGITUDINAL -> WrenchProtocol.MODE_LONGITUDINAL;
                case DOOR_DIRECTION -> WrenchProtocol.MODE_DOOR_DIRECTION;
                case REVERSE -> throw new IllegalStateException("REVERSE mode does not use a value slider");
            };
        }

        public boolean validValue(int value) {
            return switch (this) {
                case HEIGHT -> BogeyTuning.validHeight(value);
                case LONGITUDINAL -> BogeyTuning.validLongitudinal(value);
                case DOOR_DIRECTION -> value == 0 || value == 1;
                case REVERSE -> false;
            };
        }

        public static Mode fromSliderModeOrdinal(int ordinal) {
            return switch (ordinal) {
                case WrenchProtocol.MODE_HEIGHT -> HEIGHT;
                case WrenchProtocol.MODE_LONGITUDINAL -> LONGITUDINAL;
                case WrenchProtocol.MODE_DOOR_DIRECTION -> DOOR_DIRECTION;
                default -> throw new IllegalArgumentException("Invalid slider mode ordinal: " + ordinal);
            };
        }

        /** Decodes persisted wrench item NBT flags verbatim from {@code FloorSwitcherSettings.mode}. */
        public static Mode fromToolFlags(boolean longitudinalMode, boolean reverseMode) {
            if (reverseMode) return REVERSE;
            return longitudinalMode ? LONGITUDINAL : HEIGHT;
        }
    }

    /** Pressed target's slider mode and initial value ({@code FloorSwitcherItem.Slider}). */
    public record Slider(Mode mode, int value) {
        public Slider {
            Objects.requireNonNull(mode, "mode");
            if (!mode.isSliderMode()) {
                throw new IllegalArgumentException("Slider requires HEIGHT, LONGITUDINAL, or DOOR_DIRECTION: " + mode);
            }
            value = clampValue(mode, value);
        }
    }

    /**
     * Authoritative server-side interaction target bound when the player starts using the wrench.
     *
     * @param offhand          true for offhand, false for main hand
     * @param hotbarSlot       authoritative slot ({@code 0..8} for main hand, {@link #SLOT_OFFHAND} for offhand)
     * @param toolIdentityHash non-zero server-side identity token for the held {@code ItemStack}
     *                         (via {@link #toolIdentity(Object)}), or {@link #NO_TOOL_IDENTITY} to skip
     * @param dimensionId      dimension identifier where the press started
     * @param carriageId       running carriage UUID, or {@code null} for static world targets
     * @param targetCell       world cell (static) or carriage-local cell (running carriage)
     * @param slider           initial slider mode and value captured on press
     * @param doorTarget       true iff targeting a CRH2A passenger door
     */
    public record PendingTarget(
            boolean offhand,
            int hotbarSlot,
            int toolIdentityHash,
            String dimensionId,
            UUID carriageId,
            Cell targetCell,
            Slider slider,
            boolean doorTarget
    ) {
        public PendingTarget {
            Objects.requireNonNull(dimensionId, "dimensionId");
            if (dimensionId.isBlank()) {
                throw new IllegalArgumentException("dimensionId must not be blank");
            }
            Objects.requireNonNull(targetCell, "targetCell");
            Objects.requireNonNull(slider, "slider");
            if (doorTarget) {
                if (carriageId != null) {
                    throw new IllegalArgumentException("CRH2A passenger door target cannot specify a carriageId");
                }
                if (slider.mode() != Mode.DOOR_DIRECTION) {
                    throw new IllegalArgumentException("Door target requires DOOR_DIRECTION mode");
                }
            } else if (slider.mode() == Mode.DOOR_DIRECTION) {
                throw new IllegalArgumentException("Bogey target cannot use DOOR_DIRECTION mode");
            }
        }

        public boolean isCarriageTarget() {
            return carriageId != null;
        }

        public boolean isStaticTarget() {
            return carriageId == null;
        }
    }

    /** Platform-supplied player and held-tool snapshot for server validation (zero MC imports). */
    public record PlayerContext(
            UUID playerId,
            boolean spectator,
            boolean mayBuild,
            String dimensionId,
            int selectedHotbarSlot,
            boolean holdingWrenchInHand,
            int heldToolIdentityHash,
            Mode heldToolMode,
            int heldToolSettingValue
    ) {
        public PlayerContext {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(dimensionId, "dimensionId");
            Objects.requireNonNull(heldToolMode, "heldToolMode");
        }
    }

    /**
     * Platform callback validating world/entity reach and permissions for a server-authoritative target
     * (static: {@code hasChunkAt && mayInteract && canInteractWithBlock(pos, 1)}; running carriage:
     * entity/consist alive and within {@link #CARRIAGE_REACH_BLOCKS}).
     */
    @FunctionalInterface
    public interface TargetAccessValidator {
        boolean canAccess(PendingTarget target);
    }

    /** Outcome of handling an incoming {@link WrenchProtocol.ApplyMsg} on the server. */
    public record PacketDecision(
            Kind kind,
            boolean accepted,
            boolean updateWrenchItem,
            Mode mode,
            int value,
            PendingTarget target
    ) {
        public enum Kind {
            REJECTED,
            OPENED,
            CANCELLED,
            APPLY_WRENCH_ONLY,
            APPLY_WRENCH_AND_TARGET,
            APPLY_DOOR_DIRECTION
        }

        public static PacketDecision rejected() {
            return new PacketDecision(Kind.REJECTED, false, false, null, 0, null);
        }

        public static PacketDecision opened() {
            return new PacketDecision(Kind.OPENED, true, false, null, 0, null);
        }

        public static PacketDecision cancelled() {
            return new PacketDecision(Kind.CANCELLED, true, false, null, 0, null);
        }

        public static PacketDecision applyWrenchOnly(Mode mode, int value) {
            return new PacketDecision(Kind.APPLY_WRENCH_ONLY, true, true, mode, value, null);
        }

        public static PacketDecision applyWrenchAndTarget(Mode mode, int value, PendingTarget target) {
            return new PacketDecision(Kind.APPLY_WRENCH_AND_TARGET, true, true, mode, value, target);
        }

        public static PacketDecision applyDoorDirection(PendingTarget target, int value) {
            return new PacketDecision(Kind.APPLY_DOOR_DIRECTION, true, false, Mode.DOOR_DIRECTION, value, target);
        }
    }

    /** Outcome of handling {@code releaseUsing} on the server. */
    public record ReleaseDecision(
            Kind kind,
            PendingTarget target,
            Mode mode,
            int value
    ) {
        public enum Kind {
            NONE,
            REJECTED,
            PROMOTED_TO_CONFIGURING,
            APPLY_TARGET,
            TOGGLE_DOOR_FRAME
        }

        public static ReleaseDecision none() {
            return new ReleaseDecision(Kind.NONE, null, null, 0);
        }

        public static ReleaseDecision rejected() {
            return new ReleaseDecision(Kind.REJECTED, null, null, 0);
        }

        public static ReleaseDecision promotedToConfiguring(PendingTarget target) {
            return new ReleaseDecision(Kind.PROMOTED_TO_CONFIGURING, target, target.slider().mode(), target.slider().value());
        }

        public static ReleaseDecision applyTarget(PendingTarget target, Mode mode, int value) {
            return new ReleaseDecision(Kind.APPLY_TARGET, target, mode, value);
        }

        public static ReleaseDecision toggleDoorFrame(PendingTarget target) {
            return new ReleaseDecision(Kind.TOGGLE_DOOR_FRAME, target, Mode.DOOR_DIRECTION, 0);
        }
    }

    /** Action emitted by {@link ClientSession#tickClient} or {@link ClientSession#onServerOpenSlider}. */
    public record OpenSliderRequest(
            boolean offhand,
            int hotbarSlot,
            Slider slider,
            WrenchProtocol.ApplyMsg openHandshakePacket
    ) {
        public OpenSliderRequest {
            Objects.requireNonNull(slider, "slider");
        }
    }

    // Server-only authoritative temporary interaction maps (verbatim FloorSwitcherTargets.PENDING / CONFIGURING)
    private final Map<UUID, PendingTarget> pending = new ConcurrentHashMap<>();
    private final Map<UUID, PendingTarget> configuring = new ConcurrentHashMap<>();

    /** Computes a non-zero identity token for a platform tool instance (or {@link #NO_TOOL_IDENTITY} if null). */
    public static int toolIdentity(Object toolInstance) {
        if (toolInstance == null) return NO_TOOL_IDENTITY;
        int h = System.identityHashCode(toolInstance);
        return h == NO_TOOL_IDENTITY ? 1 : h;
    }

    // -------------------------------------------------------------------------
    // Server-Authoritative Session Lifecycle
    // -------------------------------------------------------------------------

    /** Registers a newly pressed target on the server, clearing any stale session first. */
    public void beginPending(UUID playerId, PendingTarget target) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(target, "target");
        cancelPending(playerId);
        pending.put(playerId, target);
    }

    /** Clears any pending/configuring target when beginning an air use ({@code FloorSwitcherTargets.beginUsing(player, hand)}). */
    public void beginAirUse(UUID playerId) {
        cancelPending(playerId);
    }

    /**
     * Moves an active pending target from {@code pending} into {@code configuring} (idempotent if already
     * moved), keeping it out of the short-release path even under low server TPS.
     */
    public Optional<PendingTarget> beginConfiguration(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        PendingTarget target = pending.remove(playerId);
        if (target != null) {
            configuring.put(playerId, target);
            return Optional.of(target);
        }
        return Optional.empty();
    }

    /**
     * Advances server-side {@code onUseTick}: promotes a pending target into {@code configuring} once
     * {@code usedTicks >= HOLD_TICKS} and returns the newly promoted target (allowing the server to send
     * {@link WrenchProtocol#OPEN_SLIDER_S2C} for running carriage targets).
     */
    public Optional<PendingTarget> onUseTick(UUID playerId, int usedTicks) {
        Objects.requireNonNull(playerId, "playerId");
        if (usedTicks < HOLD_TICKS) {
            return Optional.empty();
        }
        return beginConfiguration(playerId);
    }

    /** Cancels and clears both pending and configuring sessions for {@code playerId}. */
    public void cancelPending(UUID playerId) {
        if (playerId == null) return;
        pending.remove(playerId);
        configuring.remove(playerId);
    }

    /** Peeks the player's current pending or configuring target without removing it. */
    public Optional<PendingTarget> peekTarget(UUID playerId) {
        if (playerId == null) return Optional.empty();
        PendingTarget target = pending.get(playerId);
        if (target == null) {
            target = configuring.get(playerId);
        }
        return Optional.ofNullable(target);
    }

    /** Returns the active slider for {@code playerId}, falling back to the held wrench's current mode/value. */
    public Slider configurationSlider(UUID playerId, Mode fallbackToolMode, int fallbackToolValue) {
        PendingTarget target = pending.get(playerId);
        if (target == null) target = configuring.get(playerId);
        if (target != null) return target.slider();
        Mode safeMode = (fallbackToolMode != null && fallbackToolMode.isSliderMode())
                ? fallbackToolMode
                : Mode.HEIGHT;
        return new Slider(safeMode, fallbackToolValue);
    }

    /** Builds the S2C running-carriage slider open handshake for a promoted {@link PendingTarget}. */
    public static WrenchProtocol.OpenSliderMsg createOpenSliderPacket(PendingTarget target) {
        Objects.requireNonNull(target, "target");
        return new WrenchProtocol.OpenSliderMsg(
                target.offhand(),
                target.hotbarSlot(),
                target.slider().mode().sliderModeOrdinal(),
                target.slider().value());
    }

    /**
     * Authoritatively validates and dispatches an incoming {@link WrenchProtocol.ApplyMsg} on the server,
     * preserving 1:1 {@code FloorHeightPacket.applyTo} + {@code FloorSwitcherTargets} validation semantics.
     */
    public PacketDecision handlePacket(
            PlayerContext ctx,
            WrenchProtocol.ApplyMsg msg,
            TargetAccessValidator validator) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(msg, "msg");
        Objects.requireNonNull(validator, "validator");

        if (ctx.spectator() || !ctx.mayBuild()) {
            return PacketDecision.rejected();
        }
        int expectedSlot = msg.offhand() ? SLOT_OFFHAND : ctx.selectedHotbarSlot();
        if (msg.hotbarSlot() != expectedSlot
                || (!msg.offhand() && (msg.hotbarSlot() < MIN_HOTBAR_SLOT || msg.hotbarSlot() > MAX_HOTBAR_SLOT))
                || !ctx.holdingWrenchInHand()) {
            return PacketDecision.rejected();
        }

        UUID playerId = ctx.playerId();
        WrenchProtocol.Action action = msg.action();

        // 1. CRH2A passenger door direction confirmation (never writes to wrench item)
        if (action == WrenchProtocol.Action.CONFIRM_DOOR_DIRECTION) {
            PendingTarget target = configuring.get(playerId);
            if (target == null || !target.doorTarget() || target.offhand() != msg.offhand()
                    || (msg.value() != 0 && msg.value() != 1)) {
                return PacketDecision.rejected();
            }
            configuring.remove(playerId);
            if (!canUseTarget(ctx, target, msg.offhand(), msg.hotbarSlot()) || !validator.canAccess(target)) {
                return PacketDecision.rejected();
            }
            return PacketDecision.applyDoorDirection(target, msg.value());
        }

        // 2. Mode & value validation (exact FloorHeightPacket.java:44-46)
        Mode activeMode = activeConfigurationMode(playerId, ctx.heldToolMode());
        if (activeMode == Mode.DOOR_DIRECTION) {
            if (action == WrenchProtocol.Action.CONFIRM || (msg.value() != 0 && msg.value() != 1)) {
                return PacketDecision.rejected();
            }
        } else if (!ctx.heldToolMode().validValue(msg.value())) {
            return PacketDecision.rejected();
        }

        // 3. OPEN handshake (retains target outside short-release path)
        if (action == WrenchProtocol.Action.OPEN) {
            beginConfiguration(playerId);
            return PacketDecision.opened();
        }

        // 4. CANCEL handshake
        if (action == WrenchProtocol.Action.CANCEL) {
            cancelPending(playerId);
            return PacketDecision.cancelled();
        }

        // 5. CONFIRM: always updates wrench setting; applies to authoritative configuring target if valid
        PendingTarget target = configuring.remove(playerId);
        if (target != null
                && !target.doorTarget()
                && target.offhand() == msg.offhand()
                && canUseTarget(ctx, target, msg.offhand(), msg.hotbarSlot())
                && target.slider().mode() == ctx.heldToolMode()
                && ctx.heldToolMode().validValue(msg.value())
                && validator.canAccess(target)) {
            return PacketDecision.applyWrenchAndTarget(ctx.heldToolMode(), msg.value(), target);
        }
        return PacketDecision.applyWrenchOnly(ctx.heldToolMode(), msg.value());
    }

    /**
     * Authoritatively handles server-side {@code releaseUsing}, verbatim from {@code FloorSwitcherTargets.release}:
     * long holds ({@code held == true}) promote the target to {@code configuring}; short releases apply
     * the wrench's stored setting (or toggle CRH2A passenger door frame) after full validation.
     */
    public ReleaseDecision handleRelease(
            PlayerContext ctx,
            boolean offhand,
            int hotbarSlot,
            boolean held,
            TargetAccessValidator validator) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(validator, "validator");

        PendingTarget target = pending.remove(ctx.playerId());
        if (target == null) {
            return ReleaseDecision.none();
        }
        if (held) {
            configuring.put(ctx.playerId(), target);
            return ReleaseDecision.promotedToConfiguring(target);
        }
        if (!canUseTarget(ctx, target, offhand, hotbarSlot) || !validator.canAccess(target)) {
            return ReleaseDecision.rejected();
        }
        if (target.doorTarget()) {
            return ReleaseDecision.toggleDoorFrame(target);
        }
        if (target.slider().mode() != ctx.heldToolMode()
                || !ctx.heldToolMode().validValue(ctx.heldToolSettingValue())) {
            return ReleaseDecision.rejected();
        }
        return ReleaseDecision.applyTarget(target, target.slider().mode(), ctx.heldToolSettingValue());
    }

    /** Clears all server sessions for a disconnected player ({@code D4-7}). */
    public void onPlayerDisconnect(UUID playerId) {
        cancelPending(playerId);
    }

    /** Clears all server sessions on server stop ({@code D4-7}). */
    public void onServerStopping() {
        clearAll();
    }

    /** Clears all pending and configuring session maps ({@code D4-7}). */
    public void clearAll() {
        pending.clear();
        configuring.clear();
    }

    public int pendingCount() {
        return pending.size();
    }

    public int configuringCount() {
        return configuring.size();
    }

    private Mode activeConfigurationMode(UUID playerId, Mode fallbackToolMode) {
        PendingTarget target = pending.get(playerId);
        if (target == null) target = configuring.get(playerId);
        return target != null ? target.slider().mode() : fallbackToolMode;
    }

    private static boolean canUseTarget(
            PlayerContext ctx, PendingTarget target, boolean offhand, int hotbarSlot) {
        if (ctx.spectator() || !ctx.mayBuild() || !ctx.holdingWrenchInHand()) {
            return false;
        }
        int expectedSlot = offhand ? SLOT_OFFHAND : ctx.selectedHotbarSlot();
        if (hotbarSlot != expectedSlot
                || (!offhand && (hotbarSlot < MIN_HOTBAR_SLOT || hotbarSlot > MAX_HOTBAR_SLOT))) {
            return false;
        }
        if (target.offhand() != offhand || target.hotbarSlot() != hotbarSlot) {
            return false;
        }
        if (!target.dimensionId().equals(ctx.dimensionId())) {
            return false;
        }
        if (target.toolIdentityHash() != NO_TOOL_IDENTITY
                && ctx.heldToolIdentityHash() != NO_TOOL_IDENTITY
                && target.toolIdentityHash() != ctx.heldToolIdentityHash()) {
            return false;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Client-Side Hold & Slider Handshake State Machine (FloorSwitcherClient)
    // -------------------------------------------------------------------------

    /**
     * Pure-Java client-side hold tracker verbatim from {@code FloorSwitcherClient} and
     * {@code FloorSwitcherTargets.CLIENT_SETTINGS}. Separated from server maps so integrated-server
     * singleplayer never shares state between client and server threads.
     */
    public static final class ClientSession {
        private Slider clientSlider;
        private boolean waitingForRelease;

        public void beginUsing(Slider slider) {
            this.clientSlider = Objects.requireNonNull(slider, "slider");
        }

        public void cancelPending() {
            this.clientSlider = null;
        }

        public Slider configuration(Mode fallbackToolMode, int fallbackToolValue) {
            if (clientSlider != null) return clientSlider;
            Mode safeMode = (fallbackToolMode != null && fallbackToolMode.isSliderMode())
                    ? fallbackToolMode
                    : Mode.HEIGHT;
            return new Slider(safeMode, fallbackToolValue);
        }

        public boolean waitingForRelease() {
            return waitingForRelease;
        }

        /** True when {@code InteractionKeyMappingTriggered} must be suppressed to avoid Esc reopen loops. */
        public boolean shouldSuppressUseRestart() {
            return waitingForRelease;
        }

        /**
         * Advances client hold logic on each client post-tick (verbatim {@code FloorSwitcherClient.afterClientTick}).
         * Emits an {@link OpenSliderRequest} once per held press when {@code ticksUsingItem >= HOLD_TICKS}.
         */
        public Optional<OpenSliderRequest> tickClient(
                boolean hasPlayerAndLevel,
                boolean screenOpen,
                boolean sliderScreenOpen,
                boolean useKeyPhysicallyDown,
                boolean usingWrench,
                int ticksUsingItem,
                boolean offhand,
                int hotbarSlot,
                Mode fallbackToolMode,
                int fallbackToolValue) {
            if (!hasPlayerAndLevel) {
                reset();
                return Optional.empty();
            }
            if (waitingForRelease) {
                if (!sliderScreenOpen && !useKeyPhysicallyDown) {
                    waitingForRelease = false;
                }
                return Optional.empty();
            }
            if (screenOpen || !usingWrench || ticksUsingItem < HOLD_TICKS) {
                return Optional.empty();
            }
            Slider slider = clientSlider;
            if (slider == null) {
                if (fallbackToolMode == null || !fallbackToolMode.isSliderMode()) {
                    return Optional.empty();
                }
                slider = new Slider(fallbackToolMode, fallbackToolValue);
            }
            waitingForRelease = true;
            WrenchProtocol.ApplyMsg openPacket = new WrenchProtocol.ApplyMsg(
                    offhand, hotbarSlot, slider.value(), WrenchProtocol.Action.OPEN);
            return Optional.of(new OpenSliderRequest(offhand, hotbarSlot, slider, openPacket));
        }

        /** Handles server-initiated {@link WrenchProtocol#OPEN_SLIDER_S2C} for running carriages. */
        public OpenSliderRequest onServerOpenSlider(WrenchProtocol.OpenSliderMsg msg) {
            Objects.requireNonNull(msg, "msg");
            Mode mode = Mode.fromSliderModeOrdinal(msg.modeOrdinal());
            Slider slider = new Slider(mode, msg.initialValue());
            this.clientSlider = slider;
            this.waitingForRelease = true;
            WrenchProtocol.ApplyMsg openPacket = new WrenchProtocol.ApplyMsg(
                    msg.offhand(), msg.hotbarSlot(), slider.value(), WrenchProtocol.Action.OPEN);
            return new OpenSliderRequest(msg.offhand(), msg.hotbarSlot(), slider, openPacket);
        }

        public void reset() {
            this.clientSlider = null;
            this.waitingForRelease = false;
        }
    }

    // -------------------------------------------------------------------------
    // Shared Slider Ranges, Coordinate Mapping, Packets & Localized Formatting
    // -------------------------------------------------------------------------

    public static int minValue(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case HEIGHT -> BogeyTuning.MIN_HEIGHT;
            case LONGITUDINAL -> BogeyTuning.MIN_LONGITUDINAL;
            case DOOR_DIRECTION -> 0;
            case REVERSE -> throw new IllegalArgumentException("REVERSE has no slider range");
        };
    }

    public static int maxValue(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case HEIGHT -> BogeyTuning.MAX_HEIGHT;
            case LONGITUDINAL -> BogeyTuning.MAX_LONGITUDINAL;
            case DOOR_DIRECTION -> 1;
            case REVERSE -> throw new IllegalArgumentException("REVERSE has no slider range");
        };
    }

    public static int majorTick(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case HEIGHT -> BogeyTuning.HEIGHT_SETTING.majorTick();
            case LONGITUDINAL -> BogeyTuning.LONGITUDINAL_SETTING.majorTick();
            case DOOR_DIRECTION -> 1;
            case REVERSE -> throw new IllegalArgumentException("REVERSE has no slider ticks");
        };
    }

    public static int range(Mode mode) {
        return maxValue(mode) - minValue(mode);
    }

    public static int clampValue(Mode mode, int value) {
        return MathClamp.clamp(value, minValue(mode), maxValue(mode));
    }

    public static int sliderCoordinate(Mode mode, int value) {
        return clampValue(mode, value) - minValue(mode);
    }

    public static int valueFromCoordinate(Mode mode, int coordinate) {
        return clampValue(mode, coordinate + minValue(mode));
    }

    /** Builds the exact C2S confirmation packet for {@code FloorHeightSettingsScreen}. */
    public static WrenchProtocol.ApplyMsg confirmPacket(boolean offhand, int hotbarSlot, Mode mode, int value) {
        Objects.requireNonNull(mode, "mode");
        WrenchProtocol.Action action = mode == Mode.DOOR_DIRECTION
                ? WrenchProtocol.Action.CONFIRM_DOOR_DIRECTION
                : WrenchProtocol.Action.CONFIRM;
        return new WrenchProtocol.ApplyMsg(offhand, hotbarSlot, clampValue(mode, value), action);
    }

    /** Builds the exact C2S cancellation packet for {@code FloorHeightSettingsScreen}. */
    public static WrenchProtocol.ApplyMsg cancelPacket(boolean offhand, int hotbarSlot, int initialValue) {
        return new WrenchProtocol.ApplyMsg(offhand, hotbarSlot, initialValue, WrenchProtocol.Action.CANCEL);
    }

    public static TextSpec modeTitle(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        return TextSpec.translatable(switch (mode) {
            case HEIGHT -> "gui.hexie.floor_height.title";
            case LONGITUDINAL -> "gui.hexie.bogey_offset.title";
            case DOOR_DIRECTION -> "gui.hexie.door_direction.title";
            case REVERSE -> "gui.hexie.bogey_reverse.title";
        });
    }

    public static TextSpec axisLabel(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        return TextSpec.translatable(switch (mode) {
            case HEIGHT -> "gui.hexie.floor_height.height";
            case LONGITUDINAL -> "gui.hexie.bogey_offset.axis";
            case DOOR_DIRECTION -> "gui.hexie.door_direction.axis";
            case REVERSE -> "gui.hexie.bogey_reverse.title";
        });
    }

    /** Exact slider value formatter matching {@code FloorHeightSettingsScreen.board}. */
    public static TextSpec formatSliderValue(Mode mode, int value) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case DOOR_DIRECTION -> TextSpec.translatable(
                    value == 0 ? "gui.hexie.door_direction.forward" : "gui.hexie.door_direction.reverse");
            case LONGITUDINAL -> TextSpec.literal(Integer.toString(BogeyTuning.clampLongitudinal(value)));
            case HEIGHT -> {
                int clamped = BogeyTuning.clampHeight(value);
                yield clamped == BogeyTuning.ORIGINAL_HEIGHT
                        ? TextSpec.translatable("gui.hexie.floor_height.original")
                        : TextSpec.literal((clamped / 10) + "." + (clamped % 10));
            }
            case REVERSE -> TextSpec.translatable("gui.hexie.bogey_reverse.title");
        };
    }

    /** Exact action-bar confirmation message matching {@code FloorSwitcherSettings.message} &amp; {@code FloorSwitcherTargets}. */
    public static TextSpec appliedMessage(Mode mode, int value) {
        Objects.requireNonNull(mode, "mode");
        return switch (mode) {
            case HEIGHT -> {
                int clamped = BogeyTuning.clampHeight(value);
                yield clamped == BogeyTuning.ORIGINAL_HEIGHT
                        ? TextSpec.translatable("gui.hexie.floor_height.original")
                        : TextSpec.translatable("item.hexie.harmony_wrench.height",
                                (clamped / 10) + "." + (clamped % 10));
            }
            case LONGITUDINAL -> TextSpec.translatable(
                    "gui.hexie.bogey_offset.value", BogeyTuning.clampLongitudinal(value));
            case DOOR_DIRECTION -> TextSpec.translatable(
                    value == 0 ? "gui.hexie.door_direction.forward" : "gui.hexie.door_direction.reverse");
            case REVERSE -> TextSpec.translatable("gui.hexie.bogey_reverse.title");
        };
    }
}
