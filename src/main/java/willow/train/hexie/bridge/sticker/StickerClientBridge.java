package willow.train.hexie.bridge.sticker;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.core.sticker.StickerEntry;
import willow.train.hexie.core.sticker.StickerPlaneMath;
import willow.train.hexie.core.sticker.StickerMode;

/** Client-side tool interactions, mode selector UI, and free-camera window editor hooks. */
public interface StickerClientBridge {
    /** Uses the integrated server as the authoritative source for single-player schematic exports. */
    default Level schematicExportSource(Level sourceLevel) { return sourceLevel; }

    void openSettingsScreen(StickerMode mode);

    boolean handleRightClickBlock(BlockPos pos, Direction facing, Vec3 hitLocation, StickerMode mode);

    boolean handleBrushRemove(BlockPos pos, Direction facing);

    boolean isFreeCamActive();

    StickerEntry activePreviewOrEditing();

    StickerPlaneMath.PrecisionSnap activePrecisionSnap();

    /** 0=NONE, 1=UP, 2=DOWN, 3=LEFT, 4=RIGHT */
    int activeGizmoAxis();
}
