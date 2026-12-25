package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.payload.DecalFragment;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.protocol.DecalPlacement;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRuntimeBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Server-thread lifecycle of client-baked images. No server model lookup or reprojection. */
public final class DecalStore {
    private static final Set<LevelChunk> ACTIVE = new HashSet<>();
    private static final Set<LevelChunk> CHANGED = new LinkedHashSet<>();
    private static final Map<LevelChunk, List<StickerEntry>> REMOVED = new HashMap<>();

    private DecalStore() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(DecalStore::load);
        NeoForge.EVENT_BUS.addListener(DecalStore::unload);
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> flush());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            ACTIVE.clear();
            CHANGED.clear();
            REMOVED.clear();
        });
    }

    // Resolve storage for the whole click first. Never force chunks into memory for an edit.
    static boolean place(ServerLevel level, DecalPlacement placement) {
        var sim = NeoForgeHexieServerState.simulationWorld();
        Map<LevelChunk, Integer> counts = new HashMap<>();
        Map<CarriageBlockSpace, List<DecalPlacement.Piece>> trains = new LinkedHashMap<>();
        for (var piece : placement.pieces()) {
            if (piece.carriage() == null) {
                BlockPos pos = NeoForgeLevelBlockSpace.toBlockPos(piece.owner());
                var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk == null || chunk.getBlockState(pos).isAir()) return false;
                counts.merge(chunk, 1, Integer::sum);
            } else {
                var space = sim == null ? null : sim.consists().blockSpace(piece.carriage()).orElse(null);
                if (space == null || !DecalFragment.CARRIAGE_BODY.equals(piece.part())
                        && space.getBlock(piece.owner()).isAir()) return false;
                trains.computeIfAbsent(space, key -> new ArrayList<>()).add(piece);
            }
        }
        // The same click may cross chunks, moving parts, and imported vehicles.
        long highest = 0;
        for (var e : counts.entrySet()) {
            var chunk = e.getKey();
            if (!chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) continue;
            var index = chunk.getData(StickerAttachments.CHUNK_STICKERS.get()).index();
            if (index.size() + e.getValue() > CustomNetOps.MAX_STICKERS_PER_CHUNK) return false;
            highest = Math.max(highest, index.highestDecalLayer());
        }
        for (var e : trains.entrySet()) {
            if (e.getKey().allAttachments().size() + e.getValue().size()
                    > CarriageInteractionProtocol.MAX_ATTACHMENTS) return false;
            highest = Math.max(highest, e.getKey().highestDecalLayer());
        }
        long layer = LayerSequence.next(level, highest);
        if (layer == 0) return false;
        for (var piece : placement.pieces()) {
            if (piece.carriage() == null) StickerServerStore.upsert(level, placement.entry(piece, layer));
        }
        Set<String> hash = Set.of(placement.image().imageHash());
        trains.forEach((space, pieces) -> {
            space.runBulkStructureEdit(() -> {
                for (var piece : pieces) {
                    var entry = placement.entry(piece, layer);
                    space.putAttachment(piece.owner(), AttachmentData.sticker(entry.toAttachmentPayload()));
                    FreePaintServerStore.upsertCarriageStickerHashes(space.spaceId(), entry.id(), hash);
                }
            });
            NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
        });
        if (!trains.isEmpty()) NeoForgeHexieServerState.markSavedDirty();
        return true;
    }

    static void track(LevelChunk chunk, ChunkStickerData data) {
        if (data.index().hasFragments()) ACTIVE.add(chunk);
        else ACTIVE.remove(chunk);
    }

    static void changed(LevelChunk chunk) {
        CHANGED.add(chunk);
        track(chunk, chunk.getData(StickerAttachments.CHUNK_STICKERS.get()));
    }

    public static void blockRemoved(LevelChunk chunk, BlockPos pos) {
        if (!((ServerLevel) chunk.getLevel()).getServer().isSameThread()) return;
        if (!ACTIVE.contains(chunk)) return;
        var data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        for (var entry : data.entriesAffecting(pos)) {
            if (entry.fragment() != null) REMOVED.computeIfAbsent(chunk, key -> new ArrayList<>()).add(entry);
        }
    }

    public static void pistonMoved(ServerLevel level, PistonMovingBlockEntity piston) {
        if (ACTIVE.isEmpty()) return;
        BlockPos to = piston.getBlockPos(), from = to.relative(piston.getMovementDirection().getOpposite());
        var source = level.getChunkSource().getChunkNow(from.getX() >> 4, from.getZ() >> 4);
        if (source == null || !ACTIVE.contains(source)) return;
        var data = source.getData(StickerAttachments.CHUNK_STICKERS.get());
        var fragments = data.entriesAffecting(from).stream().filter(entry -> entry.fragment() != null).toList();
        if (fragments.isEmpty()) return;
        var target = level.getChunkAt(to);
        StickerServerStore.moveAnchor(source, target, from, NeoForgeLevelBlockSpace.toCell(to), 0, fragments);
        changed(source);
        if (source != target) changed(target);
    }

    // Assembly and block transfers can still take their attachments during the same transaction.
    // Only remove the exact old record. A new block at the same coordinates cannot inherit it.
    private static void detach(LevelChunk chunk, List<StickerEntry> entries) {
        if (entries == null) return;
        var data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        for (var entry : entries) {
            if (data.findById(entry.id()).orElse(null) != entry) continue;
            data.removeById(entry.id());
            FreePaintServerStore.releaseWorldSticker(chunk.getLevel(), entry.id());
            chunk.setUnsaved(true);
            CHANGED.add(chunk);
        }
    }

    private static void flush() {
        if (!REMOVED.isEmpty()) {
            REMOVED.forEach(DecalStore::detach);
            REMOVED.clear();
        }
        if (!CHANGED.isEmpty()) {
            for (var chunk : CHANGED) StickerServerStore.syncChangedChunk(chunk);
            CHANGED.clear();
        }
    }

    private static void load(ChunkEvent.Load event) {
        if (!(event.getChunk() instanceof LevelChunk chunk) || !(chunk.getLevel() instanceof ServerLevel level)
                || !chunk.hasData(StickerAttachments.CHUNK_STICKERS.get())) return;
        var data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        if (!data.index().hasFragments()) return;
        var erased = Erasures.get(level).ids;
        if (!erased.isEmpty()) removeGroups(chunk, erased);
        track(chunk, data);
    }

    private static void unload(ChunkEvent.Unload event) {
        if (!(event.getChunk() instanceof LevelChunk chunk) || !(chunk.getLevel() instanceof ServerLevel)) return;
        detach(chunk, REMOVED.remove(chunk));
        ACTIVE.remove(chunk);
        CHANGED.remove(chunk);
    }

    private static boolean removeGroups(LevelChunk chunk, Set<UUID> ids) {
        var data = chunk.getData(StickerAttachments.CHUNK_STICKERS.get());
        boolean removed = false;
        for (var entry : data.index().allDecals()) {
            if (entry.fragment() == null || !ids.contains(entry.fragment().placementId())) continue;
            data.removeById(entry.id());
            FreePaintServerStore.releaseWorldSticker(chunk.getLevel(), entry.id());
            removed = true;
        }
        if (removed) chunk.setUnsaved(true);
        return removed;
    }

    static void erase(ServerLevel level, UUID id) {
        boolean found = false;
        var group = Set.of(id);
        for (var chunk : ACTIVE) {
            if (removeGroups(chunk, group)) {
                CHANGED.add(chunk);
                found = true;
            }
        }
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (sim != null) for (var consist : sim.consists().allConsists()) {
            for (UUID carriage : consist.orderedCarriages()) {
                var space = sim.consists().blockSpace(carriage).orElse(null);
                if (space == null) continue;
                var remove = new ArrayList<UUID>();
                for (var att : space.allAttachments()) {
                    if (att.payload() instanceof StickerAttachmentPayload p && p.fragment() != null
                            && id.equals(p.fragment().placementId())) remove.add(att.attachmentId());
                }
                if (remove.isEmpty()) continue;
                found = true;
                space.runBulkStructureEdit(() -> {
                    for (UUID key : remove) {
                        space.removeAttachment(key);
                        FreePaintServerStore.releaseCarriageSticker(carriage, key);
                    }
                });
                NeoForgeConsistRuntimeBridge.broadcastCarriageAttachments(space);
                NeoForgeHexieServerState.markSavedDirty();
            }
        }
        if (found) {
            var erased = Erasures.get(level);
            if (erased.ids.add(id)) erased.setDirty();
        }
    }

    /** One counter across dimensions and restarts. Keep it separate from the potentially large erasure list. */
    private static final class LayerSequence extends SavedData {
        private static final Factory<LayerSequence> FACTORY = new Factory<>(LayerSequence::new, LayerSequence::load);
        private long last;

        static long next(ServerLevel level, long highest) {
            var data = level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "hexie_decal_layers");
            long previous = Math.max(data.last, highest);
            if (previous >= Long.MAX_VALUE - 1) return 0; // The preview owns the final layer.
            // The time floor reduces collisions between templates imported from different worlds.
            // The saved counter establishes ordering even within one millisecond or after clock changes.
            data.last = Math.max(previous + 1, System.currentTimeMillis());
            data.setDirty();
            return data.last;
        }

        private static LayerSequence load(CompoundTag tag, HolderLookup.Provider registries) {
            var data = new LayerSequence();
            data.last = tag.getLong("Last");
            return data;
        }

        @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putLong("Last", last);
            return tag;
        }
    }

    /** A white brush can erase an image whose other half is in an unloaded chunk or another dimension. */
    private static final class Erasures extends SavedData {
        private final Set<UUID> ids = new HashSet<>();

        static Erasures get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage().computeIfAbsent(
                    new Factory<>(Erasures::new, Erasures::load), "hexie_erased_decals");
        }

        private static Erasures load(CompoundTag tag, HolderLookup.Provider registries) {
            var data = new Erasures();
            long[] words = tag.getLongArray("Groups");
            for (int i = 1; i < words.length; i += 2) data.ids.add(new UUID(words[i - 1], words[i]));
            return data;
        }

        @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            long[] words = new long[ids.size() * 2];
            int i = 0;
            for (var id : ids) {
                words[i++] = id.getMostSignificantBits();
                words[i++] = id.getLeastSignificantBits();
            }
            tag.putLongArray("Groups", words);
            return tag;
        }
    }
}
