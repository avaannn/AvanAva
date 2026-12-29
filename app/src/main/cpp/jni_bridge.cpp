// JNI bridge between the Java UI and the tinyasr C API (GPL-3.0, see LICENSE).
//
// v1.3.1 hardening:
// - A mutex serializes every native entry point, so model/session state is
//   never touched concurrently even if Java calls from several threads
//   (AsrEngine also funnels everything onto one dedicated thread).
// - JSON results are converted UTF-8 -> UTF-16 and returned via NewString.
//   NewStringUTF expects *modified* UTF-8 and ART aborts the process on
//   invalid sequences (e.g. 4-byte UTF-8 for supplementary characters);
//   proper conversion removes that crash class entirely.
// - Null / exception checks on every JNI string call.
#include <jni.h>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>
#include "tinyasr.h"

static tinyasr_models *g_models = nullptr;
static tinyasr_session *g_session = nullptr;
static std::string g_lang;  // language of the loaded model ("fa" / "en")
static std::mutex g_mutex;

namespace {

// Convert UTF-8 (possibly invalid: bad bytes become U+FFFD) to UTF-16.
std::u16string utf8ToUtf16(const char *s) {
    std::u16string out;
    if (!s) return out;
    const auto *p = reinterpret_cast<const unsigned char *>(s);
    while (*p) {
        uint32_t cp;
        int extra;
        unsigned char c = *p;
        if (c < 0x80) { cp = c; extra = 0; }
        else if ((c & 0xE0) == 0xC0) { cp = c & 0x1F; extra = 1; }
        else if ((c & 0xF0) == 0xE0) { cp = c & 0x0F; extra = 2; }
        else if ((c & 0xF8) == 0xF0) { cp = c & 0x07; extra = 3; }
        else { out.push_back(0xFFFD); p++; continue; }
        bool ok = true;
        for (int i = 1; i <= extra; i++) {
            if ((p[i] & 0xC0) != 0x80) { ok = false; break; }
            cp = (cp << 6) | (p[i] & 0x3F);
        }
        if (!ok) { out.push_back(0xFFFD); p++; continue; }
        p += extra + 1;
        if (cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
        if (cp < 0x10000) {
            out.push_back(static_cast<char16_t>(cp));
        } else {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return out;
}

jstring toJString(JNIEnv *env, const char *utf8) {
    std::u16string u16 = utf8ToUtf16(utf8 ? utf8 : "");
    return env->NewString(reinterpret_cast<const jchar *>(u16.data()),
                          static_cast<jsize>(u16.size()));
}

} // namespace

extern "C" {

// Returns "" on success, or an error message.
JNIEXPORT jstring JNICALL
Java_com_avan_tinyasrfa_AsrEngine_nativeLoad(JNIEnv *env, jobject, jstring asrPath, jstring vadPath, jstring lang) {
    std::lock_guard<std::mutex> lock(g_mutex);
    std::string want = "fa";
    if (lang) {
        const char *l = env->GetStringUTFChars(lang, nullptr);
        if (l) { want = l; env->ReleaseStringUTFChars(lang, l); }
        else env->ExceptionClear();
    }
    if (g_models && g_lang == want) return toJString(env, "");
    if (!asrPath || !vadPath) return toJString(env, "model path missing");
    // Switching language: only one model in RAM at a time. Free the old
    // session/model before loading the new one (never mid-recording: the
    // Java side only calls this while idle, on the single native thread).
    if (g_session) { tinyasr_session_free(g_session); g_session = nullptr; }
    if (g_models) { tinyasr_free(g_models); g_models = nullptr; g_lang.clear(); }
    const char *asr = env->GetStringUTFChars(asrPath, nullptr);
    if (!asr) { env->ExceptionClear(); return toJString(env, "model path unreadable"); }
    const char *vad = env->GetStringUTFChars(vadPath, nullptr);
    if (!vad) {
        env->ExceptionClear();
        env->ReleaseStringUTFChars(asrPath, asr);
        return toJString(env, "vad path unreadable");
    }
    char err[512] = {0};
    g_models = tinyasr_load_file(asr, vad, err, sizeof err);
    env->ReleaseStringUTFChars(asrPath, asr);
    env->ReleaseStringUTFChars(vadPath, vad);
    if (!g_models) return toJString(env, err[0] ? err : "tinyasr_load_file failed");
    g_lang = want;
    tinyasr_set_threads(g_models, 2);
    return toJString(env, "");
}

JNIEXPORT jstring JNICALL
Java_com_avan_tinyasrfa_AsrEngine_nativeStart(JNIEnv *env, jobject, jstring lang) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_models) return toJString(env, "model not loaded");
    std::string want = g_lang.empty() ? "fa" : g_lang;
    if (lang) {
        const char *l = env->GetStringUTFChars(lang, nullptr);
        if (l) { want = l; env->ReleaseStringUTFChars(lang, l); }
        else env->ExceptionClear();
    }
    if (g_session) { tinyasr_session_free(g_session); g_session = nullptr; }
    char err[512] = {0};
    g_session = tinyasr_session_new(g_models, want.c_str(), nullptr, 0, 0, err, sizeof err);
    if (!g_session) return toJString(env, err[0] ? err : "tinyasr_session_new failed");
    return toJString(env, "");
}

// Feed 16 kHz mono float PCM; returns the JSON events array (may be "[]").
JNIEXPORT jstring JNICALL
Java_com_avan_tinyasrfa_AsrEngine_nativePush(JNIEnv *env, jobject, jfloatArray pcm) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session || !pcm) return toJString(env, "[]");
    jsize n = env->GetArrayLength(pcm);
    if (n <= 0) return toJString(env, "[]");
    std::vector<float> buf(static_cast<size_t>(n));
    env->GetFloatArrayRegion(pcm, 0, n, buf.data());
    if (env->ExceptionCheck()) { env->ExceptionClear(); return toJString(env, "[]"); }
    const char *json = tinyasr_session_push(g_session, buf.data(), (size_t)n);
    return toJString(env, json ? json : "[]");
}

JNIEXPORT jstring JNICALL
Java_com_avan_tinyasrfa_AsrEngine_nativeFinish(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_session) return toJString(env, "[]");
    const char *json = tinyasr_session_finish(g_session);
    std::string out = json ? json : "[]";
    tinyasr_session_free(g_session);
    g_session = nullptr;
    return toJString(env, out.c_str());
}

} // extern "C"
