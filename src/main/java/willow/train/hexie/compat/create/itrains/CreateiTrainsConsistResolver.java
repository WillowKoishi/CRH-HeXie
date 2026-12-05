package willow.train.hexie.compat.create.itrains;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsBlock;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH1HeadBlockView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH2HeadBlockView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.SS7DHeadBlockView;
import willow.train.hexie.compat.create.motion.AssembledVehicleMotion;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.cab.CabControlHost;
import willow.train.hexie.core.itrains.iTrainsCarriage.Role;

/**
 * Resolves assembled Create / Snapshot train consists, carriage roles, representative
 * local anchors, and train display names for iTrains sessions.
 */
public final class CreateiTrainsConsistResolver {
    private CreateiTrainsConsistResolver() {}

    public static List<AbstractContraptionEntity> resolveTrainCarriers(AbstractContraptionEntity clicked) {
        if (clicked instanceof SnapshotCarriageEntity snapshotEntity) {
            var motion = snapshotEntity.motion();
            if (motion != null && snapshotEntity.level() instanceof ServerLevel serverLevel) {
                try {
                    List<UUID> consistIds = motion.runtime().state(snapshotEntity.getUUID()).consist();
                    if (consistIds != null && !consistIds.isEmpty()) {
                        Map<UUID, Double> distances = new HashMap<>(consistIds.size());
                        for (UUID id : consistIds) {
                            try {
                                distances.put(id, motion.runtime().state(id).distance());
                            } catch (RuntimeException ignored) {
                                distances.put(id, 0.0);
                            }
                        }
                        List<UUID> ordered = new ArrayList<>(consistIds);
                        ordered.sort((a, b) -> {
                            int cmp = Double.compare(distances.getOrDefault(b, 0.0), distances.getOrDefault(a, 0.0));
                            return cmp != 0 ? cmp : a.compareTo(b);
                        });
                        List<AbstractContraptionEntity> result = new ArrayList<>(ordered.size());
                        for (UUID id : ordered) {
                            if (serverLevel.getEntity(id) instanceof SnapshotCarriageEntity car
                                    && !car.isRemoved() && car.getContraption() != null) {
                                result.add(car);
                            }
                        }
                        if (result.contains(clicked)) {
                            return result;
                        }
                    }
                } catch (RuntimeException ignored) {
                    // Fall through to Create compatibility train lookup.
                }
            }
        }
        if (clicked instanceof CarriageContraptionEntity cce
                && cce.getCarriage() != null && cce.getCarriage().train != null) {
            var train = cce.getCarriage().train;
            var dimKey = cce.level().dimension();
            List<AbstractContraptionEntity> result = new ArrayList<>(train.carriages.size());
            for (var carriage : train.carriages) {
                var dimensional = carriage.getDimensionalIfPresent(dimKey);
                if (dimensional == null) continue;
                var entity = dimensional.entity.get();
                if (entity != null && !entity.isRemoved() && entity.getContraption() != null) {
                    result.add(entity);
                }
            }
            if (result.contains(clicked)) {
                return result;
            }
        }
        return List.of(clicked);
    }

    static boolean isCompleteSnapshotConsist(List<AbstractContraptionEntity> visible, List<UUID> fullOrder) {
        if (visible.isEmpty() || !(visible.getFirst() instanceof SnapshotCarriageEntity firstSnap)) return false;
        AssembledVehicleMotion motion = firstSnap.motion();
        if (motion == null) return false;
        for (AbstractContraptionEntity entity : visible) {
            if (!(entity instanceof SnapshotCarriageEntity snap) || snap.motion() != motion) return false;
        }
        try {
            List<UUID> runtimeConsist = motion.runtime().state(firstSnap.getUUID()).consist();
            return runtimeConsist != null && new HashSet<>(runtimeConsist).equals(new HashSet<>(fullOrder));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static Role detectCarriageRole(AbstractContraptionEntity entity) {
        if (entity == null || entity.getContraption() == null) return Role.COACH;
        boolean hasHeadOrCab = false;
        for (StructureBlockInfo info : entity.getContraption().getBlocks().values()) {
            Block block = info.state().getBlock();
            if (block instanceof SS7DHeadBlockView) {
                return Role.LOCOMOTIVE;
            }
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (id != null && HexieConstants.MOD_ID.equals(id.getNamespace())) {
                String path = id.getPath();
                if ("df11g_front".equals(path) || "hxd3d_front".equals(path)
                        || "cr200j_front".equals(path) || "ss7d_head".equals(path)) {
                    return Role.LOCOMOTIVE;
                }
                if ("crh1a_head".equals(path) || "crh2a_head".equals(path) || "crh2a_physical_head".equals(path)) {
                    hasHeadOrCab = true;
                }
            }
            if (block instanceof CRH1HeadBlockView
                    || block instanceof CRH2HeadBlockView
                    || block instanceof CabControlHost
                    || block instanceof ControlsBlock) {
                hasHeadOrCab = true;
            }
        }
        return hasHeadOrCab ? Role.HEAD : Role.COACH;
    }

    static BlockPos representativeLocalPos(AbstractContraptionEntity entity) {
        var blocks = entity.getContraption() == null ? null : entity.getContraption().getBlocks();
        if (blocks == null || blocks.isEmpty()) return BlockPos.ZERO;
        return blocks.keySet().iterator().next();
    }

    static String resolveTrainName(AbstractContraptionEntity carrier) {
        if (carrier == null) return "";
        if (carrier instanceof CarriageContraptionEntity cce
                && cce.getCarriage() != null && cce.getCarriage().train != null
                && cce.getCarriage().train.name != null) {
            String name = cce.getCarriage().train.name.getString().trim();
            if (!name.isEmpty()) return name;
        }
        Component contraptionName = carrier.getContraptionName();
        return contraptionName == null ? "" : contraptionName.getString().trim();
    }
}
