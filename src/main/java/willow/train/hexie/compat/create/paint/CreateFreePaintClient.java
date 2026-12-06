package willow.train.hexie.compat.create.paint;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.compat.create.panel.CreatePanelInteractionRay;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintRoofConfig;

/**
 * Enables in-place editing & quick-stamping of FreePaint panels on assembled Create / Snapshot contraptions.
 * Right-click with empty hand, FreePaint brush, harmony wrench, or colored brush to open the editor;
 * Shift + Right-Click with FreePaint brush to quick-stamp the active livery directly onto the moving carriage.
 */
public final class CreateFreePaintClient {
    private CreateFreePaintClient() {}

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onInteract(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (!event.isUseItem() || player == null || mc.level == null || mc.screen != null
                || player.isSpectator() || !player.mayBuild()) {
            return;
        }
        ItemStack held = player.getItemInHand(event.getHand());
        boolean isBrush = held.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().freePaintBrush();
        boolean isEditTool = isBrush
                || (event.getHand() == InteractionHand.MAIN_HAND && held.isEmpty() && player.isShiftKeyDown())
                || (player.isShiftKeyDown() && (held.getItem() == HexieBridges.worldRegistry().allItemsInit().harmonyWrench()
                        || held.getItem() == HexieBridges.worldRegistry().editablePanelItemInit().coloredBrush()));
        if (!isEditTool) return;

        var picked = CreatePanelInteractionRay.pick(player);
        if (picked == null) return;
        AbstractContraptionEntity carrier = picked.carrier();
        Contraption contraption = carrier.getContraption();
        if (contraption == null) return;

        BlockPos localPos = picked.hit().getBlockPos().immutable();
        StructureBlockInfo info = contraption.getBlocks().get(localPos);
        if (info == null || info.state() == null) return;

        var blockKey = BuiltInRegistries.BLOCK.getKey(info.state().getBlock());
        boolean isPanel = CreateFreePaintApplyC2SPacket.FREE_PAINT_BLOCK_ID.equals(blockKey);
        boolean isRoof = CreateFreePaintRoofApplyC2SPacket.FREE_PAINT_ROOF_BLOCK_ID.equals(blockKey);
        boolean isOmni = CreateFreePaintOmniApplyC2SPacket.FREE_PAINT_OMNI_BLOCK_ID.equals(blockKey);
        if (!isPanel && !isRoof && !isOmni) return;

        var client = HexieBridges.Client.freePaintClient();
        if (client == null) return;

        event.setCanceled(true);
        event.setSwingHand(true);

        var clientBe = contraption.getBlockEntityClientSide(localPos);
        if (isOmni) {
            FreePaintOmniConfig initialOmni = (clientBe instanceof FreePaintOmniBlockEntityView view)
                    ? view.config()
                    : FreePaintOmniConfig.readNbt(info.nbt());
            if (isBrush && player.isShiftKeyDown()) {
                FreePaintOmniConfig active = client.activeOmniStampConfig();
                if (active != null && !active.equals(FreePaintOmniConfig.DEFAULT)) {
                    sendOmniApply(carrier, localPos, active);
                    player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                } else {
                    client.setActiveOmniStampConfig(initialOmni);
                    player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                }
                return;
            }
            client.openCustomOmniEditor(
                    initialOmni,
                    Component.translatable("gui.hexie.free_paint.contraption_suffix").getString(),
                    updated -> sendOmniApply(carrier, localPos, updated));
            return;
        }
        if (isRoof) {
            FreePaintRoofConfig initialRoof = (clientBe instanceof FreePaintRoofBlockEntityView view)
                    ? view.config()
                    : FreePaintRoofConfig.readNbt(info.nbt());
            if (isBrush && player.isShiftKeyDown()) {
                FreePaintRoofConfig active = client.activeRoofStampConfig();
                if (active != null && (active.hasAnyTexture()
                        || active.wallHeight() != FreePaintRoofConfig.DEFAULT_WALL_HEIGHT
                        || active.verticalOffset() != 0)) {
                    sendRoofApply(carrier, localPos, active);
                    player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                } else {
                    client.setActiveRoofStampConfig(initialRoof);
                    player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                }
                return;
            }
            client.openCustomRoofEditor(
                    initialRoof,
                    Component.translatable("gui.hexie.free_paint.contraption_suffix").getString(),
                    updated -> sendRoofApply(carrier, localPos, updated));
            return;
        }

        FreePaintConfig initial = (clientBe instanceof FreePaintPanelBlockEntityView view)
                ? view.config()
                : FreePaintConfig.readNbt(info.nbt());

        if (isBrush && player.isShiftKeyDown()) {
            FreePaintConfig active = client.activeStampConfig();
            if (active != null && active.hasAnyTexture()) {
                sendApply(carrier, localPos, active);
                player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
            } else {
                client.setActiveStampConfig(initial);
                player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
            }
            return;
        }

        client.openCustomEditor(
                initial,
                Component.translatable("gui.hexie.free_paint.contraption_suffix").getString(),
                updated -> sendApply(carrier, localPos, updated));
    }

    private static void sendApply(AbstractContraptionEntity carrier, BlockPos localPos, FreePaintConfig cfg) {
        var client = HexieBridges.Client.freePaintClient();
        java.util.Map<String, byte[]> blobs = new java.util.LinkedHashMap<>();
        if (client != null) {
            for (String h : cfg.allReferencedHashes()) {
                if (!client.serverKnowsHash(h)) {
                    byte[] data = client.getCachedBlob(h);
                    if (data != null && data.length > 0) blobs.put(h, data);
                }
            }
        }
        PacketDistributor.sendToServer(new CreateFreePaintApplyC2SPacket(
                carrier.getId(), carrier.getUUID(), localPos, cfg, blobs));
    }

    private static void sendRoofApply(AbstractContraptionEntity carrier, BlockPos localPos, FreePaintRoofConfig cfg) {
        var client = HexieBridges.Client.freePaintClient();
        java.util.Map<String, byte[]> blobs = new java.util.LinkedHashMap<>();
        if (client != null) {
            for (String h : cfg.allReferencedHashes()) {
                if (!client.serverKnowsHash(h)) {
                    byte[] data = client.getCachedBlob(h);
                    if (data != null && data.length > 0) blobs.put(h, data);
                }
            }
        }
        PacketDistributor.sendToServer(new CreateFreePaintRoofApplyC2SPacket(
                carrier.getId(), carrier.getUUID(), localPos, cfg, blobs));
    }

    private static void sendOmniApply(AbstractContraptionEntity carrier, BlockPos localPos, FreePaintOmniConfig cfg) {
        var client = HexieBridges.Client.freePaintClient();
        java.util.Map<String, byte[]> blobs = new java.util.LinkedHashMap<>();
        if (client != null) {
            for (String h : cfg.allReferencedHashes()) {
                if (!client.serverKnowsHash(h)) {
                    byte[] data = client.getCachedBlob(h);
                    if (data != null && data.length > 0) blobs.put(h, data);
                }
            }
        }
        PacketDistributor.sendToServer(new CreateFreePaintOmniApplyC2SPacket(
                carrier.getId(), carrier.getUUID(), localPos, cfg, blobs));
    }
}
