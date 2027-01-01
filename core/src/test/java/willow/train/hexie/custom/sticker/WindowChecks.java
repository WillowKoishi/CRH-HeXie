package willow.train.hexie.custom.sticker;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.payload.AttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.protocol.CustomBinaryCodec;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.protocol.WindowProtocol;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerEditorController.WindowField;

public final class WindowChecks {
    private static final Cell CELL = new Cell(-12, 2, 3);
    private static final UUID ID = new UUID(4, 8), CAR = new UUID(1, 2);

    private static StickerEntry entry(WindowParams params) {
        return new StickerEntry(ID, CELL, Face.EAST, StickerMode.WINDOW, params, null, 5);
    }

    // Construct the old unextended record independently from today's writer and factory defaults.
    private static void legacy() throws Exception {
        var old = ByteBuffer.allocate(99).put((byte) 1).putLong(4).putLong(8).put((byte) 0).put((byte) 5)
                .putInt(-12).putInt(2).putInt(3).putInt(0x999999).putInt(0).putFloat(.38f)
                .putFloat(.095f).putFloat(.185f).putFloat(1.185f).putFloat(1.185f)
                .putFloat(-.063f).putFloat(-.188f).putInt(0).putFloat(1).putFloat(1)
                .putFloat(0).putFloat(0).putFloat(0).putLong(5).array();
        var payload = entry(WindowParams.LEGACY).toAttachmentPayload();
        assert CellPayloadBinaryCodec.decodeAttachment(old).equals(payload);
        assert Arrays.equals(old, CellPayloadBinaryCodec.encodeAttachment(payload));
    }

    private static void persistence(WindowParams w) throws Exception {
        var e = entry(w);
        var p = e.toAttachmentPayload();
        assert p.equals(CellPayloadBinaryCodec.decodeAttachment(CellPayloadBinaryCodec.encodeAttachment(p)));
        assert e.equals(CustomBinaryCodec.decodeSticker(CustomBinaryCodec.encodeSticker(e)));
        var upsert = CustomBinaryCodec.encodeStickerUpsert(new CustomNetOps.StickerUpsertMsg(e));
        assert CustomBinaryCodec.peekStickerHeader(upsert).mode() == StickerMode.WINDOW;
        assert e.equals(CustomBinaryCodec.decodeStickerUpsert(upsert).entry());
        var car = CustomBinaryCodec.encodeCarriageStickerUpsert(new CustomNetOps.CarriageStickerUpsertMsg(CAR, e, null));
        assert CustomBinaryCodec.peekCarriageStickerHeader(car).carriageId().equals(CAR);
        assert e.equals(CustomBinaryCodec.decodeCarriageStickerUpsert(car).entry());
        var chunk = new CustomNetOps.StickerChunkSyncMsg("overworld", -1, 0, 9, List.of(e, entry(WindowParams.LEGACY)));
        assert CustomBinaryCodec.decodeStickerChunkSync(CustomBinaryCodec.encodeStickerChunkSync(chunk)).equals(chunk);
        for (var rot : StickerTransform.Rotation90.values()) {
            for (var mirror : StickerTransform.MirrorAxis.values()) {
                assert StickerTransform.transform(e, rot, mirror).window().motion().equals(w.motion());
            }
            assert p.rotateCW(rot.quarterTurns()).window().motion().equals(w.motion());
        }
        for (var field : StickerEditorController.WindowField.values()) {
            assert StickerEditorController.stepWindowParam(w, field, 1).motion().equals(w.motion());
            assert StickerEditorController.parseWindowField(w, field, field.isColor() ? "000000" : "0.3")
                    .motion().equals(w.motion());
        }
        boolean fixed = w.motion().style() == Style.SEALED;
        assert (e.toChannelFSubmission(1, 2).parameters().get("glassAlpha") > 0) == fixed;
        if (!fixed) assert p.typeTag() == AttachmentPayload.TAG_WINDOW_MOTION;
    }

    private static void openings() {
        var w = WindowMechanics.defaults(Style.DOUBLE_LIFT);
        assert entry(w).toChannelFSubmission(1, 2).parameters().get("cornerRadius") == 0;
        assert entry(w).toChannelFSubmission(1, 2).parameters().get("frameSide") == -1;
        assert entry(w.withMotion(w.motion().withInwardPositive(true)))
                .toChannelFSubmission(1, 2).parameters().get("frameSide") == 1;
        assert !entry(w.withMotion(WindowMotion.SEALED)).toChannelFSubmission(1, 2).parameters().containsKey("frameSide");
        assert w.withMotion(WindowMotion.SEALED).effectiveCornerRadius() == w.cornerRadius() && w.cornerRadius() > 0;
        var live = w.motion().withOpening(false, .36f).withOpening(true, .68f);
        var half = WindowMechanics.convert(live, Style.HALF_LIFT);
        assert half.inner() == .72f;
        assert WindowMechanics.convert(half, Style.DOUBLE_LIFT).outer() == .36f;
        var car = new CarriageBlockSpace(CAR);
        car.putAttachment(CELL, AttachmentData.sticker(entry(w).toAttachmentPayload()));
        long revision = car.revision();
        assert car.setWindowOpening(ID, live.inner(), live.outer());
        assert car.revision() == revision && !car.hasPendingCellChanges();
        assert car.attachment(ID).orElseThrow().payload().equals(entry(w.withMotion(live)).toAttachmentPayload());
        var base = entry(w);
        var actual = WindowMechanics.withMotion(base, live);
        assert WindowEditMerge.sameStructure(base, actual);
        var edit = base.withWindow(w.withMotion(w.motion().withOpening(true, .8f)));
        var result = WindowEditMerge.mergeOpenings(base, actual, edit);
        assert result.window().motion().outer() == .8f && result.window().motion().inner() == .36f;
        assert !WindowEditMerge.sameStructure(edit, actual);
        assert !WindowMechanics.canLean(w.withMotion(live.withOpening(true, 0)));
        for (UUID carId : new UUID[]{null, CAR}) {
            var target = new WindowProtocol.Target("minecraft:overworld", carId, ID, CELL, Face.EAST, 5);
            var drag = new WindowProtocol.Drag(target, true, .9f, new Vec(-11, 2.5, 3.5), 99, true);
            var update = new WindowProtocol.Opening(target, .2f, .3f, 99, false);
            byte[] encoded = WindowProtocol.DRAG.encode(drag);
            assert encoded.length < 128 && WindowProtocol.DRAG.decode(encoded).equals(drag);
            assert WindowProtocol.OPENING.decode(WindowProtocol.OPENING.encode(update)).equals(update);
            try {
                WindowProtocol.DRAG.decode(Arrays.copyOf(encoded, encoded.length - 1));
                throw new AssertionError("truncated operation accepted");
            } catch (IllegalArgumentException expected) { /* required */ }
        }
    }

    private static void doubleLiftPlacement() throws Exception {
        var fresh = WindowMechanics.defaults(Style.DOUBLE_LIFT);
        assert fresh.motion().inner() == .5f && fresh.motion().outer() == 0;
        assert WindowMechanics.openingHeight(fresh) == 0 && !WindowMechanics.canLean(fresh);
        var tool = new StickerEditorController();
        var id = WindowMechanics.itemId(Style.DOUBLE_LIFT);
        var point = StickerPlaneMath.faceCenter(CELL, Face.EAST);
        for (var source : List.of(Style.SEALED, Style.HALF_LIFT, Style.INWARD_TILT)) {
            var custom = WindowMechanics.defaults(source).withSize(1.375f, .875f);
            custom = custom.withMotion(custom.motion().withHinge(.71f).withInwardPositive(true));
            tool.state().setWindowParams(custom);
            tool.handleToolUseAir(id);
            var expected = custom.withMotion(new WindowMotion(Style.DOUBLE_LIFT, .5f, 0, .71f, true));
            assert tool.state().windowParams().equals(expected);
            assert WindowMechanics.convert(custom.motion(), Style.DOUBLE_LIFT).inner() == 0;
            for (var w : List.of(expected, expected.withMotion(expected.motion().withOpening(false, 0)),
                    expected.withMotion(expected.motion().withOpening(false, .2f).withOpening(true, .85f)))) {
                tool.state().setWindowParams(w);
                tool.handleToolUseAir(id);
                assert WindowMechanics.placementMotion(w.motion(), Style.DOUBLE_LIFT).equals(w.motion());
                for (boolean snap : new boolean[]{false, true}) {
                    var preview = tool.activePreviewOrEditing(StickerMode.WINDOW, CELL, Face.EAST, point, snap);
                    var placed = (StickerEditorController.InteractionOutcome.PlaceWindow)
                            tool.handleToolUseOnBlock(id, CELL, Face.EAST, point, false, snap);
                    assert preview.window().motion().equals(w.motion());
                    assert placed.entry().window().equals(preview.window());
                }
                persistence(w);
            }
        }
    }

    private static void numericEdits() {
        var base = WindowMechanics.defaults(Style.INWARD_TILT).withOffset(.3125f, -.15625f);
        var form = new StickerEditorController.WindowNumberInput(base);
        var w = form.edit(base, WindowField.FRAME_THICKNESS, "0.05555").orElseThrow();
        w = form.edit(w, WindowField.CORNER_RADIUS, "0.18555").orElseThrow();
        for (var field : List.of(WindowField.WIDTH, WindowField.HEIGHT)) {
            for (var partial : List.of("", "-", ".", "0", "0.", "0.01", "NaN")) {
                assert form.edit(w, field, partial).isEmpty();
            }
            w = form.edit(w, field, "0.1").orElseThrow();
            assert w.frameThickness() == .05f && w.cornerRadius() == .05f;
            w = form.edit(w, field, "0,90").orElseThrow();
            assert w.frameThickness() == .05555f && w.cornerRadius() == .18555f;
        }
        assert w.width() == .9f && w.height() == .9f && w.motion().equals(base.motion());
        assert w.offsetU() == base.offsetU() && w.offsetV() == base.offsetV();
    }

    public static void main(String[] args) throws Exception {
        if (!WindowChecks.class.desiredAssertionStatus()) throw new AssertionError("Run with -ea");
        legacy();
        openings();
        numericEdits();
        doubleLiftPlacement();
        var controller = new StickerEditorController();
        for (Style s : Style.values()) {
            String id = WindowMechanics.itemId(s);
            assert StickerMode.fromItemId(id) == StickerMode.WINDOW;
            controller.handleToolUseAir(id);
            var w = WindowMechanics.defaults(s);
            assert controller.state().windowParams().equals(w);
            if (s != Style.DOUBLE_LIFT) assert w.width() == 1.134f && w.height() == 1.084f && w.frameThickness() == .055f;
            persistence(w.withMotion(new WindowMotion(s, .4f, .62f, .22f, true)));
        }
        for (var preset : WindowPreset.values()) {
            var w = preset.apply(WindowParams.LEGACY.withOffset(.4f, -.3f));
            assert w.motion().hinge() == .62f && w.offsetU() == .4f && w.offsetV() == -.3f;
            persistence(w.withMotion(w.motion().withOpening(false, .8f).withHinge(.33f)));
        }
        WindowLeanPathTest.main(args);
        willow.train.hexie.packs.WindowProfileChecks.run();
        WindowSashMeshTest.main(args);
        System.out.println("Window checks passed: legacy and current codecs, variants, live edits, meshes and camera.");
    }
}
