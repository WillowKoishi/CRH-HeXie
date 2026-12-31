package willow.train.hexie.custom.freeplace;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java Free Place (随心放) occupancy, seat-selection, and tool-priority policy shared identically
 * between static world {@code FreePlaceBlock} and moving-carriage {@code CarriageInteractionEngine}.
 *
 * <p>Migrated verbatim from {@code FreePlaceBlock.java:160-237} and extended with
 * {@link #isCarriagePriorityToolId(BlockId)} so moving-carriage tools are never swallowed by seat clicks.
 */
public final class FreePlaceOccupancyPolicy {
    private static final String HEXIE_NAMESPACE = "hexie";

    /** World search box half-inflation radius around anchor cell ({@code new AABB(pos).inflate(3.0)}). */
    public static final double SEAT_SEARCH_RADIUS = 3.0;

    /** Maximum squared distance ({@code 0.2^2 = 0.04}) matching an existing seat entity to a slot anchor. */
    public static final double SEAT_MATCH_DIST_SQ = 0.04;

    private static final Set<String> HEXIE_EDIT_TOOL_PATHS = Set.of(
            "free_place",
            "free_place_soft_seat",
            "harmony_wrench",
            "floor_switcher",
            "brush",
            "colored_brush",
            "green_brush"
    );

    private static final Set<String> HEXIE_CARRIAGE_PRIORITY_TOOL_PATHS = Set.of(
            "colored_brush",
            "brush",
            "green_brush",
            "free_paint_brush",
            "harmony_wrench",
            "floor_switcher",
            "panel_text",
            "itrains",
            "carriage_board",
            "custom_sticker",
            "window_sticker",
            "double_lift_window_sticker",
            "half_lift_window_sticker",
            "inward_tilt_window_sticker",
            "crh2a_rescue_coupler",
            "harmony_floppy",
            "harmony_magneto_optical_disc"
    );

    private FreePlaceOccupancyPolicy() {}

    /** Snapshot of a single candidate seat slot's position and current occupancy. */
    public record SeatSlotState(
            int index,
            Vec position,
            UUID occupantPlayerId,
            boolean occupiedByNonPlayer
    ) {
        public SeatSlotState {
            Objects.requireNonNull(position, "position");
            if (index < 0) {
                throw new IllegalArgumentException("Seat slot index must be >= 0: " + index);
            }
        }

        public static SeatSlotState empty(int index, Vec position) {
            return new SeatSlotState(index, position, null, false);
        }

        public static SeatSlotState player(int index, Vec position, UUID playerId) {
            Objects.requireNonNull(playerId, "playerId");
            return new SeatSlotState(index, position, playerId, false);
        }

        public static SeatSlotState nonPlayer(int index, Vec position) {
            return new SeatSlotState(index, position, null, true);
        }

        public boolean isOccupiedByPlayer() {
            return occupantPlayerId != null;
        }

        public boolean isOccupiedBy(UUID playerId) {
            return playerId != null && playerId.equals(occupantPlayerId);
        }

        public boolean isEmpty() {
            return occupantPlayerId == null && !occupiedByNonPlayer;
        }
    }

    /** Authoritative seat click outcome shared by static blocks and moving carriages. */
    public sealed interface SeatDecision
            permits SeatDecision.DismountOwn, SeatDecision.SitInSlot, SeatDecision.NoAvailableSeat {
        /** Clicking player targeted their own currently occupied slot: dismount cleanly. */
        record DismountOwn(int slotIndex) implements SeatDecision {}

        /** Sit clicking player in {@code slotIndex}, optionally evicting a non-player mob first. */
        record SitInSlot(int slotIndex, boolean evictNonPlayer) implements SeatDecision {}

        /** All seat slots are occupied by players (or model has no seats). */
        record NoAvailableSeat() implements SeatDecision {
            public static final NoAvailableSeat INSTANCE = new NoAvailableSeat();
        }
    }

    /** High-level right-click routing decision for a placed Free Place block. */
    public enum InteractionAction {
        /** Defer click to carriage-level tool routing (brushes, wrenches, panel text, iTrains, stickers, etc.). */
        PASS_TO_CARRIAGE_TOOL,
        /** Open the Free Place pose & offset live editor (static world block only). */
        OPEN_EDITOR,
        /** Attempt seating / dismount via {@link #decideSeat(List, Vec, UUID)}. */
        TRY_SIT,
        /** Do not consume interaction (e.g. sneaking pass-through). */
        PASS
    }

    /**
     * Sorts candidate seat indices in ascending squared-distance order relative to {@code clickPos},
     * preserving original slot order on ties (verbatim to {@code FreePlaceBlock.trySit}).
     */
    public static int[] orderByDistance(List<Vec> seatPositions, Vec clickPos) {
        if (seatPositions == null || seatPositions.isEmpty()) {
            return new int[0];
        }
        int n = seatPositions.size();
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        if (clickPos == null || !isFinite(clickPos)) {
            return order;
        }
        double[] distSq = new double[n];
        for (int i = 0; i < n; i++) {
            Vec p = seatPositions.get(i);
            distSq[i] = (p == null || !isFinite(p)) ? Double.POSITIVE_INFINITY : distanceSq(p, clickPos);
        }
        for (int i = 0; i < n - 1; i++) {
            for (int j = i + 1; j < n; j++) {
                if (distSq[order[j]] < distSq[order[i]]) {
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
        }
        return order;
    }

    /**
     * Resolves a player click against all seat slots of a Free Place model:
     * <ol>
     *   <li>Orders slots by distance to {@code clickPos}.</li>
     *   <li>If the closest slot is occupied by {@code clickingPlayerId}, returns {@link SeatDecision.DismountOwn}.</li>
     *   <li>Otherwise scans slots in distance order, skipping slots occupied by any player, and picks the
     *       closest empty slot or non-player-occupied slot (evicting the non-player mob).</li>
     *   <li>If every slot is occupied by a player, returns {@link SeatDecision.NoAvailableSeat#INSTANCE}.</li>
     * </ol>
     */
    public static SeatDecision decideSeat(List<SeatSlotState> slots, Vec clickPos, UUID clickingPlayerId) {
        if (slots == null || slots.isEmpty()) {
            return SeatDecision.NoAvailableSeat.INSTANCE;
        }
        int n = slots.size();
        Vec[] positions = new Vec[n];
        for (int i = 0; i < n; i++) {
            SeatSlotState slot = slots.get(i);
            positions[i] = slot == null ? null : slot.position();
        }
        int[] order = orderByDistance(Arrays.asList(positions), clickPos);

        SeatSlotState preferred = slots.get(order[0]);
        if (preferred != null && preferred.isOccupiedBy(clickingPlayerId)) {
            return new SeatDecision.DismountOwn(preferred.index());
        }

        for (int idx : order) {
            SeatSlotState slot = slots.get(idx);
            if (slot == null) {
                continue;
            }
            if (slot.isOccupiedByPlayer()) {
                continue;
            }
            return new SeatDecision.SitInSlot(slot.index(), slot.occupiedByNonPlayer());
        }
        return SeatDecision.NoAvailableSeat.INSTANCE;
    }

    /** Returns {@code true} when an entity position matches a seat slot within {@link #SEAT_MATCH_DIST_SQ}. */
    public static boolean isWithinSeatMatchDistance(Vec seatPosition, Vec entityPosition) {
        if (seatPosition == null || entityPosition == null
                || !isFinite(seatPosition) || !isFinite(entityPosition)) {
            return false;
        }
        return distanceSq(seatPosition, entityPosition) < SEAT_MATCH_DIST_SQ;
    }

    /**
     * Static world Free Place edit-tool check, verbatim to {@code FreePlaceBlock.isEditTool(ItemStack)}.
     */
    public static boolean isEditToolId(BlockId itemId, boolean isFreePlaceItem) {
        if (isFreePlaceItem) {
            return true;
        }
        if (itemId == null || itemId.isAir()) {
            return false;
        }
        if (FreePlaceModel.findByItemId(itemId).isPresent()) {
            return true;
        }
        String path = itemId.path();
        if (HEXIE_NAMESPACE.equals(itemId.namespace())) {
            return HEXIE_EDIT_TOOL_PATHS.contains(path);
        }
        return isExternalWrenchPath(path);
    }

    /** Convenience overload when caller only has the item's {@link BlockId}. */
    public static boolean isEditToolId(BlockId itemId) {
        return isEditToolId(itemId, false);
    }

    /**
     * Returns {@code true} for carriage-level tools ({@code colored_brush}, {@code harmony_wrench},
     * {@code panel_text}, {@code itrains}, brushes, stickers, couplers, capture media, and external wrenches)
     * that must ALWAYS be routed before moving-carriage Free Place seating.
     */
    public static boolean isCarriagePriorityToolId(BlockId itemId) {
        if (itemId == null || itemId.isAir()) {
            return false;
        }
        String path = itemId.path();
        if (HEXIE_NAMESPACE.equals(itemId.namespace())) {
            return HEXIE_CARRIAGE_PRIORITY_TOOL_PATHS.contains(path);
        }
        return isExternalWrenchPath(path);
    }

    /**
     * Classifies a static world right-click on a placed {@code FreePlaceBlock},
     * matching {@code FreePlaceBlock.useItemOn} and {@code useWithoutItem} verbatim.
     */
    public static InteractionAction classifyStaticInteraction(BlockId heldItemId, boolean isFreePlaceItem,
                                                              boolean sneaking) {
        boolean emptyHand = !isFreePlaceItem && (heldItemId == null || heldItemId.isAir());
        if (emptyHand) {
            return sneaking ? InteractionAction.PASS : InteractionAction.TRY_SIT;
        }
        if (isEditToolId(heldItemId, isFreePlaceItem)) {
            return sneaking ? InteractionAction.PASS : InteractionAction.OPEN_EDITOR;
        }
        return sneaking ? InteractionAction.PASS : InteractionAction.TRY_SIT;
    }

    /**
     * Classifies a moving-carriage right-click on a {@code FreePlace} cell so carriage priority tools
     * are never swallowed by seat clicks.
     */
    public static InteractionAction classifyCarriageInteraction(BlockId heldItemId, boolean sneaking) {
        if (isCarriagePriorityToolId(heldItemId)) {
            return InteractionAction.PASS_TO_CARRIAGE_TOOL;
        }
        return sneaking ? InteractionAction.PASS : InteractionAction.TRY_SIT;
    }

    private static boolean isExternalWrenchPath(String path) {
        return "wrench".equals(path) || path.endsWith("_wrench");
    }

    private static boolean isFinite(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static double distanceSq(Vec a, Vec b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
