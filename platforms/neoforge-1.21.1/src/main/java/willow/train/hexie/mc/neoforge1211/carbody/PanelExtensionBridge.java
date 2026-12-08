package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.PanelExtensionService;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Pure-V3 MC 1.21.1 coplanar panel extension bridge calling {@link HexieCore#partCatalog()} and
 * {@link PanelExtensionService} directly (zero Create/Catnip {@code IPlacementHelper} dependency).
 */
public final class PanelExtensionBridge {
    /** Optional hook implemented by multi-block part items (e.g. CRH2/SS7D wide panels). */
    public interface MultiBlockPartItem {
        boolean canFit(BlockPlaceContext context, BlockPos targetRoot, BlockState placed);
        InteractionResult placeAtRoot(BlockPlaceContext context, BlockPos targetRoot, BlockState placed);
    }

    /** Optional post-placement hook (e.g. Z9 FreePaint config inheritance). */
    @FunctionalInterface
    public interface PostPlaceHook {
        void onExtendedPlaced(Level level, BlockPos sourcePos, BlockPos placedPos, ItemStack heldStack);
    }

    private static volatile PostPlaceHook postPlaceHook = (l, s, p, st) -> {};

    private PanelExtensionBridge() {}

    public static void registerPostPlaceHook(PostPlaceHook hook) {
        postPlaceHook = hook != null ? hook : (l, s, p, st) -> {};
    }

    public static PartCatalog.PartDefinition definitionOf(BlockState state) {
        if (state == null || state.isAir()) return PartCatalog.PartDefinition.NONE;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null) return PartCatalog.PartDefinition.NONE;
        PartCatalog.PartDefinition raw = HexieCore.partCatalog().raw(id.toString());
        if (!raw.thinOnly()) return raw;
        var shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (shape.isEmpty() || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return PartCatalog.PartDefinition.NONE;
        }
        AABB b = shape.bounds();
        var coreBox = new willow.train.hexie.base.spatial.model.AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        Face face = NeoForgeLevelBlockSpace.toFace(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        return HexieCore.partCatalog().resolve(id.toString(), coreBox, face);
    }

    public static Direction facingOf(BlockState state) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        if (state.hasProperty(BlockStateProperties.FACING)) {
            return state.getValue(BlockStateProperties.FACING);
        }
        return Direction.NORTH;
    }

    /** Aligns {@code placed} to {@code source} matching legacy {@code TrainPanelPlacement.align} verbatim. */
    public static BlockState align(BlockState placed, BlockState source) {
        boolean srcRev = definitionOf(source.getBlock().defaultBlockState()).reverseFacing();
        boolean dstRev = definitionOf(placed.getBlock().defaultBlockState()).reverseFacing();
        Direction facing = facingOf(source);
        if (srcRev != dstRev) facing = facing.getOpposite();

        if (placed.hasProperty(BlockStateProperties.HORIZONTAL_FACING) && facing.getAxis().isHorizontal()) {
            placed = placed.setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        } else if (placed.hasProperty(BlockStateProperties.FACING)) {
            placed = placed.setValue(BlockStateProperties.FACING, facing);
        }

        boolean hasMirror = source.hasProperty(BlockStateProperties.DOOR_HINGE) || srcRev;
        boolean left = source.hasProperty(BlockStateProperties.DOOR_HINGE)
                ? source.getValue(BlockStateProperties.DOOR_HINGE) == DoorHingeSide.LEFT
                : (srcRev && source.hasProperty(BlockStateProperties.HALF)
                        && source.getValue(BlockStateProperties.HALF) == Half.TOP);

        if (hasMirror && placed.hasProperty(BlockStateProperties.DOOR_HINGE)) {
            placed = placed.setValue(BlockStateProperties.DOOR_HINGE, left ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT);
        }
        if (hasMirror && dstRev && placed.hasProperty(BlockStateProperties.HALF)) {
            placed = placed.setValue(BlockStateProperties.HALF, left ? Half.TOP : Half.BOTTOM);
        }
        if (!srcRev && !dstRev
                && source.hasProperty(BlockStateProperties.OPEN)
                && placed.hasProperty(BlockStateProperties.OPEN)) {
            placed = placed.setValue(BlockStateProperties.OPEN, source.getValue(BlockStateProperties.OPEN));
        }
        return placed;
    }

    /** Returns {@code true} if {@code stack} holds a block supporting coplanar panel/roof extension. */
    public static boolean isExtensible(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) {
            return false;
        }
        return definitionOf(blockItem.getBlock().defaultBlockState()).extension() != PartCatalog.Extension.NONE;
    }

    /** Read-only preview result for coplanar panel/roof assist-extension (used by ghost preview renderer). */
    public record PreviewExtension(BlockPos targetPos, BlockState placedState, BlockPos sourceRoot) {}

    /**
     * Resolves the exact coplanar assist-extension target &amp; aligned {@link BlockState} without mutating the world.
     * Returns {@code null} when the hovered block and held item do not form an eligible coplanar extension.
     */
    public static PreviewExtension resolvePreviewExtension(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                           Player player, InteractionHand hand, BlockHitResult hit) {
        if (player == null || player.isShiftKeyDown() || !player.mayBuild()
                || !(stack.getItem() instanceof BlockItem blockItem)) {
            return null;
        }
        PartCatalog.PartDefinition srcDef = definitionOf(state);
        if (srcDef.extension() == PartCatalog.Extension.NONE) return null;

        Block heldBlock = blockItem.getBlock();
        PartCatalog.PartDefinition dstDef = definitionOf(heldBlock.defaultBlockState());
        if (dstDef.extension() != srcDef.extension()) return null;
        if (srcDef.extension() == PartCatalog.Extension.ROOF && !state.is(heldBlock)) return null;

        BlockPos rootPos = (state.getBlock() instanceof PartStructure ps) ? ps.partRoot(level, pos, state) : pos;
        BlockState rootState = level.getBlockState(rootPos);
        if (rootState.isAir()) rootState = state;

        BlockPlaceContext protoCtx = new BlockPlaceContext(level, player, hand, stack, hit);
        BlockState prototype = heldBlock.getStateForPlacement(protoCtx);
        if (prototype == null) return null;
        BlockState alignedProto = align(prototype, rootState);

        var srcBounds = boundsOf(rootState, level, rootPos);
        var dstBounds = boundsOf(alignedProto, level, rootPos);
        boolean crh2Tol = (rootState.getBlock() instanceof PartStructure s && s.usesCrh2StepTolerance())
                || (alignedProto.getBlock() instanceof PartStructure d && d.usesCrh2StepTolerance());

        Vec hitLoc = new Vec(hit.getLocation().x, hit.getLocation().y, hit.getLocation().z);
        List<PanelExtensionService.ExtensionCandidate> candidates = PanelExtensionService.computeCandidates(
                srcDef.extension(), srcDef.runAxis(),
                NeoForgeLevelBlockSpace.toFace(facingOf(rootState)),
                NeoForgeLevelBlockSpace.toCell(rootPos),
                srcBounds, dstBounds, hitLoc, crh2Tol);

        for (var cand : candidates) {
            BlockPos target = NeoForgeLevelBlockSpace.toBlockPos(cand.targetRoot());
            if (!level.getBlockState(target).canBeReplaced()) continue;
            BlockHitResult targetHit = new BlockHitResult(Vec3.atCenterOf(target), hit.getDirection(), target, false);
            BlockPlaceContext ctx = new BlockPlaceContext(level, player, hand, stack, targetHit);
            BlockState initial = heldBlock.getStateForPlacement(ctx);
            if (initial == null) continue;
            return new PreviewExtension(target, align(initial, rootState), rootPos);
        }
        return null;
    }

    /**
     * Attempts coplanar panel extension via `:core` {@link PanelExtensionService}.
     * Returns {@code null} when this click is not an eligible extension (so normal block interaction runs).
     */
    public static ItemInteractionResult tryExtend(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                  Player player, InteractionHand hand, BlockHitResult hit) {
        if (player.isShiftKeyDown() || !player.mayBuild() || !(stack.getItem() instanceof BlockItem blockItem)) {
            return null;
        }
        PartCatalog.PartDefinition srcDef = definitionOf(state);
        if (srcDef.extension() == PartCatalog.Extension.NONE) return null;

        Block heldBlock = blockItem.getBlock();
        PartCatalog.PartDefinition dstDef = definitionOf(heldBlock.defaultBlockState());
        if (dstDef.extension() != srcDef.extension()) return null;
        if (srcDef.extension() == PartCatalog.Extension.ROOF && !state.is(heldBlock)) return null;

        BlockPos rootPos = (state.getBlock() instanceof PartStructure ps) ? ps.partRoot(level, pos, state) : pos;
        BlockState rootState = level.getBlockState(rootPos);
        if (rootState.isAir()) rootState = state;

        BlockPlaceContext protoCtx = new BlockPlaceContext(level, player, hand, stack, hit);
        BlockState prototype = heldBlock.getStateForPlacement(protoCtx);
        if (prototype == null) return ItemInteractionResult.FAIL;
        BlockState alignedProto = align(prototype, rootState);

        var srcBounds = boundsOf(rootState, level, rootPos);
        var dstBounds = boundsOf(alignedProto, level, rootPos);
        boolean crh2Tol = (rootState.getBlock() instanceof PartStructure s && s.usesCrh2StepTolerance())
                || (alignedProto.getBlock() instanceof PartStructure d && d.usesCrh2StepTolerance());

        Vec hitLoc = new Vec(hit.getLocation().x, hit.getLocation().y, hit.getLocation().z);
        List<PanelExtensionService.ExtensionCandidate> candidates = PanelExtensionService.computeCandidates(
                srcDef.extension(), srcDef.runAxis(),
                NeoForgeLevelBlockSpace.toFace(facingOf(rootState)),
                NeoForgeLevelBlockSpace.toCell(rootPos),
                srcBounds, dstBounds, hitLoc, crh2Tol);

        for (var cand : candidates) {
            BlockPos target = NeoForgeLevelBlockSpace.toBlockPos(cand.targetRoot());
            if (!level.getBlockState(target).canBeReplaced()) continue;

            BlockHitResult targetHit = new BlockHitResult(Vec3.atCenterOf(target), hit.getDirection(), target, false);
            BlockPlaceContext ctx = new BlockPlaceContext(level, player, hand, stack, targetHit);
            BlockState initial = heldBlock.getStateForPlacement(ctx);
            if (initial == null) continue;
            BlockState placed = align(initial, rootState);

            if (blockItem instanceof MultiBlockPartItem mbItem) {
                if (!mbItem.canFit(ctx, target, placed)) continue;
                InteractionResult res = mbItem.placeAtRoot(ctx, target, placed);
                return toItemResult(res);
            }
            if (!level.mayInteract(player, target) || !player.mayUseItemAt(target, hit.getDirection(), stack)) {
                continue;
            }
            if (!level.isClientSide) {
                if (!level.setBlock(target, placed, Block.UPDATE_ALL)) continue;
                placed.getBlock().setPlacedBy(level, target, placed, player, stack);
                postPlaceHook.onExtendedPlaced(level, rootPos, target, stack);
                if (!player.isCreative()) stack.shrink(1);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.FAIL;
    }

    private static willow.train.hexie.base.spatial.model.AABB boundsOf(BlockState state, Level level, BlockPos pos) {
        if (state.getBlock() instanceof PartStructure ps) {
            AABB custom = ps.placementBounds(state);
            if (custom != null) {
                return new willow.train.hexie.base.spatial.model.AABB(
                        custom.minX, custom.minY, custom.minZ, custom.maxX, custom.maxY, custom.maxZ);
            }
        }
        var shape = state.getShape(level, pos);
        if (shape.isEmpty()) return new willow.train.hexie.base.spatial.model.AABB(0, 0, 0, 1, 1, 1);
        AABB b = shape.bounds();
        return new willow.train.hexie.base.spatial.model.AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
    }

    public static ItemInteractionResult toItemResult(InteractionResult result) {
        return switch (result) {
            case SUCCESS, SUCCESS_NO_ITEM_USED -> ItemInteractionResult.SUCCESS;
            case CONSUME -> ItemInteractionResult.CONSUME;
            case CONSUME_PARTIAL -> ItemInteractionResult.CONSUME_PARTIAL;
            case FAIL -> ItemInteractionResult.FAIL;
            case PASS -> ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        };
    }
}
