#pragma once
#include <cstdint>
#include <string>
#include <vector>
#include <unordered_map>

namespace duo {

/**
 * HuggingFace safetensors 直跑引擎（多架构自研前向）。
 * 支持 chat/对话场景最常见的 causal-LM（自回归解码）架构：
 *  - **Llama 系列**（默认，RoPE + RMSNorm + GQA + SwiGLU）：
 *      Llama / Qwen2 / Qwen1.5 / Mistral / Gemma / Gemma2 / Phi / Phi-3 / StableLM 等；
 *      其中 Gemma/Gemma2 的每头 q/k 归一化（q_norm/k_norm）若权重存在则自动启用。
 *  - **GPT-2 系列**（习得位置嵌入 wpe + LayerNorm + c_attn QKV 拼接 + GELU MLP）：
 *      GPT-2 / GPT-Neo / GPT-J（注：GPT-NeoX 实际用 RoPE，本引擎按 GPT-2 路径近似，仍属尽力覆盖）。
 *
 * 实现要点：
 *  - 直接 mmap 读取 .safetensors 张量（支持 F32 / F16 / BF16，统一转 FP32 计算）；
 *  - 配置/张量名灵活匹配：model.layers.N / transformer.h.N / h.N / gpt_neox.layers.N 等前缀；
 *  - 带 KV cache 的自回归贪心解码；
 *  - 平台无关：Android（NDK mmap）与主机（x86_64 验证）共用同一份代码。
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
    // ── 多架构扩展 ──
    int arch = 0;          // 0 = Llama 系列（RoPE+RMSNorm+SwiGLU）；1 = GPT-2 系列（wpe+LayerNorm+GELU）
    int normKind = 0;      // 0 = RMSNorm；1 = LayerNorm
    int mlpKind = 0;       // 0 = SwiGLU（gate/up/down）；1 = GELU（c_fc/c_proj）
    int maxPosEmbed = 0;   // GPT-2 wpe 长度（max_position_embeddings / n_positions）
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

    /** 流式前向：在 pos 处处理单个 token（增量填充 KV cache），返回最终 norm 后的 hidden。
     *  注意力只读 KV cache 中已就位的 0..pos-1 位置，因此 prefix 仅用于取 pos 处的 token id。 */
    std::vector<float> forward(int64_t tokenId, int pos);

    /** 由 hidden（final norm 后）计算词表 logits（tie 时复用 embed，否则 lm_head）。供贪心解码复用。 */
    std::vector<float> logitsFromHidden(const std::vector<float>& hidden) const;

private:
    bool valid_ = false;
    std::string lastError_;
    LlamaConfig cfg_;
    std::vector<float> embed_;                 // [vocab, hidden]
    std::vector<float> wpe_;                   // [maxPos, hidden] GPT-2 习得位置嵌入
    std::vector<float> ln_f_;                  // [hidden] 最终 norm
    bool tieWordEmbeddings_ = true;            // lm_head 是否复用 embed
    std::vector<float> lm_head_;               // [vocab, hidden]（仅当不 tie 时填充）
    // 每层权重
    struct Layer {
        std::vector<float> in_norm;   // [hidden] 注意力前 norm（Llama: input_layernorm / GPT-2: ln_1）
        std::vector<float> q_proj;    // [n_heads*head_dim, hidden]
        std::vector<float> k_proj;    // [n_kv*head_dim, hidden]
        std::vector<float> v_proj;    // [n_kv*head_dim, hidden]
        std::vector<float> o_proj;    // [hidden, n_heads*head_dim]
        std::vector<float> post_norm; // [hidden] MLP 前 norm（Llama: post_attention_layernorm / GPT-2: ln_2）
        std::vector<float> gate_proj; // [inter, hidden]（SwiGLU）
        std::vector<float> up_proj;   // [inter, hidden]（SwiGLU）
        std::vector<float> down_proj; // [hidden, inter]（SwiGLU）
        std::vector<float> mlp_fc;    // [inter, hidden]（GPT-2 GELU c_fc）
        std::vector<float> mlp_proj;  // [hidden, inter]（GPT-2 GELU c_proj）
        std::vector<float> q_norm;    // [head_dim] Gemma 每头 q 归一化权重（Llama 架构，存在则启用）
        std::vector<float> k_norm;    // [head_dim] Gemma 每头 k 归一化权重
    };
    std::vector<Layer> layers_;

    // KV cache：layers -> 每个位置每个 kv head 的 head_dim 向量
    std::vector<std::vector<float>> kCache_, vCache_;
    int cachePos_ = 0;

    const std::vector<float>* wt(const std::string& name) const;

    std::vector<float> rmsnorm(const float* x, const float* w, int n) const;
    std::vector<float> layernorm(const float* x, const float* w, int n) const;
    /** 统一 norm 入口：按 normKind 选择 RMSNorm / LayerNorm。 */
    std::vector<float> norm(const float* x, const float* w, int n) const;
    /** GELU 近似（GPT-2 MLP 用）。 */
    static float gelu(float x);
    /** 把 q/k 按头维度做 RMSNorm（Gemma q_norm/k_norm，权重长度 = head_dim，逐头复用）。 */
    static void applyHeadRms(float* vec, int nHeads, int hd, const float* w);
    void rope(float* vec, int headDim, int pos) const;  // 原地旋转（rotate_half 约定，仅 Llama 架构）
    // 单 token 在 pos 处的前向（填充 KV cache），输出 hidden
    std::vector<float> forwardToken(const std::vector<int64_t>& prefix, int pos);
};

}  // namespace duo
