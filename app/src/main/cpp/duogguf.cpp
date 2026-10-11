// Eta Duo · GGUF 本地推理引擎 JNI shim (libduogguf)
// 基于 llama.cpp C API 实现端侧 GGUF 推理，供 io.github.mangi.eta.duo.DuoLocalEngine 调用。
#include <jni.h>
#include <string>
#include <vector>
#include <cstring>
#include <android/log.h>
#include "llama.h"

#define LOG_TAG "duogguf"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static constexpr int N_BATCH = 512;

static llama_model       * g_model   = nullptr;
static llama_context     * g_ctx      = nullptr;
static llama_sampler     * g_sampler  = nullptr;
static const llama_vocab * g_vocab    = nullptr;
static llama_batch         g_batch    = {0};

static std::string        g_system;          // 累积的系统提示词
static std::vector<llama_token> g_prompt;    // 预填充 token 序列
static int                 g_n_cur     = 0;   // 下一个 token 的位置
static int                 g_n_predict = 0;   // 剩余待生成 token 数
static bool                g_prefilled = false;
static float               g_temp      = 0.8f; // 采样温度（可由 setParams 调整）
static float               g_top_p     = 0.9f; // Top-P（可由 setParams 调整）

static int tokenize_text(const char * text, std::vector<llama_token> & out) {
    if (!g_vocab) return -1;
    const int32_t len = (int32_t) strlen(text);
    int cap = (len + 8) * 2;
    out.resize((size_t) cap);
    int n = llama_tokenize(g_vocab, text, len, out.data(), cap, true, false);
    if (n < 0) {
        cap = -n + 8;
        out.resize((size_t) cap);
        n = llama_tokenize(g_vocab, text, len, out.data(), cap, true, false);
        if (n < 0) return -1;
    }
    out.resize((size_t) n);
    return n;
}

// llama.cpp 要求加载模型前先初始化后端（llama_backend_init 内部会 ggml_backend_load_all）。
// 历史 bug：上层两条加载路径（对话页本地推理 / 本地推理页）都只 System.loadLibrary，
// 从未调用 LlamaJni.init()→llama_backend_init()，导致 ggml 后端从未就绪，
// llama_model_load_from_file 返回 null，所有 GGUF 模型 load 必失败
// （表现为「模型加载失败 / Runtime 运行失败」）。此处幂等保证：load 前必初始化，且不依赖上层是否先调 init。
static bool g_backend_inited = false;
static void ensureBackend() {
    if (!g_backend_inited) {
        llama_backend_init();
        g_backend_inited = true;
        LOGI("ggml backend initialized");
    }
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_init(JNIEnv *, jobject, jstring) {
    ensureBackend();
    LOGI("init ok");
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_load(JNIEnv *env, jobject, jstring jmodel_path) {
    ensureBackend();
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    const char * path = env->GetStringUTFChars(jmodel_path, nullptr);
    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jmodel_path, path);
    if (!g_model) { LOGE("model load failed"); return -1; }
    g_vocab = llama_model_get_vocab(g_model);
    LOGI("model loaded");
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_prepare(JNIEnv *, jobject) {
    if (!g_model) { LOGE("prepare: no model"); return -1; }
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx    = 4096;
    cparams.n_batch  = N_BATCH;
    cparams.n_ubatch = N_BATCH;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) { LOGE("context init failed"); return -1; }

    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    g_sampler = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(g_sampler, llama_sampler_init_temp(g_temp));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_p(g_top_p, 1));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_penalties(llama_vocab_n_tokens(g_vocab), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_dist(1234u));

    g_batch = llama_batch_init(N_BATCH, 0, 1);
    g_prompt.clear();
    g_n_cur = 0;
    g_n_predict = 0;
    g_prefilled = false;
    LOGI("prepare ok");
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_systemInfo(JNIEnv *env, jobject) {
    std::string info = "llama.cpp GGUF engine (CPU, aarch64)";
    return env->NewStringUTF(info.c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_processSystemPrompt(JNIEnv *env, jobject, jstring jsp) {
    if (jsp) {
        const char * p = env->GetStringUTFChars(jsp, nullptr);
        g_system = (p ? p : "");
        env->ReleaseStringUTFChars(jsp, p);
    } else {
        g_system.clear();
    }
    return 0;
}

extern "C"
JNIEXPORT void JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_setParams(JNIEnv *, jobject, jfloat temp, jfloat topP) {
    if (temp > 0.0f) g_temp = temp;
    if (topP > 0.0f) g_top_p = topP;
    LOGI("setParams temp=%.2f topP=%.2f", g_temp, g_top_p);
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_processUserPrompt(JNIEnv *env, jobject, jstring jup, jint predict) {
    if (!g_ctx || !g_vocab) { LOGE("processUserPrompt: not prepared"); return -1; }
    const char * up = env->GetStringUTFChars(jup, nullptr);
    std::string text = (up ? up : "");
    env->ReleaseStringUTFChars(jup, up);

    if (!g_system.empty()) text = g_system + "\n" + text;

    std::vector<llama_token> toks;
    int n = tokenize_text(text.c_str(), toks);
    if (n <= 0) { LOGE("tokenize failed"); return -1; }
    g_prompt = std::move(toks);
    const int n_prompt = (int) g_prompt.size();

    int pos = 0;
    while (pos < n_prompt) {
        int take = n_prompt - pos;
        if (take > N_BATCH) take = N_BATCH;
        g_batch.n_tokens = take;
        for (int i = 0; i < take; i++) {
            g_batch.token[i]     = g_prompt[(size_t)(pos + i)];
            g_batch.pos[i]       = pos + i;
            g_batch.n_seq_id[i]  = 1;
            g_batch.seq_id[i][0] = 0;
            g_batch.logits[i]    = ((pos + i) == n_prompt - 1) ? 1 : 0;
        }
        int rc = llama_decode(g_ctx, g_batch);
        if (rc != 0) { LOGE("prefill decode rc=%d", rc); return -1; }
        pos += take;
    }
    g_n_cur = n_prompt;
    g_n_predict = predict;
    g_prefilled = true;
    LOGI("prefill done n_prompt=%d predict=%d", n_prompt, predict);
    return n_prompt;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_generateNextToken(JNIEnv *env, jobject) {
    if (!g_prefilled || !g_ctx || !g_sampler || !g_vocab) return nullptr;
    if (g_n_predict <= 0) return nullptr;

    llama_token id = llama_sampler_sample(g_sampler, g_ctx, -1);
    llama_sampler_accept(g_sampler, id);

    llama_token eos = llama_vocab_eos(g_vocab);
    if (id == eos) {
        g_n_predict = 0;
        return nullptr;
    }

    std::string piece;
    char buf[1024];
    int n = llama_token_to_piece(g_vocab, id, buf, (int32_t) sizeof(buf), 0, false);
    if (n < 0) {
        int need = -n + 1;
        std::vector<char> big((size_t) need);
        n = llama_token_to_piece(g_vocab, id, big.data(), need, 0, false);
        if (n > 0) piece.assign(big.data(), (size_t) n);
    } else if (n > 0) {
        piece.assign(buf, (size_t) n);
    }

    g_batch.n_tokens   = 1;
    g_batch.token[0]   = id;
    g_batch.pos[0]     = g_n_cur++;
    g_batch.n_seq_id[0]= 1;
    g_batch.seq_id[0][0] = 0;
    g_batch.logits[0]  = 1;
    int rc = llama_decode(g_ctx, g_batch);
    if (rc != 0) { LOGE("gen decode rc=%d", rc); g_n_predict = 0; return nullptr; }

    g_n_predict--;
    return env->NewStringUTF(piece.c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_unload(JNIEnv *, jobject) {
    if (g_batch.token) { llama_batch_free(g_batch); g_batch = {0}; }
    if (g_sampler) { llama_sampler_free(g_sampler); g_sampler = nullptr; }
    if (g_ctx)     { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model)   { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
    g_prompt.clear();
    g_system.clear();
    g_prefilled = false;
    LOGI("unloaded");
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_shutdown(JNIEnv *env, jobject thiz) {
    Java_io_github_mangi_eta_duo_LlamaJni_unload(env, thiz);
    LOGI("shutdown ok");
    return 0;
}
