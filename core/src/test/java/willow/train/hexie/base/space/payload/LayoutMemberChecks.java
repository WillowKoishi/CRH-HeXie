package willow.train.hexie.base.space.payload;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.CustomArchiveParticipant;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceEditSession;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.itrains.ITrainsDragOp;
import willow.train.hexie.itrains.ITrainsService;

/** Exercise the same mixed layout through wire, movement, copying and archive deployment. */
public final class LayoutMemberChecks {
    public static void main(String[] args) throws IOException {
        if (!LayoutMemberChecks.class.desiredAssertionStatus()) throw new AssertionError("Enable assertions");
        var group = UUID.randomUUID();
        var head = new LayoutMember(group, 0, 2, "客室".repeat(341) + "AB");
        var tail = new LayoutMember(group, 1, 2, "");
        assert LayoutMember.decode(head.encode()).equals(head);
        assert LayoutMember.fromSave(head.encode().substring(0, 100)) == null;
        assert LayoutMember.fromSave("bad input") == null;
        var last = new LayoutMember(group, 255, 256, "");
        assert last.equals(LayoutMember.decode(last.encode()));
        for (var invalid : List.of("", "架".repeat(683))) {
            try {
                new LayoutMember(group, 0, 2, invalid);
                throw new AssertionError("Invalid recipe accepted");
            } catch (IllegalArgumentException expected) { }
        }
        var standard = new FreePlaceCellData(FreePlaceModel.ID_LUGGAGE_RACK, 90, 0, 0, .1f, 0, 0);
        var rack = standard.withMember(tail).withRackProfile(RackProfile.DUPLEX);
        var loaded = rack.withCargo("abc", "def");
        assert standard.typeTag() == CellPayload.TAG_FREE_PLACE;
        assert standard.withMember(tail).typeTag() == CellPayload.TAG_LINKED_FREE_PLACE;
        assert standard.withCargoFrom(loaded).typeTag() == CellPayload.TAG_LOADED_RACK;
        assert rack.typeTag() == CellPayload.TAG_PROFILED_RACK;
        assert loaded.transform(FreePlaceCellData.MirrorMode.FRONT_BACK, 0).rightCargo().equals("abc");
        assert standard.withCargoFrom(loaded).rackProfile().equals(RackProfile.STANDARD);
        assert loaded.withCargo("", "").equals(rack);
        assert rack.withCargoFrom(loaded).equals(loaded);
        for (var data : List.of(standard, standard.withCargoFrom(loaded), standard.withMember(tail),
                rack, loaded, rack.withMember(null), loaded.withRackProfile(RackProfile.FLAT).withMember(null),
                FreePlaceCellData.DEFAULT.withMember(head))) {
            assert data.equals(CellPayloadBinaryCodec.decode(CellPayloadBinaryCodec.encode(data)));
            assert data.equals(CustomBinaryCodec.decodeFreePlaceCell(CustomBinaryCodec.encodeFreePlaceCell(data)));
            assert java.util.Objects.equals(data.rotateCW(1).member(), data.member());
            assert data.rotateCW(1).rackProfile().equals(data.rackProfile());
            assert data.transform(FreePlaceCellData.MirrorMode.LEFT_RIGHT, 1).rackProfile().equals(data.rackProfile());
            var cfg = FreePlaceConfig.fromCellData(data);
            assert cfg.equals(CustomBinaryCodec.decodeFreePlace(CustomBinaryCodec.encodeFreePlace(cfg)));
            assert cfg.resetPose().rackProfile().equals(data.rackProfile());
        }
        var origin = new Cell(0, 0, 0);
        var edit = new FreePlaceEditSession(origin, FreePlaceConfig.fromCellData(loaded));
        var custom = new RackProfile(.67f, 17f, .23f);
        edit.setRackProfile(custom);
        assert edit.applyTextInputs("45", "9", "invalid", "0.25", "0", "0").rackProfile().equals(custom);
        assert edit.current().rotateCW(1).toCellData().rackProfile().equals(custom);
        var wall = new Cell(0, 0, 1);
        var w = new StickerData.StickerEntry(UUID.randomUUID(), wall, Face.NORTH, StickerData.StickerMode.WINDOW,
                WindowMechanics.defaults(WindowMotion.Style.DOUBLE_LIFT), StickerData.DecalParams.DEFAULT, 1).withMember(head);
        assert w.equals(CustomBinaryCodec.decodeSticker(CustomBinaryCodec.encodeSticker(w)));
        assert w.withNewId(UUID.randomUUID()).member() == null;
        assert w.toAttachmentPayload().rotateCW(2).member().equals(head);
        assert WindowMechanics.withMotion(w, w.window().motion().withOpening(false, .25f)).member().equals(head);
        var drag = ITrainsDragOp.MoveSticker.forStatic(origin, w.id(), .125f, .25f);
        assert ITrainsService.applyStickerDragEntry(drag, w).orElseThrow().member() == null;

        var blocks = Map.of(origin, new BlockStateData(FreePlaceModel.LUGGAGE_RACK.blockId()).withPayload(rack));
        var windows = Map.of(wall, List.of(AttachmentData.sticker(w.toAttachmentPayload())));
        var region = new BlockSpaceOps.RegionSnapshot(blocks, windows);
        var copied = BlockSpaceOps.copyAndRotate(region, origin, origin, 1, true);
        var copy = copied.blocks().get(origin).payloadAs(FreePlaceCellData.class).orElseThrow().member();
        assert copied.blocks().get(origin).payloadAs(FreePlaceCellData.class).orElseThrow().rackProfile().equals(RackProfile.DUPLEX);
        assert !copy.group().equals(group);
        assert copy.group().equals(copied.attachments().values().iterator().next().get(0)
                .payloadAs(StickerAttachmentPayload.class).orElseThrow().member().group());

        var section = new ArchiveParticipant.SectionData(blocks, windows, Set.of());
        var saved = CustomArchiveParticipant.decodeSection(CustomArchiveParticipant.encodeSection(section));
        var copies = new ArchiveParticipant.AttachmentCopies();
        var groups = new HashSet<>(Set.of(group));
        for (int i = 0; i < 2; i++) {
            var space = new CarriageBlockSpace(UUID.randomUUID(), 1, Map.of(wall, new BlockStateData(BlockId.hexie("panel"))));
            new CustomArchiveParticipant().expand(ArchiveParticipant.ExpandContext.ofCanonical(space, copies), saved);
            var deployed = space.getBlock(origin).payloadAs(FreePlaceCellData.class).orElseThrow();
            assert deployed.rackProfile().equals(RackProfile.DUPLEX);
            var member = deployed.member();
            assert groups.add(member.group());
            var id = space.attachmentsAt(wall).iterator().next().attachmentId();
            assert !id.equals(w.id());
            assert space.setWindowOpening(id, .125f, .5f);
            var reopened = space.attachment(id).orElseThrow().payloadAs(StickerAttachmentPayload.class).orElseThrow();
            assert reopened.member().group().equals(member.group());
            assert reopened.member().recipe().equals(head.recipe());
        }
    }
}
