package willow.train.hexie.bridge.compat;

import com.simibubi.create.content.trains.entity.Carriage;
import net.minecraft.core.BlockPos;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import willow.train.hexie.core.api.cab.CabDisplayState;

public interface SnapshotCarriageView {
    CabDisplayState cabDisplayState(BlockPos position);
    CreateCarriageBridge.SnapshotBogeyAnimationView bogeyAnimation();
    CreateCarriageBridge.SnapshotCouplerAnimationView couplerAnimation();
    Carriage getCarriage();
    void syncCarriage();
    void setBlock(BlockPos localPos, StructureTemplate.StructureBlockInfo info);
    CreateCarriageBridge.AssembledVehicleMotionView motion();
    Quaternionf bodyRotation(float partialTicks);
    Vec3 renderPosition(float partialTicks);
    default Quaternionf presentationRotation(float partialTicks) { return bodyRotation(partialTicks); }
    default Vec3 presentationPosition(float partialTicks) { return renderPosition(partialTicks); }
    default CreateCarriageBridge.SnapshotBogeyAnimationFrameView presentationBogeyFrame(int index, float partialTicks) {
        return bogeyAnimation().frame(index, partialTicks);
    }
    default Vec3 presentationWorld(Vec3 local, float partialTicks) {
        var rotated = presentationRotation(partialTicks).transform(new org.joml.Vector3f(
                (float) (local.x - .5), (float) (local.y - .5), (float) (local.z - .5)));
        return presentationPosition(partialTicks).add(rotated.x, rotated.y + .5, rotated.z);
    }
    default Vec3 presentationLocal(Vec3 world, float partialTicks) {
        Vec3 relative = world.subtract(presentationPosition(partialTicks)).subtract(0, .5, 0);
        var local = new Quaternionf(presentationRotation(partialTicks)).conjugate().transform(new org.joml.Vector3f(
                (float) relative.x, (float) relative.y, (float) relative.z));
        return new Vec3(local.x + .5, local.y + .5, local.z + .5);
    }
    boolean startControlling(BlockPos controls, Player player);
    void releaseControls(Player player, BlockPos controls);
    default CarriageContraptionEntity asEntity() { return (CarriageContraptionEntity) this; }
}
