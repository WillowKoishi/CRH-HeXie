package willow.train.hexie.mc.neoforge1211.itrains;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.chunk.LevelChunk;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.DecalFragment;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.LayoutMember;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerData.AnchorKey;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.WindowEditMerge;
import willow.train.hexie.itrains.ITrainsRackLayout;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintServerStore;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.custom.StickerAttachments;
import willow.train.hexie.mc.neoforge1211.custom.StickerServerStore;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Command;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Request;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Result;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Server-side history owned by the active iTrains session, discarded on close/logout. */
final class ITrainsLayoutEditor {
    private static final int MAX_ACTIONS = 32;
    private static final int MAX_HISTORY_BYTES = 8 * 1024 * 1024;
    private static final int MAX_FRAGMENTS = 4096;
    private static final String PREFIX = "gui.hexie.itrains.pro.server.";
    private static final BlockId FREE_PLACE = BlockId.hexie("free_place");
    private static final BlockId RACK = FreePlaceModel.LUGGAGE_RACK.blockId();

    private record Changes(Map<Cell, BlockStateData> blocks, Map<UUID, StickerEntry> stickers) {
        Changes() { this(new LinkedHashMap<>(), new LinkedHashMap<>()); }

        long size() {
            long bytes = 256L * (blocks.size() + stickers.size());
            for (var entry : stickers.values()) {
                var f = entry.fragment();
                if (f != null) bytes += f.mesh().encodedBytes() + f.partKey().length() * 2L;
            }
            return bytes;
        }
    }

    private record Batch(UUID carriage, int count, Changes before, Changes after) {
        Batch inverse() { return new Batch(carriage, count, after, before); }
        long size() { return before.size() + after.size(); }
    }

    private final List<Batch> undo = new ArrayList<>();
    private final List<Batch> redo = new ArrayList<>();
    private long historyBytes;

    private static Batch last(List<Batch> stack, UUID carriage) {
        for (int i = stack.size() - 1; i >= 0; --i) {
            if (Objects.equals(carriage, stack.get(i).carriage)) return stack.get(i);
        }
        return null;
    }

    Result failure(Request request, String reason) {
        return result(request.carriageId(), false, reason, 0);
    }

    private Result result(UUID carriage, boolean ok, String reason, int count) {
        return new Result(carriage, ok, PREFIX + reason, count,
                last(undo, carriage) != null, last(redo, carriage) != null);
    }

    Result execute(ServerPlayer player, BlockSpace space, StaticCarriageDiscovery bench,
                   Request request, Predicate<Cell> mayEdit) {
        try {
            UUID id = request.carriageId();
            Command command = request.command();
            var work = new Work(player, space, bench, mayEdit);
            if (command == Command.APPLY) {
                Batch batch = work.plan(request);
                long bytes = batch.size();
                check(bytes <= MAX_HISTORY_BYTES, "large");
                batch = work.commit(batch);
                redo.removeIf(entry -> {
                    if (!Objects.equals(id, entry.carriage)) return false;
                    historyBytes -= entry.size();
                    return true;
                });
                undo.add(batch);
                historyBytes += bytes;
                while (undo.size() + redo.size() > MAX_ACTIONS || historyBytes > MAX_HISTORY_BYTES) {
                    List<Batch> queue = undo.size() > 1 ? undo : redo;
                    historyBytes -= queue.removeFirst().size();
                }
                return result(id, true, "applied", batch.count);
            }
            boolean reverse = command == Command.UNDO;
            var from = reverse ? undo : redo;
            Batch previous = last(from, id);
            check(previous != null, "empty");
            work.commit(reverse ? previous.inverse() : previous);
            // The same edit may have happened more than once in a move/back/move sequence.
            from.remove(from.lastIndexOf(previous));
            (reverse ? redo : undo).add(previous);
            return result(id, true, reverse ? "undone" : "redone", previous.count);
        } catch (Refused failure) {
            return failure(request, failure.getMessage());
        }
    }

    private static final class Refused extends RuntimeException {
        Refused(String key) { super(key, null, false, false); }
    }

    private static void check(boolean condition, String key) {
        if (!condition) throw new Refused(key);
    }

    /** The same checks and mutations apply to initial edits, undo and redo. */
    private static final class Work {
        final ServerPlayer player;
        final ServerLevel level;
        final BlockSpace space;
        final AABB bounds;
        final Predicate<Cell> mayEdit;
        final Map<UUID, StickerEntry> live = new HashMap<>();
        final Map<UUID, List<StickerEntry>> projections = new HashMap<>();
        long topLayer = System.currentTimeMillis();

        Work(ServerPlayer player, BlockSpace space, StaticCarriageDiscovery bench, Predicate<Cell> mayEdit) {
            this.player = player;
            this.level = player.serverLevel();
            this.space = space;
            this.mayEdit = mayEdit;
            if (space instanceof CarriageBlockSpace carriage) {
                bounds = carriage.occupiedCellBounds().orElseThrow(() -> new Refused("host"));
                for (var entry : carriage.anchoredAttachments()) {
                    if (entry.attachment().payload() instanceof StickerAttachmentPayload sticker) {
                        index(StickerEntry.fromAttachmentPayload(sticker).withAnchorCell(entry.anchorCell()));
                    }
                }
            } else {
                bounds = new AABB(bench.min().getX(), bench.min().getY(), bench.min().getZ(),
                        bench.max().getX() + 1., bench.max().getY() + 1., bench.max().getZ() + 1.);
                // Only use chunks in the already loaded, server-discovered capture box.
                for (int x = bench.min().getX() >> 4; x <= bench.max().getX() >> 4; x++) {
                    for (int z = bench.min().getZ() >> 4; z <= bench.max().getZ() >> 4; z++) {
                        for (var entry : StickerServerStore.entriesInChunk(level, x, z)) {
                            if (bench.contains(NeoForgeLevelBlockSpace.toBlockPos(entry.anchorCell()))) index(entry);
                        }
                    }
                }
            }
        }

        private void index(StickerEntry entry) {
            live.put(entry.id(), entry);
            if (entry.fragment() != null) {
                topLayer = Math.max(topLayer, entry.fragment().drawLayer());
                projections.computeIfAbsent(entry.fragment().placementId(), k -> new ArrayList<>()).add(entry);
            }
        }

        private void checkCell(Cell cell) {
            check(space.inBounds(cell) && mayEdit.test(cell), "denied");
        }

        Batch plan(Request request) {
            var before = new Changes();
            var after = new Changes();
            int count = 0, index = 0;
            UUID groupId = null;
            if (!request.recipe().isEmpty()) {
                groupId = UUID.randomUUID();
                for (var edit : request.edits()) {
                    check(edit.projectionAfter() == null, "denied");
                    if (edit.afterSeat() != null) {
                        check(isSeat(edit.afterSeat()) || ITrainsRackLayout.isRack(edit.afterSeat()), "denied");
                        count++;
                    } else if (edit.afterSticker() != null) {
                        check(edit.afterSticker().mode() == StickerMode.WINDOW, "denied");
                        count++;
                    }
                }
                check(count >= 2, "denied");
            }
            for (Edit edit : request.edits()) {
                LayoutMember member = null;
                if (groupId != null && (edit.afterSeat() != null || edit.afterSticker() != null)) {
                    member = new LayoutMember(groupId, index, count, index == 0 ? request.recipe() : "");
                    index++;
                }
                if (edit.beforeSeat() != null || edit.afterSeat() != null) {
                    planBlock(edit, before, after, member);
                    continue;
                }
                var old = edit.beforeSticker();
                if (old != null) {
                    check(WindowEditMerge.sameStructure(old, live.get(old.id())), "stale");
                    if (old.fragment() == null) {
                        check(before.stickers.put(old.id(), old) == null, "overlap");
                    } else {
                        check(edit.afterSticker() == null, "stale");
                        var group = projections.get(old.fragment().placementId());
                        check(before.stickers.size() + group.size() <= MAX_FRAGMENTS, "large");
                        for (var original : group) {
                            check(before.stickers.put(original.id(), original) == null, "overlap");
                        }
                    }
                }
                var next = edit.afterSticker();
                if (next != null) {
                    check(old == null || next.mode() == old.mode(), "denied");
                    // Clients can choose geometry, never attachment IDs, revisions or hidden model data.
                    boolean window = next.mode() == StickerMode.WINDOW;
                    UUID id = old == null ? UUID.randomUUID() : old.id();
                    after.stickers.put(id, new StickerEntry(id, next.anchorCell(), next.facing(), next.mode(),
                            window ? next.window() : WindowParams.DEFAULT, window ? DecalParams.DEFAULT : next.decal(),
                            old == null ? 1 : old.revision() + 1).withMember(member));
                }
                var placement = edit.projectionAfter();
                if (placement != null) {
                    check(old == null || old.mode() == StickerMode.DECAL, "denied");
                    check(after.stickers.size() + placement.pieces().size() <= MAX_FRAGMENTS, "large");
                    var previous = old == null ? null : old.fragment();
                    UUID group = previous == null ? UUID.randomUUID() : previous.placementId();
                    long layer = previous == null ? ++topLayer : previous.drawLayer();
                    check(layer != Long.MAX_VALUE, "large");
                    for (var piece : placement.pieces()) {
                        check(Objects.equals(piece.carriage(), request.carriageId()), "denied");
                        check(piece.part().length() <= 1024, "large");
                        var id = UUID.randomUUID();
                        var fragment = new DecalFragment(group, piece.part(), piece.mesh(), layer);
                        after.stickers.put(id, new StickerEntry(id, piece.owner(), piece.face(),
                                StickerMode.DECAL, WindowParams.DEFAULT, placement.image(), 1, fragment));
                    }
                }
            }
            // A member removed (or even replaced by an identical item) after preview must
            // invalidate the entire edit. Only accept one complete version of the old group.
            if (request.previous() != null) {
                var previous = new ArrayList<LayoutMember>();
                for (var block : before.blocks.values()) {
                    if (!block.isAir()) previous.add(block.payloadAs(FreePlaceCellData.class)
                            .map(FreePlaceCellData::member).orElse(null));
                }
                for (var sticker : before.stickers.values()) previous.add(sticker.member());
                var seen = new HashSet<Integer>();
                check(!previous.isEmpty(), "stale");
                for (var m : previous) {
                    check(m != null && m.group().equals(request.previous()) && m.count() == previous.size()
                            && seen.add(m.index()), "stale");
                }
            }
            return new Batch(request.carriageId(), request.edits().size(), before, after);
        }

        private void planBlock(Edit edit, Changes before, Changes after, LayoutMember member) {
            Cell cell = edit.cell();
            checkCell(cell);
            var state = space.getBlock(cell);
            var old = edit.beforeSeat();
            var next = edit.afterSeat();
            check(before.blocks.put(cell, state) == null, "overlap");
            if (old == null) {
                check(state.isAir(), "overlap");
                boolean rack = ITrainsRackLayout.isRack(next);
                check(rack || isSeat(next), "denied");
                after.blocks.put(cell, new BlockStateData(rack ? RACK : FREE_PLACE).withPayload(next.toCellData().withMember(member)));
                return;
            }
            var data = state.payloadAs(FreePlaceCellData.class).orElse(null);
            check(data != null && FreePlaceModel.isKnownId(data.modelId())
                    && old.equals(FreePlaceConfig.fromCellData(state.id(), data)), "stale");
            if (state.id().equals(RACK)) {
                check(ITrainsRackLayout.isRack(old) && (next == null || ITrainsRackLayout.isRack(next)), "denied");
                // Neither the packet nor undo history owns any items.
                before.blocks.put(cell, state.withPayload(old.toCellData().withMember(data.member())));
                after.blocks.put(cell, next == null ? BlockStateData.AIR : state.withPayload(next.toCellData().withMember(member)));
                return;
            }
            if (!state.id().equals(FREE_PLACE)) {
                // Fixed AC units and roof vents may only be translated.
                check(next != null && !old.model().seat() && state.id().equals(old.model().blockId())
                        && old.withOffset(next.offsetX(), next.offsetY(), next.offsetZ()).equals(next), "denied");
                after.blocks.put(cell, state.withPayload(data.withOffset(next.offsetX(), next.offsetY(), next.offsetZ())));
                return;
            }
            check(isSeat(old) && (next == null || isSeat(next)), "denied");
            after.blocks.put(cell, next == null ? BlockStateData.AIR : state.withPayload(next.toCellData().withMember(member)));
        }

        private static boolean isSeat(FreePlaceConfig config) {
            return config.modelId().equals(FreePlaceModel.ID_HARD_SEAT)
                    || config.modelId().equals(FreePlaceModel.ID_SOFT_SEAT);
        }

        // Browsing a draft, undoing or redoing it must not close a sash a passenger just opened.
        private Batch rebase(Batch original) {
            Changes before = original.before;
            Changes after = original.after;
            for (var old : original.before.stickers.values()) {
                StickerEntry current = live.get(old.id());
                if (old.equals(current)) continue;
                check(WindowEditMerge.sameStructure(old, current), "stale");
                if (before == original.before) {
                    before = new Changes(before.blocks, new LinkedHashMap<>(before.stickers));
                    after = new Changes(after.blocks, new LinkedHashMap<>(after.stickers));
                }
                before.stickers.put(old.id(), current);
                after.stickers.computeIfPresent(old.id(),
                        (key, next) -> WindowEditMerge.mergeOpenings(old, current, next));
            }
            return new Batch(original.carriage, original.count, before, after);
        }

        /** Apply, undo and redo transform only the rack. Take cargo from the live cell at commit
         * time and keep it out of both history stacks, including when a placement is undone. */
        private Batch withLiveCargo(Batch history) {
            Changes before = history.before;
            Changes after = history.after;
            for (var entry : history.before.blocks.entrySet()) {
                var old = entry.getValue();
                if (!old.id().equals(RACK)) continue;
                Cell cell = entry.getKey();
                checkCell(cell);
                var live = space.getBlock(cell);
                check(live.id().equals(RACK), "stale");
                var cargo = live.payloadAs(FreePlaceCellData.class).orElse(null);
                if (cargo == null || !cargo.hasCargo()) continue;
                var next = history.after.blocks.get(cell);
                check(!next.isAir(), "rackFull");
                if (before == history.before) {
                    before = new Changes(new LinkedHashMap<>(before.blocks), before.stickers);
                    after = new Changes(new LinkedHashMap<>(after.blocks), after.stickers);
                }
                var previousPose = old.payloadAs(FreePlaceCellData.class).orElseThrow();
                var nextPose = next.payloadAs(FreePlaceCellData.class).orElseThrow();
                before.blocks.put(cell, old.withPayload(previousPose.withCargoFrom(cargo)));
                after.blocks.put(cell, next.withPayload(nextPose.withCargoFrom(cargo)));
            }
            return new Batch(history.carriage, history.count, before, after);
        }

        Batch commit(Batch requested) {
            Batch history = rebase(requested);
            Batch batch = withLiveCargo(history);
            Map<Item, Integer> cost = new LinkedHashMap<>();
            validateBlocks(batch, cost);
            validateStickers(batch);
            Map<Integer, ItemStack> inventory = inventoryChanges(cost);
            var changed = new LinkedHashSet<LevelChunk>();
            try {
                BlockSpaceOps.runAtomic(space, BlockSpace.WriteMode.STRUCTURE_RAW, tx -> {
                    // Removing the host first would let CarriageBlockSpace detach fragments
                    // before the transaction could record their prior values for rollback.
                    if (space.isCarriageSpace()) {
                        for (var old : batch.before.stickers.values()) {
                            check(tx.removeAttachment(old.anchorCell(), old.id()), "stale");
                        }
                    }
                    for (var entry : batch.after.blocks.entrySet()) {
                        if (entry.getValue().equals(batch.before.blocks.get(entry.getKey()))) continue;
                        check(tx.setBlock(entry.getKey(), entry.getValue()), "failed");
                    }
                    if (space.isCarriageSpace()) {
                        for (var next : batch.after.stickers.values()) {
                            tx.putAttachment(next.anchorCell(), AttachmentData.sticker(next.toAttachmentPayload()));
                        }
                    } else {
                        // The single-item API synchronizes a full chunk after every write. Stage the
                        // changed chunks here and publish each exactly once, after the batch commits.
                        writeStatic(batch, changed);
                    }
                });
            } catch (RuntimeException failure) {
                if (!changed.isEmpty()) writeStatic(batch.inverse(), changed);
                throw failure;
            }
            if (!inventory.isEmpty()) {
                inventory.forEach(player.getInventory()::setItem);
                player.getInventory().setChanged();
                player.inventoryMenu.broadcastChanges();
            }
            for (var next : batch.after.stickers.values()) {
                if (space.isCarriageSpace()) {
                    FreePaintServerStore.upsertCarriageStickerHashes(batch.carriage, next.id(), next.referencedImageHashes());
                } else {
                    FreePaintServerStore.upsertWorldSticker(level, next);
                }
            }
            for (var old : batch.before.stickers.values()) {
                if (batch.after.stickers.containsKey(old.id())) continue;
                if (space.isCarriageSpace()) FreePaintServerStore.releaseCarriageSticker(batch.carriage, old.id());
                else FreePaintServerStore.releaseWorldSticker(level, old.id());
            }
            changed.forEach(StickerServerStore::syncChangedChunk);
            return history;
        }

        private void writeStatic(Batch batch, Set<LevelChunk> changed) {
            for (var old : batch.before.stickers.values()) {
                var chunk = level.getChunkAt(NeoForgeLevelBlockSpace.toBlockPos(old.anchorCell()));
                changed.add(chunk);
                chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).removeById(old.id());
            }
            for (var next : batch.after.stickers.values()) {
                var chunk = level.getChunkAt(NeoForgeLevelBlockSpace.toBlockPos(next.anchorCell()));
                changed.add(chunk);
                chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).put(next);
            }
        }

        private void validateBlocks(Batch batch, Map<Item, Integer> cost) {
            for (var change : batch.after.blocks.entrySet()) {
                Cell cell = change.getKey();
                checkCell(cell);
                var original = batch.before.blocks.get(cell);
                check(original.equals(space.getBlock(cell)), "stale");
                var next = change.getValue();
                if (original.equals(next)) continue;
                BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
                if (original.isAir()) {
                    // Bench void helper cells and other special blocks can appear as air to a capture.
                    if (space.isStaticWorld()) check(level.isEmptyBlock(pos), "overlap");
                    if (next.id().equals(RACK)) {
                        check(ITrainsRackLayout.hasWall(cell, wall -> {
                            if (!space.inBounds(wall) || !mayEdit.test(wall)) return false;
                            var support = batch.after.blocks.getOrDefault(wall, space.getBlock(wall));
                            return ITrainsRackLayout.support(support.id(), support.id().equals(FREE_PLACE)
                                    || support.payloadAs(FreePlaceCellData.class).isPresent());
                        }), "host");
                    } else {
                        Cell floor = new Cell(cell.x(), cell.y() - 1, cell.z());
                        checkCell(floor);
                        var support = batch.after.blocks.getOrDefault(floor, space.getBlock(floor));
                        check(!support.isAir() && !support.id().isWater() && !support.id().path().contains("door")
                                && !support.id().equals(FREE_PLACE) && support.payloadAs(FreePlaceCellData.class).isEmpty(), "floor");
                    }
                    cost.merge(furnitureItem(next), 1, Integer::sum);
                } else if (original.id().equals(FREE_PLACE)) {
                    if (!next.isAir()) {
                        var oldData = original.payloadAs(FreePlaceCellData.class).orElseThrow();
                        var newData = next.payloadAs(FreePlaceCellData.class).orElseThrow();
                        if (oldData.withMember(null).equals(newData.withMember(null))) continue;
                        if (!oldData.modelId().equals(newData.modelId())) {
                            cost.merge(furnitureItem(original), -1, Integer::sum);
                            cost.merge(furnitureItem(next), 1, Integer::sum);
                        }
                    }
                    Vec p = space.worldPose().transform(new Vec(cell.x() + .5, cell.y() + .5, cell.z() + .5));
                    var bounds = new net.minecraft.world.phys.AABB(p.x()-4, p.y()-4, p.z()-4, p.x()+4, p.y()+4, p.z()+4);
                    check(level.getEntitiesOfClass(HexieSeatEntity.class, bounds,
                            s -> s.isVehicle() && pos.equals(s.seatAnchor())
                                    && Objects.equals(batch.carriage, s.attachedCarriageId().orElse(null))).isEmpty(), "occupied");
                }
                if (next.isAir()) {
                    // A seat carrying an unrelated decal must not silently erase the decal.
                    check(space.attachmentsAt(cell).stream().allMatch(a -> batch.before.stickers.containsKey(a.attachmentId())),
                            "occupied");
                    cost.merge(furnitureItem(original), -1, Integer::sum);
                }
            }
        }

        private static Item furnitureItem(BlockStateData state) {
            if (state.id().equals(RACK)) return NeoForgeCustomRegistries.FREE_PLACE_LUGGAGE_RACK_ITEM.get();
            check(state.id().equals(FREE_PLACE), "denied");
            return switch (state.payloadAs(FreePlaceCellData.class).orElseThrow().modelId()) {
                case FreePlaceModel.ID_HARD_SEAT -> NeoForgeCustomRegistries.FREE_PLACE_ITEM.get();
                case FreePlaceModel.ID_SOFT_SEAT -> NeoForgeCustomRegistries.FREE_PLACE_SOFT_SEAT.get();
                default -> throw new Refused("denied");
            };
        }

        /** Simulate all item consumption and returns before mutating the carriage or inventory. */
        private Map<Integer, ItemStack> inventoryChanges(Map<Item, Integer> cost) {
            Map<Integer, ItemStack> changed = new LinkedHashMap<>();
            if (player.getAbilities().instabuild || cost.isEmpty()) return changed;
            var inv = player.getInventory();
            for (var need : cost.entrySet()) {
                int left = need.getValue();
                if (left <= 0) continue;
                for (int i = 0; i < inv.getContainerSize() && left > 0; i++) {
                    var stack = inv.getItem(i);
                    if (!stack.is(need.getKey())) continue;
                    int take = Math.min(stack.getCount(), left);
                    changed.put(i, stack.copyWithCount(stack.getCount() - take));
                    left -= take;
                }
                check(left == 0, "material");
            }
            for (var give : cost.entrySet()) {
                int left = -give.getValue();
                if (left <= 0) continue;
                var item = new ItemStack(give.getKey());
                for (int pass = 0; pass < 2 && left > 0; pass++) {
                    for (int i = 0; i < inv.items.size() && left > 0; i++) {
                        var stack = changed.getOrDefault(i, inv.getItem(i));
                        if (pass == 0 ? !ItemStack.isSameItemSameComponents(stack, item) : !stack.isEmpty()) continue;
                        int add = Math.min(item.getMaxStackSize() - stack.getCount(), left);
                        if (add > 0) {
                            changed.put(i, item.copyWithCount(stack.getCount() + add));
                            left -= add;
                        }
                    }
                }
                check(left == 0, "inventory");
            }
            return changed;
        }

        private void validateStickers(Batch batch) {
            if (batch.before.stickers.isEmpty() && batch.after.stickers.isEmpty()) return;
            for (var old : batch.before.stickers.values()) {
                checkCell(old.anchorCell());
                check(old.equals(live.get(old.id())), "stale");
            }
            // Reserve existing non-fragment slots, excluding this operation's own previous values.
            var occupied = new HashSet<AnchorKey>();
            var windows = new ArrayList<StickerEntry>();
            for (var entry : live.values()) {
                if (batch.before.stickers.containsKey(entry.id()) || entry.fragment() != null) continue;
                occupied.add(entry.anchorKey());
                if (entry.mode() == StickerMode.WINDOW) windows.add(entry);
            }
            Set<String> images = new HashSet<>();
            Set<Cell> checked = new HashSet<>();
            Set<Item> tools = new HashSet<>();
            Set<UUID> oldGroups = new HashSet<>();
            for (var entry : batch.before.stickers.values()) {
                if (entry.fragment() != null) oldGroups.add(entry.fragment().placementId());
            }
            for (var entry : batch.after.stickers.values()) {
                Cell anchor = entry.anchorCell();
                checkCell(anchor);
                check(!live.containsKey(entry.id()) || batch.before.stickers.containsKey(entry.id()), "stale");
                var fragment = entry.fragment();
                if (fragment != null) validateMesh(anchor, fragment, checked);
                if (fragment == null || !fragment.onCarriageBody()) {
                    var host = batch.after.blocks.getOrDefault(anchor, space.getBlock(anchor));
                    check(!host.isAir() && !host.id().isWater()
                            && (entry.mode() != StickerMode.WINDOW || !host.id().path().contains("door")), "host");
                }
                if (fragment == null) {
                    check(occupied.add(entry.anchorKey()), "overlap");
                    for (Cell target : entry.footprint()) {
                        if (!checked.add(target)) continue;
                        check(target.x() >= bounds.minX() && target.x() < bounds.maxX()
                                && target.y() >= bounds.minY() && target.y() < bounds.maxY()
                                && target.z() >= bounds.minZ() && target.z() < bounds.maxZ(), "host");
                        checkCell(target);
                    }
                }
                if (entry.mode() == StickerMode.WINDOW) {
                    for (var other : windows) check(!overlappingWindows(entry, other), "overlap");
                    windows.add(entry);
                } else if (images.add(entry.decal().imageHash())) {
                    check(AssetHash.isValidHex(entry.decal().imageHash())
                            && StickerServerStore.hasImage(entry.decal().imageHash()), "image");
                }
                var old = batch.before.stickers.get(entry.id());
                boolean changedType = old != null && entry.mode() == StickerMode.WINDOW
                        && old.window().motion().style() != entry.window().motion().style();
                if (!player.getAbilities().instabuild && (old == null || changedType)
                        && !(fragment != null && oldGroups.contains(fragment.placementId()))) {
                    Item tool = entry.mode() == StickerMode.WINDOW
                            ? NeoForgeCustomRegistries.windowItem(entry.window().motion().style())
                            : NeoForgeCustomRegistries.CUSTOM_STICKER.get();
                    if (tools.add(tool)) {
                        check(player.getInventory().items.stream().anyMatch(stack -> stack.is(tool))
                                || player.getOffhandItem().is(tool), "tool");
                    }
                }
            }
        }

        private void validateMesh(Cell anchor, DecalFragment fragment, Set<Cell> checked) {
            var mesh = fragment.mesh();
            Vec mid = mesh.center(), half = mesh.halfSize();
            Vec min = mid.sub(half), max = mid.add(half);
            if (fragment.onCarriageBody()) {
                check(space.isCarriageSpace() && anchor.equals(new Cell(0, 0, 0)), "denied");
            } else {
                // Animated parts use authored coordinates. Their frame follows the validated owner.
                check(min.x() >= -16 && min.y() >= -16 && min.z() >= -16
                        && max.x() <= 17 && max.y() <= 17 && max.z() <= 17, "host");
                if (fragment.moving()) return;
            }
            // Rigid skins are in owner space (or carriage-local for @body). Validate the actual
            // hit locations as well as the packet's anchor, allowing a small outward render bias.
            for (int i = 0; i < mesh.vertexCount(); i++) {
                Cell hit = new Cell(hitCell(anchor.x() + mesh.x(i), bounds.minX(), bounds.maxX()),
                        hitCell(anchor.y() + mesh.y(i), bounds.minY(), bounds.maxY()),
                        hitCell(anchor.z() + mesh.z(i), bounds.minZ(), bounds.maxZ()));
                if (checked.add(hit)) checkCell(hit);
            }
        }

        private static int hitCell(double value, double min, double max) {
            check(value >= min - .125 && value <= max + .125, "host");
            return (int) Math.clamp(Math.floor(value), min, max - 1);
        }

        private static boolean overlappingWindows(StickerEntry a, StickerEntry b) {
            Cell cell = b.anchorCell();
            if (a.facing() != b.facing() || !a.inAnchorLayer(cell.x(), cell.y(), cell.z())) return false;
            var first = a.window();
            var second = b.window();
            var uv = StickerPlaneMath.project(a.anchorCell(), a.facing(),
                    StickerPlaneMath.unproject(cell, b.facing(), second.offsetU(), second.offsetV(), 0));
            return Math.abs(first.offsetU() - uv.u()) < (first.width() + second.width()) * .5 - 1e-5
                    && Math.abs(first.offsetV() - uv.v()) < (first.height() + second.height()) * .5 - 1e-5;
        }
    }
}
