package dev.hexie.renderer.iris;

import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure GLSL source patcher for Iris-transformed vanilla/terrain/shadow vertex shaders
 * ({@code TransformPatcher.patchVanilla}) AND Iris synthesized fallback vertex shaders
 * ({@code ShaderSynthesizer.vsh}):
 * <ul>
 *   <li>Adds {@code uniform int hexie_Instanced} (defaults to 0, leaving all non-HeXie draws 100% untouched).</li>
 *   <li>Adds per-instance affine transform attributes {@code layout(location = 12..14) in vec4 hexie_Col0..2}
 *       and MDI-safe per-instance style index {@code layout(location = 15) in uint hexie_StyleIdx},
 *       automatically enabling {@code GL_ARB_explicit_attrib_location} when GLSL {@code #version < 330}.</li>
 *   <li>Adds compact 64-byte {@code std430} auxiliary style SSBO at {@link #STYLE_SSBO_BINDING}
 *       ({@code GL_ARB_shader_storage_buffer_object} injected whenever GLSL {@code #version < 430},
 *       with {@code GL_ARB_shading_language_420pack} when {@code < 420}) carrying per-instance tint,
 *       UV offset/scale, emissive, block/sky light overrides, cutout threshold, and shader parameters.</li>
 *   <li>Transforms normals via signed cofactor {@code sign(det) * cof(hRot)} and flips {@code at_tangent.w * hDet}
 *       so mirrored/scaled/sheared PBR geometry preserves exact lighting and normal-map bitangent handedness.</li>
 *   <li>Samples {@code sampler3D hexie_LightVol} directly in the vertex shader and applies block/sky light
 *       overrides and emissive boost into {@code hexie_UV2}.</li>
 * </ul>
 */
public final class IrisInstancedPatcher {
    /** Guaranteed GL 4.3+ SSBO binding slot (top of spec-minimum 0..7 range, above Iris pack SSBOs). */
    public static final int STYLE_SSBO_BINDING = 7;

    private static final Pattern VERSION_LINE = Pattern.compile("(?m)^\\s*#version\\s+(\\d+)\\b[^\\r\\n]*");
    private static final Pattern MAIN_DEF = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");

    private static final String HEADER_DECLS = """
            uniform int hexie_Instanced;
            uniform int hexie_Styled;
            uniform vec4 hexie_Tint;
            uniform sampler3D hexie_LightVol;
            uniform vec3 hexie_VolOrigin;
            uniform vec3 hexie_VolSize;
            uniform vec3 hexie_VolRingOffset;
            layout(location = 12) in vec4 hexie_Col0;
            layout(location = 13) in vec4 hexie_Col1;
            layout(location = 14) in vec4 hexie_Col2;
            layout(location = 15) in uint hexie_StyleIdx;
            float hexie_Emissive;
            float hexie_CutoutThreshold;
            vec4 hexie_ShaderParams;
            #if __VERSION__ >= 430 || (defined(GL_ARB_shader_storage_buffer_object) && (__VERSION__ >= 420 || defined(GL_ARB_shading_language_420pack)))
            #define HEXIE_HAS_STYLE_SSBO 1
            struct HexieInstanceStyle {
                vec4 s0;
                vec4 s1;
                vec4 s2;
                vec4 s3;
            };
            layout(std430, binding = 7) readonly buffer HexieStyleBuf {
                HexieInstanceStyle hexie_Styles[];
            };
            #endif
            """;

    private static final AtomicLong PATCH_GEN = new AtomicLong(1L);

    private IrisInstancedPatcher() {}

    public static long generation() {
        return PATCH_GEN.get();
    }

    /** Patches Iris {@code TransformPatcher.patchVanilla} vertex shaders ({@code iris_Position}, etc.). */
    public static String patchVertexShader(String vsh) {
        return patch(vsh, "iris_Position", "iris_Normal", "iris_Color", "iris_UV0", "iris_UV2",
                "at_tangent", "mc_midTexCoord");
    }

    /** Patches Iris {@code ShaderSynthesizer.vsh} fallback vertex shaders ({@code Position}, etc.). */
    public static String patchFallbackVertexShader(String vsh) {
        return patch(vsh, "Position", "Normal", "Color", "UV0", "UV2", null, null);
    }

    private static String patch(String vsh, String posAttr, String normAttr, String colAttr,
                                String uv0Attr, String uv2Attr, String tanAttr, String midTexAttr) {
        if (vsh == null || vsh.contains("hexie_Instanced") || vsh.contains("iris_widen_lines")) {
            return vsh;
        }
        Pattern posDecl = declPattern("vec3", posAttr);
        if (!posDecl.matcher(vsh).find()) return vsh;
        if (!MAIN_DEF.matcher(vsh).find()) return vsh;

        Pattern normDecl = normAttr != null ? declPattern("vec3", normAttr) : null;
        boolean hasNorm = normDecl != null && normDecl.matcher(vsh).find();

        Pattern colDecl = colAttr != null ? declPattern("(?:vec4|vec3)", colAttr) : null;
        Matcher colMatcher = colDecl != null ? colDecl.matcher(vsh) : null;
        boolean hasCol = colMatcher != null && colMatcher.find();
        String colType = hasCol ? colMatcher.group(2) : null;

        Pattern uv0Decl = uv0Attr != null ? declPattern("vec2", uv0Attr) : null;
        boolean hasUv0 = uv0Decl != null && uv0Decl.matcher(vsh).find();

        Pattern uv2Decl = uv2Attr != null ? declPattern("(?:ivec2|vec2)", uv2Attr) : null;
        Matcher uv2Matcher = uv2Decl != null ? uv2Decl.matcher(vsh) : null;
        boolean hasUv2 = uv2Matcher != null && uv2Matcher.find();
        String uv2Type = hasUv2 ? uv2Matcher.group(2) : null;

        Pattern tanDecl = tanAttr != null ? declPattern("vec4", tanAttr) : null;
        boolean hasTan = tanDecl != null && tanDecl.matcher(vsh).find();

        Pattern midTexDecl = midTexAttr != null ? declPattern("vec2", midTexAttr) : null;
        boolean hasMidTex = midTexDecl != null && midTexDecl.matcher(vsh).find();

        // Terrain shaders (DefaultVertexFormat.BLOCK -> gbuffers_terrain) lack UV1/overlayColor and expect
        // Minecraft's directional face shade (UP=1.0, NS=0.8, EW=0.6, DOWN=0.5) baked into vertex color,
        // whereas entity shaders (NEW_ENTITY -> gbuffers_entities) compute directional diffuse from Normal.
        boolean isTerrainShader = !vsh.contains("iris_UV1")
                && !vsh.contains("UV1")
                && !vsh.contains("iris_overlayColor")
                && !vsh.contains("shadowModelView");

        String s = vsh;
        // Preserve original `in` declarations verbatim so Iris/MC glBindAttribLocation matches 100%,
        // while redirecting all shader-body references to writable global working variables.
        s = redirectAttr(s, posAttr, "vec3", "hexie_Pos");
        if (hasNorm) {
            s = redirectAttr(s, normAttr, "vec3", "hexie_Norm");
        }
        if (hasCol) {
            s = redirectAttr(s, colAttr, "(?:vec4|vec3)", "hexie_Color");
        }
        if (hasUv0) {
            s = redirectAttr(s, uv0Attr, "vec2", "hexie_UV0");
        }
        if (hasUv2) {
            s = redirectAttr(s, uv2Attr, "(?:ivec2|vec2)", "hexie_UV2");
        }
        if (hasTan) {
            s = redirectAttr(s, tanAttr, "vec4", "hexie_Tan");
        }
        if (hasMidTex) {
            s = redirectAttr(s, midTexAttr, "vec2", "hexie_MidTex");
        }

        Matcher mainMatcher = MAIN_DEF.matcher(s);
        if (!mainMatcher.find()) return vsh;
        s = mainMatcher.replaceFirst("void hexie_orig_main() {");

        // Inject required ARB extensions right after #version based on declared GLSL version:
        //  - < 330: GL_ARB_explicit_attrib_location (for layout(location = 12..15))
        //  - < 420: GL_ARB_shading_language_420pack (for layout(std430, binding = 7))
        //  - < 430: GL_ARB_shader_storage_buffer_object (for HexieStyleBuf SSBO)
        int versionNum = parseGlslVersion(s);
        StringBuilder extBlock = new StringBuilder();
        if (versionNum < 330 && !s.contains("GL_ARB_explicit_attrib_location")) {
            extBlock.append("\n#extension GL_ARB_explicit_attrib_location : enable");
        }
        if (versionNum < 420 && !s.contains("GL_ARB_shading_language_420pack")) {
            extBlock.append("\n#extension GL_ARB_shading_language_420pack : enable");
        }
        if (versionNum < 430 && !s.contains("GL_ARB_shader_storage_buffer_object")) {
            extBlock.append("\n#extension GL_ARB_shader_storage_buffer_object : enable");
        }
        int minHeaderInsertPos = 0;
        if (!extBlock.isEmpty()) {
            Matcher vm = VERSION_LINE.matcher(s);
            if (vm.find()) {
                int verEnd = vm.end();
                s = s.substring(0, verEnd) + extBlock + s.substring(verEnd);
                minHeaderInsertPos = verEnd + extBlock.length();
                if (minHeaderInsertPos < s.length() && s.charAt(minHeaderInsertPos) == '\r') minHeaderInsertPos++;
                if (minHeaderInsertPos < s.length() && s.charAt(minHeaderInsertPos) == '\n') minHeaderInsertPos++;
            }
        }

        int insertPos = findHeaderInsertOffset(s, minHeaderInsertPos);
        StringBuilder out = new StringBuilder(s.length() + HEADER_DECLS.length() + 1800);
        out.append(s, 0, insertPos);
        out.append('\n').append(HEADER_DECLS);
        out.append(s, insertPos, s.length());
        out.append("\nvoid main() {\n");
        out.append("    if (hexie_Instanced != 0) {\n");
        out.append("        mat3 hRot = mat3(hexie_Col0.xyz, hexie_Col1.xyz, hexie_Col2.xyz);\n");
        out.append("        vec3 hOff = vec3(hexie_Col0.w, hexie_Col1.w, hexie_Col2.w);\n");
        out.append("        hexie_Pos = hRot * ").append(posAttr).append(" + hOff;\n");
        if (hasNorm || hasTan) {
            out.append("        vec3 hC0 = cross(hRot[1], hRot[2]);\n");
            out.append("        float hDet = dot(hRot[0], hC0) < 0.0 ? -1.0 : 1.0;\n");
        }
        if (hasNorm) {
            out.append("        mat3 hNormMat = mat3(hC0, cross(hRot[2], hRot[0]), cross(hRot[0], hRot[1])) * hDet;\n");
            out.append("        vec3 hN = hNormMat * ").append(normAttr).append(";\n");
            out.append("        float hNLen = length(hN);\n");
            out.append("        hexie_Norm = hNLen > 1e-6 ? (hN / hNLen) : ").append(normAttr).append(";\n");
        }
        if (hasTan) {
            out.append("        vec3 hT = hRot * ").append(tanAttr).append(".xyz;\n");
            out.append("        float hTLen = length(hT);\n");
            out.append("        hexie_Tan = vec4(hTLen > 1e-6 ? (hT / hTLen) : ").append(tanAttr)
                    .append(".xyz, ").append(tanAttr).append(".w * hDet);\n");
        }
        out.append("        vec4 hStyle0 = vec4(1.0);\n");
        out.append("        vec4 hStyle1 = vec4(0.0, 0.0, 1.0, 1.0);\n");
        out.append("        vec4 hStyle2 = vec4(0.0, -1.0, -1.0, -1.0);\n");
        out.append("        vec4 hStyle3 = vec4(0.0);\n");
        out.append("#ifdef HEXIE_HAS_STYLE_SSBO\n");
        out.append("        if (hexie_Styled != 0) {\n");
        out.append("            HexieInstanceStyle hSt = hexie_Styles[hexie_StyleIdx];\n");
        out.append("            hStyle0 = hSt.s0;\n");
        out.append("            hStyle1 = hSt.s1;\n");
        out.append("            hStyle2 = hSt.s2;\n");
        out.append("            hStyle3 = hSt.s3;\n");
        out.append("        }\n");
        out.append("#endif\n");
        out.append("        hexie_Emissive = hStyle2.x;\n");
        out.append("        hexie_CutoutThreshold = hStyle2.w;\n");
        out.append("        hexie_ShaderParams = hStyle3;\n");
        if (hasCol) {
            out.append("        vec4 hFinalTint = hStyle0 * hexie_Tint;\n");
            if ("vec3".equals(colType)) {
                out.append("        vec3 hRgb = ").append(colAttr).append(" * hFinalTint.rgb;\n");
            } else {
                out.append("        vec4 hCol4 = ").append(colAttr).append(" * hFinalTint;\n");
                out.append("        vec3 hRgb = hCol4.rgb;\n");
            }
            out.append("        if (hStyle3.z != 0.0) hRgb = max(vec3(0.0), hRgb * max(0.0, 1.0 + hStyle3.z));\n");
            out.append("        if (hStyle3.w != 0.0) {\n");
            out.append("            float hLuma = dot(hRgb, vec3(0.2126, 0.7152, 0.0722));\n");
            out.append("            hRgb = max(vec3(0.0), mix(vec3(hLuma), hRgb, max(0.0, 1.0 + hStyle3.w)));\n");
            out.append("        }\n");
            if (isTerrainShader && hasNorm) {
                out.append("        if (hStyle2.x <= 0.0) {\n");
                out.append("            vec3 hN2 = hexie_Norm * hexie_Norm;\n");
                out.append("            float hFaceShade = hN2.x * 0.6 + hN2.z * 0.8 + hN2.y * (hexie_Norm.y >= 0.0 ? 1.0 : 0.5);\n");
                out.append("            hRgb *= clamp(hFaceShade, 0.5, 1.0);\n");
                out.append("        }\n");
            }
            if ("vec3".equals(colType)) {
                out.append("        hexie_Color = hRgb;\n");
            } else {
                out.append("        hexie_Color = vec4(hRgb, hCol4.a);\n");
            }
        }
        if (hasUv0) {
            out.append("        hexie_UV0 = ").append(uv0Attr).append(" * hStyle1.zw + hStyle1.xy;\n");
        }
        if (hasMidTex) {
            out.append("        hexie_MidTex = ").append(midTexAttr).append(" * hStyle1.zw + hStyle1.xy;\n");
        }
        if (hasUv2) {
            out.append("        if (hexie_VolSize.x > 0.0 || hStyle2.y >= 0.0 || hStyle2.z >= 0.0 || hStyle2.x > 0.0) {\n");
            out.append("            vec2 hFinal;\n");
            out.append("            if (hexie_VolSize.x > 0.0) {\n");
            if (hasNorm) {
                out.append("                vec3 hCell = hexie_Pos + hexie_Norm * 0.45 - hexie_VolOrigin;\n");
            } else {
                out.append("                vec3 hCell = hexie_Pos - hexie_VolOrigin;\n");
            }
            out.append("                vec3 hEdge = min(hCell, hexie_VolSize - hCell);\n");
            out.append("                float hW = smoothstep(0.0, 16.0, min(hEdge.x, min(hEdge.y, hEdge.z)));\n");
            out.append("                vec3 hUvw = (clamp(hCell, vec3(0.5), hexie_VolSize - vec3(0.5)) + hexie_VolRingOffset) / hexie_VolSize;\n");
            out.append("                vec2 hLv = texture(hexie_LightVol, hUvw).rg;\n");
            out.append("                hFinal = mix(vec2(").append(uv2Attr).append(") / 240.0, hLv, hW);\n");
            out.append("            } else {\n");
            out.append("                hFinal = vec2(").append(uv2Attr).append(") / 240.0;\n");
            out.append("            }\n");
            out.append("            if (hStyle2.y >= 0.0) hFinal.x = clamp(hStyle2.y, 0.0, 1.0);\n");
            out.append("            if (hStyle2.z >= 0.0) hFinal.y = clamp(hStyle2.z, 0.0, 1.0);\n");
            out.append("            if (hStyle2.x > 0.0) {\n");
            out.append("                float hEm = clamp(hStyle2.x, 0.0, 1.0);\n");
            out.append("                hFinal.x = max(hFinal.x, hEm);\n");
            out.append("                hFinal.y = max(hFinal.y, hEm);\n");
            out.append("            }\n");
            if ("ivec2".equals(uv2Type)) {
                out.append("            hexie_UV2 = ivec2(round(hFinal * 240.0));\n");
            } else {
                out.append("            hexie_UV2 = hFinal * 240.0;\n");
            }
            out.append("        } else {\n");
            out.append("            hexie_UV2 = ").append(uv2Attr).append(";\n");
            out.append("        }\n");
        }
        out.append("    } else {\n");
        out.append("        hexie_Pos = ").append(posAttr).append(";\n");
        if (hasNorm) out.append("        hexie_Norm = ").append(normAttr).append(";\n");
        if (hasTan) out.append("        hexie_Tan = ").append(tanAttr).append(";\n");
        if (hasCol) out.append("        hexie_Color = ").append(colAttr).append(";\n");
        if (hasUv0) out.append("        hexie_UV0 = ").append(uv0Attr).append(";\n");
        if (hasMidTex) out.append("        hexie_MidTex = ").append(midTexAttr).append(";\n");
        if (hasUv2) out.append("        hexie_UV2 = ").append(uv2Attr).append(";\n");
        out.append("        hexie_Emissive = 0.0;\n");
        out.append("        hexie_CutoutThreshold = -1.0;\n");
        out.append("        hexie_ShaderParams = vec4(0.0);\n");
        out.append("    }\n");
        out.append("    hexie_orig_main();\n");
        out.append("}\n");
        PATCH_GEN.incrementAndGet();
        return out.toString();
    }

    private static String redirectAttr(String src, String attrName, String typeRegex, String workingVar) {
        String renamed = Pattern.compile("(?<!\\.)\\b" + Pattern.quote(attrName) + "\\b")
                .matcher(src)
                .replaceAll(workingVar);
        Matcher dm = declPattern(typeRegex, workingVar).matcher(renamed);
        if (!dm.find()) return src;
        String layoutPrefix = dm.group(1) != null ? dm.group(1) : "";
        String exactType = dm.group(2);
        return dm.replaceFirst(Matcher.quoteReplacement(
                layoutPrefix + "in " + exactType + " " + attrName + ";\n" + exactType + " " + workingVar + ";"));
    }

    private static Pattern declPattern(String typeRegex, String name) {
        return Pattern.compile(
                "((?:layout\\s*\\([^)]*\\)\\s*)?)\\bin\\s+(?:(?:highp|mediump|lowp)\\s+)?(" + typeRegex + ")\\s+"
                        + Pattern.quote(name) + "\\s*;");
    }

    private static int parseGlslVersion(String src) {
        Matcher m = VERSION_LINE.matcher(src);
        if (!m.find()) return 150;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return 150;
        }
    }

    private static int findHeaderInsertOffset(String src, int startOffset) {
        int len = src.length();
        int i = Math.max(0, Math.min(startOffset, len));
        int lastDirectiveEnd = i;
        while (i < len) {
            int lineStart = i;
            int nl = src.indexOf('\n', i);
            int lineEnd = nl < 0 ? len : nl + 1;
            String trimmed = src.substring(lineStart, nl < 0 ? len : nl).trim();
            if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                i = lineEnd;
                continue;
            }
            if (trimmed.startsWith("#version") || trimmed.startsWith("#extension")) {
                lastDirectiveEnd = lineEnd;
                i = lineEnd;
                continue;
            }
            break;
        }
        return lastDirectiveEnd;
    }
}
