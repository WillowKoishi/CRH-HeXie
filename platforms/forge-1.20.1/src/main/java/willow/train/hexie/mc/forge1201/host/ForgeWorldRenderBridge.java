package willow.train.hexie.mc.forge1201.host;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.part.ElectricFenceDoorEmitter;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.mc.forge1201.builder.CarriageAssemblyBenchBlockEntity;
import willow.train.hexie.mc.forge1201.custom.FreePaintPanelBlock;
import willow.train.hexie.mc.forge1201.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.forge1201.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.forge1201.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.forge1201.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.forge1201.custom.FreePlaceModel;
import willow.train.hexie.mc.forge1201.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.forge1201.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.forge1201.custom.client.StickerClientController;
import willow.train.hexie.mc.forge1201.signage.CarriageNoSignEntity;
import willow.train.hexie.mc.forge1201.signage.CarriageTypeSignEntity;
import willow.train.hexie.mc.forge1201.signage.LacqueredBoardEntity;
import willow.train.hexie.mc.forge1201.signage.PanelText;
import willow.train.hexie.mc.forge1201.signage.PassengerPanelEntity;
import willow.train.hexie.mc.forge1201.signage.SignBlockBase;
import willow.train.hexie.mc.forge1201.signage.SlabTypes;
import willow.train.hexie.mc.forge1201.signage.TrainPanelBlock;
import willow.train.hexie.mc.forge1201.signage.TrainSpeedSignBlock;
import willow.train.hexie.mc.forge1201.signage.TrainSpeedSignEntity;
import willow.train.hexie.mc.forge1201.signage.VehicleMarkingPartEntity;
import willow.train.hexie.mc.forge1201.signage.VehicleMarkingSurface;
import willow.train.hexie.mc.forge1201.station.ElectricFenceDoor;
import willow.train.hexie.mc.forge1201.station.ElectricFenceDoorEntity;
import willow.train.hexie.mc.forge1201.station.GroundStationSignBlock;
import willow.train.hexie.mc.forge1201.station.GroundStationSignEntity;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageSurfaceEmitter;
import willow.train.hexie.signage.SignageSurfaceEmitter.PanelLabelData;
import willow.train.hexie.station.sign.GroundStationSignService;

/**
 * Thin MC 1.20.1 Forge client world collector (API-1 -> :core -> API-6), 100% mirror-symmetric
 * with {@code NeoForgeWorldRenderBridge}. Delegates ALL mesh construction, animation stepping,
 * typography layout, and {@link RenderSubmission} emission to {@code :core}.
 * ZERO {@code dev.hexie.renderer.*}, ZERO {@code BlockEntityRenderer}, ZERO {@code VertexConsumer}.
 */
public final class ForgeWorldRenderBridge {
    private static final long PREFIX_WORLD_CUSTOM  = 0x57430000_00000000L;
    private static final long PREFIX_WORLD_SIGNAGE = 0x57530000_00000000L;
    private static final long PREFIX_WORLD_STATION = 0x57540000_00000000L;
    private static final long GROUP_WORLD_DECALS   = 0x57440000_00000001L;

    private final Map<Long, Long> blockRevisions = new HashMap<>();
    private final Map<Long, Long> blockSignatures = new HashMap<>();
    private final Map<Long, Long> emittedMeshRevs = new HashMap<>();
    private final Set<String> activeBenchGizmoChannels = new HashSet<>();
    private long tickCounter = 0L;
    private boolean builtinsSubmitted = false;

    public void install() {
        MinecraftForge.EVENT_BUS.addListener(this::onClientTick);
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> clearState());
    }

    public void onResourceReload() {
        blockSignatures.clear();
        emittedMeshRevs.clear();
        builtinsSubmitted = false;
    }

    public void clearState() {
        blockRevisions.clear();
        blockSignatures.clear();
        emittedMeshRevs.clear();
        activeBenchGizmoChannels.clear();
        builtinsSubmitted = false;
        HexieCore.renderer().clearAll();
    }

    private void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        tickCounter++;

        RenderSubmission.Builder builder = RenderSubmission.builder(tickCounter, 0.0f);
        Map<String, DynamicTextureSpec> pendingTex = new HashMap<>();
        Set<String> seenBenchGizmos = new HashSet<>();

        if (!builtinsSubmitted) {
            pendingTex.put(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID,
                    CustomClientAssetCache.toTextureSpec(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID,
                            CustomClientAssetCache.default25GFrontRgba()));
            pendingTex.put(CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID,
                    CustomClientAssetCache.toTextureSpec(CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID,
                            CustomClientAssetCache.default25GBackRgba()));
            builder.addProceduralMesh(ElectricFenceDoorEmitter.leafMesh());
            builtinsSubmitted = true;
        }

        int radius = Math.min(8, Math.max(2, mc.options.renderDistance().get()));
        int cx0 = mc.player.chunkPosition().x;
        int cz0 = mc.player.chunkPosition().z;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx0 + dx, cz0 + dz);
                if (chunk == null) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (be.isRemoved()) continue;
                    BlockPos pos = be.getBlockPos();
                    BlockState state = be.getBlockState();
                    Cell cell = new Cell(pos.getX(), pos.getY(), pos.getZ());

                    if (be instanceof FreePaintPanelBlockEntity fp) {
                        if (HexieCore.renderer().isWorldCellCutout(pos.getX(), pos.getY(), pos.getZ())) continue;
                        emitFreePaintPanel(builder, pendingTex, pos, cell, state, fp);
                    } else if (be instanceof FreePaintRoofBlockEntity roof) {
                        emitFreePaintRoof(builder, pendingTex, pos, cell, state, roof);
                    } else if (be instanceof FreePlaceBlockEntity fpBe) {
                        FreePlaceConfig cfg = fpBe.config();
                        FreePlaceModel model = FreePlaceModel.fromId(cfg.modelId());
                        long gid = blockGroupId(PREFIX_WORLD_CUSTOM, pos);
                        long rev = nextRev(gid, Objects.hash(cfg.modelId(), cfg.yaw(), cfg.pitch(), cfg.roll(),
                                cfg.offsetX(), cfg.offsetY(), cfg.offsetZ()));
                        builder.addGroup(CustomSceneEmitter.buildFreePlaceFrame(gid, rev, cell, cfg, "block:" + model.blockId()));
                    } else if (be instanceof ModelWorkbenchBlockEntity wb) {
                        emitWorkbench(builder, pendingTex, pos, cell, wb);
                    } else if (be instanceof VehicleMarkingPartEntity marking) {
                        emitVehicleMarking(builder, level, pos, cell, state, marking);
                    } else if (be instanceof PassengerPanelEntity panel) {
                        Face face = ForgeLevelBlockSpace.toFace(
                                state.hasProperty(SignBlockBase.FACING) ? state.getValue(SignBlockBase.FACING) : Direction.NORTH);
                        long gid = blockGroupId(PREFIX_WORLD_SIGNAGE, pos);
                        var info = panel.passengerDisplay();
                        long rev = Math.max(1L, ((info.hashCode() & 0xFFFFFFFFL) ^ (panel.carriageNumber().hashCode() * 31L)) & 0x7FFFFFFFL);
                        RenderPose pose = SignageSurfaceEmitter.blockFacingPose(cell, face)
                                .compose(RenderPose.translated(0.5, 0.5, 0.02));
                        builder.addVectorTextSurface(SignTypography.buildPassengerDisplaySurface(
                                "pis_" + pos.asLong(), gid, rev, pose, info, !panel.carriageNumber().isBlank()));
                    } else if (be instanceof LacqueredBoardEntity board) {
                        Face face = ForgeLevelBlockSpace.toFace(
                                state.hasProperty(SignBlockBase.FACING) ? state.getValue(SignBlockBase.FACING) : Direction.NORTH);
                        String[] m6 = new String[6];
                        for (int i = 0; i < 6; i++) m6[i] = board.getMessage(i).getString();
                        long gid = blockGroupId(PREFIX_WORLD_SIGNAGE, pos);
                        long sig = java.util.Arrays.hashCode(m6) * 31L + board.getBoardType() * 17L
                                + board.getBackGroundColor() * 13L + board.getForGroundColor() * 7L
                                + board.getBeltForGroundColor() * 3L + Double.doubleToLongBits(board.getXOffset())
                                + face.ordinal();
                        long rev = nextRev(gid, sig);
                        builder.addVectorTextSurface(SignageSurfaceEmitter.buildLacqueredBoardSurface(
                                "lboard_" + pos.asLong(), gid, rev, cell, face, board.getXOffset(),
                                board.getBoardType(), board.getBackGroundColor(), board.getForGroundColor(),
                                board.getBeltForGroundColor(), m6));
                    } else if (be instanceof CarriageTypeSignEntity typeSign) {
                        Face face = ForgeLevelBlockSpace.toFace(
                                state.hasProperty(SignBlockBase.FACING) ? state.getValue(SignBlockBase.FACING) : Direction.NORTH);
                        boolean revFlag = state.hasProperty(TrainPanelBlock.MIRROR) && state.getValue(TrainPanelBlock.MIRROR);
                        String[] m5 = typeSign.getMessageStrings();
                        long gid = blockGroupId(PREFIX_WORLD_SIGNAGE, pos);
                        long rev = nextRev(gid, java.util.Arrays.hashCode(m5) * 31L + typeSign.getColor() * 17L + (revFlag ? 1 : 0) + face.ordinal());
                        builder.addVectorTextSurface(SignageSurfaceEmitter.buildCarriageTypeSignSurface(
                                "typesign_" + pos.asLong(), gid, rev, cell, face, revFlag, typeSign.getColor(), m5));
                    } else if (be instanceof CarriageNoSignEntity noSign) {
                        Face face = ForgeLevelBlockSpace.toFace(
                                state.hasProperty(SignBlockBase.FACING) ? state.getValue(SignBlockBase.FACING) : Direction.NORTH);
                        String text = noSign.getMessage().getString();
                        long gid = blockGroupId(PREFIX_WORLD_SIGNAGE, pos);
                        long rev = nextRev(gid, text.hashCode() * 31L + noSign.getColor() * 17L + (noSign.isLeftSide() ? 1 : 0) + face.ordinal());
                        builder.addVectorTextSurface(SignageSurfaceEmitter.buildCarriageNoSignSurface(
                                "nosign_" + pos.asLong(), gid, rev, cell, face, noSign.isLeftSide(), noSign.getColor(), text));
                    } else if (be instanceof TrainSpeedSignEntity speedSign) {
                        Face face = ForgeLevelBlockSpace.toFace(
                                state.hasProperty(SignBlockBase.FACING) ? state.getValue(SignBlockBase.FACING) : Direction.NORTH);
                        SlabTypes slab = state.hasProperty(TrainSpeedSignBlock.TYPE) ? state.getValue(TrainSpeedSignBlock.TYPE) : SlabTypes.S25B;
                        boolean is25 = switch (slab) {
                            case S25B, S25G, S25Z, S25K, S25T, S25M, DCR200J -> true;
                            default -> false;
                        };
                        String text = speedSign.getContent().getString();
                        long gid = blockGroupId(PREFIX_WORLD_SIGNAGE, pos);
                        long rev = nextRev(gid, Objects.hash(text, speedSign.getColor(), speedSign.getXOffset(),
                                speedSign.getYOffset(), speedSign.isXRevert(), speedSign.isYRevert(), is25, face));
                        builder.addVectorTextSurface(SignageSurfaceEmitter.buildTrainSpeedSignSurface(
                                "speed_" + pos.asLong(), gid, rev, cell, face, is25,
                                speedSign.getXOffset(), speedSign.getYOffset(),
                                speedSign.isXRevert(), speedSign.isYRevert(), speedSign.getColor(), text));
                    } else if (be instanceof GroundStationSignEntity stationSign) {
                        if (state.hasProperty(GroundStationSignBlock.PART)
                                && state.getValue(GroundStationSignBlock.PART) == GroundStationSignService.ROOT_PART_INDEX) {
                            Face face = ForgeLevelBlockSpace.toFace(state.getValue(GroundStationSignBlock.FACING));
                            GroundStationSignService.emitWorldSurfaces(
                                    builder, blockGroupId(PREFIX_WORLD_STATION, pos), cell, face, stationSign.content());
                        }
                    } else if (be instanceof ElectricFenceDoorEntity fenceDoor) {
                        boolean open = state.hasProperty(ElectricFenceDoor.OPEN) && state.getValue(ElectricFenceDoor.OPEN);
                        Face face = ForgeLevelBlockSpace.toFace(
                                state.hasProperty(ElectricFenceDoor.FACING) ? state.getValue(ElectricFenceDoor.FACING) : Direction.NORTH);
                        boolean rightHinge = state.hasProperty(ElectricFenceDoor.HINGE)
                                && state.getValue(ElectricFenceDoor.HINGE) == DoorHingeSide.RIGHT;
                        fenceDoor.xOffset = ElectricFenceDoorEmitter.stepOffsetPerTick(fenceDoor.xOffset, open);
                        builder.addGroup(ElectricFenceDoorEmitter.buildFrame(
                                blockGroupId(PREFIX_WORLD_STATION, pos), cell, face, rightHinge, fenceDoor.xOffset));
                    } else if (be instanceof CarriageAssemblyBenchBlockEntity benchBe) {
                        String ch = "bench_" + pos.asLong();
                        seenBenchGizmos.add(ch);
                        builder.addGizmoOverlay(benchBe.bench().buildOverlay(ch));
                    }
                }
            }
        }

        for (String staleCh : activeBenchGizmoChannels) {
            if (!seenBenchGizmos.contains(staleCh)) {
                builder.addGizmoOverlay(new GizmoOverlaySubmission(
                        staleCh, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
            }
        }
        activeBenchGizmoChannels.clear();
        activeBenchGizmoChannels.addAll(seenBenchGizmos);

        emitWorldDecals(builder, pendingTex);
        for (DynamicTextureSpec tex : pendingTex.values()) {
            builder.addDynamicTexture(tex);
        }
        HexieCore.renderer().submit(builder.build());
    }

    private void emitFreePaintPanel(RenderSubmission.Builder builder, Map<String, DynamicTextureSpec> pendingTex,
                                    BlockPos pos, Cell cell, BlockState state, FreePaintPanelBlockEntity be) {
        PanelConfig cfg = be.config();
        Face face = ForgeLevelBlockSpace.toFace(
                state.hasProperty(FreePaintPanelBlock.FACING) ? state.getValue(FreePaintPanelBlock.FACING) : Direction.NORTH);
        for (String h : cfg.allReferencedHashes()) queuePaintTex("paint:" + h, h, pendingTex);
        long gid = blockGroupId(PREFIX_WORLD_CUSTOM, pos);
        long rev = nextRev(gid, cfg.renderSignature() * 31L + face.ordinal() * 17L + CustomClientAssetCache.generation());
        String geomId = "hexie:world_fp_panel:" + pos.asLong();
        if (needsMeshEmit(gid, rev)) {
            builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintPanelMesh(
                    geomId, rev, 0, 0, 0, face, cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null));
        }
        builder.addGroup(new ActionGroupFrame(gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.translated(cell.x(), cell.y(), cell.z()), Optional.empty(),
                List.of(ModelPartRef.of(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID)), InstanceParams.DEFAULT));
    }

    private void emitFreePaintRoof(RenderSubmission.Builder builder, Map<String, DynamicTextureSpec> pendingTex,
                                   BlockPos pos, Cell cell, BlockState state, FreePaintRoofBlockEntity be) {
        RoofConfig cfg = be.config();
        Face face = ForgeLevelBlockSpace.toFace(
                state.hasProperty(FreePaintRoofBlock.FACING) ? state.getValue(FreePaintRoofBlock.FACING) : Direction.NORTH);
        boolean acOpen = state.hasProperty(FreePaintRoofBlock.OPEN) && state.getValue(FreePaintRoofBlock.OPEN);
        for (String h : cfg.allReferencedHashes()) queuePaintTex("paint:" + h, h, pendingTex);
        long gid = blockGroupId(PREFIX_WORLD_CUSTOM, pos);
        long rev = nextRev(gid, CustomSceneEmitter.roofSignature(cfg) * 31L + face.ordinal() * 13L
                + (acOpen ? 1 : 0) + CustomClientAssetCache.generation());
        String geomId = "hexie:world_fp_roof:" + pos.asLong();
        if (needsMeshEmit(gid, rev)) {
            builder.addProceduralMesh(CustomSceneEmitter.buildFreePaintRoofMesh(
                    geomId, rev, face, cfg, acOpen, h -> CustomClientAssetCache.rgbaForHash(h) != null));
        }
        builder.addGroup(new ActionGroupFrame(gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.translated(cell.x(), cell.y(), cell.z()), Optional.empty(),
                List.of(ModelPartRef.of(geomId, "solid")), InstanceParams.DEFAULT));
    }

    private void emitWorkbench(RenderSubmission.Builder builder, Map<String, DynamicTextureSpec> pendingTex,
                               BlockPos pos, Cell cell, ModelWorkbenchBlockEntity be) {
        WorkbenchModels.SceneConfig cfg = be.config();
        if (cfg.roots().isEmpty()) return;
        float doorProg = be.doorProgress(0.0f);
        for (String h : cfg.referencedAssetHashes()) {
            queuePaintTex("paint:sm_" + h, h, pendingTex);
            var mesh = CustomClientAssetCache.meshForHash(h);
            if (mesh != null) {
                for (String th : mesh.referencedTextureHashes()) queuePaintTex("paint:sm_" + th, th, pendingTex);
            }
        }
        long gid = blockGroupId(PREFIX_WORLD_CUSTOM, pos);
        long rev = nextRev(gid, cfg.renderSignature() * 31L + Float.floatToIntBits(doorProg) * 17L
                + CustomClientAssetCache.generation());
        String geomId = "hexie:world_wb:" + pos.asLong();
        if (needsMeshEmit(gid, rev)) {
            builder.addProceduralMesh(CustomSceneEmitter.buildWorkbenchMesh(
                    geomId, rev, cfg, doorProg, CustomClientAssetCache::meshForHash,
                    h -> CustomClientAssetCache.rgbaForHash(h) != null));
        }
        builder.addGroup(new ActionGroupFrame(gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.translated(cell.x(), cell.y(), cell.z()), Optional.empty(),
                List.of(ModelPartRef.of(geomId, "solid")), InstanceParams.DEFAULT));
    }

    private void emitVehicleMarking(RenderSubmission.Builder builder, ClientLevel level,
                                    BlockPos pos, Cell cell, BlockState state, VehicleMarkingPartEntity be) {
        if (!(state.getBlock() instanceof VehicleMarkingSurface surface)) return;
        if (!surface.markingRoot(level, pos, state).equals(pos)) return;
        if (!be.hasVisualOverlay()) return;
        Face face = ForgeLevelBlockSpace.toFace(surface.markingFacing(state));
        AABB mcB = surface.markingBounds(state);
        var coreB = new willow.train.hexie.base.spatial.model.AABB(
                mcB.minX, mcB.minY, mcB.minZ, mcB.maxX, mcB.maxY, mcB.maxZ);
        int slots = surface.markingSlots(state);
        PanelLabelData[] labels = new PanelLabelData[slots];
        int[] harm = new int[slots];
        for (int i = 0; i < slots; i++) {
            PanelText pt = be.panelText(i);
            labels[i] = new PanelLabelData(pt.text(), pt.size(), pt.x(), pt.y(), pt.font(), pt.spacing());
            harm[i] = be.harmony(i);
        }
        long gid = blockGroupId(PREFIX_WORLD_SIGNAGE, pos);
        long rev = nextRev(gid, be.overlayVersion() * 31L + face.ordinal() * 17L + state.hashCode());
        double midY = (mcB.minY + mcB.maxY) * 0.5;
        builder.addVectorTextSurface(SignageSurfaceEmitter.buildVehicleMarkingSurface(
                "marking_" + pos.asLong(), gid, rev, SignageSurfaceEmitter.blockFacingPose(cell, face),
                coreB, slots, surface.markingDepth(midY), surface.harmonyMarkingOffsetY(),
                labels, harm, be.hasAnyMarkingText(), be.markingSlot(), be.markingStyle(),
                be.markingColor(), be.descriptionLeft(), be.fields(), be.series25Fields()));
    }

    private void emitWorldDecals(RenderSubmission.Builder builder, Map<String, DynamicTextureSpec> pendingTex) {
        List<StickerEntry> decals = StickerClientController.allDecals();
        if (decals.isEmpty()) return;
        for (StickerEntry e : decals) {
            queuePaintTex("decal:" + e.decal().imageHash(), e.decal().imageHash(), pendingTex);
        }
        long rev = nextRev(GROUP_WORLD_DECALS, StickerClientController.decalRevision() * 31L + CustomClientAssetCache.generation());
        String geomId = "hexie:world_sticker_decals";
        if (needsMeshEmit(GROUP_WORLD_DECALS, rev)) {
            builder.addProceduralMesh(CustomSceneEmitter.buildWorldDecalsMesh(
                    geomId, rev, decals, h -> CustomClientAssetCache.rgbaForHash(h) != null));
        }
        builder.addGroup(new ActionGroupFrame(GROUP_WORLD_DECALS, ActionGroupFrame.ROOT_PARENT,
                ActionGroupFrame.GroupKind.STATIC_WORLD, rev, RenderPose.IDENTITY, Optional.empty(),
                List.of(ModelPartRef.of(geomId, "solid")), InstanceParams.DEFAULT));
    }

    private static void queuePaintTex(String texId, String hash, Map<String, DynamicTextureSpec> pendingTex) {
        var rgba = CustomClientAssetCache.rgbaForHash(hash);
        if (rgba != null) pendingTex.putIfAbsent(texId, CustomClientAssetCache.toTextureSpec(texId, rgba));
    }

    private static long blockGroupId(long prefix, BlockPos pos) {
        return prefix | (pos.asLong() & 0x0000FFFF_FFFFFFFFL);
    }

    private long nextRev(long gid, long sig) {
        Long prev = blockSignatures.get(gid);
        if (prev != null && prev == sig) return blockRevisions.getOrDefault(gid, 1L);
        long next = blockRevisions.getOrDefault(gid, 0L) + 1L;
        blockSignatures.put(gid, sig);
        blockRevisions.put(gid, next);
        return next;
    }

    private boolean needsMeshEmit(long gid, long rev) {
        Long prev = emittedMeshRevs.get(gid);
        if (prev != null && prev == rev) return false;
        emittedMeshRevs.put(gid, rev);
        return true;
    }
}
