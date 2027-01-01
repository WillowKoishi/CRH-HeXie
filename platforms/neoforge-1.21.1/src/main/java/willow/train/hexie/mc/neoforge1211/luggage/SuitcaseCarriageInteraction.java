package willow.train.hexie.mc.neoforge1211.luggage;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.animation.emitter.SuitcaseVisualEmitter;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.SuitcaseCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.custom.LuggageRackStorage;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/**
 * Authoritative server-side suitcase interactions on assembled moving carriages and luggage racks:
 * <ul>
 *   <li>Shift + Right-click a carriage floor surface with a suitcase (main or offhand) → places {@code hexie:suitcase};</li>
 *   <li>Right-click a standing suitcase on a carriage → opens live 18-slot container synced to {@link CarriageBlockSpace};</li>
 *   <li>Empty-hand Shift + Right-click a standing suitcase on a carriage → picks it up with contents intact;</li>
 *   <li>Shift + Right-click a suitcase resting on a luggage rack (world or carriage) → opens its 18-slot container in place.</li>
 * </ul>
 */
public final class SuitcaseCarriageInteraction {
    private record FloorKey(CarriageBlockSpace space, Cell cell) {}
    private record RackSlotKey(Object owner, Cell cell, boolean left) {}

    private static final Map<FloorKey, LiveSuitcaseContainer> OPEN_FLOOR = new HashMap<>();
    private static final Map<RackSlotKey, LiveSuitcaseContainer> OPEN_RACK = new HashMap<>();

    private SuitcaseCarriageInteraction() {}

    public static void clearState() {
        for (var c : OPEN_FLOOR.values()) c.retire();
        for (var c : OPEN_RACK.values()) c.retire();
        OPEN_FLOOR.clear();
        OPEN_RACK.clear();
    }

    public static void retireRackSlot(Object owner, Cell cell, boolean left) {
        LiveSuitcaseContainer live = OPEN_RACK.remove(new RackSlotKey(owner, cell, left));
        if (live != null) live.retire();
    }

    /** Handles floor suitcase open/pickup/placement on an assembled carriage. */
    public static boolean useCarriage(ServerPlayer player, CarriageBlockSpace space, InteractMsg msg, BlockStateData state) {
        if (player == null || space == null || msg == null || !player.isAlive() || player.isSpectator()) return false;

        Cell hitCell = msg.localCell();
        Vec worldHit = space.worldPose().transform(msg.localHitPoint());
        double reach = player.blockInteractionRange() + 1.0;
        if (player.getEyePosition().distanceToSqr(worldHit.x(), worldHit.y(), worldHit.z()) > reach * reach) {
            return false;
        }

        // 1. Interacting with an existing standing suitcase on the carriage floor
        if (SuitcaseVisualEmitter.isSuitcaseBlock(state)) {
            if (msg.sneaking()) {
                if (!player.getMainHandItem().isEmpty()) return false;
                SuitcaseCellData data = state.payloadAs(SuitcaseCellData.class).orElse(SuitcaseCellData.DEFAULT);
                ItemStack picked = decodeSuitcaseStack(data, player.registryAccess());
                long baseRev = space.revision();
                retireFloor(space, hitCell);
                if (space.removeBlock(hitCell)) {
                    player.setItemInHand(InteractionHand.MAIN_HAND, picked);
                    player.inventoryMenu.broadcastChanges();
                    NeoForgeHexieServerState.markSavedDirty();
                    NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev, List.of(hitCell));
                    playWorldSound(player, worldHit, SoundEvents.ARMOR_EQUIP_GENERIC.value(), 0.7f, 1.15f);
                }
                return true;
            }
            openMovingFloorSuitcase(player, space, hitCell, worldHit);
            return true;
        }

        // 2. Shift + Right-click a luggage rack holding a suitcase → open its 18-slot inventory in place
        if (msg.sneaking() && FreePlaceModel.LUGGAGE_RACK.blockId().equals(state.blockId())) {
            var data = state.payloadAs(FreePlaceCellData.class).orElse(null);
            if (data != null && data.hasCargo()) {
                var pose = FreePlaceConfig.fromCellData(state.blockId(), data);
                Vec relHit = msg.localHitPoint().subtract(new Vec(hitCell.x(), hitCell.y(), hitCell.z()));
                if (LuggageRack.canHit(pose, data, relHit)) {
                    boolean left = LuggageRack.leftAt(pose, relHit);
                    String encoded = LuggageRack.contents(data, left);
                    if (!encoded.isEmpty()) {
                        try {
                            ItemStack stored = LuggageRackStorage.decode(encoded, player.registryAccess());
                            if (SuitcaseDataComponents.isSuitcase(stored)) {
                                openRackSuitcase(player, space, hitCell, left, worldHit,
                                        () -> {
                                            BlockStateData cur = space.getBlock(hitCell);
                                            var curData = cur.payloadAs(FreePlaceCellData.class).orElse(null);
                                            return curData == null ? "" : LuggageRack.contents(curData, left);
                                        },
                                        nextEncoded -> {
                                            BlockStateData cur = space.getBlock(hitCell);
                                            var curData = cur.payloadAs(FreePlaceCellData.class).orElse(null);
                                            if (curData == null) return;
                                            long rev = space.revision();
                                            if (space.setBlock(hitCell, cur.withPayload(LuggageRack.replace(curData, left, nextEncoded)))) {
                                                NeoForgeHexieServerState.markSavedDirty();
                                                NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, rev, List.of(hitCell));
                                            }
                                        });
                                return true;
                            }
                        } catch (IllegalArgumentException ignored) {}
                    }
                }
            }
        }

        // 3. Shift + Right-click any carriage surface while holding a suitcase (main or offhand) → place upright
        if (msg.sneaking()) {
            InteractionHand useHand = resolveSuitcasePlaceHand(player, msg.offhand());
            if (useHand == null) return false;
            Face face = msg.hitFace();
            Cell targetCell = offsetCell(hitCell, face);
            if (!space.inBounds(targetCell) || !space.getBlock(targetCell).isAir()) {
                return false;
            }
            ItemStack held = player.getItemInHand(useHand);
            ItemStack clean = held.copyWithCount(1);
            SuitcaseDataComponents.clearRackPose(clean);
            String encoded;
            try {
                encoded = LuggageRackStorage.encode(clean, player.registryAccess());
            } catch (IllegalArgumentException e) {
                return false;
            }

            // Convert player look direction into carriage-local horizontal yaw
            var look = player.getLookAngle();
            var cr = space.worldPose().rotation().normalized();
            Vec localLook = new willow.train.hexie.base.spatial.model.Quat(-cr.x(), -cr.y(), -cr.z(), cr.w())
                    .rotate(new Vec(look.x, look.y, look.z));
            float localYaw = (float) Math.toDegrees(Math.atan2(-localLook.x(), localLook.z()));
            Vec localPt = msg.localHitPoint();
            float ox = (float) MathClamp.clamp(localPt.x() - targetCell.x() - 0.5, -SuitcaseCellData.MAX_OFFSET, SuitcaseCellData.MAX_OFFSET);
            float oz = (float) MathClamp.clamp(localPt.z() - targetCell.z() - 0.5, -SuitcaseCellData.MAX_OFFSET, SuitcaseCellData.MAX_OFFSET);

            SuitcaseCellData cellData = new SuitcaseCellData(SuitcaseDataComponents.styleId(clean), localYaw, ox, oz, encoded);
            BlockStateData placed = new BlockStateData(SuitcaseVisualEmitter.SUITCASE_BLOCK_ID).withPayload(cellData);
            long baseRev = space.revision();
            if (space.setBlock(targetCell, placed)) {
                if (!player.getAbilities().instabuild) {
                    held.shrink(1);
                    player.inventoryMenu.broadcastChanges();
                }
                NeoForgeHexieServerState.markSavedDirty();
                NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, baseRev, List.of(targetCell));
                playWorldSound(player, worldHit, SoundEvents.WOOD_PLACE, 0.7f, 1.15f);
                return true;
            }
        }

        return false;
    }

    /** Opens a suitcase currently resting on a static-world or moving-carriage luggage rack slot. */
    public static boolean openRackSuitcase(ServerPlayer player, Object owner, Cell cell, boolean left, Vec soundPos,
                                           Supplier<String> slotReader, Consumer<String> slotWriter) {
        String current = slotReader.get();
        if (current == null || current.isEmpty()) return false;
        ItemStack stack;
        try {
            stack = LuggageRackStorage.decode(current, player.registryAccess());
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!SuitcaseDataComponents.isSuitcase(stack)) return false;

        RackSlotKey key = new RackSlotKey(owner, cell, left);
        LiveSuitcaseContainer live = OPEN_RACK.get(key);
        if (live == null || !live.isBackedBy(current)) {
            if (live != null) live.retire();
            live = new LiveSuitcaseContainer(stack, current, player.registryAccess(),
                    nextEncoded -> slotWriter.accept(nextEncoded),
                    () -> {
                        String now = slotReader.get();
                        return now != null && !now.isEmpty();
                    },
                    () -> OPEN_RACK.remove(key));
            OPEN_RACK.put(key, live);
        }
        Container menuContainer = live;
        Component title = stack.getHoverName();
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new SuitcaseMenu(id, inv, menuContainer), title));
        playWorldSound(player, soundPos, SoundEvents.BARREL_OPEN, 0.45f, 1.35f);
        return true;
    }

    private static void openMovingFloorSuitcase(ServerPlayer player, CarriageBlockSpace space, Cell cell, Vec soundPos) {
        BlockStateData st = space.getBlock(cell);
        if (!SuitcaseVisualEmitter.isSuitcaseBlock(st)) return;
        SuitcaseCellData data = st.payloadAs(SuitcaseCellData.class).orElse(SuitcaseCellData.DEFAULT);
        ItemStack stack = decodeSuitcaseStack(data, player.registryAccess());
        FloorKey key = new FloorKey(space, cell);
        LiveSuitcaseContainer live = OPEN_FLOOR.get(key);
        if (live == null || !live.isBackedBy(data.itemBase64())) {
            if (live != null) live.retire();
            live = new LiveSuitcaseContainer(stack, data.itemBase64(), player.registryAccess(),
                    nextEncoded -> {
                        BlockStateData cur = space.getBlock(cell);
                        if (!SuitcaseVisualEmitter.isSuitcaseBlock(cur)) return;
                        SuitcaseCellData curData = cur.payloadAs(SuitcaseCellData.class).orElse(SuitcaseCellData.DEFAULT);
                        long rev = space.revision();
                        if (space.setBlock(cell, cur.withPayload(curData.withItemBase64(nextEncoded)))) {
                            NeoForgeHexieServerState.markSavedDirty();
                            NeoForgeConsistRuntimeBridge.broadcastSpaceCellPatch(space, rev, List.of(cell));
                        }
                    },
                    () -> SuitcaseVisualEmitter.isSuitcaseBlock(space.getBlock(cell)),
                    () -> OPEN_FLOOR.remove(key));
            OPEN_FLOOR.put(key, live);
        }
        Container menuContainer = live;
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new SuitcaseMenu(id, inv, menuContainer), stack.getHoverName()));
        playWorldSound(player, soundPos, SoundEvents.BARREL_OPEN, 0.45f, 1.35f);
    }

    private static void retireFloor(CarriageBlockSpace space, Cell cell) {
        LiveSuitcaseContainer live = OPEN_FLOOR.remove(new FloorKey(space, cell));
        if (live != null) live.retire();
    }

    private static InteractionHand resolveSuitcasePlaceHand(ServerPlayer player, boolean msgOffhand) {
        if (msgOffhand) {
            return SuitcaseDataComponents.isSuitcase(player.getOffhandItem()) ? InteractionHand.OFF_HAND : null;
        }
        if (SuitcaseDataComponents.isSuitcase(player.getMainHandItem())) return InteractionHand.MAIN_HAND;
        if (player.getMainHandItem().isEmpty() && SuitcaseDataComponents.isSuitcase(player.getOffhandItem())) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    private static Cell offsetCell(Cell c, Face face) {
        return switch (face) {
            case UP -> new Cell(c.x(), c.y() + 1, c.z());
            case DOWN -> new Cell(c.x(), c.y() - 1, c.z());
            case NORTH -> new Cell(c.x(), c.y(), c.z() - 1);
            case SOUTH -> new Cell(c.x(), c.y(), c.z() + 1);
            case WEST -> new Cell(c.x() - 1, c.y(), c.z());
            case EAST -> new Cell(c.x() + 1, c.y(), c.z());
        };
    }

    private static ItemStack decodeSuitcaseStack(SuitcaseCellData data, RegistryAccess registries) {
        if (!data.itemBase64().isEmpty()) {
            try {
                ItemStack decoded = LuggageRackStorage.decode(data.itemBase64(), registries);
                if (SuitcaseDataComponents.isSuitcase(decoded)) {
                    SuitcaseDataComponents.clearRackPose(decoded);
                    return decoded;
                }
            } catch (IllegalArgumentException ignored) {}
        }
        ItemStack fallback = new ItemStack(NeoForgeCustomRegistries.SUITCASE_ITEM.get());
        SuitcaseDataComponents.setStyle(fallback, data.styleId());
        return fallback;
    }

    private static void playWorldSound(ServerPlayer player, Vec pos, net.minecraft.sounds.SoundEvent sound, float vol, float pitch) {
        player.serverLevel().playSound(null, pos.x(), pos.y(), pos.z(), sound, SoundSource.BLOCKS, vol, pitch);
    }

    private static final class LiveSuitcaseContainer implements Container {
        private final ItemStack template;
        private final NonNullList<ItemStack> items = NonNullList.withSize(SuitcaseMenu.SLOTS, ItemStack.EMPTY);
        private final RegistryAccess registries;
        private final Consumer<String> commitEncoded;
        private final Supplier<Boolean> stillPresent;
        private final Runnable onClosed;
        private String lastEncoded;
        private int viewers;
        private boolean retired;

        LiveSuitcaseContainer(ItemStack source, String initialEncoded, RegistryAccess registries,
                              Consumer<String> commitEncoded, Supplier<Boolean> stillPresent, Runnable onClosed) {
            this.template = source.copyWithCount(1);
            this.lastEncoded = initialEncoded != null ? initialEncoded : "";
            this.registries = registries;
            this.commitEncoded = commitEncoded;
            this.stillPresent = stillPresent;
            this.onClosed = onClosed;
            SuitcaseDataComponents.readInventory(this.template, items);
        }

        boolean isBackedBy(String encoded) {
            return !retired && lastEncoded.equals(encoded != null ? encoded : "");
        }

        void retire() {
            retired = true;
        }

        @Override public int getContainerSize() { return items.size(); }
        @Override public boolean isEmpty() {
            for (ItemStack s : items) if (!s.isEmpty()) return false;
            return true;
        }
        @Override public ItemStack getItem(int slot) { return items.get(slot); }
        @Override public ItemStack removeItem(int slot, int amount) {
            ItemStack out = ContainerHelper.removeItem(items, slot, amount);
            if (!out.isEmpty()) persist();
            return out;
        }
        @Override public ItemStack removeItemNoUpdate(int slot) {
            ItemStack out = ContainerHelper.takeItem(items, slot);
            if (!out.isEmpty()) persist();
            return out;
        }
        @Override public void setItem(int slot, ItemStack stack) {
            if (!stack.isEmpty() && SuitcaseDataComponents.isForbiddenNestedContainer(stack)) return;
            items.set(slot, stack);
            persist();
        }
        @Override public boolean canPlaceItem(int slot, ItemStack stack) {
            return !SuitcaseDataComponents.isForbiddenNestedContainer(stack);
        }
        @Override public void setChanged() { persist(); }
        @Override public boolean stillValid(Player player) {
            return !retired && player.isAlive() && Boolean.TRUE.equals(stillPresent.get());
        }
        @Override public void startOpen(Player player) { viewers++; }
        @Override public void stopOpen(Player player) {
            viewers = Math.max(0, viewers - 1);
            if (viewers == 0) {
                persist();
                onClosed.run();
            }
        }
        @Override public void clearContent() {
            for (int i = 0; i < items.size(); i++) items.set(i, ItemStack.EMPTY);
            persist();
        }

        private void persist() {
            if (retired) return;
            ItemStack snapshot = template.copyWithCount(1);
            SuitcaseDataComponents.writeInventory(snapshot, this);
            try {
                String encoded = LuggageRackStorage.encode(snapshot, registries);
                if (!encoded.equals(lastEncoded)) {
                    lastEncoded = encoded;
                    commitEncoded.accept(encoded);
                }
            } catch (IllegalArgumentException ignored) {}
        }
    }
}
