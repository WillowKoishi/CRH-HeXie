package dev.hexie.renderer.sodium;

import dev.hexie.renderer.mc.ForwardLight;
import java.util.regex.*;
import net.caffeinemc.mods.sodium.client.gl.attribute.GlVertexFormat;
import static org.lwjgl.opengl.GL11C.GL_BYTE;

public final class TerrainPrograms {
    private static final Pattern FRAGMENT_ENTRY = Pattern.compile(
            "(?m)^[ \\t]*void\\s+\\w+\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");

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
        String main="void main()";
        source=source.replaceFirst("void\\s+main\\s*\\(\\s*(?:void)?\\s*\\)",main);
        if (!source.contains(main)) return source;
        if (vertex) {
            boolean declared=source.contains("a_VeilNormal");
            String attribute=declared?"a_VeilNormal":"hexieNormalBytes";
            String declarations=(declared?"":"layout(location=4) in ivec4 "+attribute+";\n")
                    +"out vec3 hexiePos, hexieTint, hexiePacked; out float hexieSky; uniform int hexieHasNormal, hexieEnabled;\n";
            String init="hexiePos=vec3(0); hexieTint=vec3(0); hexiePacked=vec3(0); hexieSky=0.0;";
            source=source.replaceFirst("void main\\(\\)\\s*\\{",Matcher.quoteReplacement(declarations+main+" {\n"+init));
            if (source.matches("(?s).*\\bvec3\\s+position\\b.*") && source.contains("_vert_color")) {
                source=source.replaceFirst("gl_Position\\s*=",Matcher.quoteReplacement(
                        "hexiePos=position; hexieTint=_vert_color.rgb; if(hexieHasNormal!=0) hexiePacked=vec3(ivec3("
                        +attribute+".xyz))/127.0;\ngl_Position="));
                if (source.contains("_vert_tex_light_coord")) {
                    source=source.replace("texture(u_LightTex, _vert_tex_light_coord)",
                            "texture(u_LightTex, hexieEnabled!=0 ? vec2((clamp((_vert_tex_light_coord.x*16.0-0.5)/15.0,0.0,1.0)*mix(1.0,0.0,(1.0-smoothstep(108.0,124.0,length(position))))*15.0+0.5)/16.0, _vert_tex_light_coord.y) : _vert_tex_light_coord)");
                    source=source.replace("hexieTint=_vert_color.rgb;",
                            "hexieTint=_vert_color.rgb; hexieSky=clamp((_vert_tex_light_coord.y*16.0-0.5)/15.0,0.0,1.0);");
                }
            }
            return source;
        }
        // Sodium 0.6 calls the shaded pixel diffuseColor, 0.8 calls it color. Capture the
        // original sample so both paths keep their own mip bias, discard threshold and fog.
        Matcher sample=Pattern.compile("\\bvec4\\s+(diffuseColor|color)\\s*=\\s*(texture\\s*\\(\\s*u_BlockTex\\s*,[^;]+);").matcher(source);
        if (!sample.find()) return source;
        String pixel = sample.group(1);
        Matcher fog=Pattern.compile("fragColor\\s*=\\s*_linearFog\\s*\\(\\s*" + pixel + "\\s*,").matcher(source);
        if (!fog.find() || fog.start() < sample.end()) return source;
        // Lattice wraps Sodium's fragment body in ksg_original_main and declares main
        // afterwards. The varyings and helpers must precede the function using them.
        Matcher entry = FRAGMENT_ENTRY.matcher(source).region(0, sample.start());
        int declarationsAt = -1;
        while (entry.find()) declarationsAt = entry.start();
        if (declarationsAt < 0) return source;
        String normalExpr="dot(hexiePacked,hexiePacked)>0.1 ? hexiePacked : cross(dFdx(hexiePos),dFdy(hexiePos))";
        String albedoExpr="hexieTexture.rgb*hexieTint";
        String lighting = ("\nvec3 hexieAlb=" + albedoExpr + "; vec3 hexieNrm=" + normalExpr + ";\n"
                        + "if (hexieEnabled != 0) {\n"
                        + "    vec3 hexieVanillaLight = clamp(color.rgb / max(hexieAlb, vec3(0.008)), vec3(0.0), vec3(1.5));\n"
                        + "    if (hexieTranslucentPass != 0 && color.a < 0.96) {\n"
                        + "        bool hexieIsWater = color.a > 0.35 && (max(hexieTint.g, hexieTint.b) - hexieTint.r) > 0.05;\n"
                        + "        color = hexieIsWater\n"
                        + "            ? hexieShadeWater(hexiePos, hexieAlb, color.a, hexieNrm, hexieVanillaLight, hexieSky, hexieTint)\n"
                        + "            : hexieShadeGlass(hexiePos, hexieAlb, color.a, hexieNrm, hexieVanillaLight, hexieSky);\n"
                        + "    } else {\n"
                        + "        color.rgb = hexieShadeSurface(hexiePos, hexieAlb, hexieNrm, hexieVanillaLight, hexieSky, 0.12);\n"
                        + "    }\n"
                        + "}\n").replace("color", pixel);
        return source.substring(0, declarationsAt)
                + "in vec3 hexiePos, hexieTint, hexiePacked; in float hexieSky; uniform int hexieTranslucentPass;\n"
                + ForwardLight.FRAGMENT + "\n"
                + source.substring(declarationsAt, sample.start())
                + "vec4 hexieTexture=" + sample.group(2) + "; vec4 " + pixel + "=hexieTexture;"
                + source.substring(sample.end(), fog.start()) + lighting + source.substring(fog.start());
    }
}
