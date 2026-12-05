package willow.train.hexie.render.carriage;

import dev.engine_room.flywheel.api.instance.Instance;
import dev.engine_room.flywheel.api.visual.BlockEntityVisual;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.world.level.block.entity.BlockEntity;
import willow.train.hexie.bridge.render.CarriageRenderBridge.CarriageBlockVisualView;

/** A moving part owned by one live Create carriage visual. */
public abstract class CarriageBlockVisual<T extends BlockEntity> implements BlockEntityVisual<T>, CarriageBlockVisualView {
    private static final ConcurrentHashMap<BlockEntity, CarriageBlockVisual<?>> ACTIVE = new ConcurrentHashMap<>();
    protected final T blockEntity;

    protected CarriageBlockVisual(T blockEntity) {
        this.blockEntity = blockEntity;
    }

    public final void attach() {
        ACTIVE.put(blockEntity, this);
    }

    public static boolean ownsParts(BlockEntity blockEntity) {
        return !ACTIVE.isEmpty() && ACTIVE.containsKey(blockEntity);
    }

    public static boolean replacesRenderer(BlockEntity blockEntity) {
        if (ACTIVE.isEmpty()) return false;
        var visual = ACTIVE.get(blockEntity);
        return visual != null && visual.rendersEntireBlock();
    }

    private static float contraptionDistSq(BlockEntity be, com.mojang.blaze3d.vertex.PoseStack outerPose) {
        if (outerPose == null) return -1f;
        var m = outerPose.last().pose();
        var bp = be.getBlockPos();
        float bx = bp.getX(), by = bp.getY(), bz = bp.getZ();
        float wx = m.m00() * bx + m.m10() * by + m.m20() * bz + m.m30();
        float wy = m.m01() * bx + m.m11() * by + m.m21() * bz + m.m31();
        float wz = m.m02() * bx + m.m12() * by + m.m22() * bz + m.m32();
        return wx * wx + wy * wy + wz * wz;
    }

    /**
     * Fast pre-check invoked BEFORE Create's {@code BlockEntityRenderHelper} calls {@code LevelRenderer.getLightColor}
     * (x2) and {@code BlockEntityRenderer.render}: skips HeXieRenderer-owned blocks, empty marking panels, shadow-pass
     * text/DMI screens, and unreadable distant screens/labels in O(1) with zero allocations.
     */
    public static boolean shouldSkipContraptionBlockEntity(BlockEntity be, com.mojang.blaze3d.vertex.PoseStack outerPose) {
        if (be == null) return true;
        // Check HeXie GPU-managed / text / panel types FIRST (avoids ConcurrentHashMap.get on ACTIVE for 95% of BEs!)
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView part) {
            if (!part.hasVisualOverlay()) return true;
            if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass()) return true;
            float distSq = contraptionDistSq(be, outerPose);
            return distSq >= 0f && distSq > 72f * 72f;
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView door) {
            if (!door.isLowerSide(be.getBlockState())) return true;
            if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.isContraptionDoorManaged(be)) return true;
            return replacesRenderer(be);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.isContraptionBoardManaged(be);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.isContraptionFreePlaceManaged(be);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.PassengerPanelEntityView) {
            if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass()) return true;
            float distSq = contraptionDistSq(be, outerPose);
            return distSq >= 0f && distSq > 48f * 48f;
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView head) {
            if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.isHeadBolsterManaged(head)) {
                if (head.number().isBlank() || willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass()) {
                    return true;
                }
                float distSq = contraptionDistSq(be, outerPose);
                if (distSq >= 0f && distSq > 80f * 80f) return true;
            }
            return false;
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.DrivingConsoleEntityView) {
            if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass()) return true;
            float distSq = contraptionDistSq(be, outerPose);
            float maxDist = ownsParts(be) ? 28f : 48f;
            if (distSq >= 0f && distSq > maxDist * maxDist) return true;
            return false;
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView) {
            var state = be.getBlockState();
            if (state.getBlock() instanceof willow.train.hexie.bridge.world.CouplerBlockBridge.CouplerBlockView hook
                    && hook.assembled(state)) {
                // Assembled train couplers are rendered by SnapshotCouplerVisual / SnapshotCouplerRenderer.
                return true;
            }
            return false;
        }
        return replacesRenderer(be);
    }

    /**
     * Returns {@code true} for contraption BlockEntities that NEVER require vanilla CPU BER rendering for the
     * lifetime of an assembled carriage (empty marking panels, upper door halves, HeXie-owned doors, bogeys, assembled couplers).
     */
    public static boolean isPermanentlySkippedContraptionBe(BlockEntity be) {
        if (be == null) return true;
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView part) {
            return !part.hasVisualOverlay();
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView door) {
            if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.isDoorPipelineActive()) {
                return true;
            }
            return !door.isLowerSide(be.getBlockState());
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView) {
            var state = be.getBlockState();
            return state.getBlock() instanceof willow.train.hexie.bridge.world.CouplerBlockBridge.CouplerBlockView hook
                    && hook.assembled(state);
        }
        if (be instanceof com.simibubi.create.content.trains.bogey.AbstractBogeyBlockEntity) {
            return true;
        }
        return false;
    }

    /**
     * Fast O(1) pre-filter for world-placed BlockEntities invoked BEFORE {@code BlockEntityType.isValid()}
     * ({@code RegularImmutableSet.contains}): skips empty carriage panel BEs and HeXieRenderer-managed doors/free-place BEs.
     */
    public static boolean shouldSkipWorldBlockEntity(BlockEntity be) {
        if (be == null) return true;
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView part) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.shouldSkipWorldPanel(part);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView door) {
            if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.handleDoorRender(door)) return true;
            return !door.isLowerSide(be.getBlockState());
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView coupler) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.shouldSkipWorldCoupler(coupler);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.DrivingConsoleEntityView console) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.shouldSkipWorldConsole(console);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView freePlace) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.handleFreePlaceRender(freePlace);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView board) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.handleLacqueredBoardRender(board);
        }
        if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView head) {
            return willow.train.hexie.render.rendererbridge.HexieRendererBridge.isHeadBolsterManaged(head)
                    && willow.train.hexie.render.rendererbridge.HexieRendererBridge.handleHeadNumberRender(head);
        }
        if (CREATE_LOADED && be instanceof com.simibubi.create.content.trains.bogey.AbstractBogeyBlockEntity) {
            // When Flywheel visualization is active, Create's BogeyBlockEntityRenderer skips world bogeys anyway;
            // skipping at SodiumWorldRenderer.renderBlockEntity HEAD avoids PoseStack push/pop & BlockEntityType.isValid!
            if (dev.engine_room.flywheel.api.visualization.VisualizationManager.supportsVisualization(be.getLevel())) {
                willow.train.hexie.render.rendererbridge.HexieRendererBridge.markFastSkipWorldBe(be);
                return true;
            }
            return false;
        }
        return false;
    }

    private static final boolean CREATE_LOADED = net.neoforged.fml.ModList.get().isLoaded("create");

    protected boolean rendersEntireBlock() { return true; }
    @Override public void update(float partialTick) {}
    @Override public void collectCrumblingInstances(Consumer<Instance> consumer) {}

    @Override public final void delete() {
        ACTIVE.remove(blockEntity, this);
        deleteInstances();
    }

    protected abstract void deleteInstances();
}
