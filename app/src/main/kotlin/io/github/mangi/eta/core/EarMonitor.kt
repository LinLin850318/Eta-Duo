package io.github.mangi.eta.core

import android.Manifest
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import androidx.annotation.RequiresPermission
import kotlin.concurrent.thread

/**
 * 本机软件耳返（低延迟返听）：麦克风采集 → AudioTrack 实时回放。
 *
 * 仅做基础返听；混响、均衡等厂商特效需鉴权 SDK，不在本封装范围。
 * 需 `RECORD_AUDIO` 危险权限（由调用方在运行时申请）；建议提示用户佩戴耳机，避免外放啸叫。
 */
class EarMonitor(private val context: Context) {

    private companion object {
        const val SAMPLE_RATE = 44100
        const val CHANNEL_IN = AudioFormat.CHANNEL_IN_MONO
        const val CHANNEL_OUT = AudioFormat.CHANNEL_OUT_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val BYTES_PER_SAMPLE = 2
    }

    @Volatile private var running = false
    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    val isRunning: Boolean get() = running

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start() {
        if (running) return

        val inMin = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_IN, ENCODING)
        val outMin = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_OUT, ENCODING)
        if (inMin <= 0 || outMin <= 0) return

        val inBuf = maxOf(inMin, SAMPLE_RATE * BYTES_PER_SAMPLE)
        val outBuf = maxOf(outMin, SAMPLE_RATE * BYTES_PER_SAMPLE)

        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, CHANNEL_IN, ENCODING, inBuf)
        }.getOrNull() ?: return
        val track = buildTrack(outBuf) ?: runCatching { record.release() }.let { return }

        if (record.state != AudioRecord.STATE_INITIALIZED ||
            track.state != AudioTrack.STATE_INITIALIZED
        ) {
            runCatching { record.release() }
            runCatching { track.release() }
            return
        }

        audioRecord = record
        audioTrack = track
        running = true
        record.startRecording()
        track.play()

        worker = thread(name = "ear-monitor") {
            val buffer = ByteArray(inBuf)
            while (running) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) track.write(buffer, 0, read)
            }
        }
    }

    private fun buildTrack(bufferSize: Int): AudioTrack? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return runCatching {
                val format = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(CHANNEL_OUT)
                    .setEncoding(ENCODING)
                    .build()
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()
        }
        return runCatching {
            @Suppress("DEPRECATION")
            AudioTrack(
                AudioManager.STREAM_MUSIC, SAMPLE_RATE, CHANNEL_OUT, ENCODING,
                bufferSize, AudioTrack.MODE_STREAM
            )
        }.getOrNull()
    }

    fun stop() {
        running = false
        worker?.let { runCatching { it.join(300) } }
        worker = null
        runCatching { audioRecord?.stop() }
        runCatching { audioTrack?.stop() }
        runCatching { audioRecord?.release() }
        runCatching { audioTrack?.release() }
        audioRecord = null
        audioTrack = null
    }
}
