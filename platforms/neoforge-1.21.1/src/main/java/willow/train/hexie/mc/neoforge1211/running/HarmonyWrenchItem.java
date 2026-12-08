package willow.train.hexie.mc.neoforge1211.running;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.network.NeoForgeNetworkChannel;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.WrenchProtocol;
import willow.train.hexie.running.bogey.WrenchSessionController;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Thin MC 1.21.1 NeoForge adapter for the Harmony Wrench (和谐扳手), delegating all server-authoritative
 * session state, validation, and bogey support resolution to {@code :core} {@link WrenchSessionController},
 * {@link WrenchProtocol}, {@link BogeySupportResolver}, and {@link BogeyTuning}.
 *
 * <ul>
 *   <li>{@code Shift + Right-Click} (air or block) is the sole mode cycle:
 *       {@code HEIGHT -> LONGITUDINAL -> REVERSE -> HEIGHT};</li>
 *   <li>Non-sneak right-click on standalone bogey top face ({@link Direction#UP}) when
 *       {@code !HEAD_MOUNTED} opens {@link BogeySelectionMenu};</li>
 *   <li>All other bogey clicks (standalone bogeys, static {@code crh2a_head} integrated bogeys via
 *       {@link BogeySupportResolver}, and running carriage bogeys) apply height ({@code 10..30},
 *       {@code 24 = 0.4074}), longitudinal ({@code -8..8}), or reverse, and hold {@code >= 10t}
 *       opens {@link FloorHeightSettingsScreen};</li>
 *   <li>CRH2A passenger doors ({@link CustomRenderedDoorBlock#supportsPassengerFrame()}): short click
 *       toggles passenger frame, hold {@code >= 10t} opens {@code DOOR_DIRECTION} slider;</li>
 *   <li>Server-authoritative {@link WrenchSessionController} clears per-player/all sessions on
 *       {@link PlayerEvent.PlayerLoggedOutEvent} and {@link ServerStoppingEvent};</li>
 *   <li>ZERO coupling to {@code CarriageAssemblyBench}.</li>
 * </ul>
 */
public final class HarmonyWrenchItem extends Item {
    public static final int HOLD_TICKS = WrenchSessionController.HOLD_TICKS;
    public static final int USE_DURATION = WrenchSessionController.USE_DURATION;

    private static final String KEY_LONGITUDINAL_MODE = "LongitudinalMode";
    private static final String KEY_REVERSE_MODE = "ReverseMode";

    private static final WrenchSessionController SERVER_SESSIONS = new WrenchSessionController();
    private static final Map<UUID, WrenchSessionController.PendingTarget> OPEN_SLIDER_SENT =
            new ConcurrentHashMap<>();
    private static final WrenchSessionController.ClientSession CLIENT_SESSION =
            new WrenchSessionController.ClientSession();
    private static volatile boolean networkRegistered;

    public HarmonyWrenchItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    /** Server-authoritative session controller shared with running-carriage interaction adapters. */
    public static WrenchSessionController sessionController() {
        return SERVER_SESSIONS;
    }

    /** Client-only hold &amp; slider handshake state machine (isolated from integrated-server maps). */
    public static WrenchSessionController.ClientSession clientSession() {
        return CLIENT_SESSION;
    }

    // -------------------------------------------------------------------------
    // Held Item Settings (1:1 FloorSwitcherSettings)
    // -------------------------------------------------------------------------

    public static WrenchSessionController.Mode mode(ItemStack stack) {
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return WrenchSessionController.Mode.fromToolFlags(
                data.getBoolean(KEY_LONGITUDINAL_MODE),
                data.getBoolean(KEY_REVERSE_MODE));
    }

    public static boolean valid(ItemStack stack, int value) {
        return mode(stack).validValue(value);
    }

    public static int floorHeight(ItemStack stack) {
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        int h = data.getInt(BogeyTuning.KEY_FLOOR_HEIGHT);
        return BogeyTuning.validHeight(h) ? h : BogeyTuning.DEFAULT_HEIGHT;
    }

    public static int longitudinal(ItemStack stack) {
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        int v = data.getInt(BogeyTuning.KEY_LONGITUDINAL);
        return BogeyTuning.validLongitudinal(v) ? v : 0;
    }

    public static int currentValue(ItemStack stack) {
        return mode(stack) == WrenchSessionController.Mode.LONGITUDINAL
                ? longitudinal(stack)
                : floorHeight(stack);
    }

    public static int height(ItemStack stack) {
        return currentValue(stack);
    }

    public static void setFloorHeight(ItemStack stack, int value) {
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.putInt(BogeyTuning.KEY_FLOOR_HEIGHT, BogeyTuning.clampHeight(value));
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
    }

    public static void setLongitudinal(ItemStack stack, int value) {
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.putInt(BogeyTuning.KEY_LONGITUDINAL, BogeyTuning.clampLongitudinal(value));
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
    }

    public static void setHeight(ItemStack stack, int value) {
        WrenchSessionController.Mode m = mode(stack);
        if (!m.validValue(value)) {
            throw new IllegalArgumentException("Invalid wrench setting: " + value);
        }
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.putInt(m == WrenchSessionController.Mode.HEIGHT
                ? BogeyTuning.KEY_FLOOR_HEIGHT
                : BogeyTuning.KEY_LONGITUDINAL, value);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
    }

    /** Cycles persisted tool mode strictly along {@code HEIGHT -> LONGITUDINAL -> REVERSE -> HEIGHT}. */
    public static void switchMode(Player player, InteractionHand hand) {
        cancelPending(player);
        if (player == null || player.level().isClientSide) return;
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof HarmonyWrenchItem)) return;

        WrenchSessionController.Mode next = mode(stack).nextToolMode();
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.putBoolean(KEY_LONGITUDINAL_MODE, next == WrenchSessionController.Mode.LONGITUDINAL);
        data.putBoolean(KEY_REVERSE_MODE, next == WrenchSessionController.Mode.REVERSE);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));

        player.displayClientMessage(toComponent(WrenchSessionController.modeTitle(next)), true);
        NeoForgeNetworkChannel.ServerHeldItemSync.afterInteraction(player, hand);
    }

    public static void cancelPending(Player player) {
        if (player == null) return;
        if (player.level().isClientSide) {
            CLIENT_SESSION.cancelPending();
        } else {
            OPEN_SLIDER_SENT.remove(player.getUUID());
            SERVER_SESSIONS.cancelPending(player.getUUID());
        }
    }

    public static Component heightMessage(int height) {
        return toComponent(WrenchSessionController.appliedMessage(WrenchSessionController.Mode.HEIGHT, height));
    }

    public static Component longitudinalMessage(int offset) {
        return toComponent(WrenchSessionController.appliedMessage(WrenchSessionController.Mode.LONGITUDINAL, offset));
    }

    // -------------------------------------------------------------------------
    // Target Binding Helpers (1:1 FloorSwitcherTargets)
    // -------------------------------------------------------------------------

    public static void beginUsing(Player player, InteractionHand hand, UUID carriageId, BlockPos position, int currentValue) {
        ItemStack tool = player.getItemInHand(hand);
        WrenchSessionController.Mode m = mode(tool);
        if (!m.isSliderMode()) return;
        beginTargetSession(player, hand, carriageId, position, new WrenchSessionController.Slider(m, currentValue), false);
    }

    public static void beginUsingDoor(Player player, InteractionHand hand, CustomRenderedDoorEntity door) {
        Objects.requireNonNull(door, "door");
        beginTargetSession(
                player,
                hand,
                null,
                door.getBlockPos(),
                new WrenchSessionController.Slider(
                        WrenchSessionController.Mode.DOOR_DIRECTION,
                        door.hasReverseSlide() ? 1 : 0),
                true);
    }

    private static void beginAirUse(Player player, InteractionHand hand) {
        cancelPending(player);
        player.startUsingItem(hand);
    }

    private static void beginTargetSession(
            Player player,
            InteractionHand hand,
            UUID carriageId,
            BlockPos position,
            WrenchSessionController.Slider slider,
            boolean doorTarget) {
        cancelPending(player);
        if (player.level().isClientSide) {
            CLIENT_SESSION.beginUsing(slider);
        } else {
            boolean offhand = hand == InteractionHand.OFF_HAND;
            int slot = offhand ? Inventory.SLOT_OFFHAND : player.getInventory().selected;
            ItemStack tool = player.getItemInHand(hand);
            WrenchSessionController.PendingTarget target = new WrenchSessionController.PendingTarget(
                    offhand,
                    slot,
                    WrenchSessionController.toolIdentity(tool),
                    player.level().dimension().location().toString(),
                    carriageId,
                    NeoForgeLevelBlockSpace.toCell(position),
                    slider,
                    doorTarget);
            SERVER_SESSIONS.beginPending(player.getUUID(), target);
        }
        player.startUsingItem(hand);
    }

    // -------------------------------------------------------------------------
    // Item Lifecycle Hooks
    // -------------------------------------------------------------------------

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return USE_DURATION;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isSpectator() || !player.mayBuild()) {
            return InteractionResultHolder.fail(stack);
        }
        if (player.isShiftKeyDown()) {
            switchMode(player, hand);
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        if (mode(stack) == WrenchSessionController.Mode.REVERSE) {
            return InteractionResultHolder.pass(stack);
        }
        beginAirUse(player, hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return handleBlockUse(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.PASS;
    }

    private InteractionResult handleBlockUse(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;

        BlockState state = level.getBlockState(pos);
        ItemStack stack = context.getItemInHand();
        InteractionHand hand = context.getHand();
        boolean sneak = player.isShiftKeyDown();

        // 1. Static Bogey Supports: arbitrary-block BogeyAttachmentPayload, standalone bogeys, AND crh2a_head integrated bogey
        StaticBogeyBlockSpace worldSpace = new StaticBogeyBlockSpace(level);
        Optional<BogeySupportResolver.ResolvedSupport> supportOpt =
                BogeySupportResolver.resolve(worldSpace, NeoForgeLevelBlockSpace.toCell(pos), HexieCore.bogeys());
        if (supportOpt.isPresent()) {
            if (sneak) {
                if (player.isSpectator() || !player.mayBuild()) return InteractionResult.FAIL;
                switchMode(player, hand);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            BogeySupportResolver.ResolvedSupport support = supportOpt.get();
            if (player.isSpectator() || !player.mayBuild()) {
                return InteractionResult.FAIL;
            }
            WrenchSessionController.Mode m = mode(stack);
            if (m == WrenchSessionController.Mode.REVERSE) {
                BlockPos ownerPos = NeoForgeLevelBlockSpace.toBlockPos(support.ownerCell());
                if (!level.isClientSide
                        && level.hasChunkAt(pos) && level.hasChunkAt(ownerPos)
                        && level.mayInteract(player, pos) && level.mayInteract(player, ownerPos)) {
                    boolean nextReversed = !support.bogeyData().reversed();
                    if (BogeySupportResolver.writeReversed(worldSpace, support, nextReversed)) {
                        HexieWrenchable.playRotateSound(level, pos);
                    }
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            int initial = (m == WrenchSessionController.Mode.HEIGHT)
                    ? support.bogeyData().floorHeight()
                    : support.bogeyData().longitudinal();
            beginUsing(player, hand, null, pos, initial);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // 2. CRH2A Passenger Door (supportsPassengerFrame() ONLY): short click toggles inner frame, hold >= 10t -> DOOR_DIRECTION slider
        if (!sneak && state.getBlock() instanceof CustomRenderedDoorBlock doorBlock && doorBlock.supportsPassengerFrame()) {
            if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)) {
                return InteractionResult.FAIL;
            }
            BlockPos lowerPos = (state.hasProperty(DoorBlock.HALF) && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER)
                    ? pos.below() : pos;
            if (level.hasChunkAt(lowerPos)
                    && level.getBlockState(lowerPos).is(doorBlock)
                    && level.getBlockEntity(lowerPos) instanceof CustomRenderedDoorEntity doorBe) {
                beginUsingDoor(player, hand, doorBe);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return InteractionResult.FAIL;
        }

        // 3. Sneak + right-click any block cycles Harmony Wrench mode (HEIGHT -> LONGITUDINAL -> REVERSE -> HEIGHT).
        // Harmony Wrench is strictly HeXie's FloorSwitcher tool, NOT Create's Wrench.
        if (sneak) {
            if (player.isSpectator() || !player.mayBuild()) return InteractionResult.FAIL;
            switchMode(player, hand);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        return InteractionResult.PASS;
    }

    @Override
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
        if (level.isClientSide || !(entity instanceof ServerPlayer player)) return;
        int usedTicks = USE_DURATION - remainingUseDuration;
        Optional<WrenchSessionController.PendingTarget> promoted =
                SERVER_SESSIONS.onUseTick(player.getUUID(), usedTicks);
        if (promoted.isPresent() && promoted.get().isCarriageTarget()) {
            sendOpenSliderToPlayer(player, promoted.get());
        }
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (level.isClientSide) {
            CLIENT_SESSION.cancelPending();
            return;
        }
        if (!(entity instanceof ServerPlayer player)) return;

        InteractionHand hand = resolveUsedHand(player, stack);
        boolean offhand = hand == InteractionHand.OFF_HAND;
        int hotbarSlot = offhand ? Inventory.SLOT_OFFHAND : player.getInventory().selected;
        boolean held = (USE_DURATION - timeLeft) >= HOLD_TICKS;

        WrenchSessionController.PlayerContext ctx = buildPlayerContext(player, hand, stack);
        WrenchSessionController.ReleaseDecision decision = SERVER_SESSIONS.handleRelease(
                ctx, offhand, hotbarSlot, held, target -> validateTargetAccess(player, target));

        switch (decision.kind()) {
            case TOGGLE_DOOR_FRAME -> {
                OPEN_SLIDER_SENT.remove(player.getUUID());
                BlockPos doorPos = NeoForgeLevelBlockSpace.toBlockPos(decision.target().targetCell());
                if (player.serverLevel().getBlockEntity(doorPos) instanceof CustomRenderedDoorEntity doorBe) {
                    doorBe.togglePassengerFrame();
                }
            }
            case APPLY_TARGET -> {
                OPEN_SLIDER_SENT.remove(player.getUUID());
                applyTarget(player, decision.target(), decision.mode(), decision.value());
            }
            case PROMOTED_TO_CONFIGURING -> {
                if (decision.target().isCarriageTarget()) {
                    sendOpenSliderToPlayer(player, decision.target());
                }
            }
            case REJECTED -> OPEN_SLIDER_SENT.remove(player.getUUID());
            case NONE -> {}
        }
    }

    // -------------------------------------------------------------------------
    // Networking & Lifecycle Hooks (D4-7)
    // -------------------------------------------------------------------------

    public static synchronized void registerNetwork() {
        if (networkRegistered) return;
        networkRegistered = true;

        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() != null) {
                UUID playerId = event.getEntity().getUUID();
                OPEN_SLIDER_SENT.remove(playerId);
                SERVER_SESSIONS.onPlayerDisconnect(playerId);
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> {
            OPEN_SLIDER_SENT.clear();
            SERVER_SESSIONS.onServerStopping();
        });

        HexieCore.network().register(PacketDirection.C2S, WrenchProtocol.APPLY_C2S, (ctx, payload) -> {
            WrenchProtocol.ApplyMsg msg;
            try {
                msg = WrenchProtocol.APPLY_CODEC.decode(payload);
            } catch (RuntimeException ignored) {
                return;
            }
            var server = ServerLifecycleHooks.getCurrentServer();
            if (server == null || ctx.senderPlayerId().isEmpty()) return;
            UUID senderId = ctx.senderPlayerId().get();
            server.execute(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(senderId);
                if (player == null) return;

                InteractionHand hand = msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                ItemStack heldStack = player.getItemInHand(hand);
                WrenchSessionController.PlayerContext playerCtx = buildPlayerContext(player, hand, heldStack);
                WrenchSessionController.PacketDecision decision = SERVER_SESSIONS.handlePacket(
                        playerCtx, msg, target -> validateTargetAccess(player, target));

                switch (decision.kind()) {
                    case OPENED -> SERVER_SESSIONS.peekTarget(player.getUUID())
                            .ifPresent(target -> OPEN_SLIDER_SENT.put(player.getUUID(), target));
                    case CANCELLED -> OPEN_SLIDER_SENT.remove(player.getUUID());
                    case APPLY_DOOR_DIRECTION -> {
                        OPEN_SLIDER_SENT.remove(player.getUUID());
                        BlockPos doorPos = NeoForgeLevelBlockSpace.toBlockPos(decision.target().targetCell());
                        if (player.serverLevel().getBlockEntity(doorPos) instanceof CustomRenderedDoorEntity doorBe) {
                            doorBe.setReverseSlide(decision.value() == 1);
                            player.displayClientMessage(
                                    toComponent(WrenchSessionController.appliedMessage(
                                            WrenchSessionController.Mode.DOOR_DIRECTION, decision.value())),
                                    true);
                        }
                    }
                    case APPLY_WRENCH_ONLY -> {
                        OPEN_SLIDER_SENT.remove(player.getUUID());
                        setHeight(heldStack, decision.value());
                        NeoForgeNetworkChannel.ServerHeldItemSync.afterInteraction(player, hand);
                    }
                    case APPLY_WRENCH_AND_TARGET -> {
                        OPEN_SLIDER_SENT.remove(player.getUUID());
                        setHeight(heldStack, decision.value());
                        applyTarget(player, decision.target(), decision.mode(), decision.value());
                        NeoForgeNetworkChannel.ServerHeldItemSync.afterInteraction(player, hand);
                    }
                    case REJECTED -> {}
                }
            });
        });
    }

    private static void sendOpenSliderToPlayer(ServerPlayer player, WrenchSessionController.PendingTarget target) {
        if (Objects.equals(OPEN_SLIDER_SENT.put(player.getUUID(), target), target)) {
            return;
        }
        WrenchProtocol.OpenSliderMsg openMsg = WrenchSessionController.createOpenSliderPacket(target);
        HexieCore.network().sendToPlayer(
                player.getUUID(),
                WrenchProtocol.OPEN_SLIDER_S2C,
                WrenchProtocol.OPEN_SLIDER_CODEC.encode(openMsg));
    }

    // -------------------------------------------------------------------------
    // Server-Authoritative Validation & Target Application (Static + Running)
    // -------------------------------------------------------------------------

    private static InteractionHand resolveUsedHand(ServerPlayer player, ItemStack usedStack) {
        if (player.getItemInHand(InteractionHand.OFF_HAND) == usedStack) {
            return InteractionHand.OFF_HAND;
        }
        if (player.getItemInHand(InteractionHand.MAIN_HAND) == usedStack) {
            return InteractionHand.MAIN_HAND;
        }
        return player.getUsedItemHand();
    }

    private static WrenchSessionController.PlayerContext buildPlayerContext(
            ServerPlayer player, InteractionHand hand, ItemStack expectedStack) {
        ItemStack inHand = player.getItemInHand(hand);
        boolean holdingWrench = inHand == expectedStack && inHand.getItem() instanceof HarmonyWrenchItem;
        WrenchSessionController.Mode heldMode = holdingWrench ? mode(inHand) : WrenchSessionController.Mode.HEIGHT;
        int heldValue = holdingWrench ? currentValue(inHand) : BogeyTuning.DEFAULT_HEIGHT;
        return new WrenchSessionController.PlayerContext(
                player.getUUID(),
                player.isSpectator(),
                player.mayBuild(),
                player.serverLevel().dimension().location().toString(),
                player.getInventory().selected,
                holdingWrench,
                holdingWrench ? WrenchSessionController.toolIdentity(inHand) : WrenchSessionController.NO_TOOL_IDENTITY,
                heldMode,
                heldValue);
    }

    private static boolean validateTargetAccess(ServerPlayer player, WrenchSessionController.PendingTarget target) {
        Level level = player.serverLevel();
        if (target.isCarriageTarget()) {
            TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
            if (sim == null) return false;
            UUID carriageId = target.carriageId();
            ConsistTopology topology = sim.consists().consistOfCarriage(carriageId).orElse(null);
            if (topology == null || !topology.containsCarriage(carriageId)) return false;
            if (!topology.isInDimension(level.dimension().location().toString())) return false;
            CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
            if (space == null) return false;
            Vec localCenter = new Vec(
                    target.targetCell().x() + 0.5,
                    target.targetCell().y() + 0.5,
                    target.targetCell().z() + 0.5);
            Vec worldCenter = space.worldPose().transform(localCenter);
            if (!Double.isFinite(worldCenter.x()) || !Double.isFinite(worldCenter.y()) || !Double.isFinite(worldCenter.z())) {
                return false;
            }
            BlockPos approxWorldPos = BlockPos.containing(worldCenter.x(), worldCenter.y(), worldCenter.z());
            if (!player.canInteractWithBlock(approxWorldPos, WrenchSessionController.CARRIAGE_REACH_BLOCKS)) {
                return false;
            }
            return BogeySupportResolver.resolve(space, target.targetCell(), HexieCore.bogeys()).isPresent();
        }

        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(target.targetCell());
        if (!level.hasChunkAt(pos)
                || !level.mayInteract(player, pos)
                || !player.canInteractWithBlock(pos, WrenchSessionController.STATIC_REACH_MARGIN)) {
            return false;
        }
        if (target.doorTarget()) {
            BlockState state = level.getBlockState(pos);
            return state.getBlock() instanceof CustomRenderedDoorBlock doorBlock
                    && doorBlock.supportsPassengerFrame()
                    && state.hasProperty(DoorBlock.HALF)
                    && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                    && level.getBlockEntity(pos) instanceof CustomRenderedDoorEntity;
        }
        Optional<BogeySupportResolver.ResolvedSupport> supportOpt = BogeySupportResolver.resolve(
                new StaticBogeyBlockSpace(level), target.targetCell(), HexieCore.bogeys());
        if (supportOpt.isEmpty()) return false;
        BlockPos ownerPos = NeoForgeLevelBlockSpace.toBlockPos(supportOpt.get().ownerCell());
        return level.hasChunkAt(ownerPos) && level.mayInteract(player, ownerPos);
    }

    private static void applyTarget(
            ServerPlayer player,
            WrenchSessionController.PendingTarget target,
            WrenchSessionController.Mode mode,
            int value) {
        if (target.isCarriageTarget()) {
            applyCarriageTarget(player, target, mode, value);
        } else {
            applyStaticBogeyTarget(player, target, mode, value);
        }
    }

    private static void applyStaticBogeyTarget(
            ServerPlayer player,
            WrenchSessionController.PendingTarget target,
            WrenchSessionController.Mode mode,
            int value) {
        Level level = player.serverLevel();
        BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(target.targetCell());
        if (!level.hasChunkAt(pos)
                || !level.mayInteract(player, pos)
                || !player.canInteractWithBlock(pos, WrenchSessionController.STATIC_REACH_MARGIN)) {
            return;
        }
        StaticBogeyBlockSpace worldSpace = new StaticBogeyBlockSpace(level);
        Optional<BogeySupportResolver.ResolvedSupport> supportOpt =
                BogeySupportResolver.resolve(worldSpace, target.targetCell(), HexieCore.bogeys());
        if (supportOpt.isEmpty()) return;
        BogeySupportResolver.ResolvedSupport support = supportOpt.get();
        BlockPos ownerPos = NeoForgeLevelBlockSpace.toBlockPos(support.ownerCell());
        if (!level.hasChunkAt(ownerPos) || !level.mayInteract(player, ownerPos)) {
            return;
        }
        boolean wrote = mode == WrenchSessionController.Mode.HEIGHT
                ? BogeySupportResolver.writeFloorHeight(worldSpace, support, value)
                : BogeySupportResolver.writeLongitudinal(worldSpace, support, value);
        if (!wrote) return;
        HexieWrenchable.playRotateSound(level, pos);
        player.displayClientMessage(toComponent(WrenchSessionController.appliedMessage(mode, value)), true);
    }

    /** 1:1 port of {@code SnapshotFloorInteraction.apply} &amp; {@code applyLongitudinal} via {@link TrainSimulationWorld}. */
    private static void applyCarriageTarget(
            ServerPlayer player,
            WrenchSessionController.PendingTarget target,
            WrenchSessionController.Mode mode,
            int value) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        UUID carriageId = target.carriageId();
        ConsistTopology topology = sim.consists().consistOfCarriage(carriageId).orElse(null);
        if (topology == null || !topology.containsCarriage(carriageId)) return;
        CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
        CarriageDefinition def = topology.definition(carriageId);
        if (space == null || def == null) return;

        Optional<BogeySupportResolver.ResolvedSupport> supportOpt =
                BogeySupportResolver.resolve(space, target.targetCell(), HexieCore.bogeys());
        if (supportOpt.isEmpty()) return;
        BogeySupportResolver.ResolvedSupport support = supportOpt.get();
        UUID trainId = topology.trainId();

        if (mode == WrenchSessionController.Mode.HEIGHT) {
            if (!BogeyTuning.validHeight(value)) return;
            long baseRev = space.revision();
            List<BogeySupportResolver.ResolvedSupport> allSupports =
                    BogeySupportResolver.enumerateSupports(space, HexieCore.bogeys());
            boolean applied = sim.runtimeState(trainId).isPresent()
                    ? sim.setCarriageFloorHeight(trainId, carriageId, value)
                    : (sim.consists().setCarriageFloorHeight(trainId, carriageId, value) != null);
            if (!applied) return;

            if (space.revision() != baseRev) {
                List<SyncMessage.CellChange> changes = new ArrayList<>(allSupports.size());
                for (BogeySupportResolver.ResolvedSupport s : allSupports) {
                    changes.add(new SyncMessage.CellChange(s.ownerCell(), Optional.of(space.getBlock(s.ownerCell()))));
                }
                NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(carriageId, baseRev, space.revision(), changes);
                NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
            }
            NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
            player.displayClientMessage(toComponent(WrenchSessionController.appliedMessage(mode, value)), true);
            return;
        }

        if (mode == WrenchSessionController.Mode.LONGITUDINAL) {
            if (!BogeyTuning.validLongitudinal(value)) return;
            Optional<BogeySupportResolver.OwnedBogeyMount> mountOpt =
                    BogeySupportResolver.resolveCarriageMount(def, space, support.mountCell(), HexieCore.bogeys());
            if (mountOpt.isEmpty()) return;
            int previous = support.bogeyData().longitudinal();
            Point3 shift = BogeySupportResolver.longitudinalDelta(support.xAxis(), previous, value);
            try {
                if (!sim.shiftCarriageBogeyMount(trainId, carriageId, mountOpt.get().bogeyIndex(), shift)) {
                    return;
                }
            } catch (RuntimeException failure) {
                player.displayClientMessage(toComponent(WrenchSessionController.LONGITUDINAL_FAILED_MESSAGE), true);
                return;
            }
            long baseRev = space.revision();
            BogeySupportResolver.writeLongitudinal(space, support, value);
            if (space.revision() != baseRev) {
                Cell owner = support.ownerCell();
                NeoForgeConsistRuntimeBridge.broadcastCarriageCellPatch(
                        carriageId, baseRev, space.revision(),
                        List.of(new SyncMessage.CellChange(owner, Optional.of(space.getBlock(owner)))));
                NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
            }
            NeoForgeConsistRuntimeBridge.flushImmediateMotionSync();
            player.displayClientMessage(toComponent(WrenchSessionController.appliedMessage(mode, value)), true);
        }
    }

    // -------------------------------------------------------------------------
    // Tooltip & TextSpec Bridge
    // -------------------------------------------------------------------------

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        WrenchSessionController.Mode m = mode(stack);
        Component modeLine = switch (m) {
            case LONGITUDINAL -> toComponent(WrenchSessionController.modeTitle(m))
                    .copy().append(": ").append(longitudinalMessage(longitudinal(stack)));
            case REVERSE -> toComponent(WrenchSessionController.modeTitle(m));
            default -> toComponent(WrenchSessionController.modeTitle(m))
                    .copy().append(": ").append(heightMessage(floorHeight(stack)));
        };
        tooltip.add(modeLine.copy().withStyle(ChatFormatting.GOLD));
    }

    static Component toComponent(TextSpec spec) {
        if (spec == null) return Component.empty();
        if (spec instanceof TextSpec.Literal lit) return Component.literal(lit.text());
        if (spec instanceof TextSpec.Translatable tr) {
            if (tr.args().isEmpty()) return Component.translatable(tr.key());
            Object[] args = new Object[tr.args().size()];
            for (int i = 0; i < args.length; i++) {
                Object raw = tr.args().get(i);
                args[i] = raw instanceof TextSpec nested ? toComponent(nested) : raw;
            }
            return Component.translatable(tr.key(), args);
        }
        if (spec instanceof TextSpec.Compound cmp) {
            var out = Component.empty();
            for (TextSpec part : cmp.parts()) {
                out.append(toComponent(part));
            }
            return out;
        }
        return Component.empty();
    }

    // -------------------------------------------------------------------------
    // Thin Typed BlockSpace View Over Live Level (via BlockEntityPayloadCodec)
    // -------------------------------------------------------------------------

    private static final class StaticBogeyBlockSpace implements BlockSpace {
        private static final Pose IDENTITY_POSE = new Pose(new Vec(0, 0, 0), new Quat(0, 0, 0, 1));
        private final Level level;
        private final UUID spaceId;

        private StaticBogeyBlockSpace(Level level) {
            this.level = Objects.requireNonNull(level, "level");
            this.spaceId = UUID.nameUUIDFromBytes(
                    ("hexie:static_bogey:" + level.dimension().location()).getBytes(StandardCharsets.UTF_8));
        }

        @Override public UUID spaceId() { return spaceId; }
        @Override public boolean isCarriageSpace() { return false; }
        @Override public long revision() { return 0L; }
        @Override public Pose worldPose() { return IDENTITY_POSE; }

        @Override
        public boolean inBounds(Cell cell) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
            return level.isInWorldBounds(pos) && level.hasChunkAt(pos);
        }

        @Override
        public BlockStateData getBlock(Cell cell) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
            if (!level.isInWorldBounds(pos) || !level.hasChunkAt(pos)) return BlockStateData.AIR;
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) return BlockStateData.AIR;
            ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            BlockId id = new BlockId(rl.getNamespace(), rl.getPath());
            Map<String, String> props = new LinkedHashMap<>();
            for (Property<?> prop : state.getProperties()) {
                props.put(prop.getName(), valueName(state, prop));
            }
            BlockEntity be = level.getBlockEntity(pos);
            Optional<CellPayload> payload = be != null
                    ? BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess())
                    : Optional.empty();
            return new BlockStateData(id, props, payload);
        }

        @Override
        public boolean setBlock(Cell cell, BlockStateData data) {
            if (data == null || data.payload().isEmpty()) return false;
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
            if (!level.isInWorldBounds(pos) || !level.hasChunkAt(pos)) return false;
            BlockEntity be = level.getBlockEntity(pos);
            if (be == null) return false;
            BlockEntityPayloadCodec.applyToBlockEntity(be, data.payload().get(), level.registryAccess());
            BlockState curState = level.getBlockState(pos);
            level.sendBlockUpdated(pos, curState, curState, Block.UPDATE_ALL);
            return true;
        }

        @Override
        public Collection<AttachmentData> attachmentsAt(Cell cell) {
            BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
            Optional<BogeyAttachmentPayload> bp = BogeyAttachmentStore.find(level, pos);
            return bp.isPresent() ? List.of(AttachmentData.bogey(bp.get())) : List.of();
        }

        @Override public Optional<AttachmentData> attachment(UUID attachmentId) { return Optional.empty(); }

        @Override
        public void putAttachment(Cell cell, AttachmentData attachment) {
            if (attachment != null && attachment.payload() instanceof BogeyAttachmentPayload bp
                    && level instanceof net.minecraft.server.level.ServerLevel sl) {
                BogeyAttachmentStore.upsert(sl, bp.withAnchorCell(cell));
            }
        }

        @Override public boolean removeAttachment(UUID attachmentId) { return false; }

        private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> prop) {
            return prop.getName(state.getValue(prop));
        }
    }
}
