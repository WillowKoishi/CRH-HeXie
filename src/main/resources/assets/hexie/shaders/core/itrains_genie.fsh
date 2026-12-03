#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform vec4 GenieCapRect;   // (capX0, capY0, capX1, capY1)
uniform vec4 GenieUvRect;    // (u0, vTop, u1, vBot)
uniform vec4 GenieVertical;  // (curTopY, curBotY, yAnchorTop, funnelSpan)
uniform vec4 GenieDock;      // (dockLeft, dockRight, squeeze, opacity)

in vec2 guiPos;
out vec4 fragColor;

const float PI = 3.14159265359;

void main() {
    float curTopY = GenieVertical.x;
    float curBotY = GenieVertical.y;
    float spanY = max(curBotY - curTopY, 0.001);

    float tRow = (guiPos.y - curTopY) / spanY;
    float aaY = max(fwidth(tRow), 1e-4);
    float maskY = smoothstep(-aaY * 0.5, aaY * 0.5, tRow)
                * (1.0 - smoothstep(1.0 - aaY * 0.5, 1.0 + aaY * 0.5, tRow));

    float tau = clamp((guiPos.y - GenieVertical.z) / max(GenieVertical.w, 1.0), 0.0, 1.0);
    float curve = 0.5 * (1.0 - cos(PI * tau));
    float factor = GenieDock.z * curve;

    float leftX = mix(GenieCapRect.x, GenieDock.x, factor);
    float rightX = mix(GenieCapRect.z, GenieDock.y, factor);
    float spanX = max(rightX - leftX, 0.001);

    float tCol = (guiPos.x - leftX) / spanX;
    float aaX = max(fwidth(tCol), 1e-4);
    float maskX = smoothstep(-aaX * 0.5, aaX * 0.5, tCol)
                * (1.0 - smoothstep(1.0 - aaX * 0.5, 1.0 + aaX * 0.5, tCol));

    // Unclamped UV keeps dFdx/dFdy smooth across the curved boundary for artifact-free trilinear LOD.
    vec2 rawUv = vec2(
        mix(GenieUvRect.x, GenieUvRect.z, tCol),
        mix(GenieUvRect.y, GenieUvRect.w, tRow)
    );
    vec2 uvMin = vec2(min(GenieUvRect.x, GenieUvRect.z), min(GenieUvRect.y, GenieUvRect.w));
    vec2 uvMax = vec2(max(GenieUvRect.x, GenieUvRect.z), max(GenieUvRect.y, GenieUvRect.w));

    vec4 texel = textureGrad(Sampler0, clamp(rawUv, uvMin, uvMax), dFdx(rawUv), dFdy(rawUv));
    float outAlpha = texel.a * maskX * maskY * GenieDock.w * ColorModulator.a;
    if (outAlpha <= 0.002) discard;

    fragColor = vec4(texel.rgb * ColorModulator.rgb, outAlpha);
}
