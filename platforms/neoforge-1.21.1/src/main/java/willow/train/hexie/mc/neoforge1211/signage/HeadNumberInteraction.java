package willow.train.hexie.mc.neoforge1211.signage;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignageToolService;
import willow.train.hexie.signage.SignageToolService.SignageEditorKind;
import willow.train.hexie.signage.SignageToolService.SignageTool;

/**
 * Thin MC world-picking and editor-opening shim for CRH2A and SS7D head number plates.
 * Shells are rendered above floor cells where normal block picking cannot hit their upper skin.
 *
 * <p>Delegates shell/plate ray-picking to {@code :core} {@link PackHeadGeometryCatalog}, strictly
 * enforces {@link ColoredBrushItem}-only authorization via {@link SignageToolService#canOpenEditor}
 * (ZERO bare-hand or White Brush editing), and opens container-validated {@link HeadNumberMenu} /
 * {@link SS7DNumberMenu} without importing Z11 pack classes.
 */
public final class HeadNumberInteraction {
    private HeadNumberInteraction() {}

    /** Returns a {@link ColoredBrushItem.HeadNumberHook} delegating directly to this shim. */
    public static ColoredBrushItem.HeadNumberHook asBrushHook() {
        return new ColoredBrushItem.HeadNumberHook() {
            @Override
            public BlockPos pick(Level level, Player player) {
                return HeadNumberInteraction.pick(level, player);
            }

            @Override
            public BlockPos owner(Level level, BlockPos pos) {
                return HeadNumberInteraction.owner(level, pos);
            }

            @Override
            public InteractionResult open(Level level, Player player, BlockPos root) {
                return HeadNumberInteraction.open(level, player, root);
            }
        };
    }

    /** Resolves a CRH2A or SS7D head block or one of its occupied floor/member cells to its root cell. */
    public static BlockPos owner(Level level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (isSupportedHead(state)) return pos.immutable();

        PartStructures.Root resolved = PartStructures.resolve(level, pos);
        if (resolved != null && isSupportedHead(resolved.state())) {
            return resolved.pos().immutable();
        }
        if (state.getBlock() instanceof PartStructure part && part.isPartMember()) {
            BlockPos root = part.partRoot(level, pos, state);
            if (root != null && level.hasChunkAt(root) && isSupportedHead(level.getBlockState(root))) {
                return root.immutable();
            }
        }
        return null;
    }

    /** Ray-picks the nearest visible CRH2A nose shell or SS7D number plate within player reach. */
    public static BlockPos pick(Level level, Player player) {
        if (level == null || player == null || level != player.level()) return null;
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        end = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
                .getLocation();

        AABB range = new AABB(eye, end).inflate(2.5, 0.5, 2.5);
        Set<BlockPos> roots = new HashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(
                (int) Math.floor(range.minX), (int) Math.floor(range.minY) - 4, (int) Math.floor(range.minZ),
                (int) Math.floor(range.maxX), (int) Math.floor(range.maxY), (int) Math.floor(range.maxZ))) {
            if (!level.hasChunkAt(pos)) continue;
            BlockPos root = owner(level, pos);
            if (root != null) roots.add(root);
        }

        BlockPos nearest = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (BlockPos root : roots) {
            BlockState rs = level.getBlockState(root);
            Direction dir = rs.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? rs.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.NORTH;
            Face facing = NeoForgeLevelBlockSpace.toFace(dir);

            if (HeadNumberMenu.isCrh2aHeadBlock(rs)) {
                for (willow.train.hexie.base.spatial.model.AABB local : PackHeadGeometryCatalog.playerShellBoxes(
                        PackHeadGeometryCatalog.HeadShellKind.CRH2A_HEAD, facing)) {
                    Optional<Vec3> hit = PanelAttachmentHit.toMcAabb(local).move(root).clip(eye, end);
                    if (hit.isPresent()) {
                        double d2 = hit.get().distanceToSqr(eye);
                        if (d2 < bestDistSq) {
                            bestDistSq = d2;
                            nearest = root;
                        }
                    }
                }
                continue;
            }
            if (SS7DNumberMenu.isSs7dHeadBlock(rs)) {
                boolean sidePlates = readSs7dHead(level, level.getBlockEntity(root))
                        .map(HeadCellData.Ss7dHead::hasSidePlates)
                        .orElse(true);
                Vec localFrom = new Vec(eye.x - root.getX(), eye.y - root.getY(), eye.z - root.getZ());
                Vec localTo = new Vec(end.x - root.getX(), end.y - root.getY(), end.z - root.getZ());
                Optional<PackHeadGeometryCatalog.RayHit> hit =
                        PackHeadGeometryCatalog.pickSs7dHead(facing, sidePlates, localFrom, localTo);
                if (hit.isPresent()
                        && PackHeadGeometryCatalog.TAG_NUMBER_PLATE.equals(hit.get().partTag())
                        && hit.get().distanceSq() < bestDistSq) {
                    bestDistSq = hit.get().distanceSq();
                    nearest = root;
                }
            }
        }
        return nearest;
    }

    /**
     * Opens the container-validated CRH2A or SS7D head number menu.
     * Strictly requires {@link ColoredBrushItem} (zero bare-hand or White Brush shortcuts).
     */
    public static InteractionResult open(Level level, Player player, BlockPos root) {
        if (player == null) return InteractionResult.PASS;
        InteractionHand brushHand = isColoredBrush(player.getMainHandItem())
                ? InteractionHand.MAIN_HAND
                : (isColoredBrush(player.getOffhandItem()) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        return open(level, player, root, brushHand);
    }

    /** Hand-explicit overload enforcing {@link SignageToolService#canOpenEditor} for CRH2A and SS7D heads. */
    public static InteractionResult open(Level level, Player player, BlockPos root, InteractionHand hand) {
        if (root == null || level == null || player == null || level != player.level() || !level.hasChunkAt(root)) {
            return InteractionResult.PASS;
        }
        BlockState state = level.getBlockState(root);
        boolean isCrh2a = HeadNumberMenu.isCrh2aHeadBlock(state);
        boolean isSs7d = !isCrh2a && SS7DNumberMenu.isSs7dHeadBlock(state);
        if (!isCrh2a && !isSs7d) return InteractionResult.PASS;

        SignageTool activeTool = classifyTool(player.getItemInHand(hand));
        SignageTool otherTool = classifyTool(player.getItemInHand(
                hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND));
        SignageEditorKind editorKind = isCrh2a ? SignageEditorKind.CRH2A_HEAD_NUMBER : SignageEditorKind.SS7D_NUMBER;

        // Tool presence check first so non-brush clicks pass through untouched (zero bare-hand edit).
        boolean hasRequiredBrush = isCrh2a
                ? (activeTool == SignageTool.COLORED_BRUSH
                        || (activeTool != SignageTool.WHITE_BRUSH && otherTool == SignageTool.COLORED_BRUSH))
                : activeTool == SignageTool.COLORED_BRUSH;
        if (!hasRequiredBrush) return InteractionResult.PASS;

        if (!player.mayBuild() || player.isSpectator()) return InteractionResult.FAIL;
        if (!SignageToolService.canOpenEditor(
                editorKind, activeTool, otherTool, player.isShiftKeyDown(),
                false, player.mayBuild(), player.isSpectator(), false)) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (player instanceof ServerPlayer server) {
            BlockEntity be = level.getBlockEntity(root);
            if (be == null && state.getBlock() instanceof EntityBlock entityBlock) {
                be = entityBlock.newBlockEntity(root, state);
                if (be != null) level.setBlockEntity(be);
            }
            if (be == null) return InteractionResult.PASS;
            boolean opened;
            if (isCrh2a) {
                String initial = readCrh2aHead(level, be).map(HeadCellData.Crh2Head::number).orElse("");
                opened = HeadNumberMenu.openStatic(server, be, initial);
            } else {
                SignDataModels.Ss7dNumberPlate plate = readSs7dHead(level, be)
                        .map(SignageToolService::fromHeadCellData)
                        .orElse(SignDataModels.Ss7dNumberPlate.DEFAULT);
                opened = SS7DNumberMenu.openStatic(server, be, plate);
            }
            return opened ? InteractionResult.CONSUME : InteractionResult.FAIL;
        }
        return InteractionResult.CONSUME;
    }

    private static boolean isSupportedHead(BlockState state) {
        return HeadNumberMenu.isCrh2aHeadBlock(state) || SS7DNumberMenu.isSs7dHeadBlock(state);
    }

    private static boolean isColoredBrush(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.getItem() instanceof ColoredBrushItem
                || SignageTool.fromItemId(PanelConversion.itemId(stack)) == SignageTool.COLORED_BRUSH;
    }

    private static SignageTool classifyTool(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return SignageTool.EMPTY_HAND;
        if (stack.getItem() instanceof ColoredBrushItem) return SignageTool.COLORED_BRUSH;
        if (stack.getItem() instanceof BrushItem) return SignageTool.WHITE_BRUSH;
        return SignageTool.fromItemId(PanelConversion.itemId(stack));
    }

    private static Optional<HeadCellData.Crh2Head> readCrh2aHead(Level level, BlockEntity be) {
        if (be == null) return Optional.empty();
        return BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess())
                .filter(HeadCellData.Crh2Head.class::isInstance)
                .map(HeadCellData.Crh2Head.class::cast);
    }

    private static Optional<HeadCellData.Ss7dHead> readSs7dHead(Level level, BlockEntity be) {
        if (be == null) return Optional.empty();
        return BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess())
                .filter(HeadCellData.Ss7dHead.class::isInstance)
                .map(HeadCellData.Ss7dHead.class::cast);
    }
}
