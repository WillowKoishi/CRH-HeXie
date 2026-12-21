package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL43C.*;
import static org.lwjgl.opengl.GL45C.glCopyNamedBufferSubData;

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

    static void writeCommand(ByteBuffer out, int indexCount, int instanceCount,
                             int firstIndex, int baseVertex, int baseInstance) {
        out.putInt(indexCount).putInt(instanceCount).putInt(firstIndex).putInt(baseVertex).putInt(baseInstance);
    }

    /** Three packed vec4 columns. Subtract the eye in doubles so distant models keep sub-block precision. */
    static void writeTransform(ByteBuffer out, Pose pose, Vec origin, Vec eye, float[] m) {
        Vec t = pose.translation();
        if (pose == Pose.IDENTITY || pose.isLinearIdentity()) {
            out.putFloat(1f).putFloat(0f).putFloat(0f).putFloat((float) (origin.x() + t.x() - eye.x()));
            out.putFloat(0f).putFloat(1f).putFloat(0f).putFloat((float) (origin.y() + t.y() - eye.y()));
            out.putFloat(0f).putFloat(0f).putFloat(1f).putFloat((float) (origin.z() + t.z() - eye.z()));
            return;
        }
        pose.writeLinear3x3(m);
        if (origin != Vec.ZERO) t = pose.apply(origin);
        out.putFloat(m[0]).putFloat(m[1]).putFloat(m[2]).putFloat((float) (t.x() - eye.x()));
        out.putFloat(m[3]).putFloat(m[4]).putFloat(m[5]).putFloat((float) (t.y() - eye.y()));
        out.putFloat(m[6]).putFloat(m[7]).putFloat(m[8]).putFloat((float) (t.z() - eye.z()));
    }

    static String source(GeometryProgram.Kind kind, boolean iris) {
        return "#version 430 core\n#define CELL_SIZE " + CELL_SIZE + "\n"
                + kind.defines() + (iris ? "#define IRIS_PASS\n" : "") + BODY;
    }

    /** The four vec4 columns consumed by GroupPoseData in the compute shader. */
    static final class PackedPose {
        private final float[] packed = new float[GROUP_POSE_FLOATS];
        private Pose pose;
        private boolean flipped;
        private float scale;

        void update(Pose next) {
            if (pose == next) return;
            if (!next.linearEquals(pose)) {
                // Shift the columns backwards in place to make room for the local translation.
                next.writeLinear3x3(packed);
                System.arraycopy(packed, 6, packed, 8, 3);
                System.arraycopy(packed, 3, packed, 4, 3);
                scale = (float) Math.max(1.0, next.maxAbsScale());
                flipped = next.flipsWinding();
            }
            Vec t = next.translation();
            double cx = Math.floor(t.x() * INV_CELL_SIZE);
            double cy = Math.floor(t.y() * INV_CELL_SIZE);
            double cz = Math.floor(t.z() * INV_CELL_SIZE);
            packed[3] = (float) (t.x() - cx * CELL_SIZE);
            packed[7] = (float) (t.y() - cy * CELL_SIZE);
            packed[11] = (float) (t.z() - cz * CELL_SIZE);
            packed[12] = (float) cx;
            packed[13] = (float) cy;
            packed[14] = (float) cz;
            packed[15] = 1f;
            pose = next;
        }

        void include(StaticBucketBounds bounds, float x, float y, float z, float radius) {
            Vec t = pose.translation();
            bounds.include(t.x() + packed[0] * x + packed[4] * y + packed[8] * z,
                    t.y() + packed[1] * x + packed[5] * y + packed[9] * z,
                    t.z() + packed[2] * x + packed[6] * y + packed[10] * z,
                    radius * scale);
        }

        boolean visible(Vec eye, float[] planes, float x, float y, float z, float radius, float padding, boolean shadow) {
            Vec t = pose.translation();
            float cx = (float) (packed[0] * x + packed[4] * y + packed[8] * z + t.x() - eye.x());
            float cy = (float) (packed[1] * x + packed[5] * y + packed[9] * z + t.y() - eye.y());
            float cz = (float) (packed[2] * x + packed[6] * y + packed[10] * z + t.z() - eye.z());
            float r = radius * scale + padding;
            return shadow ? StandardGeometry.sphereInShadowFrustum(planes, cx, cy, cz, r)
                    : StandardGeometry.sphereInFrustum(planes, cx, cy, cz, r);
        }
    }

    /** Same indices as the part buffer, even when some groups are absent or culled. */
    static final class GroupInputs {
        float[] poses;
        float[] styles;
        int poseFloats;
        int styleFloats;
        int active;
        boolean normal, flipped;

        void reset(InstanceUploadBuffer upload, int size, boolean styled) {
            poseFloats = size * GROUP_POSE_FLOATS;
            styleFloats = styled ? size * STYLE_FLOATS : 0;
            poses = upload.poses(poseFloats);
            styles = styled ? upload.styles(styleFloats) : null;
            active = 0;
            normal = flipped = false;
        }

        void hide(int index) {
            poses[index * GROUP_POSE_FLOATS + 15] = 0f;
        }

        void put(int index, PackedPose pose, InstanceStyle style) {
            active++;
            if (pose.flipped) flipped = true;
            else normal = true;
            System.arraycopy(pose.packed, 0, poses, index * GROUP_POSE_FLOATS, GROUP_POSE_FLOATS);
            if (styles != null) {
                (style != null ? style : InstanceStyle.DEFAULT).writeFloats(styles, index * STYLE_FLOATS);
            }
        }
    }

    /** Program names and sources also serve as the persistent shader cache keys. */
    static final class CullProgram {
        final String name;
        final String source;
        final boolean styled;
        final boolean iris;
        private int id;
        private boolean failed;
        private int partCount, windingSign, hasFrustum, planes, eyeCell, eyeLocal, shadow;

        CullProgram(GeometryProgram.Kind kind, boolean iris) {
            this.iris = iris;
            styled = kind == GeometryProgram.Kind.STYLED;
            name = iris ? (styled ? "hexie_iris_cull_styled" : "hexie_iris_cull") : "hexie_full_cull_" + kind.suffix;
            source = InstanceCulling.source(kind, iris);
        }

        boolean ensure() {
            if (id != 0) return true;
            if (failed) return false;
            id = ShaderBinaryCache.linkCompute(name, source);
            if (id == 0) {
                failed = true;
                return false;
            }
            partCount = glGetUniformLocation(id, "u_PartCount");
            windingSign = glGetUniformLocation(id, "u_WindingSign");
            hasFrustum = glGetUniformLocation(id, "u_HasFrustum");
            planes = glGetUniformLocation(id, "u_Planes");
            eyeCell = glGetUniformLocation(id, "u_EyeCell");
            eyeLocal = glGetUniformLocation(id, "u_EyeLocal");
            shadow = glGetUniformLocation(id, "u_Shadow");
            return true;
        }

        void dispose() {
            if (id != 0) glDeleteProgram(id);
            id = 0;
            failed = false;
        }
    }

    /** All buckets for a single view share camera uniforms and one compute-to-draw barrier. */
    static final class CullPass implements AutoCloseable {
        private final Vec eye;
        private final float[] planes;
        private final boolean shadow;
        private final boolean dsa;
        private CullProgram bound;
        private CullProgram plainProgram;
        private CullProgram styledProgram;
        private int workGroups;

        CullPass(Vec eye, float[] planes, boolean shadow, boolean dsa) {
            this.eye = eye;
            this.planes = planes;
            this.shadow = shadow;
            this.dsa = dsa;
        }

        private void bind(CullProgram program) {
            if (program == bound) return;
            GlStateManager._glUseProgram(program.id);
            bound = program;
            if (program == plainProgram || program == styledProgram) return;

            double cx = Math.floor(eye.x() * INV_CELL_SIZE);
            double cy = Math.floor(eye.y() * INV_CELL_SIZE);
            double cz = Math.floor(eye.z() * INV_CELL_SIZE);
            glUniform3f(program.eyeCell, (float) cx, (float) cy, (float) cz);
            glUniform3f(program.eyeLocal, (float) (eye.x() - cx * CELL_SIZE),
                    (float) (eye.y() - cy * CELL_SIZE), (float) (eye.z() - cz * CELL_SIZE));
            glUniform1i(program.hasFrustum, planes == null ? 0 : 1);
            if (planes != null) glUniform4fv(program.planes, planes);
            if (program.shadow >= 0) glUniform1i(program.shadow, shadow ? 1 : 0);
            if (program.styled) styledProgram = program;
            else plainProgram = program;
        }

        void inputs(CullProgram program, int count, int parts, int poses, int partStyles, int groupStyles) {
            bind(program);
            glUniform1ui(program.partCount, count);
            workGroups = (count + 63) >>> 6;
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, parts);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, poses);
            if (program.styled) {
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, partStyles);
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, groupStyles);
            }
        }

        /** A mixed bucket uses the same input for the two opposite winding signs. */
        void dispatch(int template, long bytes, int commands, int instances, int styles, int winding) {
            copyBuffer(dsa, template, commands, bytes);
            if (bound.windingSign >= 0) glUniform1i(bound.windingSign, winding);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, commands);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, instances);
            if (bound.styled) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, styles);
            glDispatchCompute(workGroups, 1, 1);
        }

        @Override
        public void close() {
            if (bound == null) return;
            unbindComputeSsbos(styledProgram != null);
            GlStateManager._glUseProgram(0);
            int bits = GL_COMMAND_BARRIER_BIT | GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT;
            // Iris also reads styles as a storage buffer in the vertex shader.
            if (styledProgram != null && styledProgram.iris) bits |= GL_SHADER_STORAGE_BARRIER_BIT;
            glMemoryBarrier(bits);
        }
    }

    static void unbindComputeSsbos(boolean styled) {
        int bindings = styled ? 7 : 4;
        for (int i = 0; i < bindings; i++) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, i, 0);
    }

    static void copyBuffer(boolean dsa, int src, int dst, long bytes) {
        if (dsa) {
            glCopyNamedBufferSubData(src, dst, 0L, 0L, bytes);
            return;
        }
        int read = glGetInteger(GL_COPY_READ_BUFFER_BINDING);
        int write = glGetInteger(GL_COPY_WRITE_BUFFER_BINDING);
        try {
            glBindBuffer(GL_COPY_READ_BUFFER, src);
            glBindBuffer(GL_COPY_WRITE_BUFFER, dst);
            glCopyBufferSubData(GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, 0L, 0L, bytes);
        } finally {
            glBindBuffer(GL_COPY_READ_BUFFER, read);
            glBindBuffer(GL_COPY_WRITE_BUFFER, write);
        }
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
