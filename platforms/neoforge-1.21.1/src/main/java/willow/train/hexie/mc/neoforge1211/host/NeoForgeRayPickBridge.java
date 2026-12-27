package willow.train.hexie.mc.neoforge1211.host;

import willow.train.hexie.mc.neoforge1211.running.RescueCouplerItem;
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.network.PacketDirection;
import willow.train.hexie.base.network.PacketId;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockType;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.traincontrol.cab.CabConsoleGeometry;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;

/**
 * Unified server/client Z0 {@link willow.train.hexie.base.picking.RayPickService} bridge for MC 1.21.1 NeoForge.
 * Strictly common-safe (zero {@code net.minecraft.client.*} references) so dedicated servers and clients share:
 * <ul>
 *   <li>Z0 ray picking across floating rails, moving carriages, control surfaces, and static geometric targets;</li>
 *   <li>Verbatim {@code ClientGeometricPicker.winsAgainstVanilla} and {@code StickerMode}/{@code FreePlaceBlockType} guards;</li>
 *   <li>Non-chunk-loading target lookup helpers ported from {@code ControlInputTargets};</li>
 *   <li>Direct delegation to {@code :core} {@link CabConsoleGeometry} / {@link ControlSurface}.</li>
 * </ul>
 */
public final class NeoForgeRayPickBridge {
    /**
     * Pure client-picked world block interaction C2S packet (L15945):
     * carries the client's range-picked {@code (targetPos, face, hitLocation, hand)} directly to
     * {@code ServerPlayerGameMode#useItemOn} with ZERO server-side raycast, obstruction, or collision re-checks,
     * allowing out-of-cell door leaves / protruding couplers / oversized shells to interact cleanly.
     */
    public static final PacketId WORLD_PICK_INTERACT_C2S = PacketId.hexie("world_pick_interact");
    private static volatile boolean networkRegistered;

    private NeoForgeRayPickBridge() {}

    /** Item use can recreate BlockHitResult. Retain part identity only during this dispatch. */
    public record WorldPick(BlockPos pos, PickSubPart part, CouplerAdapterRules.SurfacePart surface, int adapterIndex) {}
    private static final ThreadLocal<WorldPick> DISPATCH = new ThreadLocal<>();

    public static WorldPick currentPick(BlockPos pos) {
        WorldPick pick = DISPATCH.get();
        return pick != null && pick.pos().equals(pos) ? pick : null;
    }

    public static synchronized void registerNetwork() {
        if (networkRegistered) return;
        networkRegistered = true;
        HexieCore.network().register(PacketDirection.C2S, WORLD_PICK_INTERACT_C2S, (ctx, payload) -> {
            if (payload == null || payload.length < 38) return;
            UUID sender = ctx.senderPlayerId().orElse(null);
            if (sender == null) return;
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            ServerPlayer player = server.getPlayerList().getPlayer(sender);
            if (player == null || player.isSpectator()) return;

            ByteBuffer buf = ByteBuffer.wrap(payload);
            int x = buf.getInt();
            int y = buf.getInt();
            int z = buf.getInt();
            int faceOrd = buf.get() & 0xFF;
            int handOrd = buf.get() & 0xFF;
            double hx = buf.getDouble();
            double hy = buf.getDouble();
            double hz = buf.getDouble();
            if (!Double.isFinite(hx) || !Double.isFinite(hy) || !Double.isFinite(hz)) return;

            BlockPos pos = new BlockPos(x, y, z);
            ServerLevel level = player.serverLevel();
            if (!isChunkLoaded(level, pos) || !level.mayInteract(player, pos)) return;

            Direction face = faceOrd < Direction.values().length ? Direction.values()[faceOrd] : Direction.UP;
            InteractionHand hand = handOrd == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            ItemStack stack = player.getItemInHand(hand);
            BlockHitResult hit = new BlockHitResult(new Vec3(hx, hy, hz), face, pos, false);
            if (!buf.hasRemaining()) {
                player.gameMode.useItemOn(player, level, stack, hand, hit);
                return;
            }
            if (buf.remaining() != 6) return;
            int part = buf.get() & 0xff;
            int surface = buf.get();
            int adapter = buf.getInt();
            if (part >= PickSubPart.values().length || surface < -1 || surface >= CouplerAdapterRules.SurfacePart.values().length) return;
            WorldPick previous = DISPATCH.get();
            DISPATCH.set(new WorldPick(pos, PickSubPart.values()[part],
                    surface < 0 ? null : CouplerAdapterRules.SurfacePart.values()[surface], adapter));
            try {
                player.gameMode.useItemOn(player, level, stack, hand, hit);
            } finally {
                if (previous == null) DISPATCH.remove();
                else DISPATCH.set(previous);
            }
        });
    }

    /** An empty main hand must not consume a request to mount an adapter from the off hand. */
    public static InteractionHand couplerHand(Player player, InteractionHand hand, PickSubPart part) {
        return hand == InteractionHand.MAIN_HAND && part.isCouplerTarget() && !player.isShiftKeyDown()
                && player.getMainHandItem().isEmpty() && player.getOffhandItem().getItem() instanceof RescueCouplerItem
                ? InteractionHand.OFF_HAND : hand;
    }

    public static void sendWorldPickInteract(BlockPos pos, Direction face, Vec3 hitLocation, InteractionHand hand,
                                             PickSubPart part, CouplerAdapterRules.SurfacePart surface, int adapterIndex) {
        if (pos == null || hitLocation == null) return;
        Direction safeFace = face != null ? face : Direction.UP;
        ByteBuffer buf = ByteBuffer.allocate(44);
        buf.putInt(pos.getX());
        buf.putInt(pos.getY());
        buf.putInt(pos.getZ());
        buf.put((byte) safeFace.ordinal());
        buf.put((byte) (hand == InteractionHand.OFF_HAND ? 1 : 0));
        buf.putDouble(hitLocation.x);
        buf.putDouble(hitLocation.y);
        buf.putDouble(hitLocation.z);
        buf.put((byte) part.ordinal());
        buf.put((byte) (surface == null ? -1 : surface.ordinal()));
        buf.putInt(adapterIndex);
        HexieCore.network().sendToServer(WORLD_PICK_INTERACT_C2S, buf.array());
    }

    public static Optional<PickableTarget.Hit> pick(Player player, double reachMeters, int categoryMask) {
        return pick(player, reachMeters, categoryMask, 1.0f);
    }

    public static Optional<PickableTarget.Hit> pick(Player player, double reachMeters, int categoryMask, float partialTick) {
        if (player == null || !Double.isFinite(reachMeters) || reachMeters < 0.0) return Optional.empty();
        Vec3 eye = player.getEyePosition(partialTick);
        Vec3 look = player.getViewVector(partialTick);
        String dimId = player.level() != null ? player.level().dimension().location().toString() : "minecraft:overworld";
        return HexieCore.rayPicker().pick(
                new Vec(eye.x, eye.y, eye.z),
                new Vec(look.x, look.y, look.z),
                reachMeters,
                categoryMask,
                dimId);
    }

    public static Optional<PickableTarget.Hit> pickAll(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.allCategoriesMask());
    }

    public static Optional<PickableTarget.Hit> pickCarriageBody(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.maskOf(PickableTarget.Category.CARRIAGE_BODY));
    }

    public static Optional<PickableTarget.Hit> pickFloatingRail(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.maskOf(PickableTarget.Category.TRACK_PLACEMENT));
    }

    public static Optional<PickableTarget.Hit> pickControlSurface(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.maskOf(PickableTarget.Category.CONTROL_SURFACE));
    }

    public static Optional<PickableTarget.Hit> pickStaticWorldGeometric(Player player, double reachMeters) {
        return pick(player, reachMeters, PickableTarget.Query.maskOf(PickableTarget.Category.CARBODY_OPENING));
    }

    public static Vec toVec(Vec3 v) {
        return new Vec(v.x, v.y, v.z);
    }

    public static Vec3 toVec3(Vec v) {
        return new Vec3(v.x(), v.y(), v.z());
    }

    public static SurfaceRay toSurfaceRay(Vec3 eye, Vec3 direction) {
        if (eye == null || direction == null) return null;
        if (!Double.isFinite(eye.x) || !Double.isFinite(eye.y) || !Double.isFinite(eye.z)) return null;
        double lenSq = direction.lengthSqr();
        if (!Double.isFinite(lenSq) || lenSq <= 0.0) return null;
        double inv = 1.0 / Math.sqrt(lenSq);
        return new SurfaceRay(
                new Vec(eye.x, eye.y, eye.z),
                new Vec(direction.x * inv, direction.y * inv, direction.z * inv));
    }

    /**
     * Verbatim {@code ClientGeometricPicker.winsAgainstVanilla}:
     * all three positions are in rendered world space; a distance tie preserves vanilla selection.
     */
    public static boolean winsAgainstVanilla(Vec3 eye, Vec3 geometricPoint, HitResult vanilla) {
        if (eye == null || geometricPoint == null) return false;
        return vanilla == null || vanilla.getType() == HitResult.Type.MISS
                || eye.distanceToSqr(geometricPoint) < eye.distanceToSqr(vanilla.getLocation());
    }

    /**
     * Verbatim {@code ClientGeometricPicker.use} guard:
     * client-driven placement tools (随心贴 / 随心放) must never be rerouted to geometric block use.
     */
    public static boolean isClientDrivenPlacementTool(ItemStack held) {
        if (held == null || held.isEmpty()) return false;
        if (FreePlaceBlockType.fromItem(held) != null) return true;
        if (held.getItem() instanceof CustomStickerItem) return true;
        if (held.getItem() instanceof willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchItem) return true;
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(held.getItem());
        return id != null && StickerData.StickerMode.fromItemId(id.toString()) != null;
    }

    public static boolean isClientDrivenPlacementTool(Player player, InteractionHand hand) {
        return player != null && hand != null && isClientDrivenPlacementTool(player.getItemInHand(hand));
    }

    /** Resolves a loaded chunk without triggering synchronous chunk generation or loading (verbatim {@code ControlInputTargets}). */
    public static LevelChunk loadedChunk(Level level, BlockPos position) {
        if (level == null || position == null) return null;
        int x = position.getX() >> 4;
        int z = position.getZ() >> 4;
        if (level instanceof ServerLevel server) {
            return server.getChunkSource().getChunkNow(x, z);
        }
        return level.getChunk(x, z, ChunkStatus.FULL, false) instanceof LevelChunk chunk ? chunk : null;
    }

    public static boolean isChunkLoaded(Level level, BlockPos position) {
        return loadedChunk(level, position) != null;
    }

    /** Reads an existing {@link BlockEntity} strictly if its chunk is already loaded without creating a new BE. */
    public static BlockEntity blockEntityIfLoaded(Level level, BlockPos position) {
        LevelChunk chunk = loadedChunk(level, position);
        return chunk == null ? null : chunk.getBlockEntity(position, LevelChunk.EntityCreationType.CHECK);
    }

    /** Verbatim {@code ControlInputTargets.seatDiscoveryLoaded} non-loading neighbor chunk readiness check. */
    public static boolean seatDiscoveryLoaded(Level level, Entity vehicle, BlockPos console) {
        if (level == null || vehicle == null || vehicle.isRemoved() || console == null) return false;
        if (loadedChunk(level, console) == null) return false;
        BlockPos base = vehicle.blockPosition();
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            if (loadedChunk(level, base.relative(facing)) == null) return false;
        }
        return true;
    }

    private static final java.util.Map<net.minecraft.world.level.block.Block, Optional<ConsoleKind>> CONSOLE_KIND_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Resolves {@link ConsoleKind} from a static world driving console {@link BlockState}, or {@code null} if not a console. */
    public static ConsoleKind resolveConsoleKind(BlockState state) {
        if (state == null || state.isAir()) return null;
        return CONSOLE_KIND_CACHE.computeIfAbsent(state.getBlock(), block -> {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) return Optional.empty();
            String path = id.getPath();
            if (!willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path)) return Optional.empty();
            return Optional.ofNullable(ConsoleKind.fromBlockPath(path));
        }).orElse(null);
    }

    /** Common-safe fine 3D driving console ray pick delegating strictly to {@code :core} {@link CabConsoleGeometry}. */
    public static Optional<CabConsoleGeometry.ControlHit> pickConsoleControl(
            BlockPos pos,
            BlockState state,
            Vec3 eye,
            Vec3 direction,
            double reachMeters,
            ControlState controls,
            ControlSurface.Animation animation) {
        if (pos == null || !Double.isFinite(reachMeters) || reachMeters <= 0.0) return Optional.empty();
        ConsoleKind kind = resolveConsoleKind(state);
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) return Optional.empty();
        SurfaceRay ray = toSurfaceRay(eye, direction);
        if (ray == null) return Optional.empty();
        Direction facing = state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? state.getValue(HorizontalDirectionalBlock.FACING)
                : Direction.NORTH;
        Face face = NeoForgeLevelBlockSpace.toFace(facing);
        return CabConsoleGeometry.pickWorld(
                kind,
                face,
                NeoForgeLevelBlockSpace.toCell(pos),
                ray,
                reachMeters,
                controls != null ? controls : ControlState.EMPTY,
                animation != null ? animation : ControlSurface.Animation.AT_TARGET);
    }
}
