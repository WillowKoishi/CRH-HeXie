package willow.train.hexie.compat.mixins.client.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.render.ContraptionEntityRenderer;
import com.simibubi.create.content.contraptions.render.ContraptionMatrices;
import com.simibubi.create.foundation.virtualWorld.VirtualRenderWorld;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.MutablePair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Filters out actors whose {@link MovementBehaviour} inherits the empty default {@code renderInContraption()} no-op
 * (e.g. thousands of {@code CreatePassengerDisplayMovement} panels &amp; door/coupler sync behaviours across assembled
 * carriages), avoiding per-frame {@code MovementBehaviour.REGISTRY.get()} and {@code PoseStack.pushPose/popPose} churn.
 */
@Mixin(value = ContraptionEntityRenderer.class, remap = false)
public abstract class MixinContraptionRenderActors {
    @Unique
    private static final Map<Class<?>, Boolean> hexie$HAS_CUSTOM_RENDER =
            Collections.synchronizedMap(new IdentityHashMap<>());

    // Value tuple: Object[3] = { List sourceRef, Integer sourceSize, List<MutablePair<...>> renderable }
    @Unique
    private static final Map<Contraption, Object[]> hexie$RENDER_ACTORS_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    @Unique
    private static boolean hexie$hasCustomRender(MovementBehaviour behaviour) {
        return hexie$HAS_CUSTOM_RENDER.computeIfAbsent(behaviour.getClass(), cls -> {
            try {
                var method = cls.getMethod("renderInContraption",
                        MovementContext.class, VirtualRenderWorld.class,
                        ContraptionMatrices.class, MultiBufferSource.class);
                return method.getDeclaringClass() != MovementBehaviour.class;
            } catch (NoSuchMethodException e) {
                return true;
            }
        });
    }

    @SuppressWarnings("unchecked")
    @WrapOperation(method = "renderActors", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/contraptions/Contraption;getActors()Ljava/util/List;"), remap = false)
    private static List<MutablePair<StructureBlockInfo, MovementContext>> hexie$filterRenderableActors(
            Contraption contraption, Operation<List<MutablePair<StructureBlockInfo, MovementContext>>> original,
            Level level, VirtualRenderWorld renderLevel, Contraption outerContraption,
            ContraptionMatrices matrices, MultiBufferSource buffer) {
        List<MutablePair<StructureBlockInfo, MovementContext>> raw = original.call(contraption);
        if (raw == null || raw.isEmpty()) return raw;
        int sz = raw.size();
        Object[] cached = hexie$RENDER_ACTORS_CACHE.get(contraption);
        if (cached != null && cached[0] == raw && ((Integer) cached[1]).intValue() == sz) {
            return (List<MutablePair<StructureBlockInfo, MovementContext>>) cached[2];
        }
        ArrayList<MutablePair<StructureBlockInfo, MovementContext>> filtered = null;
        for (int i = 0; i < sz; i++) {
            var pair = raw.get(i);
            var ctx = pair.getRight();
            if (ctx == null) continue;
            if (ctx.world == null) ctx.world = level;
            var info = pair.getLeft();
            if (info == null) continue;
            MovementBehaviour beh = MovementBehaviour.REGISTRY.get(info.state());
            if (beh != null && hexie$hasCustomRender(beh)) {
                if (filtered == null) filtered = new ArrayList<>(4);
                filtered.add(pair);
            }
        }
        List<MutablePair<StructureBlockInfo, MovementContext>> result =
                filtered == null ? List.of() : List.copyOf(filtered);
        hexie$RENDER_ACTORS_CACHE.put(contraption, new Object[]{raw, Integer.valueOf(sz), result});
        return result;
    }
}
