package willow.train.hexie.signage;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.signage.SignagePanelEnums.PanelAttachmentHitKind;
import willow.train.hexie.signage.SignagePanelEnums.PanelDisplayColumnKind;

/**
 * Pure-Java exterior panel attachment hit resolver, screen pick-surface builder, and model-element
 * height calculator migrated verbatim from {@code H:\hexie} {@code PanelAttachmentHit},
 * {@code PanelAttachmentSurface}, {@code PanelAttachmentGeometry}, and
 * {@code PanelAttachmentTextMetrics} (using {@link SignTypography#metrics()} per {@code D3-17}).
 */
public final class PanelAttachmentPicker {
    private static final double EPS = 1e-6;
    private static final double RAY_EPS = 1e-12;

    /** Exact screen box half-thickness ({@code 1/1024} block, verbatim from {@code PanelAttachmentSurface}). */
    public static final double SCREEN_THICKNESS = PanelDisplayGeometry.SURFACE_THICKNESS;

    /** Exact 5 Series-25 marking font profiles (verbatim from {@code PanelAttachmentHit.hitSeries25}). */
    private static final String[] SERIES25_PROFILES = {
            "hexie:vehicle_chinese",
            "hexie:vehicle_pinyin",
            "hexie:vehicle_code",
            "hexie:vehicle_code",
            "hexie:vehicle_code"
    };

    /** 2D point on a panel's exterior local coordinate plane. */
    public record Point2D(double x, double y) {}

    /** 2D fitted ink bounding box in panel-local meters. */
    public record Size2D(double width, double height) {
        public static final Size2D EMPTY = new Size2D(0.0, 0.0);

        public boolean isEmpty() {
            return width <= 0.0 || height <= 0.0;
        }
    }

    /**
     * Pure-Java snapshot of a resolved panel root required for attachment picking
     * (mirrors all inputs read by {@code H:\hexie} {@code PanelAttachmentHit}).
     */
    public record PanelDescriptor(
            Cell rootCell,
            BlockId blockId,
            Face facing,
            boolean supportsPassengerDisplay,
            PanelDisplayLayout displayMount,
            PanelDisplayColumnKind displayColumn,
            boolean displayColumnValid,
            AABB displayBounds,
            boolean legacySignBlock,
            boolean supportsVehicleMarkings,
            AABB markingBounds,
            int markingSlots,
            double harmonyOffsetY,
            SignDataModels.VehicleMarkingData markings
    ) {
        public PanelDescriptor {
            Objects.requireNonNull(rootCell, "rootCell");
            Objects.requireNonNull(blockId, "blockId");
            facing = facing == null ? Face.NORTH : facing;
            displayMount = displayMount == null ? PanelDisplayLayout.NONE : displayMount;
            displayColumn = displayColumn == null ? PanelDisplayColumnKind.ROOT : displayColumn;
            markingSlots = Math.max(0, Math.min(2, markingSlots));
            harmonyOffsetY = Double.isFinite(harmonyOffsetY) ? harmonyOffsetY : 0.0;
        }

        /** Convenience factory for a legacy converted sign block ({@code TrainPanelBlock}, {@code TrainNoBlock}, etc.). */
        public static PanelDescriptor legacySign(Cell rootCell, BlockId blockId, Face facing) {
            return new PanelDescriptor(
                    rootCell, blockId, facing,
                    false, PanelDisplayLayout.NONE, PanelDisplayColumnKind.ROOT, false, null,
                    true,
                    false, null, 0, 0.0, null);
        }

        /** Convenience factory for a modern EMU / 25G panel hosting optional displays and exterior markings. */
        public static PanelDescriptor vehiclePanel(
                Cell rootCell,
                BlockId blockId,
                Face facing,
                boolean supportsPassengerDisplay,
                PanelDisplayLayout displayMount,
                PanelDisplayColumnKind displayColumn,
                boolean displayColumnValid,
                AABB displayBounds,
                AABB markingBounds,
                PanelMarkingProfile profile,
                SignDataModels.VehicleMarkingData markings) {
            int slots = markingBounds == null ? 0 : PanelAttachmentPicker.markingSlots(markingBounds);
            double harmonyY = profile == null ? 0.0 : profile.harmonyOffsetY();
            return new PanelDescriptor(
                    rootCell, blockId, facing,
                    supportsPassengerDisplay, displayMount, displayColumn, displayColumnValid, displayBounds,
                    PanelConversionCatalog.isLegacyConvertedSign(blockId),
                    markingBounds != null && markings != null,
                    markingBounds, slots, harmonyY, markings);
        }
    }

    /** Result of picking an exterior attachment on a panel (mirrors {@code PanelAttachmentHit.Target}). */
    public record HitResult(Cell rootCell, PanelAttachmentHitKind kind, int slot) {
        public HitResult {
            Objects.requireNonNull(rootCell, "rootCell");
            kind = kind == null ? PanelAttachmentHitKind.NONE : kind;
        }

        public static HitResult none(Cell rootCell) {
            return new HitResult(rootCell, PanelAttachmentHitKind.NONE, 0);
        }

        public boolean isHit() {
            return kind != PanelAttachmentHitKind.NONE;
        }
    }

    /** Native surface control targets mirroring {@code PanelAttachmentSurface.Control}. */
    public enum SurfaceControl {
        PANEL,
        SIGN,
        NUMBER
    }

    /** Single exterior screen box in root-local coordinates (mirrors {@code PanelAttachmentSurface.Screen}). */
    public record ScreenBox(SurfaceControl control, AABB box, Face normal) {
        public ScreenBox {
            Objects.requireNonNull(control, "control");
            Objects.requireNonNull(box, "box");
            Objects.requireNonNull(normal, "normal");
        }
    }

    /** Combined bounding envelope and screen pick boxes (mirrors {@code PanelAttachmentSurface.Geometry}). */
    public record SurfaceGeometry(AABB envelope, List<ScreenBox> screens) {
        public SurfaceGeometry {
            Objects.requireNonNull(envelope, "envelope");
            screens = screens == null ? List.of() : List.copyOf(screens);
        }
    }

    /** Result of ray-picking a panel's base shape and mounted screen boxes. */
    public record SurfacePick(SurfaceControl control, Vec hitPoint, Face hitFace, Cell targetCell) {
        public SurfacePick {
            Objects.requireNonNull(control, "control");
            Objects.requireNonNull(hitPoint, "hitPoint");
            Objects.requireNonNull(hitFace, "hitFace");
            Objects.requireNonNull(targetCell, "targetCell");
        }
    }

    private record RayBoxHit(double t, Vec point, Face face) {}

    private PanelAttachmentPicker() {}

    // =========================================================================
    // Orientation & Local Surface Coordinate Projection
    // =========================================================================

    public static boolean isHorizontal(Face face) {
        return face == Face.NORTH || face == Face.EAST || face == Face.SOUTH || face == Face.WEST;
    }

    /** Clockwise 90-degree horizontal neighbor (exterior-right when looking at the painted face). */
    public static Face clockwise(Face horizontalFacing) {
        if (horizontalFacing == null) return Face.EAST;
        return switch (horizontalFacing) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> horizontalFacing;
        };
    }

    /** Exterior painted face normal ({@code facing.opposite()}, matching {@code PanelAttachmentHit.exterior}). */
    public static Face exteriorFace(Face panelFacing) {
        return isHorizontal(panelFacing) ? panelFacing.opposite() : Face.SOUTH;
    }

    public static boolean isExteriorHit(Face panelFacing, Face hitFace) {
        return isHorizontal(panelFacing) && hitFace == panelFacing.opposite();
    }

    /** Horizontal offset along exterior-right from root cell center (verbatim {@code PanelAttachmentHit.horizontal}). */
    public static double horizontalOffset(Face panelFacing, Cell rootCell, Vec hitPoint) {
        Objects.requireNonNull(rootCell, "rootCell");
        Objects.requireNonNull(hitPoint, "hitPoint");
        Face right = clockwise(panelFacing);
        return (hitPoint.x() - rootCell.x() - 0.5) * right.dx()
                + (hitPoint.z() - rootCell.z() - 0.5) * right.dz();
    }

    /**
     * Projects a world/carriage hit point into the panel's 2D exterior marking plane
     * (verbatim {@code PanelAttachmentHit.markingPoint} &amp; {@code VehicleMarkingSurface.markingSlot}).
     */
    public static Point2D markingPoint(Face panelFacing, Cell rootCell, Vec hitPoint) {
        Objects.requireNonNull(rootCell, "rootCell");
        Objects.requireNonNull(hitPoint, "hitPoint");
        double x = hitPoint.x() - rootCell.x() - 0.5;
        double z = hitPoint.z() - rootCell.z() - 0.5;
        double localX = 0.5 + switch (panelFacing == null ? Face.NORTH : panelFacing) {
            case EAST -> z;
            case SOUTH -> -x;
            case WEST -> -z;
            default -> x;
        };
        return new Point2D(localX, hitPoint.y() - rootCell.y());
    }

    /** Slot count derived from exterior marking width ({@code width > 1.5 ? 2 : 1}, verbatim {@code VehicleMarkingSurface}). */
    public static int markingSlots(AABB markingBounds) {
        if (markingBounds == null) return 0;
        return (markingBounds.maxX() - markingBounds.minX()) > 1.5 ? 2 : 1;
    }

    /** Resolves exterior horizontal marking slot {@code 0} or {@code 1} (verbatim {@code VehicleMarkingSurface.markingSlot}). */
    public static int markingSlot(Face panelFacing, AABB markingBounds, int slots, Cell rootCell, Vec hitPoint) {
        Objects.requireNonNull(markingBounds, "markingBounds");
        Point2D pt = markingPoint(panelFacing, rootCell, hitPoint);
        return slots > 1 && pt.x() >= (markingBounds.minX() + markingBounds.maxX()) / 2.0 ? 1 : 0;
    }

    /** Resolves display installation column from a clicked cell relative to root (verbatim {@code PanelDisplayColumn.fromClick}). */
    public static Optional<PanelDisplayColumnKind> displayColumnFromClick(
            Face panelFacing, Cell rootCell, Cell clickedCell) {
        if (!isHorizontal(panelFacing) || rootCell == null || clickedCell == null) {
            return Optional.empty();
        }
        Face right = clockwise(panelFacing);
        int col = (clickedCell.x() - rootCell.x()) * right.dx()
                + (clickedCell.z() - rootCell.z()) * right.dz();
        return PanelDisplayColumnKind.fromOffset(col);
    }

    /** Verifies that the selected display column belongs to at least one occupied part cell (verbatim {@code PanelDisplayColumn.isValid}). */
    public static boolean isDisplayColumnValid(
            Face panelFacing, Cell rootCell, PanelDisplayColumnKind column, Collection<Cell> occupiedCells) {
        if (!isHorizontal(panelFacing) || rootCell == null || column == null || occupiedCells == null) {
            return false;
        }
        Face right = clockwise(panelFacing);
        int selected = column.offset();
        for (Cell cell : occupiedCells) {
            if (cell == null) continue;
            int col = (cell.x() - rootCell.x()) * right.dx() + (cell.z() - rootCell.z()) * right.dz();
            if (col == selected) return true;
        }
        return false;
    }

    // =========================================================================
    // Text Hit-Box Sizing via SignTypography.metrics() (D3-17)
    // =========================================================================

    /**
     * Measures the logical hit bounding box for a single sign-font line using the active
     * {@link SignMetricsProvider} ({@code D3-17}), applying the exact unknown/native profile region
     * clamp from {@code PanelAttachmentTextMetrics.java:39} so unknown fonts retain a compact hit
     * box instead of consuming the entire panel.
     */
    public static Size2D measureAttachmentText(
            String profileId, String value, double height, double maxWidth, float extraTrackingEm) {
        if (value == null || value.isBlank() || !Double.isFinite(height) || height <= 0.0) {
            return Size2D.EMPTY;
        }
        String text = SignTypography.clean(value, SignTypography.MAX_MARKING_TEXT);
        if (text.isBlank()) {
            return Size2D.EMPTY;
        }
        float boundedMax = (Double.isFinite(maxWidth) && maxWidth > 0.0 && maxWidth < Float.MAX_VALUE)
                ? (float) maxWidth
                : 0.0f;
        float safeTracking = Float.isFinite(extraTrackingEm) ? extraTrackingEm : 0.0f;
        SignMetricsProvider.InkMetrics ink = SignTypography.measureInk(
                profileId, text, (float) height, boundedMax, safeTracking);
        if (ink.isEmpty()) {
            return Size2D.EMPTY;
        }
        if (!ink.knownProfile()) {
            double ratio = (double) ink.width() / ink.height();
            if (!(ratio > 0.0) || !Double.isFinite(ratio)) {
                return Size2D.EMPTY;
            }
            double actualHeight = Math.min(ink.height(), Math.min(0.25, 0.5 / ratio));
            return new Size2D(actualHeight * ratio, actualHeight);
        }
        return new Size2D(ink.width(), ink.height());
    }

    // =========================================================================
    // Attachment Hit Resolution (1:1 to PanelAttachmentHit.java)
    // =========================================================================

    /**
     * Resolves the clicked exterior attachment on {@code panel} in exact {@code PanelAttachmentHit.resolve}
     * priority order:
     * <ol>
     *   <li>Mounted electronic destination sign ({@link PanelAttachmentHitKind#SIGN}) or carriage-number display ({@link PanelAttachmentHitKind#NUMBER});</li>
     *   <li>Legacy converted 25-series sign block ({@link PanelAttachmentHitKind#LEGACY});</li>
     *   <li>Custom {@code PanelText} label slots {@code 0..slots-1} ({@link PanelAttachmentHitKind#PANEL_TEXT});</li>
     *   <li>CRH Harmony ("和谐号") emblem slots {@code 0..slots-1} ({@link PanelAttachmentHitKind#HARMONY});</li>
     *   <li>Lower vehicle marking band — 5-field Series 25 or 3-field EMU ({@link PanelAttachmentHitKind#MARKING_FIELDS}).</li>
     * </ol>
     */
    public static HitResult resolve(PanelDescriptor panel, Face hitFace, Vec hitPoint) {
        Objects.requireNonNull(panel, "panel");
        Objects.requireNonNull(hitPoint, "hitPoint");
        Cell root = panel.rootCell();
        HitResult none = HitResult.none(root);

        // 1. Electronic passenger displays on exterior face
        if (panel.supportsPassengerDisplay()
                && panel.displayBounds() != null
                && panel.displayColumnValid()
                && panel.displayMount() != PanelDisplayLayout.NONE
                && isExteriorHit(panel.facing(), hitFace)) {
            double x = horizontalOffset(panel.facing(), root, hitPoint) - panel.displayColumn().offset();
            double y = hitPoint.y() - root.y() - (panel.displayBounds().maxY() - PanelDisplayGeometry.DISPLAY_TOP_INSET);
            PanelDisplayGeometry.HitKind displayHit = PanelDisplayGeometry.hitMountedDisplay(panel.displayMount(), x, y);
            if (displayHit == PanelDisplayGeometry.HitKind.SIGN) {
                return new HitResult(root, PanelAttachmentHitKind.SIGN, 0);
            }
            if (displayHit == PanelDisplayGeometry.HitKind.NUMBER) {
                return new HitResult(root, PanelAttachmentHitKind.NUMBER, 0);
            }
        }

        // 2. Legacy converted 25-series sign blocks (any face)
        if (panel.legacySignBlock()) {
            return new HitResult(root, PanelAttachmentHitKind.LEGACY, 0);
        }

        // 3. Modern VehicleMarkingSurface attachments on exterior face
        SignDataModels.VehicleMarkingData markings = panel.markings();
        AABB area = panel.markingBounds();
        if (!panel.supportsVehicleMarkings()
                || markings == null
                || area == null
                || !isExteriorHit(panel.facing(), hitFace)) {
            return none;
        }

        Point2D local = markingPoint(panel.facing(), root, hitPoint);
        int slots = Math.min(2, panel.markingSlots());

        // 3a. Custom PanelText labels
        for (int slot = 0; slot < slots; slot++) {
            PanelTextData label = markings.panelText(slot);
            if (label.isEmpty()) continue;
            Size2D size = measureAttachmentText(
                    label.font(), label.text(), label.sizeMeters(), Double.MAX_VALUE, label.extraTrackingEm());
            double cx = area.minX() + slot + 0.5 + label.offsetXMeters();
            double top = (area.minY() + area.maxY()) / 2.0 + label.offsetYMeters();
            if (inRect(local.x(), local.y(), cx, top - size.height() / 2.0, size.width(), size.height())) {
                return new HitResult(root, PanelAttachmentHitKind.PANEL_TEXT, slot);
            }
        }

        // 3b. CRH Harmony emblems (opaque ink bounds inside 500x123 / 500x131 atlases)
        for (int slot = 0; slot < slots; slot++) {
            int direction = markings.harmony(slot);
            if (direction == 0) continue;
            boolean right = direction == 2;
            if (HarmonyMarkingLayout.hitOpaque(
                    local.x(), local.y(), area.minX() + slot, area.maxY() + panel.harmonyOffsetY(), right)) {
                return new HitResult(root, PanelAttachmentHitKind.HARMONY, slot);
            }
        }

        // 3c. Lower vehicle marking fields (Series 25 5-field OR EMU 3-field)
        int slot = slots > 1 ? MathClamp.clamp(markings.markingSlot(), 0, slots - 1) : 0;
        if (markings.markingStyle() == PanelMarkingStyle.SERIES_25) {
            List<String> s25 = markings.series25Fields();
            if (s25.size() >= 5 && hitSeries25(local, area.minX() + slot, s25, markings.descriptionLeft())) {
                return new HitResult(root, PanelAttachmentHitKind.MARKING_FIELDS, slot);
            }
        } else {
            List<String> fields = markings.emuFields();
            if (fields.size() >= 3) {
                Size2D number = measureAttachmentText("hexie:head_number", fields.get(0), 0.132, 0.88, 0.0f);
                Size2D chinese = measureAttachmentText("hexie:carriage_marking_chinese", fields.get(1), 0.092, 0.64, 0.0f);
                Size2D english = measureAttachmentText("hexie:vehicle_pinyin", fields.get(2), 0.044, 0.64, 0.0f);
                double descriptionWidth = Math.max(chinese.width(), english.width());
                double cellLeft = area.minX() + slot;
                double anchor = markings.descriptionLeft() ? cellLeft + 0.125 : cellLeft + 1.0 - 0.125;
                double descriptionCenter = anchor + (markings.descriptionLeft()
                        ? descriptionWidth / 2.0 : -descriptionWidth / 2.0);
                double numberLeft = markings.descriptionLeft()
                        ? anchor + descriptionWidth + 0.085
                        : anchor - descriptionWidth - 0.085 - number.width();
                if (hitLine(local, numberLeft + number.width() / 2.0, 0.15, number)
                        || hitLine(local, descriptionCenter, 0.21, chinese)
                        || hitLine(local, descriptionCenter, 0.15, english)) {
                    return new HitResult(root, PanelAttachmentHitKind.MARKING_FIELDS, slot);
                }
            }
        }
        return none;
    }

    /**
     * Resolves an attachment hit, falling back to an empty lower marking band slot when none matched
     * (verbatim {@code PanelAttachmentHit.emptyMarkingTarget}).
     */
    public static HitResult resolveOrEmptyMarkingTarget(PanelDescriptor panel, Face hitFace, Vec hitPoint) {
        HitResult resolved = resolve(panel, hitFace, hitPoint);
        if (resolved.isHit()) return resolved;
        int slot = lowerMarkingSlot(panel, hitFace, hitPoint);
        return slot < 0 ? resolved : new HitResult(panel.rootCell(), PanelAttachmentHitKind.MARKING_FIELDS, slot);
    }

    /**
     * Resolves which lower marking band slot ({@code 0..slots-1}) was clicked, even before any text
     * exists, or {@code -1} if outside the lower band (verbatim {@code PanelAttachmentHit.lowerMarkingSlot}).
     */
    public static int lowerMarkingSlot(PanelDescriptor panel, Face hitFace, Vec hitPoint) {
        Objects.requireNonNull(panel, "panel");
        Objects.requireNonNull(hitPoint, "hitPoint");
        AABB bounds = panel.markingBounds();
        if (!panel.supportsVehicleMarkings()
                || panel.markings() == null
                || bounds == null
                || !isExteriorHit(panel.facing(), hitFace)) {
            return -1;
        }
        Point2D point = markingPoint(panel.facing(), panel.rootCell(), hitPoint);
        int slots = Math.min(2, panel.markingSlots());
        int slot = (int) Math.floor(point.x() - bounds.minX());
        double ySize = bounds.maxY() - bounds.minY();
        double maxY = ySize > 1.0 + EPS ? bounds.maxY() - 1.0 - EPS : bounds.maxY() + EPS;
        return slot >= 0 && slot < slots && point.y() >= bounds.minY() - EPS && point.y() <= maxY ? slot : -1;
    }

    /**
     * Tests whether an empty-hand exterior click falls inside the upper display swap region for
     * the installed display column (verbatim {@code PanelAttachmentHit.displayRegion}).
     */
    public static boolean isDisplayRegion(PanelDescriptor panel, Face hitFace, Vec hitPoint) {
        Objects.requireNonNull(panel, "panel");
        Objects.requireNonNull(hitPoint, "hitPoint");
        if (!panel.supportsPassengerDisplay()
                || panel.displayMount() == PanelDisplayLayout.NONE
                || !panel.displayColumnValid()
                || panel.displayBounds() == null
                || !isExteriorHit(panel.facing(), hitFace)) {
            return false;
        }
        double x = horizontalOffset(panel.facing(), panel.rootCell(), hitPoint) - panel.displayColumn().offset();
        double y = hitPoint.y() - panel.rootCell().y();
        return PanelDisplayGeometry.inDisplayRegion(
                panel.displayMount(), x, y, panel.displayBounds().minY(), panel.displayBounds().maxY());
    }

    // =========================================================================
    // Native Screen Surface Geometry & Ray Picking (1:1 to PanelAttachmentSurface)
    // =========================================================================

    /**
     * Builds the exterior screen pick boxes and combined bounding envelope for a root panel hosting
     * mounted electronic displays (verbatim {@code PanelAttachmentSurface.build}).
     */
    public static SurfaceGeometry buildDisplaySurface(
            AABB originalShapeBounds,
            Face panelFacing,
            PanelDisplayLayout mount,
            PanelDisplayColumnKind column,
            AABB panelBounds) {
        AABB base = originalShapeBounds == null ? new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0) : originalShapeBounds;
        if (!isHorizontal(panelFacing)
                || mount == null
                || mount == PanelDisplayLayout.NONE
                || column == null
                || panelBounds == null) {
            return new SurfaceGeometry(base, List.of());
        }
        Face normal = panelFacing.opposite();
        Face right = clockwise(panelFacing);
        double depth = switch (normal) {
            case EAST -> base.maxX();
            case WEST -> base.minX();
            case SOUTH -> base.maxZ();
            case NORTH -> base.minZ();
            default -> throw new IllegalStateException("Panel face must be horizontal: " + normal);
        };
        double colOffset = column.offset();
        double handed = mount.numberLeft() ? 1.0 : -1.0;
        double centerY = panelBounds.maxY() - PanelDisplayGeometry.DISPLAY_TOP_INSET;

        List<ScreenBox> screens = new ArrayList<>(2);
        if (mount.hasSign()) {
            screens.add(buildScreenBox(SurfaceControl.SIGN, right, normal, depth, centerY,
                    colOffset + handed * PanelDisplayGeometry.SIGN_OFFSET_X,
                    PanelDisplayGeometry.SIGN_WIDTH, PanelDisplayGeometry.SIGN_HEIGHT));
        }
        if (mount.hasNumber()) {
            screens.add(buildScreenBox(SurfaceControl.NUMBER, right, normal, depth, centerY,
                    colOffset - handed * PanelDisplayGeometry.NUMBER_OFFSET_X,
                    PanelDisplayGeometry.NUMBER_WIDTH, PanelDisplayGeometry.NUMBER_HEIGHT));
        }
        AABB envelope = base;
        for (ScreenBox screen : screens) {
            envelope = union(envelope, screen.box());
        }
        return new SurfaceGeometry(envelope, screens);
    }

    /**
     * Ray-picks the base panel box and any mounted exterior display screen boxes, resolving the
     * nearest hit and remapping to the occupied part cell when present (verbatim {@code PanelAttachmentSurface.pick}).
     */
    public static Optional<SurfacePick> pickDisplaySurface(
            Cell ownerCell,
            Face panelFacing,
            PanelDisplayColumnKind column,
            SurfaceGeometry geometry,
            AABB baseShapeBounds,
            Collection<Cell> occupiedPartCells,
            Vec from,
            Vec to) {
        return pickDisplaySurfaceBoxes(
                ownerCell,
                panelFacing,
                column,
                geometry,
                baseShapeBounds != null ? List.of(baseShapeBounds) : List.of(),
                occupiedPartCells,
                from,
                to);
    }

    /**
     * Ray-picks the base panel boxes and any mounted exterior display screen boxes, resolving the
     * nearest hit and remapping to the occupied part cell when present (verbatim {@code PanelAttachmentSurface.pick}).
     */
    public static Optional<SurfacePick> pickDisplaySurfaceBoxes(
            Cell ownerCell,
            Face panelFacing,
            PanelDisplayColumnKind column,
            SurfaceGeometry geometry,
            Collection<AABB> baseShapeBoxes,
            Collection<Cell> occupiedPartCells,
            Vec from,
            Vec to) {
        Objects.requireNonNull(ownerCell, "ownerCell");
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");

        RayBoxHit nearest = null;
        if (baseShapeBoxes != null) {
            for (AABB box : baseShapeBoxes) {
                if (box == null) continue;
                RayBoxHit hit = clipBox(box, ownerCell, from, to);
                if (hit == null) continue;
                if (nearest == null || hit.point().subtract(from).lengthSquared()
                        < nearest.point().subtract(from).lengthSquared()) {
                    nearest = hit;
                }
            }
        }
        SurfaceControl control = SurfaceControl.PANEL;

        for (ScreenBox screen : geometry.screens()) {
            RayBoxHit hit = clipBox(screen.box(), ownerCell, from, to);
            if (hit == null || hit.face() != screen.normal()) continue;
            if (nearest != null && nearest.point().subtract(from).lengthSquared()
                    <= hit.point().subtract(from).lengthSquared()) {
                continue;
            }
            nearest = hit;
            control = screen.control();
        }
        if (nearest == null) {
            return Optional.empty();
        }

        Cell targetCell = ownerCell;
        if (control != SurfaceControl.PANEL && isHorizontal(panelFacing) && column != null && occupiedPartCells != null) {
            Face right = clockwise(panelFacing);
            int dy = (int) Math.floor(nearest.point().y() - ownerCell.y());
            Cell candidate = new Cell(
                    ownerCell.x() + right.dx() * column.offset(),
                    ownerCell.y() + dy,
                    ownerCell.z() + right.dz() * column.offset());
            if (occupiedPartCells.contains(candidate)) {
                targetCell = candidate;
            }
        }
        return Optional.of(new SurfacePick(control, nearest.point(), nearest.face(), targetCell));
    }

    // =========================================================================
    // Packaged Model Element Rotation Helper (1:1 to PanelAttachmentGeometry)
    // =========================================================================

    /**
     * Applies Minecraft block-model element rotation around {@code axis} ({@code 'x'}, {@code 'y'},
     * or {@code 'z'}) to a 3-element point in {@code [0, 16]} pixel space (verbatim
     * {@code PanelAttachmentGeometry.rotate}). Horizontal ({@code 'y'}) rotations leave Y unchanged.
     */
    public static void rotateModelElementPoint(
            double[] p, char axis,
            double originX, double originY, double originZ,
            double angleDegrees, boolean rescale) {
        if (p == null || p.length < 3) {
            throw new IllegalArgumentException("Point array must have length >= 3");
        }
        char lower = Character.toLowerCase(axis);
        if (lower == 'y') return;
        int a;
        int b;
        double oa;
        double ob;
        if (lower == 'x') {
            a = 1;
            b = 2;
            oa = originY;
            ob = originZ;
        } else if (lower == 'z') {
            a = 0;
            b = 1;
            oa = originX;
            ob = originY;
        } else {
            return;
        }
        double angle = Math.toRadians(angleDegrees);
        double c = Math.cos(angle);
        double s = Math.sin(angle);
        double u = p[a] - oa;
        double v = p[b] - ob;
        double scale = rescale && Math.abs(c) > 1e-12 ? 1.0 / Math.abs(c) : 1.0;
        p[a] = (u * c - v * s) * scale + oa;
        p[b] = (u * s + v * c) * scale + ob;
    }

    // =========================================================================
    // Private Geometry Helpers
    // =========================================================================

    private static boolean hitSeries25(Point2D local, double cellLeft, List<String> fields, boolean reversed) {
        double[] measuredWidths = new double[5];
        for (int i = 0; i < 5; i++) {
            measuredWidths[i] = measureAttachmentText(SERIES25_PROFILES[i], fields.get(i), 8.0, 180.0, 0.0f).width();
        }
        return CarriageMarkingLayout.hitSeries25(local.x(), local.y(), cellLeft, measuredWidths, reversed);
    }

    private static boolean hitLine(Point2D point, double centerX, double bottomY, Size2D size) {
        return inRect(point.x(), point.y(), centerX, bottomY + size.height() / 2.0, size.width(), size.height());
    }

    private static boolean inRect(double x, double y, double centerX, double centerY, double width, double height) {
        return width > 0.0 && height > 0.0
                && Math.abs(x - centerX) <= width / 2.0 + EPS
                && Math.abs(y - centerY) <= height / 2.0 + EPS;
    }

    private static ScreenBox buildScreenBox(
            SurfaceControl control, Face right, Face normal, double depth,
            double y, double horizontal, double width, double height) {
        double x = 0.5 + right.dx() * horizontal;
        double z = 0.5 + right.dz() * horizontal;
        boolean normalAlongX = (normal == Face.EAST || normal == Face.WEST);
        AABB box = normalAlongX
                ? new AABB(depth - SCREEN_THICKNESS, y - height / 2.0, z - width / 2.0,
                           depth + SCREEN_THICKNESS, y + height / 2.0, z + width / 2.0)
                : new AABB(x - width / 2.0, y - height / 2.0, depth - SCREEN_THICKNESS,
                           x + width / 2.0, y + height / 2.0, depth + SCREEN_THICKNESS);
        return new ScreenBox(control, box, normal);
    }

    private static AABB union(AABB a, AABB b) {
        return new AABB(
                Math.min(a.minX(), b.minX()),
                Math.min(a.minY(), b.minY()),
                Math.min(a.minZ(), b.minZ()),
                Math.max(a.maxX(), b.maxX()),
                Math.max(a.maxY(), b.maxY()),
                Math.max(a.maxZ(), b.maxZ()));
    }

    /** Slab ray-AABB intersection for segment {@code [from, to]} against {@code localBox} shifted by {@code offset}. */
    private static RayBoxHit clipBox(AABB localBox, Cell offset, Vec from, Vec to) {
        double minX = localBox.minX() + offset.x();
        double minY = localBox.minY() + offset.y();
        double minZ = localBox.minZ() + offset.z();
        double maxX = localBox.maxX() + offset.x();
        double maxY = localBox.maxY() + offset.y();
        double maxZ = localBox.maxZ() + offset.z();

        // Starting inside the box matches MC AABB.clip returning origin with nearest opposing direction.
        if (from.x() >= minX && from.x() <= maxX
                && from.y() >= minY && from.y() <= maxY
                && from.z() >= minZ && from.z() <= maxZ) {
            Vec delta = to.subtract(from);
            Face insideFace = nearestFace(-delta.x(), -delta.y(), -delta.z());
            return new RayBoxHit(0.0, from, insideFace);
        }

        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double dz = to.z() - from.z();

        double tMin = 0.0;
        double tMax = 1.0;
        Face hitFace = null;

        // X slab
        if (Math.abs(dx) < RAY_EPS) {
            if (from.x() < minX || from.x() > maxX) return null;
        } else {
            double inv = 1.0 / dx;
            double t1 = (minX - from.x()) * inv;
            double t2 = (maxX - from.x()) * inv;
            Face enterFace = Face.WEST;
            if (t1 > t2) {
                double tmp = t1; t1 = t2; t2 = tmp;
                enterFace = Face.EAST;
            }
            if (t1 > tMin) {
                tMin = t1;
                hitFace = enterFace;
            }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        // Y slab
        if (Math.abs(dy) < RAY_EPS) {
            if (from.y() < minY || from.y() > maxY) return null;
        } else {
            double inv = 1.0 / dy;
            double t1 = (minY - from.y()) * inv;
            double t2 = (maxY - from.y()) * inv;
            Face enterFace = Face.DOWN;
            if (t1 > t2) {
                double tmp = t1; t1 = t2; t2 = tmp;
                enterFace = Face.UP;
            }
            if (t1 > tMin) {
                tMin = t1;
                hitFace = enterFace;
            }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        // Z slab
        if (Math.abs(dz) < RAY_EPS) {
            if (from.z() < minZ || from.z() > maxZ) return null;
        } else {
            double inv = 1.0 / dz;
            double t1 = (minZ - from.z()) * inv;
            double t2 = (maxZ - from.z()) * inv;
            Face enterFace = Face.NORTH;
            if (t1 > t2) {
                double tmp = t1; t1 = t2; t2 = tmp;
                enterFace = Face.SOUTH;
            }
            if (t1 > tMin) {
                tMin = t1;
                hitFace = enterFace;
            }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        if (hitFace == null || tMin < 0.0 || tMin > 1.0) {
            return null;
        }
        Vec hitPoint = new Vec(from.x() + dx * tMin, from.y() + dy * tMin, from.z() + dz * tMin);
        return new RayBoxHit(tMin, hitPoint, hitFace);
    }

    private static Face nearestFace(double x, double y, double z) {
        double ax = Math.abs(x);
        double ay = Math.abs(y);
        double az = Math.abs(z);
        if (ax >= ay && ax >= az) {
            return x >= 0.0 ? Face.EAST : Face.WEST;
        }
        if (ay >= ax && ay >= az) {
            return y >= 0.0 ? Face.UP : Face.DOWN;
        }
        return z >= 0.0 ? Face.SOUTH : Face.NORTH;
    }
}
