package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.shapes.CollisionContext;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.EmuDoorKinematics;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock;
import willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorEntity;
import willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.carbody.Train25EndFaceBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlock;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchColliderBlockEntity;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks.Crh1DoorBlock;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks.Crh1DoorMemberBlock;
import willow.train.hexie.mc.neoforge1211.packs.Crh1AndCrh2DoorBlocks.Crh2DoorBlock;
import willow.train.hexie.mc.neoforge1211.station.ElectricFenceDoor;
import willow.train.hexie.mc.neoforge1211.station.FacilityCollision;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** The outline and the ray test must agree on both the door owner and its local interaction boxes. */
record DoorPickRange(BlockPos origin, BlockState rootState, List<AABB> boxes) {
    DoorPickRange {
        origin = origin.immutable();
    }

    static boolean supports(Block block) {
        if (block instanceof CustomRenderedDoorBlock || block instanceof Crh1DoorMemberBlock
                || block instanceof OBJRenderableEndFaceBlock || block instanceof Train25EndFaceBlock
                || block instanceof ElectricFenceDoor || block instanceof ModelWorkbenchBlock
                || block instanceof ModelWorkbenchColliderBlock) return true;
        var id = BuiltInRegistries.BLOCK.getKey(block);
        return id != null && HexieCore.MOD_ID.equals(id.getNamespace())
                && (block instanceof DoorBlock || PackShapeCatalog.hasSpecialDoorOutline(id.getPath()));
    }

    static DoorPickRange resolve(ClientLevel level, BlockPos pos, BlockState state, boolean allowUpper) {
        if (state.getBlock() instanceof Crh1DoorMemberBlock) {
            var root = PartStructures.resolve(level, pos, state);
            if (root == null || !(root.structure() instanceof Crh1DoorBlock)) return null;
            pos = root.pos();
            state = root.state();
        }
        Block block = state.getBlock();
        if ((block instanceof Crh1DoorBlock || block instanceof Crh2DoorBlock) && upper(state)) {
            if (!allowUpper) return null;
            pos = pos.below();
            if (!NeoForgeRayPickBridge.isChunkLoaded(level, pos)) return null;
            state = level.getBlockState(pos);
            if (!state.is(block) || upper(state)) return null;
        }
        List<AABB> boxes = boxes(level, pos, state);
        return boxes.isEmpty() ? null : new DoorPickRange(pos, state, boxes);
    }

    private static boolean upper(BlockState state) {
        return state.hasProperty(DoorBlock.HALF) && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER;
    }

    private static List<AABB> boxes(ClientLevel level, BlockPos pos, BlockState state) {
        Block block = state.getBlock();
        if (block instanceof ModelWorkbenchBlock) return workbench(level, pos, state);
        if (block instanceof ModelWorkbenchColliderBlock) return collider(level, pos, state);
        if (block instanceof ElectricFenceDoor) {
            return NeoForgeLevelBlockSpace.toCoreBoxes(
                    FacilityCollision.ForElectricFenceDoor.getShape(state, level, pos, CollisionContext.empty()));
        }

        Face facing = NeoForgeLevelBlockSpace.toFace(
                state.hasProperty(DoorBlock.FACING) ? state.getValue(DoorBlock.FACING) : Direction.NORTH);
        boolean mirrored = state.hasProperty(DoorBlock.HINGE) && state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT;
        boolean open = state.hasProperty(DoorBlock.OPEN) && state.getValue(DoorBlock.OPEN);
        if (block instanceof Crh1DoorBlock crh1) {
            return EmuDoorKinematics.crh1InteractionBoxes(facing, mirrored, crh1.fullyOpen(state, level, pos));
        }
        if (block instanceof Crh2DoorBlock crh2) {
            boolean reverse = false;
            if (level.getBlockEntity(pos) instanceof CustomRenderedDoorEntity door) {
                open = door.interactionProgress() >= 1.0f;
                reverse = door.hasReverseSlide() && crh2.doorType() == Crh2DoorBlock.Type.PASSENGER;
            }
            return EmuDoorKinematics.crh2InteractionBoxes(crh2.doorType().coreType(), facing, mirrored, open, reverse);
        }
        String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
        if (path.equals("ss7d_door")) return PackShapeCatalog.ss7dDoorShape(mirrored, open, upper(state), facing);
        if (PackShapeCatalog.hasSpecialDoorOutline(path)) {
            return PackShapeCatalog.specialDoorOutline(path, mirrored, open, facing);
        }
        if (block instanceof CustomRenderedDoorBlock custom && custom.isSlideDoor() && open) {
            return PackShapeCatalog.builtin(mirrored
                    ? BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_RIGHT : BuiltinShape.CUSTOM_SLIDE_DOOR_OPEN_LEFT, facing);
        }
        if (block instanceof Train25EndFaceBlock end) {
            BuiltinShape shape = end.isSliding25kt()
                    ? (open ? BuiltinShape.ENDFACE_25KT_OPEN : BuiltinShape.ENDFACE_25KT_CLOSED)
                    : (open ? BuiltinShape.ENDFACE_25BG_OPEN : BuiltinShape.ENDFACE_25BG_CLOSED);
            return PackShapeCatalog.builtin(shape, facing);
        }
        if (block instanceof OBJRenderableEndFaceBlock) {
            AABB leaf = open ? new AABB(0, 0, 0, .25, 2, 1) : new AABB(0, 0, 0, 1, 2, .25);
            return List.of(BlockRotation.rotate(leaf, facing));
        }
        return CarriageCollisionShapeCatalog.vanillaDoorBoxes(facing, open, mirrored);
    }

    private static List<AABB> workbench(ClientLevel level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be)
                || !be.config().hasDoorRoots()) return List.of();
        var boxes = be.config().doorInteractBoxes(be.currentDoorProgress());
        if (boxes.isEmpty()) return NeoForgeLevelBlockSpace.toCoreBoxes(state.getShape(level, pos));
        List<AABB> result = new ArrayList<>(boxes.size());
        for (var box : boxes) result.add(box.toLocalAabb());
        return result;
    }

    private static List<AABB> collider(ClientLevel level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity proxy)) return List.of();
        BlockPos anchor = proxy.anchorPos();
        if (anchor != null && NeoForgeRayPickBridge.blockEntityIfLoaded(level, anchor) instanceof ModelWorkbenchBlockEntity be) {
            if (!be.config().hasDoorRoots() || !be.config().doorInteractBoxes(be.currentDoorProgress()).isEmpty()) {
                return List.of();
            }
        } else if (!proxy.hasDoorBoxes()) {
            return List.of();
        }
        return NeoForgeLevelBlockSpace.toCoreBoxes(state.getShape(level, pos));
    }
}
