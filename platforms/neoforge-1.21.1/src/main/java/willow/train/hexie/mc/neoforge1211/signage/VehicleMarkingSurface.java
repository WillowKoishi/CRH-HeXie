package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.signage.PanelAttachmentPicker;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.SignTypography;

/**
 * The panel block owns placement geometry; the root block entity owns editable marking content.
 * Delegates slot count &amp; exterior hit-slot projection directly to {@code :core}
 * {@link PanelAttachmentPicker}.
 */
public interface VehicleMarkingSurface {
    BlockPos markingRoot(BlockGetter level, BlockPos pos, BlockState state);

    AABB markingBounds(BlockState state);

    AABB markingRenderBounds(BlockState state);

    double markingDepth(double localY);

    default double harmonyMarkingOffsetY() {
        return 0d;
    }

    default PanelMarkingStyle defaultMarkingStyle() {
        return PanelMarkingStyle.EMU_3;
    }

    default int defaultMarkingColor() {
        return SignTypography.EMU_DARK;
    }

    /** Optional placement-bounds override for multi-cell curved panels (e.g. CRH2PartBlock). */
    default AABB displayPlacementBounds(BlockState state) {
        return null;
    }

    default Direction markingFacing(BlockState state) {
        return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
    }

    default int markingSlots(BlockState state) {
        return PanelAttachmentPicker.markingSlots(toCoreAabb(markingBounds(state)));
    }

    default int markingSlot(BlockState state, BlockPos root, Vec3 hit) {
        return PanelAttachmentPicker.markingSlot(
                NeoForgeLevelBlockSpace.toFace(markingFacing(state)),
                toCoreAabb(markingBounds(state)),
                markingSlots(state),
                NeoForgeLevelBlockSpace.toCell(root),
                new Vec(hit.x, hit.y, hit.z));
    }

    private static willow.train.hexie.base.spatial.model.AABB toCoreAabb(AABB box) {
        if (box == null) return null;
        return new willow.train.hexie.base.spatial.model.AABB(
                box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    /** Content view shared by exterior marking renderers, attachment pick/remove handlers, and editors. */
    public interface VehicleMarkings {
        String[] fields();

        String[] series25Fields();

        PanelMarkingStyle markingStyle();

        int markingColor();

        boolean descriptionLeft();

        boolean hasAnyMarkingText();

        int markingSlot();

        int harmony(int slot);

        PanelText panelText(int slot);

        void setPanelText(int slot, PanelText text);

        void setHarmony(int slot, int direction);

        void update(String[] fields, boolean descriptionLeft);

        void updateFull(PanelMarkingStyle style, String[] fields, int color, boolean descriptionLeft);

        void clearMarkingText();

        void selectMarkingSlot(int slot);

        void attachHarmony(int slot);

        void toggleHarmony(int slot);

        void toggleDescription();
    }
}
