package willow.train.hexie.mc.neoforge1211.carbody;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.animation.part.LinearChaser;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/** Z7 OBJ end-face door BlockEntity backed by `:core` Z4 {@link LinearChaser}. */
public class OBJRenderableEndFaceEntity extends HexieBlockEntity {
    private final LinearChaser chaser = new LinearChaser();
    public float counter = 0.0f;
    public boolean isDoorOpen;
    public boolean isRotateDoor;

    public OBJRenderableEndFaceEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCarbodyRegistries.OBJ_RENDERABLE_END_FACE_BE.get(), pos, state);
        if (state.getBlock() instanceof OBJRenderableEndFaceBlock block) {
            this.isRotateDoor = block.isRotateDoor();
            this.isDoorOpen = block.isOpen(state);
        }
        chaser.reset(isDoorOpen ? 1.0f : 0.0f);
        counter = isDoorOpen ? 1.0f : 0.0f;
    }

    public float progress(float partial) { return chaser.value(partial); }

    public DoorModelLocations getDoorModelLocations() {
        return ((OBJRenderableEndFaceBlock) getBlockState().getBlock()).getDoorModelLocations();
    }

    public void setOpen(boolean open) { this.isDoorOpen = open; }

    @Override
    public void tick() {
        if (level == null) return;
        this.isDoorOpen = getBlockState().getValue(DoorBlock.OPEN);
        chaser.advance(isDoorOpen ? 1.0f : 0.0f, 0.075f);
        counter = chaser.value(1.0f);
    }
}
