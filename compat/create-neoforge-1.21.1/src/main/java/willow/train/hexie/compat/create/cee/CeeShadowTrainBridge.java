package willow.train.hexie.compat.create.cee;

import com.george_vi.electroenergetics.CEEElectricTrainSoundTypes;
import com.george_vi.electroenergetics.CEERegistries;
import com.george_vi.electroenergetics.CEETags;
import com.george_vi.electroenergetics.config.CEEConfigs;
import com.george_vi.electroenergetics.content.gauge.ElectricGaugeBlock;
import com.george_vi.electroenergetics.content.railway_electrification.ElectricTrainData;
import com.george_vi.electroenergetics.content.railway_electrification.pantograph.IPantographBlock;
import com.george_vi.electroenergetics.content.railway_electrification.pantograph.PantographType;
import com.george_vi.electroenergetics.content.railway_electrification.pantograph.TrainPantographEntry;
import com.george_vi.electroenergetics.content.railway_electrification.sound_effects.TrainSoundModifier;
import com.george_vi.electroenergetics.content.railway_electrification.sound_effects.sound_types.ElectricTrainSoundType;
import com.george_vi.electroenergetics.mixin_interfaces.ICEETrainExtension;
import com.george_vi.electroenergetics.mixin_interfaces.IPantographList;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.Train;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;

/**
 * Loaded ONLY after {@link CeeCompat#isLoaded()} confirms {@code electroenergetics} is present.
 * Synchronizes CEE pantographs, electric motors, accumulators, creative sources, and electric
 * train sound modifiers from {@link ShadowCarriageContraption} onto Create's {@link Carriage}
 * and {@link Train} so CEE's native {@code CatenaryModule} simulates traction power and emits
 * {@code UpdateElectricTrainSoundPacket} automatically.
 */
final class CeeShadowTrainBridge {
    // V3 CarriageBlockSpace local forward is +Z (Direction.SOUTH).
    // Rotating (x, y, z) by COUNTERCLOCKWISE_90 -> (z, y, -x) aligns with CEE's CatenaryModule
    // world projection when DimensionalCarriageEntity.rotationAnchors = (origin, origin - fwd).
    private static final Direction V3_FORWARD = Direction.SOUTH;
    private static final Rotation V3_TO_CEE_ROTATION = Rotation.COUNTERCLOCKWISE_90;
    private static final Map<Carriage, Boolean> CREATIVE_SOURCE_BY_CARRIAGE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private CeeShadowTrainBridge() {}

    static boolean isMovingEquipment(BlockState state) {
        return state.getBlock() instanceof IPantographBlock
                || state.getBlock() instanceof ElectricGaugeBlock;
    }

    static boolean isCeeManagedBlock(BlockState state) {
        return isMovingEquipment(state)
                || state.is(CEETags.TRAIN_ELECTRIC_MOTOR)
                || state.is(CEETags.TRAIN_SOUND_MODIFIER)
                || state.is(CEETags.TRAIN_ACCUMULATOR)
                || state.is(CEETags.TRAIN_CREATIVE_SOURCE);
    }

    static void bind(Contraption contraption, Carriage carriage) {
        if (!(carriage instanceof IPantographList equipment)
                || !(carriage.train instanceof ICEETrainExtension electricTrain)) {
            return;
        }

        Map<BlockPos, TrainPantographEntry> previous = new HashMap<>();
        List<TrainPantographEntry> oldList = equipment.electroEnergetics$getPantographList();
        if (oldList != null) {
            for (TrainPantographEntry entry : oldList) {
                if (entry != null && entry.originalPos != null) {
                    previous.put(entry.originalPos, entry);
                }
            }
        }

        List<TrainPantographEntry> pantographs = new ArrayList<>();
        Set<TrainSoundModifier> sounds = equipment.electroEnergetics$getSoundModifyingBlocks();
        sounds.clear();
        boolean hasMotor = false;
        int accumulators = 0;
        boolean hasCreativeSource = false;

        for (StructureBlockInfo info : contraption.getBlocks().values()) {
            BlockState state = info.state();
            if (state == null || state.isAir()) {
                continue;
            }
            if (state.is(CEETags.TRAIN_ELECTRIC_MOTOR)) {
                hasMotor = true;
            }
            if (state.is(CEETags.TRAIN_ACCUMULATOR)) {
                accumulators++;
            }
            if (state.is(CEETags.TRAIN_CREATIVE_SOURCE)) {
                hasCreativeSource = true;
            }
            if (state.is(CEETags.TRAIN_SOUND_MODIFIER)) {
                Block block = state.getBlock();
                for (ElectricTrainSoundType sound : CEERegistries.ELECTRIC_TRAIN_SOUND_TYPE) {
                    var validBlocks = sound.validBlocks.get();
                    if (validBlocks.containsKey(block)) {
                        sounds.add(new TrainSoundModifier(block, validBlocks.getInt(block), sound));
                        break;
                    }
                }
            }
            if (!(state.getBlock() instanceof IPantographBlock pantograph)) {
                continue;
            }
            Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                    : V3_FORWARD;
            if (pantograph.isSidewaysPantograph() == (facing.getAxis() == V3_FORWARD.getAxis())) {
                continue;
            }
            BlockPos pos = info.pos();
            BlockPos rotated = pos.rotate(V3_TO_CEE_ROTATION);
            PantographType type = pantograph.getPantographType(state);
            boolean forward = facing == V3_FORWARD;
            TrainPantographEntry existing = previous.get(pos);
            if (existing != null
                    && existing.rotatedPos.equals(rotated)
                    && existing.type == type
                    && existing.facingForward == forward) {
                pantographs.add(existing);
            } else {
                pantographs.add(new TrainPantographEntry(pos, rotated, type, true, forward));
            }
        }

        equipment.electroEnergetics$setElectricMotor(hasMotor);
        equipment.electroEnergetics$setAccumulators(accumulators);
        equipment.electroEnergetics$setPantographList(pantographs);
        CREATIVE_SOURCE_BY_CARRIAGE.put(carriage, hasCreativeSource);
        if ((Object) contraption instanceof IPantographList contraptionList) {
            contraptionList.electroEnergetics$setElectricMotor(hasMotor);
            contraptionList.electroEnergetics$setAccumulators(accumulators);
            contraptionList.electroEnergetics$setPantographList(pantographs);
            Set<TrainSoundModifier> cSounds = contraptionList.electroEnergetics$getSoundModifyingBlocks();
            cSounds.clear();
            cSounds.addAll(sounds);
        }

        ElectricTrainData trainData = electricTrain.getElectricTrainData();
        trainData.pantographs.clear();
        Set<TrainSoundModifier> trainSounds = electricTrain.getSoundModifyingBlocks();
        trainSounds.clear();
        int totalAccumulators = 0;
        boolean trainCreative = false;
        for (Carriage member : carriage.train.carriages) {
            if (member instanceof IPantographList blocks) {
                List<TrainPantographEntry> memberPantos = blocks.electroEnergetics$getPantographList();
                if (memberPantos != null) {
                    trainData.pantographs.addAll(memberPantos);
                }
                Set<TrainSoundModifier> memberSounds = blocks.electroEnergetics$getSoundModifyingBlocks();
                if (memberSounds != null) {
                    trainSounds.addAll(memberSounds);
                }
                totalAccumulators += blocks.electroEnergetics$getAccumulators();
                if (blocks.electroEnergetics$hasCreativeElectricalSource()
                        || Boolean.TRUE.equals(CREATIVE_SOURCE_BY_CARRIAGE.get(member))) {
                    trainCreative = true;
                }
            }
        }
        trainData.accumulators = totalAccumulators;
        trainData.accumulatorCharge = Math.min(trainData.accumulatorCharge, totalAccumulators);
        trainData.hasCreativeSource = trainCreative;
        electricTrain.setSoundType(trainSounds.stream()
                .max(Comparator.comparingInt(TrainSoundModifier::priority))
                .map(TrainSoundModifier::soundType)
                .orElseGet(CEEElectricTrainSoundTypes.MODERN));
    }

    static void release(Train train) {
        if (!(train instanceof ICEETrainExtension ext)) return;
        ElectricTrainData data = ext.getElectricTrainData();
        if (data.wireCutHandle != null && data.connectedWireState != null) {
            data.connectedWireState.invalidateHandle(data.wireCutHandle);
            data.wireCutHandle = null;
        }
    }

    // Wire cuts and circuit nodes belong to a simulation step, never to a replacement train.
    static void restore(HexieShadowTrain previous, HexieShadowTrain replacement) {
        if (!((Object) previous instanceof ICEETrainExtension from)
                || !((Object) replacement instanceof ICEETrainExtension to)) return;
        var source = from.getElectricTrainData();
        var target = to.getElectricTrainData();
        target.accumulatorCharge = Math.max(0, Math.min(target.accumulators, source.accumulatorCharge));
        target.lastSpeed = source.lastSpeed;
        for (int i = 0; i < replacement.carriageIds.size(); i++) {
            int oldIndex = previous.carriageIds.indexOf(replacement.carriageIds.get(i));
            if (oldIndex < 0 || !(previous.carriages.get(oldIndex) instanceof IPantographList old)
                    || !(replacement.carriages.get(i) instanceof IPantographList current)) continue;
            for (var next : current.electroEnergetics$getPantographList()) {
                for (var prior : old.electroEnergetics$getPantographList()) {
                    if (prior.originalPos.equals(next.originalPos) && prior.type == next.type) {
                        next.active = prior.active;
                        break;
                    }
                }
            }
        }
    }

    static boolean hasTractionPower(Train train) {
        if (!(train instanceof ICEETrainExtension electricTrain)) {
            return true;
        }
        boolean anyElectricMotor = false;
        for (Carriage carriage : train.carriages) {
            if (carriage instanceof IPantographList equipment && equipment.electroEnergetics$hasElectricMotor()) {
                anyElectricMotor = true;
                break;
            }
        }
        if (!anyElectricMotor) {
            return true;
        }
        ElectricTrainData data = electricTrain.getElectricTrainData();
        if (data == null) {
            return false;
        }
        if (data.hasCreativeSource || data.accumulatorCharge > 0.001) {
            return true;
        }
        return data.trainNode != null
                && data.lastVoltage > CEEConfigs.server().voltageValues.trainMinVoltage.get();
    }
}
