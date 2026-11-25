// Eta Duo · GGUF 本地推理引擎 JNI shim (libduogguf) · v2 深度优化版
// 基于 llama.cpp C API 实现端侧 GGUF 推理，供 io.github.mangi.eta.duo.DuoLocalEngine 调用。
//
// v2 关键修复（针对「能回复但回复完全无逻辑乱码」）：
//  1. 对话模板：所有用户/系统消息经 llama_chat_apply_template 按模型自带 Jinja 模板渲染
//     （Qwen→ChatML、DeepSeek→DeepSeek 模板、Kimi/GPT-oss→各自模板），
//     替代旧版「system+"\n"+user 裸拼接」——那是回复无逻辑的首要根因：
//     指令模型看不到角色边界，只会做续写而不是回答。
//  2. UTF-8 跨 token 重组：中文常被 BPE 切在多字节序列中间，旧版把半个汉字当独立
//     UTF-8 字符串交给 JNI（NewStringUTF 非法序列→替换符），表现为乱码。
//     v2 在 native 侧维护 pending 缓冲，只放出完整 UTF-8 序列。
//  3. 停止判定改用 llama_vocab_is_eog：覆盖 <|im_end|>/<|eot_id|>/<|endoftext|> 等
//     各系列真实结束符，杜绝「答完继续自言自语」。
//  4. 多轮对话：维护真实消息历史并整体重渲染模板（自动裁剪最旧轮次防上下文溢出），
//     替代旧版把历史硬塞进 system 的做法。
//  5. 按模型家族自动套用推荐采样参数（Qwen2.5 temp0.7/top_p0.8、Qwen3/R1 temp0.6/0.95、
//     GPT-oss temp1.0 等），用户显式 setParams 时以用户为准。
#include <jni.h>
#include <string>
#include <vector>
#include <cstring>
#include <cstdlib>
#include <ctime>
#include <android/log.h>
#include "llama.h"

#define LOG_TAG "duogguf"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static constexpr int N_BATCH = 512;
static constexpr int N_CTX   = 4096;

static llama_model       * g_model   = nullptr;
static llama_context     * g_ctx      = nullptr;
static llama_sampler     * g_sampler  = nullptr;
static const llama_vocab * g_vocab    = nullptr;
static llama_batch         g_batch    = {0};

static std::string        g_system;            // 当前系统提示词
struct ChatTurn { std::string role; std::string content; };
static std::vector<ChatTurn> g_history;        // 多轮历史（不含 system/本轮 user）
static int                 g_n_cur     = 0;
static int                 g_n_predict = 0;
static bool                g_prefilled = false;
static std::string         g_utf8_pending;      // 跨 token UTF-8 尾巴缓冲

static float g_temp  = -1.0f;                  // 用户显式温度；-1=未设置（用家族推荐）
static float g_top_p = -1.0f;                  // 用户显式 top-p
static float g_eff_temp  = 0.7f;               // 实际生效参数
static float g_eff_top_p = 0.9f;
static float g_eff_penalty = 1.05f;
static std::string g_family = "generic";       // deepseek/qwen/kimi/gpt/generic

static bool g_backend_inited = false;
static void ensureBackend() {
    if (!g_backend_inited) {
        llama_backend_init();
        g_backend_inited = true;
        LOGI("ggml backend initialized");
    }
}

// ── 家族识别与推荐采样参数 ────────────────────────────────────────────────────
// 四大系列（DeepSeek / GPT / Qwen / Kimi）各家的官方推荐采样口径不同，
// 错误采样（如 Qwen 用 temp1.0）会显著加剧胡言乱语，加载时按 general.name 识别。
static void detectFamilyAndDefaults() {
    g_family = "generic";
    g_eff_temp = 0.7f; g_eff_top_p = 0.9f; g_eff_penalty = 1.05f;
    if (!g_model) return;
    char buf[256] = {0};
    if (llama_model_meta_val_str(g_model, "general.name", buf, sizeof(buf)) <= 0) return;
    std::string name = buf;
    for (char & c : name) c = (char) tolower((unsigned char) c);
    auto has = [&](const char * s) { return name.find(s) != std::string::npos; };
    if (has("deepseek")) {
        g_family = "deepseek";
        // DeepSeek-R1 / Distill 官方推荐 temp0.5-0.7、top_p0.95
        g_eff_temp = 0.6f; g_eff_top_p = 0.95f; g_eff_penalty = 1.0f;
    } else if (has("qwen") || has("qwq")) {
        g_family = "qwen";
        if (has("qwen3") || has("qwq")) {
            // Qwen3 思考模式：temp0.6 top_p0.95 top_k20
            g_eff_temp = 0.6f; g_eff_top_p = 0.95f;
        } else {
            // Qwen2.5 官方：temp0.7 top_p0.8 repetition1.05
            g_eff_temp = 0.7f; g_eff_top_p = 0.8f;
        }
        g_eff_penalty = 1.05f;
    } else if (has("kimi") || has("moonshot")) {
        g_family = "kimi";
        g_eff_temp = 0.6f; g_eff_top_p = 0.95f; g_eff_penalty = 1.0f;
    } else if (has("gpt") || has("openai")) {
        g_family = "gpt";
        // gpt-oss 官方推荐 temp1.0 top_p1.0
        g_eff_temp = 1.0f; g_eff_top_p = 1.0f; g_eff_penalty = 1.0f;
    }
    LOGI("family=%s (%s) rec temp=%.2f top_p=%.2f", g_family.c_str(), name.c_str(), g_eff_temp, g_eff_top_p);
}

// ── 分词 ─────────────────────────────────────────────────────────────────────
static int tokenize_text(const char * text, std::vector<llama_token> & out, bool parse_special) {
    if (!g_vocab) return -1;
    const int32_t len = (int32_t) strlen(text);
    int cap = (len + 8) * 2;
    out.resize((size_t) cap);
    int n = llama_tokenize(g_vocab, text, len, out.data(), cap, false, parse_special);
    if (n < 0) {
        cap = -n + 8;
        out.resize((size_t) cap);
        n = llama_tokenize(g_vocab, text, len, out.data(), cap, false, parse_special);
        if (n < 0) return -1;
    }
    out.resize((size_t) n);
    return n;
}

// ── 对话模板渲染 ─────────────────────────────────────────────────────────────
// 把 system + history + 本轮 user 渲染成模型自带的对话格式；add_ass=true 确保以
// 助手开场标记收尾，模型从正确位置开始作答。
static std::string renderChat(const std::string & user) {
    std::vector<llama_chat_message> msgs;
    if (!g_system.empty()) msgs.push_back({ "system", g_system.c_str() });
    for (auto & t : g_history) msgs.push_back({ t.role.c_str(), t.content.c_str() });
    if (!user.empty()) msgs.push_back({ "user", user.c_str() });

    const char * tmpl = llama_model_chat_template(g_model, nullptr);
    if (!tmpl || !*tmpl) {
        // 模板缺失兜底：ChatML（Qwen 系完全一致，其他系列至少给出明确角色边界）
        std::string s;
        if (!g_system.empty()) s += "<|im_start|>system\n" + g_system + "<|im_end|>\n";
        for (auto & t : g_history) s += "<|im_start|>" + t.role + "\n" + t.content + "<|im_end|>\n";
        if (!user.empty()) s += "<|im_start|>user\n" + user + "<|im_end|>\n";
        s += "<|im_start|>assistant\n";
        return s;
    }
    // 预估缓冲：所有消息字符数的 2 倍（官方建议）+ 余量
    size_t total = 64;
    for (auto & m : msgs) total += strlen(m.role) + strlen(m.content) + 32;
    std::vector<char> buf(total * 2 + 1024);
    int32_t rc = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, buf.data(), (int32_t) buf.size());
    if (rc < 0) {
        LOGE("apply_template rc=%d, fallback ChatML", rc);
        std::string s;
        if (!g_system.empty()) s += "<|im_start|>system\n" + g_system + "<|im_end|>\n";
        for (auto & t : g_history) s += "<|im_start|>" + t.role + "\n" + t.content + "<|im_end|>\n";
        if (!user.empty()) s += "<|im_start|>user\n" + user + "<|im_end|>\n";
        s += "<|im_start|>assistant\n";
        return s;
    }
    return std::string(buf.data());
}

// 历史过长时丢最旧轮次，保证 prompt + 预留生成空间不超过上下文
static void trimHistoryToFit(const std::string & user, int predict) {
    if (!g_vocab) return;
    const int budget = N_CTX - predict - 64;
    if (budget <= 0) return;
    for (int guard = 0; guard < 32; guard++) {
        std::string rendered = renderChat(user);
        std::vector<llama_token> toks;
        int n = tokenize_text(rendered.c_str(), toks, true);
        if (n <= budget || g_history.size() < 2) break;
        g_history.erase(g_history.begin(), g_history.begin() + 2); // 按轮次（user+assistant）删
    }
}

// ── 预填充 ───────────────────────────────────────────────────────────────────
static int prefill(const std::string & user, int predict) {
    if (!g_ctx || !g_vocab) { LOGE("prefill: not prepared"); return -1; }
    trimHistoryToFit(user, predict);
    std::string rendered = renderChat(user);
    std::vector<llama_token> toks;
    int n = tokenize_text(rendered.c_str(), toks, true);
    if (n <= 0) { LOGE("tokenize rendered chat failed"); return -1; }
    // 模型需要 BOS 而模板没带时补一个（模板已含则不重复加）
    if (llama_vocab_get_add_bos(g_vocab) &&
        (toks.empty() || toks.front() != llama_vocab_bos(g_vocab))) {
        toks.insert(toks.begin(), llama_vocab_bos(g_vocab));
    }
    const int n_prompt = (int) toks.size();
    int pos = 0;
    while (pos < n_prompt) {
        int take = n_prompt - pos;
        if (take > N_BATCH) take = N_BATCH;
        g_batch.n_tokens = take;
        for (int i = 0; i < take; i++) {
            g_batch.token[i]     = toks[(size_t)(pos + i)];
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
    g_utf8_pending.clear();
    LOGI("prefill done n_prompt=%d predict=%d family=%s temp=%.2f top_p=%.2f",
         n_prompt, predict, g_family.c_str(), g_eff_temp, g_eff_top_p);
    return n_prompt;
}

// ── UTF-8 安全放出 ───────────────────────────────────────────────────────────
// 只放出完整 UTF-8 序列；半个多字节字符留在 pending 等下一 token 拼齐。
static std::string drainUtf8(const std::string & bytes) {
    std::string all = g_utf8_pending + bytes;
    g_utf8_pending.clear();
    std::string out;
    size_t i = 0;
    while (i < all.size()) {
        unsigned char c = (unsigned char) all[i];
        size_t need = 1;
        if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        else if ((c & 0x80) != 0) { i += 1; continue; } // 非法首字节，跳过重同步
        if (i + need > all.size()) break;               // 不完整尾巴 → 留到下一轮
        bool ok = true;
        for (size_t k = 1; k < need; k++) {
            if (((unsigned char) all[i + k] & 0xC0) != 0x80) { ok = false; break; }
        }
        if (!ok) { i += 1; continue; }
        out.append(all, i, need);
        i += need;
    }
    // 防御：pending 异常增长（坏模型流）时截断，避免内存堆积
    if (g_utf8_pending.size() > 64) g_utf8_pending.clear();
    g_utf8_pending.assign(all, i, all.size() - i);
    if (g_utf8_pending.size() > 64) g_utf8_pending.clear();
    return out;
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
    g_temp = -1.0f; g_top_p = -1.0f;   // 每次换模型重置用户覆盖，家族推荐生效
    detectFamilyAndDefaults();
    LOGI("model loaded");
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_familyInfo(JNIEnv *env, jobject) {
    std::string info = g_family;
    return env->NewStringUTF(info.c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_prepare(JNIEnv *, jobject) {
    if (!g_model) { LOGE("prepare: no model"); return -1; }
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx    = N_CTX;
    cparams.n_batch  = N_BATCH;
    cparams.n_ubatch = N_BATCH;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) { LOGE("context init failed"); return -1; }

    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    g_sampler = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(g_sampler, llama_sampler_init_temp(g_eff_temp));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_p(g_eff_top_p, 1));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_min_p(0.05f, 1));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_penalties(
        llama_vocab_n_tokens(g_vocab), 64, g_eff_penalty, 0.0f, 0.0f));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_dist((uint32_t) time(nullptr)));

    g_batch = llama_batch_init(N_BATCH, 0, 1);
    g_n_cur = 0;
    g_n_predict = 0;
    g_prefilled = false;
    g_utf8_pending.clear();
    LOGI("prepare ok (temp=%.2f top_p=%.2f penalty=%.2f)", g_eff_temp, g_eff_top_p, g_eff_penalty);
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_systemInfo(JNIEnv *env, jobject) {
    std::string info = "llama.cpp GGUF engine (CPU) · chat-template aware";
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
    if (temp > 0.0f) { g_temp = temp; g_eff_temp = temp; }
    if (topP > 0.0f) { g_top_p = topP; g_eff_top_p = topP; }
    LOGI("setParams temp=%.2f topP=%.2f", g_eff_temp, g_eff_top_p);
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_resetConversation(JNIEnv *, jobject) {
    g_history.clear();
    g_prefilled = false;
    g_n_predict = 0;
    g_utf8_pending.clear();
    LOGI("conversation reset");
    return 0;
}

// 多轮对话入口：historyBlob 格式 "role\u0001content\u0002role\u0001content\u0002…"（Kotlin 侧序列化）
extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_processConversation(
        JNIEnv *env, jobject, jstring jhistory, jstring jup, jint predict) {
    g_history.clear();
    if (jhistory) {
        const char * h = env->GetStringUTFChars(jhistory, nullptr);
        std::string blob = (h ? h : "");
        env->ReleaseStringUTFChars(jhistory, h);
        size_t pos = 0;
        while (pos < blob.size()) {
            size_t sep = blob.find('\x02', pos);
            if (sep == std::string::npos) sep = blob.size();
            std::string turn = blob.substr(pos, sep - pos);
            size_t mid = turn.find('\x01');
            if (mid != std::string::npos) {
                ChatTurn t;
                t.role = turn.substr(0, mid);
                t.content = turn.substr(mid + 1);
                if (!t.content.empty()) g_history.push_back(std::move(t));
            }
            pos = sep + 1;
        }
    }
    LOGI("history turns=%zu", g_history.size());
    const char * up = env->GetStringUTFChars(jup, nullptr);
    std::string user = (up ? up : "");
    env->ReleaseStringUTFChars(jup, up);
    return prefill(user, predict);
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_processUserPrompt(JNIEnv *env, jobject, jstring jup, jint predict) {
    if (!g_ctx || !g_vocab) { LOGE("processUserPrompt: not prepared"); return -1; }
    const char * up = env->GetStringUTFChars(jup, nullptr);
    std::string user = (up ? up : "");
    env->ReleaseStringUTFChars(jup, up);
    return prefill(user, predict);
}

extern "C"
JNIEXPORT jstring JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_generateNextToken(JNIEnv *env, jobject) {
    if (!g_prefilled || !g_ctx || !g_sampler || !g_vocab) return nullptr;
    if (g_n_predict <= 0) return nullptr;

    llama_token id = llama_sampler_sample(g_sampler, g_ctx, -1);
    llama_sampler_accept(g_sampler, id);

    // EOG 统一判定：覆盖各系列真实结束符（<|im_end|>/<|eot_id|>/<｜end▁of▁sentence｜> 等）
    if (llama_vocab_is_eog(g_vocab, id)) {
        g_n_predict = 0;
        // 收尾：把残留的完整 UTF-8 尾巴放出去（若有）
        if (!g_utf8_pending.empty()) {
            std::string tail = g_utf8_pending;
            g_utf8_pending.clear();
            return env->NewStringUTF(tail.c_str());
        }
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
    // UTF-8 安全放出：完整序列立即返回，半个字符留在 pending
    std::string safe = drainUtf8(piece);
    if (safe.empty() && g_n_predict > 0) {
        // 本 token 只是半个汉字：返回空串让上层继续拉下一个 token
        return env->NewStringUTF("");
    }
    return env->NewStringUTF(safe.c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_io_github_mangi_eta_duo_LlamaJni_unload(JNIEnv *, jobject) {
    if (g_batch.token) { llama_batch_free(g_batch); g_batch = {0}; }
    if (g_sampler) { llama_sampler_free(g_sampler); g_sampler = nullptr; }
    if (g_ctx)     { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model)   { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
    g_history.clear();
    g_system.clear();
    g_utf8_pending.clear();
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
