package willow.train.hexie.compat.create.builder;

import com.mojang.logging.LogUtils;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlockEntity;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.foundation.utility.CreatePaths;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.archive.MissingBlockMigration;
import willow.train.hexie.builder.bench.BlockStateRotator;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.custom.CustomArchiveParticipant;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.flow.CarriageFlowCatalog;
import willow.train.hexie.flow.PrefabCarriageArchiveBuilder;
import willow.train.hexie.mc.neoforge1211.builder.CreateSchematicBridge;
import willow.train.hexie.mc.neoforge1211.builder.CreateSchematicBridge.ConversionResult;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.custom.TemplateStickers;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.running.bogey.BogeyArchiveParticipant;
import willow.train.hexie.running.bogey.BogeyStyleMigration;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;

/**
 * Create 6.0.10 schematic ({@code create:schematic}) converter registered with
 * {@link CreateSchematicBridge} when Create is installed.
 *
 * <p>Reads the referenced {@code .nbt} file strictly read-only, strips all Create
 * {@code super_glue} entities, chassis sticky faces, and glue BE tags, converts all
 * {@link AbstractBogeyBlock}s into canonical-NORTH {@link BogeyAttachmentPayload}s on
 * adjacent solid floor blocks, preserves any embedded {@code HexieStickers}, validates
 * Assembly Bench envelope limits, and encodes a self-contained {@code .crh} v3.1 archive.</p>
 */
public final class CreateSchematicConverter implements CreateSchematicBridge.Provider {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long MAX_NBT_BYTES = 32L * 1024L * 1024L;
    private static final String ERROR_MISSING_FILE = "message.hexie.builder.create_schematic_missing_file";
    private static final String ERROR_FILE_NOT_FOUND = "message.hexie.builder.create_schematic_file_not_found";
    private static final String ERROR_EMPTY = "message.hexie.builder.create_schematic_empty";
    private static final String ERROR_TOO_LARGE = "message.hexie.builder.create_schematic_too_large";

    private static final BlockStateData FALLBACK_FLOOR = new BlockStateData(BlockId.parse("minecraft:iron_block"));

    private static final Comparator<Cell> CELL_ORDER = Comparator.comparingInt(Cell::x)
            .thenComparingInt(Cell::y)
            .thenComparingInt(Cell::z);

    private static final Map<String, BuiltinBogeyModel> STANDALONE_BOGEY_DEFAULTS = Map.ofEntries(
            Map.entry("hx_standard_bogey", BuiltinBogeyModel.CW2),
            Map.entry("pk209p_bogey", BuiltinBogeyModel.PK209P),
            Map.entry("pk209p_no_motor_bogey", BuiltinBogeyModel.PK209P_NO_MOTOR),
            Map.entry("pk209p_backward_bogey", BuiltinBogeyModel.PK209P_BACKWARD),
            Map.entry("sw220k_bogey", BuiltinBogeyModel.SW220K),
            Map.entry("sw220k_backward_bogey", BuiltinBogeyModel.SW220K_BACKWARD),
            Map.entry("sw160_bogey", BuiltinBogeyModel.SW160),
            Map.entry("df11g_bogey", BuiltinBogeyModel.DF11G),
            Map.entry("df11g_backward_bogey", BuiltinBogeyModel.DF11G_BACKWARD),
            Map.entry("ss7d_front_bogey", BuiltinBogeyModel.SS7D_FRONT),
            Map.entry("qj_bogey", BuiltinBogeyModel.QJ),
            Map.entry("qj_backward_bogey", BuiltinBogeyModel.QJ_BACKWARD),
            Map.entry("dt206_bogey", BuiltinBogeyModel.DT206),
            Map.entry("sktb200_bogey", BuiltinBogeyModel.SKTB200),
            Map.entry("crh1a_motor_bogey", BuiltinBogeyModel.CRH1A_MOTOR),
            Map.entry("crh1a_trailer_bogey", BuiltinBogeyModel.CRH1A_TRAILER)
    );

    private static final Map<String, String> COUPLER_BLOCK_DEFAULTS = Map.of(
            "general_janney_coupler", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "scharfenberg_coupler", CouplerAdapterRules.SCHARFENBERG_MODEL,
            "crh1a_head", CouplerAdapterRules.SCHARFENBERG_MODEL,
            "crh2a_auto_coupler", CouplerAdapterRules.AUTO_MODEL,
            "crh2a_endface", CouplerAdapterRules.CRH2_SEMIAUTO_MODEL,
            "crh1a_endface", CouplerAdapterRules.CRH1A_SEMIPERMANENT_MODEL,
            "carriage25g_endface_dc600", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "ss7d_head", CouplerCellData.CANONICAL_KNUCKLE_MODEL
    );

    private record PaletteEntry(
            boolean skipped,
            boolean isCreateBogey,
            boolean bogeyXAxis,
            boolean bogeyDefaultUpsideDown,
            boolean solidFloorCandidate,
            @Nullable BlockId blockId,
            @Nullable BlockState state,
            Map<String, String> properties
    ) {
        static final PaletteEntry SKIPPED = new PaletteEntry(
                true, false, false, false, false, null, null, Map.of());
    }

    private record DetectedBogey(Cell cell, boolean xAxis, String modelId, boolean upsideDown) {}

    @Override
    public boolean isCreateSchematic(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.is(AllItems.SCHEMATIC.get());
    }

    @Override
    public boolean isEmptyCreateSchematic(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.is(AllItems.EMPTY_SCHEMATIC.get());
    }

    @Override
    public ItemStack createDisplaySchematicIcon() {
        return new ItemStack(AllItems.SCHEMATIC.get());
    }

    @Override
    public ConversionResult inspectAndConvert(
            ServerLevel level,
            ItemStack schematicStack,
            ContentAssetStore assetStore) {
        if (level == null || assetStore == null || !isCreateSchematic(schematicStack)) {
            return ConversionResult.fail(ERROR_MISSING_FILE, null);
        }

        String file = schematicStack.get(AllDataComponents.SCHEMATIC_FILE);
        String owner = schematicStack.get(AllDataComponents.SCHEMATIC_OWNER);
        if (file == null || file.isBlank() || owner == null || owner.isBlank() || !file.endsWith(".nbt")) {
            return ConversionResult.fail(ERROR_MISSING_FILE, null);
        }

        Path resolvedPath = resolveSchematicFile(level, owner, file);
        if (resolvedPath == null) {
            return ConversionResult.fail(ERROR_FILE_NOT_FOUND, file);
        }

        CompoundTag root;
        try (InputStream in = Files.newInputStream(resolvedPath, StandardOpenOption.READ)) {
            root = NbtIo.readCompressed(in, NbtAccounter.create(MAX_NBT_BYTES));
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("[HeXie-Create-Compat] Failed to read Create schematic {}", resolvedPath, ex);
            return ConversionResult.fail(ERROR_FILE_NOT_FOUND, file);
        }

        ListTag sizeTag = root.getList("size", Tag.TAG_INT);
        if (sizeTag.size() != 3 || sizeTag.getInt(0) < 1 || sizeTag.getInt(1) < 1 || sizeTag.getInt(2) < 1) {
            return ConversionResult.fail(ERROR_EMPTY, null);
        }

        List<PaletteEntry> palette = parsePalette(root.getList("palette", Tag.TAG_COMPOUND));
        ListTag blocksTag = root.getList("blocks", Tag.TAG_COMPOUND);
        if (palette.isEmpty() || blocksTag.isEmpty()) {
            return ConversionResult.fail(ERROR_EMPTY, null);
        }

        Map<Cell, BlockStateData> rawBlocks = new LinkedHashMap<>();
        Map<Cell, BlockStateData> floorCandidates = new LinkedHashMap<>();
        Map<Cell, DetectedBogey> detectedBogeys = new LinkedHashMap<>();

        for (Tag tag : blocksTag) {
            if (!(tag instanceof CompoundTag blockTag)) {
                continue;
            }
            int paletteIdx = blockTag.getInt("state");
            if (paletteIdx < 0 || paletteIdx >= palette.size()) {
                continue;
            }
            PaletteEntry entry = palette.get(paletteIdx);
            if (entry.skipped()) {
                continue;
            }
            ListTag posTag = blockTag.getList("pos", Tag.TAG_INT);
            if (posTag.size() != 3) {
                continue;
            }
            int x = posTag.getInt(0);
            int y = posTag.getInt(1);
            int z = posTag.getInt(2);
            Cell cell = new Cell(x, y, z);

            CompoundTag beNbt = blockTag.contains("nbt", Tag.TAG_COMPOUND)
                    ? stripGlueNbt(blockTag.getCompound("nbt").copy())
                    : null;

            if (entry.isCreateBogey()) {
                String modelId = resolveCreateBogeyModelId(beNbt);
                boolean upsideDown = readBogeyUpsideDown(beNbt, entry.bogeyDefaultUpsideDown());
                detectedBogeys.put(cell, new DetectedBogey(cell, entry.bogeyXAxis(), modelId, upsideDown));
                continue;
            }

            Optional<CellPayload> payload = (beNbt != null && !beNbt.isEmpty())
                    ? decodePayloadSafely(entry.blockId(), beNbt, entry.state(), new BlockPos(x, y, z))
                    : Optional.empty();
            BlockStateData rawState = new BlockStateData(entry.blockId(), entry.properties(), payload);
            BlockStateData migrated = MissingBlockMigration
                    .migrate(rawState, MissingBlockMigration.BlockCapabilities.DEFAULT)
                    .migrated();
            if (migrated.isAir()) {
                continue;
            }
            rawBlocks.put(cell, migrated);
            if (entry.solidFloorCandidate() && migrated.blockId().equals(entry.blockId())) {
                floorCandidates.put(cell, new BlockStateData(migrated.blockId(), migrated.properties()));
            }
        }

        if (rawBlocks.isEmpty() && detectedBogeys.isEmpty()) {
            return ConversionResult.fail(ERROR_EMPTY, null);
        }

        // Replace every detected Create/addon bogey block with a nearby solid floor block.
        for (DetectedBogey bogey : detectedBogeys.values()) {
            BlockStateData floor = pickReplacementFloorBlock(bogey.cell(), floorCandidates);
            rawBlocks.put(bogey.cell(), floor);
        }

        // Determine canonical longitudinal axis (Z): rotate 90 deg CW if bogeys run on X (or longer span is X).
        boolean rotate90Cw = shouldRotateToCanonicalZ(rawBlocks.keySet(), detectedBogeys);
        int rotSteps = rotate90Cw ? 1 : 0;

        Map<Cell, BlockStateData> rotatedBlocks = new LinkedHashMap<>(rawBlocks.size());
        for (Map.Entry<Cell, BlockStateData> e : rawBlocks.entrySet()) {
            Cell dstCell = rotSteps == 0 ? e.getKey() : BlockStateRotator.rotateCell(e.getKey(), rotSteps);
            BlockStateData dstState = rotSteps == 0
                    ? e.getValue()
                    : BlockStateRotator.rotateStateAndPayload(e.getValue(), rotSteps, Face.WEST, Face.NORTH);
            rotatedBlocks.put(dstCell, dstState);
        }

        List<DetectedBogey> rotatedBogeys = new ArrayList<>(detectedBogeys.size());
        for (DetectedBogey bogey : detectedBogeys.values()) {
            Cell dstCell = rotSteps == 0 ? bogey.cell() : BlockStateRotator.rotateCell(bogey.cell(), rotSteps);
            rotatedBogeys.add(new DetectedBogey(dstCell, false, bogey.modelId(), bogey.upsideDown()));
        }

        // Compute tight bounding box across all remaining non-air blocks & bogey attachments.
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell c : rotatedBlocks.keySet()) {
            if (c.x() < minX) minX = c.x();
            if (c.x() > maxX) maxX = c.x();
            if (c.y() < minY) minY = c.y();
            if (c.y() > maxY) maxY = c.y();
            if (c.z() < minZ) minZ = c.z();
            if (c.z() > maxZ) maxZ = c.z();
        }
        for (DetectedBogey b : rotatedBogeys) {
            Cell c = b.cell();
            if (c.x() < minX) minX = c.x();
            if (c.x() > maxX) maxX = c.x();
            if (c.y() < minY) minY = c.y();
            if (c.y() > maxY) maxY = c.y();
            if (c.z() < minZ) minZ = c.z();
            if (c.z() > maxZ) maxZ = c.z();
        }

        int spanX = maxX - minX + 1;
        int spanY = maxY - minY + 1;
        int spanZ = maxZ - minZ + 1;
        if (spanX > CarriageAssemblyBench.MAX_WIDTH_X
                || spanY > CarriageAssemblyBench.MAX_HEIGHT_Y
                || spanZ > CarriageAssemblyBench.MAX_LENGTH_Z) {
            return ConversionResult.fail(ERROR_TOO_LARGE, spanX + "x" + spanY + "x" + spanZ);
        }

        // Exact bench centering formula: localX = (x - minX) - (spanX / 2), localY = y - minY, localZ = (z - minZ) - (spanZ / 2).
        int shiftX = -minX - (spanX / 2);
        int shiftY = -minY;
        int shiftZ = -minZ - (spanZ / 2);

        List<Cell> sortedRotCells = new ArrayList<>(rotatedBlocks.keySet());
        sortedRotCells.sort(CELL_ORDER);
        Map<Cell, BlockStateData> canonicalBlocks = new LinkedHashMap<>(sortedRotCells.size());
        for (Cell rc : sortedRotCells) {
            Cell local = new Cell(rc.x() + shiftX, rc.y() + shiftY, rc.z() + shiftZ);
            canonicalBlocks.put(local, markAssembledIfSupported(rotatedBlocks.get(rc)));
        }

        // Build canonical-NORTH BogeyAttachmentPayload entries in BogeyArchiveParticipant.SECTION_ID.
        Map<Cell, List<AttachmentData>> bogeySectionAttachments = new LinkedHashMap<>();
        Map<Cell, List<BogeyAttachmentPayload>> canonicalAttachedBogeys = new LinkedHashMap<>();
        for (DetectedBogey b : rotatedBogeys) {
            Cell local = new Cell(b.cell().x() + shiftX, b.cell().y() + shiftY, b.cell().z() + shiftZ);
            BogeyCellData bogeyData = new BogeyCellData(
                    b.modelId(), BogeyTuning.DEFAULT_HEIGHT, 0, false, false, b.upsideDown());
            BogeyAttachmentPayload bp = new BogeyAttachmentPayload(UUID.randomUUID(), local, bogeyData, false);
            bogeySectionAttachments.computeIfAbsent(local, ignored -> new ArrayList<>(1))
                    .add(AttachmentData.bogey(bp));
            canonicalAttachedBogeys.computeIfAbsent(local, ignored -> new ArrayList<>(1)).add(bp);
        }

        Map<String, ArchiveParticipant.SectionData> participantSections = new LinkedHashMap<>();
        if (!bogeySectionAttachments.isEmpty()) {
            participantSections.put(
                    BogeyArchiveParticipant.SECTION_ID,
                    new ArchiveParticipant.SectionData(Map.of(), bogeySectionAttachments, Set.of()));
        }

        List<AssetHash> retainedAssets = new ArrayList<>();
        try {
            // Preserve embedded HexieStickers (and PNG assets) if present in the schematic root tag.
            TemplateStickers.Captured capturedStickers = TemplateStickers.readFromTag(root);
            if (!capturedStickers.isEmpty()) {
                int localMinX = -(spanX / 2);
                int localMaxX = localMinX + spanX - 1;
                int localMinZ = -(spanZ / 2);
                int localMaxZ = localMinZ + spanZ - 1;

                Map<Cell, List<AttachmentData>> stickerSectionAttachments = new LinkedHashMap<>();
                Set<String> usedStickerImageHashes = new HashSet<>();
                for (StickerData.StickerEntry entry : capturedStickers.entries()) {
                    StickerAttachmentPayload payload = entry.toAttachmentPayload();
                    Cell rotAnchor = rotSteps == 0
                            ? payload.anchorCell()
                            : BlockStateRotator.rotateCell(payload.anchorCell(), rotSteps);
                    Cell localAnchor = new Cell(
                            rotAnchor.x() + shiftX, rotAnchor.y() + shiftY, rotAnchor.z() + shiftZ);
                    if (localAnchor.x() < localMinX || localAnchor.x() > localMaxX
                            || localAnchor.y() < 0 || localAnchor.y() >= spanY
                            || localAnchor.z() < localMinZ || localAnchor.z() > localMaxZ) {
                        continue;
                    }
                    StickerAttachmentPayload canonicalSticker = payload
                            .rotateCW(rotSteps, localAnchor)
                            .withNewId(UUID.randomUUID());
                    stickerSectionAttachments
                            .computeIfAbsent(localAnchor, ignored -> new ArrayList<>(2))
                            .add(AttachmentData.sticker(canonicalSticker));
                    if (canonicalSticker.kind() == StickerAttachmentPayload.Kind.DECAL
                            && canonicalSticker.decal().hasImage()) {
                        usedStickerImageHashes.add(canonicalSticker.decal().imageHash());
                    }
                }

                for (Map.Entry<String, byte[]> img : capturedStickers.images().entrySet()) {
                    String hex = img.getKey();
                    byte[] bytes = img.getValue();
                    if (!usedStickerImageHashes.contains(hex)
                            || !AssetHash.isValidHex(hex)
                            || bytes == null
                            || bytes.length == 0
                            || bytes.length > AssetKind.STICKER_PNG.maxBytes()) {
                        continue;
                    }
                    try {
                        AssetHash hash = new AssetHash(hex);
                        assetStore.putVerified(AssetKind.STICKER_PNG, hash, bytes);
                        assetStore.retain(hash);
                        retainedAssets.add(hash);
                    } catch (IOException | IllegalArgumentException ex) {
                        LOGGER.debug("[HeXie-Create-Compat] Skipped invalid sticker image {}", hex, ex);
                    }
                }

                if (!stickerSectionAttachments.isEmpty()) {
                    participantSections.put(
                            CustomArchiveParticipant.SECTION_ID,
                            new ArchiveParticipant.SectionData(Map.of(), stickerSectionAttachments, Set.of()));
                }
            }

            // Collect embedded assets referenced by blocks & participant sections that are available in assetStore.
            Set<AssetHash> referencedHashes = new LinkedHashSet<>();
            for (BlockStateData state : canonicalBlocks.values()) {
                referencedHashes.addAll(state.referencedAssets());
            }
            for (ArchiveParticipant.SectionData sec : participantSections.values()) {
                referencedHashes.addAll(sec.referencedAssets());
            }
            Set<AssetHash> availableHashes = new LinkedHashSet<>();
            for (AssetHash h : referencedHashes) {
                if (assetStore.meta(h).isPresent() && assetStore.get(h).isPresent()) {
                    availableHashes.add(h);
                }
            }
            Map<AssetHash, CrhArchive.EmbeddedAsset> embeddedAssets = availableHashes.isEmpty()
                    ? Map.of()
                    : CrhArchiveCodec.collectEmbeddedAssets(availableHashes, assetStore);

            // Build bogey & coupler snapshots for the archive summary.
            List<CrhArchive.BogeySnapshot> bogeySnapshots = new ArrayList<>();
            List<CrhArchive.CouplerSnapshot> couplerSnapshots = new ArrayList<>();
            collectRunningGearSnapshots(
                    canonicalBlocks, canonicalAttachedBogeys, HexieCore.couplers(), bogeySnapshots, couplerSnapshots);

            String title = stripNbtExtension(file);
            double halfLength = spanZ * 0.5;
            CrhArchive.CarriageEntry carriageEntry = new CrhArchive.CarriageEntry(
                    spanX,
                    spanY,
                    spanZ,
                    halfLength,
                    halfLength,
                    false,
                    BogeyTuning.DEFAULT_HEIGHT,
                    canonicalBlocks,
                    bogeySnapshots,
                    couplerSnapshots,
                    participantSections);

            CrhArchive archive = new CrhArchive(
                    CrhArchive.Kind.CARRIAGE,
                    title,
                    owner,
                    System.currentTimeMillis(),
                    PrefabCarriageArchiveBuilder.DEFAULT_MOD_VERSION,
                    BogeyTuning.DEFAULT_HEIGHT,
                    List.of(carriageEntry),
                    List.of(),
                    embeddedAssets);

            byte[] encoded = CrhArchiveCodec.encode(archive);
            AssetHash archiveHash = assetStore.put(AssetKind.CRH_ARCHIVE, encoded);
            assetStore.retain(archiveHash);
            retainedAssets.add(archiveHash);

            StorageMediaRef floppyRef = StorageMediaRef.fromArchive(
                    StorageMediaRef.MediaKind.FLOPPY, archiveHash, archive);
            return new ConversionResult(
                    true,
                    null,
                    null,
                    floppyRef,
                    Math.max(CarriageAssemblyBench.MIN_WIDTH_X, spanX),
                    Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y, spanY),
                    Math.max(CarriageAssemblyBench.MIN_LENGTH_Z, spanZ),
                    retainedAssets);
        } catch (IOException | RuntimeException ex) {
            if (!retainedAssets.isEmpty()) {
                try {
                    assetStore.releaseAll(retainedAssets);
                } catch (RuntimeException releaseEx) {
                    ex.addSuppressed(releaseEx);
                }
            }
            LOGGER.warn("[HeXie-Create-Compat] Failed to convert Create schematic '{}'", file, ex);
            return ConversionResult.fail(ERROR_EMPTY, null);
        }
    }

    // =========================================================================
    // File Resolution (Read-Only, Path-Traversal Guarded)
    // =========================================================================

    private static @Nullable Path resolveSchematicFile(ServerLevel level, String owner, String file) {
        if (!file.endsWith(".nbt")) {
            return null;
        }
        try {
            Path uploadedDir = CreatePaths.UPLOADED_SCHEMATICS_DIR.toAbsolutePath().normalize();
            Path ownerDir = uploadedDir.resolve(Paths.get(owner)).normalize();
            if (ownerDir.startsWith(uploadedDir)) {
                Path candidate = ownerDir.resolve(Paths.get(file)).normalize();
                if (candidate.startsWith(ownerDir)
                        && candidate.startsWith(uploadedDir)
                        && candidate.getFileName().toString().endsWith(".nbt")
                        && Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
        } catch (InvalidPathException ignored) {
            // Fall through to optional singleplayer fallback check below.
        }

        if (level.getServer() != null && !level.getServer().isDedicatedServer()) {
            try {
                Path schematicsDir = CreatePaths.SCHEMATICS_DIR.toAbsolutePath().normalize();
                Path fallback = schematicsDir.resolve(Paths.get(file)).normalize();
                if (fallback.startsWith(schematicsDir)
                        && fallback.getFileName().toString().endsWith(".nbt")
                        && Files.isRegularFile(fallback)) {
                    return fallback;
                }
            } catch (InvalidPathException ignored) {
                return null;
            }
        }
        return null;
    }

    // =========================================================================
    // Palette Parsing, Glue Stripping & Floor Replacement
    // =========================================================================

    private static List<PaletteEntry> parsePalette(ListTag paletteTag) {
        List<PaletteEntry> palette = new ArrayList<>(paletteTag.size());
        for (Tag tag : paletteTag) {
            if (!(tag instanceof CompoundTag entry)) {
                palette.add(PaletteEntry.SKIPPED);
                continue;
            }
            String rawName = entry.getString("Name");
            ResourceLocation blockRl = ResourceLocation.tryParse(rawName);
            if (blockRl == null || !BuiltInRegistries.BLOCK.containsKey(blockRl)) {
                palette.add(PaletteEntry.SKIPPED);
                continue;
            }
            Block block = BuiltInRegistries.BLOCK.get(blockRl);
            BlockState state = block.defaultBlockState();
            if (entry.contains("Properties", Tag.TAG_COMPOUND)) {
                CompoundTag propsTag = entry.getCompound("Properties");
                for (String propName : propsTag.getAllKeys()) {
                    Property<?> property = block.getStateDefinition().getProperty(propName);
                    if (property != null) {
                        state = applyPropertySafely(state, property, propsTag.getString(propName));
                    }
                }
            }

            // Strip Create glue/sticky properties on Create chassis & create:* blocks.
            if ("create".equals(blockRl.getNamespace())) {
                state = stripCreateStickyProperties(state);
            }

            BlockId blockId = new BlockId(blockRl.getNamespace(), blockRl.getPath());
            Map<String, String> propMap = extractBlockProperties(state);
            if ("create".equals(blockRl.getNamespace())) {
                propMap = forceStickyPropsFalse(propMap);
            }

            if (block instanceof AbstractBogeyBlock<?> bogeyBlock) {
                boolean xAxis = state.hasProperty(AbstractBogeyBlock.AXIS)
                        && state.getValue(AbstractBogeyBlock.AXIS) == Direction.Axis.X;
                boolean upsideDown = bogeyBlock.isUpsideDown(state);
                palette.add(new PaletteEntry(
                        false, true, xAxis, upsideDown, false, blockId, state, propMap));
                continue;
            }

            if (state.isAir()
                    || block instanceof BaseRailBlock
                    || block instanceof ITrackBlock
                    || CarriageFlowCatalog.isTrackBlock(new BlockStateData(blockId, propMap))) {
                palette.add(PaletteEntry.SKIPPED);
                continue;
            }

            boolean solidFloor = isSolidFloorCandidate(blockId, state, propMap);
            palette.add(new PaletteEntry(false, false, false, false, solidFloor, blockId, state, propMap));
        }
        return palette;
    }

    private static BlockState stripCreateStickyProperties(BlockState state) {
        BlockState current = state;
        for (Property<?> prop : current.getProperties()) {
            if (prop instanceof BooleanProperty boolProp
                    && prop.getName().toLowerCase(Locale.ROOT).startsWith("sticky_")) {
                current = current.setValue(boolProp, Boolean.FALSE);
            }
        }
        return current;
    }

    private static Map<String, String> forceStickyPropsFalse(Map<String, String> props) {
        if (props.isEmpty()) {
            return props;
        }
        Map<String, String> out = null;
        for (Map.Entry<String, String> e : props.entrySet()) {
            if (e.getKey().toLowerCase(Locale.ROOT).startsWith("sticky_")
                    && !"false".equals(e.getValue())) {
                if (out == null) {
                    out = new LinkedHashMap<>(props);
                }
                out.put(e.getKey(), "false");
            }
        }
        return out == null ? props : Map.copyOf(out);
    }

    private static CompoundTag stripGlueNbt(CompoundTag nbt) {
        List<String> keysToRemove = null;
        for (String key : nbt.getAllKeys()) {
            if ("SuperGlue".equalsIgnoreCase(key) || "Glue".equalsIgnoreCase(key)) {
                if (keysToRemove == null) {
                    keysToRemove = new ArrayList<>(2);
                }
                keysToRemove.add(key);
            }
        }
        if (keysToRemove != null) {
            for (String key : keysToRemove) {
                nbt.remove(key);
            }
        }
        return nbt;
    }

    private static boolean isSolidFloorCandidate(BlockId id, BlockState state, Map<String, String> props) {
        Block block = state.getBlock();
        if (state.isAir()
                || !state.getFluidState().isEmpty()
                || state.hasBlockEntity()
                || block instanceof BaseRailBlock
                || block instanceof ITrackBlock
                || block instanceof AbstractBogeyBlock<?>
                || block instanceof StandaloneBogeyBlock
                || CarriageFlowCatalog.isTrackBlock(id)) {
            return false;
        }
        if (props.containsKey("owner_x")
                || props.containsKey("owner_z")
                || props.containsKey("occupied")
                || props.containsKey("part")) {
            return false;
        }
        String path = id.path().toLowerCase(Locale.ROOT);
        if (path.contains("head") || path.contains("bogey") || path.contains("coupler") || path.contains("door")) {
            return false;
        }
        try {
            return state.blocksMotion()
                    && Block.isShapeFullBlock(state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static BlockStateData pickReplacementFloorBlock(
            Cell bogeyCell, Map<Cell, BlockStateData> floorCandidates) {
        int x = bogeyCell.x();
        int y = bogeyCell.y();
        int z = bogeyCell.z();

        // 1. Same-Y horizontal 4-neighbors
        int[][] horiz4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : horiz4) {
            BlockStateData candidate = floorCandidates.get(new Cell(x + d[0], y, z + d[1]));
            if (candidate != null) {
                return candidate;
            }
        }
        // 2. Same-Y remaining 3x3 diagonals
        int[][] diag4 = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int[] d : diag4) {
            BlockStateData candidate = floorCandidates.get(new Cell(x + d[0], y, z + d[1]));
            if (candidate != null) {
                return candidate;
            }
        }
        // 3. Above-Y neighbors (directly above first, then horizontal 4, then diagonals)
        BlockStateData directlyAbove = floorCandidates.get(new Cell(x, y + 1, z));
        if (directlyAbove != null) {
            return directlyAbove;
        }
        for (int[] d : horiz4) {
            BlockStateData candidate = floorCandidates.get(new Cell(x + d[0], y + 1, z + d[1]));
            if (candidate != null) {
                return candidate;
            }
        }
        for (int[] d : diag4) {
            BlockStateData candidate = floorCandidates.get(new Cell(x + d[0], y + 1, z + d[1]));
            if (candidate != null) {
                return candidate;
            }
        }
        return FALLBACK_FLOOR;
    }

    // =========================================================================
    // Canonical Orientation & Bogey Style Mapping
    // =========================================================================

    private static boolean shouldRotateToCanonicalZ(
            Set<Cell> blockCells, Map<Cell, DetectedBogey> detectedBogeys) {
        if (!detectedBogeys.isEmpty()) {
            int xCount = 0;
            int zCount = 0;
            for (DetectedBogey bogey : detectedBogeys.values()) {
                if (bogey.xAxis()) {
                    xCount++;
                } else {
                    zCount++;
                }
            }
            if (xCount != zCount) {
                return xCount > zCount;
            }
        }
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell c : blockCells) {
            if (c.x() < minX) minX = c.x();
            if (c.x() > maxX) maxX = c.x();
            if (c.z() < minZ) minZ = c.z();
            if (c.z() > maxZ) maxZ = c.z();
        }
        int spanX = maxX >= minX ? (maxX - minX + 1) : 0;
        int spanZ = maxZ >= minZ ? (maxZ - minZ + 1) : 0;
        return spanX > spanZ;
    }

    private static String resolveCreateBogeyModelId(@Nullable CompoundTag beNbt) {
        if (beNbt == null || beNbt.isEmpty()) {
            return BuiltinBogeyModel.CW2.id().toString();
        }
        CompoundTag bogeyData = beNbt.contains(AbstractBogeyBlockEntity.BOGEY_DATA_KEY, Tag.TAG_COMPOUND)
                ? beNbt.getCompound(AbstractBogeyBlockEntity.BOGEY_DATA_KEY)
                : null;

        String explicit = firstNonBlank(
                beNbt.getString(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID),
                bogeyData != null ? bogeyData.getString(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID) : "");
        if (!explicit.isEmpty() && explicit.startsWith("hexie:")) {
            String matched = matchHexieBogeyModel(explicit);
            if (matched != null) {
                return matched;
            }
        }

        String styleId = firstNonBlank(
                bogeyData != null ? bogeyData.getString(AbstractBogeyBlockEntity.BOGEY_STYLE_KEY) : "",
                beNbt.getString(AbstractBogeyBlockEntity.BOGEY_STYLE_KEY));
        if (!styleId.isEmpty() && styleId.startsWith("hexie:")) {
            String normalized = BogeyStyleMigration.normalizeStyleId(styleId, "");
            if ("hexie:loco".equals(normalized) || "hexie:df11gbogey".equals(normalized)) {
                return BuiltinBogeyModel.DF11G.id().toString();
            }
            if ("hexie:steambogey".equals(normalized)) {
                return BuiltinBogeyModel.QJ.id().toString();
            }
            if ("hexie:crhbogey".equals(normalized)) {
                return BuiltinBogeyModel.DT206.id().toString();
            }
            String matched = matchHexieBogeyModel(normalized);
            if (matched != null) {
                return matched;
            }
        }

        return BuiltinBogeyModel.CW2.id().toString();
    }

    private static @Nullable String matchHexieBogeyModel(String candidate) {
        String lower = candidate.trim().toLowerCase(Locale.ROOT);
        for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
            if (m.id().toString().equals(lower) || m.id().path().equals(lower)) {
                return m.id().toString();
            }
        }
        if (lower.startsWith("hexie:")) {
            String path = lower.substring("hexie:".length());
            BuiltinBogeyModel byBlock = STANDALONE_BOGEY_DEFAULTS.get(path);
            if (byBlock != null) {
                return byBlock.id().toString();
            }
            if (path.endsWith("_bogey")) {
                String stem = path.substring(0, path.length() - "_bogey".length());
                for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
                    if (m.id().path().equals(stem)) {
                        return m.id().toString();
                    }
                }
            }
        }
        return null;
    }

    private static boolean readBogeyUpsideDown(@Nullable CompoundTag beNbt, boolean defaultUpsideDown) {
        if (beNbt == null) {
            return defaultUpsideDown;
        }
        if (beNbt.contains(AbstractBogeyBlockEntity.BOGEY_DATA_KEY, Tag.TAG_COMPOUND)) {
            CompoundTag data = beNbt.getCompound(AbstractBogeyBlockEntity.BOGEY_DATA_KEY);
            if (data.contains(CarriageBogey.UPSIDE_DOWN_KEY)) {
                return data.getBoolean(CarriageBogey.UPSIDE_DOWN_KEY);
            }
        }
        if (beNbt.contains(CarriageBogey.UPSIDE_DOWN_KEY)) {
            return beNbt.getBoolean(CarriageBogey.UPSIDE_DOWN_KEY);
        }
        return defaultUpsideDown;
    }

    // =========================================================================
    // Running-Gear Snapshot Collection
    // =========================================================================

    private static void collectRunningGearSnapshots(
            Map<Cell, BlockStateData> canonicalBlocks,
            Map<Cell, List<BogeyAttachmentPayload>> attachedBogeys,
            CouplerRegistry couplers,
            List<CrhArchive.BogeySnapshot> outBogeys,
            List<CrhArchive.CouplerSnapshot> outCouplers) {
        Set<Cell> seenBogeyCells = new HashSet<>();

        for (Map.Entry<Cell, List<BogeyAttachmentPayload>> entry : attachedBogeys.entrySet()) {
            Cell cell = entry.getKey();
            for (BogeyAttachmentPayload bp : entry.getValue()) {
                if (!seenBogeyCells.add(cell)) {
                    continue;
                }
                BogeyCellData bd = bp.bogey();
                String modelId = bd.bogeyTypeId().isBlank() ? BuiltinBogeyModel.CW2.id().toString() : bd.bogeyTypeId();
                BuiltinBogeyProfile profile = resolveProfile(modelId, BuiltinBogeyProfile.CW2);
                Point3 bodyPoint = new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
                outBogeys.add(new CrhArchive.BogeySnapshot(
                        modelId, -bodyPoint.z(), profile.mountType(), bodyPoint, profile.lateralLimit(), bd.reversed()));
            }
        }

        for (Map.Entry<Cell, BlockStateData> entry : canonicalBlocks.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (state == null || state.isAir()) {
                continue;
            }
            BlockId id = state.blockId();
            BuiltinBogeyModel builtinDefault = id.isHexie() ? STANDALONE_BOGEY_DEFAULTS.get(id.path()) : null;
            Optional<BogeyCellData> bogeyOpt = state.payloadAs(BogeyCellData.class);
            if ((builtinDefault != null || bogeyOpt.isPresent()) && seenBogeyCells.add(cell)) {
                BogeyCellData bd = bogeyOpt.orElse(null);
                String modelId = (bd != null && !bd.bogeyTypeId().isBlank())
                        ? bd.bogeyTypeId()
                        : (builtinDefault != null ? builtinDefault.id().toString() : BuiltinBogeyModel.CW2.id().toString());
                BuiltinBogeyProfile profile = resolveProfile(
                        modelId, builtinDefault != null ? builtinDefault.profile() : BuiltinBogeyProfile.CW2);
                int longTicks = bd != null ? BogeyTuning.clampLongitudinal(bd.longitudinal()) : 0;
                boolean xAxis = "x".equalsIgnoreCase(state.propertyOrDefault("axis", "z"));
                Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, longTicks);
                Point3 bodyPoint = new Point3(cell.x() + 0.5 + disp.x(), cell.y() + 0.5, cell.z() + 0.5 + disp.z());
                outBogeys.add(new CrhArchive.BogeySnapshot(
                        modelId, -bodyPoint.z(), profile.mountType(), bodyPoint, profile.lateralLimit(),
                        bd != null && bd.reversed()));
                continue;
            }

            if (id.isHexie() && "crh2a_head".equals(id.path())) {
                Optional<HeadCellData.Crh2Head> headOpt = state.payloadAs(HeadCellData.Crh2Head.class);
                if (headOpt.isPresent() && headOpt.get().bogeyEnabled()) {
                    BogeyCellData hb = headOpt.get().bogey();
                    Face headFacing = HeadLayoutMath.normalizeHorizontal(
                            BlockStateData.parseHorizontalFace(state.properties().get("facing")));
                    Cell mountCell = BlockStateRotator.crh2aHeadBogeyCell(cell, headFacing);
                    if (seenBogeyCells.add(mountCell)) {
                        String modelId = hb.bogeyTypeId().isBlank()
                                ? BuiltinBogeyModel.DT206.id().toString()
                                : hb.bogeyTypeId();
                        BuiltinBogeyProfile profile = resolveProfile(modelId, BuiltinBogeyProfile.DT206);
                        Point3 disp = BogeyTuning.longitudinalDisplacement(
                                BogeyTuning.isXAxis(headFacing), BogeyTuning.clampLongitudinal(hb.longitudinal()));
                        Point3 bodyPoint = new Point3(
                                mountCell.x() + 0.5 + disp.x(), mountCell.y() + 0.5, mountCell.z() + 0.5 + disp.z());
                        outBogeys.add(new CrhArchive.BogeySnapshot(
                                modelId, -bodyPoint.z(), profile.mountType(), bodyPoint, profile.lateralLimit(),
                                hb.reversed()));
                    }
                }
            }

            CrhArchive.CouplerSnapshot coupler = resolveCouplerSnapshot(cell, state, couplers);
            if (coupler != null) {
                outCouplers.add(coupler);
            }
        }
    }

    private static @Nullable CrhArchive.CouplerSnapshot resolveCouplerSnapshot(
            Cell cell, BlockStateData state, @Nullable CouplerRegistry couplers) {
        BlockId blockId = state.blockId();
        Point3 pivotLocal = new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);

        if (couplers != null) {
            Optional<CouplerType> regCoupler = couplers.findType(blockId);
            if (regCoupler.isPresent()) {
                CouplerType ct = regCoupler.get();
                CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
                return new CrhArchive.CouplerSnapshot(
                        facing, pivotLocal, ct.axis().x(), ct.axis().z(), ct.kind(), ct.maxExtension(),
                        CouplerCellData.canonicalizeCouplerModel(ct.model()));
            }
        }

        try {
            Optional<CouplerCatalog.ResolvedDefinition> dp = CouplerCatalog.instance().resolve(state);
            if (dp.isPresent()) {
                CouplerCatalog.ResolvedDefinition def = dp.get();
                return new CrhArchive.CouplerSnapshot(
                        BlockStateRotator.toCouplingFacing(def.direction()),
                        pivotLocal, def.axis().x(), def.axis().z(), CouplingKind.RIGID, def.maxExtension(),
                        CouplerCellData.canonicalizeCouplerModel(def.model()));
            }
        } catch (IllegalArgumentException ignored) {
            // Fall back to built-in coupler defaults.
        }

        String path = blockId.path();
        String defaultModel = blockId.isHexie() ? COUPLER_BLOCK_DEFAULTS.get(path) : null;
        if (defaultModel != null) {
            CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
            return new CrhArchive.CouplerSnapshot(
                    facing, pivotLocal, 0.0, 0.0, CouplingKind.RIGID, 0.0,
                    CouplerCellData.canonicalizeCouplerModel(defaultModel));
        }

        if (path.contains("coupler") || state.payloadAs(CouplerCellData.class).isPresent()) {
            CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
            return new CrhArchive.CouplerSnapshot(
                    facing, pivotLocal, 0.0, 0.0, CouplingKind.RIGID, 0.0,
                    CouplerCellData.CANONICAL_KNUCKLE_MODEL);
        }
        return null;
    }

    // =========================================================================
    // Small Utility Helpers
    // =========================================================================

    private static Optional<CellPayload> decodePayloadSafely(
            BlockId blockId, CompoundTag beNbt, BlockState state, BlockPos pos) {
        try {
            return BlockEntityPayloadCodec.fromCompoundTag(blockId, beNbt, state, pos);
        } catch (RuntimeException ex) {
            LOGGER.debug("[HeXie-Create-Compat] Skipped malformed block entity NBT for {} at {}", blockId, pos, ex);
            return Optional.empty();
        }
    }

    private static BlockStateData markAssembledIfSupported(BlockStateData state) {
        if (state == null || state.isAir()) {
            return state;
        }
        boolean supported = state.properties().containsKey("assembled")
                || (state.blockId().isHexie() && switch (state.blockId().path()) {
                    case "crh2a_endface", "crh1a_endface", "carriage25g_endface_dc600",
                            "general_janney_coupler", "scharfenberg_coupler", "crh2a_auto_coupler" -> true;
                    default -> false;
                });
        if (!supported || "true".equals(state.properties().get("assembled"))) {
            return state;
        }
        return state.withProperty("assembled", "true");
    }

    private static BuiltinBogeyProfile resolveProfile(String modelId, BuiltinBogeyProfile fallback) {
        if (modelId != null) {
            for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
                if (m.id().toString().equals(modelId) || m.id().path().equals(modelId)) {
                    return m.profile();
                }
            }
        }
        return fallback;
    }

    private static CouplingFacing parseCouplingFacing(@Nullable String raw, boolean preferNorth) {
        if (raw != null) {
            switch (raw.toLowerCase(Locale.ROOT)) {
                case "north" -> { return CouplingFacing.NORTH; }
                case "south" -> { return CouplingFacing.SOUTH; }
                case "east" -> { return CouplingFacing.EAST; }
                case "west" -> { return CouplingFacing.WEST; }
            }
        }
        return preferNorth ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
    }

    private static <T extends Comparable<T>> BlockState applyPropertySafely(
            BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    private static Map<String, String> extractBlockProperties(BlockState state) {
        var props = state.getProperties();
        if (props.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new LinkedHashMap<>(props.size());
        for (Property<?> prop : props) {
            map.put(prop.getName(), propertyValueName(state, prop));
        }
        return Map.copyOf(map);
    }

    private static <T extends Comparable<T>> String propertyValueName(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }

    private static String stripNbtExtension(String fileName) {
        String clean = fileName.replace('\\', '/');
        int slash = clean.lastIndexOf('/');
        if (slash >= 0) {
            clean = clean.substring(slash + 1);
        }
        if (clean.toLowerCase(Locale.ROOT).endsWith(".nbt")) {
            clean = clean.substring(0, clean.length() - 4);
        }
        return clean.trim();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        return (b != null && !b.isBlank()) ? b.trim() : "";
    }
}
