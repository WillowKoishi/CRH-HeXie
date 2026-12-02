package willow.train.hexie.core.itrains;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.sticker.StickerEntry;

/**
 * Pure vanilla/core snapshot of an assembled dynamic carriage captured on the client
 * for 3D CarriageFlow previewing and planar Sticker / FreePlace dragging inside iTrains Overview.
 */
public record LiveCarriageFlowSnapshot(
        int width,
        int height,
        int length,
        BlockPos originOffset,
        int contentHash,
        List<Cell> cells,
        List<StickerItem> stickers,
        List<FreePlaceItem> freePlaces) {

    public record Cell(
            BlockPos pos,
            BlockState state,
            @Nullable CompoundTag nbt,
            boolean shell,
            BlockPos rootPos,
            List<iTrainsCategory> editableCategories) {

        public Cell {
            pos = pos.immutable();
            rootPos = rootPos == null ? pos : rootPos.immutable();
            editableCategories = editableCategories == null || editableCategories.isEmpty()
                    ? List.of()
                    : List.copyOf(editableCategories);
        }

        public boolean editable() {
            return !editableCategories.isEmpty();
        }
    }

    /** Contraption-attached Sticker (随心贴: custom window or decal) in normalized CarriageFlow coordinates. */
    public record StickerItem(
            StickerEntry entry,
            BlockPos normAnchorPos,
            boolean shell) {
        public StickerItem {
            normAnchorPos = normAnchorPos.immutable();
        }
    }

    /** Contraption-attached FreePlace (随心放) block entity with its inferred support plane normal. */
    public record FreePlaceItem(
            BlockPos rawPos,
            BlockPos normPos,
            BlockState state,
            FreePlaceConfig config,
            Direction planeNormal,
            boolean shell) {
        public FreePlaceItem {
            rawPos = rawPos.immutable();
            normPos = normPos.immutable();
            planeNormal = planeNormal == null ? Direction.UP : planeNormal;
        }
    }

    public LiveCarriageFlowSnapshot {
        width = Math.max(1, width);
        height = Math.max(1, height);
        length = Math.max(1, length);
        originOffset = originOffset == null ? BlockPos.ZERO : originOffset.immutable();
        cells = cells == null ? List.of() : List.copyOf(cells);
        stickers = stickers == null ? List.of() : List.copyOf(stickers);
        freePlaces = freePlaces == null ? List.of() : List.copyOf(freePlaces);
    }

    public boolean isEmpty() {
        return cells.isEmpty();
    }
}
