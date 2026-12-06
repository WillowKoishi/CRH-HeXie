package willow.train.hexie.sync.bridge;

import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.minecraft.server.level.ServerPlayer;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.sync.cache.*;
import willow.train.hexie.sync.channel.vehicle.*;
import willow.train.hexie.sync.sticker.*;

public final class SyncBridgeBootstrap {
    private static final ServerVehicleSync server = new ServerVehicleSync();
    private static ClientVehicleCache client;

    private SyncBridgeBootstrap() {}

    public static void install() {
        HexieBridges.registerSync(new PacketDispatch(server));
        VehicleSyncEvents.install(server);
        StickerSyncEvents.install();
        willow.train.hexie.sync.paint.PaintSyncEvents.install();
    }

    public static void installClient() {
        client = new ClientVehicleCache(get -> PacketDistributor.sendToServer(new GetBodyPayload(get)),
                key -> PacketDistributor.sendToServer(new GetRegionPayload(key)));
        HexieBridges.Client.registerClientSync(new ClientSeatPositions(client));
        ClientVehicleEvents.install(client);
    }

    public static void registerVehiclePayloads(RegisterPayloadHandlersEvent event) {
        var channel = event.registrar("2").optional();
        channel.playToClient(CompositionPayload.TYPE, CompositionPayload.CODEC, (p, c) -> client.receive(p.message()));
        channel.playToClient(InterestPayload.TYPE, InterestPayload.CODEC, (p, c) -> client.receive(p.message()));
        channel.playToClient(BodyPayload.TYPE, BodyPayload.CODEC, (p, c) -> client.receive(p.message()));
        channel.playToClient(CellPatchPayload.TYPE, CellPatchPayload.CODEC, (p, c) -> client.receive(p.message()));
        channel.playToServer(GetBodyPayload.TYPE, GetBodyPayload.CODEC, (p, c) -> server.request((ServerPlayer) c.player(), p.message()));
        channel.playToClient(RegionPayload.TYPE, RegionPayload.CODEC, (p, c) -> p.handle(client));
        channel.playToServer(GetRegionPayload.TYPE, GetRegionPayload.CODEC, (p, c) -> server.recover((ServerPlayer) c.player(), p.key()));
        channel.playToServer(StickerUpsertPacket.TYPE, StickerUpsertPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(StickerRemovePacket.TYPE, StickerRemovePacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(StickerImageUploadPacket.TYPE, StickerImageUploadPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(StickerImageRequestPacket.TYPE, StickerImageRequestPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(StickerImageMissingS2CPacket.TYPE, StickerImageMissingS2CPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(StickerImageRestoreC2SPacket.TYPE, StickerImageRestoreC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(StickerImageSyncPacket.TYPE, StickerImageSyncPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(willow.train.hexie.sync.paint.PaintMissingS2CPacket.TYPE,
                willow.train.hexie.sync.paint.PaintMissingS2CPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.PaintRestoreC2SPacket.TYPE,
                willow.train.hexie.sync.paint.PaintRestoreC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(StickerChunkSyncPacket.TYPE, StickerChunkSyncPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.freeplace.FreePlaceUpdatePacket.TYPE,
                willow.train.hexie.sync.freeplace.FreePlaceUpdatePacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.freeplace.FreePlacePlacePacket.TYPE,
                willow.train.hexie.sync.freeplace.FreePlacePlacePacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(willow.train.hexie.sync.paint.PaintManifestS2CPacket.TYPE,
                willow.train.hexie.sync.paint.PaintManifestS2CPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.PaintSyncAckC2SPacket.TYPE,
                willow.train.hexie.sync.paint.PaintSyncAckC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(willow.train.hexie.sync.paint.PaintManifestDeltaS2CPacket.TYPE,
                willow.train.hexie.sync.paint.PaintManifestDeltaS2CPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.PaintBatchRequestC2SPacket.TYPE,
                willow.train.hexie.sync.paint.PaintBatchRequestC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(willow.train.hexie.sync.paint.PaintBatchDataS2CPacket.TYPE,
                willow.train.hexie.sync.paint.PaintBatchDataS2CPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.FreePaintApplyC2SPacket.TYPE,
                willow.train.hexie.sync.paint.FreePaintApplyC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.FreePaintPresetSaveC2SPacket.TYPE,
                willow.train.hexie.sync.paint.FreePaintPresetSaveC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.FreePaintPresetDeleteC2SPacket.TYPE,
                willow.train.hexie.sync.paint.FreePaintPresetDeleteC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.FreePaintRoofApplyC2SPacket.TYPE,
                willow.train.hexie.sync.paint.FreePaintRoofApplyC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.FreePaintRoofPresetSaveC2SPacket.TYPE,
                willow.train.hexie.sync.paint.FreePaintRoofPresetSaveC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.FreePaintOmniApplyC2SPacket.TYPE,
                willow.train.hexie.sync.paint.FreePaintOmniApplyC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.paint.FreePaintOmniPresetSaveC2SPacket.TYPE,
                willow.train.hexie.sync.paint.FreePaintOmniPresetSaveC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.modelworkbench.ModelWorkbenchApplyC2SPacket.TYPE,
                willow.train.hexie.sync.modelworkbench.ModelWorkbenchApplyC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.modelworkbench.ModelWorkbenchAssetChunkC2SPacket.TYPE,
                willow.train.hexie.sync.modelworkbench.ModelWorkbenchAssetChunkC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToServer(willow.train.hexie.sync.modelworkbench.ModelWorkbenchAssetRequestC2SPacket.TYPE,
                willow.train.hexie.sync.modelworkbench.ModelWorkbenchAssetRequestC2SPacket.CODEC, (p, c) -> p.handle(c));
        channel.playToClient(willow.train.hexie.sync.modelworkbench.ModelWorkbenchAssetChunkS2CPacket.TYPE,
                willow.train.hexie.sync.modelworkbench.ModelWorkbenchAssetChunkS2CPacket.CODEC, (p, c) -> p.handle(c));
    }
}
