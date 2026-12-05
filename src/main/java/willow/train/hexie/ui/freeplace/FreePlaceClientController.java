package willow.train.hexie.ui.freeplace;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.freeplace.FreePlaceClientBridge;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceSurface;

/**
 * Client-side controller implementing {@link FreePlaceClientBridge}:
 * handles fixed-model placement, live editor opening, facing-based initial yaw,
 * and Ctrl 16x16 fine-grid placement & preview.
 */
public final class FreePlaceClientController implements FreePlaceClientBridge {
    private static final FreePlaceClientController INSTANCE = new FreePlaceClientController();

    private FreePlaceClientController() {}

    public static void install() {
        HexieBridges.Client.registerFreePlaceClient(INSTANCE);
    }

    @Override
    public void openEditScreen(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        FreePlaceConfig initial = FreePlaceConfig.DEFAULT;
        if (mc.level.getBlockEntity(pos) instanceof FreePlaceBlockEntityView view) {
            initial = view.config();
        }
        mc.setScreen(new FreePlaceEditScreen(pos, initial));
    }

    @Override
    public boolean handlePlaceBlock(BlockPos clickedPos, Direction clickedFace, Vec3 hitLocation, InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        ItemStack stack = mc.player.getItemInHand(hand);
        if (!isFreePlaceItem(stack)) return false;

        PlacementPreview preview = computePreview(mc, stack, clickedPos, clickedFace, hitLocation);
        if (preview == null) return false;
        HexieBridges.sync().sendFreePlacePlace(preview.placePos(), hand, preview.config());
        return true;
    }

    @Override
    public boolean handlePlaceAir(InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        ItemStack stack = mc.player.getItemInHand(hand);
        if (!isFreePlaceItem(stack)) return false;
        var overhang = findOverhangingRoofHit(mc);
        if (overhang == null) return false;
        PlacementPreview preview = computePreview(mc, stack, overhang.getBlockPos(), overhang.getDirection(), overhang.getLocation());
        if (preview == null) return false;
        HexieBridges.sync().sendFreePlacePlace(preview.placePos(), hand, preview.config());
        return true;
    }

    @Override
    public PlacementPreview activePreview() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.level == null || mc.player == null) return null;
        ItemStack held = heldFreePlaceStack(mc.player);
        if (held.isEmpty()) return null;
        if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) {
            // Also check overhanging roof VoxelShapes (e.g. FreePaintRoof center AC deck extending into air cell)
            var overhang = findOverhangingRoofHit(mc);
            if (overhang == null) return null;
            return computePreview(mc, held, overhang.getBlockPos(), overhang.getDirection(), overhang.getLocation());
        }
        BlockPos clickedPos = bhr.getBlockPos();
        // When aiming at an already-placed Free Place block without sneaking, right-click edits instead of placing.
        if (!mc.player.isShiftKeyDown() && mc.level.getBlockEntity(clickedPos) instanceof FreePlaceBlockEntityView) {
            return null;
        }
        return computePreview(mc, held, clickedPos, bhr.getDirection(), bhr.getLocation());
    }

    /** Ray-tests nearby overhanging FreePaintRoof collision shapes so FreePlace AC units snap onto the center deck. */
    private static BlockHitResult findOverhangingRoofHit(Minecraft mc) {
        if (mc.level == null || mc.player == null) return null;
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        Vec3 eye = mc.player.getEyePosition(partial);
        Vec3 end = eye.add(mc.player.getViewVector(partial).scale(mc.player.blockInteractionRange()));
        BlockPos base = BlockPos.containing(eye);
        int r = (int) Math.ceil(mc.player.blockInteractionRange()) + 1;
        var roofBlock = HexieBridges.worldRegistry().blockInit().freePaintRoof();
        var ctx = CollisionContext.of(mc.player);
        BlockHitResult best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos p = base.offset(dx, dy, dz);
                    var st = mc.level.getBlockState(p);
                    if (!st.is(roofBlock)) continue;
                    var shape = st.getCollisionShape(mc.level, p, ctx);
                    if (shape.isEmpty()) continue;
                    var hit = shape.clip(eye, end, p);
                    if (hit != null) {
                        double d2 = hit.getLocation().distanceToSqr(eye);
                        if (d2 < bestDistSq) {
                            bestDistSq = d2;
                            best = hit;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static PlacementPreview computePreview(Minecraft mc, ItemStack stack, BlockPos clickedPos,
                                                   Direction fallbackFace, Vec3 hitLocation) {
        if (mc.level == null || mc.player == null) return null;
        var targetState = mc.level.getBlockState(clickedPos);
        var ctx = CollisionContext.of(mc.player);
        var collision = targetState.getCollisionShape(mc.level, clickedPos, ctx);
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        Vec3 eye = mc.player.getEyePosition(partial);
        Vec3 delta = hitLocation.subtract(eye);
        Vec3 dir = delta.lengthSqr() > 1e-10 ? delta.normalize() : mc.player.getViewVector(partial);
        // Follow the actual selection ray, including the sub-tick hit used by the preview.
        Vec3 end = eye.add(dir.scale(mc.player.blockInteractionRange() + 1e-3));
        var activeShape = collision;
        var activeHit = collision.isEmpty() ? null : collision.clip(eye, end, clickedPos);
        if (activeHit == null) {
            var outline = targetState.getShape(mc.level, clickedPos, ctx);
            if (!outline.isEmpty()) {
                activeShape = outline;
                activeHit = outline.clip(eye, end, clickedPos);
            }
        }
        if (activeHit == null && fallbackFace != null) {
            if (activeShape.isEmpty()) activeShape = targetState.getShape(mc.level, clickedPos, ctx);
            if (!activeShape.isEmpty()) {
                activeHit = new BlockHitResult(hitLocation, fallbackFace, clickedPos, false);
            }
        }
        if (activeHit == null) return null;
        var surface = FreePlaceSurface.find(activeShape, clickedPos, activeHit);
        if (surface == null) return null;
        Direction clickedFace = surface.face();
        BlockPos placePos = targetState.canBeReplaced()
                ? clickedPos.immutable()
                : clickedPos.relative(clickedFace).immutable();
        if (!mc.level.getBlockState(placePos).canBeReplaced()) return null;

        String modelId = FreePlaceConfig.readItemModelId(stack);
        float yaw = FreePlaceConfig.initialYawForPlacement(clickedFace, mc.player.getDirection());

        boolean gridSnap = Screen.hasControlDown();
        Vec3 offset = surface.offset(placePos, gridSnap);
        if (Math.abs(offset.x) > FreePlaceConfig.MAX_OFFSET || Math.abs(offset.y) > FreePlaceConfig.MAX_OFFSET
                || Math.abs(offset.z) > FreePlaceConfig.MAX_OFFSET) return null;
        var grid = surface.project(clickedPos, surface.placementPoint(gridSnap));
        int su = (int) Math.round((grid.u() + .5) * 16);
        int sv = (int) Math.round((grid.v() + .5) * 16);
        FreePlaceConfig config = new FreePlaceConfig(modelId, yaw, 0f, 0f,
                (float) offset.x, (float) offset.y, (float) offset.z);
        return new PlacementPreview(clickedPos.immutable(), clickedFace, placePos, config, gridSnap, su, sv, surface);
    }

    private static ItemStack heldFreePlaceStack(Player player) {
        if (isFreePlaceItem(player.getMainHandItem())) return player.getMainHandItem();
        if (isFreePlaceItem(player.getOffhandItem())) return player.getOffhandItem();
        return ItemStack.EMPTY;
    }

    private static boolean isFreePlaceItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return FreePlaceBlockType.fromItem(stack) != null;
    }
}
