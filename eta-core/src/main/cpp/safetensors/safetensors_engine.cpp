#include "safetensors_engine.h"
#include <cmath>
#include <cstring>
#include <cstdlib>
#include <dirent.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <fstream>
#include <sstream>
#include <algorithm>
#include <cctype>
#include <set>
#include "nlohmann/json.hpp"

#ifdef __ANDROID__
#include <android/log.h>
#define ST_LOG(...) __android_log_print(ANDROID_LOG_ERROR, "SafetensorsEngine", __VA_ARGS__)
#else
#define ST_LOG(...) do { fprintf(stderr, "SafetensorsEngine: "); fprintf(stderr, __VA_ARGS__); fprintf(stderr, "\n"); } while (0)
#endif

namespace duo {

static std::vector<float> matVec(const float* W, const float* x, int outDim, int inDim) {
    std::vector<float> y(outDim, 0.f);
    for (int o = 0; o < outDim; o++) {
        const float* wr = W + (size_t)o * inDim;
        float s = 0.f;
        for (int i = 0; i < inDim; i++) s += wr[i] * x[i];
        y[o] = s;
    }
    return y;
}

static float halfToFloat(uint16_t h) {
    uint32_t hb = h;
    uint32_t sign = (hb & 0x8000u) << 16;
    uint32_t exp = (hb & 0x7C00u) >> 10;
    uint32_t mant = (hb & 0x03FFu);
    uint32_t f;
    if (exp == 0) {
        if (mant == 0) { f = sign; }
        else {
            exp = 127 - 15;
            while (!(mant & 0x400u)) { mant <<= 1; exp--; }
            mant &= 0x3FFu;
            f = sign | (exp << 23) | (mant << 13);
        }
    } else if (exp == 0x1Fu) {
        f = sign | 0x7F800000u | (mant << 13);
    } else {
        f = sign | ((exp + 127 - 15) << 23) | (mant << 13);
    }
    float out; std::memcpy(&out, &f, 4); return out;
}

static float bfloatToFloat(uint16_t h) {
    uint32_t f = (uint32_t)h << 16;
    float out; std::memcpy(&out, &f, 4); return out;
}

std::vector<float> SafetensorsEngine::rmsnorm(const float* x, const float* w, int n) const {
    float ss = 0.f;
    for (int i = 0; i < n; i++) ss += x[i] * x[i];
    float inv = 1.0f / std::sqrt(ss / n + cfg_.rms_norm_eps);
    std::vector<float> y(n);
    for (int i = 0; i < n; i++) y[i] = x[i] * inv * w[i];
    return y;
}

std::vector<float> SafetensorsEngine::layernorm(const float* x, const float* w, int n) const {
    float mean = 0.f;
    for (int i = 0; i < n; i++) mean += x[i];
    mean /= n;
    float var = 0.f;
    for (int i = 0; i < n; i++) { float d = x[i] - mean; var += d * d; }
    var /= n;
    float inv = 1.0f / std::sqrt(var + cfg_.rms_norm_eps);
    std::vector<float> y(n);
    for (int i = 0; i < n; i++) y[i] = (x[i] - mean) * inv * w[i];
    return y;
}

std::vector<float> SafetensorsEngine::norm(const float* x, const float* w, int n) const {
    return cfg_.normKind == 1 ? layernorm(x, w, n) : rmsnorm(x, w, n);
}

float SafetensorsEngine::gelu(float x) {
    // GPT-2 采用的 GELU 近似（tanh 形式）
    return 0.5f * x * (1.0f + std::tanh(0.7978845608f * (x + 0.044715f * x * x * x)));
}

void SafetensorsEngine::applyHeadRms(float* vec, int nHeads, int hd, const float* w) {
    if (w == nullptr || hd <= 0) return;
    for (int hh = 0; hh < nHeads; hh++) {
        float* base = vec + (size_t)hh * hd;
        float ss = 0.f;
        for (int i = 0; i < hd; i++) ss += base[i] * base[i];
        float inv = 1.0f / std::sqrt(ss / hd + 1e-6f);  // Gemma q/k norm eps≈1e-6
        for (int i = 0; i < hd; i++) base[i] = base[i] * inv * w[i];
    }
}

void SafetensorsEngine::rope(float* vec, int headDim, int pos) const {
    // 仅 Llama 系列使用（GPT-2 走习得位置嵌入，不调用本函数）
    std::vector<float> tmp(vec, vec + headDim);
    int half = headDim / 2;
    float theta = cfg_.rope_theta;
    for (int i = 0; i < headDim; i++) {
        int k = i % half;
        float angle = pos * std::pow(theta, -(2.0f * k) / headDim);
        float c = std::cos(angle), s = std::sin(angle);
        if (i < half) vec[i] = tmp[i] * c - tmp[i + half] * s;
        else vec[i] = tmp[i] * c + tmp[i - half] * s;
    }
}

static std::string readFile(const std::string& path) {
    int fd = open(path.c_str(), O_RDONLY);
    if (fd < 0) return "";
    std::string s;
    char buf[4096];
    ssize_t n;
    while ((n = read(fd, buf, sizeof(buf))) > 0) s.append(buf, (size_t)n);
    close(fd);
    return s;
}

// ── 分卷（model-XX-of-YY.safetensors）合并加载辅助 ──────────────
static std::string stDirOf(const std::string& path) {
    auto sl = path.find_last_of("/\\");
    return sl == std::string::npos ? "." : path.substr(0, sl + 1);
}
static std::string stBaseOf(const std::string& path) {
    auto sl = path.find_last_of("/\\");
    return sl == std::string::npos ? path : path.substr(sl + 1);
}
static bool stIsShardName(const std::string& base) {
    return base.rfind("model-", 0) == 0 && base.find("-of-") != std::string::npos &&
           base.find(".safetensors") != std::string::npos;
}
static int stSafeInt(const std::string& s) {
    if (s.empty()) return 0;
    int v = 0;
    for (char c : s) { if (c < '0' || c > '9') break; v = v * 10 + (c - '0'); }
    return v;
}
static int stShardIndex(const std::string& base) {
    // model-00003-of-00008.safetensors -> 3
    auto a = base.find('-');               // 跳过 "model"
    auto b = base.find("-of-");
    if (a == std::string::npos || b == std::string::npos) return 0;
    return stSafeInt(base.substr(a + 1, b - a - 1));
}
/** 列出同目录所有分卷并按卷号升序排序（HF 命名 model-NN-of-NN.safetensors） */
static std::vector<std::string> stFindSiblingShards(const std::string& modelPath) {
    std::string dir = stDirOf(modelPath);
    std::vector<std::string> out;
    DIR* d = opendir(dir.c_str());
    if (!d) return out;
    struct dirent* e;
    while ((e = readdir(d)) != nullptr) {
        std::string nm(e->d_name);
        if (stIsShardName(nm)) out.push_back(dir + nm);
    }
    closedir(d);
    std::sort(out.begin(), out.end(), [](const std::string& x, const std::string& y) {
        return stShardIndex(stBaseOf(x)) < stShardIndex(stBaseOf(y));
    });
    return out;
}

/** 由分卷文件名推导 HF 分卷索引文件命名：model-00004-of-00004.safetensors -> model.safetensors.index.json */
static std::string stIndexName(const std::string& base) {
    auto pos = base.find("-of-");
    if (pos == std::string::npos) return "";
    auto dash = base.find_last_of('-', pos - 1);
    if (dash == std::string::npos) return "";
    std::string stem = base.substr(0, dash);
    return stem + ".safetensors.index.json";
}

/** 读取 model.safetensors.index.json 的 weight_map，返回同目录「缺失」的分卷文件名（相对名）。 */
static std::vector<std::string> stMissingIndexShards(const std::string& dir, const std::string& indexName) {
    std::vector<std::string> missing;
    nlohmann::json idx = nlohmann::json::parse(readFile(dir + indexName), nullptr, false);
    if (idx.is_discarded() || !idx.contains("weight_map") || !idx["weight_map"].is_object()) return missing;
    std::set<std::string> allShards;
    for (auto& [_, fn] : idx["weight_map"].items()) {
        if (fn.is_string()) allShards.insert(fn.get<std::string>());
    }
    for (auto& fn : allShards) {
        std::ifstream pr(dir + fn);
        if (!pr.good()) missing.push_back(fn);
    }
    return missing;
}

/** 把一个 safetensors 分卷/单文件的全部张量拷贝进 [all]（按张量名合并，跨卷唯一） */
static bool stLoadShardTensors(const std::string& path,
                               std::unordered_map<std::string, std::vector<float>>& all,
                               std::string& err) {
    int fd = open(path.c_str(), O_RDONLY);
    if (fd < 0) { err = "打开文件失败（路径不存在或无权限）：" + path; return false; }
    struct stat st{};
    if (fstat(fd, &st) != 0) { close(fd); err = "获取文件信息失败：" + path; return false; }
    size_t fsize = (size_t)st.st_size;
    if (fsize < 8) { close(fd); err = "文件过小（损坏）：" + path; return false; }
    void* map = mmap(nullptr, fsize, PROT_READ, MAP_PRIVATE, fd, 0);
    if (map == MAP_FAILED) { close(fd); err = "mmap 失败（文件过大或不可读）：" + path; return false; }
    uint8_t* mb = (uint8_t*)map;
    uint64_t headerSize = *(uint64_t*)mb;
    if (headerSize + 8 > fsize) { munmap(map, fsize); close(fd); err = "文件头异常：" + path; return false; }
    std::string header((char*)(mb + 8), (size_t)headerSize);
    nlohmann::json meta = nlohmann::json::parse(header, nullptr, false);
    if (meta.is_discarded()) { munmap(map, fsize); close(fd); err = "safetensors 头解析失败（非标准格式）：" + path; return false; }
    size_t dataBase = 8 + (size_t)headerSize;
    for (auto& [name, info] : meta.items()) {
        if (name == "__metadata__") continue;
        if (!info.contains("dtype") || !info.contains("data_offsets")) continue;
        std::string dtype = info["dtype"].get<std::string>();
        auto off = info["data_offsets"].get<std::vector<uint64_t>>();
        auto shape = info["shape"].get<std::vector<int64_t>>();
        const uint8_t* td = mb + dataBase + off[0];
        size_t n = 1; for (int64_t s : shape) n *= (s > 0 ? (size_t)s : 1);
        std::vector<float> buf(n);
        if (dtype == "F32") { const float* p = (const float*)td; for (size_t i = 0; i < n; i++) buf[i] = p[i]; }
        else if (dtype == "F16") { const uint16_t* p = (const uint16_t*)td; for (size_t i = 0; i < n; i++) buf[i] = halfToFloat(p[i]); }
        else if (dtype == "BF16") { const uint16_t* p = (const uint16_t*)td; for (size_t i = 0; i < n; i++) buf[i] = bfloatToFloat(p[i]); }
        else { munmap(map, fsize); close(fd); err = "不支持的数值类型 dtype=" + dtype + "（仅支持 F32/F16/BF16）"; return false; }
        all[name] = std::move(buf);
    }
    munmap(map, fsize); close(fd);
    return true;
}

/** 取第一个命中的张量（多命名候选回退）。 */
static std::vector<float> findW(const std::unordered_map<std::string, std::vector<float>>& all,
                                const std::vector<std::string>& names) {
    for (auto& n : names) {
        auto it = all.find(n);
        if (it != all.end() && !it->second.empty()) return it->second;
    }
    return {};
}

static std::string toLower(const std::string& s) {
    std::string o; o.reserve(s.size());
    for (char c : s) o.push_back((char)std::tolower((unsigned char)c));
    return o;
}

/** 取某层（优先 0，其次 1）的权重（多前缀候选回退），用于无 config 时按形状推断。 */
static std::vector<float> findLayerW0(const std::unordered_map<std::string, std::vector<float>>& all,
                                      const std::vector<std::string>& prefixes,
                                      const std::vector<std::string>& rels) {
    for (int l = 0; l < 2; l++) {
        for (auto& pre : prefixes) {
            for (auto& r : rels) {
                std::string name = pre + std::to_string(l) + "." + r;
                auto x = all.find(name);
                if (x != all.end() && !x->second.empty()) return x->second;
            }
        }
    }
    return {};
}

/** 按张量名后缀匹配取首个命中的张量（用于无 config 时探测架构/特殊权重）。 */
static std::vector<float> findFirstBySuffix(const std::unordered_map<std::string, std::vector<float>>& all,
                                            const std::vector<std::string>& suffixes) {
    for (auto& [name, v] : all) {
        for (auto& s : suffixes) {
            if (name.size() >= s.size() && name.compare(name.size() - s.size(), s.size(), s) == 0 && !v.empty())
                return v;
        }
    }
    return {};
}

/**
 * 当模型同目录缺失 config.json 时，纯靠 safetensors 张量形状 + 命名约定推断 [LlamaConfig]。
 * 可推断：架构（Llama/GPT-2）、hidden_size、num_hidden_layers、vocab_size、注意力头（含 GQA）、
 * intermediate_size、GPT-2 位置嵌入长度。head_dim 由常见候选集合选举（最佳 effort，可能近似）。
 * 返回 false 且置 err 时表示无法推断（模型不完整或非标准因果-LM）。
 */
static bool inferConfigFromTensors(const std::unordered_map<std::string, std::vector<float>>& all,
                                   LlamaConfig& cfg, std::string& err) {
    const std::vector<std::string> prefixes = { "model.layers.", "transformer.h.", "h.", "gpt_neox.layers.", "layers." };

    bool hasWpe = !findFirstBySuffix(all, { "wpe.weight" }).empty();
    bool hasCattn = !findFirstBySuffix(all, { "c_attn.weight" }).empty();
    bool hasLn1 = !findFirstBySuffix(all, { "ln_1.weight" }).empty();
    bool isGpt2 = hasWpe || hasCattn || hasLn1;
    cfg.arch = isGpt2 ? 1 : 0;
    cfg.normKind = isGpt2 ? 1 : 0;
    cfg.mlpKind = isGpt2 ? 1 : 0;

    // hidden_size：取某层 norm 权重（[hidden]）；否则由 q_proj 行数开方近似
    auto normW = findFirstBySuffix(all, { "input_layernorm.weight", "ln_1.weight", "self_attention.input_layernorm.weight" });
    int hidden = (int)normW.size();
    if (hidden <= 0) {
        auto q = findLayerW0(all, prefixes, { "self_attn.q_proj.weight", "attn.q_proj.weight" });
        if (!q.empty()) hidden = (int)std::sqrt((double)q.size());
    }
    if (hidden <= 0) { err = "无法从张量推断 hidden_size（model.safetensors 可能不完整或非标准因果-LM）"; return false; }

    // 层数：逐层探测某层 norm 权重是否存在
    auto hasLayerNorm = [&](int l) -> bool {
        for (auto& pre : prefixes) {
            for (auto& r : { "input_layernorm.weight", "ln_1.weight", "self_attention.input_layernorm.weight" }) {
                std::string name = pre + std::to_string(l) + "." + r;
                auto x = all.find(name);
                if (x != all.end() && !x->second.empty()) return true;
            }
        }
        return false;
    };
    int layers = 0;
    for (int l = 0; l < 1024; l++) { if (hasLayerNorm(l)) layers = l + 1; else break; }
    if (layers == 0) { err = "无法从张量推断层数（model.safetensors 可能不完整或非标准因果-LM）"; return false; }

    auto embed = findW(all, { "model.embed_tokens.weight", "wte.weight", "tok_embeddings.weight",
                               "transformer.wte.weight", "model.token_embeddings.weight" });
    if (embed.empty()) { err = "缺少词嵌入权重，无法推断 vocab（疑似不完整模型）"; return false; }

    cfg.hidden_size = hidden;
    cfg.num_hidden_layers = layers;
    cfg.vocab_size = (int)(embed.size() / hidden);

    // 注意力头（含 GQA）：k_proj 行数 = nkv*head_dim
    auto k = findLayerW0(all, prefixes, { "self_attn.k_proj.weight", "attn.k_proj.weight", "attn.attention.k_proj.weight" });
    int kvHeadDim = hidden;  // 默认无 GQA（nkv==nh）
    if (!k.empty()) kvHeadDim = (int)(k.size() / hidden);

    int chosenHd = 0, nh = 0, nkv = 0;
    static const int cands[] = { 128, 192, 96, 256, 80, 64, 32, 16 };
    for (int hd : cands) {
        if (hidden % hd != 0) continue;
        int nhC = hidden / hd;
        int nkvC = isGpt2 ? nhC : (kvHeadDim % hd != 0 ? 0 : kvHeadDim / hd);
        if (nkvC < 1 || nhC < nkvC) continue;
        if (!isGpt2 && nhC % nkvC != 0) continue;
        chosenHd = hd; nh = nhC; nkv = nkvC; break;
    }
    if (chosenHd == 0) { chosenHd = hidden; nh = 1; nkv = 1; }  // 兜底：单头（尽力）
    cfg.head_dim = chosenHd;
    cfg.num_attention_heads = nh;
    cfg.num_key_value_heads = nkv;

    // intermediate_size：SwiGLU gate_proj 或 GPT-2 c_fc
    auto gate = findLayerW0(all, prefixes, { "mlp.gate_proj.weight" });
    auto cfc = findLayerW0(all, prefixes, { "mlp.c_fc.weight", "attn.c_fc.weight" });
    int inter = !gate.empty() ? (int)(gate.size() / hidden) : (!cfc.empty() ? (int)(cfc.size() / hidden) : 0);
    cfg.intermediate_size = inter > 0 ? inter : hidden * 4;

    if (isGpt2) {
        auto wpe = findW(all, { "wpe.weight", "transformer.wpe.weight" });
        if (!wpe.empty()) cfg.maxPosEmbed = (int)(wpe.size() / hidden);
    }
    cfg.rms_norm_eps = 1e-5f;
    cfg.rope_theta = 10000.0f;
    ST_LOG("按张量推断配置：arch=%s layers=%d heads=%d kv=%d hidden=%d vocab=%d head_dim=%d inter=%d",
           isGpt2 ? "GPT-2" : "Llama", layers, nh, nkv, hidden, cfg.vocab_size, chosenHd, cfg.intermediate_size);
    return true;
}


bool SafetensorsEngine::load(const std::string& modelPath, const std::string& configPath) {
    valid_ = false;
    lastError_.clear();
    layers_.clear(); kCache_.clear(); vCache_.clear(); cachePos_ = 0;
    wpe_.clear();

    // 分卷模型（HF 命名 model-XX-of-YY.safetensors）：扫描同目录全部分卷，逐卷 mmap 合并张量，
    // 端上免手动合并即加载；若同目录缺失兄弟分卷则报错提示。
    std::string base = stBaseOf(modelPath);
    std::vector<std::string> shardFiles;
    if (stIsShardName(base)) {
        shardFiles = stFindSiblingShards(modelPath);
        if (shardFiles.size() <= 1) {
            // 尽量给出缺失分卷清单：读取 model.safetensors.index.json（若存在）列出本地缺失的分卷文件
            std::string dir = stDirOf(modelPath);
            std::string idxName = stIndexName(base);
            std::string hint;
            if (!idxName.empty()) {
                auto missing = stMissingIndexShards(dir, idxName);
                if (!missing.empty()) {
                    hint = " 缺失分卷（来自 " + idxName + "）：" + missing[0];
                    for (size_t i = 1; i < missing.size(); i++) hint += "、" + missing[i];
                    hint += "。";
                }
            }
            lastError_ = "分卷模型（" + base + "）：未在同目录找到全部分卷（model-XX-of-YY.safetensors）。safetensors 端上直跑需「单个完整文件或同目录全部分卷」：请确认所有分卷已下载到同一目录后重试。" + hint;
            ST_LOG("分卷模型缺少兄弟分卷：%s", modelPath.c_str());
            return false;
        }
        ST_LOG("分卷模型：发现 %zu 个分卷，开始合并加载", shardFiles.size());
    } else {
        shardFiles = { modelPath };
    }

    std::unordered_map<std::string, std::vector<float>> all;
    for (auto& sp : shardFiles) {
        if (!stLoadShardTensors(sp, all, lastError_)) {
            ST_LOG("分卷加载失败：%s（%s）", sp.c_str(), lastError_.c_str());
            return false;
        }
    }

    // 解析 config.json：显式传入 > 同目录 config.json > model.json > 由模型名派生 xxx.json
    std::string cfgPath = configPath;
    if (cfgPath.empty() || cfgPath.find(".json") == std::string::npos) {
        std::string dir = ".";
        auto sl = modelPath.find_last_of("/\\");
        if (sl != std::string::npos) dir = modelPath.substr(0, sl + 1);
        std::string candidate = dir + "config.json";
        std::ifstream probe(candidate);
        if (probe.good()) cfgPath = candidate;
        else {
            std::vector<std::string> alts = { dir + "model.json" };
            std::string derived = modelPath;
            auto p = derived.find(".safetensors");
            if (p != std::string::npos) derived.replace(p, 12, ".json");  // ".safetensors" 长 12
            else derived = derived + ".json";
            alts.push_back(derived);
            cfgPath = dir + "config.json";
            for (auto& c : alts) {
                std::ifstream pr(c);
                if (pr.good()) { cfgPath = c; break; }
            }
        }
    }
    nlohmann::json cfgj = nlohmann::json::parse(readFile(cfgPath), nullptr, false);
    bool haveConfig = !cfgj.is_discarded();
    if (!haveConfig) {
        // config.json 缺失/损坏：改为按 safetensors 张量形状 + 命名约定推断配置，使无 config 的
        // safetensors 也能端上直跑（最佳 effort；head_dim 由常见候选选举，个别小众架构可能近似）。
        ST_LOG("config.json 缺失或解析失败（路径：%s），尝试按张量形状推断配置", cfgPath.c_str());
        if (!inferConfigFromTensors(all, cfg_, lastError_)) {
            ST_LOG("%s", lastError_.c_str()); return false;
        }
    } else {
    // ── 架构识别 ──
    std::string archStr;
    if (cfgj.contains("architectures") && cfgj["architectures"].is_array() && cfgj["architectures"].size() > 0) {
        archStr = cfgj["architectures"][0].get<std::string>();
    } else {
        archStr = cfgj.value("model_type", std::string());
    }
    std::string a = toLower(archStr);
    bool isGpt2 = a.find("gpt2") != std::string::npos || a.find("gpt-neo") != std::string::npos ||
                  a.find("gpt_neo") != std::string::npos || a.find("gptj") != std::string::npos ||
                  a.find("gpt_neox") != std::string::npos || a.find("gptneo") != std::string::npos ||
                  a.find("neox") != std::string::npos;
    cfg_.arch = isGpt2 ? 1 : 0;
    cfg_.normKind = isGpt2 ? 1 : 0;
    cfg_.mlpKind = isGpt2 ? 1 : 0;
    ST_LOG("架构识别：architectures=%s -> %s", archStr.c_str(), isGpt2 ? "GPT-2 系列" : "Llama 系列");

    cfg_.hidden_size = cfgj.value("hidden_size", 0);
    cfg_.num_hidden_layers = cfgj.value("num_hidden_layers", cfgj.value("n_layer", 0));
    cfg_.num_attention_heads = cfgj.value("num_attention_heads", 0);
    cfg_.num_key_value_heads = cfgj.value("num_key_value_heads", cfg_.num_attention_heads);
    // GPT-2 系列 norm eps 用 layer_norm_epsilon；Llama 用 rms_norm_eps
    cfg_.rms_norm_eps = cfgj.value("rms_norm_eps", 1e-5f);
    if (cfgj.contains("layer_norm_epsilon")) cfg_.rms_norm_eps = cfgj["layer_norm_epsilon"].get<float>();
    cfg_.rope_theta = cfgj.value("rope_theta", 10000.0f);
    cfg_.head_dim = cfg_.hidden_size / (cfg_.num_attention_heads > 0 ? cfg_.num_attention_heads : 1);
    if (cfgj.contains("head_dim")) cfg_.head_dim = cfgj["head_dim"].get<int>();
    cfg_.intermediate_size = cfgj.value("intermediate_size", 0);
    if (cfg_.intermediate_size == 0) {
        int nInner = cfgj.value("n_inner", 0);
        cfg_.intermediate_size = nInner > 0 ? nInner : cfg_.hidden_size * 4;
    }
    if (cfgj.contains("max_position_embeddings")) cfg_.maxPosEmbed = cfgj["max_position_embeddings"].get<int>();
    if (cfgj.contains("n_positions")) cfg_.maxPosEmbed = cfgj["n_positions"].get<int>();
    if (cfgj.contains("vocab_size")) cfg_.vocab_size = cfgj["vocab_size"].get<int>();
    }

    // ── 词嵌入 / 输出层 ──
    auto it = findW(all, { "model.embed_tokens.weight", "wte.weight", "tok_embeddings.weight",
                           "transformer.wte.weight", "model.token_embeddings.weight" });
    if (it.empty()) {
        lastError_ = "缺少词嵌入权重（model.embed_tokens.weight / wte.weight 等，疑似分卷/不完整模型）";
        ST_LOG("%s", lastError_.c_str()); return false;
    }
    size_t embedRows = it.size() / (size_t)cfg_.hidden_size;
    if (cfg_.vocab_size <= 0) cfg_.vocab_size = (int)embedRows;
    embed_ = std::move(it);

    if (cfg_.arch == 1) {  // GPT-2 习得位置嵌入
        wpe_ = findW(all, { "wpe.weight", "transformer.wpe.weight" });
        if (wpe_.empty()) ST_LOG("GPT-2 未找到 wpe.weight（将退化为无位置编码）");
    }

    ln_f_ = findW(all, { "model.norm.weight", "ln_f.weight", "transformer.ln_f.weight" });
    if (ln_f_.empty()) { lastError_ = "缺少最终 norm 权重（model.norm.weight / ln_f.weight 等）"; ST_LOG("%s", lastError_.c_str()); return false; }

    auto lh = findW(all, { "lm_head.weight", "output.weight", "model.lm_head.weight" });
    if (!lh.empty()) { lm_head_ = std::move(lh); tieWordEmbeddings_ = false; }
    else tieWordEmbeddings_ = true;

    // ── 逐层权重（灵活命名：model.layers.N / transformer.h.N / h.N / gpt_neox.layers.N）──
    layers_.resize(cfg_.num_hidden_layers);
    const std::vector<std::string> prefixes = {
        "model.layers.", "transformer.h.", "h.", "gpt_neox.layers.", "layers.",
    };
    auto get = [&](int l, const std::vector<std::string>& rels) -> std::vector<float> {
        std::string lp = std::to_string(l);
        for (auto& pre : prefixes) {
            for (auto& r : rels) {
                std::string name = pre + lp + "." + r;
                auto x = all.find(name);
                if (x != all.end() && !x->second.empty()) return x->second;
            }
        }
        return {};
    };

    for (int l = 0; l < cfg_.num_hidden_layers; l++) {
        auto& L = layers_[l];
        L.in_norm   = get(l, { "input_layernorm.weight", "ln_1.weight", "self_attention.input_layernorm.weight" });
        L.post_norm = get(l, { "post_attention_layernorm.weight", "ln_2.weight", "self_attention.post_attention_layernorm.weight" });

        // 注意力 QKV：GPT-2 用 c_attn（QKV 拼接），其余用独立 q/k/v_proj
        auto cAttn = get(l, { "attn.c_attn.weight", "self_attn.c_attn.weight", "attn.attention.c_attn.weight" });
        if (!cAttn.empty() && cfg_.arch == 1) {
            int H = cfg_.hidden_size;
            int per = cfg_.num_attention_heads * cfg_.head_dim;  // GPT-2 无 GQA：nkv==nh
            // c_attn 布局：[q(per,H); k(per,H); v(per,H)]
            auto sliceRows = [&](int start) {
                std::vector<float> out((size_t)per * H);
                std::memcpy(out.data(), cAttn.data() + (size_t)start * H, (size_t)per * H * sizeof(float));
                return out;
            };
            L.q_proj = sliceRows(0);
            L.k_proj = sliceRows(per);
            L.v_proj = sliceRows(per * 2);
        } else {
            L.q_proj = get(l, { "self_attn.q_proj.weight", "attn.q_proj.weight", "attn.attention.q_proj.weight" });
            L.k_proj = get(l, { "self_attn.k_proj.weight", "attn.k_proj.weight", "attn.attention.k_proj.weight" });
            L.v_proj = get(l, { "self_attn.v_proj.weight", "attn.v_proj.weight", "attn.attention.v_proj.weight" });
        }
        L.o_proj = get(l, { "self_attn.o_proj.weight", "attn.c_proj.weight", "attn.o_proj.weight" });

        // Gemma 每头 q/k 归一化（Llama 架构，存在则启用）
        if (cfg_.arch == 0) {
            L.q_norm = get(l, { "self_attn.q_norm.weight", "attn.q_norm.weight" });
            L.k_norm = get(l, { "self_attn.k_norm.weight", "attn.k_norm.weight" });
        }

        // MLP
        if (cfg_.mlpKind == 0) {  // SwiGLU（Llama）
            L.gate_proj = get(l, { "mlp.gate_proj.weight" });
            L.up_proj   = get(l, { "mlp.up_proj.weight" });
            L.down_proj = get(l, { "mlp.down_proj.weight" });
        } else {  // GELU（GPT-2 / Neo / J）
            L.mlp_fc   = get(l, { "mlp.c_fc.weight", "attn.c_fc.weight" });
            L.mlp_proj = get(l, { "mlp.c_proj.weight", "attn.c_proj.weight" });
        }

        bool core = !L.in_norm.empty() && !L.q_proj.empty() && !L.k_proj.empty() && !L.v_proj.empty() &&
                    !L.o_proj.empty() && !L.post_norm.empty();
        if (!core) {
            lastError_ = "第 " + std::to_string(l) + " 层注意力权重缺失（疑似分卷或不完整模型，请合并全部 safetensors 分卷；或架构不被支持）";
            ST_LOG("%s", lastError_.c_str()); return false;
        }
        if (cfg_.mlpKind == 0 && (L.gate_proj.empty() || L.up_proj.empty() || L.down_proj.empty())) {
            lastError_ = "第 " + std::to_string(l) + " 层 SwiGLU MLP 权重缺失（gate/up/down_proj）";
            ST_LOG("%s", lastError_.c_str()); return false;
        }
        if (cfg_.mlpKind == 1 && (L.mlp_fc.empty() || L.mlp_proj.empty())) {
            lastError_ = "第 " + std::to_string(l) + " 层 GELU MLP 权重缺失（c_fc/c_proj）";
            ST_LOG("%s", lastError_.c_str()); return false;
        }
    }

    kCache_.assign(cfg_.num_hidden_layers, {});
    vCache_.assign(cfg_.num_hidden_layers, {});
    cachePos_ = 0;
    valid_ = true;
    ST_LOG("load 成功：arch=%d layers=%d heads=%d kv=%d hidden=%d vocab=%d",
           cfg_.arch, cfg_.num_hidden_layers, cfg_.num_attention_heads, cfg_.num_key_value_heads,
           cfg_.hidden_size, cfg_.vocab_size);
    return true;
}

void SafetensorsEngine::resetCache() {
    for (auto& v : kCache_) v.clear();
    for (auto& v : vCache_) v.clear();
    cachePos_ = 0;
}

std::vector<float> SafetensorsEngine::forwardToken(const std::vector<int64_t>& prefix, int pos) {
    const int H = cfg_.hidden_size, nh = cfg_.num_attention_heads, nkv = cfg_.num_key_value_heads, hd = cfg_.head_dim;
    const int group = nh / (nkv > 0 ? nkv : 1);
    std::vector<float> x(H);
    int tok = (int)prefix[pos];
    // 字符级兜底/异常 id 越界保护：超出词表范围时回退到 0，避免 embed_ 越界读崩
    if (tok < 0 || tok >= cfg_.vocab_size) tok = 0;
    const float* emb = embed_.data() + (size_t)tok * H;
    for (int i = 0; i < H; i++) x[i] = emb[i];
    // GPT-2 习得绝对位置嵌入（Llama 系列走 RoPE，不加 wpe）
    if (cfg_.arch == 1 && !wpe_.empty()) {
        int ppos = pos % (wpe_.size() / (size_t)H > 0 ? (int)(wpe_.size() / H) : 1);
        const float* pe = wpe_.data() + (size_t)ppos * H;
        for (int i = 0; i < H; i++) x[i] += pe[i];
    }
    for (int l = 0; l < cfg_.num_hidden_layers; l++) {
        const Layer& L = layers_[l];
        std::vector<float> h = norm(x.data(), L.in_norm.data(), H);
        std::vector<float> q = matVec(L.q_proj.data(), h.data(), nh * hd, H);
        std::vector<float> k = matVec(L.k_proj.data(), h.data(), nkv * hd, H);
        std::vector<float> v = matVec(L.v_proj.data(), h.data(), nkv * hd, H);
        // Gemma 每头 q/k 归一化（仅 Llama 架构，权重存在时）
        if (cfg_.arch == 0 && !L.q_norm.empty()) {
            applyHeadRms(q.data(), nh, hd, L.q_norm.data());
            applyHeadRms(k.data(), nkv, hd, L.k_norm.data());
        }
        // RoPE（仅 Llama 系列；GPT-2 无）
        if (cfg_.arch == 0) {
            for (int hh = 0; hh < nh; hh++) rope(&q[hh * hd], hd, pos);
            for (int kv = 0; kv < nkv; kv++) rope(&k[kv * hd], hd, pos);
        }
        kCache_[l].insert(kCache_[l].end(), k.begin(), k.end());
        vCache_[l].insert(vCache_[l].end(), v.begin(), v.end());
        std::vector<float> attn(nh * hd, 0.f);
        const int cacheStep = nkv * hd;
        for (int hh = 0; hh < nh; hh++) {
            int kvh = hh / group;
            float scale = 1.0f / std::sqrt((float)hd);
            std::vector<float> scores(pos + 1);
            float maxs = -1e30f;
            for (int t = 0; t <= pos; t++) {
                const float* kt = &kCache_[l][(size_t)t * cacheStep + kvh * hd];
                float s = 0.f; for (int d = 0; d < hd; d++) s += q[hh * hd + d] * kt[d];
                s *= scale; scores[t] = s; if (s > maxs) maxs = s;
            }
            float sum = 0.f;
            for (int t = 0; t <= pos; t++) { scores[t] = std::exp(scores[t] - maxs); sum += scores[t]; }
            for (int t = 0; t <= pos; t++) scores[t] /= sum;
            for (int t = 0; t <= pos; t++) {
                const float* vt = &vCache_[l][(size_t)t * cacheStep + kvh * hd];
                for (int d = 0; d < hd; d++) attn[hh * hd + d] += scores[t] * vt[d];
            }
        }
        std::vector<float> attn2 = matVec(L.o_proj.data(), attn.data(), H, nh * hd);
        for (int i = 0; i < H; i++) x[i] += attn2[i];
        std::vector<float> h2 = norm(x.data(), L.post_norm.data(), H);
        if (cfg_.mlpKind == 0) {  // SwiGLU
            std::vector<float> gate = matVec(L.gate_proj.data(), h2.data(), cfg_.intermediate_size, H);
            std::vector<float> up = matVec(L.up_proj.data(), h2.data(), cfg_.intermediate_size, H);
            std::vector<float> act(cfg_.intermediate_size);
            for (int i = 0; i < cfg_.intermediate_size; i++) {
                float g = gate[i]; act[i] = g / (1.0f + std::exp(-g)) * up[i];
            }
            std::vector<float> mlpOut = matVec(L.down_proj.data(), act.data(), H, cfg_.intermediate_size);
            for (int i = 0; i < H; i++) x[i] += mlpOut[i];
        } else {  // GELU MLP（GPT-2 系列）
            std::vector<float> fc = matVec(L.mlp_fc.data(), h2.data(), cfg_.intermediate_size, H);
            std::vector<float> act(cfg_.intermediate_size);
            for (int i = 0; i < cfg_.intermediate_size; i++) act[i] = gelu(fc[i]);
            std::vector<float> mlpOut = matVec(L.mlp_proj.data(), act.data(), H, cfg_.intermediate_size);
            for (int i = 0; i < H; i++) x[i] += mlpOut[i];
        }
    }
    return norm(x.data(), ln_f_.data(), H);
}

std::vector<float> SafetensorsEngine::logitsAt(const std::vector<int64_t>& prefix) {
    resetCache();
    std::vector<float> hidden;
    for (size_t i = 0; i < prefix.size(); i++) hidden = forwardToken(prefix, (int)i);
    if (tieWordEmbeddings_) return matVec(embed_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size);
    return matVec(lm_head_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size);
}

std::vector<int> SafetensorsEngine::generate(const std::vector<int64_t>& prompt, int maxNewTokens) {
    resetCache();
    std::vector<int> out;
    std::vector<int64_t> full = prompt;
    std::vector<float> hidden;
    for (size_t i = 0; i < full.size(); i++) hidden = forwardToken(full, (int)i);
    int eos = -1;
    for (int step = 0; step < maxNewTokens; step++) {
        std::vector<float> logits = tieWordEmbeddings_
            ? matVec(embed_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size)
            : matVec(lm_head_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size);
        int next = 0; float best = -1e30f;
        for (int v = 0; v < cfg_.vocab_size; v++) if (logits[v] > best) { best = logits[v]; next = v; }
        if (next == eos) break;
        out.push_back(next);
        full.push_back(next);
        hidden = forwardToken(full, (int)full.size() - 1);
    }
    return out;
}

std::vector<float> SafetensorsEngine::forward(int64_t tokenId, int pos) {
    std::vector<int64_t> prefix(pos + 1);
    prefix[pos] = tokenId;
    return forwardToken(prefix, pos);
}

std::vector<float> SafetensorsEngine::logitsFromHidden(const std::vector<float>& hidden) const {
    if (tieWordEmbeddings_) return matVec(embed_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size);
    return matVec(lm_head_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size);
}

}  // namespace duo
