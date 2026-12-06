package willow.train.hexie.render.rendererbridge;

import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.core.sticker.StickerEntry;

/**
 * Built-in §5.6 RenderBridge facade for HeXie's embedded rendering engine (Rule A5 boundary).
 * All renderer source code lives directly inside HEXIE-v2 (renderer/java) and is always active on the client.
 */
public final class HexieRendererBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie/Renderer");
    private static boolean installed;

    private HexieRendererBridge() {}

    public static boolean isLoaded() {
        return true;
    }

    public static void install(IEventBus modBus) {
        if (installed) return;
        installed = true;
        HexieRendererAdapter.install(modBus);
        LOGGER.info("HeXie built-in rendering engine initialized (multi-light + Sodium/Iris/Sable adapters)");
    }

    public static void registerShellModel(String modelKey, BakedModel model, BlockState state) {
        HexieRendererAdapter.registerShellModel(modelKey, model, state);
    }

    public static void publishShellSection(ClientLevel level, String familyId, BlockPos sectionPos,
                                           Map<BlockPos, String> ownersInSection, List<StickerEntry> windowsInSection) {
        HexieRendererAdapter.publishShellSection(level, familyId, sectionPos, ownersInSection, windowsInSection);
    }

    public static void clearShellFamily(String familyId) {
        HexieRendererAdapter.clearShellFamily(familyId);
    }

    public static void publishChunkStickers(Level level, int chunkX, int chunkZ, List<StickerEntry> entries) {
        HexieRendererAdapter.publishChunkStickers(level, chunkX, chunkZ, entries);
    }

    public static void onLevelUnload() {
        HexieRendererAdapter.onLevelUnload();
    }

    public static void markFastSkipWorldBe(Object be) {
        dev.hexie.renderer.mc.ClientRenderState.markFastSkipWorldBe(be);
    }

    public static boolean handleLacqueredBoardRender(
            willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView sign) {
        return HexieRendererAdapter.handleLacqueredBoardRender(sign);
    }

    public static boolean handleFreePlaceRender(
            willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView view) {
        return HexieRendererAdapter.handleFreePlaceRender(view);
    }

    public static boolean handleFreePaintRender(
            willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView view) {
        return HexieRendererAdapter.handleFreePaintRender(view);
    }

    public static boolean handleFreePaintRoofRender(
            willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView view) {
        return HexieRendererAdapter.handleFreePaintRoofRender(view);
    }

    public static boolean handleFreePaintOmniRender(
            willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView view) {
        return HexieRendererAdapter.handleFreePaintOmniRender(view);
    }

    public static void evictBakedPaintHash(String hash) {
        HexieRendererAdapter.evictBakedPaintHash(hash);
    }

    public static boolean handleModelWorkbenchRender(
            willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView view) {
        return HexieRendererAdapter.handleModelWorkbenchRender(view);
    }

    public static void ensureModelWorkbenchTracked(net.minecraft.core.BlockPos pos) {
        HexieRendererAdapter.ensureModelWorkbenchTracked(pos);
    }

    public static boolean handleDoorRender(
            willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView view) {
        return HexieRendererAdapter.handleDoorRender(view);
    }

    public static boolean isDoorPipelineActive() {
        return HexieRendererAdapter.isDoorPipelineActive();
    }

    public static boolean handleWorldBogeyVisual(net.minecraft.core.Vec3i renderOrigin, com.mojang.blaze3d.vertex.PoseStack poseStack) {
        return HexieRendererAdapter.handleWorldBogeyVisual(renderOrigin, poseStack);
    }

    public static boolean handleWorldBogeyRender(com.simibubi.create.content.trains.bogey.AbstractBogeyBlockEntity bogey) {
        return HexieRendererAdapter.handleWorldBogeyRender(bogey);
    }

    public static boolean handleHeadBogeyRender(willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView head) {
        return HexieRendererAdapter.handleHeadBogeyRender(head);
    }

    public static boolean isHeadBolsterManaged(willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView head) {
        return HexieRendererAdapter.isHeadBolsterManaged(head);
    }

    public static boolean handlePanelMarkingRender(willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView entity) {
        return HexieRendererAdapter.handlePanelMarkingRender(entity);
    }

    public static boolean shouldSkipWorldPanel(willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView entity) {
        return HexieRendererAdapter.shouldSkipWorldPanel(entity);
    }

    public static boolean isPanelGlassManaged(net.minecraft.world.level.block.entity.BlockEntity be) {
        return HexieRendererAdapter.isPanelGlassManaged(be);
    }

    public static boolean handleHeadNumberRender(willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView head) {
        return HexieRendererAdapter.handleHeadNumberRender(head);
    }

    public static boolean handleWorldCouplerRender(willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView coupler) {
        return HexieRendererAdapter.handleWorldCouplerRender(coupler);
    }

    public static boolean shouldSkipWorldCoupler(willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView coupler) {
        return HexieRendererAdapter.shouldSkipWorldCoupler(coupler);
    }

    public static boolean handleWorldConsoleRender(willow.train.hexie.bridge.world.BlockEntityViews.DrivingConsoleEntityView cab) {
        return HexieRendererAdapter.handleWorldConsoleRender(cab);
    }

    public static boolean shouldSkipWorldConsole(willow.train.hexie.bridge.world.BlockEntityViews.DrivingConsoleEntityView cab) {
        return HexieRendererAdapter.shouldSkipWorldConsole(cab);
    }

    public static boolean isContraptionDoorManaged(net.minecraft.world.level.block.entity.BlockEntity be) {
        return HexieRendererAdapter.isContraptionDoorManaged(be);
    }

    public static boolean isContraptionBoardManaged(net.minecraft.world.level.block.entity.BlockEntity be) {
        return HexieRendererAdapter.isContraptionBoardManaged(be);
    }

    public static boolean isIrisShadowPass() {
        return HexieRendererAdapter.isIrisShadowPass();
    }

    public static boolean isContraptionFreePlaceManaged(net.minecraft.world.level.block.entity.BlockEntity be) {
        return HexieRendererAdapter.isContraptionFreePlaceManaged(be);
    }

    public static boolean isContraptionBogeyManaged(com.simibubi.create.content.trains.entity.CarriageContraptionEntity entity,
                                                    com.simibubi.create.content.trains.entity.CarriageBogey bogey) {
        return HexieRendererAdapter.isContraptionBogeyManaged(entity, bogey);
    }

    public static boolean isSnapshotBogeyManaged(com.simibubi.create.content.trains.entity.CarriageContraptionEntity entity,
                                                 int bogeyIndex) {
        return HexieRendererAdapter.isSnapshotBogeyManaged(entity, bogeyIndex);
    }

    public static void onSignResourcesReloaded() {
        HexieRendererAdapter.onSignResourcesReloaded();
    }
}
