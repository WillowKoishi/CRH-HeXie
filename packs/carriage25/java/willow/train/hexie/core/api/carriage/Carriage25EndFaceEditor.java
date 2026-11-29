package willow.train.hexie.core.api.carriage;

import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * L0 pure-Java callback hub decoupling carriage25's world, compat, ui, and sync layers
 * without introducing cross-domain imports.
 */
public final class Carriage25EndFaceEditor {
    @FunctionalInterface
    public interface Opener {
        void open(ServerPlayer player, Carriage25EndFaceMarkings initial,
                  Predicate<Player> stillValid, BiConsumer<ServerPlayer, Carriage25EndFaceMarkings> apply);
    }

    public interface MarkingsMenuTarget {
        boolean stillValid(Player player);
        void applyMarkings(ServerPlayer player, Carriage25EndFaceMarkings markings);
    }

    @FunctionalInterface
    public interface ContraptionBroadcaster {
        void broadcast(Entity carrier, BlockPos localPos, CompoundTag markingsTag);
    }

    @FunctionalInterface
    public interface ContraptionClientApplier {
        void applyClient(int entityId, BlockPos localPos, CompoundTag markingsTag);
    }

    private static volatile Opener opener;
    private static volatile BiConsumer<Integer, Carriage25EndFaceMarkings> packetSender;
    private static volatile ContraptionBroadcaster contraptionBroadcaster;
    private static volatile ContraptionClientApplier contraptionClientApplier;

    private Carriage25EndFaceEditor() {}

    public static void registerOpener(Opener value) { opener = value; }
    public static void registerPacketSender(BiConsumer<Integer, Carriage25EndFaceMarkings> value) { packetSender = value; }
    public static void registerContraptionBroadcaster(ContraptionBroadcaster value) { contraptionBroadcaster = value; }
    public static void registerContraptionClientApplier(ContraptionClientApplier value) { contraptionClientApplier = value; }

    public static void open(ServerPlayer player, Carriage25EndFaceMarkings initial,
                            Predicate<Player> stillValid, BiConsumer<ServerPlayer, Carriage25EndFaceMarkings> apply) {
        var current = opener;
        if (current != null) current.open(player, initial, stillValid, apply);
    }

    public static void sendUpdate(int containerId, Carriage25EndFaceMarkings markings) {
        var sender = packetSender;
        if (sender != null) sender.accept(containerId, markings);
    }

    public static void broadcastContraptionMarkings(Entity carrier, BlockPos localPos, CompoundTag markingsTag) {
        var broadcaster = contraptionBroadcaster;
        if (broadcaster != null) broadcaster.broadcast(carrier, localPos, markingsTag);
    }

    public static void applyContraptionMarkingsClient(int entityId, BlockPos localPos, CompoundTag markingsTag) {
        var applier = contraptionClientApplier;
        if (applier != null) applier.applyClient(entityId, localPos, markingsTag);
    }
}
