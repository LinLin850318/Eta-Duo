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
 * 极简 HuggingFace `tokenizer.json` 加载器，覆盖端侧 ONNX/safetensors LLM 最常见的三类：
 *  - **Unigram**（T5 / mT5 等）：greedy longest-match + 字节回退 `<0xXX>`；
 *  - **BPE**（GPT-2 / Llama / Qwen2 等）：ByteLevel 字节级编码 + merges 合并；
 *  - **WordPiece**（BERT / DistilBERT / Electra / RoBERTa 等）：Basic+BertPreTokenizer 简化切分 + 子词匹配。
 *
 * 不含 normalizer / post_processor 的高级语义（仅做 NFC 规整与可选 metaspace 前缀），
 * 对多数端侧模型够用。若目录无 `tokenizer.json` 或类型不支持，[tryLoad] 返回 null，调用方退化为字符级编码。
 *
 * 注意：分词器与具体模型强绑定，真机 / 模型校验有助于微调个别模型 I/O（沙箱无模型文件，无法端到端验证）。
 */
class HfTokenizer private constructor(
    private val type: String,
    private val idToPiece: List<String?>,
    private val pieceToId: Map<String, Int>,
    private val merges: List<Pair<String, String>> = emptyList(),
    private val addPrefixSpace: Boolean = false,
    override val eosId: Long = -1L,
) : Tokenizer {

    /** 分词器词表大小（idToPiece 覆盖的最大 id + 1 近似），用于与模型 logits 词表做一致性校验。 */
    override val vocabSize: Int
        get() = idToPiece.size

    override fun encode(text: String): LongArray = when (type) {
        "Unigram" -> encodeUnigram(text)
        "BPE" -> encodeBpe(text)
        "WordPiece" -> encodeWordPiece(text)
        else -> longArrayOf()
    }

    /** 字节级 token 可能把一个 UTF-8 汉字拆到多个 token，必须跨 token 累积后再解码。 */
    private val pendingBytes = java.io.ByteArrayOutputStream()

    @Synchronized
    override fun decode(tokenId: Long): String {
        val piece = idToPiece.getOrNull(tokenId.toInt()) ?: return ""
        return when (type) {
            "Unigram" -> {
                if (piece.startsWith("<0x")) {
                    val b = runCatching { piece.substring(3, 5).toInt(16).toByte() }.getOrNull()
                    if (b != null) appendUtf8Bytes(byteArrayOf(b)) else piece
                } else {
                    val head = drainPendingUtf8()
                    head + piece.replace('▁', ' ')
                }
            }
            "BPE" -> appendUtf8Bytes(bpeBytes(piece))
            "WordPiece" -> piece.replace("##", "")
            else -> piece
        }
    }

    /** BPE 词表里的 byte-level 字符还原成原始字节。 */
    private fun bpeBytes(piece: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (ch in piece) {
            val b = byteToUnicode.entries.firstOrNull { it.value == ch }?.key
            if (b != null) out.write(b) else out.write(ch.toString().toByteArray(Charsets.UTF_8))
        }
        return out.toByteArray()
    }

    /** 追加字节并只吐出完整的 UTF-8 前缀，残缺尾字节留到下一个 token。 */
    private fun appendUtf8Bytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        pendingBytes.write(bytes)
        val all = pendingBytes.toByteArray()
        var cut = all.size
        while (cut > 0) {
            val s = String(all, 0, cut, Charsets.UTF_8)
            if (!s.contains('\uFFFD')) {
                pendingBytes.reset()
                if (cut < all.size) pendingBytes.write(all, cut, all.size - cut)
                return s
            }
            cut--
        }
        return ""
    }

    private fun drainPendingUtf8(): String {
        if (pendingBytes.size() == 0) return ""
        val all = pendingBytes.toByteArray()
        pendingBytes.reset()
        return appendUtf8Bytes(all)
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

    // ── WordPiece（BERT 系）─────────────────────────────────────
    private fun encodeWordPiece(text: String): LongArray {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC)
        val ids = mutableListOf<Int>()
        for (word in bertTokenize(norm)) {
            if (pieceToId.containsKey(word)) { ids.add(pieceToId[word]!!); continue }
            // WordPiece 子词拆分：首个子词无 ## 前缀，后续子词加 ## 前缀
            var i = 0
            val n = word.length
            while (i < n) {
                var j = n
                var matched: String? = null
                while (j > i) {
                    val cand = if (i == 0) word.substring(i, j) else "##" + word.substring(i, j)
                    if (pieceToId.containsKey(cand)) { matched = cand; break }
                    j--
                }
                if (matched != null) {
                    ids.add(pieceToId[matched]!!); i = j
                } else {
                    // 未登录字符：用 [UNK]（缺失则按单字符跳过，避免崩溃）
                    val unk = pieceToId["[UNK]"]
                    if (unk != null) { ids.add(unk) }
                    i++
                }
            }
        }
        return ids.map { it.toLong() }.toLongArray()
    }

    /** BertPreTokenizer 简化：按空白切分；ASCII 字母数字连写；CJK 与标点按单字符切分。 */
    private fun bertTokenize(text: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        fun flush() { if (sb.isNotEmpty()) { out.add(sb.toString()); sb.clear() } }
        for (ch in text) {
            when {
                ch.isWhitespace() -> flush()
                (ch.isLetterOrDigit() && ch.code < 0x2E80) || ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' -> sb.append(ch)
                ch.code > 0x2E80 -> sb.append(ch) // CJK / 全角：整词尝试，WordPiece 会再拆单字
                else -> { flush(); out.add(ch.toString()) } // 标点单独成 token
            }
        }
        flush()
        return out
    }

    companion object {
        private const val UNIGRAM_MAX_PIECE = 16

        /**
         * 标准 GPT-2 字节级编码（byte-level encoding）：把 256 个字节映射到 256 个互不相同的 Unicode 字符。
         * 可打印 ASCII（33..126）+ 扩展段（161..172、174..255）直接用，其余字节用 0x100+n 范围内的字符补齐，
         * 合计正好 256 项。
         *
         * 此前实现只生成了约 94 项（仅可打印段），当映射字节索引 n 超过字母表长度时 `charAt(n)` 越界，
         * 抛 `StringIndexOutOfBoundsException(length=93; index=93)`，导致所有 BPE 分词器（gpt2/qwen/llama 等）
         * 一编码就崩 —— 这是「本地模型推理失败」长期 bug 的根因。
         */
        private fun buildByteToUnicode(): Map<Int, Char> {
            val byteList = mutableListOf<Int>()
            byteList += ('!'..'~').map { it.code }   // 33..126，94 个可打印 ASCII
            byteList += ('¡'..'¬').map { it.code }   // 161..172
            byteList += ('®'..'ÿ').map { it.code }   // 174..255
            val charList = byteList.toMutableList()
            var n = 0
            for (b in 0 until 256) {
                if (b !in byteList) {
                    byteList.add(b)
                    charList.add(256 + n)
                    n++
                }
            }
            val map = LinkedHashMap<Int, Char>(256)
            for (i in byteList.indices) {
                map[byteList[i]] = charList[i].toChar()
            }
            return map
        }

        /**
         * 在模型目录尝试加载 tokenizer.json；找不到时按模型文件名启发回退到 APK 内嵌分词器
         * （gpt2 / qwen2 覆盖绝大多数端侧 ONNX/LLM），仍失败返回 null（调用方字符级兜底）。
         *
         * @param expectedVocab 模型 logits 词表大小（>0 时启用一致性校验）。多个模型常共用同一
         *   `models/` 目录，目录级 `tokenizer.json` 可能是别的模型的词表；若其词表与 [expectedVocab]
         *   不符，则判定为张冠李戴，弃之并回退内嵌分词器（根治「用错词表解码 → 乱码 + EOS 越界」）。
         */
        fun tryLoad(modelDir: File, modelFile: File, expectedVocab: Int = 0): HfTokenizer? {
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
                val tk = runCatching { parse(jsonFile) }.getOrNull()
                // 词表一致性校验：目录分词器与模型词表量级不符 → 弃用，回退内嵌。
                // 用容差（±50% 量级）而非精确相等：qwen 模型 logits 词表 151936 与 tokenizer.json 词表
                // 151643 存在 padding 差，精确相等会误杀正确分词器；而 128k 词表喂给 50k 的 gpt2 属量级错误。
                if (tk != null && vocabMismatch(tk.vocabSize, expectedVocab)) {
                    DuoLogger.w(
                        "HfTokenizer",
                        "目录分词器 ${jsonFile.name} 词表=${tk.vocabSize} 与模型词表=$expectedVocab 量级不符，" +
                            "判定为张冠李戴，回退内嵌分词器",
                    )
                } else if (tk != null) {
                    return tk
                }
            }
            val embedded = tryEmbedded(fullName)
            // 内嵌分词器同样校验词表，避免用错内嵌资产
            if (embedded != null && vocabMismatch(embedded.vocabSize, expectedVocab)) {
                DuoLogger.w(
                    "HfTokenizer",
                    "内嵌分词器词表=${embedded.vocabSize} 与模型词表=$expectedVocab 量级不符，弃用（退化为字符级）",
                )
                return null
            }
            return embedded
        }

        /** 词表量级是否不符（expectedVocab<=0 表示未知，永真即放行由调用方决定）。相差超过 ±50% 视为张冠李戴。 */
        private fun vocabMismatch(tokenizerVocab: Int, expectedVocab: Int): Boolean {
            if (expectedVocab <= 0 || tokenizerVocab <= 0) return false
            val ratio = tokenizerVocab.toDouble() / expectedVocab.toDouble()
            return ratio < 0.66 || ratio > 1.5
        }

        /**
         * 按模型文件名启发匹配 APK 内嵌分词器（[assets/tokenizers/]），覆盖端侧最常见两类：
         *  - 含 "qwen" → qwen2_tokenizer.json；含 "gpt2" → gpt2_tokenizer.json。
         * 解决「gpt2/qwen ONNX 模型已加载但无回复」：缺失 tokenizer.json 时不再退化为字符级兜底。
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
                type == "BPE" || (type.isBlank() && model.containsKey("vocab") && model.containsKey("merges")) ->
                    parseBpe(model, root, eosId)
                type == "WordPiece" || type == "WordLevel" -> parseWordPiece(model, eosId)
                else -> {
                    DuoLogger.w("HfTokenizer", "不支持的 tokenizer 类型：$type（退化为字符级）")
                    null
                }
            }
        }

        /** eos 检测优先级：model.eos_id > tokenizer_config.eos_token（去方括号）> added_tokens 含 im_end/endoftext > added_tokens 最大 id > -1 */
        private fun detectEos(root: JsonObject, model: JsonObject): Long {
            (model["eos_id"] as? JsonPrimitive)?.intOrNull?.toLong()?.let { return it }
            // tokenizer_config.json 内嵌 / 主文件 tokenizer_config 段里的 eos_token
            val tc = (root["tokenizer_config"] as? JsonObject) ?: root
            (tc["eos_token"] as? JsonPrimitive)?.content?.let { raw ->
                val cleaned = raw.trim().removeSurrounding("\"")
                pieceToIdOrAdded(root, cleaned)?.let { return it }
                // 形如 "<|im_end|>"
                root["added_tokens"]?.let { at -> findAddedId(at, cleaned) }?.let { return it }
            }
            val added = root["added_tokens"] as? JsonArray
            added?.firstOrNull { at ->
                val c = (at as? JsonObject)?.get("content")?.jsonPrimitive?.content ?: ""
                "im_end" in c || "endoftext" in c || "eos" in c
            }?.let { ((it as JsonObject)["id"] as? JsonPrimitive)?.intOrNull?.toLong() }?.let { return it }
            return added?.maxByOrNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull ?: -1 }
                ?.let { ((it as JsonObject)["id"] as? JsonPrimitive)?.intOrNull?.toLong() } ?: -1L
        }

        private fun pieceToIdOrAdded(root: JsonObject, content: String): Long? {
            val added = root["added_tokens"] as? JsonArray ?: return null
            return findAddedId(added, content)
        }

        private fun findAddedId(added: JsonElement, content: String): Long? {
            val arr = added as? JsonArray ?: return null
            return arr.firstOrNull { (it as? JsonObject)?.get("content")?.jsonPrimitive?.content == content }
                ?.let { ((it as JsonObject)["id"] as? JsonPrimitive)?.intOrNull?.toLong() }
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

        private fun parseWordPiece(model: JsonObject, eosId: Long): HfTokenizer? {
            val vocab = model["vocab"] as? JsonObject ?: return null
            val idToPiece = MutableList<String?>(vocab.size) { null }
            val pieceToId = LinkedHashMap<String, Int>()
            vocab.entries.forEach { (k, v) ->
                val id = (v as? JsonPrimitive)?.intOrNull ?: return@forEach
                idToPiece[id] = k
                pieceToId[k] = id
            }
            if (pieceToId.isEmpty()) return null
            return HfTokenizer("WordPiece", idToPiece, pieceToId, eosId = eosId)
        }
    }
}

/** 分词器对外最小契约（便于后续替换/扩展实现） */
interface Tokenizer {
    val eosId: Long
    val vocabSize: Int
    fun encode(text: String): LongArray
    fun decode(tokenId: Long): String
}
