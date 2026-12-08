package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.mc.forge1201.carbody.PartStructures;
import willow.train.hexie.signage.CarriageMarkingLayout;
import willow.train.hexie.signage.HarmonyMarkingLayout;
import willow.train.hexie.signage.PanelDisplayGeometry;
import willow.train.hexie.signage.PanelMarkingStyle;

/** Common-side attachment picking; positions remain in the logical panel owner's coordinates. */
public final class PanelAttachmentHit {
    public enum Kind { NONE, SIGN, NUMBER, LEGACY, PANEL_TEXT, HARMONY, MARKING_FIELDS }

    public record Target(BlockPos pos, BlockState state, Kind kind, int slot) {}

    private static final double EPS = 1e-6;

    private PanelAttachmentHit() {}

    public static Target resolve(BlockGetter level, BlockPos clicked, BlockHitResult hit) {
        PartStructures.Root root = PartStructures.resolve(level, clicked);
        BlockPos pos = root == null ? clicked : root.pos();
        BlockState state = root == null ? level.getBlockState(clicked) : root.state();
        Target none = new Target(pos, state, Kind.NONE, 0);

        if (root != null && PassengerDisplayPanel.supports(state.getBlock()) && exterior(state, hit)) {
            AABB bounds = bounds(level, root);
            if (bounds != null && PanelDisplayColumn.isValid(state)) {
                PanelDisplayMount mount = PanelDisplayMount.get(state);
                double x = horizontal(state, pos, hit.getLocation()) - PanelDisplayColumn.get(state).offset();
                double y = hit.getLocation().y - pos.getY() - (bounds.maxY - PanelDisplayGeometry.DISPLAY_TOP_INSET);
                PanelDisplayGeometry.HitKind hitKind = PanelDisplayGeometry.hitMountedDisplay(mount.core(), x, y);
                if (hitKind == PanelDisplayGeometry.HitKind.SIGN) return new Target(pos, state, Kind.SIGN, 0);
                if (hitKind == PanelDisplayGeometry.HitKind.NUMBER) return new Target(pos, state, Kind.NUMBER, 0);
            }
        }
        if (state.getBlock() instanceof TrainPanelBlock || state.getBlock() instanceof TrainNoBlock
                || state.getBlock() instanceof LacqueredBoardBlock || state.getBlock() instanceof TrainSpeedSignBlock) {
            return new Target(pos, state, Kind.LEGACY, 0);
        }
        if (!(state.getBlock() instanceof VehicleMarkingSurface surface)
                || !(level.getBlockEntity(pos) instanceof VehicleMarkings markings)
                || hit.getDirection() != surface.markingFacing(state).getOpposite()) {
            return none;
        }
        Vec3 local = markingPoint(surface.markingFacing(state), pos, hit.getLocation());
        AABB area = surface.markingBounds(state);
        int slots = Math.min(2, surface.markingSlots(state));
        for (int slot = 0; slot < slots; slot++) {
            PanelText label = markings.panelText(slot);
            if (label.text().isBlank()) continue;
            var size = PanelAttachmentTextMetrics.measure(label.font(), label.text(), label.size() / 16d,
                    Double.MAX_VALUE, label.spacing() / 100f);
            double x = area.minX + slot + 0.5 + label.x() / 64d;
            double top = (area.minY + area.maxY) / 2d + label.y() / 64d;
            if (rectangle(local.x, local.y, x, top - size.height() / 2d, size.width(), size.height())) {
                return new Target(pos, state, Kind.PANEL_TEXT, slot);
            }
        }
        for (int slot = 0; slot < slots; slot++) {
            int direction = markings.harmony(slot);
            if (direction == 0) continue;
            boolean right = direction == 2;
            if (HarmonyMarkingLayout.hitOpaque(local.x, local.y, area.minX + slot,
                    area.maxY + surface.harmonyMarkingOffsetY(), right)) {
                return new Target(pos, state, Kind.HARMONY, slot);
            }
        }
        int slot = slots > 1 ? Math.max(0, Math.min(slots - 1, markings.markingSlot())) : 0;
        if (markings.markingStyle() == PanelMarkingStyle.SERIES_25) {
            String[] s25 = markings.series25Fields();
            if (s25.length >= 5) {
                String[] profiles = {"hexie:vehicle_chinese", "hexie:vehicle_pinyin",
                        "hexie:vehicle_code", "hexie:vehicle_code", "hexie:vehicle_code"};
                double[] measured = new double[5];
                for (int i = 0; i < 5; i++) {
                    measured[i] = PanelAttachmentTextMetrics.measure(profiles[i], s25[i], 8d, 180d, 0f).width();
                }
                if (CarriageMarkingLayout.hitSeries25(local.x, local.y, area.minX + slot, measured, markings.descriptionLeft())) {
                    return new Target(pos, state, Kind.MARKING_FIELDS, slot);
                }
            }
        } else {
            String[] fields = markings.fields();
            if (fields.length >= 3) {
                var number = PanelAttachmentTextMetrics.measure("hexie:head_number", fields[0], 0.132, 0.88, 0f);
                var chinese = PanelAttachmentTextMetrics.measure("hexie:carriage_marking_chinese", fields[1], 0.092, 0.64, 0f);
                var english = PanelAttachmentTextMetrics.measure("hexie:vehicle_pinyin", fields[2], 0.044, 0.64, 0f);
                double descriptionWidth = Math.max(chinese.width(), english.width());
                double cellLeft = area.minX + slot;
                double anchor = markings.descriptionLeft() ? cellLeft + 0.125 : cellLeft + 1d - 0.125;
                double descriptionCenter = anchor + (markings.descriptionLeft() ? descriptionWidth / 2d : -descriptionWidth / 2d);
                double numberLeft = markings.descriptionLeft() ? anchor + descriptionWidth + 0.085
                        : anchor - descriptionWidth - 0.085 - number.width();
                if (line(local, numberLeft + number.width() / 2d, 0.15, number)
                        || line(local, descriptionCenter, 0.21, chinese)
                        || line(local, descriptionCenter, 0.15, english)) {
                    return new Target(pos, state, Kind.MARKING_FIELDS, slot);
                }
            }
        }
        return none;
    }

    public static Target emptyMarkingTarget(BlockGetter level, BlockPos clicked, BlockHitResult hit) {
        Target target = resolve(level, clicked, hit);
        if (target.kind() != Kind.NONE) return target;
        PartStructures.Root root = PartStructures.resolve(level, clicked);
        int slot = root == null ? -1 : lowerMarkingSlot(level, root, hit);
        if (slot < 0) return target;
        return new Target(target.pos(), target.state(), Kind.MARKING_FIELDS, slot);
    }

    public static int lowerMarkingSlot(BlockGetter level, PartStructures.Root root, BlockHitResult hit) {
        if (!(root.state().getBlock() instanceof VehicleMarkingSurface surface)
                || !(level.getBlockEntity(root.pos()) instanceof VehicleMarkings)
                || hit.getDirection() != surface.markingFacing(root.state()).getOpposite()) {
            return -1;
        }
        Vec3 point = markingPoint(surface.markingFacing(root.state()), root.pos(), hit.getLocation());
        AABB bounds = surface.markingBounds(root.state());
        int slots = Math.min(2, surface.markingSlots(root.state()));
        int slot = (int) Math.floor(point.x - bounds.minX);
        double maxY = bounds.getYsize() > 1d + EPS ? bounds.maxY - 1d - EPS : bounds.maxY + EPS;
        return slot >= 0 && slot < slots && point.y >= bounds.minY - EPS && point.y <= maxY ? slot : -1;
    }

    public static boolean displayRegion(BlockGetter level, PartStructures.Root root, BlockHitResult hit) {
        BlockState state = root.state();
        if (!PassengerDisplayPanel.supports(state.getBlock()) || !state.hasProperty(PanelDisplayMount.PROPERTY)
                || PanelDisplayMount.get(state) == PanelDisplayMount.NONE
                || !PanelDisplayColumn.isValid(state) || !exterior(state, hit)) {
            return false;
        }
        AABB bounds = bounds(level, root);
        if (bounds == null) return false;
        double x = horizontal(state, root.pos(), hit.getLocation()) - PanelDisplayColumn.get(state).offset();
        double y = hit.getLocation().y - root.pos().getY();
        return PanelDisplayGeometry.inDisplayRegion(PanelDisplayMount.get(state).core(), x, y, bounds.minY, bounds.maxY);
    }

    public static AABB bounds(BlockGetter level, PartStructures.Root root) {
        if (root.state().getBlock() instanceof VehicleMarkingSurface surface) {
            AABB override = surface.displayPlacementBounds(root.state());
            if (override != null) return override;
        }
        var shape = root.state().getShape(level, root.pos());
        if (shape.isEmpty()) return null;
        AABB bounds = shape.bounds();
        double top = PanelAttachmentGeometry.top(root.state(), bounds.maxY);
        return new AABB(bounds.minX, Math.min(bounds.minY, top), bounds.minZ, bounds.maxX, top, bounds.maxZ);
    }

    private static boolean exterior(BlockState state, BlockHitResult hit) {
        return state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                && hit.getDirection() == state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
    }

    private static double horizontal(BlockState state, BlockPos root, Vec3 point) {
        Direction right = state.getValue(BlockStateProperties.HORIZONTAL_FACING).getClockWise();
        return (point.x - root.getX() - 0.5) * right.getStepX() + (point.z - root.getZ() - 0.5) * right.getStepZ();
    }

    private static Vec3 markingPoint(Direction facing, BlockPos root, Vec3 point) {
        double x = point.x - root.getX() - 0.5, z = point.z - root.getZ() - 0.5;
        return new Vec3(0.5 + switch (facing) {
            case EAST -> z;
            case SOUTH -> -x;
            case WEST -> -z;
            default -> x;
        }, point.y - root.getY(), 0);
    }

    private static boolean line(Vec3 point, double x, double bottom, PanelAttachmentTextMetrics.Size size) {
        return rectangle(point.x, point.y, x, bottom + size.height() / 2d, size.width(), size.height());
    }

    private static boolean rectangle(double x, double y, double cx, double cy, double w, double h) {
        return w > 0 && h > 0 && Math.abs(x - cx) <= w / 2d + EPS && Math.abs(y - cy) <= h / 2d + EPS;
    }
}
