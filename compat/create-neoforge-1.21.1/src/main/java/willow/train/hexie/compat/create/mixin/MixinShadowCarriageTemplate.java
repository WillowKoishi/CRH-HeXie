package willow.train.hexie.compat.create.mixin;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntityInit;

/** Only the live train manager can create a carriage's actor host. */
@Mixin(StructureTemplate.class)
public abstract class MixinShadowCarriageTemplate {
    @Shadow @Final private List<StructureTemplate.StructureEntityInfo> entityInfoList;

    // StructureTemplate calls Entity.save directly and ignores its result and shouldBeSaved().
    @ModifyArg(method = "fillEntityList", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"),
            index = 2)
    private Predicate<Entity> hexie$excludeShadowCarriages(Predicate<Entity> original) {
        return original.and(entity -> !(entity instanceof ShadowCarriageEntity));
    }

    // Older schematics can contain a full, detached copy. Drop only the in-memory entry.
    @Inject(method = "load", at = @At("TAIL"))
    private void hexie$discardSavedShadowCarriages(CallbackInfo ci) {
        entityInfoList.removeIf(info -> ShadowCarriageEntityInit.TYPE_ID.equals(info.nbt.getString("id")));
    }
}
