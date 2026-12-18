package willow.train.hexie.mc.neoforge1211.render;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.objects.ObjectOpenCustomHashSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.minecraft.client.renderer.block.model.BakedQuad;

/**
 * Shares completed shell and display faces across variants during one model bake.
 * Only feed newly generated quads whose vertex data is final. Keep distinct faces
 * in a model distinct, since readers can use identity to detect repeated layers.
 */
public final class BakedQuadPool {
    private static final Hash.Strategy<BakedQuad> CONTENT = new Hash.Strategy<>() {
        @Override public int hashCode(BakedQuad q) {
            return q == null ? 0 : Arrays.hashCode(q.getVertices());
        }

        @Override public boolean equals(BakedQuad a, BakedQuad b) {
            return a == b || a != null && b != null && a.getSprite() == b.getSprite()
                    && a.getDirection() == b.getDirection() && a.getTintIndex() == b.getTintIndex()
                    && a.isShade() == b.isShade() && a.hasAmbientOcclusion() == b.hasAmbientOcclusion()
                    && Arrays.equals(a.getVertices(), b.getVertices());
        }
    };

    private final ObjectOpenCustomHashSet<BakedQuad> faces = new ObjectOpenCustomHashSet<>(CONTENT);
    private final Set<BakedQuad> used = Collections.newSetFromMap(new IdentityHashMap<>());

    public void beginModel() {
        used.clear();
    }

    public BakedQuad share(BakedQuad generated) {
        BakedQuad common = faces.addOrGet(generated);
        return used.add(common) ? common : generated;
    }
}
