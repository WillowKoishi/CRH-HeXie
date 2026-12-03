package dev.hexie.renderer.sodium;

import dev.hexie.renderer.mc.*;
import dev.hexie.renderer.mc.RenderSettings.Field;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import static dev.hexie.renderer.mc.ClientRenderState.*;

/**
 * Shader-style Sodium Video Settings UI for HeXie Renderer, organized into clean visual groups:
 * Preset · Sky & Clouds · Shadows · Lighting & Reflections · Post-Processing · Performance Budget.
 */
public final class HexieConfig implements ConfigEntryPoint {
    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("hexie", path); }

    private static Component tr(String key, String fallback) {
        return Component.translatableWithFallback("gui.hexie.render." + key, fallback);
    }

    private static void addToggle(ConfigBuilder builder,
                                  net.caffeinemc.mods.sodium.api.config.structure.OptionGroupBuilder group,
                                  String key, String fallbackName, String fallbackTip, Field field) {
        group.addOption(builder.createBooleanOption(id(key))
                .setName(tr(key, fallbackName))
                .setDefaultValue(field.defaultValue(RenderSettings.Preset.HIGH) != 0)
                .setBinding(v -> engine().settings(engine().settings().with(field, v ? 1 : 0)),
                        () -> engine().settings().get(field) != 0)
                .setTooltip(v -> tr(key + ".tip", fallbackTip))
                .setStorageHandler(ClientRenderState::save));
    }

    private static void addPercentSlider(ConfigBuilder builder,
                                         net.caffeinemc.mods.sodium.api.config.structure.OptionGroupBuilder group,
                                         String key, String fallbackName, String fallbackTip,
                                         Field field, int min, int max, int step) {
        group.addOption(builder.createIntegerOption(id(key))
                .setName(tr(key, fallbackName))
                .setRange(min, max, step)
                .setDefaultValue(field.defaultValue(RenderSettings.Preset.HIGH))
                .setBinding(v -> engine().settings(engine().settings().with(field, v)),
                        () -> Math.clamp(engine().settings().get(field), min, max))
                .setValueFormatter(v -> Component.literal(v + "%"))
                .setTooltip(v -> tr(key + ".tip", fallbackTip))
                .setStorageHandler(ClientRenderState::save));
    }

    private static void addModeSlider(ConfigBuilder builder,
                                      net.caffeinemc.mods.sodium.api.config.structure.OptionGroupBuilder group,
                                      String key, String fallbackName, String fallbackTip,
                                      Field field, String[] modeKeys, String[] modeFallbacks) {
        int max = modeKeys.length - 1;
        group.addOption(builder.createIntegerOption(id(key))
                .setName(tr(key, fallbackName))
                .setRange(0, max, 1)
                .setDefaultValue(field.defaultValue(RenderSettings.Preset.HIGH))
                .setBinding(v -> engine().settings(engine().settings().with(field, v)),
                        () -> Math.clamp(engine().settings().get(field), 0, max))
                .setValueFormatter(v -> {
                    int idx = Math.clamp(v, 0, max);
                    return tr(modeKeys[idx], modeFallbacks[idx]);
                })
                .setTooltip(v -> tr(key + ".tip", fallbackTip))
                .setStorageHandler(ClientRenderState::save));
    }

    public void registerConfigLate(ConfigBuilder builder) {
        // 1. Preset & Quality Profile
        var profile = builder.createOptionGroup();
        profile.addOption(builder.createEnumOption(id("preset"), RenderSettings.Preset.class)
                .setName(tr("preset", "Quality Preset"))
                .setDefaultValue(RenderSettings.Preset.OFF)
                .setBinding(p -> {
                    engine().settings(RenderSettings.of(p));
                    if (p == RenderSettings.Preset.OFF) ForwardLight.clear();
                }, () -> engine().settings().preset())
                .setElementNameProvider(p -> switch (p) {
                    case OFF -> tr("preset.off", "OFF (Vanilla)");
                    case LOW -> tr("preset.low", "LOW");
                    case MEDIUM -> tr("preset.medium", "MEDIUM");
                    case HIGH -> tr("preset.high", "HIGH");
                })
                .setTooltip(p -> Component.literal(stats()))
                .setStorageHandler(ClientRenderState::save));
        profile.addOption(builder.createBooleanOption(id("quality"))
                .setName(tr("full_quality", "Full Quality Mode"))
                .setDefaultValue(false)
                .setBinding(q -> {
                    var s = engine().settings();
                    engine().settings(new RenderSettings(s.preset(), s.values(), q));
                }, () -> engine().settings().fullQuality())
                .setTooltip(q -> tr("full_quality.tip", "Prefer full shadow/light quality over fixed frame-time throttling."))
                .setStorageHandler(ClientRenderState::save));

        // 2. Sky, Clouds & Atmosphere
        var atmosphere = builder.createOptionGroup();
        addToggle(builder, atmosphere, "sky_enabled", "Physical Sky",
                "Rayleigh/Mie physical sky dome with sun glow, twilight, and starry night.", Field.SKY_ENABLED);
        addModeSlider(builder, atmosphere, "clouds", "Clouds",
                "Procedural multi-layer cumulus & cirrus clouds.", Field.CLOUDS,
                new String[]{"mode.off", "clouds.fast", "clouds.volumetric"},
                new String[]{"Off", "Fast", "Volumetric"});
        addPercentSlider(builder, atmosphere, "fog_density", "Atmospheric Haze",
                "Distance aerial perspective & luminous horizon mist.", Field.FOG_DENSITY, 0, 200, 5);

        // 3. Shadows
        var shadows = builder.createOptionGroup();
        int maxRes = Math.min(4096, Math.max(2048, maxTextureSize));
        shadows.addOption(builder.createIntegerOption(id("csm_res"))
                .setName(tr("csm_res", "Shadow Resolution"))
                .setRange(0, maxRes, 256)
                .setDefaultValue(Field.CSM_RES.defaultValue(RenderSettings.Preset.HIGH))
                .setBinding(v -> engine().settings(engine().settings().with(Field.CSM_RES, v)),
                        () -> Math.clamp(engine().settings().get(Field.CSM_RES), 0, maxRes))
                .setValueFormatter(v -> v == 0 ? tr("mode.off", "Off") : Component.literal(v + " px"))
                .setTooltip(v -> tr("csm_res.tip", "Sun/moon shadow map resolution (distorted for ~2.6x higher near detail)."))
                .setStorageHandler(ClientRenderState::save));
        shadows.addOption(builder.createIntegerOption(id("csm_distance"))
                .setName(tr("csm_distance", "Shadow Distance"))
                .setRange(0, 160, 8)
                .setDefaultValue(Field.CSM_DISTANCE.defaultValue(RenderSettings.Preset.HIGH))
                .setBinding(v -> engine().settings(engine().settings().with(Field.CSM_DISTANCE, v)),
                        () -> Math.clamp(engine().settings().get(Field.CSM_DISTANCE), 0, 160))
                .setValueFormatter(v -> v == 0 ? tr("mode.off", "Off") : Component.literal(v + " m"))
                .setTooltip(v -> tr("csm_distance.tip", "Maximum sun shadow distance in blocks."))
                .setStorageHandler(ClientRenderState::save));
        addPercentSlider(builder, shadows, "shadow_softness", "Shadow Softness",
                "PCSS contact-hardening penumbra softness.", Field.SHADOW_SOFTNESS, 0, 200, 5);
        addToggle(builder, shadows, "block_shape_shadows", "Exact Block-Shape Shadows",
                "Use real BakedModel geometry & alpha cutouts for vanilla and modded blocks (leaves, stairs, fences, Create tracks/girders).",
                Field.BLOCK_SHAPE_SHADOWS);

        // 4. Lighting & Reflections
        var lighting = builder.createOptionGroup();
        addToggle(builder, lighting, "point_lights", "Shadowed Point Lights",
                "Real-time 6-face cubemap shadows for lamps, carriage strips, and station lights.", Field.POINT_LIGHTS);
        addPercentSlider(builder, lighting, "ambient_brightness", "Shadow & Sky Brightness",
                "Controls sky-blue ambient fill inside shadows.", Field.AMBIENT_BRIGHTNESS, 40, 180, 5);
        addModeSlider(builder, lighting, "reflection_quality", "Reflections",
                "Sky-dome IBL and real-time Screen-Space Reflections (SSR) on windows and water.", Field.REFLECTION_QUALITY,
                new String[]{"mode.off", "refl.sky", "refl.ssr"},
                new String[]{"Off", "Sky IBL", "SSR + Sky"});
        addToggle(builder, lighting, "wet_reflections", "Rain Wet Reflections",
                "Smooth wet specular sheen on outdoor surfaces during rain.", Field.WET_REFLECTIONS);

        // 5. Post-Processing & Color
        var post = builder.createOptionGroup();
        addToggle(builder, post, "post_process", "Post-Processing",
                "Master switch for mip bloom, atmospheric perspective, and Khronos PBR Neutral tone mapping.", Field.POST_PROCESS);
        addPercentSlider(builder, post, "bloom_strength", "Bloom",
                "Soft multi-scale bloom on headlights, signals, cabin strips, and sun glints.", Field.BLOOM_STRENGTH, 0, 200, 5);
        addPercentSlider(builder, post, "exposure", "Exposure",
                "Overall scene brightness / exposure.", Field.EXPOSURE, 50, 160, 5);
        addPercentSlider(builder, post, "vibrance", "Vibrance",
                "Midtone color clarity while keeping pure white train paint neutral.", Field.VIBRANCE, 50, 150, 5);

        // 6. Performance Budget
        var budget = builder.createOptionGroup();
        budget.addOption(builder.createIntegerOption(id("active_lights"))
                .setName(tr("active_lights", "Max Active Lights"))
                .setRange(0, 8192, 64)
                .setDefaultValue(Field.ACTIVE_LIGHTS.defaultValue(RenderSettings.Preset.HIGH))
                .setBinding(v -> engine().settings(engine().settings().with(Field.ACTIVE_LIGHTS, v)),
                        () -> Math.clamp(engine().settings().get(Field.ACTIVE_LIGHTS), 0, 8192))
                .setValueFormatter(v -> Component.literal(Integer.toString(v)))
                .setTooltip(v -> tr("active_lights.tip", "Maximum local lights tracked around the camera."))
                .setStorageHandler(ClientRenderState::save));
        budget.addOption(builder.createIntegerOption(id("map_faces"))
                .setName(tr("map_faces", "Shadow Faces / Frame"))
                .setRange(0, 120, 6)
                .setDefaultValue(Field.MAP_FACES.defaultValue(RenderSettings.Preset.HIGH))
                .setBinding(v -> engine().settings(engine().settings().with(Field.MAP_FACES, v)),
                        () -> Math.clamp(engine().settings().get(Field.MAP_FACES), 0, 120))
                .setValueFormatter(v -> Component.literal(Integer.toString(v)))
                .setTooltip(v -> tr("map_faces.tip", "Per-frame cubemap face refresh budget for moving point lights."))
                .setStorageHandler(ClientRenderState::save));
        budget.addOption(builder.createIntegerOption(id("memory_mib"))
                .setName(tr("memory_mib", "Caster Memory Budget"))
                .setRange(0, 2048, 64)
                .setDefaultValue(Field.MEMORY_MIB.defaultValue(RenderSettings.Preset.HIGH))
                .setBinding(v -> engine().settings(engine().settings().with(Field.MEMORY_MIB, v)),
                        () -> Math.clamp(engine().settings().get(Field.MEMORY_MIB), 0, 2048))
                .setValueFormatter(v -> Component.literal(v + " MiB"))
                .setTooltip(v -> tr("memory_mib.tip", "Memory cap for cached shadow caster geometry."))
                .setStorageHandler(ClientRenderState::save));

        builder.registerOwnModOptions().addPage(builder.createOptionPage()
                .setName(tr("page_title", "HeXie Renderer"))
                .addOptionGroup(profile)
                .addOptionGroup(atmosphere)
                .addOptionGroup(shadows)
                .addOptionGroup(lighting)
                .addOptionGroup(post)
                .addOptionGroup(budget));
    }
}
