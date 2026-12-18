package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.foundation.data.CreateEntityBuilder;
import com.tterrag.registrate.util.entry.EntityEntry;
import net.minecraft.world.entity.MobCategory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.compat.create.HexieCreateCompatBootstrap;
import willow.train.hexie.compat.create.client.ShadowCarriageEntityRenderer;

/** Registers the passive zero-collision, non-saved {@link ShadowCarriageEntity} type and its actor-only visual/renderer. */
public final class ShadowCarriageEntityInit {
    private static final String PATH = "create_shadow_carriage";
    public static final String TYPE_ID = HexieCore.MOD_ID + ":" + PATH;

    public static final EntityEntry<ShadowCarriageEntity> SHADOW_CARRIAGE =
            ((CreateEntityBuilder<ShadowCarriageEntity, ?>) HexieCreateCompatBootstrap.registrate()
                    .entity(PATH, ShadowCarriageEntity::new, MobCategory.MISC)
                    .properties(b -> b.setTrackingRange(15)
                            .setUpdateInterval(3)
                            .setShouldReceiveVelocityUpdates(false)
                            .fireImmune()
                            .sized(1.0f, 1.0f))
                    .properties(AbstractContraptionEntity::build)
                    .renderer(() -> ShadowCarriageEntityRenderer::new))
                    .visual(() -> ShadowCarriageEntityRenderer::createVisual)
                    .register();

    private ShadowCarriageEntityInit() {}

    public static void register() {}
}
