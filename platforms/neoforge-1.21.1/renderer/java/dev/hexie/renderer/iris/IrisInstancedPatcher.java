package dev.hexie.renderer.iris;

import static dev.hexie.renderer.iris.VertexShaderSource.Input.*;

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
 *       with {@code GL_ARB_shading_language_420pack} and {@code GL_ARB_shader_image_load_store}
 *       when GLSL {@code < 420}) carrying per-instance tint,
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

    private static final String HEADER_DECLS = """
            uniform int hexie_Instanced;
            uniform int hexie_Styled;
            uniform int hexie_BlockShade;
            uniform vec4 hexie_Tint;
            layout(binding = HEXIE_LIGHT_UNIT) uniform sampler3D hexie_LightVol;
            uniform vec3 hexie_VolOrigin;
            uniform vec3 hexie_VolSize;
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

    private IrisInstancedPatcher() {}

    /** Patches Iris {@code TransformPatcher.patchVanilla} vertex shaders ({@code iris_Position}, etc.). */
    public static String patchVertexShader(String vsh, int lightUnit) {
        return patch(vsh, false, lightUnit);
    }

    /** Patches Iris {@code ShaderSynthesizer.vsh} fallback vertex shaders ({@code Position}, etc.). */
    public static String patchFallbackVertexShader(String vsh, int lightUnit) {
        return patch(vsh, true, lightUnit);
    }

    private static String patch(String source, boolean fallback, int lightUnit) {
        if (source == null || lightUnit <= 0) return source;
        var shader = new VertexShaderSource(source, fallback);
        // Iris may use this program long before the first HeXie draw. Never alias its sampler2D on unit 0.
        StringBuilder out = shader.redirect(HEADER_DECLS.replace("HEXIE_LIGHT_UNIT", Integer.toString(lightUnit)));
        if (out == null) return source;
        transform(out, shader);
        style(out);
        if (shader.has(COLOR)) color(out, shader);
        if (shader.has(UV)) texture(out, shader, UV);
        if (shader.has(MID_TEX)) texture(out, shader, MID_TEX);
        if (shader.has(LIGHT)) light(out, shader);
        out.append("    } else {\n");
        for (var input : VertexShaderSource.Input.values()) {
            if (shader.has(input)) {
                out.append("        ").append(input.local).append(" = ").append(shader.name(input)).append(";\n");
            }
        }
        out.append("""
                        hexie_Emissive = 0.0;
                        hexie_CutoutThreshold = -1.0;
                        hexie_ShaderParams = vec4(0.0);
                    }
                    hexie_orig_main();
                }
                """);
        return out.toString();
    }

    private static void transform(StringBuilder out, VertexShaderSource shader) {
        String posAttr = shader.name(POSITION);
        String normAttr = shader.name(NORMAL);
        String tanAttr = shader.name(TANGENT);
        out.append('\n');
        out.append("""
                void main() {
                    if (hexie_Instanced != 0) {
                        mat3 hRot = mat3(hexie_Col0.xyz, hexie_Col1.xyz, hexie_Col2.xyz);
                        vec3 hOff = vec3(hexie_Col0.w, hexie_Col1.w, hexie_Col2.w);
                """);
        out.append("        hexie_Pos = hRot * ").append(posAttr).append(" + hOff;\n");
        if (shader.has(NORMAL) || shader.has(TANGENT)) {
            out.append("        vec3 hC0 = cross(hRot[1], hRot[2]);\n");
            out.append("        float hDet = dot(hRot[0], hC0) < 0.0 ? -1.0 : 1.0;\n");
        }
        if (shader.has(NORMAL)) {
            out.append("        mat3 hNormMat = mat3(hC0, cross(hRot[2], hRot[0]), cross(hRot[0], hRot[1])) * hDet;\n");
            out.append("        vec3 hN = hNormMat * ").append(normAttr).append(";\n");
            out.append("        float hNLen = length(hN);\n");
            out.append("        hexie_Norm = hNLen > 1e-6 ? (hN / hNLen) : ").append(normAttr).append(";\n");
        }
        if (shader.has(TANGENT)) {
            out.append("        vec3 hT = hRot * ").append(tanAttr).append(".xyz;\n");
            out.append("        float hTLen = length(hT);\n");
            out.append("        hexie_Tan = vec4(hTLen > 1e-6 ? (hT / hTLen) : ").append(tanAttr)
                    .append(".xyz, ").append(tanAttr).append(".w * hDet);\n");
        }
    }

    private static void style(StringBuilder out) {
        out.append("""
                        vec4 hStyle0 = vec4(1.0);
                        vec4 hStyle1 = vec4(0.0, 0.0, 1.0, 1.0);
                        vec4 hStyle2 = vec4(0.0, -1.0, -1.0, -1.0);
                        vec4 hStyle3 = vec4(0.0);
                #ifdef HEXIE_HAS_STYLE_SSBO
                        if (hexie_Styled != 0) {
                            HexieInstanceStyle hSt = hexie_Styles[hexie_StyleIdx];
                            hStyle0 = hSt.s0;
                            hStyle1 = hSt.s1;
                            hStyle2 = hSt.s2;
                            hStyle3 = hSt.s3;
                        }
                #endif
                        hexie_Emissive = hStyle2.x;
                        hexie_CutoutThreshold = hStyle2.w;
                        hexie_ShaderParams = hStyle3;
                """);
    }

    private static void color(StringBuilder out, VertexShaderSource shader) {
        out.append("        vec4 hFinalTint = hStyle0 * hexie_Tint;\n");
        if (shader.has(NORMAL)) {
            out.append("""
                            if (hexie_BlockShade != 0) {
                                vec3 hN2 = hexie_Norm * hexie_Norm;
                                float hShade = clamp(hN2.x * 0.6 + hN2.y * (hexie_Norm.y >= 0.0 ? 1.0 : 0.5) + hN2.z * 0.8, 0.5, 1.0);
                                hFinalTint.rgb *= mix(hShade, 1.0, clamp(hexie_Emissive, 0.0, 1.0));
                            }
                    """);
        }
        out.append("        hexie_Color = ").append(shader.name(COLOR))
                .append("vec3".equals(shader.type(COLOR)) ? " * hFinalTint.rgb;\n" : " * hFinalTint;\n");
    }

    private static void texture(StringBuilder out, VertexShaderSource shader, VertexShaderSource.Input input) {
        out.append("        ").append(input.local).append(" = ").append(shader.name(input)).append(" * hStyle1.zw + hStyle1.xy;\n");
    }

    private static void light(StringBuilder out, VertexShaderSource shader) {
        String uv2Attr = shader.name(LIGHT);
        out.append("""
                        if (hexie_VolSize.x > 0.0 || hStyle2.y >= 0.0 || hStyle2.z >= 0.0 || hStyle2.x > 0.0) {
                            vec2 hFinal;
                            if (hexie_VolSize.x > 0.0) {
                """);
        if (shader.has(NORMAL)) {
            out.append("                vec3 hCell = hexie_Pos + hexie_Norm * 0.15 - hexie_VolOrigin;\n");
        } else {
            out.append("                vec3 hCell = hexie_Pos - hexie_VolOrigin;\n");
        }
        out.append("""
                                vec3 hEdge = min(hCell, hexie_VolSize - hCell);
                                float hW = smoothstep(0.0, 4.0, min(hEdge.x, min(hEdge.y, hEdge.z)));
                                vec2 hLv = texture(hexie_LightVol, clamp(hCell / hexie_VolSize, vec3(0.004), vec3(0.996))).rg;
                """);
        out.append("                hFinal = mix(vec2(").append(uv2Attr).append(") / 240.0, hLv, hW);\n");
        out.append("            } else {\n");
        out.append("                hFinal = vec2(").append(uv2Attr).append(") / 240.0;\n");
        out.append("""
                            }
                            if (hStyle2.y >= 0.0) hFinal.x = clamp(hStyle2.y, 0.0, 1.0);
                            if (hStyle2.z >= 0.0) hFinal.y = clamp(hStyle2.z, 0.0, 1.0);
                            if (hStyle2.x > 0.0) hFinal.x = max(hFinal.x, clamp(hStyle2.x, 0.0, 1.0));
                """);
        if ("ivec2".equals(shader.type(LIGHT))) {
            out.append("            hexie_UV2 = ivec2(round(hFinal * 240.0));\n");
        } else {
            out.append("            hexie_UV2 = hFinal * 240.0;\n");
        }
        out.append("        } else {\n");
        out.append("            hexie_UV2 = ").append(uv2Attr).append(";\n");
        out.append("        }\n");
    }
}
