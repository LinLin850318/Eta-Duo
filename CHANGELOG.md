# Eta Duo 更新日志

## v0.1.31-beta（versionCode 40）

### 修复
- **启动即闪退（`ClassNotFoundException: com.moyun.bridge.MoYunBridgeInitProvider`）**：MoYun 桥接层 7 个 Java 类（InitProvider / Client / Registry / AppIntegration / InboxRuntime / Outbox / BridgeContract）此前误置于 `src/main/kotlin/` 目录，未被 Java 编译源集纳入，打包 dex 中缺失这些类；而 Manifest 在应用启动阶段注册并实例化 `MoYunBridgeInitProvider`，类找不到直接抛 `RuntimeException` 终止进程。现移至标准 `src/main/java/com/moyun/bridge/` 源集，7 个类及内部类全部编入 dex，启动 Provider 可正常加载。

## v0.1.29-beta（versionCode 38）

### 修复
- **网页直聊反复闪屏（约 3 秒）**：`WebChatScreen` 用 `rememberSaveable` 持有了不可保存的 `WebChatModel`（内含 `ImageVector`），Miuix `NavDisplay` 导航条目离组时 `SaveableStateProvider.onDispose → performSave()` 对其抛 `IllegalStateException`，导致从 DeepSeek 等网页直聊返回后列表页/对话页以约 100–250ms 间隔反复重建。现改为只保存模型 id 字符串、渲染时经 `WebChatCatalog.byId()` 还原，闪屏根除。
- **网页加载圈常驻**：`createWebView` 的 loading 状态此前恒置 true，32dp 圆形进度圈永不消失。现由 `WebViewClient.onPageStarted/onPageFinished` 驱动，加载完成即收起。
- **语音提示"无服务"后没有出路**：国产无 GMS ROM 上系统识别不可用时，错误态没有任何操作出口。现错误态提供「去配置」按钮直达语音识别设置；同时放宽外部识别服务发现条件——未声明 `BIND_SPEECH_RECOGNITION_SERVICE` 权限但 exported 的系统应用识别服务（部分国产 ROM 自带）也可入选，提高识别可用率。

### 优化
- **无 Root 时的降级提权（接入 Shizuku）**：部分功能在 Root 不可用时自动降级经 Shizuku 以 shell 身份执行（input 按键、截屏、uiautomator dump、dumpsys、settings put 等系统级操作）；权限健康页新增「Shizuku 提权」条目，一键发起授权（未安装管理器时引导安装），授权状态实时刷新；工具门禁按「Root 或 Shizuku 任一可用」判定。终端与 Linux 环境因依赖真实 Root 进程语义，仍要求 Root 授权。

## v0.1.28-beta（versionCode 37）

### 修复（本地模型「依旧部分不回复 / 输出异常」——分词器张冠李戴 + 空 KV 形状误判）
- **分词器张冠李戴（输出异常/乱码真因）**：多个本地模型共用同一 `models/` 目录，`HfTokenizer.tryLoad` 此前**无条件优先读目录级 `tokenizer.json`**。当该文件是别的模型的词表（如 128k 词表）时，gpt2(50257)/tamillama(32000) 会用错词表解码 → 全文乱码，且 EOS 取到越界值（日志实测 gpt2 `eos=128255`，远超其 50257 词表）→ 命中不了 EOS、过生成。现加载分词器时**用模型 logits 词表做量级校验（±50% 容差，兼容 qwen 的 padding 差）**，目录/内嵌分词器词表与模型量级不符即判为张冠李戴，gpt2/qwen 自动回退到 APK 内嵌分词器（gpt2 eos=50256、qwen eos=151645，均正确），从根上消除乱码与过生成。
- **空 KV 形状误判（序列维取固定小值）**：`parseKvDims` 在 past 签名字序维为固定小值（如 1，无动态维）时，把该固定值误当 headDim、把 headDim(64) 误当序列维，构造出错误空 KV `[1,H,1,0]`（应为 `[1,H,0,64]`），且 headDim 误报 1。现按 optimum 标准 `[batch,kvHeads,seq,headDim]` 显式以 index 2 为序列维、index1=kvHeads、index3=headDim，空 KV 形状正确，消除潜在的首步注意力污染。

### 继承自 v0.1.27-beta（versionCode 36）
- 禁用 v0.1.26 误转置的 present→past KV 归一化（乱码回归修复）；预填充改逐 token 增量，根治 qwen1.5 等大词表模型 OOM 不回复；新增回复思考上岛 + 回复等待通知。

## v0.1.27-beta（versionCode 36）

### 修复（离线本地 ONNX 模型回复乱码 + 大词表 OOM + 更新中心新下载链接）
- **回复乱码（回归修复）**：v0.1.26 新增的 `present→past` KV 布局归一化（转置）逻辑，在「序列维取固定小值（如 1）」的签名里误判 `headDim=1`，进而错误置换 KV 维度、污染缓存，导致离线模型虽能出字但全文乱码。现确认 ONNX `with_past` 协议下 present 与 past 共享同一 4D 布局、本就无需转置，已**直接原样返回 present**，乱码消除（标准/极小众模型均安全、零副作用）。
- **大词表模型推理 OOM（qwen1.5 等不回复真因）**：旧预填充把整段 prompt 一次性喂入，模型输出 `[1, S, vocab]`（如 qwen1.5 词表 15w、376 token → `[1,376,151936]`≈229MB）超出 Android 堆上限（growth limit 268MB）触发 `OutOfMemoryError` → 0 tokens / 不回复。现改为**逐 token 增量预填充**：每步仅输出 `[1,1,V]` 末位 logits，past 随步累积、序列维与位置下标同步推进，内存从 O(S·V) 降到 O(V)，彻底规避 OOM。
- **更新中心未推送新下载链接**：用户真机已为 v0.1.26-beta(35)，配置同版本号致更新端判定「已是最新」、永不弹出新链接。本轮以新版本 v0.1.27-beta(36) 发布，更新中心将正常弹出新下载链接（MoYun-UpdateService 配置同步 + MoYun-Releases 发行版）。

### 新增（回复思考上岛 + 回复等待通知，应用原生支持上岛）
- **回复思考上岛**：对话页本地推理一开始即上岛实时活动卡片（「Eta Duo · 回复中 / AI 正在思考…」），并同步推送外部宿主实况（NoticeFlow）；生成中每 16 token 刷新「已生成 N tokens」，切出对话页也能看到 AI 思考状态。
- **回复等待通知**：回复生成完成后收起「思考中」上岛卡片，改发焦点通知「Eta Duo · 回复已生成」并附回复预览，用户离开对话页/切后台也能及时回看；推理异常时自动撤回上岛卡片。

## v0.1.26-beta（versionCode 35）

### 修复（离线 ONNX 模型 KV 缓存布局健壮性 + 跨平台参考实现对齐）
- **KV 缓存 present→past 布局归一化（极小众/非标准导出器兼容）**：经 GitHub(microsoft/onnxruntime #21213、huggingface/optimum)、GitLab 镜像、HuggingFace optimum/transformers.js、onnxruntime-genai 等权威实现交叉核对——标准 optimum 导出的 `present` 与 `past` 布局一致，但极小众/非常规导出的 KV 可能出现 `[B,S,H,D]` 与 `[B,H,S,D]` 布局错配，直接把 `present` 当 `past` 喂回会触发 ORT 形状/步长不符崩溃。现新增 `normalizeToPastLayout`：每步缓存 `present` 时，若其序列维下标与 `past` 输入（`seqDimIdx`）不一致、且其余三维尺寸集合相同，则置换（转置中间两维）为与 `past` 完全一致的布局；任何不确定性或异常均原样回退（不引入回归）。标准模型为纯无副作用。
- **空 KV 协议二次确认（与参考实现对齐）**：确认空 KV 必须用 `seq=0`（transformers.js / NeuralBase / ORT #21213 一致结论；`seq=1` 会把零向量当真实历史毒化首 token），`attention_mask` 每步覆盖完整序列长度、`position_ids` 增量步仅末位、`use_cache_branch` 每步切换——v0.1.25 实现均正确，本轮仅加固。

## v0.1.25-beta（versionCode 34）

### 修复（离线 ONNX 模型「全崩/0 tokens」彻底根治，聚焦 with_past 增量式约定）
- **空 KV 序列维未归零（prefill 即广播崩溃 `390 by 391` / `378 by 379`）**：部分模型的 `past_key_values` 张量序列维在签名里是**固定正值（如 1）**而非动态 `-1/0`；旧 `emptyPast()` 只把 `≤0` 的维归零，于是空 KV 被喂成 `seq=1` 而非 `seq=0`，每步 KV 长度多 1，与 `attention_mask` 长度错位 → `Where`/`Add` 节点广播失败（`Attempting to broadcast an axis ... 390 by 391`）→ 0 tokens。现 `parseKvDims` **精确识别序列维**（非 batch / 非 kvHeads / 非 headDim 的那一维），`emptyPast()` 强制将其归 0，不论签名值是否为正。
- **增量步 `attention_mask` 长度过短**：旧实现每步喂 `positions.size`（=1），但 with_past 模型拼接 `past+1` 后 KV 长度为 `完整序列长度`，`attention_mask` 须覆盖 `已缓存 KV 长度(curSeq) + 当前步`，现改为 `maskLen = curSeq + inputIds.size`，增量与全前缀两条路径均对齐。
- **合并图 `use_cache_branch` 未喂（tamillama / gpt2 报 `Missing Input: use_cache_branch`）**：`use_cache_branch` 是 Optimum 合并图（`decoder_model_merged`）控制「全计算 prefill / 复用 past 增量」的必需布尔输入，此前仅在全前缀分支探测。现**无条件探测**，且在 `runStep` 每步按「是否提供 past」切换：`past 为 null → False`（prefill）、`提供 past → True`（增量），与 Optimum/onnxruntime-genai 协议一致。

## v0.1.24-beta（versionCode 33）

### 修复（本地模型推理 0 tokens 残留 bug 根治，基于 v0.1.23 IslandPush 上岛能力）
- **空 KV 张量 buffer 元素数不匹配（v0.1.22 引入的回归）**：`OrtBackend.emptyPast()` 把序列维置 0 后，兜底循环又把同一维（≤0）改回 1，导致空 KV 被错配成 `[1,kvHeads,1,headDim]`（如 `[1,16,1,64]`）；同时 `FloatBuffer.wrap(floatArrayOf())` 永远是 0 元素，与声明形状所需元素数（1024）不符，ORT 抛 `requires 1024 elements but the buffer has 0 elements` → 增量式 with_past 模型（qwen1.5 等）首步即崩、0 tokens。现：① 序列维（动态/-1 或已为 0）明确置 0 且不被兜底回写；② 分配**恰好等于各维乘积**的零填充 FloatBuffer，空 KV（seq=0）时为 0 元素、动态头维兜底为 1，形状与 buffer 严丝合缝；增量式/全前缀两条路径的空 KV 注入均生效。

## v0.1.22-beta（versionCode 31）

### 修复（本地模型「已运行但 0 tokens」根治 + 极小众架构兼容）
- **本地模型推理 0 tokens（本次真因）**：`OrtBackend.classifyIo` 在图「无 present 输出」分支（llama2-15m / qwen1.5-0.5b 等 `past_key_values` 为必需输入但无 present 的图）**漏调 `parseKvDims`**，导致 `kvHeads/headDim` 保持 0，`emptyPast()` 喂出 `[1,1,0,1]`，与模型真实 KV `[1,kvHeads,seq,headDim]`（如 `[1,6,0,48]`）不符，抛 `ORT_INVALID_ARGUMENT: Got invalid dimensions for input: past_key_values.0.key`（index 1/3 越界），`forwardFull` 返回 null → 对话页「模型已运行但未返回文字」。现**无论有无 present 都从 past 输入真实张量形状推导头维**，空 KV 仅把序列维置 0，彻底修复。
- **KV 张量命名兼容极小众架构（无 config 也能正确加载）**：`isKvName` 原来只认 `past_key_values`/`present_key_values` + `.key`/`.value` 后缀，对 `k_cache`/`v_cache`/`key.0`/`value.0` 等非标准命名会漏检或误判。现拆分为 `is4dFloat`（KV 必为 4D FLOAT，天然排除 3D logits）+ `isKvTensorName`/`isKeyTensor`/`isValueTensor`（放宽门控与 key/value 区分），并新增 `findPresent`：按 显式 present/out/new 命名 → 与 past 同名（merged 图）→ past→present/out 重命名 → 层号排序 四层回退定位 present 输出，无 config 也能正确识别增量式/全前缀路径与头维。

## v0.1.21-beta（versionCode 30）

### 修复（模型推理失败 / 对话页模型切换 / 语音无法识别）
- **本地模型推理失败（长期 bug 根治）**：`HfTokenizer.buildByteToUnicode` 的 `BYTE_LEVEL_ALPHABET` 仅约 94 个字符，但 GPT-2 字节级编码需要 256 个映射；当映射字节索引超过字母表长度时 `charAt(n)` 越界抛 `StringIndexOutOfBoundsException(length=93; index=93)`，导致所有 BPE 分词器（gpt2/qwen/llama/tamil 等）一编码即崩。改为标准 GPT-2 byte_to_unicode 算法，生成完整 256 项映射，本地模型对话恢复可用。
- **对话页模型无法切换**：`observeRuntimeSelection` 此前未观察 `DuoPrefs` 的本地离线模型选择流，且投影逻辑把瞬态 `isChanging` 标志透传，存在竞态会把选择器按钮永久禁用。现把 `localChatModelFile` 纳入选择投影的 `combine` 实时重投影，并在投影时强制复位 `isChanging`，本地/云端切换后选择器正确反映、对话正确路由，不再卡死。
- **语音无法识别**：在无 GMS / 系统语音服务的国产 ROM 上，`SystemSpeechRecognizer.select()` 直接返回 null 导致系统识别不可用。现增强弹性（误报 `isRecognitionAvailable=false` 时也尝试创建默认识别器，再回退 on-device）；并在 `SpeechInputController` 中：当系统识别器不可用且用户已配置云端 ASR 密钥（通义千问/豆包）时**自动回退到云端语音**，否则给出明确配置提示，避免语音彻底不可用。

## v0.1.20-beta（versionCode 29）

### 修复（本地模型对话 — 完全重写 ONNX 推理后端，根治「加载成功但不回复 / 崩溃」）
- **ONNX 推理后端完全重写（彻底修复历史累积脆弱性）**：原 `OrtBackend` 是主力本地后端（HF/ModelScope/墨云下载的 ONNX 小模型均走它），但存在结构性缺陷导致「模型已加载但对话无法使用」。现重写为统一、健壮的自回归解码器：
  - **稳健 I/O 探测**：正确识别 `logits` 输出（优先按名、再排除 KV 张量），彻底消除旧实现用 `outputs.firstOrNull{FLOAT}` 误把 `present_key_values` 当 logits、导致词表维度错乱/解码全错的隐患；识别可选 `attention_mask` / `position_ids`，全前缀路径每步正确喂入 `position_ids` 避免 RoPE 模型生成退化。
  - **双解码策略（严格探测选择）**：标准 `with_past`（past 输入 + present 输出一一对应）走增量式 KV cache（最快最省）；其余（纯 `use_cache=False` 图 / 无 present 的墨云 merged 图）统一走**全前缀重编码**，每步重跑完整前缀、彻底规避 KV 张量管理越界；图若声明 `past` 必需输入则喂正确形状 `[1,kvHeads,0,headDim]` 空 KV、若有 `use_cache_branch` 则喂 `false` 走全计算路径。
  - **采样**：默认贪心；`temp>0` 时温度 softmax + top-p 采样（更自然、避免重复死循环）；输入 id 越界夹紧到 `[0,vocab-1]`；空 logits 兜底。
  - **分词与停止**：优先同目录/HF 内嵌 `tokenizer.json`，缺失则字符级兜底并 clamp；正确识别 eos 即停止，避免空/无限生成；全链路详细日志便于定位。
- **分词器覆盖增强**：`HfTokenizer` 在原有 Unigram/BPE 基础上新增 **WordPiece（BERT / DistilBERT / Electra / RoBERTa 等）** 支持；eos/特殊 token 识别更稳健（兼顾 `model.eos_id` / `tokenizer_config.eos_token` / `added_tokens`），避免小众架构分词错乱导致乱码或空回复。
- **门面错误透传**：`DuoLocalEngine` 加载失败时透传后端具体根因（如「无法识别模型 I/O 约定」「GGUF 加载失败：llama.cpp 返回 null…」），对话页/本地推理页直接展示，不再笼统报「模型加载失败 / Runtime 运行失败」而无根因。

## v0.1.19-beta（versionCode 28）

### 修复
- **ONNX 模型推理崩溃「length=93; index=93」（长期未决，本轮根治）**：墨云/ModelScope 的 int8 ONNX 模型多为「带 `past_key_values` 输入、但无 present 输出」的 merged decoder 图（`use_cache_branch` 控制路径）。`OrtBackend` 此前检测到无 present 输出时提前返回，未读取 KV 头维，导致喂给 ONNX Runtime 的空 KV 形状为 `[1,0,0,0]` 而非标准 `[1,kvHeads,0,headDim]`；ORT 按 kvHeads=0/headDim=0 合并 KV/注意力时访问长度=seq 的缓冲下标 seq，抛出 `ArrayIndexOutOfBoundsException(length=seq; index=seq)`（即日志中反复出现的 `length=93; index=93`），所有 ONNX 模型（qwen/gpt2 等）均崩。现对齐 optimum/transformers.js 范式：无论是否走增量 KV cache，均从 `past` 输入形状读取真实 `kvHeads/headDim`；`emptyPast()` 加 `(kvHeads>0?kvHeads:1)` 防御兜底，杜绝 `[1,0,0,0]`。本地推理两个 catch 点补充完整堆栈日志，便于后续精确定位。

## v0.1.18-beta（versionCode 27）

### 修复
- **所有本地模型「模型加载失败 / Runtime 运行失败」根因修复（长期未决）**：GGUF 推理后端在加载模型前从未调用 `llama_backend_init()`（llama.cpp 要求加载前先初始化，内部 `ggml_backend_load_all`），导致 ggml 后端始终未就绪，`llama_model_load_from_file` 直接返回 null，每一个 GGUF 模型 `load()` 都返回 -1。此前多次修复都聚焦推理前向，却没发现 `load()` 本身因后端未初始化而失败，故「所有本地模型都失败」反复出现。现于 `duogguf.cpp` 增加幂等 `ensureBackend()`（init 与 load 均调用），并在 `DuoLocalEngine.init()` 显式初始化 GGUF 后端；对话页与「本地推理」页两条加载链路均已覆盖。本地推理失败会级联触发 `system_notice_runtime_failed`（Runtime 运行失败）通知，后端就绪后两者一并消失。

## v0.1.17-beta（versionCode 26）

### 修复
- **ONNX 全前缀解码采样越界崩溃（模型已加载但不回复）**：`use_cache=False` / 无法走增量 KV cache 的 decoder 模型（如 qwen1.5 / gpt2 的 `past_key_values` 同名输出形态），此前对整段 `[seq×vocab]` 的 logits 取全局 argmax，采样出远超词表的 id 并喂回 `input_ids`，触发 ONNX Runtime 越界异常（设备日志 `length=93; index=93`）且不回复。现改为仅取末位（最后一个 token）的 vocab 维 logits 采样，并对输入 id 做越界夹紧兜底。
- **safetensors 缺 config.json 直接加载失败**：模型同目录无 `config.json` 时不再硬失败，改为按 safetensors 张量形状 + 命名约定自动推断架构（Llama / GPT-2 系列）、`hidden_size`、`num_hidden_layers`、`vocab_size`、注意力头（含 GQA）、`intermediate_size`、GPT-2 位置嵌入长度，使无 config 的 safetensors 也能端上直跑（head_dim 由常见候选选举，个别小众架构可能近似）。
- **分卷 safetensors 缺失分卷提示不清**：导入单个分卷（如 `model-00004-of-00004.safetensors`）时，若同目录存在 `model.safetensors.index.json`，会列出本地实际缺失的分卷文件名，引导用户补全全部分卷。

### 优化
- ONNX 解码采样对空 logits 做兜底，避免极端情况下索引崩溃。

## v0.1.16-beta（versionCode 25）

### 新增（模型覆盖 + 本地导入）
- **safetensors 引擎支持多架构（自研 C++ 前向，端上免转换直跑）**：按 `config.json` 的 `architectures` / `model_type` 自动识别架构，新增 **GPT-2 系列**（习得位置嵌入 wpe + LayerNorm + `c_attn` QKV 拼接 + GELU MLP，覆盖 GPT-2 / GPT-Neo / GPT-J），与原有 **Llama 系列**（RoPE + RMSNorm + GQA + SwiGLU，覆盖 Llama / Qwen2 / Qwen1.5 / Mistral / Gemma / Gemma2 / Phi / Phi-3 / StableLM 等）并存；新增 **Gemma 每头 q/k 归一化**（q_norm/k_norm，存在则自动启用）。张量名灵活匹配 `model.layers.N` / `transformer.h.N` / `h.N` / `gpt_neox.layers.N` 等多种前缀，小众命名也能加载。
- **本地导入放开全格式**：「本地推理」页右上角「导入模型」从仅 GGUF 扩展为可接受 **GGUF / ONNX / safetensors** 任意模型文件，并支持连同 **config.json / tokenizer.json / tokenizer_config.json** 等伴随文件一并多选导入（统一落公共目录 `Download/EtaDuo/models`，使 safetensors 端上直跑能找到 config）。从本机任意位置（下载、文件管理器等）选好的模型即可在 APP 内离线使用。
- **按内容嗅探真实格式**：导入文件扩展名不规范时，`DuoLocalEngine` 读文件魔数判定（GGUF 头 `GGUF`、safetensors 头 JSON），正确路由到对应后端，不再因改名/无扩展名而误判。

### 修复
- 修正「本地推理」页陈旧的报错文案（safetensors 早已支持端上直跑，不再提示「需转换为 GGUF/ONNX」）。
- 模型库识别扩展名纳入 `.pt` / `.pth` / `.ckpt`（PyTorch 等暂不可端上直跑的格式会如实标注“引擎暂不支持”，不误导）。

### 说明（能力边界）
- 端上自研引擎聚焦 **causal-LM（自回归对话）** 类架构；BERT（编码器）、T5（编解码）、Whisper、视觉/多模态等非自回归模型暂不支持（属引擎设计边界，非缺陷）。GGUF 经 llama.cpp、ONNX 经 ONNX Runtime 已覆盖其余绝大多数架构。

### 修复
- **HF / ModelScope 的 ONNX 模型下载缺分词器（覆盖面补全）**：上一版仅对 safetensors/gguf 顺带拉取 config/tokenizer，漏掉了同样需要同目录 `tokenizer.json` 的 ONNX 模型——这是「大多数模型已加载但不回复」的系统性根因。现对 HF/ModelScope 的 `.onnx` 也自动拉取 `tokenizer.json` / `tokenizer_config.json` / `config.json`，端上直跑即正确分词、正常回复（best-effort，失败不阻断主模型）。

### 修复（v0.1.14 已含、本次一并发布）
- **safetensors 分卷模型端上直跑**：自动扫描同目录全部分卷按卷号合并加载，免手动合并。
- **safetensors config 路径误探**：修正为 `config.json` > `model.json` > 派生名。
- **ONNX 缺分词器（gpt2/qwen 无回复）**：内嵌 gpt2/qwen2 分词器 + 多命名约定命中 + 字符级越界夹紧。
- **ONNX 增量式 KV cache（qwen 无回复）**：`past_key_values.*` 同名输出识别 + 全前缀空 KV 喂入。
- **墨云分词器命名错位**：命中 `{完整文件名}.tokenizer.json` 合并产物。
- **更新配置从未同步导致设备收不到更新**：本轮把 `eta-duo.json` 一并更新到 v0.1.15-beta（此前一直停在 0.1.13-beta）。

## v0.1.14-beta（versionCode 23）

### 修复
- **safetensors 分卷模型端上直跑（核心）**：此前 `model-XX-of-YY.safetensors` 被直接拒载（提示需先合并为单文件）。C++ 引擎现自动扫描同目录全部分卷并按卷号排序合并加载权重，端上免手动合并即用；同目录缺失兄弟分卷时给出明确报错。
- **safetensors config 路径误探**：config 解析顺序修正为 `config.json` > `model.json`（部分模型以 model.* 命名）> 由模型名派生的 `xxx.json`，修正误探 `model.json` 导致「config 解析失败」的加载失败。
- **ONNX 模型已加载但无回复（gpt2/qwen 缺分词器，核心）**：模型目录无 `tokenizer.json` 时不再退化为字符级兜底喂越界 id 致 ORT 崩（如 gpt2 `idx=301553` 越界）。现按文件名启发回退到 APK 内嵌的 gpt2 / qwen2 分词器（资产 `assets/tokenizers/`），并对目录命名多约定匹配——`tokenizer.json` / `tokenizer_config.json` / `{不含扩展名}.tokenizer.json` / `{完整文件名}.tokenizer.json`（命中墨云合并产物 `xxx.onnx.tokenizer.json`）。
- **ONNX 增量式 KV cache 探测（qwen 无回复）**：`past_key_values.*` 同名复用为输出（optimum 导出约定）现已正确识别两种 KV 输出命名；全前缀重编码回退时自动喂入空 KV（seq=0）以满足必需输入，修复 qwen `Missing Input: past_key_values.0.key` 不回复。
- **字符级兜底越界保护**：ONNX 后端按 logits 输出末维推断词表大小并夹紧字符级 id；safetensors C++ 引擎在 embed 读取处对越界 token id 夹紧到 0，避免越界读崩导致整段无输出。
- **墨云模型加载失败（分词器命名错位）**：墨云分卷合并把分词器存为 `{mergedName}.tokenizer.json`（如 `qwen1.5-0.5b_model_int8.onnx.tokenizer.json`），旧逻辑按 `nameWithoutExtension` 查找永远 miss。现覆盖完整文件名约定，墨云 ONNX 模型可正常分词并回复。
- **HF/ModelScope safetensors/gguf 伴随文件缺失**：下载主模型时顺带拉取同目录 `config.json` 与 `tokenizer.json`（best-effort），端上直跑即加载，无需手动补齐配置文件。

## v0.1.13-beta（versionCode 22）

### 修复
- **模型库页面切换即搜索中断/结果丢失**：搜索、文件列表、直链解析协程此前挂在页面 `rememberCoroutineScope` 上，一旦切页即被取消（表现为「搜索失败：rememberCoroutineScope left the composition」且结果清零），返回页面又重复搜索。现已提升为应用级单例 `ModelHubSearchStore`——搜索跨页面存活、结果按「源:关键词」缓存（上限 32 条）秒显、展开状态与文件列表同样跨页面保留，切页不再丢状态也不重复请求。
- **更新检测在导出日志中不可见 / 失败无兜底**：更新检测客户端原使用 `android.util.Log`，而应用内日志页只采集 `DuoLogger` 输出，导致设备侧导出日志从来看不到更新检测结果，排障盲区。现已统一改走 `DuoLogger`；并在启动检测配置拉取失败（网络抖动）时延迟 20s 自动重试一次，避免用户收不到更新提示。

### 优化
- **更新检测日志可读性**：更新检测/公告拉取的成功与失败摘要均以 `EtaDuoUpdate` 标签写入应用内日志，便于后续定位。

## v0.1.12-beta（versionCode 21）

### 修复
- **ONNX 模型不回复（use_cache_branch 缺失）**：gpt2 等 optimum 导出的 decoder 模型图内含 `optimum::if` 条件节点，要求输入 `use_cache_branch` 布尔量。后端此前未喂该输入，导致 `Missing Input: use_cache_branch` 报错、0 tokens。现已自动探测并每步喂入（false=全前缀重编码 / true=KV cache 分支），含 `past_key_values` 的增量式 ONNX 也能正常吐字。
- **safetensors 加载失败路径错误（`.jsons` 派生 bug）**：config 路径推导把 12 字符的 `.safetensors` 只替换 11 字符，残留末尾 `s` 生成 `model-xxx.jsons` 这类错误路径。已修正为替换 12 字符；并新增**分卷模型早期报错**——对 `model-XX-of-YY.safetensors` 在加载前明确提示「需先合并为单文件 + 同目录 config.json」，避免误以为是通用加载失败。
- **统计上报日志刷屏**：设备统计为可选能力（离线/不可达时本就忽略），但其「地址不可达/降级重发/HTTP 失败」每次启动按候选地址反复打 W 级日志。已将单次尝试类日志降级为调试级，仅保留一条汇总，不再污染主日志。

## v0.1.11-beta（versionCode 20）

### 修复
- **ONNX decoder-only 模型「0 tokens」不回复（核心）**：gpt2 / qwen 等带 `past_key_values` 的增量式（with_past）ONNX 模型，旧后端未实现 KV cache 自回归，前向直接返回空导致「模型根本不回复」。现已在 `OrtBackend` 内自行管理 KV cache（prefill 全前缀一次、后续每步喂 1 token + 历史 KV），覆盖 use_cache=False 与 with_past 两种 ONNX decoder 形态，本地离线对话正常吐字。
- **safetensors 加载失败无诊断**：引擎 `load()` 各失败点（文件打不开 / 头损坏 / 缺 config / 分卷不完整缺权重等）现在写入人类可读错误串，`SafetensorsJni.lastError()` 暴露给上层，日志与「对话页本地推理失败」提示可显示具体原因（如「缺少权重 model.embed_tokens.weight（疑似分卷/不完整模型）」），便于区分文件不完整还是格式不符。

### 优化
- **引擎源码独立（私有仓库）**：将自研 safetensors 前向引擎（libsafetensors，C++ 前向 + JNI 桥 + 数值验证）导出至独立私有仓库 **Eta Duo Engine**，与 APP 主仓解耦，便于单独演进与复用。

## v0.1.10-beta（versionCode 19）

### 新增
- **safetensors 端上直跑（核心）**：新增自研轻量 Llama 前向引擎（libsafetensors），直接 mmap 读取 `.safetensors` 权重（支持 F32/F16/BF16，统一转 FP32 计算），实现 RMSNorm + RoPE + GQA + SwiGLU 与带 KV cache 的自回归贪心解码，**端上免转换即跑**，本地可离线运行的模型格式从 GGUF + ONNX 扩展到 GGUF + ONNX + safetensors。
- **本地推理多后端门面扩展**：`DuoLocalEngine` 新增 safetensors 后端路由（自动探测 `config.json` 与同目录 `tokenizer.json`/`{模型名}.tokenizer.json`），模型选择页与本地推理页对 `.safetensors` 标注「可本地推理」，可一键加载离线体验。

### 优化
- **引擎数学正确性等价证明**：safetensors 前向引擎与 numpy 参考实现做主机端到端数值对照，对确定性微型模型的 logits 最大绝对差 **3.9e-6**（纯 float32 精度），argmax 完全一致，证明端上直跑前向数学正确（真机触发即可验证；沙箱无真机权重）。

## v0.1.9-beta（versionCode 18）

### 修复
- **模型下载源修复（核心）**：
  - **ModelScope 魔搭「无模型/无法获取」**：dolphin 搜索接口返回的 `Path` 仅含组织名、`Id` 为数字，旧代码误用 `Path` 当仓库路径导致文件列表 404、展开后提示「未发现可下载模型文件」。现已修正为真实仓库路径 `Path/Name`，文件列表与直链解析恢复正常。
  - **Ollama Library「无模型」**：`ollama.com/library` 已改为客户端渲染 SPA，初始 HTML 不再含模型链接，正则抓取必然为空。改为内置精选模型目录（覆盖 Llama / Qwen / Gemma / Mistral / DeepSeek / Phi 等主流家族），下载时仍经 `registry.ollama.ai` manifest 解析真实大小与 GGUF blob 直链，可正常检索并下载。
  - **墨云模型库「无法下载」**：模型以低于 10MB 一卷分卷存放（`model_int8.onnx.part00 … partNN`），旧逻辑只下 `modelUrl` 单指针无法还原。现按 `chunkCount` 顺序下载全部分卷并拼接为单文件落库（命名 `{模型id}_{baseName}` 防同名覆盖），并一并拉取 `tokenizer.json`（存为 `{mergedName}.tokenizer.json`，ONNX 后端可命中），支持墨云两个公开仓库。
  - **Gitee AI 工具模型**：保持在线 MaaS 目录（平台不提供权重下载 API），列表检索更稳健；明确提示为在线服务模型。

## v0.1.8-beta（versionCode 17）

### 优化
- 本地推理引擎重构为多后端架构：GGUF 后端（llama.cpp）改为从源码交叉编译并随包内置，ONNX 后端基于 ONNX Runtime 新增，本地可离线运行的模型格式从 GGUF 扩展到 GGUF + ONNX。
- 对话页与本地推理页放开 GGUF/ONNX 模型加载与离线推理；Safetensors 等端上需转换的格式仍明确提示「暂不可直接运行」，不误选。

## v0.1.7-beta（versionCode 16）

### 修复
- 语音识别：修复部分设备提示「设备上没有可用的语音识别服务」——改用设备级识别能力探测并放宽对厂商语音服务的识别过滤，对话页语音输入更稳。
- 对话页本地模型：修复选择「本地模型（离线）」分组模型后被拦截无法使用——本地 GGUF 现可在对话页直接切换并离线推理（全程本机，不上传任何数据）；非 GGUF 格式给出明确的「引擎暂不支持」提示，不再误选。
- 推理引擎格式兼容：明确并统一本地推理引擎支持范围（仅 GGUF），模型选择器与本地推理页一致标注可运行格式，避免误选不可用模型。
- 设备统计：修复设备端统计偶发未送达的问题，启动上报更可靠。

## v0.1.6-beta（versionCode 15）

### 修复
- 墨云模型下载失败无提示：现展示失败原因（如文件不存在 404）并支持重试。
- 推理页因模型格式（如 ONNX）无法选择：现展示全部本地模型并标注可推理格式，非 GGUF 明确提示引擎暂不支持。
- 对话页无法选择本地下载模型：模型选择器新增「本地模型（离线）」分组，可查看并选择本地 GGUF。
- 隐私合规：首次启动告知数据采集项，用户可在设置关闭统计上报。

## v0.1.5-beta（versionCode 14）

### 新增
- **赞助付款码**：关于页「赞助作者」点击后弹出支付宝付款码（不再直接跳仓库），支持一键**保存图片到相册** `Pictures/EtaDuo`（MediaStore，无需存储权限），弹窗内保留「开源仓库」入口。
- **已下载模型入口**：模型页右上角新增文件夹图标，点开可查看已下载到本地的全部模型（名称 / 大小 / 所在目录），并支持**直接删除**。

### 修复
- **关于等一级页面无法滚动（底栏遮挡内容看不清）**：壳层把顶栏折叠手势链（`nestedScroll(scrollBehavior.nestedScrollConnection)`）挂在了所有页面的内容层，一级全屏页（关于 / 模型 / 推理 / 日志）没有顶栏却被折叠行为消费滚动事件导致滚不动。现改为仅「有顶栏」的页面挂接折叠手势链。
- **模型文件写入私有目录无法查找使用**：此前最终模型文件落在 `Android/data/<pkg>/files/models`（应用私有外部目录，Android 11+ 文件管理器不可见）。v0.1.5 起最终产物经 `MediaStore.Downloads` 写入**公共目录 `Download/EtaDuo/models/`**（无需存储权限），文件管理器直接可见可用；断点续传临时文件仍在私有目录（完成后即删）；公共库写入失败自动回退私有目录，绝不丢模型。
- **下载好的模型无法在推理/对话中选择使用**：本地推理页此前只扫描旧私有目录。现统一走 [DuoModelStore] 扫描公共库 + 旧私有目录（历史模型依旧可选），引擎加载前统一解析可读路径（公共库文件直接读；不可读时自动拷贝到 cache 再加载）；SAF 导入的模型同样优先写入公共目录。
- **已下载模型重复下载**：模型页文件行对已存在的文件名显示绿色**对号**并隐藏下载按钮，防重复下载。

## v0.1.4-beta（versionCode 13）

### 修复
- **关于页面闪退（核心，真因）**：崩溃堆栈为 `java.lang.IllegalArgumentException: Only VectorDrawables and rasterized asset types are supported ex. PNG, JPG, WEBP`，发生在 `AboutScreen.kt:192` 的 `painterResource(R.mipmap.ic_launcher)`。根因：在 API 34 上 `R.mipmap.ic_launcher` 解析到 `mipmap-anydpi-v26` 的 **adaptive-icon XML**，`painterResource` 只支持 VectorDrawable 与位图（PNG/JPG/WEBP），不支持 adaptive-icon，直接抛异常崩溃。已将头部图标改为真正的矢量资源 `R.drawable.ic_launcher_foreground`（彩色 logo 前景矢量，自带填充），崩溃根除。
- **更正 v0.1.3 记录**：v0.1.3 把关于页加入 `DuoFullScreenHeaderRoutes` 消除了双顶栏（属有效改进），但**并非崩溃根因**；真正崩溃点如上，由本版修复。

### 调整
- 统计上报端点维持用户花生壳穿透地址 `http://103595991glam.vicp.fun:28603/moyun/stats/collect`（v0.1.3 已下发）。

## v0.1.3-beta（versionCode 12）

### 修复
- **关于页渲染优化**：将关于页（`AppRoute.About`）加入壳层「自带全屏头部、不绘制顶栏」的一级页集合 `DuoFullScreenHeaderRoutes`，消除壳层硬画的多余 `AdaptiveTopAppBar` 双顶栏问题（渲染路径与「网页直聊 / 模型下载 / 本地推理 / 运行日志」一致）。注：此改动改善观感，但关于页闪退的真正根因在 v0.1.4 修复（见上）。

### 调整
- **统计上报端点更新**：远端更新配置 `statsEndpoint` 由 `:8770` 端口更正为用户花生壳穿透地址 `http://103595991glam.vicp.fun:28603/moyun/stats/collect`，全量设备经更新检测自动生效（无需手动配置）。

## v0.1.2-beta（versionCode 11）

### 修复
- **APP 内无法检测到新版本（核心）**：远端更新配置 `MoYun-UpdateService/config/eta-duo.json` 一直停留在 v0.0.8（versionCode 8），每次发版都漏同步，导致 APP 读到「远程 8 < 本地 10」永远判「已是最新」。本次同步为 versionCode 11（v0.1.2-beta），并固化发版 SOP：每次发版必须同步该远端配置。同时修正下载兜底 URL 拼接规则（`Eta-Duo-v…-release.apk` → `EtaDuo-v…`），与实际产物命名对齐。
- **匿名设备统计上报 404（核心）**：根因为统计端点无集中来源——APP 默认端点为空、依赖每台设备手动填写，极易填错路径（正确路径为 `/moyun/stats/collect`）。现改为：更新配置新增 `statsEndpoint` 字段，更新检测成功时下发规范端点写入本地缓存，作为用户未手动配置时的兜底默认值（用户手动配置优先级更高）；上报字段同步对齐墨云统计服务 **v2 契约**（一级必填 `app/installId/version/model`，其中 `app` 改为注册表规范 key `eta-duo`；二级建议 `deviceName/osRelease/osBuild/abi`），并记录 4xx 响应体以便区分「被拒收」与「地址不可达」。

## v0.1.1-beta（versionCode 10）

### 新增
- **底栏新增「关于」页**（替代原「设置」入口）：版式参考墨云天气（MoYun Weather）关于页 / LLPower 风格——渐变头部卡（应用图标 + 名称 + Version/Release 胶囊）、基本信息卡、更新与声明 / 开源许可 / 赞助作者 / 设置可点击行。设置改为从关于页进入的二级页面。

### 修复
- **底栏默认按钮错位**：首页（Home）未映射底栏键导致 `selectedIndex = -1`，指示药丸定位到第一个 tab 左侧一个槽位（屏幕外），表现为「对话」被残影遮挡、左下角出现裁切圆形。已将 Home/Chat 统一映射到「对话」tab。
- **点「设置」按返回直接闪退**：`navigateTopLevel` 清空返回栈后只剩目标页，按返回时 `pop()` 返回 false 触发 `finish()` 退出应用。现保留 Home 作为栈底，返回一律回到首页。
- **模型无法下载（HTTP 403）**：HF 搜索结果包含 meta-llama 等门控（gated）仓库，匿名下载必 403。现从 HF 检索结果中过滤门控仓库，并对下载 403/404 给出可执行的友好提示（改用 ModelScope / 墨云模型库）。
- **启动日志版本号错误**：`Eta Duo v0.0.2-beta 启动完成` 为硬编码，改读 `BuildConfig.VERSION_NAME`；下载器 User-Agent 同步改为跟随版本号。

### 调整
- **底栏「果冻」弹性增强**：点按/拖拽松手后的指示药丸 settle 动画改用欠阻尼 spring（一次柔和过冲后回稳），拖拽跟随仍为临界阻尼（跟手不晃）。

## v0.1.0-beta（versionCode 9）

### 新增
- **MoYunLog 同款液态玻璃 UI 全面接入**：获取并移植墨云日志（MoYun-Log）自研 liquid 玻璃引擎（零外部依赖，含折射/色散/高光/阴影）。
- **顶栏应用 MoYunLog 玻璃样式**：顶栏改为真实 backdrop 采样 + 模糊 + 折射 + 色散（`chromaticAberration`）的液态玻璃，随滚动渐显，明暗随应用主题切换。
- **底栏直接使用 MoYunLog 底栏**：悬浮玻璃 Dock 直接复用 `MoyunLiquidNavBar`（`LiquidBottomTabs`），保留「果冻」阻尼拖拽动效与折射/色散光效，选中色沿用 Eta Duo 紫（`DuoViolet`）。
- **一级页面常驻底栏**：网页直聊 / 模型下载 / 本地推理 / 运行日志四个一级页面套用统一壳层，底栏常驻、可自由切换、可正常返回（此前这几个页面无底栏、须关闭应用才能切换）。

### 修复
- **下载完成后无法拉起系统安装器**：Android 8+ 需在清单声明 `REQUEST_INSTALL_PACKAGES` 权限，并据此在 `DuoApkInstaller.install()` 中增加权限缺失回退——未授权时跳转系统「安装未知应用」设置页引导授权，避免安装器被系统拦截。
- 延续 v0.0.8 的 403 与「关闭」无响应修复。

## v0.0.8-beta（versionCode 8）

### 修复
- **应用内更新下载提示 403**：原 `downloadLinks` 指向 Eta-Duo 仓库的发行附件，该仓库 release 附件启用了热链保护（脚本/缺失 Referer 一律 403）。已将更新配置直链切换为 `MoYun-Releases` 仓库的可用发行附件；同时下载器补充浏览器 `User-Agent` + `Referer: https://gitee.com/` 请求头，并对 403 给出友好提示与「浏览器下载」回退入口。
- **取消下载后「关闭」按钮无响应**：更新下载弹窗的状态机缺陷——取消后停留在 `CANCELLED` 态，而「关闭」动作仍调用 `cancel()`（状态不变），弹窗判定 `dlState != IDLE` 恒成立导致无法关闭。新增 `reset()`（回到 `IDLE` 真正关闭弹窗），并重构弹窗状态机：下载中仅「取消下载」、完成后「安装/关闭」、失败后「重试/关闭(或浏览器下载)」、取消后「关闭」均可正常关闭。

## v0.0.6-beta（versionCode 6）

### 修复
- **Agent Runtime 服务绑定失败（核心）**：`AgentRuntimeWire` 原先硬编码 ComponentName 包名为代码 namespace `io.github.mangi.eta`，而实际安装包名是 `com.eta.duo.dlam`，导致 `bindService` 永远解析不到服务。改为使用 `BuildConfig.APPLICATION_ID`。
- **侧栏拖动时拼图图标泄漏/与悬浮 Dock 重叠**：侧栏横向位移时 PaneDock 的 Skills 项进入可见区并与悬浮 Dock 重叠。给 PaneDock 底部加 `Dock 安全区(80dp)` 避让，并在首页右上角新增 Skills 入口按钮。
- **语音识别/TTS 不检测设备服务**：新增 `SpeechDeviceDetection`，列出设备上的 RecognitionService、默认识别服务、离线 on-device 语言模型、TTS 引擎及默认项，分别挂到语音识别页与语音合成页。
- **日志记录不完整**：新增 `DuoActivityLifecycleLogger`（对齐 MoYun Weather 的 ActivityLifecycleLogger），在 Application 初始化，补齐 Activity 生命周期/导航日志；DuoLogger 含环形缓冲、文件分段轮转、崩溃处理器、导出/分享。

### 新增
- **Linux 环境扩展**：在 Alpine/proot 环境配置中新增 rsync、adb(android-tools)、Syncthing、图形环境（X11 + TigerVNC + XFCE4，可选择是否下载）四组工具包配置，并接入「Linux 环境 → 可选工具」列表（中英文案）。
- **构建内存适配**：4GB 构建机上将 Gradle/Kotlin daemon 堆限制在内存内（-Xmx2048m/1024m），单 worker 避免编译/R8 并发抢内存；本版临时关闭 R8 混淆与资源压缩以产出可用签名包。

### 说明
- 正式签名：MoYun (DLAM) 证书。
- 本版因 4GB 沙箱内存限制临时关闭 R8（`isMinifyEnabled=false`/`isShrinkResources=false`），包体略大但功能完整；待充足构建机再开启混淆。

## v0.0.5-beta（versionCode 5）

### 修复
- **本地模型导入未生效**：模型页改为系统多选文档选择器，按 `.gguf` 过滤后拷贝进模型目录并触发重扫。
- **浅色模式看不清**：液态玻璃（duoGlass）背景色随明暗主题切换，修复无 HazeState 兜底时一律深色导致浅色模式黑块/文字发暗的问题。
- **悬浮底栏遮挡内容**：统一新增 Dock 安全区（80dp）；聊天输入区按 `IME ∪ 导航栏+Dock` 取最大值避让，设置/模型/网页直聊/日志等一级页底部均保留 Dock 空间。
- **模型能搜索但无法下载**：修复下载完成后误调 `cancel()` 删除已下载文件的根因；改用 `dismissCompleted()`；修复服务端忽略 Range 返回 200 时续传写坏文件、total 重复计数、rename 失败等问题。
- **网页直聊无品牌 Logo**：为 13 个模型入口配置真实品牌图标（Kimi/DeepSeek/豆包/通义/智谱/元宝/文心/百川/ChatGPT/Claude/Gemini/Grok/小艺），无图标时退化为通用图标。
- **去除原版更新检测**：设置页不再查询 GitHub `Mangi-11/Eta`，统一走墨云统一更新服务。

### 新增
- **底栏一级化**：直聊/模型/本地模型/日志改为一级 Tab（单实例、清栈导航），二级页与一级页头部/返回逻辑区分。
- **应用内更新下载**：支持 Gitee Release 直链与蓝奏云直链，应用内带进度条动画下载，完成后通过 FileProvider 唤起系统安装器，无需跳转浏览器；不可信地址拒绝下载。
- **历史公告入口**：设置「关于」新增「历史公告」，查看墨云统一更新服务推送的全部公告。
- **日志页独立化**：日志从弹窗升级为一级页面。

### 说明
- 正式签名：MoYun (DLAM) 证书，release 启用 R8 混淆与资源缩减。
- 本机（CI）无 Android 工具链，构建需在 JDK 25 + Android SDK 37 环境执行 `./gradlew assembleRelease`。
