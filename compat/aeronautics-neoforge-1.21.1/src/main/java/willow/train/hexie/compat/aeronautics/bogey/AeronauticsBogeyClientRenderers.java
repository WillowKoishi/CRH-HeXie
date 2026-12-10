package willow.train.hexie.compat.aeronautics.bogey;

import com.simibubi.create.content.trains.bogey.BogeyStyle;

/** Client-only factory isolating {@link CoreBackedCreateBogeyRenderer} from dedicated servers. */
public final class AeronauticsBogeyClientRenderers {
    private AeronauticsBogeyClientRenderers() {}

    public static BogeyStyle.SizeRenderer create(String bogeyModelKey) {
        CoreBackedCreateBogeyRenderer r = new CoreBackedCreateBogeyRenderer(bogeyModelKey);
        return new BogeyStyle.SizeRenderer(r, r::createVisual);
    }

    public static void initPartialModels() {
        CoreBackedCreateBogeyRenderer.initPartialModels();
    }
}
