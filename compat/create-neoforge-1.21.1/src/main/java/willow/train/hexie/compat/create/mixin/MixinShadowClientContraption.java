package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.render.ClientContraption;
import java.util.List;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.MutablePair;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.client.CarriageRenderActors;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/** Create normally hides the drill head, deployer hand, etc. in favour of their actor visuals. */
@Mixin(value = ClientContraption.class, remap = false)
public abstract class MixinShadowClientContraption implements CarriageRenderActors.Source {
    @Shadow @Final private Contraption contraption;
    @Shadow public abstract int childrenVersion();
    @Unique private List<MutablePair<StructureBlockInfo, MovementContext>> hexie$draws;
    @Unique private int hexie$actorVersion;
    @Unique private int hexie$actorCount;

    @Override
    public List<MutablePair<StructureBlockInfo, MovementContext>> hexie$renderActors(
            List<MutablePair<StructureBlockInfo, MovementContext>> actors) {
        int version = childrenVersion();
        if (hexie$draws == null || version != hexie$actorVersion || actors.size() != hexie$actorCount) {
            hexie$draws = CarriageRenderActors.select(actors);
            hexie$actorVersion = version;
            hexie$actorCount = actors.size();
        }
        return hexie$draws;
    }

    @ModifyExpressionValue(method = "setupRenderLevelAndRenderedBlockEntities", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/api/behaviour/movement/MovementBehaviour;disableBlockEntityRendering()Z"))
    private boolean hexie$renderIdleMachine(boolean hide, @Local BlockEntity be) {
        if (!hide || !(contraption.entity instanceof ShadowCarriageEntity)) return hide;
        return contraption.getActorAt(be.getBlockPos()) != null;
    }
}
