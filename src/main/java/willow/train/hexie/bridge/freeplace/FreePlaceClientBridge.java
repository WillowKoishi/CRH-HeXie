package willow.train.hexie.bridge.freeplace;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceSurface;

/** Client-side UI, placement preview, and Ctrl 16x16 precision grid hooks for Free Place (随心放). */
public interface FreePlaceClientBridge {
    record PlacementPreview(
            BlockPos clickedPos,
            Direction clickedFace,
            BlockPos placePos,
            FreePlaceConfig config,
            boolean gridSnap,
            int gridU,
            int gridV,
            FreePlaceSurface surface
    ) {}

    void openEditScreen(BlockPos pos);

    boolean handlePlaceBlock(BlockPos clickedPos, Direction clickedFace, Vec3 hitLocation, InteractionHand hand);

    default boolean handlePlaceAir(InteractionHand hand) {
        return false;
    }

    PlacementPreview activePreview();
}
