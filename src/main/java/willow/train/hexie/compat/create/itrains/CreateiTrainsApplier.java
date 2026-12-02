package willow.train.hexie.compat.create.itrains;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.CreatePanelBridge.CreatePanelEditTargetContentType;
import willow.train.hexie.bridge.sync.SyncBridge.BatchBlockStateEdit;
import willow.train.hexie.bridge.sync.SyncBridge.BatchElectronicNumberEdit;
import willow.train.hexie.bridge.sync.SyncBridge.BatchPanelContentEdit;
import willow.train.hexie.bridge.world.WorldBlockBridge.SS7DHeadEntityOperations;
import willow.train.hexie.compat.create.assembly.IndexedContraptionActors;
import willow.train.hexie.compat.create.interaction.ContraptionInteractionTargets;
import willow.train.hexie.compat.create.interaction.CreateCarriageNumberTarget;
import willow.train.hexie.compat.create.itrains.CreateiTrainsScanner.ScannedCarriage;
import willow.train.hexie.compat.create.itrains.CreateiTrainsScanner.TextSlotRef;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.compat.create.panel.CreatePanelEditTarget;
import willow.train.hexie.compat.mixins.create.ContraptionUpdateTagsAccessor;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceEditor;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.data.BogeyData;
import willow.train.hexie.core.itrains.data.ModernMarkingData;

/**
 * Applies selected iTrainsData categories to one scanned Create / Snapshot contraption carriage,
 * updating all three Create persisted representations without rebuilding colliders and broadcasting
 * one consolidated S2C BatchPanelEditPacket (plus 25G end-face & Snapshot bogey sync).
 */
final class CreateiTrainsApplier {
    private CreateiTrainsApplier() {}

    static int applyToEntry(ServerPlayer player, ScannedCarriage entry, iTrainsData rawData, int categoryMask) {
        var carrier = entry.carrier;
        var contraption = entry.contraption;
        iTrainsData data = rawData.sanitized();
        var registries = player.registryAccess();

        var contentEdits = new ArrayList<BatchPanelContentEdit>();
        var numberEdits = new ArrayList<BatchElectronicNumberEdit>();
        var stateEdits = new ArrayList<BatchBlockStateEdit>();
        int updated = 0;

        updated += applyLegacySigns(entry, contraption, data, categoryMask, registries, contentEdits, stateEdits);
        updated += applyModernPanels(entry, carrier, contraption, data, categoryMask, registries, contentEdits, numberEdits);
        updated += applyHeadsAndEndFace(entry, carrier, contraption, data, categoryMask, registries, contentEdits);
        updated += applyAppearance(entry, contraption, data, categoryMask, stateEdits);

        if (iTrainsCategory.BOGEY.inMask(categoryMask)
                && carrier instanceof SnapshotCarriageEntity snapshotEntity
                && !entry.bogeyTargets.isEmpty()) {
            updated += applySnapshotBogeys(player, snapshotEntity, contraption, entry.bogeyTargets, data.bogey());
        }

        if (!contentEdits.isEmpty() || !numberEdits.isEmpty() || !stateEdits.isEmpty()) {
            HexieBridges.sync().sendBatchPanelEditToTracking(
                    carrier, carrier.getId(), carrier.getUUID(), contentEdits, numberEdits, stateEdits);
        }
        return updated;
    }

    private static int applyLegacySigns(
            ScannedCarriage entry, Contraption contraption, iTrainsData data, int categoryMask,
            HolderLookup.Provider registries,
            List<BatchPanelContentEdit> contentEdits, List<BatchBlockStateEdit> stateEdits) {
        var staticBoard = HexieBridges.worldRegistry().itrainsStatic();
        int updated = 0;

        if (iTrainsCategory.CARRIAGE_TYPE.inMask(categoryMask)) {
            var ct = data.carriageType();
            String[] msgs = ct.toMessages();
            for (BlockPos pos : entry.carriageTypeTargets) {
                var payload = new CompoundTag();
                payload.putString("a", msgs[0]);
                payload.putString("b", msgs[1]);
                payload.putString("c", msgs[2]);
                payload.putString("d", msgs[3]);
                payload.putString("e", msgs[4]);
                payload.putInt("Color", ct.color());
                boolean changed = false;
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.CARRIAGE_TYPE, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.CARRIAGE_TYPE, 0, payload));
                    changed = true;
                }
                if (ct.applyMirror()) {
                    var info = contraption.getBlocks().get(pos);
                    if (info != null && staticBoard.isTrainPanelBlock(info.state())) {
                        BlockState nextState = staticBoard.withTrainPanelMirror(info.state(), ct.mirror());
                        if (!nextState.equals(info.state()) && applyCapturedBlockState(contraption, pos, nextState)) {
                            stateEdits.add(new BatchBlockStateEdit(pos, nextState));
                            changed = true;
                        }
                    }
                }
                if (changed) updated++;
            }
        }

        if (iTrainsCategory.LACQUERED_BOARD.inMask(categoryMask)) {
            var lb = data.lacqueredBoard();
            String[] msgs = lb.toMessages();
            for (BlockPos pos : entry.lacqueredBoardTargets) {
                var info = contraption.getBlocks().get(pos);
                if (info == null) continue;
                var existing = info.nbt();
                var payload = new CompoundTag();
                for (int i = 0; i < 16; i++) {
                    String val = i < msgs.length
                            ? msgs[i]
                            : (existing != null ? existing.getString("content " + i) : "");
                    payload.putString("content " + i, val);
                }
                payload.putInt("beltColor", lb.beltColor());
                payload.putInt("textColor", lb.textColor());
                payload.putInt("pinyinColor", lb.pinyinColor());
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.LACQUERED, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.LACQUERED, 0, payload));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.CARRIAGE_NO.inMask(categoryMask)) {
            var cn = data.carriageNo();
            for (BlockPos pos : entry.carriageNoTargets) {
                var payload = new CompoundTag();
                payload.putString("message", cn.message());
                payload.putInt("color", cn.color());
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.CARRIAGE_NUMBER, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.CARRIAGE_NUMBER, 0, payload));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.TRAIN_SPEED.inMask(categoryMask)) {
            var ts = data.trainSpeed();
            for (BlockPos pos : entry.trainSpeedTargets) {
                var payload = new CompoundTag();
                payload.putString("content", ts.content());
                payload.putInt("color", ts.color());
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.SPEED, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.SPEED, 0, payload));
                    updated++;
                }
            }
        }

        return updated;
    }

    private static int applyModernPanels(
            ScannedCarriage entry, AbstractContraptionEntity carrier, Contraption contraption,
            iTrainsData data, int categoryMask, HolderLookup.Provider registries,
            List<BatchPanelContentEdit> contentEdits, List<BatchElectronicNumberEdit> numberEdits) {
        int updated = 0;

        if (iTrainsCategory.MODERN_MARKING.inMask(categoryMask)) {
            var mm = data.modernMarking();
            for (BlockPos pos : entry.modernMarkingTargets) {
                CompoundTag payload = buildModernMarkingPayload(mm);
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.MARKINGS, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.MARKINGS, 0, payload));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.PANEL_TEXT.inMask(categoryMask)) {
            var pt = data.panelText();
            if (!pt.text().isBlank()) {
                for (TextSlotRef ref : entry.panelTextTargets) {
                    var label = new CompoundTag();
                    label.putString("Text", pt.text());
                    label.putFloat("FontSize", pt.fontSize());
                    label.putString("Font", pt.font());
                    label.putInt("Spacing", pt.spacing());
                    var payload = new CompoundTag();
                    payload.put("PanelText" + ref.slot(), label);
                    if (CreatePanelEditTarget.updateCapturedContents(contraption, ref.rootPos(),
                            CreatePanelEditTarget.ContentType.PANEL_TEXT, ref.slot(), payload, registries)) {
                        contentEdits.add(new BatchPanelContentEdit(
                                ref.rootPos(), CreatePanelEditTargetContentType.PANEL_TEXT, ref.slot(), payload));
                        updated++;
                    }
                }
            }
        }

        if (iTrainsCategory.ELECTRONIC_NUMBER.inMask(categoryMask)) {
            String number = data.electronicNumber().carriageNumber();
            if (PassengerCarriageNumber.valid(number)) {
                for (BlockPos pos : entry.electronicNumberTargets) {
                    var previous = contraption.getBlocks().get(pos);
                    if (previous == null) continue;
                    if (previous.nbt() == null && previous.state().getBlock() instanceof EntityBlock factory) {
                        var be = factory.newBlockEntity(pos, previous.state());
                        if (!(be instanceof PassengerDisplayHost)) continue;
                        be.setLevel(carrier.level());
                        CompoundTag initialized = be.saveWithFullMetadata(registries);
                        contraption.getBlocks().put(pos, new StructureBlockInfo(pos, previous.state(), initialized));
                    }
                    CreateCarriageNumberTarget.updateCapturedNumber(contraption, pos, number);
                    numberEdits.add(new BatchElectronicNumberEdit(pos, number));
                    updated++;
                }
            }
        }

        return updated;
    }

    private static int applyHeadsAndEndFace(
            ScannedCarriage entry, AbstractContraptionEntity carrier, Contraption contraption,
            iTrainsData data, int categoryMask, HolderLookup.Provider registries,
            List<BatchPanelContentEdit> contentEdits) {
        int updated = 0;

        if (iTrainsCategory.HEAD_NUMBER.inMask(categoryMask)) {
            var hn = data.headNumber();
            if (hn.applyCrh2()) {
                for (BlockPos pos : entry.crh2HeadTargets) {
                    var payload = new CompoundTag();
                    payload.putString("HeadNumber", hn.crh2Number());
                    if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                            CreatePanelEditTarget.ContentType.HEAD_NUMBER, 0, payload, registries)) {
                        contentEdits.add(new BatchPanelContentEdit(
                                pos, CreatePanelEditTargetContentType.HEAD_NUMBER, 0, payload));
                        updated++;
                    }
                }
            }
            if (hn.applySs7d()
                    && iTrainsPresets.validSs7dDigits(hn.ss7dDigits())
                    && iTrainsPresets.validSs7dUnit(hn.ss7dBureau())
                    && iTrainsPresets.validSs7dUnit(hn.ss7dDepot())) {
                for (BlockPos pos : entry.ss7dHeadTargets) {
                    var payload = new CompoundTag();
                    payload.putString(SS7DHeadEntityOperations.NUMBER_TAG, hn.ss7dDigits());
                    payload.putString(SS7DHeadEntityOperations.BUREAU_TAG, hn.ss7dBureau());
                    payload.putString(SS7DHeadEntityOperations.DEPOT_TAG, hn.ss7dDepot());
                    payload.putBoolean(SS7DHeadEntityOperations.DEPOT_VISIBLE_TAG, hn.ss7dDepotVisible());
                    payload.putBoolean(SS7DHeadEntityOperations.SECOND_END_TAG, hn.ss7dSecondEnd());
                    if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                            CreatePanelEditTarget.ContentType.SS7D_NUMBER, 0, payload, registries)) {
                        contentEdits.add(new BatchPanelContentEdit(
                                pos, CreatePanelEditTargetContentType.SS7D_NUMBER, 0, payload));
                        updated++;
                    }
                }
            }
        }

        if (iTrainsCategory.ENDFACE_25G.inMask(categoryMask)) {
            var ef = data.endFace25g();
            var updateTags = ((ContraptionUpdateTagsAccessor) contraption).hexie$getUpdateTags();
            for (int i = 0; i < entry.endFace25gTargets.size(); i++) {
                BlockPos pos = entry.endFace25gTargets.get(i);
                var cur = contraption.getBlocks().get(pos);
                if (cur == null) continue;
                CompoundTag nextNbt = cur.nbt() == null ? new CompoundTag() : cur.nbt().copy();
                if (!nextNbt.contains("id")) nextNbt.putString("id", "hexie:coupler");
                CompoundTag markingsTag = ef.toMarkingsTag(i);
                nextNbt.put(Carriage25EndFaceMarkings.NBT_KEY, markingsTag);
                var nextInfo = new StructureBlockInfo(pos, cur.state(), nextNbt);
                contraption.getBlocks().put(pos, nextInfo);
                var actor = IndexedContraptionActors.get(contraption, pos);
                if (actor != null) {
                    actor.left = nextInfo;
                    if (actor.right != null) {
                        CompoundTag actorData = nextNbt.copy();
                        if (actor.right.blockEntityData != null) actorData.merge(actor.right.blockEntityData);
                        actorData.put(Carriage25EndFaceMarkings.NBT_KEY, markingsTag.copy());
                        actor.right.blockEntityData = actorData;
                    }
                }
                CompoundTag updateTag = nextNbt.copy();
                if (updateTags.containsKey(pos)) updateTag.merge(updateTags.get(pos));
                updateTag.put(Carriage25EndFaceMarkings.NBT_KEY, markingsTag.copy());
                updateTags.put(pos, updateTag);
                Carriage25EndFaceEditor.broadcastContraptionMarkings(carrier, pos, markingsTag);
                updated++;
            }
        }

        return updated;
    }

    private static int applyAppearance(
            ScannedCarriage entry, Contraption contraption, iTrainsData data, int categoryMask,
            List<BatchBlockStateEdit> stateEdits) {
        if (!iTrainsCategory.APPEARANCE.inMask(categoryMask)) return 0;
        var staticBoard = HexieBridges.worldRegistry().itrainsStatic();
        var blocks = HexieBridges.worldRegistry().blockInit();
        var app = data.appearance();
        int updated = 0;

        if (app.applyMid25z()) {
            for (BlockPos pos : entry.mid25zTargets) {
                var info = contraption.getBlocks().get(pos);
                if (info == null || !info.state().is(blocks.panel25zOriginalMid())) continue;
                BlockState next = staticBoard.withMid25zType(info.state(), app.mid25zType());
                if (!next.equals(info.state()) && applyCapturedBlockState(contraption, pos, next)) {
                    stateEdits.add(new BatchBlockStateEdit(pos, next));
                    updated++;
                }
            }
        }
        if (app.applyWindow25z()) {
            for (BlockPos pos : entry.window25zTargets) {
                var info = contraption.getBlocks().get(pos);
                if (info == null || !info.state().is(blocks.window25zLevel())) continue;
                BlockState next = staticBoard.withWindow25zType(info.state(), app.window25zType());
                if (!next.equals(info.state()) && applyCapturedBlockState(contraption, pos, next)) {
                    stateEdits.add(new BatchBlockStateEdit(pos, next));
                    updated++;
                }
            }
        }
        if (app.applySs7dCarport()) {
            for (BlockPos pos : entry.ss7dCarportTargets) {
                var info = contraption.getBlocks().get(pos);
                if (info == null || !info.state().is(blocks.ss7dSideCarport())
                        || !info.state().hasProperty(BlockStateProperties.OPEN)) continue;
                BlockState next = info.state().setValue(BlockStateProperties.OPEN, app.ss7dCarportAlternate());
                if (!next.equals(info.state()) && applyCapturedBlockState(contraption, pos, next)) {
                    stateEdits.add(new BatchBlockStateEdit(pos, next));
                    updated++;
                }
            }
        }
        return updated;
    }

    private static int applySnapshotBogeys(ServerPlayer player, SnapshotCarriageEntity entity,
            Contraption contraption, List<BlockPos> bogeyTargets, BogeyData cfg) {
        var motion = entity.motion();
        var floorData = HexieBridges.worldBlock().bogeyFloorData();
        var resolver = HexieBridges.vehicle().assemblyBogeySupport();
        var snapshot = entity.level() instanceof ServerLevel sl
                ? HexieBridges.vehicle().carriageSnapshotStore().get(sl).find(entity.getUUID()).orElse(null)
                : null;

        int targetHeight = cfg.floorHeight();
        int currentHeight = motion != null
                ? floorData.heightFromOffset(motion.runtime().definition(entity.getUUID()).floorOffset())
                : floorData.heightFromOffset(entity.couplerAnimation().floorOffset());

        boolean anyChanged = false;
        boolean longitudinalFailed = false;
        if (motion != null && targetHeight != currentHeight && floorData.valid(targetHeight)) {
            motion.runtime().setFloorOffset(entity.getUUID(), floorData.offset(targetHeight));
            anyChanged = true;
        }

        int updated = 0;
        for (int i = 0; i < bogeyTargets.size(); i++) {
            BlockPos localPos = bogeyTargets.get(i);
            var support = resolver.resolve(contraption.getBlocks(), localPos);
            if (support == null) continue;
            CompoundTag entityData = support.entityData() == null ? new CompoundTag() : support.entityData();
            int prevHeight = floorData.value(entityData);
            int prevLong = floorData.longitudinalFromEntity(entityData);
            boolean prevRev = floorData.reversedFromEntity(entityData);

            int targetLong = i < cfg.entries().size() ? cfg.entries().get(i).longitudinal() : prevLong;
            boolean targetRev = i < cfg.entries().size() ? cfg.entries().get(i).reversed() : prevRev;

            if (targetLong != prevLong && floorData.validLongitudinal(targetLong)) {
                int supportIdx = snapshot != null ? snapshot.supports().indexOf(localPos) : -1;
                if (motion != null && supportIdx >= 0) {
                    var shift = floorData.displacement(support.state(), targetLong)
                            .subtract(floorData.displacement(support.state(), prevLong));
                    try {
                        motion.runtime().shiftBogeyMount(entity.getUUID(), supportIdx,
                                HexieBridges.vehicle().vehicleAssemblyPreparer()
                                        .northForward(shift, motion.forward(entity.getUUID())));
                    } catch (RuntimeException failure) {
                        longitudinalFailed = true;
                        targetLong = prevLong;
                    }
                } else {
                    targetLong = prevLong;
                }
            }

            floorData.write(entityData, targetHeight);
            floorData.writeLongitudinal(entityData, targetLong);
            floorData.writeReversed(entityData, targetRev);

            if (targetHeight != prevHeight || targetLong != prevLong || targetRev != prevRev) {
                var ownerInfo = contraption.getBlocks().get(support.owner());
                if (ownerInfo != null) {
                    entity.setBlock(support.owner(), new StructureBlockInfo(support.owner(), ownerInfo.state(), entityData));
                }
                anyChanged = true;
                updated++;
            }
        }

        if (anyChanged) {
            if (motion != null) motion.applyCurrent(entity);
            entity.syncCarriage();
        }
        if (longitudinalFailed) {
            player.displayClientMessage(
                    Component.translatable("gui.hexie.bogey_offset.failed").withStyle(ChatFormatting.YELLOW),
                    false);
        }
        return updated;
    }

    /** Updates captured BlockState across contraption maps without invalidating colliders. */
    private static boolean applyCapturedBlockState(Contraption contraption, BlockPos pos, BlockState nextState) {
        var previous = contraption.getBlocks().get(pos);
        if (previous == null || !previous.state().is(nextState.getBlock())) return false;
        var next = new StructureBlockInfo(pos, nextState, previous.nbt());
        contraption.getBlocks().put(pos, next);
        ContraptionInteractionTargets.update(contraption, pos, nextState);
        var actor = IndexedContraptionActors.get(contraption, pos);
        if (actor != null) {
            actor.left = next;
            if (actor.right != null) {
                actor.right.state = nextState;
            }
        }
        return true;
    }

    private static CompoundTag buildModernMarkingPayload(ModernMarkingData mm) {
        var raw = new CompoundTag();
        String[] legacy = mm.toLegacyFields();
        for (int i = 0; i < 3; i++) {
            raw.putString("CarriageMarking" + i, i < legacy.length ? legacy[i] : "");
        }
        String[] s25 = mm.to25zFields();
        for (int i = 0; i < 5; i++) {
            raw.putString("CarriageMarking25_" + i, i < s25.length ? s25[i] : "");
        }
        PanelMarkingStyle style = mm.type25zMode() ? PanelMarkingStyle.SERIES_25 : PanelMarkingStyle.EMU_3;
        raw.putString("CarriageMarkingStyle", style.serializedName());
        raw.putInt("CarriageMarkingColor", mm.color() & 0xFFFFFF);
        raw.putBoolean("DescriptionLeft", mm.descriptionLeft());
        CompoundTag projected = CreatePanelEditTarget.projectContents(
                CreatePanelEditTarget.ContentType.MARKINGS, 0, raw);
        return projected != null ? projected : raw;
    }
}
