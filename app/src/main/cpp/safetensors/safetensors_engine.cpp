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

void SafetensorsEngine::rope(float* vec, int headDim, int pos) const {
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


bool SafetensorsEngine::load(const std::string& modelPath, const std::string& configPath) {
    valid_ = false;
    lastError_.clear();
    layers_.clear(); kCache_.clear(); vCache_.clear(); cachePos_ = 0;

    // 分卷模型（HF 命名 model-XX-of-YY.safetensors）：扫描同目录全部分卷，逐卷 mmap 合并张量，
    // 端上免手动合并即加载；若同目录缺失兄弟分卷则报错提示。
    std::string base = stBaseOf(modelPath);
    std::vector<std::string> shardFiles;
    if (stIsShardName(base)) {
        shardFiles = stFindSiblingShards(modelPath);
        if (shardFiles.size() <= 1) {
            lastError_ = "分卷模型（" + base + "）：未在同目录找到全部分卷（model-XX-of-YY.safetensors）。safetensors 端上直跑需「单个完整文件或同目录全部分卷」：请确认所有分卷已下载到同一目录后重试。";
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
            // 依次尝试 model.json（部分模型以 model.* 命名）> <模型名>.json
            std::vector<std::string> alts = { dir + "model.json" };
            std::string derived = modelPath;
            auto p = derived.find(".safetensors");
            if (p != std::string::npos) derived.replace(p, 12, ".json");  // ".safetensors" 长 12
            else derived = derived + ".json";
            alts.push_back(derived);
            cfgPath = dir + "config.json";  // 默认回退（即便不存在，下方解析会给出明确报错路径）
            for (auto& c : alts) {
                std::ifstream pr(c);
                if (pr.good()) { cfgPath = c; break; }
            }
        }
    }
    nlohmann::json cfgj = nlohmann::json::parse(readFile(cfgPath), nullptr, false);
    if (cfgj.is_discarded()) { lastError_ = "config 解析失败，请确认模型同目录存在 config.json（尝试路径：" + cfgPath + "）"; ST_LOG("config 解析失败，请确认模型同目录存在 config.json（尝试路径：%s）", cfgPath.c_str()); return false; }
    cfg_.hidden_size = cfgj.value("hidden_size", 0);
    cfg_.num_hidden_layers = cfgj.value("num_hidden_layers", cfgj.value("n_layer", 0));
    cfg_.num_attention_heads = cfgj.value("num_attention_heads", 0);
    cfg_.num_key_value_heads = cfgj.value("num_key_value_heads", cfg_.num_attention_heads);
    cfg_.intermediate_size = cfgj.value("intermediate_size", 0);
    cfg_.rms_norm_eps = cfgj.value("rms_norm_eps", 1e-5f);
    cfg_.rope_theta = cfgj.value("rope_theta", 10000.0f);
    cfg_.head_dim = cfg_.hidden_size / (cfg_.num_attention_heads > 0 ? cfg_.num_attention_heads : 1);
    if (cfgj.contains("vocab_size")) cfg_.vocab_size = cfgj["vocab_size"].get<int>();

    // 词表大小从 embed_tokens 形状推导（优先）
    auto it = all.find("model.embed_tokens.weight");
    if (it == all.end()) { lastError_ = "缺少权重 model.embed_tokens.weight（疑似分卷/不完整模型，或需合并全部分卷）"; ST_LOG("缺少权重 model.embed_tokens.weight（疑似分卷/不完整模型，或需合并全部分卷）"); return false; }
    size_t embedRows = it->second.size() / (size_t)cfg_.hidden_size;
    cfg_.vocab_size = (int)embedRows;

    embed_ = std::move(it->second);
    auto lnf = all.find("model.norm.weight");
    if (lnf == all.end()) { lastError_ = "缺少权重 model.norm.weight（疑似分卷/不完整模型）"; ST_LOG("缺少权重 model.norm.weight（疑似分卷/不完整模型）"); return false; }
    ln_f_ = std::move(lnf->second);
    auto lh = all.find("lm_head.weight");
    if (lh != all.end()) { lm_head_ = std::move(lh->second); tieWordEmbeddings_ = false; }
    else tieWordEmbeddings_ = true;

    layers_.resize(cfg_.num_hidden_layers);
    for (int l = 0; l < cfg_.num_hidden_layers; l++) {
        auto get = [&](const std::string& n) -> std::vector<float> {
            auto x = all.find(n); if (x == all.end()) return {}; return std::move(x->second);
        };
        std::string p = "model.layers." + std::to_string(l) + ".";
        layers_[l].in_norm = get(p + "input_layernorm.weight");
        layers_[l].q_proj = get(p + "self_attn.q_proj.weight");
        layers_[l].k_proj = get(p + "self_attn.k_proj.weight");
        layers_[l].v_proj = get(p + "self_attn.v_proj.weight");
        layers_[l].o_proj = get(p + "self_attn.o_proj.weight");
        layers_[l].post_norm = get(p + "post_attention_layernorm.weight");
        layers_[l].gate_proj = get(p + "mlp.gate_proj.weight");
        layers_[l].up_proj = get(p + "mlp.up_proj.weight");
        layers_[l].down_proj = get(p + "mlp.down_proj.weight");
        if (layers_[l].in_norm.empty() || layers_[l].q_proj.empty() || layers_[l].k_proj.empty() || layers_[l].v_proj.empty()) {
            lastError_ = "第 " + std::to_string(l) + " 层注意力权重缺失（疑似分卷或不完整模型，请合并全部 safetensors 分卷）"; ST_LOG("第 %d 层注意力权重缺失（疑似分卷或不完整模型，请合并全部 safetensors 分卷）", l);
            return false;
        }
    }
    kCache_.assign(cfg_.num_hidden_layers, {});
    vCache_.assign(cfg_.num_hidden_layers, {});
    cachePos_ = 0;
    valid_ = true;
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
    for (int l = 0; l < cfg_.num_hidden_layers; l++) {
        const Layer& L = layers_[l];
        std::vector<float> h = rmsnorm(x.data(), L.in_norm.data(), H);
        std::vector<float> q = matVec(L.q_proj.data(), h.data(), nh * hd, H);
        std::vector<float> k = matVec(L.k_proj.data(), h.data(), nkv * hd, H);
        std::vector<float> v = matVec(L.v_proj.data(), h.data(), nkv * hd, H);
        for (int hh = 0; hh < nh; hh++) rope(&q[hh * hd], hd, pos);
        for (int kv = 0; kv < nkv; kv++) rope(&k[kv * hd], hd, pos);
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
        std::vector<float> h2 = rmsnorm(x.data(), L.post_norm.data(), H);
        std::vector<float> gate = matVec(L.gate_proj.data(), h2.data(), cfg_.intermediate_size, H);
        std::vector<float> up = matVec(L.up_proj.data(), h2.data(), cfg_.intermediate_size, H);
        std::vector<float> act(cfg_.intermediate_size);
        for (int i = 0; i < cfg_.intermediate_size; i++) {
            float g = gate[i]; act[i] = g / (1.0f + std::exp(-g)) * up[i];
        }
        std::vector<float> mlpOut = matVec(L.down_proj.data(), act.data(), H, cfg_.intermediate_size);
        for (int i = 0; i < H; i++) x[i] += mlpOut[i];
    }
    return rmsnorm(x.data(), ln_f_.data(), H);
}

std::vector<float> SafetensorsEngine::logitsAt(const std::vector<int64_t>& prefix) {
    resetCache();
    std::vector<float> hidden;
    for (size_t i = 0; i < prefix.size(); i++) hidden = forwardToken(prefix, (int)i);
    if (tieWordEmbeddings_) return matVec(embed_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size);
    return matVec(lm_head_.data(), hidden.data(), cfg_.vocab_size, cfg_.hidden_size);
}

std::vector<int> SafetensorsEngine::generate(const std::vector<int64_t>& prompt, int maxNewTokens) {    resetCache();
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
