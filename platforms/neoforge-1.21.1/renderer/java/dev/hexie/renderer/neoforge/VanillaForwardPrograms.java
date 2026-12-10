package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.mc.ForwardLight;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Unifies Vanilla terrain chunks (when Sodium is absent), ALL Vanilla &amp; modded BlockEntities / Entities
 * (both with and without Sodium), and {@code rendertype_translucent_moving_block} ({@code PassengerPanelGlassOverlay})
 * onto the exact same {@link ForwardLight} per-pixel PBR/shadow/point-light shader used by Sodium terrain,
 * Flywheel visuals, and HeXie {@code StandardGeometry} / {@code FullInstancedGeometry}.
 *
 * <p>Automatically stays dormant ({@code hexieEnabled == 0}) under Iris shaderpacks, in GUI/held-item
 * rendering, and when the user selects {@code Preset.OFF} or {@code Tier.BASIC}.</p>
 */
public final class VanillaForwardPrograms {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie/Renderer/Vanilla");

    private static final Set<String> TERRAIN_SHADERS = Set.of(
            "rendertype_solid",
            "rendertype_cutout",
            "rendertype_cutout_mipped",
            "rendertype_translucent",
            "rendertype_tripwire");

    private static final Set<String> ENTITY_SHADERS = Set.of(
            "rendertype_entity_solid",
            "rendertype_entity_cutout",
            "rendertype_entity_cutout_no_cull",
            "rendertype_entity_cutout_no_cull_z_offset",
            "rendertype_entity_translucent",
            "rendertype_entity_translucent_cull",
            "rendertype_entity_smooth_cutout",
            "rendertype_entity_no_outline");

    private static final String MOVING_GLASS_SHADER = "rendertype_translucent_moving_block";

    private static final Pattern MAIN_DECL = Pattern.compile("void\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");
    private static final Pattern LINEAR_FOG = Pattern.compile("fragColor\\s*=\\s*linear_fog\\s*\\(");
    private static final Pattern VERSION_150 = Pattern.compile("#version\\s+150(\\s+core)?");

    private static boolean loggedTerrain;
    private static boolean loggedEntity;

    private VanillaForwardPrograms() {}

    public static boolean isPatchedShaderName(String rawName) {
        if (rawName == null || rawName.isEmpty()) return false;
        String base = normalizeName(rawName);
        return TERRAIN_SHADERS.contains(base)
                || ENTITY_SHADERS.contains(base)
                || MOVING_GLASS_SHADER.equals(base);
    }

    private static String normalizeName(String rawName) {
        String s = rawName;
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(colon + 1);
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        return s;
    }

    public static String patch(String source, String rawName, boolean vertex) {
        if (source == null || rawName == null || source.contains("hexieEnabled")) {
            return source;
        }
        String base = normalizeName(rawName);
        if (TERRAIN_SHADERS.contains(base)) {
            return patchTerrain(source, vertex, "rendertype_translucent".equals(base));
        }
        if (ENTITY_SHADERS.contains(base)) {
            return patchEntity(source, vertex);
        }
        if (MOVING_GLASS_SHADER.equals(base)) {
            return patchMovingTranslucent(source, vertex);
        }
        return source;
    }

    private static String upgradeGlslVersion(String source) {
        return VERSION_150.matcher(source).replaceFirst("#version 330 core");
    }

    private static String patchTerrain(String source, boolean vertex, boolean translucentLayer) {
        source = MAIN_DECL.matcher(source).replaceFirst("void main()");
        if (!source.contains("void main()")) return source;
        if (vertex) {
            if (!source.contains("ChunkOffset") || !source.contains("Position")) return source;
            String decl = """
                uniform int hexieEnabled;
                uniform int u_HexieHasPointAtlas;
                out vec3 hexiePos;
                out vec3 hexieTint;
                out vec3 hexieNrm;
                out vec3 hexieLightCol;
                out vec2 hexieLightCoord;
                """;
            String patched = upgradeGlslVersion(source).replace("void main()", decl + "\nvoid main()");
            String inject = """
                if (hexieEnabled != 0) {
                        hexiePos = pos;
                        hexieTint = Color.rgb;
                        hexieNrm = Normal;
                        hexieLightCoord = clamp(vec2(UV2) / 240.0, 0.0, 1.0);
                        ivec2 hexieUv2 = UV2;
                        if (u_HexieHasPointAtlas != 0 && hexieLightCoord.x < 0.92) {
                            float hexieLocal = smoothstep(124.0, 108.0, length(pos));
                            hexieUv2.x = int(floor(float(UV2.x) * (1.0 - hexieLocal) + 0.5));
                        }
                        hexieLightCol = minecraft_sample_lightmap(Sampler2, hexieUv2).rgb;
                    }
                    gl_Position =""";
            patched = patched.replaceFirst("gl_Position\\s*=", Matcher.quoteReplacement(inject));
            if (!loggedTerrain) {
                loggedTerrain = true;
                LOGGER.info("Patched Vanilla terrain shaders with HeXie per-pixel forward raytraced lighting");
            }
            return patched;
        }
        Matcher fog = LINEAR_FOG.matcher(source);
        if (!fog.find()) return source;
        String before = fog.group();
        String decl = """
            in vec3 hexiePos;
            in vec3 hexieTint;
            in vec3 hexieNrm;
            in vec3 hexieLightCol;
            in vec2 hexieLightCoord;
            """ + ForwardLight.FRAGMENT;
        String shade = translucentLayer
                ? """
                if (hexieEnabled != 0) {
                    vec3 hexieNn = dot(hexieNrm, hexieNrm) > 1e-8 ? normalize(hexieRotation * hexieNrm) : normalize(hexieRotation * cross(dFdx(hexiePos), dFdy(hexiePos)));
                    float hexieFace = hexieVanillaFaceShade(hexieNn);
                    vec3 hexieUnshadedTint = clamp(hexieTint / max(hexieFace, 0.45), vec3(0.0), vec3(1.5));
                    vec3 hexieAlb = texture(Sampler0, texCoord0).rgb * hexieUnshadedTint * ColorModulator.rgb;
                    if (color.a < 0.96) {
                        bool hexieIsWater = color.a > 0.48 && (max(hexieTint.g, hexieTint.b) - hexieTint.r) > 0.10;
                        color = hexieIsWater
                            ? hexieShadeWater(hexiePos, hexieAlb, color.a, hexieNn, hexieLightCol, hexieLightCoord.y, hexieUnshadedTint)
                            : hexieShadeGlass(hexiePos, hexieAlb, color.a, hexieNn, hexieLightCol, hexieLightCoord.y);
                    } else {
                        color.rgb = hexieShadeSurface(hexiePos, hexieAlb, hexieNn, hexieLightCol, hexieLightCoord.y, 0.14);
                    }
                }
                """
                : """
                if (hexieEnabled != 0) {
                    vec3 hexieNn = dot(hexieNrm, hexieNrm) > 1e-8 ? normalize(hexieRotation * hexieNrm) : normalize(hexieRotation * cross(dFdx(hexiePos), dFdy(hexiePos)));
                    float hexieFace = hexieVanillaFaceShade(hexieNn);
                    vec3 hexieUnshadedTint = clamp(hexieTint / max(hexieFace, 0.45), vec3(0.0), vec3(1.5));
                    vec3 hexieAlb = texture(Sampler0, texCoord0).rgb * hexieUnshadedTint * ColorModulator.rgb;
                    if (hexieLightCoord.x >= 0.92) {
                        vec3 hexieLit = hexieShadeSurface(hexiePos, hexieAlb, hexieNn, hexieLightCol, hexieLightCoord.y, 0.14);
                        color.rgb = mix(hexieLit, hexieAlb, 0.55);
                    } else {
                        color.rgb = hexieShadeSurface(hexiePos, hexieAlb, hexieNn, hexieLightCol, hexieLightCoord.y, 0.14);
                    }
                }
                """;
        return upgradeGlslVersion(source)
                .replace("void main()", decl + "\nvoid main()")
                .replace(before, shade + "\n" + before);
    }

    private static String patchEntity(String source, boolean vertex) {
        source = MAIN_DECL.matcher(source).replaceFirst("void main()");
        if (!source.contains("void main()")) return source;
        if (vertex) {
            if (!source.contains("ModelViewMat") || !source.contains("UV2")) return source;
            String decl = """
                uniform int hexieEnabled;
                uniform int u_HexieHasPointAtlas;
                uniform mat4 u_HexieInvViewMat;
                out vec3 hexiePos;
                out vec3 hexieTint;
                out vec3 hexieNrm;
                out vec3 hexieLightCol;
                out vec2 hexieLightCoord;
                """;
            String patched = upgradeGlslVersion(source).replace("void main()", decl + "\nvoid main()");
            String inject = """
                if (hexieEnabled != 0) {
                        vec4 hexieViewPos = ModelViewMat * vec4(Position, 1.0);
                        hexiePos = (u_HexieInvViewMat * hexieViewPos).xyz;
                        hexieTint = Color.rgb;
                        hexieNrm = mat3(u_HexieInvViewMat) * (mat3(ModelViewMat) * Normal);
                        hexieLightCoord = clamp(vec2(UV2) / 240.0, 0.0, 1.0);
                        ivec2 hexieUv2 = UV2;
                        if (u_HexieHasPointAtlas != 0 && hexieLightCoord.x < 0.92) {
                            float hexieLocal = smoothstep(124.0, 108.0, length(hexiePos));
                            hexieUv2.x = int(floor(float(UV2.x) * (1.0 - hexieLocal) + 0.5));
                        }
                        hexieLightCol = texelFetch(Sampler2, clamp(hexieUv2 / 16, ivec2(0), ivec2(15)), 0).rgb;
                    }
                    gl_Position =""";
            patched = patched.replaceFirst("gl_Position\\s*=", Matcher.quoteReplacement(inject));
            if (!loggedEntity) {
                loggedEntity = true;
                LOGGER.info("Patched Vanilla BlockEntity/Entity shaders with HeXie per-pixel forward raytraced lighting");
            }
            return patched;
        }
        Matcher fog = LINEAR_FOG.matcher(source);
        if (!fog.find()) return source;
        String before = fog.group();
        String decl = """
            in vec3 hexiePos;
            in vec3 hexieTint;
            in vec3 hexieNrm;
            in vec3 hexieLightCol;
            in vec2 hexieLightCoord;
            """ + ForwardLight.FRAGMENT;
        String overlayMix = source.contains("overlayColor")
                ? "                hexieAlb = mix(overlayColor.rgb, hexieAlb, overlayColor.a);\n"
                : "";
        String shade = """
            if (hexieEnabled != 0) {
                vec3 hexieNn = dot(hexieNrm, hexieNrm) > 1e-8 ? normalize(hexieNrm) : vec3(0.0, 1.0, 0.0);
                if (!gl_FrontFacing) hexieNn = -hexieNn;
                vec3 hexieAlb = texture(Sampler0, texCoord0).rgb * hexieTint * ColorModulator.rgb;
            """ + overlayMix + """
                if (hexieLightCoord.x >= 0.96 && hexieLightCoord.y >= 0.96) {
                    // FULL_BRIGHT entity/sign emissive overlay: preserve vivid self-lit appearance without directional darkening
                    color.rgb = hexieAlb;
                } else {
                    color.rgb = hexieShadeSurface(hexiePos, hexieAlb, hexieNn, hexieLightCol, hexieLightCoord.y, 0.16);
                }
            }
            """;
        return upgradeGlslVersion(source)
                .replace("void main()", decl + "\nvoid main()")
                .replace(before, shade + "\n" + before);
    }

    private static String patchMovingTranslucent(String source, boolean vertex) {
        source = MAIN_DECL.matcher(source).replaceFirst("void main()");
        if (!source.contains("void main()")) return source;
        if (vertex) {
            if (!source.contains("ModelViewMat") || !source.contains("UV2")) return source;
            String decl = """
                uniform int hexieEnabled;
                uniform int u_HexieHasPointAtlas;
                uniform mat4 u_HexieInvViewMat;
                out vec3 hexiePos;
                out vec3 hexieTint;
                out vec3 hexieNrm;
                out vec3 hexieLightCol;
                out vec2 hexieLightCoord;
                """;
            String patched = upgradeGlslVersion(source).replace("void main()", decl + "\nvoid main()");
            String inject = """
                if (hexieEnabled != 0) {
                        vec4 hexieViewPos = ModelViewMat * vec4(Position, 1.0);
                        hexiePos = (u_HexieInvViewMat * hexieViewPos).xyz;
                        hexieTint = Color.rgb;
                        hexieNrm = mat3(u_HexieInvViewMat) * (mat3(ModelViewMat) * Normal);
                        hexieLightCoord = clamp(vec2(UV2) / 240.0, 0.0, 1.0);
                        ivec2 hexieUv2 = UV2;
                        if (u_HexieHasPointAtlas != 0 && hexieLightCoord.x < 0.92) {
                            float hexieLocal = smoothstep(124.0, 108.0, length(hexiePos));
                            hexieUv2.x = int(floor(float(UV2.x) * (1.0 - hexieLocal) + 0.5));
                        }
                        hexieLightCol = texelFetch(Sampler2, clamp(hexieUv2 / 16, ivec2(0), ivec2(15)), 0).rgb;
                    }
                    gl_Position =""";
            return patched.replaceFirst("gl_Position\\s*=", Matcher.quoteReplacement(inject));
        }
        String anchor = "fragColor = color * ColorModulator;";
        if (!source.contains(anchor)) return source;
        String decl = """
            in vec3 hexiePos;
            in vec3 hexieTint;
            in vec3 hexieNrm;
            in vec3 hexieLightCol;
            in vec2 hexieLightCoord;
            """ + ForwardLight.FRAGMENT;
        String shade = """
            vec4 hexieOut = color * ColorModulator;
            if (hexieEnabled != 0) {
                vec3 hexieNn = dot(hexieNrm, hexieNrm) > 1e-8 ? normalize(hexieNrm) : vec3(0.0, 1.0, 0.0);
                if (!gl_FrontFacing) hexieNn = -hexieNn;
                vec3 hexieAlb = texture(Sampler0, texCoord0).rgb * hexieTint * ColorModulator.rgb;
                hexieOut = hexieOut.a < 0.96
                        ? hexieShadeGlass(hexiePos, hexieAlb, hexieOut.a, hexieNn, hexieLightCol, hexieLightCoord.y)
                        : vec4(hexieShadeSurface(hexiePos, hexieAlb, hexieNn, hexieLightCol, hexieLightCoord.y, 0.16), hexieOut.a);
            }
            fragColor = hexieOut;""";
        return upgradeGlslVersion(source)
                .replace("void main()", decl + "\nvoid main()")
                .replace(anchor, shade);
    }
}
