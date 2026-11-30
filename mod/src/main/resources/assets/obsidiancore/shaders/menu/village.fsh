#version 330
#extension GL_ARB_separate_shader_objects : require

// The main menu's village: a 64x32x64 grid of blocks and a few jointed figures, ray traced.

uniform sampler2D Voxels;   // block ids in slices, then the block table
uniform sampler2D Tiles;    // 16x16 block textures, 16 per row
uniform sampler2D Skin;
uniform sampler2D Villager;

#define MAX_LIGHTS 16
#define MAX_PARTS 30
#define FIGURES 3

layout(std140) uniform Scene {
    vec4 CamPos;                 // w: tan(fov/2)
    vec4 CamRight;               // w: aspect
    vec4 CamUp;                  // w: time
    vec4 CamForward;             // w: pulse age in seconds
    vec4 Hover;                  // highlighted block, w: 1 when there is one
    vec4 Pulse;                  // pulse centre, w: hovered figure + 1
    vec4 Info;                   // light count, sideways shift, quality, ground height
    vec4 Lights[MAX_LIGHTS];     // position, brightness
    vec4 Spheres[FIGURES];       // figures' bounds
    vec4 Parts[MAX_PARTS * 6];   // world-to-part rows, min + u, max + v, texture size
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

const ivec3 N = ivec3(64, 32, 64);
const vec3 MOON = normalize(vec3(-0.55, 0.62, -0.42));
const vec3 MOON_COLOR = vec3(0.62, 0.72, 1.10) * 1.15;
const vec3 LAMP_COLOR = vec3(1.0, 0.56, 0.20);

float hash(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float noise(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1, 0)), f.x), mix(hash(i + vec2(0, 1)), hash(i + vec2(1, 1)), f.x), f.y);
}

float fbm(vec2 p) {
    return noise(p) * 0.55 + noise(p * 2.1 + 7.0) * 0.3 + noise(p * 4.3 + 3.0) * 0.15;
}

int block(ivec3 p) {
    if (any(lessThan(p, ivec3(0))) || any(greaterThanEqual(p, N))) {
        return 0;
    }
    return int(texelFetch(Voxels, ivec2(p.x + (p.y & 7) * 64, p.z + (p.y >> 3) * 64), 0).r * 255.0 + 0.5);
}

// top, side, bottom tile and shape
ivec4 look(int id) {
    return ivec4(texelFetch(Voxels, ivec2(id, 256), 0) * 255.0 + 0.5);
}

// glow, reflectivity, snow on top, kind of tint
ivec4 traits(int id) {
    return ivec4(texelFetch(Voxels, ivec2(id, 257), 0) * 255.0 + 0.5);
}

vec4 tile(int t, vec2 uv) {
    ivec2 px = ivec2(clamp(uv, 0.0, 0.9999) * 16.0);
    return texelFetch(Tiles, ivec2((t & 15) * 16, (t >> 4) * 16) + px, 0);
}

struct Hit {
    float t;
    vec3 n;
    vec4 albedo;
    int id;
    ivec3 cell;
    int figure;
    float emit;
};

bool box(vec3 ro, vec3 inv, vec3 lo, vec3 hi, out float t, out vec3 n) {
    vec3 a = (lo - ro) * inv, b = (hi - ro) * inv;
    vec3 near = min(a, b), far = max(a, b);
    float tn = max(max(near.x, near.y), near.z), tf = min(min(far.x, far.y), far.z);
    t = tn;
    n = -sign(inv) * step(vec3(tn), near) * step(near.yzx, near.xyz) * step(near.zxy, near.xyz);
    return tn < tf && tn > 0.0;
}

vec2 faceUv(vec3 f, vec3 n) {
    if (abs(n.y) > 0.5) return f.xz;
    if (abs(n.x) > 0.5) return vec2(n.x > 0.0 ? 1.0 - f.z : f.z, 1.0 - f.y);
    return vec2(n.z > 0.0 ? f.x : 1.0 - f.x, 1.0 - f.y);
}

vec4 paint(int id, ivec4 l, vec3 f, vec3 n) {
    int t = n.y > 0.5 ? l.x : n.y < -0.5 ? l.z : l.y;
    vec4 c = tile(t, faceUv(f, n));
    if (traits(id).w == 1) c.rgb *= vec3(0.36, 0.55, 0.40);      // spruce needles
    if (traits(id).w == 2) c.rgb *= vec3(0.46, 0.60, 0.46);      // ferns
    return c;
}

// One block that isn't a full cube.
bool shaped(vec3 ro, vec3 rd, vec3 inv, ivec3 cell, int id, ivec4 l, inout Hit h) {
    vec3 o = ro - vec3(cell);
    float t;
    vec3 n;
    bool got = false;
    float best = h.t;
    if (l.w == 8) { // crossed planes
        for (int k = 0; k < 2; k++) {
            float s = k == 0 ? 1.0 : -1.0;
            float d = rd.x - s * rd.z;
            if (abs(d) < 1e-4) continue;
            t = ((k == 0 ? 0.0 : 1.0) - (o.x - s * o.z)) / d;
            vec3 p = o + rd * t;
            if (t > 0.0 && t < best && all(greaterThanEqual(p, vec3(0))) && all(lessThanEqual(p, vec3(1)))) {
                vec4 c = tile(l.y, vec2(p.x, 1.0 - p.y));
                if (c.a > 0.5) {
                    if (traits(id).w == 2) c.rgb *= vec3(0.50, 0.66, 0.50);
                    best = t;
                    got = true;
                    h.t = t; h.n = vec3(0, 1, 0); h.albedo = c; h.id = id; h.cell = cell; h.figure = -1;
                }
            }
        }
        return got;
    }
    vec3 lo[3], hi[3];
    int count = 1;
    lo[0] = vec3(0); hi[0] = vec3(1);
    if (l.w == 1) hi[0].y = 0.5;
    else if (l.w >= 2 && l.w <= 5) {
        hi[0].y = 0.5;
        lo[1] = vec3(0, 0.5, 0); hi[1] = vec3(1);
        if (l.w == 2) lo[1].x = 0.5;
        if (l.w == 3) hi[1].x = 0.5;
        if (l.w == 4) lo[1].z = 0.5;
        if (l.w == 5) hi[1].z = 0.5;
        count = 2;
    } else if (l.w == 6) { lo[0] = vec3(0.375, 0, 0.375); hi[0] = vec3(0.625, 1, 0.625); }
    else if (l.w == 7) {
        lo[0] = vec3(0.3125, 0.0625, 0.3125); hi[0] = vec3(0.6875, 0.5, 0.6875);
        lo[1] = vec3(0.375, 0.5, 0.375); hi[1] = vec3(0.625, 0.625, 0.625);
        lo[2] = vec3(0.47, 0.625, 0.47); hi[2] = vec3(0.53, 1.0, 0.53);
        count = 3;
    } else if (l.w == 9) hi[0].y = 0.125;
    else if (l.w == 10) hi[0].y = 0.9375;
    else if (l.w == 11) { lo[0] = vec3(0.0, 0.0, 0.40); hi[0] = vec3(1.0, 1.0, 0.60); }
    else if (l.w == 12) { lo[0] = vec3(0.40, 0.0, 0.0); hi[0] = vec3(0.60, 1.0, 1.0); }
    for (int i = 0; i < count; i++) {
        if (box(o, inv, lo[i], hi[i], t, n) && t < best) {
            vec3 f = clamp(o + rd * t, 0.0, 1.0);
            vec4 c;
            if (l.w == 7) {
                c = i == 2 ? vec4(0.16, 0.17, 0.2, 1) : abs(n.y) > 0.5 ? tile(l.y, vec2(f.x - 0.3125, f.z - 0.3125) * 1.0 + vec2(0.0, 0.5625))
                    : tile(l.y, vec2((abs(n.x) > 0.5 ? f.z : f.x) - 0.3125, i == 0 ? (0.5 - f.y) + 0.125 : (0.625 - f.y)));
                if (c.a < 0.5) c = vec4(0.16, 0.17, 0.2, 1);
            } else {
                c = paint(id, l, f, n);
            }
            if (c.a < 0.5) continue;
            best = t;
            got = true;
            h.t = t; h.n = n; h.albedo = c; h.id = id; h.cell = cell; h.figure = -1;
        }
    }
    return got;
}

bool march(vec3 ro, vec3 rd, float maxT, int steps, inout Hit h) {
    vec3 inv = 1.0 / (rd + vec3(equal(rd, vec3(0))) * 1e-6);
    vec3 a = -ro * inv, b = (vec3(N) - ro) * inv;
    vec3 near = min(a, b), far = max(a, b);
    float t0 = max(max(max(near.x, near.y), near.z), 0.0), t1 = min(min(far.x, far.y), far.z);
    if (t0 >= t1 || t0 > maxT) return false;
    vec3 p = ro + rd * (t0 + 1e-4);
    ivec3 cell = clamp(ivec3(floor(p)), ivec3(0), N - 1);
    ivec3 stp = ivec3(sign(inv));
    vec3 delta = abs(inv);
    vec3 side = (vec3(cell) + step(vec3(0), inv) - ro) * inv;
    vec3 n = t0 > 0.0 ? -sign(inv) * step(vec3(t0), near) : vec3(0);
    float t = t0;
    for (int i = 0; i < steps; i++) {
        int id = block(cell);
        if (id > 0) {
            ivec4 l = look(id);
            if (l.w == 0) {
                if (t > 0.0) {
                    vec4 c = paint(id, l, clamp(ro + rd * t - vec3(cell), 0.0, 1.0), n);
                    if (c.a > 0.5) {
                        if (t >= h.t) return false;
                        h.t = t; h.n = n; h.albedo = c; h.id = id; h.cell = cell; h.figure = -1;
                        return true;
                    }
                }
            } else if (shaped(ro, rd, inv, cell, id, l, h)) {
                return true;
            }
        }
        vec3 m = step(side, side.yzx) * step(side, side.zxy);
        t = dot(m, side) / max(dot(m, vec3(1)), 1.0);
        if (t > t1 || t > maxT) return false;
        side += m * delta;
        cell += ivec3(m) * stp;
        n = -m * vec3(stp);
        if (any(lessThan(cell, ivec3(0))) || any(greaterThanEqual(cell, N))) return false;
    }
    return false;
}

bool figures(vec3 ro, vec3 rd, inout Hit h) {
    bool got = false;
    for (int f = 0; f < FIGURES; f++) {
        vec3 oc = ro - Spheres[f].xyz;
        float b = dot(oc, rd);
        if (b * b - dot(oc, oc) + Spheres[f].w * Spheres[f].w < 0.0 || (b > 0.0 && dot(oc, oc) > Spheres[f].w * Spheres[f].w)) continue;
        int from = f == 0 ? 0 : 12 + (f - 1) * 9, to = f == 0 ? 12 : from + 9;
        for (int i = from; i < to; i++) {
            vec4 r0 = Parts[i * 6], r1 = Parts[i * 6 + 1], r2 = Parts[i * 6 + 2];
            vec4 lo = Parts[i * 6 + 3], hi = Parts[i * 6 + 4], sz = Parts[i * 6 + 5];
            vec3 o = vec3(dot(r0, vec4(ro, 1)), dot(r1, vec4(ro, 1)), dot(r2, vec4(ro, 1)));
            vec3 d = vec3(dot(r0.xyz, rd), dot(r1.xyz, rd), dot(r2.xyz, rd));
            vec3 inv = 1.0 / (d + vec3(equal(d, vec3(0))) * 1e-6);
            float t;
            vec3 n;
            if (!box(o, inv, lo.xyz, hi.xyz, t, n) || t >= h.t) continue;
            vec3 q = clamp((o + d * t - lo.xyz) / (hi.xyz - lo.xyz), 0.0, 0.9999) * sz.xyz; // pixels
            float w = sz.x, hh = sz.y, dd = sz.z;
            vec2 uv = n.z > 0.5 ? vec2(dd + q.x, dd + hh - q.y) : n.z < -0.5 ? vec2(2.0 * dd + w + w - q.x, dd + hh - q.y)
                : n.x < -0.5 ? vec2(q.z, dd + hh - q.y) : n.x > 0.5 ? vec2(dd + w + dd - q.z, dd + hh - q.y)
                : n.y > 0.5 ? vec2(dd + q.x, q.z) : vec2(dd + w + q.x, q.z);
            uv = (floor(uv - 0.0001 * step(vec2(0.5), fract(uv))) + 0.5 + vec2(lo.w, hi.w)) / 64.0;
            vec4 c = f == 0 ? texture(Skin, uv) : texture(Villager, uv);
            if (c.a < 0.3) continue;
            h.t = t;
            h.n = normalize(r0.xyz * n.x + r1.xyz * n.y + r2.xyz * n.z);
            h.albedo = vec4(c.rgb, 1);
            h.id = 0;
            h.figure = f;
            got = true;
        }
    }
    return got;
}

bool trace(vec3 ro, vec3 rd, float maxT, int steps, out Hit h) {
    h.t = maxT; h.n = vec3(0, 1, 0); h.albedo = vec4(0); h.id = 0; h.cell = ivec3(-1); h.figure = -1; h.emit = 0.0;
    bool got = march(ro, rd, maxT, steps, h);
    return figures(ro, rd, h) || got;
}

float lit(vec3 p, vec3 dir, float dist, int steps) {
    Hit s;
    return trace(p, dir, dist, steps, s) ? 0.0 : 1.0;
}

float solid(ivec3 p) {
    int id = block(p);
    return id > 0 && look(id).w == 0 ? 1.0 : 0.0;
}

// Smooth ambient occlusion from the blocks around a face.
float occlusion(vec3 p, vec3 n) {
    ivec3 c = ivec3(floor(p + n * 0.5));
    ivec3 u = abs(n.y) > 0.5 ? ivec3(1, 0, 0) : ivec3(0, 1, 0);
    ivec3 v = abs(n.x) > 0.5 ? ivec3(0, 0, 1) : abs(n.y) > 0.5 ? ivec3(0, 0, 1) : ivec3(1, 0, 0);
    vec2 f = vec2(dot(fract(p), vec3(u)), dot(fract(p), vec3(v)));
    float l = solid(c - u), r = solid(c + u), d = solid(c - v), t = solid(c + v);
    float ld = max(solid(c - u - v), min(l, d)), rd = max(solid(c + u - v), min(r, d));
    float lt = max(solid(c - u + v), min(l, t)), rt = max(solid(c + u + v), min(r, t));
    float a = mix(mix(l + d + ld, r + d + rd, f.x), mix(l + t + lt, r + t + rt, f.x), f.y);
    return 1.0 - 0.23 * a;
}

vec3 sky(vec3 d) {
    float time = CamUp.w;
    float up = max(d.y, 0.0);
    vec3 c = mix(vec3(0.17, 0.15, 0.33), vec3(0.020, 0.026, 0.085), pow(up, 0.42));
    c += vec3(0.50, 0.22, 0.30) * exp(-max(d.y + 0.02, 0.0) * 9.0) * smoothstep(-0.4, 1.0, dot(normalize(d.xz + 1e-4), vec2(0.7, 0.7))) * 0.55;
    float m = max(dot(d, MOON), 0.0);
    c += vec3(0.55, 0.65, 1.0) * (pow(m, 180.0) * 0.35 + pow(m, 14.0) * 0.07);
    // a square moon, as it should be
    vec3 mr = normalize(cross(MOON, vec3(0, 1, 0))), mu = cross(mr, MOON);
    vec2 q = vec2(dot(d, mr), dot(d, mu)) / max(m, 0.01);
    if (m > 0.5 && max(abs(q.x), abs(q.y)) < 0.052) {
        vec2 cell = floor(q / 0.013);
        c = vec3(0.92, 0.95, 1.05) * (0.86 + 0.14 * hash(cell + 3.0));
    }
    if (d.y > 0.0) {
        // stars
        vec2 g = d.xz / (d.y + 0.35) * 46.0;
        float s = hash(floor(g));
        if (s > 0.982) {
            vec2 f = abs(fract(g) - 0.5);
            c += vec3(0.8, 0.85, 1.0) * step(max(f.x, f.y), 0.09 + 0.1 * hash(floor(g) + 9.0))
                * (0.45 + 0.55 * sin(time * (1.0 + 3.0 * s) + s * 400.0)) * smoothstep(0.02, 0.25, d.y);
        }
        // aurora
        vec3 aur = vec3(0);
        for (int i = 0; i < 10; i++) {
            float h = 0.55 + float(i) * 0.07;
            vec2 p = d.xz / (d.y + 0.12) * h;
            float n = fbm(p * 1.1 + vec2(time * 0.025, time * 0.012));
            float band = smoothstep(0.06, 0.0, abs(n - 0.5)) * fbm(p * vec2(6.0, 2.0) + time * 0.05);
            aur += mix(vec3(0.12, 0.95, 0.62), vec3(0.55, 0.22, 1.0), float(i) / 9.0) * band * exp(-float(i) * 0.16);
        }
        float boost = 1.0 + 2.5 * exp(-CamForward.w * 0.7);
        c += aur * 0.16 * boost * smoothstep(0.02, 0.25, d.y) * smoothstep(1.0, 0.4, d.y);
    }
    // far mountains
    float az = atan(d.z, d.x);
    float ridge = 0.075 + 0.11 * fbm(vec2(az * 3.0 + 20.0, 1.0)) + 0.018 * noise(vec2(az * 34.0, 4.0));
    if (d.y < ridge) {
        float snow = smoothstep(0.6, 1.0, d.y / ridge + 0.25 * noise(vec2(az * 40.0, d.y * 90.0)));
        c = mix(vec3(0.10, 0.10, 0.22), vec3(0.28, 0.30, 0.52), snow * 0.7);
        c = mix(vec3(0.21, 0.19, 0.38), c, smoothstep(-0.02, ridge, d.y));
    }
    return c;
}

vec3 shade(vec3 ro, vec3 rd, Hit h, int lampSteps, bool full) {
    vec3 p = ro + rd * h.t;
    vec3 n = h.n;
    vec3 q = p + n * 0.004;
    vec3 al = pow(h.albedo.rgb, vec3(2.2));
    ivec4 tr = traits(h.id);
    if (h.figure < 0) {
        if (tr.z > 0 && n.y > 0.5) { // snow lying on roofs and trees
            float s = smoothstep(0.30, 0.42, noise(floor(p.xz * 16.0) / 16.0 * 1.7) + 0.12 * hash(floor(p.xz * 16.0)));
            al = mix(al, vec3(0.80, 0.86, 0.95) * (0.93 + 0.07 * hash(floor(p.xz * 16.0))), s);
        }
        if (Hover.w > 0.5 && all(equal(h.cell, ivec3(Hover.xyz)))) al = al * 1.35 + 0.05;
    } else if (int(Pulse.w + 0.5) == h.figure + 1) {
        al = al * 1.4 + 0.03;
    }
    float ao = full && h.figure < 0 && look(h.id).w == 0 ? occlusion(p, n) : 1.0;
    vec3 c = al * ao * mix(vec3(0.085, 0.080, 0.150), vec3(0.17, 0.20, 0.36), n.y * 0.5 + 0.5);
    float nl = max(dot(n, MOON), 0.0);
    if (nl > 0.0) c += al * MOON_COLOR * nl * 0.40 * lit(q, MOON, 60.0, full ? 64 : 28);

    int count = int(Info.x + 0.5);
    for (int i = 0; i < count; i++) {
        vec3 d = Lights[i].xyz - q;
        float r2 = dot(d, d);
        if (r2 > 100.0 || Lights[i].w < 0.01) continue;
        float r = sqrt(r2);
        vec3 ld = d / r;
        float l = max(dot(n, ld) * 0.85 + 0.15, 0.0);
        float fade = 1.0 - r2 / 100.0;
        float e = Lights[i].w * l * fade * fade * 1.55 / (1.0 + r2 * 0.55);
        if (e < 0.004) continue;
        if (full) e *= lit(q, ld, max(r - 0.62, 0.01), lampSteps);
        c += al * LAMP_COLOR * e;
    }
    if (h.figure < 0 && tr.x > 0) {
        float g = float(tr.x) / 255.0;
        // lanterns and windows only glow while they are on: their light tells
        float on = 1.0;
        if (tr.w == 3) {
            on = 0.0;
            for (int i = 0; i < count; i++) {
                vec3 d = abs(Lights[i].xyz - (vec3(h.cell) + 0.5));
                if (max(max(d.x, d.y), d.z) < 1.05) on = max(on, min(Lights[i].w, 1.0));
            }
            c += pow(h.albedo.rgb, vec3(1.6)) * LAMP_COLOR * g * 2.6 * on;
        } else {
            float k = 0.65 + 0.35 * sin(CamUp.w * 1.3 + float(h.cell.y) * 0.9) + 3.0 * exp(-CamForward.w * 1.5);
            c += al * vec3(0.55, 0.16, 1.0) * g * 3.0 * k * smoothstep(0.10, 0.5, dot(h.albedo.rgb, vec3(0.45)) );
        }
    }
    // the monument's wave over the ground
    float ring = abs(length(p.xz - Pulse.xz) - CamForward.w * 11.0);
    c += vec3(0.42, 0.16, 1.0) * exp(-ring * ring * 1.6) * exp(-CamForward.w * 1.1) * 1.4 * (0.4 + 0.6 * max(n.y, 0.0));
    return c;
}

vec3 outside(vec3 ro, vec3 rd) {
    vec3 s = sky(rd);
    if (rd.y < -0.005) { // snow fields around the village
        float t = (ro.y - Info.w) / -rd.y;
        vec2 p = (ro + rd * t).xz;
        vec3 g = vec3(0.23, 0.27, 0.46) * (0.85 + 0.25 * fbm(p * 0.12));
        s = mix(sky(normalize(vec3(rd.x, 0.03, rd.z))), g, exp(-t * 0.016));
    }
    return s;
}

vec3 fog(vec3 c, vec3 rd, float t) {
    float f = 1.0 - exp(-pow(t * 0.0125, 1.7));
    return mix(c, vec3(0.20, 0.19, 0.38) + vec3(0.10, 0.10, 0.2) * pow(max(dot(rd, MOON), 0.0), 4.0), f);
}

void main() {
    vec2 s = texCoord * 2.0 - 1.0;
    vec3 rd = normalize(CamForward.xyz + CamRight.xyz * (s.x + Info.y) * CamPos.w * CamRight.w + CamUp.xyz * s.y * CamPos.w);
    vec3 ro = CamPos.xyz;
    float time = CamUp.w;
    bool fine = Info.z > 0.5;

    Hit h;
    vec3 c;
    float dist = 160.0;
    if (trace(ro, rd, 160.0, 150, h)) {
        dist = h.t;
        c = shade(ro, rd, h, fine ? 16 : 10, true);
        float refl = h.figure < 0 ? float(traits(h.id).y) / 255.0 : 0.0;
        if (refl > 0.0 && h.n.y > 0.5) { // ice
            vec3 p = ro + rd * h.t;
            vec3 n = normalize(vec3(noise(p.xz * 3.0) - 0.5, 16.0, noise(p.xz * 3.0 + 40.0) - 0.5));
            vec3 r = reflect(rd, n);
            float fr = refl * (0.16 + 0.84 * pow(1.0 - max(dot(-rd, n), 0.0), 4.0));
            Hit rh;
            vec3 rc;
            if (trace(p + vec3(0, 0.004, 0), r, 70.0, fine ? 70 : 40, rh)) rc = fog(shade(p, r, rh, 1, false), r, rh.t);
            else rc = sky(r);
            c = mix(c, rc, fr);
        }
        c = fog(c, rd, h.t);
    } else {
        c = outside(ro, rd);
    }

    // light hanging in the cold air around lamps
    int count = int(Info.x + 0.5);
    for (int i = 0; i < count; i++) {
        vec3 q = Lights[i].xyz - ro;
        float b = dot(rd, q);
        float k = 1.0 / sqrt(max(dot(q, q) - b * b, 0.0) + 0.05);
        float g = k * (atan((dist - b) * k) + atan(b * k));
        c += LAMP_COLOR * g * Lights[i].w * 0.0085;
    }
    {
        vec3 q = Pulse.xyz - ro;
        float b = dot(rd, q);
        float k = 1.0 / sqrt(max(dot(q, q) - b * b, 0.0) + 0.6);
        c += vec3(0.45, 0.16, 1.0) * k * (atan((dist - b) * k) + atan(b * k)) * (0.022 + 0.16 * exp(-CamForward.w * 1.6));
    }

    // falling snow: points in slabs of space in front of the camera
    for (int i = 0; i < (fine ? 7 : 4); i++) {
        float z = 2.0 + float(i) * 2.1;
        if (z > dist) break;
        vec3 p = ro + rd * z;
        vec2 u = vec2(dot(p, CamRight.xyz) * 1.15 + sin(time * 0.5 + p.y * 0.6 + float(i)) * 0.35 + time * 0.18, p.y * 1.15 + time * (0.95 + 0.11 * float(i)));
        u += float(i) * 17.3;
        vec2 id = floor(u);
        if (hash(id) > 0.72) {
            vec2 o = vec2(hash(id + 3.1), hash(id + 7.7)) * 0.7 + 0.15;
            float d = length(fract(u) - o);
            c += vec3(0.62, 0.68, 0.85) * smoothstep(0.045 + 0.012 * float(i % 3), 0.012, d) * (0.55 - 0.05 * float(i));
        }
    }

    // finish: filmic curve, cool shadows, vignette, a little dither against banding
    c *= 1.12;
    c = (c * (2.51 * c + 0.03)) / (c * (2.43 * c + 0.59) + 0.14);
    c = pow(clamp(c, 0.0, 1.0), vec3(1.0 / 2.2));
    c = mix(c, c * vec3(0.95, 0.97, 1.08), 0.6);
    c *= 1.0 - 0.30 * pow(length(s * vec2(0.72, 0.68)), 2.6);
    c += (hash(gl_FragCoord.xy + fract(time) * 61.0) - 0.5) / 255.0;
    fragColor = vec4(c, 1.0);
}
