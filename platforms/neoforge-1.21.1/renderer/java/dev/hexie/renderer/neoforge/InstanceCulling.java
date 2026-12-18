package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.InstanceStyle;

import static org.lwjgl.opengl.GL43C.GL_SHADER_STORAGE_BUFFER;
import static org.lwjgl.opengl.GL43C.glBindBufferBase;

/** The CPU buffer layout and matching compute shader for both instancing backends. */
final class InstanceCulling {
    static final int INSTANCE_BYTES = 48; // three vec4 columns with camera-relative translation
    static final int GROUP_POSE_FLOATS = 16;
    static final int GROUP_POSE_BYTES = GROUP_POSE_FLOATS * Float.BYTES;
    static final double CELL_SIZE = 256.0;
    static final double INV_CELL_SIZE = 1.0 / CELL_SIZE;
    static final int PART_BYTES = 80; // four vec4 and a uvec4
    static final int STYLE_BYTES = InstanceStyle.STD430_BYTES;
    static final int STYLE_FLOATS = InstanceStyle.STD430_FLOATS;
    static final int CMD_BYTES = 20; // DrawElementsIndirectCommand

    private InstanceCulling() {}

    static String source(GeometryProgram.Kind kind, boolean iris) {
        return "#version 430 core\n#define CELL_SIZE " + CELL_SIZE + "\n"
                + kind.defines() + (iris ? "#define IRIS_PASS\n" : "") + BODY;
    }

    static void unbindComputeSsbos(boolean styled) {
        int bindings = styled ? 7 : 4;
        for (int i = 0; i < bindings; i++) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, i, 0);
    }

    private static final String BODY = """
            layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

            struct PartRecord {
                vec4 l0;     // local linear col0, localTx
                vec4 l1;     // local linear col1, localTy
                vec4 l2;     // local linear col2, localTz
                vec4 sphere; // model-space bounding sphere (cx, cy, cz, radius)
                uvec4 meta;  // group, first draw command, LOD count (FULL), padding
            };

            struct GroupPoseData {
                vec4 g0;     // group linear col0, cellLocalTx
                vec4 g1;     // group linear col1, cellLocalTy
                vec4 g2;     // group linear col2, cellLocalTz
                vec4 g3;     // cellX, cellY, cellZ, activeFlag (0 => absent/group-culled)
            };

            struct DrawCmd {
                uint count;
                uint instanceCount;
                uint firstIndex;
                int  baseVertex;
                uint baseInstance;
            };

            struct InstanceData {
                vec4 c0;
                vec4 c1;
                vec4 c2;
            };

            layout(std430, binding = 0) readonly buffer PartsBuf {
                PartRecord parts[];
            };
            layout(std430, binding = 1) readonly buffer GroupPosesBuf {
                GroupPoseData groups[];
            };
            layout(std430, binding = 2) buffer CmdsBuf {
                DrawCmd cmds[];
            };
            layout(std430, binding = 3) writeonly buffer OutInstBuf {
                InstanceData outInst[];
            };
            #ifdef INSTANCE_STYLE
            struct InstanceStyleData {
                vec4 s0; // tintR, tintG, tintB, tintA
                vec4 s1; // uvOffU, uvOffV, uvScaleU, uvScaleV
                vec4 s2; // emissive, blockLightNormOrNeg1, skyLightNormOrNeg1, cutoutAlphaThresholdOrNeg1
                vec4 s3; // shaderParam0..3
            };
            layout(std430, binding = 4) readonly buffer PartStylesBuf {
                InstanceStyleData partStyles[];
            };
            layout(std430, binding = 5) readonly buffer GroupStylesBuf {
                InstanceStyleData groupStyles[];
            };
            layout(std430, binding = 6) writeonly buffer OutStyleBuf {
                InstanceStyleData outStyle[];
            };
            #endif

            uniform uint u_PartCount;
            uniform int  u_HasFrustum;
            uniform int  u_WindingSign;
            #ifdef IRIS_PASS
            uniform int  u_Shadow;
            #endif
            uniform vec4 u_Planes[6];
            uniform vec3 u_EyeCell;
            uniform vec3 u_EyeLocal;

            float transformedRadius(mat3 R, float radius) {
                float r00 = dot(R[0], R[0]);
                float r11 = dot(R[1], R[1]);
                float r22 = dot(R[2], R[2]);
                float r01 = abs(dot(R[0], R[1]));
                float r02 = abs(dot(R[0], R[2]));
                float r12 = abs(dot(R[1], R[2]));
                float maxScale = sqrt(max(0.0, max(r00 + r01 + r02, max(r11 + r01 + r12, r22 + r02 + r12))));
                return radius * max(1.0, maxScale);
            }

            bool outsideFrustum(vec3 center, float radius, bool shadow) {
                float limit = -(radius + (shadow ? 4.0 : 2.5));
                for (int i = 0; i < 6; i++) {
                    // Iris shadow casters can be in front of the near plane.
                    if (shadow && i == 4) continue;
                    if (dot(u_Planes[i].xyz, center) + u_Planes[i].w < limit) return true;
                }
                return false;
            }

            void main() {
                uint idx = gl_GlobalInvocationID.x;
                if (idx >= u_PartCount) return;

                PartRecord p = parts[idx];
                GroupPoseData g = groups[p.meta.x];
            #ifdef IRIS_PASS
                if (g.g3.w < 0.5) return;
            #else
                if (g.g3.w == 0.0) return;
            #endif

                mat3 G = mat3(g.g0.xyz, g.g1.xyz, g.g2.xyz);
                if (u_WindingSign != 0) {
                    float gDet = dot(G[0], cross(G[1], G[2]));
                    if ((u_WindingSign > 0) ? (gDet < 0.0) : (gDet >= 0.0)) return;
                }
                vec3 gt = (g.g3.xyz - u_EyeCell) * CELL_SIZE + (vec3(g.g0.w, g.g1.w, g.g2.w) - u_EyeLocal);
                mat3 L = mat3(p.l0.xyz, p.l1.xyz, p.l2.xyz);
                vec3 lt = vec3(p.l0.w, p.l1.w, p.l2.w);

                mat3 R = G * L;
                vec3 o = G * lt + gt;

                uint cmdIdx = p.meta.y;
            #ifdef IRIS_PASS
                // Negative radius denotes a live stream already tested against its current bounds.
                if (u_HasFrustum != 0 && p.sphere.w >= 0.0 && outsideFrustum(R * p.sphere.xyz + o,
                        transformedRadius(R, p.sphere.w), u_Shadow != 0)) return;
            #else
                vec3 center = R * p.sphere.xyz + o;
                float radius = transformedRadius(R, p.sphere.w);
                if (u_HasFrustum != 0 && outsideFrustum(center, radius, false)) return;
                uint lodCount = p.meta.z;
                if (lodCount > 1u) {
                    float ratio = radius / max(1.0, length(center));
                    if (lodCount >= 3u && ratio < 0.04) cmdIdx += 2u;
                    else if (ratio < 0.10) cmdIdx += 1u;
                }
            #endif
                uint slot = cmds[cmdIdx].baseInstance + atomicAdd(cmds[cmdIdx].instanceCount, 1u);
                outInst[slot].c0 = vec4(R[0], o.x);
                outInst[slot].c1 = vec4(R[1], o.y);
                outInst[slot].c2 = vec4(R[2], o.z);
            #ifdef INSTANCE_STYLE
                InstanceStyleData gs = groupStyles[p.meta.x];
                InstanceStyleData ps = partStyles[idx];

                vec4 cs0 = gs.s0 * ps.s0;
                vec4 cs1 = vec4(gs.s1.xy + ps.s1.xy * gs.s1.zw, gs.s1.zw * ps.s1.zw);
                vec4 cs2 = vec4(
                    max(gs.s2.x, ps.s2.x),
                    ps.s2.y >= 0.0 ? ps.s2.y : gs.s2.y,
                    ps.s2.z >= 0.0 ? ps.s2.z : gs.s2.z,
                    ps.s2.w >= 0.0 ? ps.s2.w : gs.s2.w
                );
                vec4 cs3 = vec4(
                    ps.s3.x != 0.0 ? ps.s3.x : gs.s3.x,
                    ps.s3.y != 0.0 ? ps.s3.y : gs.s3.y,
                    ps.s3.z != 0.0 ? ps.s3.z : gs.s3.z,
                    ps.s3.w != 0.0 ? ps.s3.w : gs.s3.w
                );
                outStyle[slot].s0 = cs0;
                outStyle[slot].s1 = cs1;
                outStyle[slot].s2 = cs2;
                outStyle[slot].s3 = cs3;
            #endif
            }
            """;
}
