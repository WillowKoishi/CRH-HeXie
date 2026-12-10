package dev.hexie.renderer.sodium;

import dev.hexie.renderer.mc.ForwardLight;
import java.util.regex.*;
import net.caffeinemc.mods.sodium.client.gl.attribute.GlVertexFormat;
import static org.lwjgl.opengl.GL11C.GL_BYTE;

public final class TerrainPrograms {
    public static boolean veilNormals(GlVertexFormat format) {
        if (format.getStride()!=24) return false;
        for (var input:format.getShaderBindings()) {
            if (input.getIndex()==4 && input.getPointer()==20 && input.getCount()==4
                    && input.isIntType() && input.getFormat()==GL_BYTE) return true;
        }
        return false;
    }
    // Veil recompiles the same shader with its own parser. Patch the final shader source,
    // after that parser has chosen attribute declarations and MRT outputs.
    public static String patch(String source,boolean vertex) {
        if (!ForwardLight.isShaderPatchEnabled()) return source;
        String main="void main()";
        source=source.replaceFirst("void\\s+main\\s*\\(\\s*(?:void)?\\s*\\)",main);
        if (!source.contains(main)) return source;
        if (vertex) {
            boolean declared=source.contains("a_VeilNormal");
            String attribute=declared?"a_VeilNormal":"hexieNormalBytes";
            String declarations=(declared?"":"layout(location=4) in ivec4 "+attribute+";\n")
                    +"out vec3 hexiePos, hexieTint, hexiePacked, hexieLightCol; out float hexieSky, hexieBlock; uniform int hexieHasNormal, hexieEnabled, u_HexieHasPointAtlas;\n";
            String init="hexiePos=vec3(0); hexieTint=vec3(0); hexiePacked=vec3(0); hexieLightCol=vec3(1); hexieSky=0.0; hexieBlock=0.0;";
            source=source.replaceFirst("void main\\(\\)\\s*\\{",Matcher.quoteReplacement(declarations+main+" {\n"+init));
            if (source.matches("(?s).*\\bvec3\\s+position\\b.*") && source.contains("_vert_color")) {
                source=source.replaceFirst("gl_Position\\s*=",Matcher.quoteReplacement(
                        "hexiePos=position; hexieTint=_vert_color.rgb; if(hexieHasNormal!=0) hexiePacked=vec3(ivec3("
                        +attribute+".xyz))/127.0;\ngl_Position="));
                if (source.contains("_vert_tex_light_coord")) {
                    String scaledLightUv = "(hexieEnabled!=0 && u_HexieHasPointAtlas!=0 && ((_vert_tex_light_coord.x*16.0-0.5)/15.0) < 0.92) ? vec2((clamp((_vert_tex_light_coord.x*16.0-0.5)/15.0,0.0,1.0)*mix(1.0,0.0,smoothstep(124.0,108.0,length(position)))*15.0+0.5)/16.0, _vert_tex_light_coord.y) : _vert_tex_light_coord";
                    source=source.replace("texture(u_LightTex, _vert_tex_light_coord)",
                            "texture(u_LightTex, " + scaledLightUv + ")");
                    source=source.replace("hexieTint=_vert_color.rgb;",
                            "hexieTint=_vert_color.rgb; hexieSky=clamp((_vert_tex_light_coord.y*16.0-0.5)/15.0,0.0,1.0); hexieBlock=clamp((_vert_tex_light_coord.x*16.0-0.5)/15.0,0.0,1.0); hexieLightCol=texture(u_LightTex, " + scaledLightUv + ").rgb;");
                }
            }
            return source;
        }
        Matcher fog=Pattern.compile("fragColor\\s*=\\s*_linearFog\\s*\\(").matcher(source);
        if (!fog.find()) return source;
        String before=fog.group();
        String normalExpr="dot(hexiePacked,hexiePacked)>0.1 ? hexiePacked : cross(dFdx(hexiePos),dFdy(hexiePos))";
        int version=source.indexOf('\n');
        if (version < 0 || !source.contains("void main()")) return source;
        return source
                .replace("void main()", "in vec3 hexiePos, hexieTint, hexiePacked, hexieLightCol; in float hexieSky, hexieBlock;\n" + ForwardLight.FRAGMENT + "\nvoid main()")
                .replace(before, "\nif (hexieEnabled != 0) {\n"
                        + "    vec3 hexieTexRgb = texture(u_BlockTex, v_TexCoord, lodBias).rgb;\n"
                        + "    vec3 hexieNrm = " + normalExpr + ";\n"
                        + "    vec3 hexieNn = dot(hexieNrm, hexieNrm) > 1e-8 ? normalize(hexieNrm) : vec3(0.0, 1.0, 0.0);\n"
                        + "    float hexieFace = hexieVanillaFaceShade(hexieNn);\n"
                        + "    vec3 hexieVanillaLight = clamp(hexieLightCol, vec3(0.0), vec3(1.5));\n"
                        + "    vec3 hexieUnshadedTint = clamp(hexieTint / max(hexieFace, 0.45), vec3(0.0), vec3(1.5));\n"
                        + "    vec3 hexieAlb = hexieTexRgb * hexieUnshadedTint;\n"
                        + "    if (color.a < 0.96) {\n"
                        + "        bool hexieIsWater = color.a > 0.48 && (max(hexieTint.g, hexieTint.b) - hexieTint.r) > 0.10;\n"
                        + "        color = hexieIsWater\n"
                        + "            ? hexieShadeWater(hexiePos, hexieAlb, color.a, hexieNn, hexieVanillaLight, hexieSky, hexieUnshadedTint)\n"
                        + "            : hexieShadeGlass(hexiePos, hexieAlb, color.a, hexieNn, hexieVanillaLight, hexieSky);\n"
                        + "    } else if (hexieBlock >= 0.92) {\n"
                        + "        vec3 hexieLit = hexieShadeSurface(hexiePos, hexieAlb, hexieNn, hexieVanillaLight, hexieSky, 0.14);\n"
                        + "        color.rgb = mix(hexieLit, hexieAlb, 0.55);\n"
                        + "    } else {\n"
                        + "        color.rgb = hexieShadeSurface(hexiePos, hexieAlb, hexieNn, hexieVanillaLight, hexieSky, 0.14);\n"
                        + "    }\n"
                        + "}\n" + before);
    }
}
