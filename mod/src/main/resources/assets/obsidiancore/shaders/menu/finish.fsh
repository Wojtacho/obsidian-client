#version 330
#extension GL_ARB_separate_shader_objects : require

// Edge smoothing (FXAA-style) and a soft glow around bright spots.
uniform sampler2D InSampler;

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

void main() {
    vec2 px = 1.0 / vec2(textureSize(InSampler, 0));
    vec3 m = texture(InSampler, texCoord).rgb;
    float nw = luma(texture(InSampler, texCoord + px * vec2(-1, -1)).rgb), ne = luma(texture(InSampler, texCoord + px * vec2(1, -1)).rgb);
    float sw = luma(texture(InSampler, texCoord + px * vec2(-1, 1)).rgb), se = luma(texture(InSampler, texCoord + px * vec2(1, 1)).rgb);
    float lm = luma(m);
    float lo = min(lm, min(min(nw, ne), min(sw, se))), hi = max(lm, max(max(nw, ne), max(sw, se)));
    vec3 c = m;
    if (hi - lo > max(0.035, hi * 0.10)) {
        vec2 d = vec2(-((nw + ne) - (sw + se)), (nw + sw) - (ne + se));
        float red = max((nw + ne + sw + se) * 0.03125, 0.0078125);
        d = clamp(d / (min(abs(d.x), abs(d.y)) + red), -8.0, 8.0) * px;
        vec3 a = 0.5 * (texture(InSampler, texCoord + d * (1.0 / 3.0 - 0.5)).rgb + texture(InSampler, texCoord + d * (2.0 / 3.0 - 0.5)).rgb);
        vec3 b = a * 0.5 + 0.25 * (texture(InSampler, texCoord - d * 0.5).rgb + texture(InSampler, texCoord + d * 0.5).rgb);
        float lb = luma(b);
        c = lb < lo || lb > hi ? a : b;
    }
    vec3 glow = vec3(0);
    float r = float(textureSize(InSampler, 0).y) * 0.011;
    for (int i = 0; i < 12; i++) {
        float a = float(i) * 2.39996;
        vec3 q = texture(InSampler, texCoord + vec2(cos(a), sin(a)) * px * r * sqrt(float(i) + 0.5) * 0.5).rgb;
        glow += q * smoothstep(0.62, 1.0, luma(q));
    }
    fragColor = vec4(c + glow / 12.0 * 0.38, 1.0);
}
