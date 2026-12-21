package willow.train.hexie.signage;

import java.util.List;
import java.util.Map;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;

/** Static signs shared by the CarriageFlow and iTrains previews. Coordinates stay local to the car. */
public record PreviewSignage(String id, long group, long revision, Cell pos, Face facing) {
    private static final AABB FULL_BLOCK = new AABB(0, 0, 0, 1, 1, 1);

    public record MarkingSurface(PanelMarkingProfile profile, double depth, double harmonyOffsetY) {
        public static MarkingSurface of(PanelMarkingProfile profile) {
            return new MarkingSurface(profile, profile.markingDepth(), profile.harmonyOffsetY());
        }
    }

    /** Model-backed panels can have a different facing and depth than the block that owns the data. */
    public interface PanelGeometry {
        AABB bounds();
        int slots();
        Face facing();
        double depth();
        double harmonyOffsetY();

        default MarkingSurface markings(PanelMarkingProfile inferred) {
            return new MarkingSurface(inferred, depth(), harmonyOffsetY());
        }
    }

    /** Skip the surface ID and pose work entirely for ordinary blocks. */
    public static boolean hasArtwork(BlockId block, CellPayload payload) {
        return payload instanceof SignageCellData || payload instanceof HeadCellData.Crh2Head
                || payload instanceof HeadCellData.Ss7dHead || ITrainsPresets.ENDFACE_25G_ID.equals(block)
                || payload instanceof CouplerCellData c && c.endFace25g().isPresent();
    }

    public void emit(BlockId block, Map<String, String> properties, CellPayload payload,
                     PanelGeometry geometry, List<VectorTextSurface> out) {
        if (payload instanceof SignageCellData.CarriageNoSign no) {
            // The payload owns the left/right flag on this sign.
            out.add(SignageSurfaceEmitter.buildCarriageNoSignSurface(id + "_cn", group, revision, pos, facing, no));
        } else if (payload instanceof SignageCellData.CarriageTypeSign type) {
            boolean reversed = "true".equals(properties.get("open"));
            out.add(SignageSurfaceEmitter.buildCarriageTypeSignSurface(
                    id + "_ct", group, revision, pos, facing, reversed, type));
        } else if (payload instanceof SignageCellData.LacqueredBoard board) {
            out.add(SignageSurfaceEmitter.buildLacqueredBoardSurface(
                    id + "_lb", group, revision, pos, facing, board));
        } else if (payload instanceof SignageCellData.TrainSpeedSign speed) {
            String raw = properties.getOrDefault("slab_type", properties.get("type"));
            var slab = SignagePanelEnums.SlabTypes.fromName(raw, SignagePanelEnums.SlabTypes.S25B);
            out.add(SignageSurfaceEmitter.buildTrainSpeedSignSurface(
                    id + "_ts", group, revision, pos, facing, slab.usesUpperSpeedSignHeight(), speed));
        } else if (payload instanceof SignageCellData.VehicleMarkingPanel panel) {
            if (panel.hasMarkings()) out.add(marking(block, geometry, panel));
            number(block, properties, geometry, panel.carriageNumber(), out);
        } else if (payload instanceof SignageCellData.PassengerPanel panel) {
            number(block, properties, geometry, panel.carriageNumber(), out);
        } else {
            endPlates(block, payload, out);
        }
    }

    private void endPlates(BlockId block, CellPayload payload, List<VectorTextSurface> out) {
        if (payload instanceof HeadCellData.Crh2Head head) {
            if (!head.number().isBlank()) {
                out.addAll(HeadPlateSurfaceEmitter.buildCrh2aHeadNumberSurfaces(
                        id + "_crh2", group, revision, pos, facing, head.number()));
            }
        } else if (payload instanceof HeadCellData.Ss7dHead head) {
            out.addAll(HeadPlateSurfaceEmitter.buildSs7dNumberPlateSurfaces(
                    id + "_ss7d", group, revision, pos, facing, head.digits(), head.depotLabel(),
                    head.endLabel(), head.depotVisible(), head.hasSidePlates()));
        } else if (payload instanceof CouplerCellData coupler && coupler.endFace25g().isPresent()) {
            var m = coupler.endFace25g().get();
            endFace(new SignDataModels.EndFace25gMarkings(
                    m.depot(), m.capacity(), m.tareWeight(), m.loadWeight(), m.totalLength(),
                    m.conversionLength(), m.endNumber(), m.repairDates(), m.repairUnits(), m.emblemColor()), out);
        } else if (ITrainsPresets.ENDFACE_25G_ID.equals(block)) {
            endFace(SignDataModels.EndFace25gMarkings.DEFAULT, out);
        }
    }

    private void endFace(SignDataModels.EndFace25gMarkings data, List<VectorTextSurface> out) {
        out.addAll(HeadPlateSurfaceEmitter.buildCarriage25gEndFaceSurfaces(
                id + "_ef25g", group, revision, pos, facing, data));
    }

    private RenderPose root(PanelGeometry geo) {
        return SignageSurfaceEmitter.blockFacingPose(pos, geo == null ? facing : geo.facing());
    }

    private VectorTextSurface marking(BlockId block, PanelGeometry geo, SignageCellData.VehicleMarkingPanel panel) {
        var profile = PanelMarkingProfile.inferFromModelName(block.path());
        var surface = geo == null ? MarkingSurface.of(profile) : geo.markings(profile);
        return SignageSurfaceEmitter.buildVehicleMarkingSurface(id + "_vm", group, revision, root(geo),
                geo == null ? FULL_BLOCK : geo.bounds(), geo == null ? 1 : geo.slots(),
                surface.depth(), surface.harmonyOffsetY(), surface.profile(), panel);
    }

    private void number(BlockId block, Map<String, String> properties, PanelGeometry geo,
                        String text, List<VectorTextSurface> out) {
        if (text.isBlank()) return;
        var mount = PanelDisplayLayout.numberLayout(block, properties);
        if (!mount.hasNumber()) return;
        var column = SignagePanelEnums.PanelDisplayColumnKind.fromName(properties.get("display_column"));
        double offset = mount.numberLeft() ? -PanelDisplayGeometry.NUMBER_OFFSET_X : PanelDisplayGeometry.NUMBER_OFFSET_X;
        double top = geo == null ? FULL_BLOCK.maxY() : geo.bounds().maxY();
        double depth = geo == null ? 1.0 / 16.0 : geo.depth();
        RenderPose pose = root(geo).compose(RenderPose.translated(
                0.5 + column.offset() + offset, top - PanelDisplayGeometry.DISPLAY_TOP_INSET,
                depth + PanelDisplayGeometry.SURFACE_THICKNESS + 0.002));
        var info = new SignDataModels.PassengerDisplayInfo("", "", "", "", text);
        out.add(SignageSurfaceEmitter.buildPassengerDisplaySurface(id + "_en", group, revision, pose, info, true, 0.0));
    }
}
