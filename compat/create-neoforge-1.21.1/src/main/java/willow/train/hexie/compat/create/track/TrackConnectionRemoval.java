package willow.train.hexie.compat.create.track;

import com.google.common.collect.Iterators;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.Iterator;
import net.minecraft.server.level.ServerLevel;

/** Both Create and RailX abort the entire removal loop at the first missing target. */
public final class TrackConnectionRemoval {
    private TrackConnectionRemoval() {}

    public static Iterator<BezierConnection> targets(TrackBlockEntity owner, Iterator<BezierConnection> connections) {
        if (!(owner.getLevel() instanceof ServerLevel level) || owner.getConnections().size() < 2) {
            return connections;
        }
        // Leave removal, drop cancellation, particles and the final packet to the native loop.
        return Iterators.filter(connections, curve -> level.getBlockEntity(curve.getKey()) instanceof TrackBlockEntity);
    }
}
