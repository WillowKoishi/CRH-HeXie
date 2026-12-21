package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.mc.neoforge1211.custom.CustomClientHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.client.FreePaintEntranceAnimator.WorldAnchor;

/** A brush uses the same selection and sample/stamp rules in the world and on assembled trains. */
final class FreePaintBrush<C extends PaintConfig> {
    @FunctionalInterface
    private interface Studio<C> {
        Screen create(C config, WorldAnchor anchor, boolean acOpen, Consumer<C> apply);
    }

    @FunctionalInterface
    private interface CarriageApply<C> {
        void send(UUID carriage, Cell cell, C config, Map<String, byte[]> blobs);
    }

    private static final FreePaintBrush<PanelConfig> PANEL = new FreePaintBrush<>(
            FreePaintPanelBlockEntity.class,
            CustomClientAssetCache::activeBrushPanelConfig, CustomClientAssetCache::setActiveBrushPanelConfig,
            CustomNetworkHandlers::sendPaintPanelApply, CustomNetworkHandlers::sendCarriagePaintPanelApply,
            (cfg, anchor, ignored, apply) -> new FreePaintStudioScreen(cfg, anchor, apply));
    private static final FreePaintBrush<RoofConfig> ROOF = new FreePaintBrush<>(
            FreePaintRoofBlockEntity.class,
            CustomClientAssetCache::activeBrushRoofConfig, CustomClientAssetCache::setActiveBrushRoofConfig,
            CustomNetworkHandlers::sendPaintRoofApply, CustomNetworkHandlers::sendCarriagePaintRoofApply,
            FreePaintRoofStudioScreen::new);
    private static final FreePaintBrush<OmniConfig> OMNI = new FreePaintBrush<>(
            FreePaintOmniBlockEntity.class,
            CustomClientAssetCache::activeBrushOmniConfig, CustomClientAssetCache::setActiveBrushOmniConfig,
            CustomNetworkHandlers::sendPaintOmniApply, CustomNetworkHandlers::sendCarriagePaintOmniApply,
            (cfg, anchor, ignored, apply) -> new FreePaintOmniStudioScreen(cfg, anchor, apply));

    private final Class<? extends FreePaintBlockEntity<C>> blockType;
    private final Supplier<C> active;
    private final Consumer<C> select;
    private final BiConsumer<BlockPos, C> worldApply;
    private final CarriageApply<C> carriageApply;
    private final Studio<C> studio;

    private FreePaintBrush(Class<? extends FreePaintBlockEntity<C>> blockType,
                           Supplier<C> active, Consumer<C> select, BiConsumer<BlockPos, C> worldApply,
                           CarriageApply<C> carriageApply, Studio<C> studio) {
        this.blockType = blockType;
        this.active = active;
        this.select = select;
        this.worldApply = worldApply;
        this.carriageApply = carriageApply;
        this.studio = studio;
    }

    static void install() {
        CustomClientHooks.setPaintHooks(PANEL::editBlock, ROOF::editBlock,
                () -> PANEL.editBrush(WorldAnchor.captureFromHit()),
                (level, pos, roof, sample) -> (roof ? ROOF : PANEL).useOnBlock(level, pos, sample));
        CustomClientHooks.setPaintExtraHooks(() -> ROOF.editBrush(WorldAnchor.NONE),
                PANEL::editCarriage, ROOF::editCarriage);
        CustomClientHooks.setPaintOmniHooks(OMNI::editBlock, () -> OMNI.editBrush(WorldAnchor.NONE),
                OMNI::useOnBlock, OMNI::editCarriage);
    }

    private C read(Level level, BlockPos pos) {
        var entity = level == null ? null : level.getBlockEntity(pos);
        return blockType.isInstance(entity) ? blockType.cast(entity).config() : null;
    }

    private void editBrush(WorldAnchor anchor) {
        Minecraft.getInstance().setScreen(studio.create(active.get(), anchor, false, select));
    }

    private void editBlock(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        C config = read(mc.level, pos);
        boolean acOpen = this == ROOF && mc.level != null
                && mc.level.getBlockState(pos).getOptionalValue(FreePaintRoofBlock.OPEN).orElse(false);
        mc.setScreen(studio.create(config == null ? active.get() : config, WorldAnchor.captureFromBlock(pos),
                acOpen, select.andThen(cfg -> worldApply.accept(pos, cfg))));
    }

    private void useOnBlock(Level level, BlockPos pos, boolean sample) {
        use(sample, () -> read(level, pos), config -> worldApply.accept(pos, config));
    }

    private void editCarriage(UUID id, Cell cell, C initial, boolean shift) {
        editCarriage(id, cell, initial, false, shift);
    }

    private void editCarriage(UUID id, Cell cell, C initial, boolean acOpen, boolean shift) {
        Consumer<C> send = cfg -> carriageApply.send(id, cell, cfg,
                CustomClientAssetCache.collectMissingBlobsForUpload(cfg.allReferencedHashes()));
        if (shift) {
            use(false, () -> initial, send);
        } else {
            Minecraft.getInstance().setScreen(studio.create(initial, WorldAnchor.captureFromHit(),
                    acOpen, select.andThen(send)));
        }
    }

    private void use(boolean sample, Supplier<C> source, Consumer<C> stamp) {
        C config = active.get();
        boolean apply = !sample && canStamp(config);
        if (apply) {
            stamp.accept(config);
        } else {
            C picked = source.get();
            if (picked == null) return;
            select.accept(picked);
        }
        var player = Minecraft.getInstance().player;
        if (player != null) {
            String key = apply ? "message.hexie.free_paint.stamped" : "message.hexie.free_paint.sampled";
            player.displayClientMessage(Component.translatable(key), true);
        }
    }

    static boolean canStamp(PaintConfig config) {
        return switch (config) {
            case null -> false;
            case PanelConfig panel -> panel.hasAnyTexture();
            case RoofConfig roof -> roof.hasAnyTexture() || roof.wallHeight() != RoofConfig.DEFAULT_WALL_HEIGHT
                    || roof.verticalOffset() != RoofConfig.DEFAULT_VERTICAL_OFFSET;
            case OmniConfig box -> box.hasAnyTexture() || box.noCollision()
                    || box.sizeX() != OmniConfig.DEFAULT_SIZE || box.sizeY() != OmniConfig.DEFAULT_SIZE
                    || box.sizeZ() != OmniConfig.DEFAULT_SIZE || box.offsetX() != OmniConfig.DEFAULT_OFFSET
                    || box.offsetY() != OmniConfig.DEFAULT_OFFSET || box.offsetZ() != OmniConfig.DEFAULT_OFFSET;
        };
    }
}
