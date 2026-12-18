package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.ViewPassOwnership.Pass;

import static org.lwjgl.opengl.GL45C.*;

/** FULL geometry programs share the VAO and lighting math. Only styled instances fetch attributes 8..11. */
final class GeometryProgram {
    enum Kind {
        PLAIN("plain"), STYLED("styled");

        final String suffix;
        private final GeometryProgram[] programs = new GeometryProgram[2];

        Kind(String suffix) {
            this.suffix = suffix;
        }

        String defines() {
            return switch (this) {
                case PLAIN -> "";
                case STYLED -> "#define INSTANCE_STYLE\n";
            };
        }

        String vertexSource() {
            return "#version 450 core\n" + defines() + VERTEX;
        }

        String fragmentSource(boolean lighting) {
            return "#version 450 core\n" + defines()
                    + (lighting ? "#define FORWARD_LIGHT\n" : "")
                    + INPUTS + (lighting ? ForwardLight.FRAGMENT : "") + FRAGMENT;
        }

        String name(boolean lighting) {
            return "standard_geometry_" + suffix + (lighting ? "_forward" : "_lightmap");
        }

        GeometryProgram get(boolean lighting) {
            int index = lighting ? 1 : 0;
            if (programs[index] == null) {
                int id = ShaderBinaryCache.linkResidentVertexFragment(name(lighting), vertexSource(), fragmentSource(lighting));
                if (id != 0) programs[index] = new GeometryProgram(id, lighting);
            }
            return programs[index];
        }
    }

    private static final Kind[] KINDS = Kind.values();
    private static final float[] IDENTITY = {1, 0, 0, 0, 1, 0, 0, 0, 1};

    static void prewarm() {
        // Build both variants during resource loading. A later light switch only selects a live program.
        ready(false);
        ready(true);
    }

    static boolean ready(boolean lighting) {
        for (Kind kind : KINDS) {
            if (kind.get(lighting) == null) return false;
        }
        return true;
    }

    static void dispose() {
        for (Kind kind : KINDS) {
            for (int i = 0; i < kind.programs.length; i++) {
                GeometryProgram p = kind.programs[i];
                if (p != null) glDeleteProgram(p.id);
                kind.programs[i] = null;
            }
        }
    }

    private final int id;
    private final boolean lighting;
    private final int volumeOrigin, volumeSize, cutout, textureMode, modelView, projection, fogStart, fogEnd, fogColor;

    private GeometryProgram(int id, boolean lighting) {
        this.id = id;
        this.lighting = lighting;
        volumeOrigin = glGetUniformLocation(id, "u_VolumeOrigin");
        volumeSize = glGetUniformLocation(id, "u_VolumeSize");
        cutout = glGetUniformLocation(id, "u_Cutout");
        textureMode = glGetUniformLocation(id, "u_TextureMode");
        modelView = glGetUniformLocation(id, "u_ModelView");
        projection = glGetUniformLocation(id, "u_Projection");
        fogStart = glGetUniformLocation(id, "u_FogStart");
        fogEnd = glGetUniformLocation(id, "u_FogEnd");
        fogColor = glGetUniformLocation(id, "u_FogColor");
    }

    private int activeTextureMode = -1;

    void selectTexture(boolean translucent, boolean atlas) {
        int mode = (translucent ? 1 : 0) | (atlas ? 0 : 2);
        if (activeTextureMode != mode) {
            glUniform1i(textureMode, mode);
            activeTextureMode = mode;
        }
    }

    void draw(Pass pass, Vec eye, WorldLightVolume.Grid grid, float[] mv, float[] proj,
              float start, float end, float[] fog, Runnable draw) {
        GlStateManager._glUseProgram(id);
        if (grid != null) {
            glUniform3f(volumeOrigin, (float) (grid.x() - eye.x()), (float) (grid.y() - eye.y()), (float) (grid.z() - eye.z()));
            glUniform3f(volumeSize, grid.width(), grid.height(), grid.depth());
        } else {
            glUniform3f(volumeSize, 0, 0, 0);
        }
        glUniform1i(cutout, pass == Pass.CUTOUT ? 1 : 0);
        glUniformMatrix4fv(modelView, false, mv);
        glUniformMatrix4fv(projection, false, proj);
        glUniform1f(fogStart, start);
        glUniform1f(fogEnd, end);
        glUniform4f(fogColor, fog[0], fog[1], fog[2], fog[3]);
        if (lighting) {
            ForwardLight.drawWithProgram(id, eye, IDENTITY, false, ForwardLight.TARGET_GEOMETRY, draw);
        } else {
            draw.run();
        }
    }

    private static final String VERTEX = """
        layout(location = 0) in vec3 a_Pos;
        layout(location = 1) in vec3 a_Normal;
        layout(location = 2) in vec2 a_Uv;
        layout(location = 3) in vec4 a_Color;
        layout(location = 4) in vec2 a_Light;
        layout(location = 5) in vec4 i_Col0;
        layout(location = 6) in vec4 i_Col1;
        layout(location = 7) in vec4 i_Col2;
        #ifdef INSTANCE_STYLE
        layout(location = 8) in vec4 i_Tint;
        layout(location = 9) in vec4 i_UvRect;
        layout(location = 10) in vec4 i_LightCutout;
        layout(location = 11) in vec4 i_ShaderParams;
        #endif
        uniform mat4 u_ModelView;
        uniform mat4 u_Projection;
        out vec3 v_Pos;
        out vec3 v_Normal;
        out vec2 v_Uv;
        out vec4 v_Color;
        out vec2 v_Light;
        #ifdef INSTANCE_STYLE
        flat out vec4 v_StyleMeta;
        flat out vec4 v_ShaderParams;
        #endif
        void main() {
            mat3 groupRot = mat3(i_Col0.xyz, i_Col1.xyz, i_Col2.xyz);
            vec3 drawOffset = vec3(i_Col0.w, i_Col1.w, i_Col2.w);
            vec3 relPos = groupRot * a_Pos + drawOffset;
            v_Pos = relPos;
            mat3 cof = mat3(
                cross(groupRot[1], groupRot[2]),
                cross(groupRot[2], groupRot[0]),
                cross(groupRot[0], groupRot[1])
            );
            float det = dot(groupRot[0], cof[0]);
            float nSign = det < 0.0 ? -1.0 : 1.0;
            vec3 wn = (cof * a_Normal) * nSign;
            float wnLen2 = dot(wn, wn);
            v_Normal = wnLen2 > 1e-12 ? wn * inversesqrt(wnLen2) : a_Normal;
            v_Light = a_Light;
        #ifdef INSTANCE_STYLE
            v_Uv = a_Uv * i_UvRect.zw + i_UvRect.xy;
            v_Color = a_Color * i_Tint;
            v_StyleMeta = i_LightCutout;
            v_ShaderParams = i_ShaderParams;
        #else
            v_Uv = a_Uv;
            v_Color = a_Color;
        #endif
            gl_Position = u_Projection * (u_ModelView * vec4(relPos, 1.0));
        }
        """;

    private static final String INPUTS = """
        #ifdef GL_ARB_shader_storage_buffer_object
        #extension GL_ARB_shader_storage_buffer_object : enable
        #endif
        in vec3 v_Pos;
        in vec3 v_Normal;
        in vec2 v_Uv;
        in vec4 v_Color;
        in vec2 v_Light;
        #ifdef INSTANCE_STYLE
        flat in vec4 v_StyleMeta;
        flat in vec4 v_ShaderParams;
        #endif
        layout(binding = 0) uniform sampler2D u_Tex;
        layout(binding = 3) uniform sampler3D u_Volume;
        layout(binding = 2) uniform sampler2D u_Lightmap;
        uniform vec3 u_VolumeOrigin, u_VolumeSize;
        uniform int u_Cutout;
        uniform int u_TextureMode; // bit 0 translucent, bit 1 non-atlas
        uniform float u_FogStart;
        uniform float u_FogEnd;
        uniform vec4 u_FogColor;
        layout(location = 0) out vec4 fragColor;
        """;

    private static final String FRAGMENT = """
        void main() {
            // Preserve finer atlas details without bleeding adjacent sprites or changing host sampler state.
            vec4 tex = texture(u_Tex, v_Uv, u_TextureMode < 2 ? -0.5 : 0.0);
            float baseAlpha = tex.a * v_Color.a;
        #ifdef INSTANCE_STYLE
            float cutoutThresh = v_StyleMeta.w >= 0.0 ? v_StyleMeta.w : 0.5;
            if ((u_Cutout != 0 || v_StyleMeta.w >= 0.0) && baseAlpha < cutoutThresh) discard;
        #else
            if (u_Cutout != 0 && baseAlpha < 0.5) discard;
        #endif
            vec3 rawAlbedo = tex.rgb * v_Color.rgb;
            vec3 nrm = normalize(gl_FrontFacing ? v_Normal : -v_Normal);
            vec3 n2 = nrm * nrm;
            float mcShade = clamp(n2.x * 0.6 + n2.y * (nrm.y >= 0.0 ? 1.0 : 0.5) + n2.z * 0.8, 0.5, 1.0);
            vec3 albedo = rawAlbedo * mcShade;
            vec2 light = v_Light;
            if (u_VolumeSize.x > 0.0) {
                vec3 cell = v_Pos + nrm * 0.46 - u_VolumeOrigin;
                vec3 edge = min(cell, u_VolumeSize - cell);
                float weight = smoothstep(0.0, 16.0, min(edge.x, min(edge.y, edge.z)));
                light = mix(light, texture(u_Volume, clamp(cell / u_VolumeSize, vec3(0.002), vec3(0.998))).rg, weight);
            }
        #ifdef INSTANCE_STYLE
            bool hasBlockOverride = v_StyleMeta.y >= 0.0;
            bool hasSkyOverride = v_StyleMeta.z >= 0.0;
            if (hasBlockOverride) light.x = clamp(v_StyleMeta.y, 0.0, 1.0);
            if (hasSkyOverride) light.y = clamp(v_StyleMeta.z, 0.0, 1.0);
        #else
            const bool hasBlockOverride = false;
        #endif
        #ifdef FORWARD_LIGHT
            float hexieLocal = 1.0 - smoothstep(108.0, 124.0, length(v_Pos));
            float blockScale = (hexieEnabled != 0 && !hasBlockOverride) ? mix(1.0, 0.0, hexieLocal) : 1.0;
        #else
            const float blockScale = 1.0;
        #endif
            vec2 uv = (light * vec2(blockScale, 1.0) * 15.0 + 0.5) / 16.0;
            vec3 vanillaLight = texture(u_Lightmap, uv).rgb;
            if (u_TextureMode == 3 && baseAlpha < 0.004) discard;
        #ifdef FORWARD_LIGHT
        #ifdef INSTANCE_STYLE
            float specStrength = v_ShaderParams.x != 0.0 ? clamp(0.30 + v_ShaderParams.x, 0.0, 1.0) : 0.30;
        #else
            const float specStrength = 0.30;
        #endif
            vec4 shaded = u_TextureMode == 1
                    ? hexieShadeGlass(v_Pos, albedo, baseAlpha, nrm, vanillaLight, light.y)
                    : vec4(hexieShadeSurface(v_Pos, albedo, nrm, vanillaLight, light.y, specStrength), baseAlpha);
        #else
            vec4 shaded = vec4(albedo * vanillaLight, baseAlpha);
        #endif
            vec3 color = shaded.rgb;
        #ifdef INSTANCE_STYLE
            float emissive = max(0.0, v_StyleMeta.x);
            if (emissive > 0.0) {
                color = mix(color, rawAlbedo, min(emissive, 1.0));
                if (emissive > 1.0) {
                    color += rawAlbedo * (emissive - 1.0);
                }
            }
            if (v_ShaderParams.z != 0.0) {
                color = max(vec3(0.0), color * max(0.0, 1.0 + v_ShaderParams.z));
            }
            if (v_ShaderParams.w != 0.0) {
                float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
                color = max(vec3(0.0), mix(vec3(luma), color, max(0.0, 1.0 + v_ShaderParams.w)));
            }
            float fogFactor = v_ShaderParams.y > 0.0 ? clamp(1.0 - v_ShaderParams.y, 0.0, 1.0) : 1.0;
        #else
            const float fogFactor = 1.0;
        #endif
            if (u_FogEnd > u_FogStart) {
                float dist = length(v_Pos);
                float f = clamp((dist - u_FogStart) / (u_FogEnd - u_FogStart), 0.0, 1.0) * u_FogColor.a * fogFactor;
                color = mix(color, u_FogColor.rgb, f);
            }
            fragColor = vec4(color, shaded.a);
        }
        """;
}
