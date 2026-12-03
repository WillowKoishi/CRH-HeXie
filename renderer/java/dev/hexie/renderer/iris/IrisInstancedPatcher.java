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
 *   <li>Adds per-instance transform attributes {@code layout(location = 12..14) in vec4 hexie_Col0..2},
 *       automatically enabling {@code GL_ARB_explicit_attrib_location} when GLSL {@code #version < 330}.</li>
 *   <li>Samples {@code sampler3D hexie_LightVol} directly in the vertex shader so moving trains & high-poly
 *       shells render via single-call {@code glMultiDrawElementsIndirect} with shared disk-cached indexed LOD
 *       geometry and ZERO CPU UV2 relight patching.</li>
 * </ul>
 */
public final class IrisInstancedPatcher {
    private static final Pattern VERSION_LINE = Pattern.compile("(?m)^\\s*#version\\s+(\\d+)\\b[^\\r\\n]*");
    private static final Pattern MAIN_DEF = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");

    private static final String HEADER_DECLS = """
            uniform int hexie_Instanced;
            uniform sampler3D hexie_LightVol;
            uniform vec3 hexie_VolOrigin;
            uniform vec3 hexie_VolSize;
            layout(location = 12) in vec4 hexie_Col0;
            layout(location = 13) in vec4 hexie_Col1;
            layout(location = 14) in vec4 hexie_Col2;
            """;

    private static final AtomicLong PATCH_GEN = new AtomicLong(1L);

    private IrisInstancedPatcher() {}

    public static long generation() {
        return PATCH_GEN.get();
    }

    /** Patches Iris {@code TransformPatcher.patchVanilla} vertex shaders ({@code iris_Position}, etc.). */
    public static String patchVertexShader(String vsh) {
        return patch(vsh, "iris_Position", "iris_Normal", "iris_UV2", "at_tangent");
    }

    /** Patches Iris {@code ShaderSynthesizer.vsh} fallback vertex shaders ({@code Position}, etc.). */
    public static String patchFallbackVertexShader(String vsh) {
        return patch(vsh, "Position", "Normal", "UV2", null);
    }

    private static String patch(String vsh, String posAttr, String normAttr, String uv2Attr, String tanAttr) {
        if (vsh == null || vsh.contains("hexie_Instanced") || vsh.contains("iris_widen_lines")) {
            return vsh;
        }
        Pattern posDecl = declPattern("vec3", posAttr);
        if (!posDecl.matcher(vsh).find()) return vsh;
        if (!MAIN_DEF.matcher(vsh).find()) return vsh;

        Pattern normDecl = normAttr != null ? declPattern("vec3", normAttr) : null;
        boolean hasNorm = normDecl != null && normDecl.matcher(vsh).find();

        Pattern uv2Decl = uv2Attr != null ? declPattern("(?:ivec2|vec2)", uv2Attr) : null;
        Matcher uv2Matcher = uv2Decl != null ? uv2Decl.matcher(vsh) : null;
        boolean hasUv2 = uv2Matcher != null && uv2Matcher.find();
        String uv2Type = hasUv2 ? uv2Matcher.group(1) : null;

        Pattern tanDecl = tanAttr != null ? declPattern("vec4", tanAttr) : null;
        boolean hasTan = tanDecl != null && tanDecl.matcher(vsh).find();

        String s = vsh;
        // Preserve original `in` declarations verbatim so Iris/MC glBindAttribLocation matches 100%,
        // while redirecting all shader-body references to writable global working variables.
        s = Pattern.compile("\\b" + Pattern.quote(posAttr) + "\\b").matcher(s).replaceAll("hexie_Pos");
        s = declPattern("vec3", "hexie_Pos").matcher(s).replaceFirst(
                Matcher.quoteReplacement("in vec3 " + posAttr + ";\nvec3 hexie_Pos;"));

        if (hasNorm) {
            s = Pattern.compile("\\b" + Pattern.quote(normAttr) + "\\b").matcher(s).replaceAll("hexie_Norm");
            s = declPattern("vec3", "hexie_Norm").matcher(s).replaceFirst(
                    Matcher.quoteReplacement("in vec3 " + normAttr + ";\nvec3 hexie_Norm;"));
        }
        if (hasUv2) {
            s = Pattern.compile("\\b" + Pattern.quote(uv2Attr) + "\\b").matcher(s).replaceAll("hexie_UV2");
            s = declPattern("(?:ivec2|vec2)", "hexie_UV2").matcher(s).replaceFirst(
                    Matcher.quoteReplacement("in " + uv2Type + " " + uv2Attr + ";\n" + uv2Type + " hexie_UV2;"));
        }
        if (hasTan) {
            s = Pattern.compile("\\b" + Pattern.quote(tanAttr) + "\\b").matcher(s).replaceAll("hexie_Tan");
            s = declPattern("vec4", "hexie_Tan").matcher(s).replaceFirst(
                    Matcher.quoteReplacement("in vec4 " + tanAttr + ";\nvec4 hexie_Tan;"));
        }

        Matcher mainMatcher = MAIN_DEF.matcher(s);
        if (!mainMatcher.find()) return vsh;
        s = mainMatcher.replaceFirst("void hexie_orig_main() {");

        // In GLSL < 330 (e.g. Iris #version 150 compatibility / ShaderSynthesizer #version 150 core),
        // `layout(location = 12)` requires GL_ARB_explicit_attrib_location right after #version!
        boolean needExplicitLocExt = needsExplicitAttribLocationExtension(s);
        if (needExplicitLocExt && !s.contains("GL_ARB_explicit_attrib_location")) {
            Matcher vm = VERSION_LINE.matcher(s);
            if (vm.find()) {
                int verEnd = vm.end();
                s = s.substring(0, verEnd)
                        + "\n#extension GL_ARB_explicit_attrib_location : enable"
                        + s.substring(verEnd);
            }
        }

        int insertPos = findHeaderInsertOffset(s);
        StringBuilder out = new StringBuilder(s.length() + HEADER_DECLS.length() + 950);
        out.append(s, 0, insertPos);
        out.append('\n').append(HEADER_DECLS);
        out.append(s, insertPos, s.length());
        out.append("\nvoid main() {\n");
        out.append("    if (hexie_Instanced != 0) {\n");
        out.append("        mat3 hRot = mat3(hexie_Col0.xyz, hexie_Col1.xyz, hexie_Col2.xyz);\n");
        out.append("        vec3 hOff = vec3(hexie_Col0.w, hexie_Col1.w, hexie_Col2.w);\n");
        out.append("        hexie_Pos = hRot * ").append(posAttr).append(" + hOff;\n");
        if (hasNorm) {
            out.append("        hexie_Norm = hRot * ").append(normAttr).append(";\n");
        }
        if (hasTan) {
            out.append("        hexie_Tan = vec4(hRot * ").append(tanAttr).append(".xyz, ").append(tanAttr).append(".w);\n");
        }
        if (hasUv2) {
            out.append("        if (hexie_VolSize.x > 0.0) {\n");
            if (hasNorm) {
                out.append("            vec3 hCell = hexie_Pos + hexie_Norm * 0.15 - hexie_VolOrigin;\n");
            } else {
                out.append("            vec3 hCell = hexie_Pos - hexie_VolOrigin;\n");
            }
            out.append("            vec3 hEdge = min(hCell, hexie_VolSize - hCell);\n");
            out.append("            float hW = smoothstep(0.0, 4.0, min(hEdge.x, min(hEdge.y, hEdge.z)));\n");
            out.append("            vec2 hLv = texture(hexie_LightVol, clamp(hCell / hexie_VolSize, vec3(0.004), vec3(0.996))).rg;\n");
            out.append("            vec2 hFinal = mix(vec2(").append(uv2Attr).append(") / 240.0, hLv, hW);\n");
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
        if (hasUv2) out.append("        hexie_UV2 = ").append(uv2Attr).append(";\n");
        out.append("    }\n");
        out.append("    hexie_orig_main();\n");
        out.append("}\n");
        PATCH_GEN.incrementAndGet();
        return out.toString();
    }

    private static Pattern declPattern(String typeRegex, String name) {
        return Pattern.compile(
                "(?:layout\\s*\\([^)]*\\)\\s*)?\\bin\\s+(?:(?:highp|mediump|lowp)\\s+)?(" + typeRegex + ")\\s+"
                        + Pattern.quote(name) + "\\s*;");
    }

    private static boolean needsExplicitAttribLocationExtension(String src) {
        Matcher m = VERSION_LINE.matcher(src);
        if (!m.find()) return true;
        try {
            return Integer.parseInt(m.group(1)) < 330;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    private static int findHeaderInsertOffset(String src) {
        int len = src.length();
        int i = 0;
        int lastDirectiveEnd = 0;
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
