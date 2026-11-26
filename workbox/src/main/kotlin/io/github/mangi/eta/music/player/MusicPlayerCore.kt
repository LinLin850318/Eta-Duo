package io.github.mangi.eta.music.player

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import io.github.mangi.eta.music.data.LyricLine
import io.github.mangi.eta.music.data.MusicSong
import io.github.mangi.eta.music.data.NeteaseApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 播放状态快照（供壳层迷你播放条与播放页共用）。
 */
data class MusicNowPlaying(
    val song: MusicSong? = null,
    val queue: List<MusicSong> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val buffering: Boolean = false,
    val error: String? = null,
) {
    val hasNext: Boolean get() = index in 0 until queue.lastIndex
    val hasPrevious: Boolean get() = index > 0
}

/**
 * 全局播放内核：ExoPlayer + MediaSession 单例（MusicLake 的播放链路移植）。
 *
 * 进程内共享同一个播放器，任何页面/迷你条操作的都是同一份队列；
 * 由 [MusicPlaybackService] 提升为前台服务，保证锁屏与后台播放。
 */
object MusicPlayerCore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val api = NeteaseApi()

    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var appContext: Context? = null

    private val _state = MutableStateFlow(MusicNowPlaying())
    val state: StateFlow<MusicNowPlaying> = _state.asStateFlow()

    private val _lyrics = MutableStateFlow<List<LyricLine>>(emptyList())
    val lyrics: StateFlow<List<LyricLine>> = _lyrics.asStateFlow()

    fun ensureSession(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (session != null) return
        val exo = ExoPlayer.Builder(app).build().apply {
            setHandleAudioBecomingNoisy(true)
            playWhenReady = false
        }
        val mediaSession = MediaSession.Builder(app, exo)
            .setCallback(object : MediaSession.Callback {})
            .build()
        player = exo
        session = mediaSession
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = publish()
            override fun onPlaybackStateChanged(playbackState: Int) {
                publish()
                if (playbackState == Player.STATE_ENDED) next()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = publish()
        })
    }

    /** 用当前队列位置播放。歌单里点击某首即从这里开始顺序播放。 */
    fun play(songs: List<MusicSong>, startIndex: Int) {
        val song = songs.getOrNull(startIndex) ?: return
        _state.value = _state.value.copy(
            song = song,
            queue = songs,
            index = startIndex,
            buffering = true,
            error = null,
        )
        _lyrics.value = emptyList()
        scope.launch {
            val url = runCatching { api.songUrl(song.id) }.getOrNull()
            if (url == null) {
                _state.value = _state.value.copy(
                    buffering = false,
                    isPlaying = false,
                    error = "该歌曲受版权限制，无法在线播放",
                )
                return@launch
            }
            val exo = player ?: return@launch
            val item = MediaItem.Builder()
                .setUri(url)
                .setMediaId(song.key)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.name)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.album)
                        .setArtworkUri(song.coverUrl.takeIf(String::isNotBlank)?.let(android.net.Uri::parse))
                        .build(),
                )
                .build()
            exo.setMediaItem(item)
            exo.prepare()
            exo.play()
            publish()
            runCatching { api.lyric(song.id) }.getOrNull()?.let { _lyrics.value = it }
        }
    }

    fun toggle() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
        publish()
    }

    fun next() {
        val current = _state.value
        if (!current.hasNext) {
            player?.pause()
            return
        }
        play(current.queue, current.index + 1)
    }

    fun previous() {
        val current = _state.value
        if (!current.hasPrevious) {
            player?.seekTo(0)
            return
        }
        play(current.queue, current.index - 1)
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs)
        publish()
    }

    fun seekToIndex(index: Int) {
        val current = _state.value
        play(current.queue, index)
    }

    fun stop() {
        player?.stop()
        publish()
    }

    fun release() {
        session?.release()
        player?.release()
        session = null
        player = null
        _state.value = MusicNowPlaying()
    }

    /** 从任意页面启动前台播放服务（锁屏/后台不断播）。 */
    fun ensureService() {
        val context = appContext ?: return
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, MusicPlaybackService::class.java),
            )
        }
    }

    fun currentPosition(): Long {
        val exo = player ?: return _state.value.positionMs
        return exo.currentPosition.coerceAtLeast(0)
    }

    fun sessionOrNull(): MediaSession? = session

    fun publish() {
        val exo = player
        val base = _state.value
        _state.value = base.copy(
            isPlaying = exo?.isPlaying ?: false,
            positionMs = exo?.currentPosition?.coerceAtLeast(0) ?: base.positionMs,
            durationMs = exo?.duration?.takeIf { it > 0 } ?: base.song?.durationMs ?: 0L,
            buffering = exo?.playbackState == Player.STATE_BUFFERING,
        )
    }
}
