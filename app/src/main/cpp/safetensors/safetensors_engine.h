#pragma once
#include <cstdint>
#include <string>
#include <vector>
#include <unordered_map>

namespace duo {

/**
 * HuggingFace safetensors 直跑引擎（Llama 架构）。
 * - 直接 mmap 读取 .safetensors 张量（支持 F32 / F16 / BF16，统一转 FP32 计算）；
 * - 实现 RMSNorm + RoPE + GQA + SwiGLU 的标准 Llama 前向；
 * - 带 KV cache 的自回归贪心解码；
 * - 平台无关：Android（NDK mmap）与主机（x86_64 验证）共用同一份代码，
 *   主机数值验证见 host_test.cpp，证明「端上直跑」数学正确。
 */
struct LlamaConfig {
    int hidden_size = 0;
    int num_hidden_layers = 0;
    int num_attention_heads = 0;
    int num_key_value_heads = 0;
    int intermediate_size = 0;
    int vocab_size = 0;
    float rms_norm_eps = 1e-5f;
    float rope_theta = 10000.0f;
    int head_dim = 0;  // 派生 = hidden_size / num_attention_heads
};

class SafetensorsEngine {
public:
    bool load(const std::string& modelPath, const std::string& configPath);
    bool valid() const { return valid_; }
    const LlamaConfig& config() const { return cfg_; }
    /** 最近一次 load 失败的人类可读原因（成功为空）。 */
    const std::string& lastError() const { return lastError_; }

    /** 完整前向过 prefix，返回最后一个位置的 logits（长度 = vocab）。用于数值验证。 */
    std::vector<float> logitsAt(const std::vector<int64_t>& prefix);

    /** 贪心自回归生成（内部使用 KV cache）。 */
    std::vector<int> generate(const std::vector<int64_t>& prompt, int maxNewTokens);

    /** 重置 KV cache（新会话/新 prompt 前调用）。 */
    void resetCache();

    /** 流式前向：在 pos 处处理单个 token（增量填充 KV cache），返回最终 ln_f 后的 hidden。
     *  注意力只读 KV cache 中已就位的 0..pos-1 位置，因此 prefix 仅用于取 pos 处的 token id。 */
    std::vector<float> forward(int64_t tokenId, int pos);

    /** 由 hidden（ln_f 后）计算词表 logits（tie 时复用 embed，否则 lm_head）。供贪心解码复用。 */
    std::vector<float> logitsFromHidden(const std::vector<float>& hidden) const;

private:
    bool valid_ = false;
    std::string lastError_;
    LlamaConfig cfg_;
    std::vector<float> embed_;                 // [vocab, hidden]
    std::vector<float> ln_f_;                  // [hidden] 最终 norm
    bool tieWordEmbeddings_ = true;            // lm_head 是否复用 embed
    std::vector<float> lm_head_;               // [vocab, hidden]（仅当不 tie 时填充）
    // 每层权重
    struct Layer {
        std::vector<float> in_norm;   // [hidden]
        std::vector<float> q_proj;    // [n_heads*head_dim, hidden]
        std::vector<float> k_proj;    // [n_kv*head_dim, hidden]
        std::vector<float> v_proj;    // [n_kv*head_dim, hidden]
        std::vector<float> o_proj;    // [hidden, n_heads*head_dim]
        std::vector<float> post_norm; // [hidden]
        std::vector<float> gate_proj; // [inter, hidden]
        std::vector<float> up_proj;   // [inter, hidden]
        std::vector<float> down_proj; // [hidden, inter]
    };
    std::vector<Layer> layers_;

    // KV cache：layers -> 每个位置每个 kv head 的 head_dim 向量
    std::vector<std::vector<float>> kCache_, vCache_;
    int cachePos_ = 0;

    const std::vector<float>* wt(const std::string& name) const;

    static float halfToFloat(uint16_t h);
    static float bfloatToFloat(uint16_t h);

    std::vector<float> rmsnorm(const float* x, const float* w, int n) const;
    void rope(float* vec, int headDim, int pos) const;  // 原地旋转（rotate_half 约定）
    // 单 token 在 pos 处的前向（填充 KV cache），输出 hidden
    std::vector<float> forwardToken(const std::vector<int64_t>& prefix, int pos);
};

}  // namespace duo
