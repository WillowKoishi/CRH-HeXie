package willow.train.hexie.mc.neoforge1211.omniconsole;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;

/**
 * Decoupled client-side UI hooks for the Customizable Driving Console so dedicated servers never
 * class-load any {@code net.minecraft.client.*} types.
 */
public final class OmniConsoleClientHooks {
    private static volatile BiConsumer<BlockPos, String> editorOpener = (pos, selectedUid) -> {};
    private static volatile Consumer<BlockPos> renderInvalidator = pos -> {};

    private OmniConsoleClientHooks() {}

    public static void setEditorOpener(BiConsumer<BlockPos, String> opener) {
        editorOpener = opener != null ? opener : (pos, uid) -> {};
    }

    public static void setRenderInvalidator(Consumer<BlockPos> invalidator) {
        renderInvalidator = invalidator != null ? invalidator : pos -> {};
    }

    public static void openEditor(BlockPos pos) {
        openEditor(pos, null);
    }

    public static void openEditor(BlockPos pos, String selectedUid) {
        if (pos != null) editorOpener.accept(pos, selectedUid);
    }

    public static void invalidateRender(BlockPos pos) {
        if (pos != null) renderInvalidator.accept(pos);
    }
}
