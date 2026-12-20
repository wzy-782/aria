// Fast offline CPU software rasterizer for Aria high-fidelity voxel companion models.
// Supports orthographic & perspective cameras, nearest-neighbor texel sampling with
// silhouette SSAA, cutout alpha (matching MC 1.21.1 alpha < 0.1 discard), and modes:
//   0 = clay       (untextured matte clay + soft shadow + subtle SSAO + subtle edge)
//   1 = neutral    (balanced neutral lighting + soft shadow + gentle SSAO)
//   2 = mc_exact   (exact MC 1.21.1 light.glsl minecraft_mix_light, NO shadow/AO)
//   3 = mc_warm    (exact MC 1.21.1 light.glsl * warm torchlight tint, NO shadow/AO)
//   4 = hero_ref   (warm directional studio lighting for ref comparison, NOT in-game)
//   5 = clay_tint  (untextured per-material-tinted blockout + shadow + SSAO + edge)
//   6 = mc_front   (exact MC 1.21.1 light.glsl with camera-aligned entity facing +0.0)
//   7 = silhouette (pure dark silhouette on flat background)
//
// Compile: g++ -O3 -std=c++17 rasterizer.cpp -lz -o rasterizer
// Usage:   rasterizer <scene.bin> <jobs.txt>
//
// Binary scene format (little-endian):
//   uint32 magic = 0x41524933 ("3IRA")
//   uint32 tex_w, tex_h
//   uint8[tex_w * tex_h * 4] rgba
//   uint32 tri_count
//   Tri[tri_count]:
//     float p[3][3], uv[3][2], n[3], tint[3]
//     uint32 flags (1=cutout, 2=double_sided, 4=unlit, 8=no_shadow_cast, 16=solid_tint)
//     uint32 face_id
//
// jobs.txt: one line per output PNG:
//   <out_path> <w> <h> <ssaa> <mode> <proj:0=ortho,1=persp> <fov_or_h>
//   <ex> <ey> <ez> <tx> <ty> <tz> <ux> <uy> <uz>
//   <bg_tr> <bg_tg> <bg_tb> <bg_br> <bg_bg> <bg_bb> <ground_shadow:0|1> <light_yaw_deg>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>
#include <zlib.h>

struct Vec3 {
    float x, y, z;
    Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
    Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
    Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }
};
static inline float dot(const Vec3& a, const Vec3& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static inline Vec3 cross(const Vec3& a, const Vec3& b) {
    return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}
static inline Vec3 norm(const Vec3& a) {
    float l = std::sqrt(dot(a, a));
    return l > 1e-12f ? a * (1.0f / l) : Vec3{0, 1, 0};
}
static inline float clampf(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

struct Tri {
    Vec3 p[3];
    float u[3], v[3];
    Vec3 n;
    Vec3 tint;
    uint32_t flags;
    uint32_t face_id;
};

struct Scene {
    uint32_t tw = 1, th = 1;
    std::vector<uint8_t> tex;
    std::vector<Tri> tris;
    Vec3 bmin{1e9f, 1e9f, 1e9f}, bmax{-1e9f, -1e9f, -1e9f};
};

static inline void sample_nearest(const Scene& sc, float u, float v, uint8_t out[4]) {
    int ix = (int)std::floor(u * (float)sc.tw);
    int iy = (int)std::floor(v * (float)sc.th);
    if (ix < 0) ix = 0;
    if (ix >= (int)sc.tw) ix = (int)sc.tw - 1;
    if (iy < 0) iy = 0;
    if (iy >= (int)sc.th) iy = (int)sc.th - 1;
    const uint8_t* p = &sc.tex[((size_t)iy * sc.tw + (size_t)ix) * 4];
    out[0] = p[0]; out[1] = p[1]; out[2] = p[2]; out[3] = p[3];
}

static void write_be32(std::vector<uint8_t>& buf, uint32_t v) {
    buf.push_back((v >> 24) & 255);
    buf.push_back((v >> 16) & 255);
    buf.push_back((v >> 8) & 255);
    buf.push_back(v & 255);
}

static void push_chunk(std::vector<uint8_t>& out, const char tag[4], const uint8_t* data, size_t len) {
    write_be32(out, (uint32_t)len);
    size_t start = out.size();
    out.insert(out.end(), (const uint8_t*)tag, (const uint8_t*)tag + 4);
    if (len) out.insert(out.end(), data, data + len);
    uLong crc = crc32(0L, Z_NULL, 0);
    crc = crc32(crc, &out[start], (uInt)(len + 4));
    write_be32(out, (uint32_t)crc);
}

static bool write_png(const std::string& path, int w, int h, const std::vector<uint8_t>& rgba) {
    std::vector<uint8_t> raw((size_t)h * ((size_t)w * 4 + 1));
    for (int y = 0; y < h; ++y) {
        uint8_t* dst = &raw[(size_t)y * ((size_t)w * 4 + 1)];
        dst[0] = 0;
        std::memcpy(dst + 1, &rgba[(size_t)y * w * 4], (size_t)w * 4);
    }
    uLongf comp_len = compressBound((uLong)raw.size());
    std::vector<uint8_t> comp(comp_len);
    if (compress2(comp.data(), &comp_len, raw.data(), (uLong)raw.size(), 6) != Z_OK) return false;

    std::vector<uint8_t> out;
    const uint8_t sig[8] = {137, 80, 78, 71, 13, 10, 26, 10};
    out.insert(out.end(), sig, sig + 8);
    std::vector<uint8_t> ihdr;
    write_be32(ihdr, (uint32_t)w);
    write_be32(ihdr, (uint32_t)h);
    ihdr.push_back(8); ihdr.push_back(6); ihdr.push_back(0); ihdr.push_back(0); ihdr.push_back(0);
    push_chunk(out, "IHDR", ihdr.data(), ihdr.size());
    push_chunk(out, "IDAT", comp.data(), comp_len);
    push_chunk(out, "IEND", nullptr, 0);

    FILE* f = std::fopen(path.c_str(), "wb");
    if (!f) return false;
    size_t wr = std::fwrite(out.data(), 1, out.size(), f);
    std::fclose(f);
    return wr == out.size();
}

struct ShadowMap {
    int size = 1024;
    Vec3 center{0, 16, 0};
    Vec3 right{1, 0, 0}, up{0, 1, 0}, fwd{0, 0, 1};
    float half_ext = 24.0f;
    std::vector<float> zbuf;

    void build(const Scene& sc, const Vec3& light_dir_to_sun) {
        zbuf.assign((size_t)size * size, 1e9f);
        center = (sc.bmin + sc.bmax) * 0.5f;
        Vec3 ext = sc.bmax - sc.bmin;
        half_ext = std::max(8.0f, 0.58f * std::sqrt(dot(ext, ext)));
        fwd = norm(light_dir_to_sun * -1.0f);
        Vec3 ref_up = std::fabs(fwd.y) > 0.95f ? Vec3{0, 0, 1} : Vec3{0, 1, 0};
        right = norm(cross(fwd, ref_up));
        up = cross(right, fwd);
        Vec3 eye = center - fwd * (half_ext * 2.0f);

        for (const Tri& t : sc.tris) {
            if (t.flags & 8u) continue;
            float sx[3], sy[3], sz[3];
            for (int i = 0; i < 3; ++i) {
                Vec3 d = t.p[i] - eye;
                float cx = dot(d, right);
                float cy = dot(d, up);
                float cz = dot(d, fwd);
                sx[i] = (cx / half_ext * 0.5f + 0.5f) * size;
                sy[i] = (0.5f - cy / half_ext * 0.5f) * size;
                sz[i] = cz;
            }
            float area = (sx[1] - sx[0]) * (sy[2] - sy[0]) - (sy[1] - sy[0]) * (sx[2] - sx[0]);
            if (std::fabs(area) < 1e-6f) continue;
            float inv_a = 1.0f / area;
            int x0 = std::max(0, (int)std::floor(std::min({sx[0], sx[1], sx[2]})));
            int x1 = std::min(size - 1, (int)std::ceil(std::max({sx[0], sx[1], sx[2]})));
            int y0 = std::max(0, (int)std::floor(std::min({sy[0], sy[1], sy[2]})));
            int y1 = std::min(size - 1, (int)std::ceil(std::max({sy[0], sy[1], sy[2]})));
            for (int y = y0; y <= y1; ++y) {
                float py = y + 0.5f;
                for (int x = x0; x <= x1; ++x) {
                    float px = x + 0.5f;
                    float w0 = ((sx[1] - px) * (sy[2] - py) - (sy[1] - py) * (sx[2] - px)) * inv_a;
                    float w1 = ((sx[2] - px) * (sy[0] - py) - (sy[2] - py) * (sx[0] - px)) * inv_a;
                    float w2 = 1.0f - w0 - w1;
                    if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue;
                    float z = w0 * sz[0] + w1 * sz[1] + w2 * sz[2];
                    float& dst = zbuf[(size_t)y * size + x];
                    if (z >= dst) continue;
                    if ((t.flags & 1u) && !(t.flags & 16u)) {
                        uint8_t c[4];
                        sample_nearest(sc, w0 * t.u[0] + w1 * t.u[1] + w2 * t.u[2],
                                       w0 * t.v[0] + w1 * t.v[1] + w2 * t.v[2], c);
                        if (c[3] < 26) continue;
                    }
                    dst = z;
                }
            }
        }
    }

    float sample(const Vec3& wp, const Vec3& n, const Vec3& ldir, float bias_scale = 1.0f) const {
        float ndl = clampf(dot(n, ldir), 0.0f, 1.0f);
        if (ndl <= 0.001f) return 0.0f;
        Vec3 eye = center - fwd * (half_ext * 2.0f);
        float texel = (2.0f * half_ext) / size;
        Vec3 d = (wp + n * (texel * 1.1f * bias_scale)) - eye;
        float cx = dot(d, right);
        float cy = dot(d, up);
        float cz = dot(d, fwd);
        float fx = (cx / half_ext * 0.5f + 0.5f) * size;
        float fy = (0.5f - cy / half_ext * 0.5f) * size;
        float bias = texel * (1.2f + 2.5f * (1.0f - ndl)) * bias_scale;
        int ix = (int)std::floor(fx);
        int iy = (int)std::floor(fy);
        float lit = 0.0f;
        int cnt = 0;
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dx = -1; dx <= 1; ++dx) {
                int sx = ix + dx, sy = iy + dy;
                if (sx < 0 || sx >= size || sy < 0 || sy >= size) { lit += 1.0f; }
                else if (cz - bias <= zbuf[(size_t)sy * size + sx]) { lit += 1.0f; }
                ++cnt;
            }
        }
        return lit / (float)cnt;
    }
};

struct ClipVert {
    Vec3 c; // camera space (x right, y up, z forward > 0)
    Vec3 w; // world space
    float u, v;
};

static int clip_near(const ClipVert in[3], ClipVert out[4], float znear) {
    int n = 0;
    for (int i = 0; i < 3; ++i) {
        const ClipVert& a = in[i];
        const ClipVert& b = in[(i + 1) % 3];
        bool ia = a.c.z >= znear;
        bool ib = b.c.z >= znear;
        if (ia) out[n++] = a;
        if (ia != ib) {
            float t = (znear - a.c.z) / (b.c.z - a.c.z);
            ClipVert m;
            m.c = a.c + (b.c - a.c) * t;
            m.c.z = znear;
            m.w = a.w + (b.w - a.w) * t;
            m.u = a.u + (b.u - a.u) * t;
            m.v = a.v + (b.v - a.v) * t;
            out[n++] = m;
        }
    }
    return n;
}

static Vec3 rot_y(const Vec3& v, float rad) {
    float c = std::cos(rad), s = std::sin(rad);
    return {v.x * c + v.z * s, v.y, -v.x * s + v.z * c};
}

struct Job {
    std::string out_path;
    int w, h, ssaa, mode, proj;
    float fov_or_h;
    Vec3 eye, target, up;
    Vec3 bg_top, bg_bot;
    int ground_shadow;
    float light_yaw_deg;
};

static void render_job(const Scene& sc, const Job& job) {
    int ss = std::max(1, std::min(4, job.ssaa));
    int rw = job.w * ss;
    int rh = job.h * ss;
    size_t npix = (size_t)rw * rh;

    Vec3 fwd = norm(job.target - job.eye);
    Vec3 right = norm(cross(fwd, job.up));
    Vec3 up = cross(right, fwd);
    float aspect = (float)rw / (float)rh;
    float tan_half = job.proj == 1 ? std::tan(job.fov_or_h * 0.5f * 3.1415926535f / 180.0f) : 1.0f;
    float ortho_hh = job.fov_or_h * 0.5f;
    float ortho_hw = ortho_hh * aspect;

    // G-buffer at supersampled resolution
    std::vector<float> zbuf(npix, 1e9f);
    std::vector<float> alb(npix * 3, 0.0f);
    std::vector<float> nrm(npix * 3, 0.0f);
    std::vector<float> wpos(npix * 3, 0.0f);
    std::vector<uint32_t> fid(npix, 0xFFFFFFFFu);
    std::vector<uint8_t> fflag(npix, 0);

    const bool is_clay = (job.mode == 0 || job.mode == 5);
    const float znear = job.proj == 1 ? 0.05f : -1e5f;

    for (const Tri& t : sc.tris) {
        ClipVert cv[3];
        for (int i = 0; i < 3; ++i) {
            Vec3 d = t.p[i] - job.eye;
            cv[i] = {{dot(d, right), dot(d, up), dot(d, fwd)}, t.p[i], t.u[i], t.v[i]};
        }
        ClipVert poly[4];
        int pn = job.proj == 1 ? clip_near(cv, poly, znear) : 3;
        if (job.proj == 0) { poly[0] = cv[0]; poly[1] = cv[1]; poly[2] = cv[2]; }
        if (pn < 3) continue;

        for (int ti = 1; ti + 1 < pn; ++ti) {
            const ClipVert* v[3] = {&poly[0], &poly[ti], &poly[ti + 1]};
            float sx[3], sy[3], invz[3], uoz[3], voz[3];
            for (int i = 0; i < 3; ++i) {
                float ndcx, ndcy;
                if (job.proj == 1) {
                    invz[i] = 1.0f / v[i]->c.z;
                    ndcx = v[i]->c.x * invz[i] / (tan_half * aspect);
                    ndcy = v[i]->c.y * invz[i] / tan_half;
                    uoz[i] = v[i]->u * invz[i];
                    voz[i] = v[i]->v * invz[i];
                } else {
                    invz[i] = 1.0f;
                    ndcx = v[i]->c.x / ortho_hw;
                    ndcy = v[i]->c.y / ortho_hh;
                    uoz[i] = v[i]->u;
                    voz[i] = v[i]->v;
                }
                sx[i] = (ndcx * 0.5f + 0.5f) * rw;
                sy[i] = (0.5f - ndcy * 0.5f) * rh;
            }
            // In screen space (y down), CCW in 3D gives negative signed area.
            float area = (sx[1] - sx[0]) * (sy[2] - sy[0]) - (sy[1] - sy[0]) * (sx[2] - sx[0]);
            if (std::fabs(area) < 1e-7f) continue;
            bool backfacing = area > 0.0f;
            if (backfacing && !(t.flags & 2u)) continue;
            float inv_a = 1.0f / area;

            int x0 = std::max(0, (int)std::floor(std::min({sx[0], sx[1], sx[2]})));
            int x1 = std::min(rw - 1, (int)std::ceil(std::max({sx[0], sx[1], sx[2]})));
            int y0 = std::max(0, (int)std::floor(std::min({sy[0], sy[1], sy[2]})));
            int y1 = std::min(rh - 1, (int)std::ceil(std::max({sy[0], sy[1], sy[2]})));
            if (x0 > x1 || y0 > y1) continue;

            Vec3 fn = t.n;
            // In MC entityCutoutNoCull, normals are NOT flipped on backfaces; only flip in studio modes.
            if (backfacing && job.mode != 2 && job.mode != 3 && job.mode != 6) fn = fn * -1.0f;

            for (int y = y0; y <= y1; ++y) {
                float py = y + 0.5f;
                for (int x = x0; x <= x1; ++x) {
                    float px = x + 0.5f;
                    float w0 = ((sx[1] - px) * (sy[2] - py) - (sy[1] - py) * (sx[2] - px)) * inv_a;
                    float w1 = ((sx[2] - px) * (sy[0] - py) - (sy[2] - py) * (sx[0] - px)) * inv_a;
                    float w2 = 1.0f - w0 - w1;
                    if (w0 < -1e-5f || w1 < -1e-5f || w2 < -1e-5f) continue;

                    float z, tu, tv;
                    Vec3 wp;
                    if (job.proj == 1) {
                        float iz = w0 * invz[0] + w1 * invz[1] + w2 * invz[2];
                        z = 1.0f / iz;
                        tu = (w0 * uoz[0] + w1 * uoz[1] + w2 * uoz[2]) * z;
                        tv = (w0 * voz[0] + w1 * voz[1] + w2 * voz[2]) * z;
                        wp = (v[0]->w * (w0 * invz[0]) + v[1]->w * (w1 * invz[1]) + v[2]->w * (w2 * invz[2])) * z;
                    } else {
                        z = w0 * v[0]->c.z + w1 * v[1]->c.z + w2 * v[2]->c.z;
                        tu = w0 * uoz[0] + w1 * uoz[1] + w2 * uoz[2];
                        tv = w0 * voz[0] + w1 * voz[1] + w2 * voz[2];
                        wp = v[0]->w * w0 + v[1]->w * w1 + v[2]->w * w2;
                    }

                    size_t idx = (size_t)y * rw + x;
                    if (z >= zbuf[idx]) continue;

                    float cr, cg, cb;
                    if (t.flags & 16u) {
                        cr = t.tint.x; cg = t.tint.y; cb = t.tint.z;
                    } else {
                        uint8_t texel[4];
                        sample_nearest(sc, tu, tv, texel);
                        if ((t.flags & 1u) && texel[3] < 26) continue;
                        if (job.mode == 0) {
                            cr = 0.80f; cg = 0.78f; cb = 0.75f;
                        } else if (job.mode == 5) {
                            cr = t.tint.x; cg = t.tint.y; cb = t.tint.z;
                        } else {
                            cr = texel[0] / 255.0f;
                            cg = texel[1] / 255.0f;
                            cb = texel[2] / 255.0f;
                        }
                    }
                    if (is_clay && (t.flags & 16u)) {
                        cr = job.mode == 0 ? 0.80f : t.tint.x;
                        cg = job.mode == 0 ? 0.78f : t.tint.y;
                        cb = job.mode == 0 ? 0.75f : t.tint.z;
                    }
                    zbuf[idx] = z;
                    alb[idx * 3 + 0] = cr; alb[idx * 3 + 1] = cg; alb[idx * 3 + 2] = cb;
                    nrm[idx * 3 + 0] = fn.x; nrm[idx * 3 + 1] = fn.y; nrm[idx * 3 + 2] = fn.z;
                    wpos[idx * 3 + 0] = wp.x; wpos[idx * 3 + 1] = wp.y; wpos[idx * 3 + 2] = wp.z;
                    fid[idx] = t.face_id;
                    fflag[idx] = (uint8_t)(t.flags & 255u);
                }
            }
        }
    }

    // Lighting setup
    const bool use_shadow = (job.mode == 0 || job.mode == 1 || job.mode == 4 || job.mode == 5);
    float lyaw = job.light_yaw_deg * 3.1415926535f / 180.0f;
    Vec3 key_dir;
    if (job.mode == 4) {
        // Warm upper-right-front (viewer's right = -X when looking at -Z face) matching Aria-Trio.png
        key_dir = norm(rot_y({-0.55f, 0.72f, -0.68f}, lyaw));
    } else if (job.mode == 1) {
        // Camera-relative balanced neutral key
        key_dir = norm(right * 0.42f + up * 0.68f - fwd * 0.75f);
    } else {
        key_dir = norm(right * 0.48f + up * 0.72f - fwd * 0.65f);
    }
    Vec3 fill_dir = norm(right * -0.65f + up * 0.25f - fwd * 0.55f);
    Vec3 rim_dir = norm(right * -0.35f + up * 0.45f + fwd * 0.82f);

    ShadowMap sm;
    if (use_shadow) sm.build(sc, key_dir);

    // MC 1.21.1 exact diffuse directions (Lighting.java: (0.2, 1.0, -0.7) and (-0.2, 1.0, 0.7))
    Vec3 mc_l0 = norm(rot_y({0.2f, 1.0f, -0.7f}, lyaw));
    Vec3 mc_l1 = norm(rot_y({-0.2f, 1.0f, 0.7f}, lyaw));
    if (job.mode == 6) {
        Vec3 hfwd = norm({fwd.x, 0.0f, fwd.z});
        Vec3 hright = norm(cross(hfwd, {0, 1, 0}));
        mc_l0 = norm(hright * 0.2f + Vec3{0, 1, 0} - hfwd * 0.7f);
        mc_l1 = norm(hright * -0.2f + Vec3{0, 1, 0} + hfwd * 0.7f);
    }

    // Approximate world-unit size per pixel for SSAO radius
    float model_span = std::max(1.0f, sc.bmax.y - sc.bmin.y);
    float ao_world_r = 0.045f * model_span; // ~1.4u on a 31u character
    int ao_px = std::max(2, (int)std::round(rh * 0.022f));
    static const float kDirs[12][2] = {
        {1.0f, 0.0f}, {0.866f, 0.5f}, {0.5f, 0.866f}, {0.0f, 1.0f},
        {-0.5f, 0.866f}, {-0.866f, 0.5f}, {-1.0f, 0.0f}, {-0.866f, -0.5f},
        {-0.5f, -0.866f}, {0.0f, -1.0f}, {0.5f, -0.866f}, {0.866f, -0.5f}
    };

    std::vector<uint8_t> out((size_t)job.w * job.h * 4);
    float inv_ss2 = 1.0f / (float)(ss * ss);

    for (int oy = 0; oy < job.h; ++oy) {
        for (int ox = 0; ox < job.w; ++ox) {
            float sr = 0, sg = 0, sb = 0;
            for (int sy = 0; sy < ss; ++sy) {
                int y = oy * ss + sy;
                float vt = (y + 0.5f) / (float)rh;
                Vec3 bg = job.bg_top * (1.0f - vt) + job.bg_bot * vt;
                for (int sx = 0; sx < ss; ++sx) {
                    int x = ox * ss + sx;
                    size_t idx = (size_t)y * rw + x;
                    if (fid[idx] == 0xFFFFFFFFu) {
                        Vec3 col = bg;
                        if (job.ground_shadow) {
                            // Intersect ray with ground plane y = 0 for a subtle contact shadow.
                            float ndcx = (x + 0.5f) / rw * 2.0f - 1.0f;
                            float ndcy = 1.0f - (y + 0.5f) / rh * 2.0f;
                            Vec3 ro, rd;
                            if (job.proj == 1) {
                                ro = job.eye;
                                rd = norm(fwd + right * (ndcx * tan_half * aspect) + up * (ndcy * tan_half));
                            } else {
                                ro = job.eye + right * (ndcx * ortho_hw) + up * (ndcy * ortho_hh);
                                rd = fwd;
                            }
                            if (rd.y < -0.02f) {
                                float gt = -ro.y / rd.y;
                                if (gt > 0.0f) {
                                    Vec3 gp = ro + rd * gt;
                                    float rscale = model_span / 31.0f;
                                    float dx = gp.x / (5.2f * rscale);
                                    float dz = gp.z / (3.4f * rscale);
                                    float d2 = dx * dx + dz * dz;
                                    if (d2 < 2.5f) {
                                        float sh = 0.22f * std::exp(-d2 * 1.45f);
                                        col = col * (1.0f - sh);
                                    }
                                    if (use_shadow && job.mode == 4) {
                                        float dx2 = (gp.x - 1.8f * rscale) / (7.5f * rscale);
                                        float dz2 = (gp.z - 0.8f * rscale) / (3.0f * rscale);
                                        float d22 = dx2 * dx2 + dz2 * dz2;
                                        if (d22 < 2.5f) col = col * (1.0f - 0.14f * std::exp(-d22 * 1.5f));
                                    }
                                }
                            }
                        }
                        sr += col.x; sg += col.y; sb += col.z;
                        continue;
                    }

                    if (job.mode == 7) {
                        sr += 0.12f; sg += 0.11f; sb += 0.12f;
                        continue;
                    }

                    Vec3 a{alb[idx * 3], alb[idx * 3 + 1], alb[idx * 3 + 2]};
                    if (fflag[idx] & 4u) {
                        sr += a.x; sg += a.y; sb += a.z;
                        continue;
                    }
                    Vec3 n{nrm[idx * 3], nrm[idx * 3 + 1], nrm[idx * 3 + 2]};
                    Vec3 wp{wpos[idx * 3], wpos[idx * 3 + 1], wpos[idx * 3 + 2]};
                    Vec3 col;

                    if (job.mode == 2 || job.mode == 3 || job.mode == 6) {
                        float l0 = std::max(0.0f, dot(mc_l0, n));
                        float l1 = std::max(0.0f, dot(mc_l1, n));
                        float acc = std::min(1.0f, (l0 + l1) * 0.6f + 0.4f);
                        col = a * acc;
                        if (job.mode == 3) {
                            col = {col.x * 1.0f, col.y * 0.84f, col.z * 0.64f};
                        }
                    } else {
                        // World-space-aware SSAO in studio/clay modes
                        float occ = 0.0f;
                        float bias_scale = model_span / 31.0f;
                        for (int k = 0; k < 12; ++k) {
                            float rad = (k & 1) ? (float)ao_px : (float)ao_px * 0.45f;
                            int nx = x + (int)std::round(kDirs[k][0] * rad);
                            int ny = y + (int)std::round(kDirs[k][1] * rad);
                            if (nx < 0 || nx >= rw || ny < 0 || ny >= rh) continue;
                            size_t nidx = (size_t)ny * rw + nx;
                            if (fid[nidx] == 0xFFFFFFFFu) continue;
                            Vec3 dv{wpos[nidx * 3] - wp.x, wpos[nidx * 3 + 1] - wp.y, wpos[nidx * 3 + 2] - wp.z};
                            float dist = std::sqrt(dot(dv, dv));
                            if (dist < 0.04f * bias_scale || dist > ao_world_r) continue;
                            float nd = dot(dv, n) / dist;
                            if (nd > 0.18f) {
                                occ += (nd - 0.18f) * (1.0f - dist / ao_world_r);
                            }
                        }
                        float ao_strength = is_clay ? 0.52f : (job.mode == 4 ? 0.40f : 0.28f);
                        float ao = clampf(1.0f - (occ / 3.8f) * ao_strength, 0.45f, 1.0f);

                        float sh = sm.sample(wp, n, key_dir, 1.0f);
                        float ndl = std::max(0.0f, dot(n, key_dir));
                        float ndf = std::max(0.0f, dot(n, fill_dir));
                        float ndr = std::max(0.0f, dot(n, rim_dir));
                        float hemi = 0.5f + 0.5f * n.y;

                        if (is_clay) {
                            float lit = (0.34f + 0.18f * hemi) * ao + 0.46f * ndl * (0.35f + 0.65f * sh)
                                      + 0.14f * ndf * ao + 0.08f * ndr;
                            col = a * lit;
                            // Crisp subtle crease/edge outline on normal or depth jumps
                            bool edge = false;
                            float zc = zbuf[idx];
                            const int dx4[2] = {1, 0}, dy4[2] = {0, 1};
                            for (int e = 0; e < 2; ++e) {
                                int ex = x + dx4[e], ey = y + dy4[e];
                                if (ex >= rw || ey >= rh) continue;
                                size_t eidx = (size_t)ey * rw + ex;
                                if (fid[eidx] == 0xFFFFFFFFu) continue;
                                Vec3 en{nrm[eidx * 3], nrm[eidx * 3 + 1], nrm[eidx * 3 + 2]};
                                if (dot(n, en) < 0.88f || std::fabs(zbuf[eidx] - zc) > 0.28f * bias_scale) {
                                    edge = true;
                                }
                            }
                            if (edge) col = col * 0.72f;
                        } else if (job.mode == 1) {
                            // Neutral balanced studio lighting (preserves true albedo colors)
                            float lit = (0.48f + 0.12f * hemi) * ao + 0.42f * ndl * (0.52f + 0.48f * sh)
                                      + 0.12f * ndf * ao + 0.05f * ndr;
                            col = a * clampf(lit, 0.0f, 1.08f);
                        } else {
                            // hero_ref: warm sunlit key + slightly cool-warm shadow bounce
                            Vec3 amb = Vec3{0.42f, 0.36f, 0.34f} * (0.82f + 0.28f * hemi) * ao;
                            Vec3 key = Vec3{0.72f, 0.65f, 0.56f} * (ndl * (0.28f + 0.72f * sh));
                            Vec3 fill = Vec3{0.16f, 0.14f, 0.14f} * (ndf * ao);
                            Vec3 rim = Vec3{0.09f, 0.08f, 0.07f} * ndr;
                            Vec3 L = amb + key + fill + rim;
                            col = {a.x * L.x, a.y * L.y, a.z * L.z};
                        }
                    }
                    sr += clampf(col.x, 0.0f, 1.0f);
                    sg += clampf(col.y, 0.0f, 1.0f);
                    sb += clampf(col.z, 0.0f, 1.0f);
                }
            }
            size_t oi = ((size_t)oy * job.w + ox) * 4;
            out[oi + 0] = (uint8_t)clampf(sr * inv_ss2 * 255.0f + 0.5f, 0.0f, 255.0f);
            out[oi + 1] = (uint8_t)clampf(sg * inv_ss2 * 255.0f + 0.5f, 0.0f, 255.0f);
            out[oi + 2] = (uint8_t)clampf(sb * inv_ss2 * 255.0f + 0.5f, 0.0f, 255.0f);
            out[oi + 3] = 255;
        }
    }
    if (!write_png(job.out_path, job.w, job.h, out)) {
        std::fprintf(stderr, "Failed to write PNG: %s\n", job.out_path.c_str());
        std::exit(2);
    }
}

int main(int argc, char** argv) {
    if (argc != 3) {
        std::fprintf(stderr, "Usage: %s <scene.bin> <jobs.txt>\n", argv[0]);
        return 1;
    }
    FILE* f = std::fopen(argv[1], "rb");
    if (!f) { std::fprintf(stderr, "Cannot open %s\n", argv[1]); return 1; }
    uint32_t magic = 0;
    if (std::fread(&magic, 4, 1, f) != 1 || magic != 0x41524933u) {
        std::fprintf(stderr, "Bad scene magic\n"); return 1;
    }
    Scene sc;
    if (std::fread(&sc.tw, 4, 1, f) != 1 || std::fread(&sc.th, 4, 1, f) != 1) return 1;
    sc.tex.resize((size_t)sc.tw * sc.th * 4);
    if (std::fread(sc.tex.data(), 1, sc.tex.size(), f) != sc.tex.size()) return 1;
    uint32_t tc = 0;
    if (std::fread(&tc, 4, 1, f) != 1) return 1;
    sc.tris.resize(tc);
    for (uint32_t i = 0; i < tc; ++i) {
        float buf[21];
        uint32_t meta[2];
        if (std::fread(buf, sizeof(float), 21, f) != 21) return 1;
        if (std::fread(meta, sizeof(uint32_t), 2, f) != 2) return 1;
        Tri& t = sc.tris[i];
        for (int k = 0; k < 3; ++k) {
            t.p[k] = {buf[k * 3], buf[k * 3 + 1], buf[k * 3 + 2]};
            t.u[k] = buf[9 + k * 2];
            t.v[k] = buf[9 + k * 2 + 1];
            sc.bmin.x = std::min(sc.bmin.x, t.p[k].x);
            sc.bmin.y = std::min(sc.bmin.y, t.p[k].y);
            sc.bmin.z = std::min(sc.bmin.z, t.p[k].z);
            sc.bmax.x = std::max(sc.bmax.x, t.p[k].x);
            sc.bmax.y = std::max(sc.bmax.y, t.p[k].y);
            sc.bmax.z = std::max(sc.bmax.z, t.p[k].z);
        }
        t.n = norm({buf[15], buf[16], buf[17]});
        t.tint = {buf[18], buf[19], buf[20]};
        t.flags = meta[0];
        t.face_id = meta[1];
    }
    std::fclose(f);

    std::ifstream jf(argv[2]);
    if (!jf) { std::fprintf(stderr, "Cannot open %s\n", argv[2]); return 1; }
    std::string line;
    while (std::getline(jf, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream iss(line);
        Job j{};
        if (!(iss >> j.out_path >> j.w >> j.h >> j.ssaa >> j.mode >> j.proj >> j.fov_or_h
                  >> j.eye.x >> j.eye.y >> j.eye.z
                  >> j.target.x >> j.target.y >> j.target.z
                  >> j.up.x >> j.up.y >> j.up.z
                  >> j.bg_top.x >> j.bg_top.y >> j.bg_top.z
                  >> j.bg_bot.x >> j.bg_bot.y >> j.bg_bot.z
                  >> j.ground_shadow >> j.light_yaw_deg)) {
            std::fprintf(stderr, "Bad job line: %s\n", line.c_str());
            return 1;
        }
        render_job(sc, j);
    }
    return 0;
}
