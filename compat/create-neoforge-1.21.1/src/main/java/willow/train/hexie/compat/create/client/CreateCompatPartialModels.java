package willow.train.hexie.compat.create.client;

import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import willow.train.hexie.compat.create.HexieCreateCompatMod;

/** Flywheel partial models owned by the Create compatibility module. */
public final class CreateCompatPartialModels {
    public static final PartialModel HX_SIGNAL_HOUSING =
            PartialModel.of(HexieCreateCompatMod.hexieId("block/hx_semaphore/hx_shunting_signal"));
    public static final PartialModel HX_SIGNAL_WHITE_GLOW =
            PartialModel.of(HexieCreateCompatMod.hexieId("block/hx_semaphore/signal_white_glow"));

    private CreateCompatPartialModels() {}

    public static void init() {
        // Trigger static initialization so Flywheel registers these partial models before baking.
    }
}
