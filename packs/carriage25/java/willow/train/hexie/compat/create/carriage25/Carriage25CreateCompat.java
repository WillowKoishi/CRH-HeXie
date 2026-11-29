package willow.train.hexie.compat.create.carriage25;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.SnapshotCarriageView;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.CouplerAdapterItemView;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointRenderStateView;
import willow.train.hexie.bridge.world.CouplerBlockBridge.CouplerBlockView;
import willow.train.hexie.compat.create.contraption.BlockEntitySynchronizeBehaviour;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.carriage.Carriage25CarportView;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceView;
import willow.train.hexie.core.api.carriage.Carriage25FloorView;
import willow.train.hexie.core.api.carriage.Carriage25LadderView;
import willow.train.hexie.core.api.carriage.Carriage25DoorView;

@EventBusSubscriber(modid = HexieConstants.MOD_ID)
public final class Carriage25CreateCompat {
    private Carriage25CreateCompat() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        if (ModList.get().isLoaded("create")) event.enqueueWork(Loaded::register);
    }

    /** Keep Create-linked class initialization behind the optional-mod check. */
    private static final class Loaded {
        static void register() {
            var interaction = new FloorInteraction();
            MovingInteractionBehaviour.REGISTRY.registerProvider(block ->
                    block instanceof Carriage25FloorView ? interaction : null);
            var roofInteraction = new RoofInteraction();
            MovingInteractionBehaviour.REGISTRY.registerProvider(block ->
                    block instanceof Carriage25CarportView ? roofInteraction : null);
            var ladderInteraction = new LadderInteraction();
            MovingInteractionBehaviour.REGISTRY.registerProvider(block ->
                    block instanceof Carriage25LadderView ? ladderInteraction : null);
            var doorInteraction = new DoorInteraction();
            MovingInteractionBehaviour.REGISTRY.registerProvider(block ->
                    block instanceof Carriage25DoorView ? doorInteraction : null);
            var endFaceInteraction = new EndFaceInteraction();
            MovingInteractionBehaviour.REGISTRY.registerProvider(block ->
                    block instanceof Carriage25EndFaceView ? endFaceInteraction : null);
            var synchronizeEndFace = new BlockEntitySynchronizeBehaviour();
            MovementBehaviour.REGISTRY.registerProvider(block ->
                    block instanceof Carriage25EndFaceView ? synchronizeEndFace : null);
        }
    }

    private static final class DoorInteraction extends MovingInteractionBehaviour {
        @Override public boolean handlePlayerInteraction(Player player, InteractionHand hand, BlockPos pos,
                                                          AbstractContraptionEntity entity) {
            var contraption = entity.getContraption();
            if (player.isSpectator() || !player.mayBuild() || player.level() != entity.level()
                    || contraption == null || !entity.canInteractWithBlock(player, pos, 4)) return false;
            var info = contraption.getBlocks().get(pos);
            if (info == null || !(info.state().getBlock() instanceof Carriage25DoorView door)) return false;
            BlockPos lowerPos = info.state().getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
            BlockPos upperPos = lowerPos.above();
            var lower = contraption.getBlocks().get(lowerPos);
            var upper = contraption.getBlocks().get(upperPos);
            if (lower == null || upper == null || lower.state().getBlock() != info.state().getBlock()
                    || upper.state().getBlock() != info.state().getBlock()) return false;
            var wrenchHand = hand;
            var stack = player.getItemInHand(hand);
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND
                    && player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) {
                stack = player.getOffhandItem();
                wrenchHand = InteractionHand.OFF_HAND;
            }
            boolean wrench = stack.getItem() instanceof FloorSwitcherItemView;
            if (!wrench && (hand != InteractionHand.MAIN_HAND || player.isShiftKeyDown())) return false;
            var frame = entity instanceof SnapshotCarriageView snapshot
                    ? HexieBridges.createPlayer().frame(snapshot, 1) : null;
            var eye = player.getEyePosition();
            var end = eye.add(player.getViewVector(1).scale(player.blockInteractionRange()));
            var from = frame == null ? entity.toLocalVector(eye, 1) : frame.local(eye);
            var to = frame == null ? entity.toLocalVector(end, 1) : frame.local(end);
            var hit = info.state().getShape(contraption.getContraptionWorld(), pos).clip(from, to, pos);
            if (hit == null) return false;
            var center = Vec3.atCenterOf(pos);
            var worldPos = BlockPos.containing(frame == null ? entity.toGlobalVector(center, 1) : frame.world(center));
            if (!entity.level().mayInteract(player, worldPos)
                    || !player.mayUseItemAt(worldPos, hit.getDirection(), stack)) return false;
            if (wrench && player.isShiftKeyDown()) {
                HexieBridges.toolOps().floorSwitcherItem().switchMode(player, wrenchHand);
                return true;
            }
            if (!entity.level().isClientSide) {
                var nextLower = wrench ? door.mirrorDoor(lower.state()) : door.toggleDoor(lower.state());
                var nextUpper = wrench ? door.mirrorDoor(upper.state()) : door.toggleDoor(upper.state());
                entity.setBlock(lowerPos, new StructureBlockInfo(lowerPos, nextLower, lower.nbt()));
                entity.setBlock(upperPos, new StructureBlockInfo(upperPos, nextUpper, upper.nbt()));
            }
            return true;
        }
    }

    private static final class EndFaceInteraction extends MovingInteractionBehaviour {
        @Override public boolean handlePlayerInteraction(Player player, InteractionHand hand, BlockPos pos,
                                                          AbstractContraptionEntity entity) {
            var contraption = entity.getContraption();
            if (player.isSpectator() || !player.mayBuild() || player.level() != entity.level()
                    || contraption == null || !entity.canInteractWithBlock(player, pos, 4)) return false;
            var info = contraption.getBlocks().get(pos);
            if (info == null || !(info.state().getBlock() instanceof Carriage25EndFaceView endFace)) return false;

            var wrenchHand = hand;
            var stack = player.getItemInHand(hand);
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND
                    && player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) {
                stack = player.getOffhandItem();
                wrenchHand = InteractionHand.OFF_HAND;
            }
            boolean wrench = stack.getItem() instanceof FloorSwitcherItemView;
            if (wrench) {
                if (player.isShiftKeyDown()) {
                    HexieBridges.toolOps().floorSwitcherItem().switchMode(player, wrenchHand);
                    return true;
                }
                if (entity.level().isClientSide) return true;
                BlockState next = endFace.toggleVariant(info.state());
                if (entity instanceof SnapshotCarriageEntity snapshot) {
                    var motion = snapshot.motion();
                    if (motion == null) return true;
                    var runtime = motion.runtime();
                    var endpoint = HexieBridges.coupling().vehicleCouplingCatalog().endpointId(snapshot.getUUID(), pos);
                    var endpointDefinition = runtime.definition(snapshot.getUUID()).couplings().stream()
                            .filter(e -> e.id().equals(endpoint)).findFirst().orElse(null);
                    if (endpointDefinition != null) {
                        var previous = endpointDefinition.visual();
                        var visual = previous == null && next.getBlock() instanceof CouplerBlockView hook
                                ? HexieBridges.coupling().couplerDataRegistry().capture(hook, next)
                                : previous == null ? null
                                : HexieBridges.coupling().createCouplingEndpointVisual(
                                        previous.facing(),
                                        withVariant(previous.fixed(), endFace, next),
                                        withVariant(previous.shiftedFixed(), endFace, next),
                                        previous.moving(), previous.origin(), previous.movingOffset());
                        if (visual != null) runtime.updateCouplerVisual(endpoint, visual);
                    }
                    entity.setBlock(pos, new StructureBlockInfo(pos, next, info.nbt()));
                    motion.applyCurrent(snapshot);
                    snapshot.syncCarriage();
                    var partner = runtime.couplingPartner(endpoint);
                    if (partner != null && entity.level() instanceof ServerLevel level) {
                        for (var definition : runtime.definitions()) {
                            if (definition.id().equals(snapshot.getUUID())
                                    || definition.couplings().stream().noneMatch(e -> e.id().equals(partner))) continue;
                            if (level.getEntity(definition.id()) instanceof SnapshotCarriageEntity other
                                    && other.motion() == motion) {
                                motion.applyCurrent(other);
                                other.syncCarriage();
                            }
                        }
                    }
                } else {
                    entity.setBlock(pos, new StructureBlockInfo(pos, next, info.nbt()));
                }
                endFace.showVariant(player, next);
                return true;
            }

            if (hand != InteractionHand.MAIN_HAND || player.isShiftKeyDown()
                    || stack.getItem() instanceof CouplerAdapterItemView) return false;
            var frame = entity instanceof SnapshotCarriageView snapshot
                    ? HexieBridges.createPlayer().frame(snapshot, 1) : null;
            Vec3 eye = player.getEyePosition();
            Vec3 end = eye.add(player.getViewVector(1).scale(player.blockInteractionRange()));
            Vec3 from = frame == null ? entity.toLocalVector(eye, 1) : frame.local(eye);
            Vec3 to = frame == null ? entity.toLocalVector(end, 1) : frame.local(end);
            float progress = endFace.isDoorOpen(info.state()) ? 1f : 0f;
            if (!endFace.isDoorHit(info.state(), progress, from, to, pos)) return false;

            Vec3 doorCenter = Vec3.atCenterOf(pos).add(0, 1.5, 0);
            Vec3 worldDoor = frame == null ? entity.toGlobalVector(doorCenter, 1) : frame.world(doorCenter);
            BlockPos worldPos = BlockPos.containing(worldDoor);
            if (!entity.level().mayInteract(player, worldPos)) return false;
            BlockState next = endFace.toggleDoor(info.state());
            if (!entity.level().isClientSide) {
                entity.setBlock(pos, new StructureBlockInfo(pos, next, info.nbt()));
                entity.level().playSound(null, worldDoor.x, worldDoor.y, worldDoor.z,
                        endFace.isDoorOpen(next) ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE,
                        SoundSource.BLOCKS, 1f, 1f);
            }
            return true;
        }

        private static CouplingEndpointRenderStateView withVariant(CouplingEndpointRenderStateView saved,
                                                                   Carriage25EndFaceView endFace, BlockState next) {
            var properties = new HashMap<>(saved.properties());
            properties.put(endFace.variantPropertyName(), endFace.variantSerializedName(next));
            return HexieBridges.coupling().createCouplingEndpointRenderState(saved.block(), properties);
        }
    }

    private static final class LadderInteraction extends MovingInteractionBehaviour {
        @Override public boolean handlePlayerInteraction(Player player, InteractionHand hand, BlockPos pos,
                                                          AbstractContraptionEntity entity) {
            var contraption = entity.getContraption();
            if (player.isSpectator() || !player.mayBuild() || player.level() != entity.level()
                    || contraption == null || !entity.canInteractWithBlock(player, pos, 4)) return false;
            var info = contraption.getBlocks().get(pos);
            if (info == null || !(info.state().getBlock() instanceof Carriage25LadderView ladder)) return false;
            var wrenchHand = hand;
            var stack = player.getItemInHand(hand);
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND
                    && player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) {
                stack = player.getOffhandItem();
                wrenchHand = InteractionHand.OFF_HAND;
            }
            boolean wrench = stack.getItem() instanceof FloorSwitcherItemView;
            if (!wrench && (hand != InteractionHand.MAIN_HAND || player.isShiftKeyDown())) return false;
            var frame = entity instanceof SnapshotCarriageView snapshot
                    ? HexieBridges.createPlayer().frame(snapshot, 1) : null;
            var eye = player.getEyePosition();
            var end = eye.add(player.getViewVector(1).scale(player.blockInteractionRange()));
            var from = frame == null ? entity.toLocalVector(eye, 1) : frame.local(eye);
            var to = frame == null ? entity.toLocalVector(end, 1) : frame.local(end);
            var hit = info.state().getShape(contraption.getContraptionWorld(), pos).clip(from, to, pos);
            if (hit == null) return false;
            var center = Vec3.atCenterOf(pos);
            var worldPos = BlockPos.containing(frame == null ? entity.toGlobalVector(center, 1) : frame.world(center));
            if (!entity.level().mayInteract(player, worldPos)
                    || !player.mayUseItemAt(worldPos, hit.getDirection(), stack)) return false;
            if (wrench && player.isShiftKeyDown()) {
                HexieBridges.toolOps().floorSwitcherItem().switchMode(player, wrenchHand);
                return true;
            }
            var next = wrench ? ladder.mirrorLadder(info.state()) : ladder.toggleCover(info.state());
            if (!entity.level().isClientSide) entity.setBlock(pos, new StructureBlockInfo(pos, next, info.nbt()));
            return true;
        }
    }

    private static final class RoofInteraction extends MovingInteractionBehaviour {
        @Override public boolean handlePlayerInteraction(Player player, InteractionHand hand, BlockPos pos,
                                                          AbstractContraptionEntity entity) {
            var contraption = entity.getContraption();
            if (player.isSpectator() || !player.mayBuild() || player.level() != entity.level()
                    || contraption == null || !entity.canInteractWithBlock(player, pos, 4)) return false;
            var info = contraption.getBlocks().get(pos);
            if (info == null || !(info.state().getBlock() instanceof Carriage25CarportView roof)) return false;
            var wrenchHand = hand;
            var stack = player.getItemInHand(hand);
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND
                    && player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) {
                stack = player.getOffhandItem();
                wrenchHand = InteractionHand.OFF_HAND;
            }
            boolean wrench = stack.getItem() instanceof FloorSwitcherItemView;
            boolean empty = hand == InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty()
                    && player.getOffhandItem().isEmpty();
            if (!wrench && !empty) return false;
            var frame = entity instanceof SnapshotCarriageView snapshot
                    ? HexieBridges.createPlayer().frame(snapshot, 1) : null;
            var eye = player.getEyePosition();
            var end = eye.add(player.getViewVector(1).scale(player.blockInteractionRange()));
            var from = frame == null ? entity.toLocalVector(eye, 1) : frame.local(eye);
            var to = frame == null ? entity.toLocalVector(end, 1) : frame.local(end);
            var hit = info.state().getShape(contraption.getContraptionWorld(), pos).clip(from, to, pos);
            if (hit == null) return false;
            var center = Vec3.atCenterOf(pos);
            var worldPos = BlockPos.containing(frame == null ? entity.toGlobalVector(center, 1) : frame.world(center));
            if (!entity.level().mayInteract(player, worldPos)
                    || !player.mayUseItemAt(worldPos, hit.getDirection(), stack)) return false;
            if (wrench && player.isShiftKeyDown()) {
                HexieBridges.toolOps().floorSwitcherItem().switchMode(player, wrenchHand);
                return true;
            }
            BlockState next = wrench ? roof.toggleRoof(info.state()) : roof.mirrorRoof(info.state());
            if (!entity.level().isClientSide) entity.setBlock(pos, new StructureBlockInfo(pos, next, info.nbt()));
            return true;
        }
    }

    private static final class FloorInteraction extends MovingInteractionBehaviour {
        @Override public boolean handlePlayerInteraction(Player player, InteractionHand hand, BlockPos pos,
                                                          AbstractContraptionEntity entity) {
            var contraption = entity.getContraption();
            if (player.isSpectator() || !player.mayBuild() || player.level() != entity.level()
                    || contraption == null || !entity.canInteractWithBlock(player, pos, 4)) return false;
            var info = contraption.getBlocks().get(pos);
            if (info == null || !(info.state().getBlock() instanceof Carriage25FloorView floor)) return false;
            var stack = player.getItemInHand(hand);
            InteractionHand wrenchHand = hand;
            if (stack.isEmpty() && hand == InteractionHand.MAIN_HAND
                    && player.getOffhandItem().getItem() instanceof FloorSwitcherItemView) {
                stack = player.getOffhandItem();
                wrenchHand = InteractionHand.OFF_HAND;
            }
            boolean wrench = stack.getItem() instanceof FloorSwitcherItemView;
            if (!wrench && (!stack.isEmpty() || hand != InteractionHand.MAIN_HAND)) return false;
            if (wrench && player.isShiftKeyDown()) {
                HexieBridges.toolOps().floorSwitcherItem().switchMode(player, wrenchHand);
                return true;
            }

            var frame = entity instanceof SnapshotCarriageView snapshot
                    ? HexieBridges.createPlayer().frame(snapshot, 1) : null;
            Vec3 eye = player.getEyePosition();
            Vec3 end = eye.add(player.getViewVector(1).scale(player.blockInteractionRange()));
            Vec3 from = frame == null ? entity.toLocalVector(eye, 1) : frame.local(eye);
            Vec3 to = frame == null ? entity.toLocalVector(end, 1) : frame.local(end);
            var hit = info.state().getShape(contraption.getContraptionWorld(), pos).clip(from, to, pos);
            if (hit == null) return false;
            Vec3 center = Vec3.atCenterOf(pos);
            BlockPos worldPos = BlockPos.containing(frame == null ? entity.toGlobalVector(center, 1) : frame.world(center));
            if (!entity.level().mayInteract(player, worldPos)
                    || !player.mayUseItemAt(worldPos, hit.getDirection(), stack)) return false;
            BlockState next = wrench ? floor.wrenchState(info.state(), hit.getDirection()) : floor.rotateEquipment(info.state());
            if (next == null || next == info.state()) return false;
            if (!entity.level().isClientSide) entity.setBlock(pos, new StructureBlockInfo(pos, next, info.nbt()));
            return true;
        }
    }
}
