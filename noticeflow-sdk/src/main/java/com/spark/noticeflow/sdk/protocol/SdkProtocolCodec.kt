package com.spark.noticeflow.sdk.protocol

import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.SdkCapability
import com.spark.noticeflow.sdk.SdkDismissAllResult
import com.spark.noticeflow.sdk.SdkHostInfo
import com.spark.noticeflow.sdk.SdkPingResult
import com.spark.noticeflow.sdk.SdkPostRequest
import com.spark.noticeflow.sdk.SdkPostResult
import com.spark.noticeflow.sdk.SdkSessionInfo
import com.spark.noticeflow.sdk.SdkStats

/**
 * 协议编解码器：所有对外 SDK 模型（请求/结果/能力/统计）的显式 Parcel 读写，
 * 统一封装 `writeParcelable/readParcelable` 与空安全、版本容错。
 *
 * 设计目标：
 * - 单一编解码入口，业务层不再直接碰 Parcel 细节；
 * - 读侧全部容错（字段缺失返回默认值），对宿主旧版本兼容；
 * - 与 [SdkWireFrame] 配套：帧头 + 载荷的完整读写。
 */
object SdkProtocolCodec {

    // ── 请求 ──────────────────────────────────────────────────────────────

    /** 写请求体：packageName + 请求参数。 */
    fun writePostRequest(data: android.os.Parcel, request: SdkPostRequest) {
        data.writeString(request.sessionId)
        data.writeString(request.title)
        data.writeString(request.text)
        data.writeString(request.capsule)
        data.writeString(request.iconUri)
        data.writeInt(request.timeoutSec)
        writeNullableInt(data, request.progress)
        writeNullableInt(data, request.progressMax)
        data.writeString(request.appIconUri)
        data.writeString(request.clickIntentUri)
        data.writeString(request.freeformIntentUri)
        data.writeInt(if (request.showDismissAction) 1 else 0)
        data.writeString(request.fullText)
        writeNullableLong(data, request.timerStartMillis)
        data.writeString(request.extraActionTitle)
        data.writeString(request.extraActionIntentUri)
        data.writeString(request.secondaryActionTitle)
        data.writeString(request.secondaryActionIntentUri)
        data.writeString(request.notificationRoute)
        data.writeInt(if (request.isMediaNotification) 1 else 0)
        data.writeInt(if (request.marqueeEnabled) 1 else 0)
        data.writeInt(request.marqueeThreshold)
        data.writeInt(request.apiVersion)
        data.writeString(request.clientTag)
    }

    /** 读请求体（字段级容错，缺省用默认值）。 */
    fun readPostRequest(data: android.os.Parcel): SdkPostRequest {
        val sessionId = data.readString() ?: ""
        val title = data.readString() ?: ""
        val text = data.readString() ?: ""
        val capsule = data.readString()
        val iconUri = data.readString()
        val timeoutSec = readIntSafe(data, 0)
        val progress = readNullableInt(data)
        val progressMax = readNullableInt(data)
        val appIconUri = data.readString()
        val clickIntentUri = data.readString()
        val freeformIntentUri = data.readString()
        val showDismiss = readIntSafe(data, 1) != 0
        val fullText = data.readString()
        val timerStart = readNullableLong(data)
        val extraTitle = data.readString()
        val extraUri = data.readString()
        val secondaryTitle = data.readString()
        val secondaryUri = data.readString()
        val route = data.readString()
        val isMedia = readIntSafe(data, 0) != 0
        val marquee = readIntSafe(data, 0) != 0
        val marqueeThreshold = readIntSafe(data, 0)
        val apiVersion = readIntSafe(data, SdkConstants.API_VERSION)
        val clientTag = data.readString()
        return SdkPostRequest(
            sessionId = sessionId,
            title = title,
            text = text,
            capsule = capsule,
            iconUri = iconUri,
            timeoutSec = timeoutSec,
            progress = progress,
            progressMax = progressMax,
            appIconUri = appIconUri,
            clickIntentUri = clickIntentUri,
            freeformIntentUri = freeformIntentUri,
            showDismissAction = showDismiss,
            fullText = fullText,
            timerStartMillis = timerStart,
            extraActionTitle = extraTitle,
            extraActionIntentUri = extraUri,
            secondaryActionTitle = secondaryTitle,
            secondaryActionIntentUri = secondaryUri,
            notificationRoute = route,
            isMediaNotification = isMedia,
            marqueeEnabled = marquee,
            marqueeThreshold = marqueeThreshold,
            apiVersion = apiVersion,
            clientTag = clientTag,
        )
    }

    // ── 结果 ──────────────────────────────────────────────────────────────

    /** 写操作结果（post/update/dismiss 共用）。 */
    fun writePostResult(data: android.os.Parcel, result: SdkPostResult) {
        data.writeInt(result.code)
        data.writeString(result.sessionId)
        data.writeString(result.message)
    }

    fun readPostResult(data: android.os.Parcel): SdkPostResult = SdkPostResult(
        code = readIntSafe(data, SdkConstants.CODE_ERROR_UNSUPPORTED),
        sessionId = data.readString(),
        message = data.readString(),
    )

    /** 写批量关闭结果。 */
    fun writeDismissAllResult(data: android.os.Parcel, result: SdkDismissAllResult) {
        data.writeInt(result.code)
        data.writeInt(result.dismissedCount)
        data.writeString(result.message)
    }

    fun readDismissAllResult(data: android.os.Parcel): SdkDismissAllResult = SdkDismissAllResult(
        code = readIntSafe(data, SdkConstants.CODE_ERROR_UNSUPPORTED),
        dismissedCount = readIntSafe(data, 0),
        message = data.readString(),
    )

    /** 写宿主信息。 */
    fun writeHostInfo(data: android.os.Parcel, info: SdkHostInfo) {
        data.writeString(info.hostPackage)
        data.writeInt(info.apiVersion)
        data.writeString(info.hostVersionName)
        data.writeLong(info.hostVersionCode)
        data.writeInt(if (info.sdkEnabled) 1 else 0)
        data.writeInt(if (info.whitelisted) 1 else 0)
        data.writeString(info.islandMode)
        data.writeInt(if (info.rateLimited) 1 else 0)
    }

    fun readHostInfo(data: android.os.Parcel): SdkHostInfo = SdkHostInfo(
        hostPackage = data.readString() ?: "",
        apiVersion = readIntSafe(data, 0),
        hostVersionName = data.readString() ?: "",
        hostVersionCode = data.readLongSafe(),
        sdkEnabled = readIntSafe(data, 0) != 0,
        whitelisted = readIntSafe(data, 0) != 0,
        islandMode = data.readString() ?: "unknown",
        rateLimited = readIntSafe(data, 0) != 0,
    )

    /** 写会话信息。 */
    fun writeSessionInfo(data: android.os.Parcel, info: SdkSessionInfo) {
        data.writeString(info.sessionId)
        data.writeString(info.hostSessionId)
        data.writeString(info.title)
        data.writeLong(info.createdAtMillis)
        data.writeLong(info.updatedAtMillis)
        data.writeInt(if (info.autoDismiss) 1 else 0)
    }

    fun readSessionInfo(data: android.os.Parcel): SdkSessionInfo = SdkSessionInfo(
        sessionId = data.readString() ?: "",
        hostSessionId = data.readString() ?: "",
        title = data.readString() ?: "",
        createdAtMillis = data.readLongSafe(),
        updatedAtMillis = data.readLongSafe(),
        autoDismiss = readIntSafe(data, 0) != 0,
    )

    /** 写统计。 */
    fun writeStats(data: android.os.Parcel, stats: SdkStats) {
        data.writeInt(stats.activeSessions)
        data.writeLong(stats.totalCalls)
        data.writeLong(stats.lastCallMillis)
        data.writeInt(if (stats.rateLimited) 1 else 0)
        data.writeInt(stats.maxActiveSessions)
        data.writeInt(stats.rateLimitPerMinute)
    }

    fun readStats(data: android.os.Parcel): SdkStats = SdkStats(
        activeSessions = readIntSafe(data, 0),
        totalCalls = data.readLongSafe(),
        lastCallMillis = data.readLongSafe(),
        rateLimited = readIntSafe(data, 0) != 0,
        maxActiveSessions = readIntSafe(data, 0),
        rateLimitPerMinute = readIntSafe(data, 0),
    )

    // ── 能力 ──────────────────────────────────────────────────────────────

    fun writeCapability(data: android.os.Parcel, cap: SdkCapability) {
        data.writeString(cap.name)
        data.writeInt(if (cap.supported) 1 else 0)
    }

    fun readCapability(data: android.os.Parcel): SdkCapability? {
        val name = data.readString() ?: return null
        return SdkCapability(name = name, supported = readIntSafe(data, 0) != 0)
    }

    // ── ping ──────────────────────────────────────────────────────────────

    fun writePingResult(data: android.os.Parcel, result: SdkPingResult) {
        data.writeInt(if (result.success) 1 else 0)
        data.writeString(result.version)
        data.writeString(result.message)
    }

    fun readPingResult(data: android.os.Parcel): SdkPingResult = SdkPingResult(
        success = readIntSafe(data, 0) != 0,
        version = data.readString() ?: "",
        message = data.readString() ?: "",
    )

    // ── 容错读取 ──────────────────────────────────────────────────────────

    private fun writeNullableInt(data: android.os.Parcel, value: Int?) {
        data.writeInt(if (value != null) 1 else 0)
        if (value != null) data.writeInt(value)
    }

    private fun readNullableInt(data: android.os.Parcel): Int? =
        if (readIntSafe(data, 0) != 0) readIntSafe(data, 0) else null

    private fun writeNullableLong(data: android.os.Parcel, value: Long?) {
        data.writeInt(if (value != null) 1 else 0)
        if (value != null) data.writeLong(value)
    }

    private fun readNullableLong(data: android.os.Parcel): Long? =
        if (readIntSafe(data, 0) != 0) data.readLongSafe() else null

    private fun readIntSafe(data: android.os.Parcel, default: Int): Int =
        runCatching { data.readInt() }.getOrDefault(default)

    private fun android.os.Parcel.readLongSafe(): Long =
        runCatching { readLong() }.getOrDefault(0L)
}
