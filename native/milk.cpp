// JNI glue between Milk.java and projectM (the open-source MilkDrop engine, LGPL 2.1), which is
// linked in statically. Every call arrives on the GL thread with its context current.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <projectM-4/projectM.h>

static std::atomic<bool> failed{false};

static void onFailed(const char* file, const char* message, void*) {
    __android_log_print(ANDROID_LOG_WARN, "jukeviz", "preset failed: %s: %s", file ? file : "", message ? message : "");
    failed = true;
}

static projectm_handle pm(jlong h) { return reinterpret_cast<projectm_handle>(h); }

extern "C" {

JNIEXPORT jlong JNICALL Java_com_deluxified_jukebox_Milk_create(JNIEnv* env, jclass, jint w, jint h, jstring textures) {
    projectm_handle p = projectm_create();
    if (!p) return 0;
    projectm_set_window_size(p, w, h);
    projectm_set_fps(p, 60);
    projectm_set_mesh_size(p, 48, 32);
    projectm_set_soft_cut_duration(p, 3.0);
    projectm_set_preset_locked(p, true);     // Milk.java decides when the preset changes
    projectm_set_hard_cut_enabled(p, false);
    projectm_set_aspect_correction(p, true);
    projectm_set_preset_switch_failed_event_callback(p, onFailed, nullptr);
    if (textures) {
        const char* t = env->GetStringUTFChars(textures, nullptr);
        projectm_set_texture_search_paths(p, &t, 1);
        env->ReleaseStringUTFChars(textures, t);
    }
    return reinterpret_cast<jlong>(p);
}

JNIEXPORT void JNICALL Java_com_deluxified_jukebox_Milk_resize(JNIEnv*, jclass, jlong h, jint w, jint ht) {
    projectm_set_window_size(pm(h), w, ht);
}

JNIEXPORT void JNICALL Java_com_deluxified_jukebox_Milk_load(JNIEnv* env, jclass, jlong h, jstring path, jboolean smooth) {
    const char* f = env->GetStringUTFChars(path, nullptr);
    projectm_load_preset_file(pm(h), f, smooth);
    env->ReleaseStringUTFChars(path, f);
}

// One Visualizer waveform frame: unsigned 8-bit mono.
JNIEXPORT void JNICALL Java_com_deluxified_jukebox_Milk_pcm(JNIEnv* env, jclass, jlong h, jbyteArray samples, jint n) {
    jbyte* s = env->GetByteArrayElements(samples, nullptr);
    projectm_pcm_add_uint8(pm(h), reinterpret_cast<const uint8_t*>(s), n, PROJECTM_MONO);
    env->ReleaseByteArrayElements(samples, s, JNI_ABORT);
}

// Real samples from the decoded song: signed 16-bit mono, n of them starting at from.
JNIEXPORT void JNICALL Java_com_deluxified_jukebox_Milk_pcm16(JNIEnv* env, jclass, jlong h, jshortArray samples, jint from, jint n) {
    jshort buf[4096];
    if (n > 4096) { from += n - 4096; n = 4096; }
    env->GetShortArrayRegion(samples, from, n, buf);
    if (env->ExceptionCheck()) { env->ExceptionClear(); return; }
    projectm_pcm_add_int16(pm(h), buf, n, PROJECTM_MONO);
}

// Draws a frame. False means the preset loaded last could not be used, so the caller should pick another.
JNIEXPORT jboolean JNICALL Java_com_deluxified_jukebox_Milk_render(JNIEnv*, jclass, jlong h) {
    projectm_opengl_render_frame(pm(h));
    return !failed.exchange(false);
}

JNIEXPORT void JNICALL Java_com_deluxified_jukebox_Milk_destroy(JNIEnv*, jclass, jlong h) {
    projectm_destroy(pm(h));
}

}
