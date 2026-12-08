package willow.train.hexie.running.bogey;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java API-4 {@link ArchiveParticipant} ({@code "hexie:bogey_attachments"}) packing and
 * expanding arbitrary-block {@link BogeyAttachmentPayload} attachments across Assembly Bench
 * capture, {@code .crh} v3.1 archives, and live carriage deployment.
 */
public final class BogeyArchiveParticipant implements ArchiveParticipant {
    public static final String SECTION_ID = "hexie:bogey_attachments";

    @Override
    public String id() {
        return SECTION_ID;
    }

    @Override
    public SectionData extract(ExtractContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        Map<Cell, List<AttachmentData>> outAttachments = new LinkedHashMap<>();
        int cwSteps = ctx.cwSteps();
        int packSteps = ArchiveParticipant.inverseCwSteps(cwSteps);
        Cell origin = ctx.origin();
        for (Cell localCell : ctx.relativeCells()) {
            Cell worldCell = BlockSpaceOps.toWorldCell(origin, localCell, cwSteps);
            Collection<AttachmentData> atts = ctx.sourceSpace().attachmentsAt(worldCell);
            if (atts == null || atts.isEmpty()) continue;
            List<AttachmentData> bogeys = null;
            for (AttachmentData att : atts) {
                if (att == null || !(att.payload() instanceof BogeyAttachmentPayload bp)) continue;
                BogeyAttachmentPayload canonical = bp.rotateCW(packSteps, localCell);
                if (bogeys == null) bogeys = new ArrayList<>(1);
                bogeys.add(AttachmentData.bogey(canonical));
            }
            if (bogeys != null) {
                outAttachments.put(localCell, List.copyOf(bogeys));
            }
        }
        return outAttachments.isEmpty() ? SectionData.EMPTY : new SectionData(Map.of(), outAttachments, Set.of());
    }

    @Override
    public void expand(ExpandContext ctx, SectionData data) {
        Objects.requireNonNull(ctx, "ctx");
        if (data == null || data.attachments().isEmpty()) return;
        int cwSteps = ctx.cwSteps();
        Cell origin = ctx.origin();
        for (Map.Entry<Cell, List<AttachmentData>> entry : data.attachments().entrySet()) {
            Cell localCell = entry.getKey();
            Cell targetCell = BlockSpaceOps.toWorldCell(origin, localCell, cwSteps);
            for (AttachmentData att : entry.getValue()) {
                if (att == null || !(att.payload() instanceof BogeyAttachmentPayload bp)) continue;
                BogeyAttachmentPayload expanded = bp.rotateCW(cwSteps, targetCell).withNewId(UUID.randomUUID());
                ctx.targetSpace().putAttachment(targetCell, AttachmentData.bogey(expanded));
            }
        }
    }
}
