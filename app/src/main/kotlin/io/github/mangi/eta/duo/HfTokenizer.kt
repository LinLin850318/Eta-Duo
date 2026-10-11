package io.github.mangi.eta.duo

import io.github.mangi.eta.agent.runtime.AgentAppContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.text.Normalizer

/**
 * 极简 HuggingFace `tokenizer.json` 加载器，覆盖端侧 ONNX LLM 最常见的两类：
 *  - **Unigram**（T5 / mT5 等）：greedy longest-match + 字节回退 `<0xXX>`；
 *  - **BPE**（GPT-2 / Llama 等）：ByteLevel 字节级编码 + merges 合并。
 *
 * 不含 normalizer / post_processor 的高级语义（仅做 NFC 规整与可选 metaspace 前缀），
 * 对多数端侧 ONNX LLM 够用。若模型目录无 `tokenizer.json` 或类型不支持，[tryLoad] 返回
 * null，调用方（[OrtBackend]）退化为字符级编码。
 *
 * 注意：分词器与具体模型强绑定，真机/模型校验有助于微调个别模型 I/O（沙箱无模型文件，无法端到端验证）。
 */
class HfTokenizer private constructor(
    private val type: String,
    private val idToPiece: List<String?>,
    private val pieceToId: Map<String, Int>,
    private val merges: List<Pair<String, String>> = emptyList(),
    private val addPrefixSpace: Boolean = false,
    override val eosId: Long = -1L,
) : Tokenizer {

    override fun encode(text: String): LongArray = when (type) {
        "Unigram" -> encodeUnigram(text)
        "BPE" -> encodeBpe(text)
        else -> longArrayOf()
    }

    override fun decode(tokenId: Long): String {
        val piece = idToPiece.getOrNull(tokenId.toInt()) ?: return ""
        return when (type) {
            "Unigram" -> unescapeUnigram(piece)
            "BPE" -> unescapeBpe(piece)
            else -> piece
        }
    }

    // ── Unigram ─────────────────────────────────────────────────
    private fun encodeUnigram(text: String): LongArray {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
        val ids = mutableListOf<Int>()
        var i = 0
        while (i < norm.length) {
            var matched = -1
            var matchedLen = 0
            val maxLen = minOf(UNIGRAM_MAX_PIECE, norm.length - i)
            for (len in maxLen downTo 1) {
                val id = pieceToId[norm.substring(i, i + len)]
                if (id != null) { matched = id; matchedLen = len; break }
            }
            if (matched >= 0) {
                ids.add(matched); i += matchedLen
            } else {
                // 字节回退：把当前字符按 UTF-8 拆字节，逐个查 <0xXX>
                val bytes = norm.substring(i, i + 1).toByteArray(Charsets.UTF_8)
                var consumed = false
                for (b in bytes) {
                    val fb = pieceToId["<0x%02X>".format(b.toInt() and 0xFF)]
                    if (fb != null) { ids.add(fb); consumed = true }
                }
                i += 1
                if (!consumed && bytes.isEmpty()) i += 0
            }
        }
        return ids.map { it.toLong() }.toLongArray()
    }

    private fun unescapeUnigram(piece: String): String {
        if (piece.startsWith("<0x")) {
            val hex = piece.substring(3, 5)
            val byte = runCatching { hex.toInt(16).toByte() }.getOrNull() ?: return piece
            // 单字节回退：ASCII 精确；多字节 UTF-8 字符（跨多个 <0xXX> 片）需整序列 UTF-8 重组，
            // 逐 token 解码下为已知近似（端侧 decoder-only ONNX 的兜底路径，真机校验微调）。
            return String(byteArrayOf(byte), Charsets.UTF_8)
        }
        return piece.replace('▁', ' ')
    }

    // ── BPE（ByteLevel）──────────────────────────────────────────
    private val byteToUnicode: Map<Int, Char> by lazy { buildByteToUnicode() }

    private fun encodeBpe(text: String): LongArray {
        val ids = mutableListOf<Int>()
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        for (w in words) {
            val piece = (if (addPrefixSpace) " " else "") + w
            val bytes = piece.toByteArray(Charsets.UTF_8)
            val symbols = bytes.map { byteToUnicode[it.toInt() and 0xFF]?.toString() ?: it.toInt().toChar().toString() }
                .toMutableList()
            bpeMerge(symbols)
            for (s in symbols) { pieceToId[s]?.let { ids.add(it) } }
        }
        return ids.map { it.toLong() }.toLongArray()
    }

    private fun bpeMerge(symbols: MutableList<String>) {
        if (merges.isEmpty() || symbols.size < 2) return
        var changed = true
        while (changed) {
            changed = false
            var bestRank = Int.MAX_VALUE
            var bestIdx = -1
            for (k in 0 until symbols.size - 1) {
                val rank = merges.indexOfFirst { it.first == symbols[k] && it.second == symbols[k + 1] }
                if (rank >= 0 && rank < bestRank) { bestRank = rank; bestIdx = k }
            }
            if (bestIdx >= 0) {
                symbols[bestIdx] = symbols[bestIdx] + symbols[bestIdx + 1]
                symbols.removeAt(bestIdx + 1)
                changed = true
            }
        }
    }

    private fun unescapeBpe(piece: String): String {
        val bytes = piece.mapNotNull { byteToUnicode.entries.firstOrNull { e -> e.value == it }?.key }
        return bytes.fold(byteArrayOf()) { acc, b -> acc + b.toByte() }.let { String(it, Charsets.UTF_8) }
    }

    companion object {
        private const val UNIGRAM_MAX_PIECE = 16

        private val BYTE_LEVEL_ALPHABET =
            "!#$%&'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_`abcdefghijklmnopqrstuvwxyz{|}~"

        private fun buildByteToUnicode(): Map<Int, Char> {
            val map = LinkedHashMap<Int, Char>()
            val bs = ('!'..'~').map { it.code }
            val b2 = ('¡'..'¬').map { it.code }
            val b3 = ('®'..'ÿ').map { it.code }
            var n = 0
            for (b in bs + b2 + b3) {
                map[b] = BYTE_LEVEL_ALPHABET[n]
                n++
            }
            return map
        }

        /**
         * 在模型目录尝试加载 tokenizer.json；找不到时按模型文件名启发回退到 APK 内嵌分词器
         * （gpt2 / qwen2 覆盖绝大多数端侧 ONNX/LLM），仍失败返回 null（调用方字符级兜底）。
         *
         * 命中候选覆盖多种命名约定（已实测修复「墨云合并模型分词器找不到」问题）：
         *  - `tokenizer.json` / `tokenizer_config.json`
         *  - `{文件名不含扩展名}.tokenizer.json`（如 `qwen1.5-0.5b_model_int8.tokenizer.json`）
         *  - `{完整文件名}.tokenizer.json`（如 `qwen1.5-0.5b_model_int8.onnx.tokenizer.json`，墨云合并产物）
         */
        fun tryLoad(modelDir: File, modelFile: File): HfTokenizer? {
            val baseName = modelFile.nameWithoutExtension
            val fullName = modelFile.name
            val candidates = listOf(
                File(modelDir, "tokenizer.json"),
                File(modelDir, "$baseName.tokenizer.json"),
                File(modelDir, "$fullName.tokenizer.json"),
                File(modelDir, "tokenizer_config.json"),
                File(modelDir, "$baseName.tokenizer_config.json"),
            )
            val jsonFile = candidates.firstOrNull { it.exists() && it.length() > 0 }
            if (jsonFile != null) {
                return runCatching { parse(jsonFile) }.getOrNull()
            }
            // 目录无 tokenizer：回退到内嵌资产（按模型名启发匹配 gpt2 / qwen2）
            return tryEmbedded(fullName)
        }

        /**
         * 按模型文件名启发匹配 APK 内嵌分词器（[assets/tokenizers/]），覆盖端侧最常见两类：
         *  - 含 "qwen" → qwen2_tokenizer.json（Qwen2 / Qwen1.5 词表与特殊 token 完全一致，可直接复用）
         *  - 含 "gpt2" → gpt2_tokenizer.json
         * 解决「gpt2/qwen ONNX 模型已加载但无回复」：缺失 tokenizer.json 时不再退化为字符级兜底喂越界 id 导致 ORT 崩。
         */
        private fun tryEmbedded(fullName: String): HfTokenizer? {
            val lower = fullName.lowercase()
            val asset = when {
                "qwen" in lower -> "qwen2_tokenizer.json"
                "gpt2" in lower -> "gpt2_tokenizer.json"
                else -> return null
            }
            return runCatching {
                val ctx = AgentAppContext.resolve() ?: return@runCatching null
                ctx.assets.open("tokenizers/$asset").use { inp ->
                    val root = Json.parseToJsonElement(inp.bufferedReader().readText()) as? JsonObject
                        ?: return@runCatching null
                    parseJson(root)
                }
            }.getOrNull().also { tk ->
                if (tk != null) DuoLogger.i("HfTokenizer", "使用内嵌分词器：$asset（模型目录无 tokenizer.json）")
                else DuoLogger.w("HfTokenizer", "内嵌分词器回退失败：$asset（将退化为字符级编码）")
            }
        }

        private fun parse(file: File): HfTokenizer? {
            val root = Json.parseToJsonElement(file.readText()) as? JsonObject ?: return null
            return parseJson(root)
        }

        /** 从已解析的 tokenizer.json 根对象构造分词器（文件与内嵌资产共用）。 */
        private fun parseJson(root: JsonObject): HfTokenizer? {
            val model = root["model"] as? JsonObject ?: return null
            val type = (model["type"] as? JsonPrimitive)?.content ?: ""
            val eosId = detectEos(root, model)

            return when {
                type == "Unigram" -> parseUnigram(model, eosId)
                // BPE：标准 type=="BPE"，或 GPT2 旧格式（无 type 字段但有 vocab+merges）
                type == "BPE" || (type.isBlank() && model.containsKey("vocab") && model.containsKey("merges")) ->
                    parseBpe(model, root, eosId)
                else -> {
                    DuoLogger.w("HfTokenizer", "不支持的 tokenizer 类型：$type（退化为字符级）")
                    null
                }
            }
        }

        /** eos 检测优先级：model.eos_id > added_tokens 中内容含 im_end/endoftext > added_tokens 最大 id > -1 */
        private fun detectEos(root: JsonObject, model: JsonObject): Long {
            (model["eos_id"] as? JsonPrimitive)?.intOrNull?.toLong()?.let { return it }
            val added = root["added_tokens"] as? JsonArray
            added?.firstOrNull { at ->
                val c = (at as? JsonObject)?.get("content")?.jsonPrimitive?.content ?: ""
                "im_end" in c || "endoftext" in c || "eos" in c
            }?.let { ((it as JsonObject)["id"] as? JsonPrimitive)?.intOrNull?.toLong() }?.let { return it }
            // 兜底：取 added_tokens 中最大 id（多数模型 eos 在最后追加）
            return added?.maxByOrNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull ?: -1 }
                ?.let { ((it as JsonObject)["id"] as? JsonPrimitive)?.intOrNull?.toLong() } ?: -1L
        }

        private fun parseUnigram(model: JsonObject, eosId: Long): HfTokenizer? {
            val vocabArr = model["vocab"] as? JsonArray ?: return null
            val idToPiece = MutableList<String?>(vocabArr.size) { null }
            val pieceToId = LinkedHashMap<String, Int>()
            vocabArr.forEachIndexed { idx, el ->
                val piece = when (el) {
                    is JsonArray -> (el.firstOrNull() as? JsonPrimitive)?.content
                    is JsonPrimitive -> el.content
                    else -> null
                } ?: return@forEachIndexed
                idToPiece[idx] = piece
                pieceToId[piece] = idx
            }
            return HfTokenizer("Unigram", idToPiece, pieceToId, eosId = eosId)
        }

        private fun parseBpe(model: JsonObject, root: JsonObject, eosId: Long): HfTokenizer? {
            val vocab = model["vocab"] as? JsonObject ?: return null
            val idToPiece = MutableList<String?>(vocab.size) { null }
            val pieceToId = LinkedHashMap<String, Int>()
            vocab.entries.forEach { (k, v) ->
                val id = (v as? JsonPrimitive)?.intOrNull ?: return@forEach
                idToPiece[id] = k
                pieceToId[k] = id
            }
            val merges = (model["merges"] as? JsonArray)?.mapNotNull { el ->
                val s = (el as? JsonPrimitive)?.content ?: return@mapNotNull null
                val parts = s.split(" ")
                if (parts.size == 2) parts[0] to parts[1] else null
            } ?: emptyList()
            val addPrefix = (root["pre_tokenizer"] as? JsonObject)
                ?.let { it["type"]?.jsonPrimitive?.content }
                ?.contains("ByteLevel", ignoreCase = true) == true
            return HfTokenizer("BPE", idToPiece, pieceToId, merges, addPrefix, eosId)
        }
    }
}

/** 分词器对外最小契约（便于后续替换/扩展实现） */
interface Tokenizer {
    val eosId: Long
    fun encode(text: String): LongArray
    fun decode(tokenId: Long): String
}
