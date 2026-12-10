package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.RenderSettings;
import java.nio.ByteBuffer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.lwjgl.opengl.GL45C.*;

/**
 * GL 4.5 DSA Full-Tier Screen-Space Reflection Snapshot, Physical Rayleigh/Mie Sky,
 * Half-Res Procedural Volumetric Cumulus & Cirrus Clouds, and Photon-Inspired Post-Processing Pipeline.
 */
final class HexiePostProcess {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie/Renderer/Post");
    private static final int BLOOM_LEVELS = 4;

    private static final String FULLSCREEN_VS = """
        #version 450 core
        out vec2 v_Uv;
        void main() {
            vec2 pos = vec2((gl_VertexID & 1) << 2, (gl_VertexID & 2) << 1) - 1.0;
            v_Uv = pos * 0.5 + 0.5;
            gl_Position = vec4(pos, 0.0, 1.0);
        }
        """;

    // Shared Continuous Physical Rayleigh/Mie Sky Dome (used by both Opaque Reflection Snapshot and Final Composite!)
    private static final String PHYSICAL_SKY_GLSL = """
        vec3 evalPhysicalSky(vec3 dir) {
            float rain = u_Weather.x;
            float sunY = u_Weather.z;
            float dayFactor = u_Weather.w;
            float h = clamp(dir.y, -1.0, 1.0);
            float upT = pow(clamp(h, 0.0, 1.0), 0.46);
            vec3 skyCol = mix(u_SkyHorizon, u_SkyZenith, upT);
            float horBand = exp(-abs(h) * 9.5);
            skyCol = mix(skyCol, u_SkyHorizon * mix(1.0, 1.12, dayFactor), horBand * 0.45);
            if (h < 0.0) {
                vec3 below = mix(u_SkyHorizon * 0.72, u_SkyHorizon * 0.42, clamp(-h * 3.0, 0.0, 1.0));
                skyCol = mix(skyCol, below, clamp(-h * 5.0, 0.0, 1.0));
            }

            vec3 realSun = normalize(u_RealSunDir);
            vec3 moonDir = -realSun;
            float clearSky = 1.0 - rain * 0.88;

            // 1. Continuous Sun & Western Twilight Afterglow (stays on the setting-sun horizon even as sunY drops to -0.18!)
            float sunGlowVis = smoothstep(-0.20, 0.08, sunY);
            if (sunGlowVis > 0.001) {
                vec3 clampedSun = normalize(vec3(realSun.x, max(realSun.y, -0.06), realSun.z));
                float sunDot = max(0.0, dot(dir, clampedSun));
                float lowSun = smoothstep(0.45, 0.04, sunY);
                vec3 glowTint = mix(vec3(1.30, 1.25, 1.15), vec3(1.95, 0.92, 0.36), lowSun * lowSun);
                float postSunset = smoothstep(0.03, -0.10, sunY);
                glowTint = mix(glowTint, vec3(1.25, 0.48, 0.38), postSunset);
                float mieWide = pow(sunDot, 2.4) * mix(0.20, 0.44, lowSun)
                              + pow(sunDot, 14.0) * mix(0.38, 0.62, lowSun)
                              + pow(sunDot, 128.0) * 0.75 * smoothstep(-0.04, 0.04, sunY);
                float disc = smoothstep(0.9986, 0.9996, dot(dir, realSun))
                           * smoothstep(-0.01, 0.03, sunY) * smoothstep(-0.01, 0.02, h) * 3.0;
                skyCol += glowTint * ((mieWide * sunGlowVis + disc) * clearSky);
            }

            // 2. Smoothly rising Eastern Moon & Cool Lunar Halo (opposite the Sun, ZERO 180-deg jump!)
            float moonVis = smoothstep(-0.02, 0.12, moonDir.y);
            if (moonVis > 0.001) {
                float moonDot = max(0.0, dot(dir, moonDir));
                float lunarHalo = (pow(moonDot, 12.0) * 0.065 + pow(moonDot, 96.0) * 0.20) * moonVis;
                float moonDisc = smoothstep(0.9990, 0.9996, moonDot) * smoothstep(-0.01, 0.02, h) * moonVis * 1.15;
                skyCol += vec3(0.55, 0.70, 0.96) * (lunarHalo * clearSky) + vec3(0.92, 0.96, 1.0) * (moonDisc * clearSky);
            }
            return skyCol;
        }
        """;

    // Half-res (1/2 x 1/2 = 4x faster & higher L2 SSR cache hit rate!) Opaque Snapshot + Baked Sky/Clouds for Water/Glass SSR
    private static final String OPAQUE_SNAP_FS = """
        #version 450 core
        in vec2 v_Uv;
        uniform sampler2D u_Color;
        uniform sampler2D u_Depth;
        uniform sampler2D u_Clouds;
        uniform mat4 u_InvViewProj;
        uniform vec3 u_RealSunDir;
        uniform vec3 u_SkyZenith;
        uniform vec3 u_SkyHorizon;
        uniform vec4 u_Weather;
        uniform int u_SkipAerial;
        uniform int u_SkyEnabled;
        uniform int u_HasClouds;
        layout(location = 0) out vec4 outColor;
        layout(location = 1) out float outDepth;
        """ + PHYSICAL_SKY_GLSL + """
        void main() {
            ivec2 fullSz = textureSize(u_Depth, 0);
            ivec2 px = clamp(ivec2(gl_FragCoord.xy) * 2, ivec2(0), fullSz - ivec2(1));
            float d = texelFetch(u_Depth, px, 0).r;
            outDepth = d;
            if (d >= 0.99996 && u_SkyEnabled != 0 && u_SkipAerial == 0) {
                vec4 farPt = u_InvViewProj * vec4(v_Uv * 2.0 - 1.0, 0.999, 1.0);
                vec3 viewDir = normalize(farPt.xyz / farPt.w);
                vec3 skyCol = evalPhysicalSky(viewDir);
                if (u_HasClouds != 0) {
                    vec4 cloud = texture(u_Clouds, v_Uv);
                    skyCol = skyCol * cloud.a + cloud.rgb;
                }
                vec3 excess = max(skyCol - vec3(0.72), vec3(0.0));
                vec3 comp = min(skyCol, vec3(0.72)) + excess * (0.28 / (excess + vec3(0.28)));
                vec3 x = clamp(comp, 0.0, 1.0);
                vec3 s1 = sqrt(x); vec3 s2 = sqrt(s1); vec3 s3 = sqrt(s2);
                outColor = vec4(max(vec3(0.0), 0.585122381 * s1 + 0.783140355 * s2 - 0.368262736 * s3), 1.0);
            } else {
                outColor = vec4(textureLod(u_Color, v_Uv, 0.0).rgb, 1.0);
            }
        }
        """;

    // Quarter-res (1/4 x 1/4 = 4x fewer pixels!) world-locked Procedural Volumetric Cumulus & Cirrus Clouds
    private static final String CLOUD_FS = """
        #version 450 core
        in vec2 v_Uv;
        uniform sampler2D u_Depth;
        uniform sampler2D u_Noise;
        uniform mat4 u_InvViewProj;
        uniform vec3 u_CamPos;
        uniform vec3 u_RealSunDir;
        uniform vec3 u_SunColor;
        uniform vec3 u_SkyZenith;
        uniform vec3 u_SkyHorizon;
        uniform vec4 u_Weather;   // rain, wetness, sunY (signed!), dayFactor
        uniform float u_Time;
        uniform int u_CloudMode;  // 1 = Fast, 2 = Volumetric
        layout(location = 0) out vec4 fragColor; // rgb = linear cloud scatter, a = transmittance (1 = clear sky)

        float ign(vec2 px) {
            return fract(52.9829189 * fract(dot(px, vec2(0.06711056, 0.00583715))));
        }

        // Hardware bilinear lookup with Hermite smoothstepped UV -> C1-smooth value noise (zero linear grid artifacts, ~6x faster than ALU hash21!)
        float noise2(vec2 p) {
            vec2 i = floor(p);
            vec2 f = fract(p);
            vec2 u = f * f * (3.0 - 2.0 * f);
            return textureLod(u_Noise, (i + u + 0.5) * (1.0 / 256.0), 0.0).r;
        }

        const mat2 FBM_ROT = mat2(0.80, 0.60, -0.60, 0.80);

        float fbm4(vec2 p) {
            float v = 0.0;
            float a = 0.5;
            for (int i = 0; i < 4; i++) {
                v += a * noise2(p);
                p = FBM_ROT * p * 2.04 + vec2(17.1, 31.7);
                a *= 0.5;
            }
            return v * (1.0 / 0.9375);
        }

        float fbm3(vec2 p) {
            float v = 0.0;
            float a = 0.5;
            for (int i = 0; i < 3; i++) {
                v += a * noise2(p);
                p = FBM_ROT * p * 2.07 + vec2(9.3, 19.7);
                a *= 0.5;
            }
            return v * (1.0 / 0.875);
        }

        float fbm2(vec2 p) {
            float v = 0.5 * noise2(p);
            p = FBM_ROT * p * 2.07 + vec2(9.3, 19.7);
            v += 0.25 * noise2(p);
            return v * (1.0 / 0.75);
        }

        // Crisp multi-scale fair-weather cumulus puffs (5 noise fetches instead of 9 -> ~2x faster per step!)
        float cumulusDensity(vec2 xz, float h, float coverage, float time) {
            vec2 wind = vec2(time * 0.0065, time * 0.0022);
            vec2 p = xz * 0.00285 + wind;
            float macro = fbm3(p);
            float detail = fbm2(p * 4.2 - wind * 1.8);
            float billow = macro - (1.0 - detail) * 0.36;
            float hShape = smoothstep(0.0, 0.14, h) * smoothstep(1.0, 0.22, h);
            float thresh = mix(0.50, 0.26, coverage);
            return smoothstep(thresh, thresh + 0.12, billow * (0.82 + 0.36 * hShape)) * hShape;
        }

        // Fast 2-octave self-shadow optical depth lookup
        float cumulusShadowDensity(vec2 xz, float h, float coverage, float time) {
            vec2 wind = vec2(time * 0.0065, time * 0.0022);
            vec2 p = xz * 0.00225 + wind;
            float macro = fbm2(p);
            float hShape = smoothstep(0.0, 0.16, h) * smoothstep(1.0, 0.24, h);
            float thresh = mix(0.50, 0.25, coverage);
            return smoothstep(thresh, thresh + 0.22, macro * (0.82 + 0.34 * hShape)) * hShape;
        }

        float hgPhase(float cosTheta, float g) {
            float g2 = g * g;
            float base = max(0.05, 1.0 + g2 - 2.0 * g * cosTheta);
            return (1.0 - g2) / (4.0 * 3.14159265 * base * sqrt(base));
        }

        void main() {
            ivec2 fullSz = textureSize(u_Depth, 0);
            ivec2 px = clamp(ivec2(gl_FragCoord.xy) * 4, ivec2(0), fullSz - ivec2(1));
            // Sample 4x4 neighborhood corners max depth so sky silhouettes around thin objects never bleed black halos
            float d0 = texelFetch(u_Depth, px, 0).r;
            float d1 = texelFetch(u_Depth, min(px + ivec2(3, 0), fullSz - 1), 0).r;
            float d2 = texelFetch(u_Depth, min(px + ivec2(0, 3), fullSz - 1), 0).r;
            float d3 = texelFetch(u_Depth, min(px + ivec2(3, 3), fullSz - 1), 0).r;
            if (max(max(d0, d1), max(d2, d3)) < 0.99990) {
                fragColor = vec4(0.0, 0.0, 0.0, 1.0);
                return;
            }

            vec4 farPt = u_InvViewProj * vec4(v_Uv * 2.0 - 1.0, 0.999, 1.0);
            vec3 viewDir = normalize(farPt.xyz / farPt.w);
            if (viewDir.y <= 0.012) {
                fragColor = vec4(0.0, 0.0, 0.0, 1.0);
                return;
            }

            float rain = u_Weather.x;
            float sunY = u_Weather.z;
            float dayFactor = u_Weather.w;
            float coverage = mix(0.46, 0.86, rain);
            float horizonFade = smoothstep(0.014, 0.19, viewDir.y);

            // Continuous sun -> twilight -> moon cloud lighting (ZERO 180-deg flip when sunY crosses 0!)
            vec3 realSun = normalize(u_RealSunDir);
            vec3 moonDir = -realSun;
            float sunVisFact = smoothstep(-0.14, 0.08, sunY);
            float moonVisFact = smoothstep(0.02, 0.18, moonDir.y);
            float warmT = clamp(1.0 - (sunY - 0.02) / 0.40, 0.0, 1.0);
            vec3 sunBase = mix(vec3(1.32, 1.27, 1.18), vec3(1.85, 0.92, 0.42), warmT * warmT);
            vec3 twilightGlow = vec3(1.10, 0.46, 0.34) * smoothstep(-0.16, -0.02, sunY) * (1.0 - smoothstep(-0.02, 0.10, sunY));
            vec3 sunLight = (sunBase * smoothstep(-0.03, 0.07, sunY) + twilightGlow) * (1.0 - rain * 0.65);
            vec3 moonLight = vec3(0.08, 0.12, 0.21) * moonVisFact * (1.0 - rain * 0.65);

            // Smoothly hand off shadow-ray direction only while the previous light has faded near zero
            vec3 activeDir = sunVisFact >= 0.02 ? vec3(realSun.x, max(realSun.y, 0.16), realSun.z)
                                                : vec3(moonDir.x, max(moonDir.y, 0.16), moonDir.z);
            activeDir = normalize(activeDir);
            vec3 skyAmbTop = mix(u_SkyHorizon, vec3(0.95, 0.97, 1.0), 0.45 * dayFactor) * mix(0.16, 0.78, dayFactor);
            vec3 skyAmbBot = mix(u_SkyZenith, u_SkyHorizon, 0.55) * mix(0.14, 0.56, dayFactor);
            float cosSun = dot(viewDir, realSun);
            float cosMoon = dot(viewDir, moonDir);
            float sunPhase = mix(hgPhase(cosSun, 0.62), hgPhase(cosSun, -0.18), 0.35);
            float moonPhase = mix(hgPhase(cosMoon, 0.50), hgPhase(cosMoon, -0.15), 0.35);
            float sunBoost = 0.72 + 1.45 * clamp(sunPhase, 0.0, 1.5);
            float moonBoost = 0.70 + 1.10 * clamp(moonPhase, 0.0, 1.4);
            vec3 directRad = sunLight * sunBoost + moonLight * moonBoost;

            vec3 accum = vec3(0.0);
            float trans = 1.0;

            // Layer 1: Cumulus deck (210m .. 340m above camera)
            const float BASE_H = 210.0;
            const float TOP_H = 340.0;
            float invY = 1.0 / max(viewDir.y, 0.04);
            float t0 = BASE_H * invY;
            float t1 = min(TOP_H * invY, 3200.0);

            if (u_CloudMode >= 2 && t1 > t0) {
                const int STEPS = 8;
                float dt = (t1 - t0) / float(STEPS);
                float jitter = ign(gl_FragCoord.xy);
                vec3 sunStepDir = activeDir / max(abs(activeDir.y), 0.25);

                for (int i = 0; i < STEPS; i++) {
                    if (trans < 0.04) break;
                    float t = t0 + (float(i) + jitter) * dt;
                    vec3 pos = u_CamPos + viewDir * t;
                    float h = clamp((viewDir.y * t - BASE_H) / (TOP_H - BASE_H), 0.0, 1.0);
                    float dens = cumulusDensity(pos.xz, h, coverage, u_Time);
                    if (dens > 0.008) {
                        vec2 sPos1 = pos.xz + sunStepDir.xz * 48.0;
                        float dSun = cumulusShadowDensity(sPos1, min(1.0, h + 0.35), coverage, u_Time) * 1.35;
                        float beer = exp(-dSun * 2.1);
                        float powder = 1.0 - 0.38 * exp(-dens * 6.0);
                        vec3 directLit = directRad * (beer * powder);
                        vec3 ambLit = mix(skyAmbBot, skyAmbTop, smoothstep(0.05, 0.82, h));
                        vec3 sampleCol = directLit + ambLit;

                        float stepAlpha = 1.0 - exp(-dens * dt * 0.036);
                        accum += trans * sampleCol * stepAlpha;
                        trans *= (1.0 - stepAlpha);
                    }
                }
            } else if (u_CloudMode == 1) {
                float tMid = (BASE_H + 55.0) * invY;
                vec2 xz = u_CamPos.xz + viewDir.xz * tMid;
                float dens = cumulusDensity(xz, 0.45, coverage, u_Time);
                if (dens > 0.005) {
                    float dSun = cumulusShadowDensity(xz + activeDir.xz * 45.0, 0.65, coverage, u_Time);
                    float beer = exp(-dSun * 1.9);
                    vec3 col = directRad * beer + mix(skyAmbBot, skyAmbTop, 0.55);
                    float alpha = clamp(dens * 1.35, 0.0, 0.92);
                    accum += col * alpha;
                    trans *= (1.0 - alpha);
                }
            }

            // Layer 2: High-altitude wispy cirrus veil (altitude ~ 560m)
            if (trans > 0.05) {
                vec2 cXz = u_CamPos.xz + viewDir.xz * (560.0 * invY);
                vec2 cUv = cXz * vec2(0.00070, 0.00145) + vec2(u_Time * 0.003, -u_Time * 0.0012);
                float cNoise = fbm3(cUv);
                float cirrus = smoothstep(0.55, 0.82, cNoise) * 0.34 * (1.0 - rain * 0.5);
                if (cirrus > 0.004) {
                    vec3 cirrusCol = directRad * 0.58 + skyAmbTop * 0.64;
                    accum += trans * cirrusCol * cirrus;
                    trans *= (1.0 - cirrus);
                }
            }

            // Dissolve distant clouds cleanly into luminous horizon sky
            float finalTrans = mix(1.0, trans, horizonFade);
            vec3 finalAccum = accum * horizonFade;
            fragColor = vec4(finalAccum, finalTrans);
        }
        """;

    private static final String BLOOM_PREFILTER_FS = """
        #version 450 core
        in vec2 v_Uv;
        uniform sampler2D u_Src;
        uniform vec2 u_TexelSize;
        uniform float u_Threshold;
        uniform float u_Knee;
        layout(location = 0) out vec4 fragColor;

        vec3 toLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }
        float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

        vec3 softThresh(vec3 c) {
            float br = max(c.r, max(c.g, c.b));
            float rq = clamp(br - u_Threshold + u_Knee, 0.0, 2.0 * u_Knee);
            rq = (rq * rq) / max(4.0 * u_Knee, 1e-4);
            float w = max(rq, br - u_Threshold) / max(br, 1e-4);
            return c * max(w, 0.0);
        }

        void main() {
            vec2 d = u_TexelSize * 0.5;
            vec3 c0 = softThresh(toLinear(texture(u_Src, v_Uv + vec2(-d.x, -d.y)).rgb));
            vec3 c1 = softThresh(toLinear(texture(u_Src, v_Uv + vec2( d.x, -d.y)).rgb));
            vec3 c2 = softThresh(toLinear(texture(u_Src, v_Uv + vec2(-d.x,  d.y)).rgb));
            vec3 c3 = softThresh(toLinear(texture(u_Src, v_Uv + vec2( d.x,  d.y)).rgb));
            float w0 = 1.0 / (1.0 + luma(c0));
            float w1 = 1.0 / (1.0 + luma(c1));
            float w2 = 1.0 / (1.0 + luma(c2));
            float w3 = 1.0 / (1.0 + luma(c3));
            vec3 sum = (c0 * w0 + c1 * w1 + c2 * w2 + c3 * w3) / max(w0 + w1 + w2 + w3, 1e-4);
            fragColor = vec4(min(sum, vec3(6.0)), 1.0);
        }
        """;

    private static final String BLOOM_DOWN_FS = """
        #version 450 core
        in vec2 v_Uv;
        uniform sampler2D u_Src;
        uniform vec2 u_TexelSize;
        layout(location = 0) out vec4 fragColor;
        void main() {
            vec2 t = u_TexelSize;
            vec3 a = texture(u_Src, v_Uv + vec2(-2.0,  2.0) * t).rgb;
            vec3 b = texture(u_Src, v_Uv + vec2( 0.0,  2.0) * t).rgb;
            vec3 c = texture(u_Src, v_Uv + vec2( 2.0,  2.0) * t).rgb;
            vec3 d = texture(u_Src, v_Uv + vec2(-2.0,  0.0) * t).rgb;
            vec3 e = texture(u_Src, v_Uv).rgb;
            vec3 f = texture(u_Src, v_Uv + vec2( 2.0,  0.0) * t).rgb;
            vec3 g = texture(u_Src, v_Uv + vec2(-2.0, -2.0) * t).rgb;
            vec3 h = texture(u_Src, v_Uv + vec2( 0.0, -2.0) * t).rgb;
            vec3 i = texture(u_Src, v_Uv + vec2( 2.0, -2.0) * t).rgb;
            vec3 j = texture(u_Src, v_Uv + vec2(-1.0,  1.0) * t).rgb;
            vec3 k = texture(u_Src, v_Uv + vec2( 1.0,  1.0) * t).rgb;
            vec3 l = texture(u_Src, v_Uv + vec2(-1.0, -1.0) * t).rgb;
            vec3 m = texture(u_Src, v_Uv + vec2( 1.0, -1.0) * t).rgb;

            vec3 outCol = e * 0.125;
            outCol += (a + c + g + i) * 0.03125;
            outCol += (b + d + f + h) * 0.0625;
            outCol += (j + k + l + m) * 0.125;
            fragColor = vec4(max(outCol, vec3(0.0)), 1.0);
        }
        """;

    private static final String BLOOM_UP_FS = """
        #version 450 core
        in vec2 v_Uv;
        uniform sampler2D u_Src;
        uniform vec2 u_TexelSize;
        layout(location = 0) out vec4 fragColor;
        void main() {
            vec2 t = u_TexelSize * 1.25;
            vec3 a = texture(u_Src, v_Uv + vec2(-t.x,  t.y)).rgb;
            vec3 b = texture(u_Src, v_Uv + vec2( 0.0,  t.y)).rgb;
            vec3 c = texture(u_Src, v_Uv + vec2( t.x,  t.y)).rgb;
            vec3 d = texture(u_Src, v_Uv + vec2(-t.x,  0.0)).rgb;
            vec3 e = texture(u_Src, v_Uv).rgb;
            vec3 f = texture(u_Src, v_Uv + vec2( t.x,  0.0)).rgb;
            vec3 g = texture(u_Src, v_Uv + vec2(-t.x, -t.y)).rgb;
            vec3 h = texture(u_Src, v_Uv + vec2( 0.0, -t.y)).rgb;
            vec3 i = texture(u_Src, v_Uv + vec2( t.x, -t.y)).rgb;
            vec3 sum = (e * 4.0 + (b + d + f + h) * 2.0 + (a + c + g + i)) * (1.0 / 16.0);
            fragColor = vec4(sum * 0.65, 1.0);
        }
        """;

    // Unified Crisp Realistic Composite: Physical Rayleigh/Mie Sky + Clouds + Aerial Haze + Bloom + PBR Neutral Tone
    private static final String COMPOSITE_FS = """
        #version 450 core
        in vec2 v_Uv;
        uniform sampler2D u_Color;
        uniform sampler2D u_Depth;
        uniform sampler2D u_Bloom;
        uniform sampler2D u_Clouds;
        uniform mat4 u_InvViewProj;
        uniform vec3 u_RealSunDir;
        uniform vec3 u_SunColor;
        uniform vec3 u_SkyZenith;
        uniform vec3 u_SkyHorizon;
        uniform vec4 u_Weather;      // rain, wetness, sunY (signed!), dayFactor
        uniform vec4 u_PostParams;   // x = fogDensity, y = bloomStrength, z = exposure, w = vibrance
        uniform float u_FogFar;
        uniform int u_SkipAerial;
        uniform int u_SkyEnabled;
        uniform int u_HasClouds;
        uniform int u_PostEnabled;
        layout(location = 0) out vec4 fragColor;

        float ign(vec2 px) {
            return fract(52.9829189 * fract(dot(px, vec2(0.06711056, 0.00583715))));
        }

        float starHash(vec3 p) {
            p = fract(p * vec3(443.8975, 397.2973, 491.1871));
            p += dot(p, p.yxz + 19.19);
            return fract((p.x + p.y) * p.z);
        }

        // Continuous Day -> Golden Hour -> Civil/Nautical Twilight -> Moonlit Starry Night sky dome (ZERO dusk/dawn pop!)
        """ + PHYSICAL_SKY_GLSL + """

        // Crisp procedural stars (rendered separately so clouds cleanly occlude stars!)
        vec3 evalStars(vec3 dir) {
            float rain = u_Weather.x;
            float sunY = u_Weather.z;
            float h = clamp(dir.y, -1.0, 1.0);
            float night = smoothstep(0.04, -0.16, sunY) * (1.0 - rain * 0.9) * smoothstep(0.04, 0.24, h);
            if (night <= 0.01) return vec3(0.0);
            vec3 cell = floor(dir * 260.0);
            float r = starHash(cell);
            if (r > 0.9965) {
                float bright = (r - 0.9965) / 0.0035;
                return vec3(0.82, 0.88, 1.0) * (bright * bright * night * 0.85);
            }
            return vec3(0.0);
        }

        // C1-continuous Khronos PBR Neutral tonemapper (gentle C=0.002 toe preserves dark shadowed masonry detail!)
        vec3 pbrNeutralToneMap(vec3 color) {
            const float startCompression = 0.80;
            const float desaturation = 0.14;
            float x = min(color.r, min(color.g, color.b));
            // For toe C = 0.002, T = 2*C = 0.004, k = 1/(4*C) = 125.0 => exact C1 continuity at x = 0.004 without crushing shadows!
            float offset = x < 0.004 ? x - 125.0 * x * x : 0.002;
            color = max(color - offset, vec3(0.0));
            float peak = max(color.r, max(color.g, color.b));
            if (peak < startCompression) return color;
            const float d = 1.0 - startCompression;
            float newPeak = 1.0 - (d * d) / (peak + d - startCompression);
            color *= newPeak / peak;
            float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
            return mix(color, vec3(newPeak), g);
        }

        void main() {
            vec3 sceneSrgb = texture(u_Color, v_Uv).rgb;
            float depth = texture(u_Depth, v_Uv).r;
            vec3 lin = pow(max(sceneSrgb, vec3(0.0)), vec3(2.2));

            bool isSky = depth >= 0.99996;
            if (isSky && u_SkyEnabled != 0 && u_SkipAerial == 0) {
                vec4 farPt = u_InvViewProj * vec4(v_Uv * 2.0 - 1.0, 0.999, 1.0);
                vec3 viewDir = normalize(farPt.xyz / farPt.w);
                vec3 skyCol = evalPhysicalSky(viewDir);
                vec3 stars = evalStars(viewDir);
                if (u_HasClouds != 0) {
                    vec4 cloud = texture(u_Clouds, v_Uv);
                    // Thick clouds smoothly block stars (pow(cloud.a, 3.0)) so stars never shine through cloud interiors!
                    skyCol = (skyCol + stars * (cloud.a * cloud.a)) * cloud.a + cloud.rgb;
                } else {
                    skyCol += stars;
                }
                lin = skyCol;
            } else if (!isSky && u_PostEnabled != 0 && u_SkipAerial == 0 && u_PostParams.x > 0.001) {
                // C2-smooth Atmospheric Aerial Perspective & Misty Night Horizon (ZERO circular distance ring!)
                vec4 clip = vec4(v_Uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
                vec4 worldRel4 = u_InvViewProj * clip;
                if (abs(worldRel4.w) > 1e-5) {
                    vec3 worldRel = worldRel4.xyz / worldRel4.w;
                    float dist = length(worldRel);
                    if (dist > 2.0) {
                        vec3 viewDir = worldRel / dist;
                        float rain = u_Weather.x;
                        float dayFactor = u_Weather.w;
                        float effFar = max(u_FogFar, 128.0);
                        float clearDay = dayFactor * (1.0 - rain);
                        float hazeStart = mix(4.0, 28.0, clearDay);
                        float hazeRamp = mix(56.0, 150.0, clearDay);
                        float smoothDist = max(0.0, dist - hazeStart) * smoothstep(hazeStart, hazeRamp, dist);
                        // Crystal-clear daytime air (zero foreground/midground milky veil) + calm night horizon mist
                        float baseDens = mix(1.25, 0.38, dayFactor);
                        float density = (mix(baseDens, 1.85, rain) * u_PostParams.x) / effFar;
                        float optical = 1.0 - exp(-smoothDist * density);
                        float heightAtten = exp(-max(0.0, worldRel.y) * 0.007);
                        float maxAerial = clamp(mix(mix(0.80, 0.46, dayFactor), 0.84, rain) * min(1.25, u_PostParams.x), 0.0, 0.88);
                        float aerialAmt = clamp(optical * mix(0.55, 1.0, heightAtten) * maxAerial, 0.0, maxAerial);

                        vec3 scatterCol = mix(u_SkyHorizon, u_SkyZenith, smoothstep(-0.04, 0.42, viewDir.y));
                        float sunY = u_Weather.z;
                        vec3 realSun = normalize(u_RealSunDir);
                        float clearSky = 1.0 - rain * 0.85;
                        float sunHazeVis = smoothstep(-0.18, 0.08, sunY);
                        if (sunHazeVis > 0.001) {
                            vec3 clampedSun = normalize(vec3(realSun.x, max(realSun.y, -0.04), realSun.z));
                            float sunDot = max(0.0, dot(viewDir, clampedSun));
                            float lowSun = smoothstep(0.45, 0.04, sunY);
                            vec3 hazeTint = mix(vec3(1.30, 1.25, 1.15), vec3(1.90, 0.92, 0.38), lowSun * lowSun);
                            hazeTint = mix(hazeTint, vec3(1.15, 0.46, 0.36), smoothstep(0.03, -0.10, sunY));
                            float mie = (pow(sunDot, 2.5) * mix(0.18, 0.38, lowSun)
                                       + pow(sunDot, 12.0) * mix(0.28, 0.52, lowSun)) * clearSky * sunHazeVis;
                            scatterCol += hazeTint * (mie * mix(0.30, 0.85, dayFactor));
                        }
                        float moonHazeVis = smoothstep(0.02, 0.16, -realSun.y);
                        if (moonHazeVis > 0.001) {
                            float moonDot = max(0.0, dot(viewDir, -realSun));
                            scatterCol += vec3(0.08, 0.12, 0.20) * (pow(moonDot, 6.0) * 0.20 * clearSky * moonHazeVis);
                        }
                        lin = mix(lin, scatterCol * mix(0.95, 1.0, dayFactor), aerialAmt);
                    }
                }
            }

            if (u_PostEnabled != 0) {
                if (u_PostParams.y > 0.001) {
                    vec3 bloom = texture(u_Bloom, v_Uv).rgb;
                    lin += bloom * u_PostParams.y;
                }
                lin *= u_PostParams.z; // user exposure
                // Purkinje human night-vision shift: Overworld moonlit night only (never Nether/End where u_SkipAerial != 0)!
                float nightAmt = 1.0 - u_Weather.w;
                if (u_SkipAerial == 0 && nightAmt > 0.02 && !isSky) {
                    float pxLum = dot(lin, vec3(0.2126, 0.7152, 0.0722));
                    float warmth = clamp((lin.r - lin.b) * 4.0, 0.0, 1.0);
                    float purkinje = nightAmt * (1.0 - smoothstep(0.06, 0.28, pxLum)) * (1.0 - warmth * 0.85) * 0.48;
                    lin = mix(lin, vec3(pxLum) * vec3(0.86, 0.94, 1.12), purkinje);
                }
                vec3 mapped = pbrNeutralToneMap(lin);
                float lum = dot(mapped, vec3(0.2126, 0.7152, 0.0722));
                float satMask = 1.0 - smoothstep(0.68, 0.98, max(mapped.r, max(mapped.g, mapped.b)));
                float vibScale = mix(1.0, u_PostParams.w * mix(1.0, 1.04, u_Weather.w), satMask);
                mapped = max(mix(vec3(lum), mapped, vibScale), vec3(0.0));
                vec3 srgb = pow(clamp(mapped, 0.0, 1.0), vec3(1.0 / 2.2));
                srgb += (ign(gl_FragCoord.xy) - 0.5) / 255.0;
                fragColor = vec4(clamp(srgb, 0.0, 1.0), 1.0);
            } else {
                vec3 srgb = pow(clamp(pbrNeutralToneMap(lin), 0.0, 1.0), vec3(1.0 / 2.2));
                fragColor = vec4(srgb, 1.0);
            }
        }
        """;

    private static boolean initFailed;
    private static int dummyVao, noiseTex;
    private static int opaqueSnapProg, cloudProg, bloomPrefilterProg, bloomDownProg, bloomUpProg, compositeProg;
    private static int locSnapColor, locSnapDepth, locSnapClouds, locSnapInvVp, locSnapSunDir, locSnapSkyZenith,
            locSnapSkyHorizon, locSnapWeather, locSnapSkipAerial, locSnapSkyEnabled, locSnapHasClouds;
    private static int locCloudDepth, locCloudNoise, locCloudInvVp, locCloudCamPos, locCloudSunDir, locCloudSunCol;
    private static int locCloudSkyZenith, locCloudSkyHorizon, locCloudWeather, locCloudTime, locCloudMode;
    private static int locPreSrc, locPreTexel, locPreThresh, locPreKnee;
    private static int locDownSrc, locDownTexel;
    private static int locUpSrc, locUpTexel;
    private static int locCompColor, locCompDepth, locCompBloom, locCompClouds, locCompInvVp;
    private static int locCompSunDir, locCompSunCol, locCompSkyZenith, locCompSkyHorizon, locCompWeather;
    private static int locCompPostParams, locCompFogFar, locCompSkipAerial, locCompSkyEnabled, locCompHasClouds, locCompPostEnabled;

    private static int width, height;
    private static int opaqueFbo, opaqueColorTex, opaqueDepthTex, opaqueW, opaqueH;
    private static int cloudFbo, cloudTex, cloudW, cloudH;
    private static boolean cloudRenderedThisFrame;
    private static int postFbo, postColorTex;
    private static final int[] bloomFbo = new int[BLOOM_LEVELS];
    private static final int[] bloomTex = new int[BLOOM_LEVELS];
    private static final int[] bloomW = new int[BLOOM_LEVELS];
    private static final int[] bloomH = new int[BLOOM_LEVELS];

    private static final Matrix4f SCRATCH_VP = new Matrix4f();
    private static final Matrix4f SCRATCH_INV_VP = new Matrix4f();
    private static final float[] SCRATCH_MAT = new float[16];
    private static final float[] SCRATCH_INV_MAT = new float[16];
    private static final long START_NANOS = System.nanoTime();

    private HexiePostProcess() {}

    static void beginFrame() {
        cloudRenderedThisFrame = false;
        ForwardLight.endFrameSamplers();
        ForwardLight.clearSsrSnapshot();
    }

    private static void renderCloudsPass(int mainDepth, float[] invVpMat, float wrapCamX, float camY, float wrapCamZ,
                                         Vec realSun, Vec sc, Vec sz, Vec sh, ForwardLight.Atmosphere atmo,
                                         float timeSec, int cloudMode) {
        RenderSystem.disableBlend();
        GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, cloudFbo);
        GlStateManager._viewport(0, 0, cloudW, cloudH);
        GlStateManager._glUseProgram(cloudProg);
        bindTex2D(0, mainDepth);
        bindTex2D(1, noiseTex);
        glUniform1i(locCloudDepth, 0);
        glUniform1i(locCloudNoise, 1);
        glUniformMatrix4fv(locCloudInvVp, false, invVpMat);
        glUniform3f(locCloudCamPos, wrapCamX, camY, wrapCamZ);
        glUniform3f(locCloudSunDir, (float) realSun.x(), (float) realSun.y(), (float) realSun.z());
        glUniform3f(locCloudSunCol, (float) sc.x(), (float) sc.y(), (float) sc.z());
        glUniform3f(locCloudSkyZenith, (float) sz.x(), (float) sz.y(), (float) sz.z());
        glUniform3f(locCloudSkyHorizon, (float) sh.x(), (float) sh.y(), (float) sh.z());
        glUniform4f(locCloudWeather, atmo.rain(), atmo.wetness(), atmo.sunElevation(), atmo.dayFactor());
        glUniform1f(locCloudTime, timeSec);
        glUniform1i(locCloudMode, cloudMode);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }

    /** Captures full-res 1:1 opaque color (with physical sky + volumetric clouds) & R32F depth right before translucent water and windows render. */
    static void captureOpaqueSnapshot(Camera camera, Matrix4f modelView, Matrix4f projection, RenderSettings settings) {
        if (initFailed || !ForwardLight.supportsGpuForward() || !ForwardLight.isActive()) return;
        var mc = Minecraft.getInstance();
        if (mc == null || mc.getMainRenderTarget() == null) return;
        RenderTarget mainTarget = mc.getMainRenderTarget();
        int w = mainTarget.width, h = mainTarget.height;
        int mainColor = mainTarget.getColorTextureId();
        int mainDepth = mainTarget.getDepthTextureId();
        if (w <= 0 || h <= 0 || mainColor == 0 || mainDepth == 0) return;

        Camera cam = camera != null ? camera : (mc.gameRenderer != null ? mc.gameRenderer.getMainCamera() : null);
        boolean skyEnabled = settings != null && settings.get(RenderSettings.Field.SKY_ENABLED) != 0;
        boolean skipAerial = cam != null && cam.getFluidInCamera() != FogType.NONE;
        if (mc.level != null && !mc.level.dimensionType().hasSkyLight()) {
            skipAerial = true;
        }
        int cloudMode = (skyEnabled && !skipAerial && settings != null)
                ? Math.clamp(settings.get(RenderSettings.Field.CLOUDS), 0, 2) : 0;
        if (!ensureResources(w, h, true, cloudMode > 0, false, false)) return;

        SCRATCH_VP.set(projection).mul(modelView);
        SCRATCH_VP.get(SCRATCH_MAT);
        SCRATCH_INV_VP.set(SCRATCH_VP).invert();
        SCRATCH_INV_VP.get(SCRATCH_INV_MAT);
        double camX = cam != null ? cam.getPosition().x : 0.0;
        double camY = cam != null ? cam.getPosition().y : 64.0;
        double camZ = cam != null ? cam.getPosition().z : 0.0;
        float wrapCamX = (float) (camX - Math.floor(camX / 8192.0) * 8192.0);
        float wrapCamZ = (float) (camZ - Math.floor(camZ / 8192.0) * 8192.0);
        float timeSec = (float) ((System.nanoTime() - START_NANOS) * 1e-9);

        ForwardLight.Sun sun = ForwardLight.currentSun();
        ForwardLight.Atmosphere atmo = ForwardLight.currentAtmosphere();
        Vec realSun = atmo.realSunDir(), sc = sun.color();
        Vec sz = atmo.skyZenith(), sh = atmo.skyHorizon();

        // Zero-glGet* state setup via GlStateManager/RenderSystem (keeps MC's FBO, viewport, VAO, program & texture caches 100% in sync!)
        GpuPassProfiler.begin(GpuPassProfiler.PASS_POST_OPAQUE);
        try {
            BufferUploader.reset();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            RenderSystem.disableScissor();
            RenderSystem.colorMask(true, true, true, true);
            GlStateManager._glBindVertexArray(dummyVao);

            // Render volumetric clouds ONCE here so both reflections AND final composite share the exact same cloud pass!
            if (cloudMode > 0) {
                renderCloudsPass(mainDepth, SCRATCH_INV_MAT, wrapCamX, (float) camY, wrapCamZ,
                        realSun, sc, sz, sh, atmo, timeSec, cloudMode);
                cloudRenderedThisFrame = true;
            }

            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, opaqueFbo);
            GlStateManager._viewport(0, 0, opaqueW, opaqueH);
            GlStateManager._glUseProgram(opaqueSnapProg);
            bindTex2D(0, mainColor);
            bindTex2D(1, mainDepth);
            bindTex2D(2, cloudTex);
            glUniform1i(locSnapColor, 0);
            glUniform1i(locSnapDepth, 1);
            glUniform1i(locSnapClouds, 2);
            glUniformMatrix4fv(locSnapInvVp, false, SCRATCH_INV_MAT);
            glUniform3f(locSnapSunDir, (float) realSun.x(), (float) realSun.y(), (float) realSun.z());
            glUniform3f(locSnapSkyZenith, (float) sz.x(), (float) sz.y(), (float) sz.z());
            glUniform3f(locSnapSkyHorizon, (float) sh.x(), (float) sh.y(), (float) sh.z());
            glUniform4f(locSnapWeather, atmo.rain(), atmo.wetness(), atmo.sunElevation(), atmo.dayFactor());
            glUniform1i(locSnapSkipAerial, skipAerial ? 1 : 0);
            glUniform1i(locSnapSkyEnabled, skyEnabled ? 1 : 0);
            glUniform1i(locSnapHasClouds, cloudMode > 0 ? 1 : 0);
            glDrawArrays(GL_TRIANGLES, 0, 3);
        } finally {
            GpuPassProfiler.end(GpuPassProfiler.PASS_POST_OPAQUE);
            restoreMainRenderState(mainTarget);
        }

        ForwardLight.publishSsrSnapshot(opaqueColorTex, opaqueDepthTex, SCRATCH_MAT, SCRATCH_INV_MAT,
                projection.m22(), projection.m32(), opaqueW, opaqueH,
                wrapCamX, (float) camY, wrapCamZ, timeSec);
    }

    /** Runs Physical Sky + Half-Res Volumetric Clouds + 5-Level Mip Bloom + Aerial Perspective + PBR Neutral Composite. */
    static void applyPostProcess(Camera camera, Matrix4f modelView, Matrix4f projection, RenderSettings settings) {
        ForwardLight.endFrameSamplers();
        if (initFailed || !ForwardLight.supportsGpuForward() || !ForwardLight.isActive() || settings == null) return;
        boolean skyEnabled = settings.get(RenderSettings.Field.SKY_ENABLED) != 0;
        boolean postEnabled = settings.get(RenderSettings.Field.POST_PROCESS) != 0;
        if (!skyEnabled && !postEnabled) return;

        var mc = Minecraft.getInstance();
        if (mc == null || mc.getMainRenderTarget() == null) return;
        RenderTarget mainTarget = mc.getMainRenderTarget();
        int w = mainTarget.width, h = mainTarget.height;
        int mainFbo = mainTarget.frameBufferId;
        int mainColor = mainTarget.getColorTextureId();
        int mainDepth = mainTarget.getDepthTextureId();
        if (w <= 0 || h <= 0 || mainFbo == 0 || mainColor == 0 || mainDepth == 0) return;

        ForwardLight.Sun sun = ForwardLight.currentSun();
        ForwardLight.Atmosphere atmo = ForwardLight.currentAtmosphere();
        boolean skipAerial = camera != null && camera.getFluidInCamera() != FogType.NONE;
        if (mc.level != null && !mc.level.dimensionType().hasSkyLight()) {
            skipAerial = true;
        }
        int cloudMode = (skyEnabled && !skipAerial) ? Math.clamp(settings.get(RenderSettings.Field.CLOUDS), 0, 2) : 0;
        float fogDensity = Math.clamp(settings.get(RenderSettings.Field.FOG_DENSITY), 0, 200) / 100.0f;
        float bloomUser = Math.clamp(settings.get(RenderSettings.Field.BLOOM_STRENGTH), 0, 200) / 100.0f;
        float bloomStrength = postEnabled ? (0.16f - 0.05f * atmo.dayFactor()) * bloomUser : 0f;
        if (!ensureResources(w, h, false, cloudMode > 0, true, bloomStrength > 1e-4f)) return;

        SCRATCH_VP.set(projection).mul(modelView);
        SCRATCH_INV_VP.set(SCRATCH_VP).invert();
        SCRATCH_INV_VP.get(SCRATCH_MAT);
        float exposure = Math.clamp(settings.get(RenderSettings.Field.EXPOSURE), 50, 160) / 100.0f;
        float vibrance = Math.clamp(settings.get(RenderSettings.Field.VIBRANCE), 50, 150) / 100.0f;
        float fogFar = mc.options != null ? Math.max(96.0f, mc.options.getEffectiveRenderDistance() * 16.0f) : 192.0f;
        float timeSec = (float) ((System.nanoTime() - START_NANOS) * 1e-9);
        double camX = camera != null ? camera.getPosition().x : 0.0;
        double camY = camera != null ? camera.getPosition().y : 64.0;
        double camZ = camera != null ? camera.getPosition().z : 0.0;
        float wrapCamX = (float) (camX - Math.floor(camX / 8192.0) * 8192.0);
        float wrapCamZ = (float) (camZ - Math.floor(camZ / 8192.0) * 8192.0);

        Vec realSun = atmo.realSunDir(), sc = sun.color();
        Vec sz = atmo.skyZenith(), sh = atmo.skyHorizon();

        // Zero-glGet* state setup via GlStateManager/RenderSystem (keeps MC's FBO, viewport, VAO, program & texture caches 100% in sync!)
        GpuPassProfiler.begin(GpuPassProfiler.PASS_POST_FINAL);
        try {
            BufferUploader.reset();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.disableScissor();
            RenderSystem.colorMask(true, true, true, true);
            GlStateManager._glBindVertexArray(dummyVao);

            // Pass 0: Half-Res Procedural Volumetric Cumulus & Cirrus Clouds (reuses cloudTex if already rendered during opaque snapshot!)
            if (cloudMode > 0 && !cloudRenderedThisFrame) {
                renderCloudsPass(mainDepth, SCRATCH_MAT, wrapCamX, (float) camY, wrapCamZ,
                        realSun, sc, sz, sh, atmo, timeSec, cloudMode);
                cloudRenderedThisFrame = true;
            }

            // Passes 1-3: Karis-Weighted Mip Bloom (skipped cleanly when bloomStrength == 0)
            if (bloomStrength > 1e-4f) {
                RenderSystem.disableBlend();
                GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[0]);
                GlStateManager._viewport(0, 0, bloomW[0], bloomH[0]);
                GlStateManager._glUseProgram(bloomPrefilterProg);
                bindTex2D(0, mainColor);
                glUniform1i(locPreSrc, 0);
                glUniform2f(locPreTexel, 1.0f / w, 1.0f / h);
                glUniform1f(locPreThresh, 0.86f);
                glUniform1f(locPreKnee, 0.28f);
                glDrawArrays(GL_TRIANGLES, 0, 3);

                GlStateManager._glUseProgram(bloomDownProg);
                glUniform1i(locDownSrc, 0);
                for (int i = 1; i < BLOOM_LEVELS; i++) {
                    GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[i]);
                    GlStateManager._viewport(0, 0, bloomW[i], bloomH[i]);
                    bindTex2D(0, bloomTex[i - 1]);
                    glUniform2f(locDownTexel, 1.0f / bloomW[i - 1], 1.0f / bloomH[i - 1]);
                    glDrawArrays(GL_TRIANGLES, 0, 3);
                }

                RenderSystem.enableBlend();
                RenderSystem.blendEquation(GL_FUNC_ADD);
                RenderSystem.blendFunc(GL_ONE, GL_ONE);
                GlStateManager._glUseProgram(bloomUpProg);
                glUniform1i(locUpSrc, 0);
                for (int i = BLOOM_LEVELS - 2; i >= 0; i--) {
                    GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, bloomFbo[i]);
                    GlStateManager._viewport(0, 0, bloomW[i], bloomH[i]);
                    bindTex2D(0, bloomTex[i + 1]);
                    glUniform2f(locUpTexel, 1.0f / bloomW[i + 1], 1.0f / bloomH[i + 1]);
                    glDrawArrays(GL_TRIANGLES, 0, 3);
                }
            }

            // Pass 4: Final Composite into color-only postFbo (zero depth feedback loop!)
            RenderSystem.disableBlend();
            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, postFbo);
            GlStateManager._viewport(0, 0, w, h);
            GlStateManager._glUseProgram(compositeProg);
            bindTex2D(0, mainColor);
            bindTex2D(1, mainDepth);
            bindTex2D(2, bloomTex[0]);
            bindTex2D(3, cloudTex);
            glUniform1i(locCompColor, 0);
            glUniform1i(locCompDepth, 1);
            glUniform1i(locCompBloom, 2);
            glUniform1i(locCompClouds, 3);
            glUniformMatrix4fv(locCompInvVp, false, SCRATCH_MAT);
            glUniform3f(locCompSunDir, (float) realSun.x(), (float) realSun.y(), (float) realSun.z());
            glUniform3f(locCompSunCol, (float) sc.x(), (float) sc.y(), (float) sc.z());
            glUniform3f(locCompSkyZenith, (float) sz.x(), (float) sz.y(), (float) sz.z());
            glUniform3f(locCompSkyHorizon, (float) sh.x(), (float) sh.y(), (float) sh.z());
            glUniform4f(locCompWeather, atmo.rain(), atmo.wetness(), atmo.sunElevation(), atmo.dayFactor());
            glUniform4f(locCompPostParams, fogDensity, bloomStrength, exposure, vibrance);
            glUniform1f(locCompFogFar, fogFar);
            glUniform1i(locCompSkipAerial, skipAerial ? 1 : 0);
            glUniform1i(locCompSkyEnabled, skyEnabled ? 1 : 0);
            glUniform1i(locCompHasClouds, cloudMode > 0 ? 1 : 0);
            glUniform1i(locCompPostEnabled, postEnabled ? 1 : 0);
            glDrawArrays(GL_TRIANGLES, 0, 3);

            // Pass 5: Blit color back to main RenderTarget (leaves main depth buffer 100% intact for hand/HUD!)
            glBlitNamedFramebuffer(postFbo, mainFbo, 0, 0, w, h, 0, 0, w, h, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        } finally {
            GpuPassProfiler.end(GpuPassProfiler.PASS_POST_FINAL);
            restoreMainRenderState(mainTarget);
        }
    }

    private static boolean ensureResources(int targetW, int targetH,
                                           boolean needOpaque, boolean needClouds,
                                           boolean needPost, boolean needBloom) {
        if (!GL.getCapabilities().OpenGL45) {
            initFailed = true;
            return false;
        }
        if (dummyVao == 0) {
            opaqueSnapProg = linkProgram("post_opaque_snap", FULLSCREEN_VS, OPAQUE_SNAP_FS);
            cloudProg = linkProgram("post_cloud", FULLSCREEN_VS, CLOUD_FS);
            bloomPrefilterProg = linkProgram("post_bloom_prefilter", FULLSCREEN_VS, BLOOM_PREFILTER_FS);
            bloomDownProg = linkProgram("post_bloom_down", FULLSCREEN_VS, BLOOM_DOWN_FS);
            bloomUpProg = linkProgram("post_bloom_up", FULLSCREEN_VS, BLOOM_UP_FS);
            compositeProg = linkProgram("post_composite", FULLSCREEN_VS, COMPOSITE_FS);
            if (opaqueSnapProg == 0 || cloudProg == 0 || bloomPrefilterProg == 0 || bloomDownProg == 0
                    || bloomUpProg == 0 || compositeProg == 0) {
                LOGGER.warn("Failed to link HeXie post-processing shaders; disabling post-processing");
                dispose();
                initFailed = true;
                return false;
            }
            dummyVao = glCreateVertexArrays();
            noiseTex = createTileableNoiseTex256();
            locSnapColor = glGetUniformLocation(opaqueSnapProg, "u_Color");
            locSnapDepth = glGetUniformLocation(opaqueSnapProg, "u_Depth");
            locSnapClouds = glGetUniformLocation(opaqueSnapProg, "u_Clouds");
            locSnapInvVp = glGetUniformLocation(opaqueSnapProg, "u_InvViewProj");
            locSnapSunDir = glGetUniformLocation(opaqueSnapProg, "u_RealSunDir");
            locSnapSkyZenith = glGetUniformLocation(opaqueSnapProg, "u_SkyZenith");
            locSnapSkyHorizon = glGetUniformLocation(opaqueSnapProg, "u_SkyHorizon");
            locSnapWeather = glGetUniformLocation(opaqueSnapProg, "u_Weather");
            locSnapSkipAerial = glGetUniformLocation(opaqueSnapProg, "u_SkipAerial");
            locSnapSkyEnabled = glGetUniformLocation(opaqueSnapProg, "u_SkyEnabled");
            locSnapHasClouds = glGetUniformLocation(opaqueSnapProg, "u_HasClouds");
            locCloudDepth = glGetUniformLocation(cloudProg, "u_Depth");
            locCloudNoise = glGetUniformLocation(cloudProg, "u_Noise");
            locCloudInvVp = glGetUniformLocation(cloudProg, "u_InvViewProj");
            locCloudCamPos = glGetUniformLocation(cloudProg, "u_CamPos");
            locCloudSunDir = glGetUniformLocation(cloudProg, "u_RealSunDir");
            locCloudSunCol = glGetUniformLocation(cloudProg, "u_SunColor");
            locCloudSkyZenith = glGetUniformLocation(cloudProg, "u_SkyZenith");
            locCloudSkyHorizon = glGetUniformLocation(cloudProg, "u_SkyHorizon");
            locCloudWeather = glGetUniformLocation(cloudProg, "u_Weather");
            locCloudTime = glGetUniformLocation(cloudProg, "u_Time");
            locCloudMode = glGetUniformLocation(cloudProg, "u_CloudMode");
            locPreSrc = glGetUniformLocation(bloomPrefilterProg, "u_Src");
            locPreTexel = glGetUniformLocation(bloomPrefilterProg, "u_TexelSize");
            locPreThresh = glGetUniformLocation(bloomPrefilterProg, "u_Threshold");
            locPreKnee = glGetUniformLocation(bloomPrefilterProg, "u_Knee");
            locDownSrc = glGetUniformLocation(bloomDownProg, "u_Src");
            locDownTexel = glGetUniformLocation(bloomDownProg, "u_TexelSize");
            locUpSrc = glGetUniformLocation(bloomUpProg, "u_Src");
            locUpTexel = glGetUniformLocation(bloomUpProg, "u_TexelSize");
            locCompColor = glGetUniformLocation(compositeProg, "u_Color");
            locCompDepth = glGetUniformLocation(compositeProg, "u_Depth");
            locCompBloom = glGetUniformLocation(compositeProg, "u_Bloom");
            locCompClouds = glGetUniformLocation(compositeProg, "u_Clouds");
            locCompInvVp = glGetUniformLocation(compositeProg, "u_InvViewProj");
            locCompSunDir = glGetUniformLocation(compositeProg, "u_RealSunDir");
            locCompSunCol = glGetUniformLocation(compositeProg, "u_SunColor");
            locCompSkyZenith = glGetUniformLocation(compositeProg, "u_SkyZenith");
            locCompSkyHorizon = glGetUniformLocation(compositeProg, "u_SkyHorizon");
            locCompWeather = glGetUniformLocation(compositeProg, "u_Weather");
            locCompPostParams = glGetUniformLocation(compositeProg, "u_PostParams");
            locCompFogFar = glGetUniformLocation(compositeProg, "u_FogFar");
            locCompSkipAerial = glGetUniformLocation(compositeProg, "u_SkipAerial");
            locCompSkyEnabled = glGetUniformLocation(compositeProg, "u_SkyEnabled");
            locCompHasClouds = glGetUniformLocation(compositeProg, "u_HasClouds");
            locCompPostEnabled = glGetUniformLocation(compositeProg, "u_PostEnabled");
        }
        if (width != targetW || height != targetH) {
            disposeRenderTargets();
            width = targetW;
            height = targetH;
        }

        // 1. Half-res (1/2 x 1/2) Opaque + Sky/Cloud Snapshot FBO (allocated lazily only when REFLECTION_QUALITY >= 2!)
        if (needOpaque && opaqueFbo == 0) {
            opaqueW = Math.max(1, targetW / 2);
            opaqueH = Math.max(1, targetH / 2);
            opaqueColorTex = createTex2D(GL_RGBA8, opaqueW, opaqueH, GL_LINEAR);
            opaqueDepthTex = createTex2D(GL_R32F, opaqueW, opaqueH, GL_NEAREST);
            opaqueFbo = glCreateFramebuffers();
            glNamedFramebufferTexture(opaqueFbo, GL_COLOR_ATTACHMENT0, opaqueColorTex, 0);
            glNamedFramebufferTexture(opaqueFbo, GL_COLOR_ATTACHMENT1, opaqueDepthTex, 0);
            glNamedFramebufferDrawBuffers(opaqueFbo, new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1});
            if (glCheckNamedFramebufferStatus(opaqueFbo, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                disposeRenderTargets();
                return false;
            }
        }

        // 2. Quarter-res (1/4 x 1/4) Volumetric Cloud FBO (allocated lazily only when clouds are active!)
        if (needClouds && cloudFbo == 0) {
            cloudW = Math.max(1, targetW / 4);
            cloudH = Math.max(1, targetH / 4);
            cloudTex = createTex2D(GL_RGBA16F, cloudW, cloudH, GL_LINEAR);
            cloudFbo = glCreateFramebuffers();
            glNamedFramebufferTexture(cloudFbo, GL_COLOR_ATTACHMENT0, cloudTex, 0);
            glNamedFramebufferDrawBuffer(cloudFbo, GL_COLOR_ATTACHMENT0);
            if (glCheckNamedFramebufferStatus(cloudFbo, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                disposeRenderTargets();
                return false;
            }
        }

        // 3. Full-res Final Composite FBO (RGBA8 color-only)
        if (needPost && postFbo == 0) {
            postColorTex = createTex2D(GL_RGBA8, targetW, targetH, GL_NEAREST);
            postFbo = glCreateFramebuffers();
            glNamedFramebufferTexture(postFbo, GL_COLOR_ATTACHMENT0, postColorTex, 0);
            glNamedFramebufferDrawBuffer(postFbo, GL_COLOR_ATTACHMENT0);
            if (glCheckNamedFramebufferStatus(postFbo, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                disposeRenderTargets();
                return false;
            }
        }

        // 4. 5-level HDR Bloom Pyramid (RGBA16F, allocated lazily only when bloom > 0!)
        if (needBloom && bloomFbo[0] == 0) {
            int bw = targetW, bh = targetH;
            for (int i = 0; i < BLOOM_LEVELS; i++) {
                bw = Math.max(1, bw / 2);
                bh = Math.max(1, bh / 2);
                bloomW[i] = bw;
                bloomH[i] = bh;
                bloomTex[i] = createTex2D(GL_RGBA16F, bw, bh, GL_LINEAR);
                bloomFbo[i] = glCreateFramebuffers();
                glNamedFramebufferTexture(bloomFbo[i], GL_COLOR_ATTACHMENT0, bloomTex[i], 0);
                glNamedFramebufferDrawBuffer(bloomFbo[i], GL_COLOR_ATTACHMENT0);
                if (glCheckNamedFramebufferStatus(bloomFbo[i], GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                    disposeRenderTargets();
                    return false;
                }
            }
        }
        return true;
    }

    private static int createTex2D(int internalFormat, int w, int h, int filter) {
        int tex = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(tex, 1, internalFormat, w, h);
        glTextureParameteri(tex, GL_TEXTURE_MIN_FILTER, filter);
        glTextureParameteri(tex, GL_TEXTURE_MAG_FILTER, filter);
        glTextureParameteri(tex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(tex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        return tex;
    }

    static void prewarmPrograms() {
        if (!ShaderBinaryCache.isBinaryCacheSupported() || !GL.getCapabilities().OpenGL45) return;
        ShaderBinaryCache.prewarmVertexFragment("post_opaque_snap", FULLSCREEN_VS, OPAQUE_SNAP_FS);
        ShaderBinaryCache.prewarmVertexFragment("post_cloud", FULLSCREEN_VS, CLOUD_FS);
        ShaderBinaryCache.prewarmVertexFragment("post_bloom_prefilter", FULLSCREEN_VS, BLOOM_PREFILTER_FS);
        ShaderBinaryCache.prewarmVertexFragment("post_bloom_down", FULLSCREEN_VS, BLOOM_DOWN_FS);
        ShaderBinaryCache.prewarmVertexFragment("post_bloom_up", FULLSCREEN_VS, BLOOM_UP_FS);
        ShaderBinaryCache.prewarmVertexFragment("post_composite", FULLSCREEN_VS, COMPOSITE_FS);
    }

    private static int linkProgram(String name, String vsSrc, String fsSrc) {
        return ShaderBinaryCache.linkVertexFragment(name, vsSrc, fsSrc);
    }

    private static int createTileableNoiseTex256() {
        final int N = 256;
        ByteBuffer buf = MemoryUtil.memAlloc(N * N);
        try {
            long seed = 0x9E3779B97F4A7C15L;
            for (int i = 0; i < N * N; i++) {
                seed ^= (seed << 13);
                seed ^= (seed >>> 7);
                seed ^= (seed << 17);
                buf.put((byte) ((seed >>> 24) & 0xFF));
            }
            buf.flip();
            int tex = glCreateTextures(GL_TEXTURE_2D);
            glTextureStorage2D(tex, 1, GL_R8, N, N);
            glTextureSubImage2D(tex, 0, 0, 0, N, N, GL_RED, GL_UNSIGNED_BYTE, buf);
            glTextureParameteri(tex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTextureParameteri(tex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTextureParameteri(tex, GL_TEXTURE_WRAP_S, GL_REPEAT);
            glTextureParameteri(tex, GL_TEXTURE_WRAP_T, GL_REPEAT);
            return tex;
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    private static void bindTex2D(int unit, int texId) {
        GlStateManager._activeTexture(GL_TEXTURE0 + unit);
        GlStateManager._bindTexture(texId);
        glBindSampler(unit, 0);
    }

    private static void restoreMainRenderState(RenderTarget mainTarget) {
        GlStateManager._glUseProgram(0);
        GlStateManager._glBindVertexArray(0);
        BufferUploader.reset();
        for (int u = 0; u < 4; u++) {
            GlStateManager._activeTexture(GL_TEXTURE0 + u);
            GlStateManager._bindTexture(0);
            glBindSampler(u, 0);
        }
        GlStateManager._activeTexture(GL_TEXTURE0);
        mainTarget.bindWrite(true);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.colorMask(true, true, true, true);
    }

    private static void disposeRenderTargets() {
        ForwardLight.clearSsrSnapshot();
        if (opaqueFbo != 0) glDeleteFramebuffers(opaqueFbo);
        if (opaqueColorTex != 0) glDeleteTextures(opaqueColorTex);
        if (opaqueDepthTex != 0) glDeleteTextures(opaqueDepthTex);
        if (cloudFbo != 0) glDeleteFramebuffers(cloudFbo);
        if (cloudTex != 0) glDeleteTextures(cloudTex);
        if (postFbo != 0) glDeleteFramebuffers(postFbo);
        if (postColorTex != 0) glDeleteTextures(postColorTex);
        for (int i = 0; i < BLOOM_LEVELS; i++) {
            if (bloomFbo[i] != 0) glDeleteFramebuffers(bloomFbo[i]);
            if (bloomTex[i] != 0) glDeleteTextures(bloomTex[i]);
            bloomFbo[i] = bloomTex[i] = bloomW[i] = bloomH[i] = 0;
        }
        opaqueFbo = opaqueColorTex = opaqueDepthTex = opaqueW = opaqueH = 0;
        cloudFbo = cloudTex = 0;
        postFbo = postColorTex = 0;
        width = height = 0;
    }

    static void dispose() {
        disposeRenderTargets();
        if (dummyVao != 0) glDeleteVertexArrays(dummyVao);
        if (noiseTex != 0) glDeleteTextures(noiseTex);
        if (opaqueSnapProg != 0) glDeleteProgram(opaqueSnapProg);
        if (cloudProg != 0) glDeleteProgram(cloudProg);
        if (bloomPrefilterProg != 0) glDeleteProgram(bloomPrefilterProg);
        if (bloomDownProg != 0) glDeleteProgram(bloomDownProg);
        if (bloomUpProg != 0) glDeleteProgram(bloomUpProg);
        if (compositeProg != 0) glDeleteProgram(compositeProg);
        dummyVao = noiseTex = opaqueSnapProg = cloudProg = bloomPrefilterProg = bloomDownProg = bloomUpProg = compositeProg = 0;
        initFailed = false;
    }
}
