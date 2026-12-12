package willow.train.hexie.mc.forge1201.builder;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.builder.carrier.DeployAndPickupService;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.ConsistPickTarget;
import willow.train.hexie.mc.forge1201.host.ForgeRayPickBridge;
import willow.train.hexie.mc.forge1201.world.ForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Harmony Floppy ({@link StorageMediaRef.MediaKind#FLOPPY}) and Harmony Magneto-Optical Disc
 * ({@link StorageMediaRef.MediaKind#MAGNETO_OPTICAL_DISC}) native MC 1.20.1 item (mirror-symmetric with NeoForge 1.21.1).
 */
public final class HarmonyMediaItem extends Item {
    private static final double CARRIAGE_PICKUP_REACH_M = 6.0;
    private final StorageMediaRef.MediaKind mediaKind;

    public HarmonyMediaItem(StorageMediaRef.MediaKind mediaKind, Properties props) {
        super(props.stacksTo(1));
        this.mediaKind = mediaKind;
    }

    public StorageMediaRef.MediaKind mediaKind() {
        return mediaKind;
    }

    public StorageMediaRef readRef(ItemStack stack) {
        return ForgeMediaItemCodec.read(stack, mediaKind);
    }

    public void writeRef(ItemStack stack, StorageMediaRef ref) {
        ForgeMediaItemCodec.write(stack, ref);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.pass(stack);

        TrainSimulationWorld sim = ForgeHexieServerState.simulationWorld();
        if (sim == null) return InteractionResultHolder.pass(stack);

        StorageMediaRef ref = readRef(stack);
        if (ref.isEmpty()) {
            Optional<PickableTarget.Hit> hitOpt = ForgeRayPickBridge.pickCarriageBody(player, CARRIAGE_PICKUP_REACH_M);
            if (hitOpt.isEmpty() || !(hitOpt.get().payload() instanceof ConsistPickTarget.HitPayload payload)) {
                return InteractionResultHolder.pass(stack);
            }
            try {
                DeployAndPickupService.PickupResult res = mediaKind == StorageMediaRef.MediaKind.FLOPPY
                        ? DeployAndPickupService.pickUpCarriageWithFloppy(
                                payload.carriageId(), sim.consists(), ForgeHexieServerState.assetStore(),
                                HexieCore.archives(), "", player.getGameProfile().getName(),
                                System.currentTimeMillis(), "3.0.0")
                        : DeployAndPickupService.pickUpConsistWithMagnetoOpticalDisc(
                                payload.trainId(), sim.consists(), ForgeHexieServerState.assetStore(),
                                HexieCore.archives(), "", player.getGameProfile().getName(),
                                System.currentTimeMillis(), "3.0.0");
                if (res.success() && res.populatedMedia() != null) {
                    writeRef(stack, res.populatedMedia());
                    player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
                    return InteractionResultHolder.success(stack);
                }
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
                return InteractionResultHolder.fail(stack);
            } catch (IOException ex) {
                player.displayClientMessage(Component.literal("Pickup failed: " + ex.getMessage()).withStyle(ChatFormatting.RED), true);
                return InteractionResultHolder.fail(stack);
            }
        }

        Optional<PickableTarget.Hit> railOpt = ForgeRayPickBridge.pickFloatingRail(
                player, DeployAndPickupService.MAX_FLOATING_RAIL_RAYCAST_METERS);
        if (railOpt.isEmpty() || !(railOpt.get().payload() instanceof DeployAndPickupService.RailHit railHit)) {
            player.displayClientMessage(Component.literal("Aim within 4.5m of a track to deploy")
                    .withStyle(ChatFormatting.YELLOW), true);
            return InteractionResultHolder.pass(stack);
        }
        try {
            DeployAndPickupService.DeployResult res = DeployAndPickupService.deployOntoRail(
                    ref, railHit, sim.consists(), ForgeHexieServerState.assetStore(),
                    HexieCore.archives(), HexieCore.bogeys(), HexieCore.couplers());
            if (res.success() && res.spawnedConsist() != null) {
                sim.attachConsistToTrack(res.spawnedConsist(), level.dimension().location().toString(),
                        ForgeHexieServerState.overworldTracks(), railHit.edge(), railHit.arcOffsetMeters());
                writeRef(stack, StorageMediaRef.empty(mediaKind));
                player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.GREEN), true);
                return InteractionResultHolder.success(stack);
            }
            player.displayClientMessage(Component.literal(res.message()).withStyle(ChatFormatting.RED), true);
            return InteractionResultHolder.fail(stack);
        } catch (IOException ex) {
            player.displayClientMessage(Component.literal("Deploy failed: " + ex.getMessage()).withStyle(ChatFormatting.RED), true);
            return InteractionResultHolder.fail(stack);
        }
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return readRef(stack).isLoaded();
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        StorageMediaRef ref = readRef(stack);
        if (ref.isEmpty()) {
            tooltip.add(Component.translatable("tooltip.hexie.media.empty").withStyle(ChatFormatting.GRAY));
            return;
        }
        String label = ref.title().isEmpty() ? "(Untitled)" : ref.title();
        tooltip.add(Component.literal(label).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal(
                ref.carriageCount() + " car(s) | " + ref.blockCount() + " blocks | floor " + ref.floorHeight())
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("SHA-256: " + ref.archiveHash().hex().substring(0, 12))
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
