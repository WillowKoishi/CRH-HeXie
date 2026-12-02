package willow.train.hexie.bridge.compat;

import com.simibubi.create.content.contraptions.Contraption;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.ui.MenuBridge;
import willow.train.hexie.core.itrains.LiveCarriageFlowSnapshot;

public interface CreatePanelBridge {
    static @Nullable CreatePanelBridge forCarrier(@Nullable Entity carrier) {
        if (carrier == null || !ModList.get().isLoaded("create")) return null;
        var panel = HexieBridges.createPanel();
        return panel.supportsCarrier(carrier) ? panel : null;
    }

    boolean supportsCarrier(Entity carrier);
    boolean hasCapturedBlocks(Entity carrier);
    @Nullable CompoundTag blockEntityNbt(Entity carrier, BlockPos pos);

    void registerPanelPayloads(PayloadRegistrar registrar);

    /** Returns the SuperGlue-connected single-carriage block set around seedPos, or null if unglued/unavailable. */
    default @Nullable Set<BlockPos> discoverStaticSuperGlueCarriage(ServerLevel level, BlockPos seedPos, int maxBlocks) {
        return null;
    }

    /** Captures a client-side live dynamic carriage snapshot for 3D CarriageFlow previewing in iTrains. */
    default @Nullable LiveCarriageFlowSnapshot captureLiveCarriageFlow(Level level, int entityId) {
        return null;
    }

    /** Computes a lightweight fingerprint for a live contraption entity to detect updates without full extraction. */
    default int liveCarriageFlowFingerprint(Level level, int entityId) {
        return 0;
    }

    /** Sends a C2S request to move a contraption-attached Sticker along its facing plane in iTrains CarriageFlow. */
    default void sendCarriageFlowStickerMove(int containerId, int entityId, UUID stickerId, float offsetU, float offsetV) {}

    /** Sends a C2S request to move a contraption-attached FreePlace block along its current plane in iTrains CarriageFlow. */
    default void sendCarriageFlowFreePlaceMove(int containerId, int entityId, BlockPos rawPos,
            float offsetX, float offsetY, float offsetZ) {}

    CreatePanelClipboardOperations createPanelClipboard();

    interface CreatePanelClipboardOperations {
        boolean canPaste(BlockEntity entity, Player player, Direction side);
    }

    CreatePanelEditTargetOperations createPanelEditTarget();

    interface CreatePanelEditTargetOperations {
        @Nullable CreatePanelEditTargetView createHeadNumber(ServerPlayer player, Entity carrier,
                BlockPos rootPos, BlockPos clickedPos);
        boolean updateCapturedContents(Contraption contraption, BlockPos pos,
                CreatePanelEditTargetContentType type, int slot, CompoundTag payload,
                HolderLookup.Provider registries);
    }

    interface CreatePanelEditTargetView extends MenuBridge.BlockEntityEditMenuTargetView {}

    enum CreatePanelEditTargetContentType {
        CARRIAGE_NUMBER, CARRIAGE_TYPE, LACQUERED, SPEED, MARKINGS, PANEL_TEXT, HEAD_NUMBER, SS7D_NUMBER
    }
}
