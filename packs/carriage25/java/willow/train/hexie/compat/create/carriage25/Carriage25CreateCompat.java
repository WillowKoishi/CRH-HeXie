package willow.train.hexie.compat.create.carriage25;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import net.minecraft.core.BlockPos;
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
import willow.train.hexie.bridge.interaction.ToolOpsBridge.FloorSwitcherItemView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.carriage.Carriage25FloorView;
import willow.train.hexie.core.api.carriage.Carriage25CarportView;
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
