package willow.train.hexie.compat.bridge;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.compat.CreatePanelBridge;
import willow.train.hexie.compat.create.itrains.CreateiTrainsCarriageFlowDragPacket;
import willow.train.hexie.compat.create.itrains.CreateiTrainsCarriageFlowDragSyncPacket;
import willow.train.hexie.compat.create.itrains.CreateiTrainsCarriageFlowExtractor;
import willow.train.hexie.compat.create.itrains.CreateiTrainsOpenPacket;
import willow.train.hexie.compat.create.panel.CreatePanelClipboard;
import willow.train.hexie.compat.create.panel.CreatePanelEditTarget;
import willow.train.hexie.compat.create.panel.CreatePanelEditorOpenPacket;
import willow.train.hexie.compat.create.panel.CreateStaticGlueDiscovery;
import willow.train.hexie.core.itrains.LiveCarriageFlowSnapshot;

final class CreatePanelPorts implements CreatePanelBridge {
    private final CreatePanelEditTargetOperations createPanelEditTarget = new CreatePanelEditTargetOperations() {
        @Override public CreatePanelEditTargetView createHeadNumber(ServerPlayer player,
                        Entity carrier,
                        BlockPos rootPos,
                        BlockPos clickedPos) {
            return CreatePanelEditTarget.createHeadNumber(player, carrier, rootPos, clickedPos);
        }

        @Override public boolean updateCapturedContents(Contraption contraption,
                        BlockPos pos,
                        CreatePanelEditTargetContentType type,
                        int slot,
                        CompoundTag payload,
                        HolderLookup.Provider registries) {
            return CreatePanelEditTarget.updateCapturedContents(contraption, pos, CreatePanelEditTarget.ContentType.valueOf(type.name()), slot, payload, registries);
        }
    };

    @Override public boolean supportsCarrier(Entity carrier) {
        return carrier instanceof AbstractContraptionEntity;
    }

    @Override public boolean hasCapturedBlocks(Entity carrier) {
        return carrier instanceof AbstractContraptionEntity entity && entity.getContraption() != null;
    }

    @Override public @Nullable CompoundTag blockEntityNbt(Entity carrier, BlockPos pos) {
        if (!(carrier instanceof AbstractContraptionEntity entity) || entity.getContraption() == null) return null;
        var info = entity.getContraption().getBlocks().get(pos);
        return info == null ? null : info.nbt();
    }

    @Override public void registerPanelPayloads(PayloadRegistrar registrar) {
        registrar.playToServer(CreatePanelEditorOpenPacket.TYPE, CreatePanelEditorOpenPacket.CODEC, CreatePanelEditorOpenPacket::handle);
        registrar.playToServer(CreateiTrainsOpenPacket.TYPE, CreateiTrainsOpenPacket.CODEC, CreateiTrainsOpenPacket::handle);
        registrar.playToServer(CreateiTrainsCarriageFlowDragPacket.TYPE, CreateiTrainsCarriageFlowDragPacket.CODEC, CreateiTrainsCarriageFlowDragPacket::handle);
        registrar.playToClient(CreateiTrainsCarriageFlowDragSyncPacket.TYPE, CreateiTrainsCarriageFlowDragSyncPacket.CODEC, CreateiTrainsCarriageFlowDragSyncPacket::handle);
    }

    @Override public @Nullable Set<BlockPos> discoverStaticSuperGlueCarriage(ServerLevel level, BlockPos seedPos, int maxBlocks) {
        return CreateStaticGlueDiscovery.discover(level, seedPos, maxBlocks);
    }

    @Override public @Nullable LiveCarriageFlowSnapshot captureLiveCarriageFlow(Level level, int entityId) {
        return CreateiTrainsCarriageFlowExtractor.capture(level, entityId);
    }

    @Override public int liveCarriageFlowFingerprint(Level level, int entityId) {
        return CreateiTrainsCarriageFlowExtractor.fingerprint(level, entityId);
    }

    @Override public void sendCarriageFlowStickerMove(int containerId, int entityId, UUID stickerId, float offsetU, float offsetV) {
        PacketDistributor.sendToServer(CreateiTrainsCarriageFlowDragPacket.stickerMove(containerId, entityId, stickerId, offsetU, offsetV));
    }

    @Override public void sendCarriageFlowFreePlaceMove(int containerId, int entityId, BlockPos rawPos,
            float offsetX, float offsetY, float offsetZ) {
        PacketDistributor.sendToServer(CreateiTrainsCarriageFlowDragPacket.freePlaceMove(containerId, entityId, rawPos, offsetX, offsetY, offsetZ));
    }

    @Override public CreatePanelClipboardOperations createPanelClipboard() {
        return CreatePanelClipboard::canPaste;
    }

    @Override public CreatePanelEditTargetOperations createPanelEditTarget() {
        return createPanelEditTarget;
    }
}
