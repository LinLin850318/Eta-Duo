package io.github.mangi.eta.duo

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Eta Duo · 统一本地模型库。
 *
 * 历史问题：模型直接写入 `getExternalFilesDir(null)/models`（应用私有外部目录，
 * `Android/data/<pkg>/files`），在 Android 11+ 上文件管理器无法访问，
 * 用户"下载好了却找不到、用不了"。
 *
 * 修复策略（v0.1.5 起）：
 * - **最终产物写入公共下载目录** `Download/EtaDuo/models/`（经 [MediaStore.Downloads] 插入，
 *   RELATIVE_PATH 指定子目录；无需任何存储权限，文件管理器直接可见可用）；
 * - 断点续传的 `.part` 临时文件仍放在应用私有目录（RandomAccessFile 需要，完成后即删）；
 * - [listAll] 同时扫描公共库（MediaStore 查询）与旧私有目录（历史版本下载的模型），
 *   去重后统一暴露给「模型下载页（查看/删除/对号）」与「本地推理页（选择加载）」；
 * - 引擎加载需要真实文件路径：公共库文件归本应用所有，可直接用 `DATA` 路径读；
 *   若个别设备不可读，回退为经 contentResolver 拷贝到 cacheDir 再加载。
 */
object DuoModelStore {

    /** 公共库的相对路径（MediaStore RELATIVE_PATH，不含挂载点前缀） */
    const val RELATIVE_DIR = "Download/EtaDuo/models"

    /** 本地模型库识别的模型文件扩展名（含 PyTorch/Pickle 等暂不可端上直跑的格式，列出后如实标注“引擎暂不支持”） */
    private val MODEL_EXTS = setOf("gguf", "onnx", "safetensors", "bin", "pt", "pth", "ckpt")

    /** 本地模型统一描述 */
    data class LocalModel(
        val fileName: String,
        val sizeBytes: Long,
        /** 公共库 content Uri；旧私有目录文件为 null */
        val uri: Uri?,
        /** 旧私有目录文件；公共库文件为 null（路径经 [resolveReadableFile] 解析） */
        val legacyFile: File?,
    ) {
        val isGguf: Boolean get() = fileName.substringAfterLast('.').lowercase() in setOf("gguf")
        val isOnnx: Boolean get() = fileName.substringAfterLast('.').lowercase() in setOf("onnx")
        val isSafetensors: Boolean get() = fileName.substringAfterLast('.').lowercase() in setOf("safetensors")
        /** 小写扩展名（不含点），无扩展为 "" */
        val formatExt: String get() = fileName.substringAfterLast('.').lowercase()
        /** 人类可读格式标签 */
        val formatLabel: String get() = when {
            isGguf -> "GGUF"
            isOnnx -> "ONNX"
            isSafetensors -> "Safetensors"
            else -> formatExt.uppercase().ifBlank { "未知" }
        }
    }

    fun isModelFile(fileName: String): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in MODEL_EXTS

    /** 旧私有目录（历史版本下载位置，保持只读兼容） */
    fun legacyDir(context: Context): File =
        File(context.getExternalFilesDir(null), "models").apply { mkdirs() }

    /** 列出全部本地模型：公共库（MediaStore）+ 旧私有目录，按文件名去重（公共库优先） */
    fun listAll(context: Context): List<LocalModel> {
        val result = LinkedHashMap<String, LocalModel>()
        // 1) 公共库（MediaStore.Downloads）
        runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
            )
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf("$RELATIVE_DIR/"),
                null,
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                while (c.moveToNext()) {
                    val name = c.getString(nameIdx) ?: continue
                    if (!isModelFile(name)) continue
                    val uri = Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        c.getLong(idIdx).toString(),
                    )
                    result[name] = LocalModel(
                        fileName = name,
                        sizeBytes = c.getLong(sizeIdx),
                        uri = uri,
                        legacyFile = null,
                    )
                }
            }
        }.onFailure { DuoLogger.w("DuoModelStore", "查询公共模型库失败：${it.message}") }
        // 2) 旧私有目录（历史下载，只读兼容）
        runCatching {
            legacyDir(context).listFiles()
                ?.filter { it.isFile && isModelFile(it.name) }
                ?.forEach { f ->
                    if (!result.containsKey(f.name)) {
                        result[f.name] = LocalModel(f.name, f.length(), null, f)
                    }
                }
        }
        return result.values.sortedBy { it.fileName.lowercase() }
    }

    /** 按文件名判断是否已存在于本地库（公共库或旧私有目录） */
    fun exists(context: Context, fileName: String): Boolean =
        listAll(context).any { it.fileName == fileName }

    /** 删除指定模型（公共库经 contentResolver.delete；旧私有目录直接删文件） */
    fun delete(context: Context, fileName: String): Boolean {
        var deleted = false
        runCatching {
            val projection = arrayOf(MediaStore.MediaColumns._ID)
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                arrayOf("$RELATIVE_DIR/", fileName),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val uri = Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)).toString(),
                    )
                    if (context.contentResolver.delete(uri, null, null) > 0) deleted = true
                }
            }
        }.onFailure { DuoLogger.w("DuoModelStore", "删除公共库模型失败：$fileName / ${it.message}") }
        val legacy = File(legacyDir(context), fileName)
        if (legacy.exists() && legacy.delete()) deleted = true
        if (deleted) DuoLogger.i("DuoModelStore", "已删除本地模型：$fileName")
        return deleted
    }

    /**
     * 把下载完成的临时文件落库为公共模型（[RELATIVE_DIR] 下）。
     * 返回 content Uri；失败返回 null（调用方回退为私有目录保存，绝不丢模型）。
     */
    fun insertFromCache(context: Context, source: File, fileName: String): Uri? = runCatching {
        source.inputStream().use { input -> insertFromStream(context, input, fileName) }
    }.getOrNull()

    /**
     * 把任意输入流落库为公共模型（[RELATIVE_DIR] 下）。
     * 返回 content Uri；失败返回 null（调用方回退为私有目录保存，绝不丢模型）。
     */
    fun insertFromStream(context: Context, input: java.io.InputStream, fileName: String): Uri? = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return@runCatching null
        context.contentResolver.openOutputStream(uri)?.use { out ->
            input.copyTo(out)
        } ?: return@runCatching null
        // 写完解除 IS_PENDING，文件对用户可见
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        context.contentResolver.update(uri, done, null, null)
        DuoLogger.i("DuoModelStore", "模型已保存到公共目录：$RELATIVE_DIR/$fileName")
        uri
    }.getOrNull()

    /**
     * 解析出引擎可直接读取的真实路径。
     * 旧私有目录文件直接用；公共库文件优先用 DATA 真实路径（本应用写入的文件可直接读），
     * 若不可读则拷贝到 cacheDir/models 再用（绝不阻断推理）。
     */
    fun resolveReadableFile(context: Context, model: LocalModel): File? {
        model.legacyFile?.let { return it.takeIf { f -> f.exists() } }
        val uri = model.uri ?: return null
        // 先尝试经 MediaStore 解析真实路径
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val dataIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                    val path = c.getString(dataIdx)
                    if (!path.isNullOrBlank()) {
                        val f = File(path)
                        if (f.exists() && f.canRead()) return f
                    }
                }
            }
        }
        // 回退：拷贝到 cache（大模型会耗些时间/空间，但保证可用）
        return runCatching {
            val cacheDir = File(context.cacheDir, "llm-models").apply { mkdirs() }
            val dst = File(cacheDir, model.fileName)
            if (!dst.exists() || dst.length() != model.sizeBytes) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dst.outputStream().use { input.copyTo(it) }
                } ?: return null
            }
            dst
        }.getOrNull()
    }
}
