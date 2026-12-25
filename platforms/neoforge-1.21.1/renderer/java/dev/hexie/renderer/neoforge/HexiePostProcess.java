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

    private static final String DITHER_GLSL = """
        float ign(vec2 px) {
            return fract(52.9829189 * fract(dot(px, vec2(0.06711056, 0.00583715))));
        }

        """;

    // Resolve the background once, before translucent materials draw into the scene.
    private static final String PHYSICAL_SKY_GLSL = """
        // Reconstruct the half-size cloud texture only on sky pixels. The four
        // bilinear taps cancel the visible grid of the stratified ray samples.
        vec4 sampleClouds(vec2 uv) {
            vec2 halfStep = 0.5 / vec2(textureSize(u_Clouds, 0));
            return (texture(u_Clouds, uv + halfStep) + texture(u_Clouds, uv - halfStep)
                  + texture(u_Clouds, uv + vec2(halfStep.x, -halfStep.y))
                  + texture(u_Clouds, uv + vec2(-halfStep.x, halfStep.y))) * 0.25;
        }

        float starHash(vec3 p) {
            p = fract(p * vec3(443.8975, 397.2973, 491.1871));
            p += dot(p, p.yxz + 19.19);
            return fract((p.x + p.y) * p.z);
        }

        // Crisp procedural stars (rendered separately so clouds cleanly occlude stars!)
        vec3 evalStars(vec3 dir) {
            float rain = u_Weather.x;
            float sunY = u_Weather.z;
            float h = clamp(dir.y, -1.0, 1.0);
            float night = (1.0 - smoothstep(-0.16, 0.04, sunY)) * (1.0 - rain * 0.9) * smoothstep(0.04, 0.24, h);
            if (night <= 0.01) return vec3(0.0);
            vec3 cell = floor(dir * 260.0);
            float r = starHash(cell);
            if (r > 0.9965) {
                float bright = (r - 0.9965) / 0.0035;
                return vec3(0.82, 0.88, 1.0) * (bright * bright * night * 0.85);
            }
            return vec3(0.0);
        }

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
                float lowSun = (1.0 - smoothstep(0.04, 0.45, sunY));
                vec3 glowTint = mix(vec3(1.30, 1.25, 1.15), vec3(1.95, 0.92, 0.36), lowSun * lowSun);
                float postSunset = (1.0 - smoothstep(-0.10, 0.03, sunY));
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

    // Full-res 1:1 Opaque Snapshot + Baked Physical Sky & Volumetric Clouds for Crisp Complete Water/Glass Reflections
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
        uniform int u_SkyEnabled;
        uniform int u_HasClouds;
        layout(location = 0) out vec4 outColor;
        layout(location = 1) out float outDepth;
        """ + DITHER_GLSL + PHYSICAL_SKY_GLSL + """
        void main() {
            ivec2 fullSz = textureSize(u_Depth, 0);
            ivec2 px = clamp(ivec2(gl_FragCoord.xy), ivec2(0), fullSz - ivec2(1));
            float d = texelFetch(u_Depth, px, 0).r;
            outDepth = d;
            // Depth values close to the clear value can still belong to a distant model.
            if (d >= 1.0 && u_SkyEnabled != 0) {
                vec4 farPt = u_InvViewProj * vec4(v_Uv * 2.0 - 1.0, 0.999, 1.0);
                vec3 viewDir = normalize(farPt.xyz / farPt.w);
                vec3 skyCol = evalPhysicalSky(viewDir);
                vec3 stars = evalStars(viewDir);
                if (u_HasClouds != 0) {
                    vec4 cloud = sampleClouds(v_Uv);
                    skyCol = (skyCol + stars * (cloud.a * cloud.a)) * cloud.a + cloud.rgb;
                } else {
                    skyCol += stars;
                }
                // Use one scale for all channels. Compressing them separately
                // loses sunset hues when the 8-bit snapshot is expanded again.
                float peak = max(skyCol.r, max(skyCol.g, skyCol.b));
                if (peak > 0.72) {
                    float excess = peak - 0.72;
                    skyCol *= (0.72 + excess * (0.28 / (excess + 0.28))) / peak;
                }
                vec3 encoded = pow(max(skyCol, vec3(0.0)), vec3(1.0 / 2.2));
                outColor = vec4(encoded + (ign(gl_FragCoord.xy) - 0.5) / 255.0, 1.0);
            } else {
                outColor = texelFetch(u_Color, px, 0);
            }
        }
        """;

    // Half-res world-locked Procedural Volumetric Cumulus & High-Altitude Cirrus Clouds (hardware bilinear noise texture!)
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

        // Hardware bilinear lookup with Hermite smoothstepped UV -> C1-smooth value noise (zero linear grid artifacts, ~6x faster than ALU hash21!)
        float hexieCloudNoise(vec2 p) {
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
                v += a * hexieCloudNoise(p);
                p = FBM_ROT * p * 2.04 + vec2(17.1, 31.7);
                a *= 0.5;
            }
            return v * (1.0 / 0.9375);
        }

        float fbm3(vec2 p) {
            float v = 0.0;
            float a = 0.5;
            for (int i = 0; i < 3; i++) {
                v += a * hexieCloudNoise(p);
                p = FBM_ROT * p * 2.07 + vec2(9.3, 19.7);
                a *= 0.5;
            }
            return v * (1.0 / 0.875);
        }

        float fbm2(vec2 p) {
            float v = 0.5 * hexieCloudNoise(p);
            p = FBM_ROT * p * 2.07 + vec2(9.3, 19.7);
            v += 0.25 * hexieCloudNoise(p);
            return v * (1.0 / 0.75);
        }

        // Crisp multi-scale fair-weather cumulus puffs with finely sculpted billow edges
        float cumulusDensity(vec2 xz, float h, float coverage, float time) {
            vec2 wind = vec2(time * 0.0065, time * 0.0022);
            vec2 p = xz * 0.00285 + wind;
            float hShape = smoothstep(0.0, 0.14, h) * (1.0 - smoothstep(0.22, 1.0, h));
            float thresh = mix(0.50, 0.26, coverage);
            float scale = 0.82 + 0.36 * hShape;
            // Each finer octave can only subtract density. Skip it in clear air.
            float billow = fbm4(p);
            if (billow * scale <= thresh) return 0.0;
            billow -= (1.0 - fbm3(p * 4.2 - wind * 1.8)) * 0.36;
            if (billow * scale <= thresh) return 0.0;
            billow -= (1.0 - fbm2(p * 11.5 + wind * 2.4)) * 0.08;
            return smoothstep(thresh, thresh + 0.12, billow * scale) * hShape;
        }

        // Fast 2-octave self-shadow optical depth lookup (keeps crisp sunlit tops at 1/3 ALU cost)
        float cumulusShadowDensity(vec2 xz, float h, float coverage, float time) {
            vec2 wind = vec2(time * 0.0065, time * 0.0022);
            vec2 p = xz * 0.00225 + wind;
            float macro = fbm2(p);
            float hShape = smoothstep(0.0, 0.16, h) * (1.0 - smoothstep(0.24, 1.0, h));
            float thresh = mix(0.50, 0.25, coverage);
            return smoothstep(thresh, thresh + 0.22, macro * (0.82 + 0.34 * hShape)) * hShape;
        }

        float hgPhase(float cosTheta, float g) {
            float g2 = g * g;
            return (1.0 - g2) / (4.0 * 3.14159265 * pow(max(0.05, 1.0 + g2 - 2.0 * g * cosTheta), 1.5));
        }

        void main() {
            ivec2 fullSz = textureSize(u_Depth, 0);
            ivec2 px = clamp(ivec2(gl_FragCoord.xy) * 2, ivec2(0), fullSz - ivec2(1));
            // Sample 2x2 neighborhood max depth so sky silhouettes around thin objects never bleed black halos
            float d0 = texelFetch(u_Depth, px, 0).r;
            float d1 = texelFetch(u_Depth, min(px + ivec2(1, 0), fullSz - 1), 0).r;
            float d2 = texelFetch(u_Depth, min(px + ivec2(0, 1), fullSz - 1), 0).r;
            float d3 = texelFetch(u_Depth, min(px + ivec2(1, 1), fullSz - 1), 0).r;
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
                // Keep the short ray at 16 samples. A smoothly varying stride
                // reduces banding on long grazing rays without popping between counts.
                const int MAX_STEPS = 24;
                float span = t1 - t0;
                float stride = clamp(34.0 / span, 1.0 / float(MAX_STEPS), 1.0 / 16.0);
                // Each reconstructed 2x2 footprint covers all four quarter intervals.
                vec2 tile = mod(floor(gl_FragCoord.xy), 2.0);
                float jitter = 0.125 + dot(tile, vec2(0.5, 0.25));
                vec3 sunStepDir = activeDir / max(abs(activeDir.y), 0.25);

                for (int i = 0; i < MAX_STEPS; i++) {
                    float q = (float(i) + jitter) * stride;
                    if (trans < 0.03 || q >= 1.0) break;
                    // Concentrate samples at the dense base. The derivative of the
                    // distance curve supplies each sample's physical optical length.
                    float t = t0 + span * q * (0.75 + 0.25 * q);
                    float dt = span * stride * (0.75 + 0.5 * q);
                    vec3 pos = u_CamPos + viewDir * t;
                    float h = clamp((viewDir.y * t - BASE_H) / (TOP_H - BASE_H), 0.0, 1.0);
                    // Above this height hShape stays below the 0.004 cutoff.
                    if (h > 0.972) break;
                    float dens = cumulusDensity(pos.xz, h, coverage, u_Time);
                    if (dens > 0.004) {
                        vec2 sPos1 = pos.xz + sunStepDir.xz * 28.0;
                        vec2 sPos2 = pos.xz + sunStepDir.xz * 74.0;
                        float dSun = cumulusShadowDensity(sPos1, min(1.0, h + 0.22), coverage, u_Time) * 0.65
                                   + cumulusShadowDensity(sPos2, min(1.0, h + 0.55), coverage, u_Time) * 0.85;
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
                float cNoise = fbm4(cUv + vec2(fbm2(cUv * 1.9) * 0.65));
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

    // Post-process the final blended color. Glass and particles may leave depth at the clear value.
    private static final String COMPOSITE_FS = """
        #version 450 core
        in vec2 v_Uv;
        uniform sampler2D u_Color;
        uniform sampler2D u_Depth;
        uniform sampler2D u_Bloom;
        uniform sampler2D u_Background;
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
        uniform int u_PostEnabled;
        layout(location = 0) out vec4 fragColor;

        """ + DITHER_GLSL + """
        // PBR Neutral, with a continuous toe at twice the black level.
        vec3 pbrNeutralToneMap(vec3 color, float toe) {
            const float startCompression = 0.80;
            const float desaturation = 0.14;
            float x = min(color.r, min(color.g, color.b));
            float offset = x < 2.0 * toe ? x - (0.25 / toe) * x * x : toe;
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
            ivec2 px = ivec2(gl_FragCoord.xy);
            vec3 sceneSrgb = texelFetch(u_Color, px, 0).rgb;
            float depth = texelFetch(u_Depth, px, 0).r;
            vec3 lin = pow(max(sceneSrgb, vec3(0.0)), vec3(2.2));

            bool isSky = depth >= 1.0;
            // Only undo the snapshot highlight compression on untouched background.
            // Never replace a pixel just because the layer above it did not write depth.
            if (isSky && u_SkyEnabled != 0) {
                float peak = max(lin.r, max(lin.g, lin.b));
                if (peak > 0.72 && all(equal(sceneSrgb, texelFetch(u_Background, px, 0).rgb))) {
                    float excess = peak - 0.72;
                    lin *= (0.72 + excess * (0.28 / max(1.0 - peak, 0.01))) / peak;
                }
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
                            float lowSun = (1.0 - smoothstep(0.04, 0.45, sunY));
                            vec3 hazeTint = mix(vec3(1.30, 1.25, 1.15), vec3(1.90, 0.92, 0.38), lowSun * lowSun);
                            hazeTint = mix(hazeTint, vec3(1.15, 0.46, 0.36), (1.0 - smoothstep(-0.10, 0.03, sunY)));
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
                // Purkinje human night-vision shift: softly desaturates cool dark moonlit surfaces while keeping warm torches vivid!
                float nightAmt = 1.0 - u_Weather.w;
                if (nightAmt > 0.02 && !isSky) {
                    float pxLum = dot(lin, vec3(0.2126, 0.7152, 0.0722));
                    float warmth = clamp((lin.r - lin.b) * 4.0, 0.0, 1.0);
                    float purkinje = nightAmt * (1.0 - smoothstep(0.06, 0.28, pxLum)) * (1.0 - warmth * 0.85) * 0.48;
                    lin = mix(lin, vec3(pxLum) * vec3(0.86, 0.94, 1.12), purkinje);
                }
                // Keep dark wheel, suspension and interior surfaces distinguishable
                // without raising black, recoloring highlights or changing the sky.
                float peak = max(lin.r, max(lin.g, lin.b));
                float shadow = isSky ? 0.0 : 1.0 - smoothstep(0.008, 0.148, peak);
                lin *= 1.0 + (0.22 + 0.22 * nightAmt) * shadow;
                vec3 mapped = pbrNeutralToneMap(lin, mix(0.002, 0.00055, shadow));
                float lum = dot(mapped, vec3(0.2126, 0.7152, 0.0722));
                float satMask = 1.0 - smoothstep(0.68, 0.98, max(mapped.r, max(mapped.g, mapped.b)));
                float vibScale = mix(1.0, u_PostParams.w * mix(1.0, 1.04, u_Weather.w), satMask);
                mapped = max(mix(vec3(lum), mapped, vibScale), vec3(0.0));
                vec3 srgb = pow(clamp(mapped, 0.0, 1.0), vec3(1.0 / 2.2));
                if (!isSky || u_SkyEnabled == 0) srgb += (ign(gl_FragCoord.xy) - 0.5) / 255.0;
                fragColor = vec4(clamp(srgb, 0.0, 1.0), 1.0);
            } else {
                vec3 srgb = pow(clamp(pbrNeutralToneMap(lin, 0.002), 0.0, 1.0), vec3(1.0 / 2.2));
                fragColor = vec4(srgb, 1.0);
            }
        }
        """;

    private static boolean initFailed;
    private static int dummyVao, noiseTex;
    private static int opaqueSnapProg, cloudProg, bloomPrefilterProg, bloomDownProg, bloomUpProg, compositeProg;
    private static int locSnapColor, locSnapDepth, locSnapClouds, locSnapInvVp, locSnapSunDir, locSnapSkyZenith,
            locSnapSkyHorizon, locSnapWeather, locSnapSkyEnabled, locSnapHasClouds;
    private static int locCloudDepth, locCloudNoise, locCloudInvVp, locCloudCamPos, locCloudSunDir, locCloudSunCol;
    private static int locCloudSkyZenith, locCloudSkyHorizon, locCloudWeather, locCloudTime, locCloudMode;
    private static int locPreSrc, locPreTexel, locPreThresh, locPreKnee;
    private static int locDownSrc, locDownTexel;
    private static int locUpSrc, locUpTexel;
    private static int locCompColor, locCompDepth, locCompBloom, locCompBackground, locCompInvVp;
    private static int locCompSunDir, locCompSunCol, locCompSkyZenith, locCompSkyHorizon, locCompWeather;
    private static int locCompPostParams, locCompFogFar, locCompSkipAerial, locCompSkyEnabled, locCompPostEnabled;

    private static int width, height;
    private static int opaqueFbo, opaqueColorTex, opaqueDepthTex, opaqueW, opaqueH;
    private static int cloudFbo, cloudTex, cloudW, cloudH;
    private static boolean skyRenderedThisFrame;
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
        skyRenderedThisFrame = false;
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

    /** Draws the background before glass, water, weather and particles. Shares the same result with SSR. */
    static void captureOpaqueSnapshot(Camera camera, Matrix4f modelView, Matrix4f projection, RenderSettings settings) {
        if (initFailed || settings == null || !ForwardLight.supportsGpuForward() || !ForwardLight.isActive()) return;
        var mc = Minecraft.getInstance();
        if (mc == null || mc.getMainRenderTarget() == null) return;
        Camera cam = camera != null ? camera : (mc.gameRenderer != null ? mc.gameRenderer.getMainCamera() : null);
        boolean reflections = settings.get(RenderSettings.Field.REFLECTION_QUALITY) >= 2;
        boolean skyEnabled = settings.get(RenderSettings.Field.SKY_ENABLED) != 0 && !skipAerial(mc, cam);
        if (!reflections && !skyEnabled) return;
        RenderTarget mainTarget = mc.getMainRenderTarget();
        if (mainTarget.frameBufferId == 0) return;
        int w = mainTarget.width, h = mainTarget.height;
        int mainColor = mainTarget.getColorTextureId();
        int mainDepth = mainTarget.getDepthTextureId();
        if (w <= 0 || h <= 0 || mainColor == 0 || mainDepth == 0) return;
        if (!ensureResources(w, h)) return;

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
        int cloudMode = skyEnabled
                ? Math.clamp(settings.get(RenderSettings.Field.CLOUDS), 0, 2) : 0;
        Vec realSun = atmo.realSunDir(), sc = sun.color();
        Vec sz = atmo.skyZenith(), sh = atmo.skyHorizon();

        // Zero-glGet* state setup via GlStateManager/RenderSystem (keeps MC's FBO, viewport, VAO, program & texture caches 100% in sync!)
        try {
            BufferUploader.reset();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            RenderSystem.disableScissor();
            RenderSystem.colorMask(true, true, true, true);
            GlStateManager._glBindVertexArray(dummyVao);

            if (cloudMode > 0) {
                renderCloudsPass(mainDepth, SCRATCH_INV_MAT, wrapCamX, (float) camY, wrapCamZ,
                        realSun, sc, sz, sh, atmo, timeSec, cloudMode);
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
            glUniform1i(locSnapSkyEnabled, skyEnabled ? 1 : 0);
            glUniform1i(locSnapHasClouds, cloudMode > 0 ? 1 : 0);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            if (skyEnabled) {
                // The depth attachment must stay untouched for later geometry.
                glBlitNamedFramebuffer(opaqueFbo, mainTarget.frameBufferId,
                        0, 0, w, h, 0, 0, w, h, GL_COLOR_BUFFER_BIT, GL_NEAREST);
                skyRenderedThisFrame = true;
            }
        } finally {
            restoreMainRenderState(mainTarget);
        }

        if (!reflections) return;
        ForwardLight.publishSsrSnapshot(opaqueColorTex, opaqueDepthTex, SCRATCH_MAT, SCRATCH_INV_MAT,
                projection.m22(), projection.m32(), opaqueW, opaqueH,
                wrapCamX, (float) camY, wrapCamZ, timeSec);
    }

    /** Applies bloom, aerial perspective and tone mapping after translucent geometry. */
    static void applyPostProcess(Camera camera, Matrix4f modelView, Matrix4f projection, RenderSettings settings) {
        ForwardLight.endFrameSamplers();
        if (initFailed || !ForwardLight.supportsGpuForward() || !ForwardLight.isActive() || settings == null) return;
        boolean postEnabled = settings.get(RenderSettings.Field.POST_PROCESS) != 0;
        if (!skyRenderedThisFrame && !postEnabled) return;

        var mc = Minecraft.getInstance();
        if (mc == null || mc.getMainRenderTarget() == null) return;
        RenderTarget mainTarget = mc.getMainRenderTarget();
        int w = mainTarget.width, h = mainTarget.height;
        int mainFbo = mainTarget.frameBufferId;
        int mainColor = mainTarget.getColorTextureId();
        int mainDepth = mainTarget.getDepthTextureId();
        if (w <= 0 || h <= 0 || mainFbo == 0 || mainColor == 0 || mainDepth == 0) return;
        if (!ensureResources(w, h)) return;
        // A resize between the snapshot and composite discards the old background.
        boolean skyEnabled = skyRenderedThisFrame;
        if (!skyEnabled && !postEnabled) return;

        SCRATCH_VP.set(projection).mul(modelView);
        SCRATCH_INV_VP.set(SCRATCH_VP).invert();
        SCRATCH_INV_VP.get(SCRATCH_MAT);

        ForwardLight.Sun sun = ForwardLight.currentSun();
        ForwardLight.Atmosphere atmo = ForwardLight.currentAtmosphere();
        boolean skipAerial = skipAerial(mc, camera);
        float fogDensity = Math.clamp(settings.get(RenderSettings.Field.FOG_DENSITY), 0, 200) / 100.0f;
        float bloomUser = Math.clamp(settings.get(RenderSettings.Field.BLOOM_STRENGTH), 0, 200) / 100.0f;
        float bloomStrength = postEnabled ? (0.16f - 0.05f * atmo.dayFactor()) * bloomUser : 0f;
        float exposure = Math.clamp(settings.get(RenderSettings.Field.EXPOSURE), 50, 160) / 100.0f;
        float vibrance = Math.clamp(settings.get(RenderSettings.Field.VIBRANCE), 50, 150) / 100.0f;
        float fogFar = mc.options != null ? Math.max(96.0f, mc.options.getEffectiveRenderDistance() * 16.0f) : 192.0f;
        Vec realSun = atmo.realSunDir(), sc = sun.color();
        Vec sz = atmo.skyZenith(), sh = atmo.skyHorizon();

        // Zero-glGet* state setup via GlStateManager/RenderSystem (keeps MC's FBO, viewport, VAO, program & texture caches 100% in sync!)
        try {
            BufferUploader.reset();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.disableScissor();
            RenderSystem.colorMask(true, true, true, true);
            GlStateManager._glBindVertexArray(dummyVao);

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
            bindTex2D(3, opaqueColorTex);
            glUniform1i(locCompColor, 0);
            glUniform1i(locCompDepth, 1);
            glUniform1i(locCompBloom, 2);
            glUniform1i(locCompBackground, 3);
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
            glUniform1i(locCompPostEnabled, postEnabled ? 1 : 0);
            glDrawArrays(GL_TRIANGLES, 0, 3);

            // Pass 5: Blit color back to main RenderTarget (leaves main depth buffer 100% intact for hand/HUD!)
            glBlitNamedFramebuffer(postFbo, mainFbo, 0, 0, w, h, 0, 0, w, h, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        } finally {
            restoreMainRenderState(mainTarget);
        }
    }

    private static boolean skipAerial(Minecraft mc, Camera camera) {
        return (camera != null && camera.getFluidInCamera() != FogType.NONE)
                || (mc.level != null && !mc.level.dimensionType().hasSkyLight());
    }

    static boolean canDrawClouds(Minecraft mc, RenderSettings settings) {
        RenderTarget target = mc.getMainRenderTarget();
        return skyRenderedThisFrame && settings.get(RenderSettings.Field.CLOUDS) > 0
                && target != null && width == target.width && height == target.height;
    }

    private static boolean ensureResources(int targetW, int targetH) {
        if (initFailed || targetW <= 0 || targetH <= 0) return false;
        if (targetW == width && targetH == height) return true;
        if (!GL.getCapabilities().OpenGL45) {
            initFailed = true;
            return false;
        }
        int limit = glGetInteger(GL_MAX_TEXTURE_SIZE);
        if (targetW > limit || targetH > limit || targetW > glGetInteger(GL_MAX_FRAMEBUFFER_WIDTH)
                || targetH > glGetInteger(GL_MAX_FRAMEBUFFER_HEIGHT)) return false;
        if (dummyVao == 0 && !initializePrograms()) return false;

        disposeRenderTargets();
        boolean complete = false;
        try {
            complete = createRenderTargets(targetW, targetH);
            if (complete) {
                width = targetW;
                height = targetH;
            }
            return complete;
        } finally {
            if (!complete) disposeRenderTargets();
        }
    }

    private static boolean initializePrograms() {
        boolean ready = false;
        try {
            linkSkyPrograms();
            bloomPrefilterProg = linkProgram("post_bloom_prefilter", FULLSCREEN_VS, BLOOM_PREFILTER_FS);
            bloomDownProg = linkProgram("post_bloom_down", FULLSCREEN_VS, BLOOM_DOWN_FS);
            bloomUpProg = linkProgram("post_bloom_up", FULLSCREEN_VS, BLOOM_UP_FS);
            if (opaqueSnapProg == 0 || cloudProg == 0 || bloomPrefilterProg == 0 || bloomDownProg == 0
                    || bloomUpProg == 0 || compositeProg == 0) {
                LOGGER.warn("Failed to link HeXie post-processing shaders; disabling post-processing");
                return false;
            }
            dummyVao = glCreateVertexArrays();
            noiseTex = createTileableNoiseTex256();
            if (dummyVao == 0 || noiseTex == 0) return false;
            cacheUniformLocations();
            ready = true;
            return true;
        } finally {
            if (!ready) {
                dispose();
                initFailed = true;
            }
        }
    }

    private static void cacheUniformLocations() {
        locSnapColor = glGetUniformLocation(opaqueSnapProg, "u_Color");
        locSnapDepth = glGetUniformLocation(opaqueSnapProg, "u_Depth");
        locSnapClouds = glGetUniformLocation(opaqueSnapProg, "u_Clouds");
        locSnapInvVp = glGetUniformLocation(opaqueSnapProg, "u_InvViewProj");
        locSnapSunDir = glGetUniformLocation(opaqueSnapProg, "u_RealSunDir");
        locSnapSkyZenith = glGetUniformLocation(opaqueSnapProg, "u_SkyZenith");
        locSnapSkyHorizon = glGetUniformLocation(opaqueSnapProg, "u_SkyHorizon");
        locSnapWeather = glGetUniformLocation(opaqueSnapProg, "u_Weather");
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
        locCompBackground = glGetUniformLocation(compositeProg, "u_Background");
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
        locCompPostEnabled = glGetUniformLocation(compositeProg, "u_PostEnabled");
    }

    private static boolean createRenderTargets(int targetW, int targetH) {
        // Opaque color and sampled depth share one full-resolution snapshot.
        opaqueW = targetW;
        opaqueH = targetH;
        opaqueColorTex = createTex2D(GL_RGBA8, opaqueW, opaqueH, GL_LINEAR);
        opaqueDepthTex = createTex2D(GL_R32F, opaqueW, opaqueH, GL_NEAREST);
        opaqueFbo = glCreateFramebuffers();
        if (opaqueFbo == 0 || opaqueColorTex == 0 || opaqueDepthTex == 0) return false;
        glNamedFramebufferTexture(opaqueFbo, GL_COLOR_ATTACHMENT0, opaqueColorTex, 0);
        glNamedFramebufferTexture(opaqueFbo, GL_COLOR_ATTACHMENT1, opaqueDepthTex, 0);
        glNamedFramebufferDrawBuffers(opaqueFbo, new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1});
        if (!complete(opaqueFbo)) return false;

        // Round the cloud buffer up so odd viewports keep their last row and column.
        cloudW = (targetW + 1) / 2;
        cloudH = (targetH + 1) / 2;
        cloudTex = createTex2D(GL_RGBA16F, cloudW, cloudH, GL_LINEAR);
        cloudFbo = colorTarget(cloudTex);
        if (!complete(cloudFbo)) return false;

        postColorTex = createTex2D(GL_RGBA8, targetW, targetH, GL_NEAREST);
        postFbo = colorTarget(postColorTex);
        if (!complete(postFbo)) return false;

        int bw = targetW, bh = targetH;
        for (int i = 0; i < BLOOM_LEVELS; i++) {
            bw = Math.max(1, bw / 2);
            bh = Math.max(1, bh / 2);
            bloomW[i] = bw;
            bloomH[i] = bh;
            bloomTex[i] = createTex2D(GL_RGBA16F, bw, bh, GL_LINEAR);
            bloomFbo[i] = colorTarget(bloomTex[i]);
            if (!complete(bloomFbo[i])) return false;
        }
        return true;
    }

    private static int colorTarget(int texture) {
        if (texture == 0) return 0;
        int fbo = glCreateFramebuffers();
        if (fbo != 0) {
            glNamedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0, texture, 0);
            glNamedFramebufferDrawBuffer(fbo, GL_COLOR_ATTACHMENT0);
        }
        return fbo;
    }

    private static boolean complete(int fbo) {
        return fbo != 0 && glCheckNamedFramebufferStatus(fbo, GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    }

    private static int createTex2D(int internalFormat, int w, int h, int filter) {
        int tex = glCreateTextures(GL_TEXTURE_2D);
        if (tex == 0) return 0;
        glTextureStorage2D(tex, 1, internalFormat, w, h);
        glTextureParameteri(tex, GL_TEXTURE_MIN_FILTER, filter);
        glTextureParameteri(tex, GL_TEXTURE_MAG_FILTER, filter);
        glTextureParameteri(tex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(tex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        return tex;
    }

    // Keep the updated sky programs live through the resource load to avoid
    // compiling on first visibility or adding a second set of binaries on disk.
    private static void linkSkyPrograms() {
        if (opaqueSnapProg == 0) opaqueSnapProg = ShaderBinaryCache.linkResidentVertexFragment("post_opaque_snap", FULLSCREEN_VS, OPAQUE_SNAP_FS);
        if (cloudProg == 0) cloudProg = ShaderBinaryCache.linkResidentVertexFragment("post_cloud", FULLSCREEN_VS, CLOUD_FS);
        if (compositeProg == 0) compositeProg = ShaderBinaryCache.linkResidentVertexFragment("post_composite", FULLSCREEN_VS, COMPOSITE_FS);
    }

    static void prewarmPrograms() {
        if (!GL.getCapabilities().OpenGL45 || initFailed) return;
        linkSkyPrograms();
        if (!ShaderBinaryCache.isBinaryCacheSupported()) return;
        ShaderBinaryCache.prewarmVertexFragment("post_bloom_prefilter", FULLSCREEN_VS, BLOOM_PREFILTER_FS);
        ShaderBinaryCache.prewarmVertexFragment("post_bloom_down", FULLSCREEN_VS, BLOOM_DOWN_FS);
        ShaderBinaryCache.prewarmVertexFragment("post_bloom_up", FULLSCREEN_VS, BLOOM_UP_FS);
    }

    private static int linkProgram(String name, String vsSrc, String fsSrc) {
        return ShaderBinaryCache.linkVertexFragment(name, vsSrc, fsSrc);
    }

    private static int createTileableNoiseTex256() {
        final int N = 256;
        ByteBuffer buf = MemoryUtil.memAlloc(N * N);
        int tex = 0;
        boolean uploaded = false;
        try (var ignored = TextureUploadState.pixels()) {
            long seed = 0x9E3779B97F4A7C15L;
            for (int i = 0; i < N * N; i++) {
                seed ^= (seed << 13);
                seed ^= (seed >>> 7);
                seed ^= (seed << 17);
                buf.put((byte) ((seed >>> 24) & 0xFF));
            }
            buf.flip();
            tex = glCreateTextures(GL_TEXTURE_2D);
            if (tex == 0) return 0;
            glTextureStorage2D(tex, 1, GL_R8, N, N);
            glTextureSubImage2D(tex, 0, 0, 0, N, N, GL_RED, GL_UNSIGNED_BYTE, buf);
            glTextureParameteri(tex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTextureParameteri(tex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTextureParameteri(tex, GL_TEXTURE_WRAP_S, GL_REPEAT);
            glTextureParameteri(tex, GL_TEXTURE_WRAP_T, GL_REPEAT);
            uploaded = true;
            return tex;
        } finally {
            if (!uploaded && tex != 0) glDeleteTextures(tex);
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
        skyRenderedThisFrame = false;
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
        cloudFbo = cloudTex = cloudW = cloudH = 0;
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
