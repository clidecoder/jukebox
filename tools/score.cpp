// Scores MilkDrop presets for Jukebox: renders each one offscreen against a test beat, then silence, and
// measures how it looks and how much it answers the music. One TSV row per preset on stdout:
//   path  status  react  level  motion  busy  fill  bright  sat  strobe  ms
// react  = how much more the picture changes right after a kick than between kicks (0 = ignores the beat)
// level  = (motion with music - motion in silence) / their sum
// motion = mean change between frames, 0..255      busy = mean edge strength, 0..255
// fill   = share of pixels that are lit            strobe = share of frames whose brightness jumps
// ms     = time to draw a frame here, a hint of how heavy the preset is
// Usage: score LISTFILE [START]   (LISTFILE: one preset path per line; a line is printed before each
// preset on stderr, so a driver can tell which one crashed)
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <projectM-4/projectM.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <string>
#include <vector>

static const int W = 320, H = 180, FPS = 30, RATE = 44100;
static const int WARM = 2 * FPS, MUSIC = 8 * FPS, QUIET = 3 * FPS, BEAT = FPS / 2;   // 120 BPM
static bool failed;
static void onFailed(const char*, const char*, void*) { failed = true; }

// The test track: a kick on every beat, a noise snare on 2 and 4, hats on the eighths, a quiet chord under it.
static void audio(int frame, bool silent, std::vector<float>& out) {
    int n = RATE / FPS;
    out.assign(n * 2, 0.f);
    if (silent) return;
    static unsigned seed = 1;
    for (int i = 0; i < n; i++) {
        double t = (frame * (double) n + i) / RATE, beat = fmod(t, 0.5), eighth = fmod(t, 0.25);
        int which = (int) (t / 0.5) % 4;
        double s = 0.9 * sin(2 * M_PI * (50 + 60 * exp(-beat * 30)) * beat) * exp(-beat * 14);
        seed = seed * 1664525u + 1013904223u;
        double noise = ((seed >> 8) & 0xffff) / 32768.0 - 1;
        if (which == 1 || which == 3) s += 0.45 * noise * exp(-beat * 18);
        s += 0.12 * noise * exp(-eighth * 60);
        s += 0.08 * (sin(2 * M_PI * 220 * t) + sin(2 * M_PI * 277 * t) + sin(2 * M_PI * 330 * t));
        out[2 * i] = out[2 * i + 1] = (float) std::max(-1.0, std::min(1.0, s));
    }
}

int main(int argc, char** argv) {
    if (argc < 2) return 2;
    std::vector<std::string> list;
    std::ifstream in(argv[1]);
    for (std::string l; std::getline(in, l); ) if (!l.empty()) list.push_back(l);
    size_t start = argc > 2 ? atol(argv[2]) : 0;

    EGLDisplay dpy = eglGetPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr);
    if (!eglInitialize(dpy, nullptr, nullptr)) { fprintf(stderr, "no EGL\n"); return 3; }
    eglBindAPI(EGL_OPENGL_ES_API);
    EGLint cfgAttr[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_NONE};
    EGLConfig cfg; EGLint nc;
    eglChooseConfig(dpy, cfgAttr, &cfg, 1, &nc);
    EGLint ctxAttr[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_NONE};
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, ctxAttr);
    EGLint pbAttr[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE};
    EGLSurface surf = eglCreatePbufferSurface(dpy, cfg, pbAttr);
    if (!eglMakeCurrent(dpy, surf, surf, ctx)) { fprintf(stderr, "no context\n"); return 3; }
    if (start == 0) fprintf(stderr, "GL: %s\n", glGetString(GL_RENDERER));

    projectm_handle pm = projectm_create();
    if (!pm) { fprintf(stderr, "no projectM\n"); return 3; }
    projectm_set_window_size(pm, W, H);
    projectm_set_fps(pm, FPS);
    projectm_set_mesh_size(pm, 48, 32);
    projectm_set_preset_locked(pm, true);
    projectm_set_hard_cut_enabled(pm, false);
    projectm_set_preset_switch_failed_event_callback(pm, onFailed, nullptr);
    if (getenv("MILK_TEXTURES")) { const char* t = getenv("MILK_TEXTURES"); projectm_set_texture_search_paths(pm, &t, 1); }

    std::vector<unsigned char> px(W * H * 4), last(W * H * 4);
    std::vector<float> pcm;
    double clock = 0;
    for (size_t p = start; p < list.size(); p++) {
        fprintf(stderr, "@%zu\n", p); fflush(stderr);
        failed = false;
        projectm_load_preset_file(pm, list[p].c_str(), false);
        if (failed) { printf("%s\tfail\n", list[p].c_str()); fflush(stdout); continue; }
        std::vector<double> d, luma;
        double busy = 0, fill = 0, sat = 0; int looks = 0;
        auto t0 = std::chrono::steady_clock::now();
        int total = WARM + MUSIC + QUIET;
        for (int f = 0; f < total; f++) {
            bool silent = f >= WARM + MUSIC;
            audio(f, silent, pcm);
            projectm_pcm_add_float(pm, pcm.data(), pcm.size() / 2, PROJECTM_STEREO);
            clock += 1.0 / FPS;
            projectm_set_frame_time(pm, clock);
            projectm_opengl_render_frame(pm);
            if (f < WARM - 1) continue;
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
            double diff = 0, l = 0;
            for (int i = 0; i < W * H * 4; i += 4) {
                diff += abs(px[i] - last[i]) + abs(px[i + 1] - last[i + 1]) + abs(px[i + 2] - last[i + 2]);
                l += px[i] * 0.3 + px[i + 1] * 0.59 + px[i + 2] * 0.11;
            }
            if (f >= WARM) { d.push_back(diff / (W * H * 3)); luma.push_back(l / (W * H)); }
            if (f >= WARM && !silent && f % 6 == 0) {   // the look of it, from a few frames
                double e = 0, lit = 0, s = 0;
                for (int y = 0; y < H - 1; y++) for (int x = 0; x < W - 1; x++) {
                    const unsigned char* a = &px[(y * W + x) * 4];
                    int g = a[1], mx = std::max(a[0], std::max(a[1], a[2])), mn = std::min(a[0], std::min(a[1], a[2]));
                    e += abs(g - a[5]) + abs(g - a[W * 4 + 1]);
                    if (mx > 40) lit++;
                    s += mx > 0 ? (mx - mn) / (double) mx : 0;
                }
                busy += e / (W * H * 2); fill += lit / (W * H); sat += s / (W * H); looks++;
            }
            last.swap(px);
        }
        glFinish();
        double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count() / total;
        // the kick lands on frames 0, BEAT, 2*BEAT... of the music; compare the change just after with the change before the next
        double hit = 0, rest = 0, mMusic = 0, mQuiet = 0, bright = 0; int kicks = 0, strobe = 0;
        for (int f = 0; f < MUSIC; f++) { mMusic += d[f]; bright += luma[f]; if (f && fabs(luma[f] - luma[f - 1]) > 35) strobe++; }
        for (int f = MUSIC; f < MUSIC + QUIET; f++) mQuiet += d[f];
        mMusic /= MUSIC; mQuiet /= QUIET; bright /= MUSIC;
        for (int k = 2 * BEAT; k + BEAT <= MUSIC; k += BEAT, kicks++) {
            hit += std::max(d[k + 1], std::max(d[k + 2], d[k + 3]));
            rest += (d[k + BEAT - 5] + d[k + BEAT - 4] + d[k + BEAT - 3] + d[k + BEAT - 2]) / 4;
        }
        hit /= kicks; rest /= kicks;
        double react = (hit - rest) / (rest + 1.0), level = (mMusic - mQuiet) / (mMusic + mQuiet + 0.5);
        const char* status = failed ? "fail" : bright < 3 ? "black" : mMusic < 0.05 ? "still" : "ok";
        printf("%s\t%s\t%.3f\t%.3f\t%.2f\t%.2f\t%.3f\t%.1f\t%.3f\t%.3f\t%.2f\n", list[p].c_str(), status, react, level, mMusic,
            busy / looks, fill / looks, bright, sat / looks, strobe / (double) MUSIC, ms);
        fflush(stdout);
    }
    return 0;
}
