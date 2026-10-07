// Eta Duo · safetensors 本地推理引擎 JNI shim (libsafetensors)
// 自研 Llama 前向引擎（safetensors_engine.h）直读 .safetensors，端上免转换即跑。
// 与 libduogguf（GGUF/llama.cpp）并列的独立原生库，由 io.github.mangi.eta.duo.SafetensorsJni 调用。
#include <jni.h>
#include <string>
#include <vector>
#include <algorithm>
#include <android/log.h>
#include "safetensors_engine.h"

#define LOG_TAG "safetensors"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// 全局单一引擎实例（与端上「同一时刻一个本地模型」语义一致）。
static duo::SafetensorsEngine g_engine;

// 流式生成状态
static std::vector<int64_t> g_prompt;
static std::vector<float>   g_hidden;   // 上一步的 ln_f 后 hidden（用于算 logits）
static int                  g_pos = 0;  // 下一个待填入 KV cache 的位置
static int                  g_predictRemaining = 0;
static int                  g_emitId = -1;  // 下一个待吐出的 token id（由前一步 logits 的 argmax 得到）
static bool                 g_done = false;
static float                g_temp = 0.0f;  // 0 表示贪心；当前引擎仅实现贪心（与数值验证一致）
static float                g_topP = 0.0f;

static int argmaxId(const std::vector<float>& v) {
    int best = 0;
    float b = -1e30f;
    for (int i = 0; i < (int)v.size(); i++) if (v[i] > b) { b = v[i]; best = i; }
    return best;
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_load(JNIEnv *env, jobject, jstring jmodel_path) {
    if (!jmodel_path) { LOGE("load: null path"); return -1; }
    const char * path = env->GetStringUTFChars(jmodel_path, nullptr);
    bool ok = g_engine.load(path, "");
    env->ReleaseStringUTFChars(jmodel_path, path);
    if (!ok || !g_engine.valid()) { LOGE("safetensors load failed: %s", g_engine.lastError().c_str()); return -1; }
    LOGI("safetensors loaded: vocab=%d layers=%d heads=%d kv=%d",
         g_engine.config().vocab_size, g_engine.config().num_hidden_layers,
         g_engine.config().num_attention_heads, g_engine.config().num_key_value_heads);
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_prepare(JNIEnv *, jobject) {
    g_engine.resetCache();
    g_prompt.clear();
    g_hidden.clear();
    g_pos = 0;
    g_predictRemaining = 0;
    g_emitId = -1;
    g_done = false;
    LOGI("prepare ok");
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_systemInfo(JNIEnv *env, jobject) {
    std::string info = "safetensors Llama engine (CPU, aarch64, self-hosted forward)";
    return env->NewStringUTF(info.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_setParams(JNIEnv *, jobject, jfloat temp, jfloat topP) {
    if (temp >= 0.0f) g_temp = temp;
    if (topP >= 0.0f) g_topP = topP;
    LOGI("setParams temp=%.2f topP=%.2f (greedy decode)", g_temp, g_topP);
}

// 预填充：把 tokenIds 逐一前向，记录末位 hidden，算出首个待吐 token。
extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_processUserPromptTokens(JNIEnv *env, jobject,
                                                                     jintArray jtoken_ids, jint predictLength) {
    if (!g_engine.valid()) { LOGE("processUserPromptTokens: engine not loaded"); return -1; }
    if (!jtoken_ids) { LOGE("processUserPromptTokens: null tokens"); return -1; }
    jsize n = env->GetArrayLength(jtoken_ids);
    if (n <= 0) { LOGE("processUserPromptTokens: empty tokens"); return -1; }
    jint * buf = env->GetIntArrayElements(jtoken_ids, nullptr);
    g_engine.resetCache();
    g_prompt.assign((size_t)n, 0);
    for (jsize i = 0; i < n; i++) g_prompt[(size_t)i] = (int64_t) buf[i];
    env->ReleaseIntArrayElements(jtoken_ids, buf, JNI_ABORT);

    g_hidden.clear();
    for (size_t i = 0; i < g_prompt.size(); i++) g_hidden = g_engine.forward(g_prompt[i], (int)i);
    if (g_hidden.empty()) { LOGE("prefill produced no hidden"); return -1; }

    std::vector<float> logits = g_engine.logitsFromHidden(g_hidden);
    g_emitId = argmaxId(logits);
    g_pos = (int) g_prompt.size();
    g_predictRemaining = (int) predictLength;
    g_done = false;
    LOGI("prefill done n=%zu predict=%d firstEmit=%d", g_prompt.size(), predictLength, g_emitId);
    return 0;
}

// 流式吐 token：返回待吐 token id；结束返回 -1（由 Kotlin 侧比对 eosId 判定结束）。
extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_generateNextTokenId(JNIEnv *, jobject) {
    if (g_done || g_predictRemaining <= 0) return -1;
    if (g_emitId < 0) { g_done = true; return -1; }
    int emit = g_emitId;
    // 把 emit 前向到下一位置，为后续 token 准备 hidden 与 KV cache。
    g_hidden = g_engine.forward((int64_t) emit, g_pos);
    g_pos++;
    g_predictRemaining--;
    std::vector<float> logits = g_engine.logitsFromHidden(g_hidden);
    g_emitId = argmaxId(logits);
    return emit;
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_unload(JNIEnv *, jobject) {
    g_engine.resetCache();
    g_prompt.clear();
    g_hidden.clear();
    g_pos = 0;
    g_predictRemaining = 0;
    g_emitId = -1;
    g_done = false;
    LOGI("unloaded");
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_shutdown(JNIEnv *env, jobject thiz) {
    Java_io_github_mangi_eta_duo_SafetensorsJni_unload(env, thiz);
    LOGI("shutdown ok");
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_github_mangi_eta_duo_SafetensorsJni_lastError(JNIEnv *env, jobject) {
    return env->NewStringUTF(g_engine.lastError().c_str());
}
