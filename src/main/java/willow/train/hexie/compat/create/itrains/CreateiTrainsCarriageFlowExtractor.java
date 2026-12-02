package willow.train.hexie.compat.create.itrains;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.sticker.ContraptionStickerHost;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CarriageNoSignEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CarriageTypeSignEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.SS7DHeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.TrainSpeedSignEntityView;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelExtension;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingSurfaceView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingsView;
import willow.train.hexie.compat.create.interaction.ContraptionInteractionTargets;
import willow.train.hexie.compat.create.panel.CreatePanelInteractionTarget;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.itrains.LiveCarriageFlowSnapshot;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.sticker.StickerEntry;

/**
 * Extracts a normalized client-side {@link LiveCarriageFlowSnapshot} directly from an assembled
 * Create / Snapshot contraption entity for 3D CarriageFlow previewing and planar Sticker /
 * FreePlace dragging inside iTrains Overview.
 */
public final class CreateiTrainsCarriageFlowExtractor {
    private static final int MAX_PREVIEW_BLOCKS = 32768;

    private CreateiTrainsCarriageFlowExtractor() {}

    public static int fingerprint(@Nullable Level level, int entityId) {
        AbstractContraptionEntity carrier = resolveCarrier(level, entityId);
        if (carrier == null) return 0;
        var contraption = carrier.getContraption();
        Map<BlockPos, StructureBlockInfo> blocks = contraption.getBlocks();
        if (blocks.isEmpty()) return 0;
        int hash = blocks.size() * 31;
        for (var entry : blocks.entrySet()) {
            StructureBlockInfo info = entry.getValue();
            if (info == null || info.state().isAir()) continue;
            int itemHash = entry.getKey().hashCode() * 31 + Block.getId(info.state());
            if (info.nbt() != null) {
                itemHash = itemHash * 31 + info.nbt().hashCode();
            }
            hash ^= Integer.rotateLeft(itemHash, entry.getKey().hashCode() & 31);
        }
        if (contraption instanceof ContraptionStickerHost host) {
            hash = hash * 31 + Long.hashCode(host.hexie$stickerRevision());
            hash = hash * 31 + host.hexie$stickers().hashCode();
        }
        return hash == 0 ? 1 : hash;
    }

    public static @Nullable LiveCarriageFlowSnapshot capture(@Nullable Level level, int entityId) {
        AbstractContraptionEntity carrier = resolveCarrier(level, entityId);
        if (carrier == null) return null;
        var contraption = carrier.getContraption();
        Map<BlockPos, StructureBlockInfo> blocks = contraption.getBlocks();
        if (blocks.isEmpty() || blocks.size() > MAX_PREVIEW_BLOCKS) return null;

        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        int nonAirCount = 0;

        for (var entry : blocks.entrySet()) {
            StructureBlockInfo info = entry.getValue();
            if (info == null || info.state().isAir()) continue;
            BlockPos p = entry.getKey();
            if (p.getX() < minX) minX = p.getX();
            if (p.getX() > maxX) maxX = p.getX();
            if (p.getY() < minY) minY = p.getY();
            if (p.getY() > maxY) maxY = p.getY();
            if (p.getZ() < minZ) minZ = p.getZ();
            if (p.getZ() > maxZ) maxZ = p.getZ();
            nonAirCount++;
        }
        if (nonAirCount == 0) return null;

        int spanX = maxX - minX + 1;
        int spanY = maxY - minY + 1;
        int spanZ = maxZ - minZ + 1;
        if (spanX > 256 || spanY > 256 || spanZ > 256) return null;
        BlockPos originOffset = new BlockPos(minX, minY, minZ);

        var view = new CreatePanelInteractionTarget.CapturedView(carrier);
        var partBridge = HexieBridges.partBlock();
        var partStructures = partBridge.partStructures();
        var blockInit = HexieBridges.worldRegistry().blockInit();
        var displayPanel = HexieBridges.signBlock().passengerDisplayPanel();
        var displayMount = HexieBridges.signBlock().panelDisplayMount();
        var bogeyResolver = HexieBridges.vehicle().assemblyBogeySupport();

        Set<BlockPos> bogeyPositions = new HashSet<>();
        for (BlockPos bp : ContraptionInteractionTargets.bogeys(contraption)) {
            var support = bogeyResolver.resolve(blocks, bp);
            if (support != null) {
                bogeyPositions.add(support.position().immutable());
            }
            bogeyPositions.add(bp.immutable());
        }
        for (var entry : blocks.entrySet()) {
            StructureBlockInfo info = entry.getValue();
            if (info == null || info.state().isAir()) continue;
            if (bogeyResolver.resolve(blocks, entry.getKey()) != null) {
                bogeyPositions.add(entry.getKey().immutable());
            }
        }

        int floorY = estimateFloorY(blocks, bogeyPositions, minY, spanY);
        boolean alongX = spanX > spanZ;
        int latMax = (alongX ? spanZ : spanX) - 1;

        Map<BlockPos, BlockPos> rawToRoot = new HashMap<>(nonAirCount);
        Map<BlockPos, BlockState> rootStates = new HashMap<>();
        for (var entry : blocks.entrySet()) {
            StructureBlockInfo info = entry.getValue();
            if (info == null || info.state().isAir()) continue;
            BlockPos rawPos = entry.getKey();
            var resolved = partStructures.resolve(view, rawPos);
            BlockPos rootPos = resolved == null ? rawPos : resolved.pos().immutable();
            BlockState rootState = resolved == null ? info.state() : resolved.state();
            rawToRoot.put(rawPos, rootPos);
            rootStates.putIfAbsent(rootPos, rootState);
        }

        Map<BlockPos, EnumSet<iTrainsCategory>> rootCategories = new HashMap<>();
        for (var rootEntry : rootStates.entrySet()) {
            BlockPos rootPos = rootEntry.getKey();
            BlockState rootState = rootEntry.getValue();
            EnumSet<iTrainsCategory> cats = EnumSet.noneOf(iTrainsCategory.class);

            var be = view.getBlockEntity(rootPos);
            if (be instanceof CarriageTypeSignEntityView) cats.add(iTrainsCategory.CARRIAGE_TYPE);
            if (be instanceof LacqueredBoardEntityView) cats.add(iTrainsCategory.LACQUERED_BOARD);
            if (be instanceof CarriageNoSignEntityView) cats.add(iTrainsCategory.CARRIAGE_NO);
            if (be instanceof TrainSpeedSignEntityView) cats.add(iTrainsCategory.TRAIN_SPEED);
            if (be instanceof CRH2HeadEntityView || be instanceof SS7DHeadEntityView) {
                cats.add(iTrainsCategory.HEAD_NUMBER);
            }
            if (be instanceof VehicleMarkingsView markings
                    && rootState.getBlock() instanceof VehicleMarkingSurfaceView surface) {
                BlockPos markingRoot = surface.markingRoot(view, rootPos, rootState);
                if (markingRoot.equals(rootPos)) {
                    if (markings.hasAnyMarkingText()) {
                        cats.add(iTrainsCategory.MODERN_MARKING);
                    }
                    int slots = Math.min(2, surface.markingSlots(rootState));
                    for (int s = 0; s < slots; s++) {
                        var label = markings.panelText(s);
                        if (label != null && !label.text().isBlank()) {
                            cats.add(iTrainsCategory.PANEL_TEXT);
                            break;
                        }
                    }
                }
            }
            if (iTrainsPresets.ENDFACE_25G_ID.equals(BuiltInRegistries.BLOCK.getKey(rootState.getBlock()))) {
                cats.add(iTrainsCategory.ENDFACE_25G);
            }
            if (displayPanel.supports(rootState.getBlock())
                    && rootState.hasProperty(displayMount.property())
                    && displayMount.hasNumber(rootState.getValue(displayMount.property()))) {
                cats.add(iTrainsCategory.ELECTRONIC_NUMBER);
            }
            if (isAppearanceState(rootState, blockInit)) {
                cats.add(iTrainsCategory.APPEARANCE);
            }
            if (bogeyPositions.contains(rootPos)) {
                cats.add(iTrainsCategory.BOGEY);
            }
            if (!cats.isEmpty()) {
                rootCategories.put(rootPos, cats);
            }
        }

        Map<BlockPos, Boolean> rootShell = new HashMap<>(rootStates.size());
        for (var rootEntry : rootStates.entrySet()) {
            BlockPos rootPos = rootEntry.getKey();
            BlockState rootState = rootEntry.getValue();
            int nx = rootPos.getX() - minX;
            int ny = rootPos.getY() - minY;
            int nz = rootPos.getZ() - minZ;
            boolean isBogey = bogeyPositions.contains(rootPos);
            rootShell.put(rootPos, classifyShell(rootState, nx, ny, nz, spanX, spanY, spanZ,
                    floorY, alongX, latMax, isBogey));
        }

        List<LiveCarriageFlowSnapshot.Cell> cells = new ArrayList<>(nonAirCount);
        List<LiveCarriageFlowSnapshot.FreePlaceItem> freePlaces = new ArrayList<>();
        int contentHash = blocks.size() * 31;
        for (var entry : blocks.entrySet()) {
            StructureBlockInfo info = entry.getValue();
            if (info == null || info.state().isAir()) continue;
            BlockPos rawPos = entry.getKey();
            BlockState state = info.state();
            int itemHash = rawPos.hashCode() * 31 + Block.getId(state);
            if (info.nbt() != null) {
                itemHash = itemHash * 31 + info.nbt().hashCode();
            }
            contentHash ^= Integer.rotateLeft(itemHash, rawPos.hashCode() & 31);

            BlockPos rawRoot = rawToRoot.getOrDefault(rawPos, rawPos);
            BlockPos normPos = new BlockPos(rawPos.getX() - minX, rawPos.getY() - minY, rawPos.getZ() - minZ);
            BlockPos normRoot = new BlockPos(rawRoot.getX() - minX, rawRoot.getY() - minY, rawRoot.getZ() - minZ);

            EnumSet<iTrainsCategory> cellCats = EnumSet.noneOf(iTrainsCategory.class);
            EnumSet<iTrainsCategory> fromRoot = rootCategories.get(rawRoot);
            if (fromRoot != null) cellCats.addAll(fromRoot);
            if (isAppearanceState(state, blockInit)) cellCats.add(iTrainsCategory.APPEARANCE);
            if (bogeyPositions.contains(rawPos)) cellCats.add(iTrainsCategory.BOGEY);

            boolean shell = rootShell.getOrDefault(rawRoot, Boolean.FALSE);
            CompoundTag nbtCopy = info.nbt() == null ? null : info.nbt().copy();
            cells.add(new LiveCarriageFlowSnapshot.Cell(
                    normPos, state, nbtCopy, shell, normRoot,
                    cellCats.isEmpty() ? List.of() : List.copyOf(cellCats)));

            if (state.getBlock() instanceof FreePlaceBlockType fpType) {
                FreePlaceConfig cfg = fpType.normalizeConfig(FreePlaceConfig.readNbt(info.nbt()));
                Direction planeNormal = inferFreePlacePlaneNormal(blocks, rawPos, cfg);
                freePlaces.add(new LiveCarriageFlowSnapshot.FreePlaceItem(
                        rawPos.immutable(), normPos, state, cfg, planeNormal, shell));
            }
        }

        List<LiveCarriageFlowSnapshot.StickerItem> stickers = new ArrayList<>();
        if (contraption instanceof ContraptionStickerHost host) {
            List<StickerEntry> hostStickers = host.hexie$stickers();
            contentHash = contentHash * 31 + Long.hashCode(host.hexie$stickerRevision());
            contentHash = contentHash * 31 + hostStickers.hashCode();
            for (StickerEntry se : hostStickers) {
                BlockPos normAnchor = se.anchorPos().subtract(originOffset);
                boolean stickerShell = inferStickerShell(se, rawToRoot, rootShell);
                stickers.add(new LiveCarriageFlowSnapshot.StickerItem(se, normAnchor, stickerShell));
            }
        }

        return new LiveCarriageFlowSnapshot(
                spanX, spanY, spanZ, originOffset,
                contentHash == 0 ? 1 : contentHash,
                cells, stickers, freePlaces);
    }

    private static boolean inferStickerShell(
            StickerEntry entry,
            Map<BlockPos, BlockPos> rawToRoot,
            Map<BlockPos, Boolean> rootShell) {
        BlockPos anchorRoot = rawToRoot.get(entry.anchorPos());
        if (anchorRoot != null && rootShell.containsKey(anchorRoot)) {
            return rootShell.get(anchorRoot);
        }
        for (BlockPos affected : entry.affectedPositions()) {
            BlockPos r = rawToRoot.get(affected);
            if (r != null && rootShell.containsKey(r)) {
                return rootShell.get(r);
            }
        }
        return entry.facing() != Direction.DOWN;
    }

    private static Direction inferFreePlacePlaneNormal(
            Map<BlockPos, StructureBlockInfo> blocks,
            BlockPos rawPos,
            FreePlaceConfig cfg) {
        if (cfg.model().seat()) {
            return Direction.UP;
        }
        if (hasSupportBlock(blocks, rawPos.below())) {
            return Direction.UP;
        }
        Direction bestHorizontal = null;
        double bestBias = -Double.MAX_VALUE;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            if (!hasSupportBlock(blocks, rawPos.relative(dir))) continue;
            double bias = cfg.offsetX() * dir.getStepX() + cfg.offsetZ() * dir.getStepZ();
            if (bias > bestBias) {
                bestBias = bias;
                bestHorizontal = dir.getOpposite();
            }
        }
        if (bestHorizontal != null) {
            return bestHorizontal;
        }
        if (hasSupportBlock(blocks, rawPos.above())) {
            return Direction.DOWN;
        }
        return Direction.UP;
    }

    private static boolean hasSupportBlock(Map<BlockPos, StructureBlockInfo> blocks, BlockPos pos) {
        StructureBlockInfo info = blocks.get(pos);
        if (info == null || info.state().isAir()) return false;
        return !(info.state().getBlock() instanceof FreePlaceBlockType);
    }

    private static @Nullable AbstractContraptionEntity resolveCarrier(@Nullable Level level, int entityId) {
        if (level == null || entityId < 0) return null;
        Entity entity = level.getEntity(entityId);
        if (!(entity instanceof AbstractContraptionEntity carrier)) return null;
        if (carrier.isRemoved() || carrier.getContraption() == null) return null;
        return carrier;
    }

    private static boolean isAppearanceState(BlockState state, willow.train.hexie.bridge.world.WorldRegistryBridge.BlockInitOperations blocks) {
        return state.is(blocks.panel25zOriginalMid())
                || state.is(blocks.window25zLevel())
                || state.is(blocks.ss7dSideCarport());
    }

    private static int estimateFloorY(
            Map<BlockPos, StructureBlockInfo> blocks,
            Set<BlockPos> bogeyPositions,
            int minY,
            int spanY) {
        var partBridge = HexieBridges.partBlock();
        Map<Integer, Integer> floorVotes = new HashMap<>();
        int maxBogeyY = -1;

        for (var entry : blocks.entrySet()) {
            StructureBlockInfo info = entry.getValue();
            if (info == null || info.state().isAir()) continue;
            int ny = entry.getKey().getY() - minY;
            if (bogeyPositions.contains(entry.getKey())) {
                if (ny > maxBogeyY) maxBogeyY = ny;
                continue;
            }
            PanelExtension ext = partBridge.panelExtension(info.state());
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(info.state().getBlock());
            String path = id == null ? "" : id.getPath().toLowerCase(Locale.ROOT);
            if (ext == PanelExtension.FLOOR || path.contains("floor") || path.contains("slab_")) {
                floorVotes.merge(ny, 1, Integer::sum);
            }
        }
        if (!floorVotes.isEmpty()) {
            int bestY = 0;
            int bestCount = -1;
            for (var e : floorVotes.entrySet()) {
                if (e.getValue() > bestCount || (e.getValue() == bestCount && e.getKey() < bestY)) {
                    bestCount = e.getValue();
                    bestY = e.getKey();
                }
            }
            return bestY;
        }
        if (maxBogeyY >= 0) {
            return Math.min(spanY - 1, maxBogeyY + 1);
        }
        return Math.min(spanY - 1, 1);
    }

    private static boolean classifyShell(
            BlockState state,
            int nx,
            int ny,
            int nz,
            int spanX,
            int spanY,
            int spanZ,
            int floorY,
            boolean alongX,
            int latMax,
            boolean isBogey) {
        if (isBogey) return false;
        if (state.getBlock() instanceof FreePlaceBlockType) return false;

        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String path = id == null ? "" : id.getPath().toLowerCase(Locale.ROOT);

        PanelExtension ext = HexieBridges.partBlock().panelExtension(state);
        if (ext == PanelExtension.ROOF || ext == PanelExtension.SIDE) return true;
        if (ext == PanelExtension.FLOOR || ext == PanelExtension.SKIRT) return false;

        if (path.contains("bogey") || path.contains("coupler")
                || path.contains("floor") || path.contains("skirt")
                || path.contains("seat") || path.contains("bed") || path.contains("berth")
                || path.contains("table") || path.contains("toilet") || path.contains("boiler")
                || path.contains("boiling_water") || path.contains("controls")
                || path.contains("chair") || path.contains("bench") || path.contains("sink")
                || path.contains("counter") || path.contains("cabinet") || path.contains("battery")
                || path.contains("underframe") || path.contains("chassis")) {
            return false;
        }

        if (path.contains("carport") || path.contains("roof") || path.contains("ceiling")
                || path.contains("air_condition") || path.contains("ventiduct")
                || path.contains("pantograph") || path.contains("insulator")) {
            return true;
        }
        if (path.contains("lacquered_board") || path.contains("carriage_type")
                || path.contains("carriage_no") || path.contains("train_speed")
                || path.contains("display_panel") || path.contains("side_display")
                || path.contains("end_face") || path.contains("endface")) {
            return true;
        }

        int lat = alongX ? nz : nx;
        boolean outerLat = latMax >= 2 && (lat == 0 || lat == latMax);
        boolean outerLong = alongX
                ? (spanX >= 3 && (nx == 0 || nx == spanX - 1))
                : (spanZ >= 3 && (nz == 0 || nz == spanZ - 1));

        if (ny > floorY && (path.contains("panel") || path.contains("window")
                || path.contains("glass") || path.contains("pane")
                || path.contains("door") || path.contains("wall"))) {
            return outerLat || outerLong || ny >= spanY - 1;
        }

        if (spanY >= 3 && ny >= spanY - 1 && ny > floorY) {
            return true;
        }
        return ny > floorY && outerLat;
    }
}
