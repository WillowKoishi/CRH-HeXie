package willow.train.hexie.compat.mtr.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.mtr.block.BlockPSDAPGDoorBase;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;

/**
 * Strictly client-only linkage between HeXie carriage passenger doors and MTR 4.1 Platform Screen Doors
 * / Automatic Platform Gates ({@link BlockPSDAPGDoorBase}).
 *
 * <p>Mirrors MTR's native {@code RenderVehicleHelper.checkAndOpenNearbyDoors}: scans nearby unlocked
 * {@link BlockPSDAPGDoorBase} blocks around each open HeXie passenger door and drives
 * {@link BlockPSDAPGDoorBase.BlockEntityBase#setDoorValue(double)}. When HeXie doors close or the train
 * departs, MTR's native door block entity tick smoothly slides the PSD/APG shut.</p>
 */
public final class MtrPsdClientBridge {
    private static final double MAX_PLAYER_DIST_SQ = 96.0 * 96.0;
    private static final double MAX_DOOR_SYNC_SPEED_MPS = 0.75;
    private static final int HORIZONTAL_SCAN_RADIUS = 2;
    private static final int VERTICAL_SCAN_MIN = -1;
    private static final int VERTICAL_SCAN_MAX = 1;

    private record CachedOpenDoors(long contentRevision, List<Cell> openDoorCells) {}

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final Map<UUID, CachedOpenDoors> OPEN_DOOR_CACHE = new ConcurrentHashMap<>();

    private MtrPsdClientBridge() {}

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForge.EVENT_BUS.addListener(MtrPsdClientBridge::onClientTickPost);
        NeoForge.EVENT_BUS.addListener(MtrPsdClientBridge::onClientLogout);
    }

    private static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        OPEN_DOOR_CACHE.clear();
    }

    private static void onClientTickPost(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        Player player = mc.player;
        if (level == null || player == null || mc.isPaused()) {
            return;
        }
        var poses = NeoForgeConsistClientBridge.allCurrentPoses();
        if (poses.isEmpty()) {
            return;
        }

        double px = player.getX();
        double py = player.getY();
        double pz = player.getZ();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        for (ClientCarriagePose cpose : poses) {
            if (cpose == null || cpose.bodyPose() == null) continue;
            if (Math.abs(cpose.speedMps()) > MAX_DOOR_SYNC_SPEED_MPS) continue;

            Pose worldPose = NeoForgeConsistClientBridge.toSpatialPose(cpose.bodyPose());
            double dx = worldPose.position().x() - px;
            double dy = worldPose.position().y() - py;
            double dz = worldPose.position().z() - pz;
            if (dx * dx + dy * dy + dz * dz > MAX_PLAYER_DIST_SQ) continue;

            Optional<CarriageBody<CarriageCollisionVolume>> bodyOpt =
                    NeoForgeConsistClientBridge.clientBody(cpose.carriageId());
            if (bodyOpt.isEmpty()) continue;

            List<Cell> openDoors = resolveOpenDoorCells(cpose.carriageId(), bodyOpt.get());
            if (openDoors.isEmpty()) continue;

            for (Cell cell : openDoors) {
                Vec worldPos = worldPose.transform(new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));
                int bx = (int) Math.floor(worldPos.x());
                int by = (int) Math.floor(worldPos.y());
                int bz = (int) Math.floor(worldPos.z());
                openNearbyPsdDoors(level, bx, by, bz, cursor);
            }
        }
    }

    private static List<Cell> resolveOpenDoorCells(UUID carriageId, CarriageBody<?> body) {
        long rev = body.contentRevision();
        CachedOpenDoors cached = OPEN_DOOR_CACHE.get(carriageId);
        if (cached != null && cached.contentRevision() == rev) {
            return cached.openDoorCells();
        }
        List<Cell> open = new ArrayList<>();
        for (var entry : body.cells().entrySet()) {
            BlockStateData st = entry.getValue();
            if (st == null || !st.blockId().isHexie()) continue;
            String path = st.blockId().path();
            if (!isPassengerDoorPath(path)) continue;
            if ("true".equalsIgnoreCase(st.properties().get("open"))) {
                open.add(entry.getKey());
            }
        }
        List<Cell> immutable = open.isEmpty() ? List.of() : List.copyOf(open);
        OPEN_DOOR_CACHE.put(carriageId, new CachedOpenDoors(rev, immutable));
        return immutable;
    }

    private static boolean isPassengerDoorPath(String path) {
        return path.contains("_psg_door")
                || path.contains("_passenger_door")
                || path.contains("_side_door")
                || path.endsWith("_door");
    }

    private static void openNearbyPsdDoors(
            ClientLevel level, int cx, int cy, int cz, BlockPos.MutableBlockPos cursor) {
        for (int ox = -HORIZONTAL_SCAN_RADIUS; ox <= HORIZONTAL_SCAN_RADIUS; ox++) {
            for (int oz = -HORIZONTAL_SCAN_RADIUS; oz <= HORIZONTAL_SCAN_RADIUS; oz++) {
                for (int oy = VERTICAL_SCAN_MIN; oy <= VERTICAL_SCAN_MAX; oy++) {
                    cursor.set(cx + ox, cy + oy, cz + oz);
                    if (!level.hasChunkAt(cursor)) continue;
                    BlockState state = level.getBlockState(cursor);
                    if (!(state.getBlock() instanceof BlockPSDAPGDoorBase)) continue;
                    if (!state.getValue(BlockPSDAPGDoorBase.UNLOCKED)) continue;
                    BlockEntity be = level.getBlockEntity(cursor);
                    if (be instanceof BlockPSDAPGDoorBase.BlockEntityBase doorBe) {
                        doorBe.setDoorValue(1.0);
                    }
                }
            }
        }
    }
}
