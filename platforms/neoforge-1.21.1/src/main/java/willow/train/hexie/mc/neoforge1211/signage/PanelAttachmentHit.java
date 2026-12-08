package willow.train.hexie.mc.neoforge1211.signage;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignagePanelEnums.PanelAttachmentHitKind;
import willow.train.hexie.signage.SignagePanelEnums.PanelDisplayColumnKind;

/**
 * Thin MC world-lookup shim delegating all exterior panel attachment picking, lower marking slot
 * resolution, and upper display-region checks directly to {@code :core} {@link PanelAttachmentPicker}.
 */
public final class PanelAttachmentHit {
    public enum Kind {
        NONE(PanelAttachmentHitKind.NONE),
        SIGN(PanelAttachmentHitKind.SIGN),
        NUMBER(PanelAttachmentHitKind.NUMBER),
        LEGACY(PanelAttachmentHitKind.LEGACY),
        PANEL_TEXT(PanelAttachmentHitKind.PANEL_TEXT),
        HARMONY(PanelAttachmentHitKind.HARMONY),
        MARKING_FIELDS(PanelAttachmentHitKind.MARKING_FIELDS);

        private final PanelAttachmentHitKind core;

        Kind(PanelAttachmentHitKind core) {
            this.core = core;
        }

        public PanelAttachmentHitKind core() {
            return core;
        }

        public static Kind fromCore(PanelAttachmentHitKind kind) {
            if (kind == null) return NONE;
            return valueOf(kind.name());
        }
    }

    public record Target(BlockPos pos, BlockState state, Kind kind, int slot) {}

    private PanelAttachmentHit() {}

    public static Target resolve(BlockGetter level, BlockPos clicked, BlockHitResult hit) {
        PartStructures.Root root = PartStructures.resolve(level, clicked);
        BlockPos pos = root == null ? clicked : root.pos();
        BlockState state = root == null ? level.getBlockState(clicked) : root.state();
        PanelAttachmentPicker.PanelDescriptor desc = buildDescriptor(level, pos, state, root);
        PanelAttachmentPicker.HitResult res = PanelAttachmentPicker.resolve(
                desc, NeoForgeLevelBlockSpace.toFace(hit.getDirection()), toCoreVec(hit.getLocation()));
        return new Target(pos, state, Kind.fromCore(res.kind()), res.slot());
    }

    /** Clipboard may populate the lower marking band without inventing a removable text/logo item. */
    public static Target emptyMarkingTarget(BlockGetter level, BlockPos clicked, BlockHitResult hit) {
        PartStructures.Root root = PartStructures.resolve(level, clicked);
        BlockPos pos = root == null ? clicked : root.pos();
        BlockState state = root == null ? level.getBlockState(clicked) : root.state();
        PanelAttachmentPicker.PanelDescriptor desc = buildDescriptor(level, pos, state, root);
        Face hitFace = NeoForgeLevelBlockSpace.toFace(hit.getDirection());
        Vec hitPoint = toCoreVec(hit.getLocation());
        PanelAttachmentPicker.HitResult res = root != null
                ? PanelAttachmentPicker.resolveOrEmptyMarkingTarget(desc, hitFace, hitPoint)
                : PanelAttachmentPicker.resolve(desc, hitFace, hitPoint);
        return new Target(pos, state, Kind.fromCore(res.kind()), res.slot());
    }

    /** Lower panel clicks retain the marking editor's cell selection, even before text exists. */
    public static int lowerMarkingSlot(BlockGetter level, PartStructures.Root root, BlockHitResult hit) {
        if (root == null) return -1;
        PanelAttachmentPicker.PanelDescriptor desc = buildDescriptor(level, root.pos(), root.state(), root);
        return PanelAttachmentPicker.lowerMarkingSlot(
                desc, NeoForgeLevelBlockSpace.toFace(hit.getDirection()), toCoreVec(hit.getLocation()));
    }

    /** Empty-hand swap keeps the original "click the upper panel" interaction, in its installed column only. */
    public static boolean displayRegion(BlockGetter level, PartStructures.Root root, BlockHitResult hit) {
        if (root == null) return false;
        PanelAttachmentPicker.PanelDescriptor desc = buildDescriptor(level, root.pos(), root.state(), root);
        return PanelAttachmentPicker.isDisplayRegion(
                desc, NeoForgeLevelBlockSpace.toFace(hit.getDirection()), toCoreVec(hit.getLocation()));
    }

    public static AABB bounds(BlockGetter level, PartStructures.Root root) {
        if (root == null) return null;
        if (root.state().getBlock() instanceof VehicleMarkingSurface surface) {
            AABB override = surface.displayPlacementBounds(root.state());
            if (override != null) return override;
        }
        AABB structureOverride = root.structure().placementBounds(root.state());
        if (structureOverride != null) return structureOverride;
        var shape = root.state().getShape(level, root.pos());
        if (shape.isEmpty()) return null;
        AABB bounds = shape.bounds();
        double top = PanelAttachmentGeometry.top(root.state(), bounds.maxY);
        return new AABB(bounds.minX, Math.min(bounds.minY, top), bounds.minZ, bounds.maxX, top, bounds.maxZ);
    }

    private static PanelAttachmentPicker.PanelDescriptor buildDescriptor(
            BlockGetter level, BlockPos pos, BlockState state, PartStructures.Root root) {
        Block block = state.getBlock();
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(block);
        BlockId blockId = rl != null ? new BlockId(rl.getNamespace(), rl.getPath()) : BlockId.AIR;

        boolean hasHorizontalFacing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING);
        boolean supportsDisplay = root != null
                && PassengerDisplayPanel.supports(block)
                && state.hasProperty(PanelDisplayMount.PROPERTY)
                && hasHorizontalFacing;
        PanelDisplayLayout displayMount = supportsDisplay ? PanelDisplayMount.get(state).core() : PanelDisplayLayout.NONE;
        PanelDisplayColumnKind displayCol = supportsDisplay ? toCoreColumn(PanelDisplayColumn.get(state)) : PanelDisplayColumnKind.ROOT;
        boolean displayColValid = supportsDisplay && PanelDisplayColumn.isValid(state);
        willow.train.hexie.base.spatial.model.AABB displayBounds =
                (supportsDisplay && displayMount != PanelDisplayLayout.NONE && displayColValid)
                        ? toCoreAabb(bounds(level, root))
                        : null;

        boolean legacySign = block instanceof TrainPanelBlock
                || block instanceof TrainNoBlock
                || block instanceof LacqueredBoardBlock
                || block instanceof TrainSpeedSignBlock;

        boolean supportsMarkings = false;
        willow.train.hexie.base.spatial.model.AABB markingBounds = null;
        int markingSlots = 0;
        double harmonyOffsetY = 0.0;
        SignDataModels.VehicleMarkingData markingData = null;

        Direction facingDir = hasHorizontalFacing ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : null;
        if (block instanceof VehicleMarkingSurface surface) {
            facingDir = surface.markingFacing(state);
            if (level.getBlockEntity(pos) instanceof VehicleMarkingSurface.VehicleMarkings markings) {
                supportsMarkings = true;
                markingBounds = toCoreAabb(surface.markingBounds(state));
                markingSlots = Math.min(2, surface.markingSlots(state));
                harmonyOffsetY = surface.harmonyMarkingOffsetY();
                markingData = toCoreMarkings(markings);
            }
        }
        Face facing = facingDir != null ? NeoForgeLevelBlockSpace.toFace(facingDir) : Face.UP;

        return new PanelAttachmentPicker.PanelDescriptor(
                NeoForgeLevelBlockSpace.toCell(pos),
                blockId,
                facing,
                supportsDisplay,
                displayMount,
                displayCol,
                displayColValid,
                displayBounds,
                legacySign,
                supportsMarkings,
                markingBounds,
                markingSlots,
                harmonyOffsetY,
                markingData);
    }

    private static SignDataModels.VehicleMarkingData toCoreMarkings(VehicleMarkingSurface.VehicleMarkings markings) {
        String carriageNumber = markings instanceof PassengerDisplayPanel.PassengerDisplayHost host ? host.carriageNumber() : "";
        return new SignDataModels.VehicleMarkingData(
                carriageNumber,
                markings.markingStyle(),
                Arrays.asList(markings.fields()),
                Arrays.asList(markings.series25Fields()),
                markings.markingColor(),
                markings.descriptionLeft(),
                markings.markingSlot(),
                markings.harmony(0),
                markings.harmony(1),
                PanelTextMenu.toCore(markings.panelText(0)),
                PanelTextMenu.toCore(markings.panelText(1)));
    }

    static PanelDisplayColumnKind toCoreColumn(PanelDisplayColumn column) {
        if (column == null) return PanelDisplayColumnKind.ROOT;
        return switch (column) {
            case NEGATIVE -> PanelDisplayColumnKind.NEGATIVE;
            case POSITIVE -> PanelDisplayColumnKind.POSITIVE;
            case ROOT -> PanelDisplayColumnKind.ROOT;
        };
    }

    static PanelDisplayColumn fromCoreColumn(PanelDisplayColumnKind column) {
        if (column == null) return PanelDisplayColumn.ROOT;
        return switch (column) {
            case NEGATIVE -> PanelDisplayColumn.NEGATIVE;
            case POSITIVE -> PanelDisplayColumn.POSITIVE;
            case ROOT -> PanelDisplayColumn.ROOT;
        };
    }

    static willow.train.hexie.base.spatial.model.AABB toCoreAabb(AABB box) {
        if (box == null) return null;
        return new willow.train.hexie.base.spatial.model.AABB(
                box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    static AABB toMcAabb(willow.train.hexie.base.spatial.model.AABB box) {
        if (box == null) return null;
        return new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    static Vec toCoreVec(Vec3 vec) {
        return new Vec(vec.x, vec.y, vec.z);
    }
}
