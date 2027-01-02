package willow.train.hexie.animation.emitter;

import java.util.function.Predicate;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.StationDeviceCellData;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.SyncClientCache.PatchImpact;
import willow.train.hexie.consist.sync.SyncMessage.CellPatch;

import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isBlockStateDoor;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isCustomRenderedDoorPath;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isObjEndFacePath;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isStandaloneCouplerPath;
import static willow.train.hexie.consist.sync.SyncClientCache.PatchImpact.ANIMATION;
import static willow.train.hexie.consist.sync.SyncClientCache.PatchImpact.ANIMATION_AND_COLLISION;
import static willow.train.hexie.consist.sync.SyncClientCache.PatchImpact.STRUCTURE;

/** A static bake can outlive a change in pose, but never a change in the parts it contains. */
final class AnimationChanges {
    private AnimationChanges() {}

    static PatchImpact impact(CarriageBody<?> before, CellPatch patch, Predicate<BlockStateData> actorDoor) {
        if (before == null || before.contentRevision() != patch.baseRevision()) return STRUCTURE;
        PatchImpact result = ANIMATION;
        for (var change : patch.changes()) {
            var old = before.cells().get(change.cell());
            var next = change.block().orElse(null);
            if (old == null || next == null || !old.blockId().equals(next.blockId())) return STRUCTURE;
            if (old.equals(next)) continue;
            var update = carriageCell(old, next, actorDoor);
            if (update == STRUCTURE) return STRUCTURE;
            if (update == ANIMATION_AND_COLLISION) result = update;
        }
        return result;
    }

    private static PatchImpact carriageCell(BlockStateData old, BlockStateData next, Predicate<BlockStateData> actorDoor) {
        if (!old.blockId().isHexie()) {
            return actorDoor != null && old.properties().containsKey("open") && old.payload().equals(next.payload())
                    && onlyOpenChanged(old, next) && actorDoor.test(old) ? ANIMATION_AND_COLLISION : STRUCTURE;
        }
        var path = old.blockId().path();
        boolean sameProps = old.properties().equals(next.properties());
        // Slot contents are drawn separately. Keep the rigid body and collision bake when only cargo changes.
        if (sameProps && "free_place_luggage_rack".equals(path)
                && old.payload().orElse(null) instanceof FreePlaceCellData a
                && next.payload().orElse(null) instanceof FreePlaceCellData b && a.withCargoFrom(b).equals(b)) {
            return ANIMATION;
        }
        if (sameProps && ("suitcase".equals(path) || "yz_table".equals(path))) {
            return ANIMATION;
        }
        if (willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path)) {
            return sameProps && console(old) && console(next) ? ANIMATION : STRUCTURE;
        }

        boolean end = isObjEndFacePath(path);
        boolean leaf = isCustomRenderedDoorPath(path) || isBlockStateDoor(path);
        if (!sameProps) {
            boolean toggled = end || leaf ? doorSwitches(old, next) : onlyOpenChanged(old, next);
            if (!toggled) return STRUCTURE;
        }

        PatchImpact motion = sameProps ? ANIMATION : ANIMATION_AND_COLLISION;
        if (end) return sameDeviceDoor(old, next, false) ? motion : STRUCTURE;
        if (leaf) return sameLeaf(old, next, DoorCellData.DEFAULT) ? motion : STRUCTURE;
        if (isStandaloneCouplerPath(path) || EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
            return sameCoupler(old, next) ? motion : STRUCTURE;
        }
        return switch (path) {
            case "model_workbench" -> workbench(old, next, motion);
            case "crh1a_head" -> crh1(old) && crh1(next) ? motion : STRUCTURE;
            case "model_workbench_collider", "ss7d_head" -> old.payload().equals(next.payload()) ? motion : STRUCTURE;
            default -> STRUCTURE;
        };
    }

    static boolean worldDoor(BlockStateData old, BlockStateData next, boolean fence) {
        var path = old.blockId().path();
        if ("model_workbench".equals(path)) {
            return old.properties().equals(next.properties()) && workbench(old, next, ANIMATION) != STRUCTURE;
        }
        if (!doorSwitches(old, next)) return false;
        if (fence || isObjEndFacePath(path)) return sameDeviceDoor(old, next, fence);
        if (EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) return old.payload().equals(next.payload());
        return isCustomRenderedDoorPath(path) && sameLeaf(old, next, null);
    }

    private static boolean console(BlockStateData state) {
        return state.payload().isEmpty() || state.payload().get() instanceof ConsoleCellData;
    }

    private static boolean crh1(BlockStateData state) {
        return state.payload().isEmpty() || state.payload().get() instanceof HeadCellData.Crh1Head;
    }

    private static boolean sameCoupler(BlockStateData old, BlockStateData next) {
        return old.payload().orElse(CouplerCellData.EMPTY) instanceof CouplerCellData a
                && next.payload().orElse(CouplerCellData.EMPTY) instanceof CouplerCellData b
                && a.adapter().equals(b.adapter()) && a.endFace25g().equals(b.endFace25g());
    }

    private static PatchImpact workbench(BlockStateData old, BlockStateData next, PatchImpact motion) {
        if (!(old.payload().orElse(null) instanceof ModelWorkbenchCellData a)
                || !(next.payload().orElse(null) instanceof ModelWorkbenchCellData b)
                || a.version() != b.version() || !a.roots().equals(b.roots())
                || !a.spawnedColliderOffsets().equals(b.spawnedColliderOffsets())) return STRUCTURE;
        return a.doorOpen() == b.doorOpen() ? motion : ANIMATION_AND_COLLISION;
    }

    // Old carriage snapshots may omit a default door. In the world, losing its owner needs a fresh bake.
    private static boolean sameLeaf(BlockStateData old, BlockStateData next, DoorCellData missing) {
        if (old.payload().equals(next.payload())) return true;
        return old.payload().orElse(missing) instanceof DoorCellData a
                && next.payload().orElse(missing) instanceof DoorCellData b
                && a.passengerFrame() == b.passengerFrame() && a.reverseSlide() == b.reverseSlide();
    }

    // CR200J door travel and fence offset belong to the existing moving part.
    // Changing the door mechanism, accessories or other device data is a real edit.
    private static boolean sameDeviceDoor(BlockStateData old, BlockStateData next, boolean fence) {
        if (old.payload().equals(next.payload())) return true;
        var a = old.payloadAs(StationDeviceCellData.class).orElse(null);
        var b = next.payloadAs(StationDeviceCellData.class).orElse(null);
        if (a == null || b == null || a.kind() != b.kind() || a.timer() != b.timer()
                || a.secondaryFlag() != b.secondaryFlag() || !a.extraTag().equals(b.extraTag())) return false;
        return fence ? a.kind() == StationDeviceCellData.DeviceKind.ELECTRIC_FENCE_DOOR && a.flag() == b.flag()
                : a.kind() == StationDeviceCellData.DeviceKind.OBJ_RENDERABLE_END_FACE;
    }

    private static boolean doorSwitches(BlockStateData old, BlockStateData next) {
        var a = old.properties();
        var b = next.properties();
        if (a.size() != b.size()) return false;
        for (var key : a.keySet()) {
            var value = b.get(key);
            if (a.get(key).equals(value)) continue;
            if (!("open".equals(key) || "powered".equals(key)) || !isBoolean(value)) return false;
        }
        return true;
    }

    // Some legacy heads gain their open property on first use. No other key can be added or removed.
    private static boolean onlyOpenChanged(BlockStateData old, BlockStateData next) {
        var a = old.properties();
        var b = next.properties();
        if (!isBoolean(b.get("open")) || b.size() != a.size() + (a.containsKey("open") ? 0 : 1)) return false;
        for (var key : a.keySet()) {
            if (!"open".equals(key) && !a.get(key).equals(b.get(key))) return false;
        }
        return true;
    }

    private static boolean isBoolean(String value) {
        return "true".equals(value) || "false".equals(value);
    }
}
