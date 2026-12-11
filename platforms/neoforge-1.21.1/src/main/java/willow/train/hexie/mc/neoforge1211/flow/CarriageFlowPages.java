package willow.train.hexie.mc.neoforge1211.flow;

import com.google.gson.*;
import java.io.Reader;
import java.util.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;

/** Resource-pack page bindings. Registry IDs, never translated tab names, identify targets. */
public final class CarriageFlowPages {
    public record Page(ResourceLocation tab, List<ResourceLocation> carriages, boolean preview, boolean switchable) {}
    private static Map<ResourceLocation, Page> pages = Map.of();
    private CarriageFlowPages() {}

    public static Page get(ResourceLocation tab) {
        return tab == null ? null : pages.get(tab);
    }

    public static Collection<Page> all() { return pages.values(); }

    public static void reload(ResourceManager resources) {
        Map<ResourceLocation, Page> loaded = new LinkedHashMap<>();
        var files = resources.listResources("carriage_ui/pages", id -> id.getPath().endsWith(".json"));
        files.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString))).forEach(entry -> {
            try (Reader reader = entry.getValue().openAsReader()) {
                Page page = parse(JsonParser.parseReader(reader).getAsJsonObject());
                if (loaded.putIfAbsent(page.tab(), page) != null)
                    throw new IllegalArgumentException("Duplicate carriage UI target tab " + page.tab());
            } catch (Exception e) { HexieNeoForgeMod.LOGGER.warn("Invalid carriage UI page {}", entry.getKey(), e); }
        });
        pages = Map.copyOf(loaded);
    }

    public static Page parse(JsonObject json) {
        ResourceLocation tab = ResourceLocation.parse(json.get("tab").getAsString());
        LinkedHashSet<ResourceLocation> models = new LinkedHashSet<>();
        for (JsonElement element : json.getAsJsonArray("carriages")) models.add(ResourceLocation.parse(element.getAsString()));
        if (models.isEmpty()) throw new IllegalArgumentException("Empty carriage UI model list");
        String mode = json.has("default_mode") ? json.get("default_mode").getAsString() : "preview";
        if (!mode.equals("preview") && !mode.equals("original")) throw new IllegalArgumentException("Invalid default_mode " + mode);
        return new Page(tab, List.copyOf(models), mode.equals("preview"),
                !json.has("allow_mode_switch") || json.get("allow_mode_switch").getAsBoolean());
    }
}
