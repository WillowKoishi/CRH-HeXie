package willow.train.hexie.custom.paint;

import static willow.train.hexie.custom.paint.PaintViewport.lerp;

import willow.train.hexie.base.spatial.model.Vec;

/** Corners run top left, bottom left, bottom right, top right in local texture space. */
sealed interface PaintQuad permits FreePaintRoofGeometry.Quad, FreePaintOmniGeometry.Quad {
    float x0();
    float y0();
    float z0();
    float u0();
    float v0();

    float x1();
    float y1();
    float z1();
    float u1();
    float v1();

    float x2();
    float y2();
    float z2();
    float u2();
    float v2();

    float x3();
    float y3();
    float z3();
    float u3();
    float v3();

    float nx();
    float ny();
    float nz();

    private static float bilerp(float p0, float p1, float p2, float p3, float u, float v) {
        return lerp(v, lerp(u, p0, p3), lerp(u, p1, p2));
    }

    default float x(float u, float v) {
        return bilerp(x0(), x1(), x2(), x3(), u, v);
    }

    default float y(float u, float v) {
        return bilerp(y0(), y1(), y2(), y3(), u, v);
    }

    default float z(float u, float v) {
        return bilerp(z0(), z1(), z2(), z3(), u, v);
    }

    default float u(float u, float v) {
        return bilerp(u0(), u1(), u2(), u3(), u, v);
    }

    default float v(float u, float v) {
        return bilerp(v0(), v1(), v2(), v3(), u, v);
    }

    default Vec point(float u, float v, float normalBias) {
        return new Vec(x(u, v) + nx() * normalBias,
                y(u, v) + ny() * normalBias, z(u, v) + nz() * normalBias);
    }
}
