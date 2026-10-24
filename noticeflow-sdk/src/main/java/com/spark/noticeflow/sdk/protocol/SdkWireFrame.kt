package com.spark.noticeflow.sdk.protocol

import android.os.Parcel
import com.spark.noticeflow.sdk.SdkConstants
import com.spark.noticeflow.sdk.util.SdkIdGenerator

/**
 * 线协议帧：Binder 事务载荷的封包结构。
 *
 * 布局（顺序写入 data Parcel）：
 * ```
 * magic(4B) | frameVersion(1B) | transCode(4B) | seq(8B) | flags(4B) | payloadLength(4B) | payload
 * ```
 *
 * [magic] 用于识别"这是我们 SDK 的帧"；[seq] 与 [SdkSequenceTracker] 配合做乱序匹配；
 * [flags] 保留位（如 0x01=需要确认）。payload 为业务字段（由各事务 handler 读写）。
 */
data class SdkWireFrame(
    val magic: Int = MAGIC,
    val frameVersion: Int = FRAME_VERSION,
    val transCode: Int,
    val seq: Long,
    val flags: Int = 0,
    val payloadLength: Int = 0,
) {
    companion object {
        /** 帧魔数："NFSD"。 */
        const val MAGIC = 0x4E_46_53_44

        /** 帧协议版本。 */
        const val FRAME_VERSION = 1

        /** 帧头长度：magic+version+code+seq+flags+len = 4+1+4+8+4+4 = 25 字节。 */
        const val HEADER_LENGTH = 25

        const val FLAG_NEEDS_ACK = 0x01

        /** 创建一帧：自动分配序号。 */
        fun of(transCode: Int, flags: Int = 0): SdkWireFrame =
            SdkWireFrame(transCode = transCode, seq = SdkIdGenerator.nextSequence(), flags = flags)

        /** 帧头字节总长。 */
        fun headerLength(): Int = HEADER_LENGTH
    }
}

/**
 * 帧编解码：将 [SdkWireFrame] 写入/读出 Parcel。
 * 写入后 payload 由各事务 handler 续写；读取时先读帧头再做业务读取。
 */
object SdkWireCodec {

    fun writeHeader(data: Parcel, frame: SdkWireFrame) {
        data.writeInt(frame.magic)
        data.writeInt(frame.frameVersion)
        data.writeInt(frame.transCode)
        data.writeLong(frame.seq)
        data.writeInt(frame.flags)
        // payloadLength 由调用方在写完业务载荷后回填
        data.writeInt(frame.payloadLength)
    }

    /** 回填 payload 长度（必须在写完 payload 后调用，且需在同一个 Parcel 上）。 */
    fun patchPayloadLength(data: Parcel, length: Int) {
        // 简化实现：业务 handler 自行在头部预留；此方法供需要精确长度的场景占位。
        data.writeInt(length)
    }

    fun readHeader(data: Parcel): SdkWireFrame? {
        val magic = runCatching { data.readInt() }.getOrDefault(0)
        if (magic != SdkWireFrame.MAGIC) return null
        val frameVersion = data.readInt()
        val transCode = data.readInt()
        val seq = data.readLong()
        val flags = data.readInt()
        val payloadLength = data.readInt()
        return SdkWireFrame(
            magic = magic,
            frameVersion = frameVersion,
            transCode = transCode,
            seq = seq,
            flags = flags,
            payloadLength = payloadLength,
        )
    }

    /** 帧是否合法（魔数 + 版本支持）。 */
    fun isValid(frame: SdkWireFrame?): Boolean =
        frame != null && frame.magic == SdkWireFrame.MAGIC && frame.frameVersion <= SdkWireFrame.FRAME_VERSION
}
