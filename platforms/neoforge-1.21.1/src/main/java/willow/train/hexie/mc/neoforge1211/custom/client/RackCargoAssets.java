package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.LinkedHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import willow.train.hexie.custom.freeplace.LuggageRackDisplay;
import willow.train.hexie.mc.neoforge1211.custom.LuggageRackStorage;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeItemMeshCompiler;

/** Client-only inventory decoding. Never expose a mutable stack to the scene or render backend. */
final class RackCargoAssets {
    private static final LinkedHashMap<String, Entry> SLOTS = new LinkedHashMap<>(64, .75f, true);
    private static final LinkedHashMap<Key, Visual> MODELS = new LinkedHashMap<>(64, .75f, true);
    private static Level world;
    private static long generation;

    private RackCargoAssets() {}

    // Resolve overrides before sharing geometry across stack counts.
    private record Key(ItemStack stack, BakedModel model) {
        @Override public int hashCode() {
            return 31 * System.identityHashCode(model) + ItemStack.hashItemAndComponents(stack);
        }
        @Override public boolean equals(Object other) {
            return other instanceof Key k && model == k.model && ItemStack.isSameItemSameComponents(stack, k.stack);
        }
    }

    record Visual(LuggageRackDisplay display, LuggageRackDisplay.Fit fit) {}
    record Entry(ItemStack stack, Visual visual) {}
    private static final Entry EMPTY = new Entry(ItemStack.EMPTY, new Visual(null, LuggageRackDisplay.CUBE));

    static void clear() {
        generation++;
        SLOTS.clear();
        MODELS.clear();
        world = null;
    }

    static long generation() { return generation; }

    static LuggageRackDisplay display(String cargo) {
        if (!RenderSystem.isOnRenderThread()) return null;
        return get(Minecraft.getInstance().level, cargo).visual().display();
    }

    static Entry get(Level level, String value) {
        if (level == null || value.isEmpty()) return EMPTY;
        if (world != level) {
            clear();
            world = level;
        }
        var entry = SLOTS.get(value);
        if (entry != null) return entry;
        try {
            var stack = LuggageRackStorage.decode(value, level.registryAccess());
            var model = Minecraft.getInstance().getItemRenderer().getModel(stack, level, null, 0);
            var key = new Key(stack, model);
            var visual = MODELS.get(key);
            if (visual == null) {
                visual = prepare(stack, model);
                if (MODELS.size() >= 512) MODELS.pollFirstEntry();
                MODELS.put(key, visual);
            }
            entry = new Entry(stack, visual);
        } catch (IllegalArgumentException unavailable) {
            entry = EMPTY;
        }
        if (SLOTS.size() >= 1024) SLOTS.pollFirstEntry();
        SLOTS.put(value, entry);
        return entry;
    }

    private static Visual prepare(ItemStack stack, BakedModel model) {
        if (willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents.isSuitcase(stack)) {
            var style = willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents.style(stack);
            var pose = willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents.rackPose(stack)
                    .orElse(willow.train.hexie.luggage.SuitcaseRackPose.DEFAULT);
            var display = LuggageRackDisplay.forSuitcase(style, pose);
            return new Visual(display, LuggageRackDisplay.CUBE);
        }
        try {
            var compiled = NeoForgeItemMeshCompiler.compile(stack, model);
            if (compiled != null) {
                var display = LuggageRackDisplay.of(compiled.mesh(), compiled.flat());
                return new Visual(display, display.fit());
            }
        } catch (RuntimeException unsupported) {
            com.mojang.logging.LogUtils.getLogger().debug("Using native display for {}", stack.getItem(), unsupported);
        }
        return new Visual(null, model.isGui3d() ? LuggageRackDisplay.CUBE : LuggageRackDisplay.SPRITE);
    }
}
