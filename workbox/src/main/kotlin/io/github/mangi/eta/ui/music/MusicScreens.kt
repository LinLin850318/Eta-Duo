package io.github.mangi.eta.ui.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.collection.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.music.data.LyricLine
import io.github.mangi.eta.music.data.MusicPlaylist
import io.github.mangi.eta.music.data.MusicSong
import io.github.mangi.eta.music.player.MusicNowPlaying
import io.github.mangi.eta.music.player.MusicPlayerCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/* ---------------------------------------------------------------- 网络封面 */

private val artClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
}

private val artCache = object : LruCache<String, Bitmap>(24) {}

/** 极简网络封面加载：OkHttp 拉流 + BitmapFactory 解码 + LRU，不额外引入图片库。 */
@Composable
private fun rememberCover(url: String?, size: Int = 320): Bitmap? {
    if (url.isNullOrBlank()) return null
    val key = "$url@$size"
    var bitmap by remember(key) { mutableStateOf(artCache.get(key)) }
    LaunchedEffect(key) {
        if (bitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                artClient.newCall(Request.Builder().url("$url?param=${size}y$size").build())
                    .execute().use { response ->
                        response.body?.bytes()?.let { bytes ->
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                    }
            }.getOrNull()
        }
        if (loaded != null) {
            artCache.put(key, loaded)
            bitmap = loaded
        }
    }
    return bitmap
}

@Composable
private fun CoverArt(url: String?, size: Int, modifier: Modifier = Modifier) {
    val bitmap = rememberCover(url, size)
    Box(
        modifier = modifier
            .size(size.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ),
            ),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/* ---------------------------------------------------------------- 通用 */

private fun formatDuration(ms: Long): String {
    if (ms <= 0) return "--:--"
    val totalSeconds = ms / 1000
    return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

private fun formatCount(count: Long): String = when {
    count >= 100_000_000 -> "%.1f亿".format(count / 100_000_000.0)
    count >= 10_000 -> "%.1f万".format(count / 10_000.0)
    else -> count.toString()
}

@Composable
private fun MusicTopBar(title: String, onBack: (() -> Unit)?, onSearch: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (onSearch != null) {
            IconButton(onClick = onSearch) {
                Icon(Icons.Rounded.Search, contentDescription = "搜索")
            }
        }
    }
}

@Composable
private fun SongRow(index: Int, song: MusicSong, active: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = (index + 1).toString().padStart(2, '0'),
            style = MaterialTheme.typography.labelMedium,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(28.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = formatDuration(song.durationMs),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/* ---------------------------------------------------------------- 音乐首页 */

@Composable
fun MusicHomeScreen(
    onBack: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPlaylist: (MusicPlaylist) -> Unit,
) {
    val api = MusicPlayerCore.api
    var playlists by remember { mutableStateOf<List<MusicPlaylist>>(emptyList()) }
    var ranks by remember { mutableStateOf<List<MusicPlaylist>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching {
            playlists = api.personalizedPlaylists(12)
            ranks = api.topLists()
        }.onFailure { error = it.message }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MusicTopBar(title = "音乐湖", onBack = onBack, onSearch = onOpenSearch)
        if (loading) {
            Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        error?.let {
            Text(
                text = "接口请求失败：$it",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                Text(
                    text = "推荐歌单",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp),
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(playlists, key = { it.id }) { playlist ->
                        Column(
                            modifier = Modifier
                                .width(132.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onOpenPlaylist(playlist) },
                        ) {
                            CoverArt(url = playlist.coverUrl, size = 132)
                            Text(
                                text = playlist.name,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            Text(
                                text = "播放 ${formatCount(playlist.playCount)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                Text(
                    text = "排行榜",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp),
                )
            }
            items(ranks, key = { it.id }) { rank ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenPlaylist(rank) }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArt(url = rank.coverUrl, size = 56)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(rank.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text(
                            "共 ${rank.trackCount} 首 · 播放 ${formatCount(rank.playCount)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

/* ---------------------------------------------------------------- 搜索 */

@Composable
fun MusicSearchScreen(onBack: () -> Unit, onOpenPlayer: () -> Unit) {
    val api = MusicPlayerCore.api
    val scope = rememberCoroutineScope()
    var keyword by remember { mutableStateOf("") }
    var songs by remember { mutableStateOf<List<MusicSong>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val nowPlaying by MusicPlayerCore.state.collectAsState()

    fun submit() {
        if (keyword.isBlank()) return
        loading = true
        error = null
        scope.launch {
            runCatching { api.searchSongs(keyword) }
                .onSuccess { songs = it }
                .onFailure { error = it.message }
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MusicTopBar(title = "搜索", onBack = onBack)
        OutlinedTextField(
            value = keyword,
            onValueChange = { keyword = it },
            label = { Text("歌曲 / 歌手 / 专辑") },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = { submit() }) {
                    Icon(Icons.Rounded.Search, contentDescription = "搜索")
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        )
        if (loading) {
            Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        error?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(songs, key = { _, song -> song.key }) { index, song ->
                SongRow(
                    index = index,
                    song = song,
                    active = nowPlaying.song?.key == song.key,
                    onClick = {
                        MusicPlayerCore.play(songs, index)
                        MusicPlayerCore.ensureService()
                        onOpenPlayer()
                    },
                )
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

/* ---------------------------------------------------------------- 歌单 / 榜单详情 */

@Composable
fun MusicPlaylistScreen(
    playlistId: Long,
    fallbackName: String,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val api = MusicPlayerCore.api
    var playlist by remember { mutableStateOf<MusicPlaylist?>(null) }
    var songs by remember { mutableStateOf<List<MusicSong>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val nowPlaying by MusicPlayerCore.state.collectAsState()

    LaunchedEffect(playlistId) {
        runCatching { api.playlistDetail(playlistId) }
            .onSuccess { result ->
                playlist = result?.first
                songs = result?.second.orEmpty()
            }
            .onFailure { error = it.message }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MusicTopBar(title = playlist?.name ?: fallbackName, onBack = onBack)
        if (loading) {
            Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        error?.let {
            Text(
                text = "加载失败：$it",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArt(url = playlist?.coverUrl, size = 96)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = playlist?.name ?: fallbackName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "共 ${playlist?.trackCount ?: songs.size} 首",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.clickable {
                                if (songs.isNotEmpty()) {
                                    MusicPlayerCore.play(songs, 0)
                                    MusicPlayerCore.ensureService()
                                    onOpenPlayer()
                                }
                            },
                        ) {
                            Text(
                                text = "播放全部",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            itemsIndexed(songs, key = { _, song -> song.key }) { index, song ->
                SongRow(
                    index = index,
                    song = song,
                    active = nowPlaying.song?.key == song.key,
                    onClick = {
                        MusicPlayerCore.play(songs, index)
                        MusicPlayerCore.ensureService()
                        onOpenPlayer()
                    },
                )
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

/* ---------------------------------------------------------------- 播放页 */

@Composable
fun MusicPlayerScreen(onBack: () -> Unit) {
    val state by MusicPlayerCore.state.collectAsState()
    val lyrics by MusicPlayerCore.lyrics.collectAsState()
    val listState = rememberLazyListState()
    var dragging by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(state.song?.key) {
        // 播放中每 500ms 刷新一次进度，驱动歌词与滑杆
        while (true) {
            MusicPlayerCore.publish()
            delay(500)
        }
    }

    val currentLyricIndex = lyrics.indexOfLast { it.timeMs <= state.positionMs }
    LaunchedEffect(currentLyricIndex, lyrics.size) {
        if (currentLyricIndex in lyrics.indices) {
            runCatching { listState.animateScrollToItem((currentLyricIndex - 2).coerceAtLeast(0)) }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MusicTopBar(title = "正在播放", onBack = onBack)
        if (state.song == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("还没有播放中的歌曲", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CoverArt(url = state.song?.coverUrl, size = 220)
            Spacer(Modifier.height(16.dp))
            Text(
                text = state.song?.name.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.song?.artist.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.error?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .height(220.dp),
            ) {
                if (lyrics.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("暂无歌词", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(lyrics) { index, line ->
                            LyricRow(line = line, active = index == currentLyricIndex)
                        }
                    }
                }
            }
            Slider(
                value = dragging ?: state.positionMs.toFloat(),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { MusicPlayerCore.seekTo(it.toLong()) }
                    dragging = null
                },
                valueRange = 0f..(state.durationMs.coerceAtLeast(1L).toFloat()),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatDuration(state.positionMs), style = MaterialTheme.typography.labelSmall)
                Text(formatDuration(state.durationMs), style = MaterialTheme.typography.labelSmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { MusicPlayerCore.previous() }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "上一首")
                }
                Spacer(Modifier.width(24.dp))
                IconButton(onClick = { MusicPlayerCore.toggle() }) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "暂停" else "播放",
                        modifier = Modifier.size(40.dp),
                    )
                }
                Spacer(Modifier.width(24.dp))
                IconButton(onClick = { MusicPlayerCore.next() }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "下一首")
                }
            }
        }
    }
}

@Composable
private fun LyricRow(line: LyricLine, active: Boolean) {
    Text(
        text = line.text,
        style = if (active) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall,
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 8.dp),
    )
}

/* ---------------------------------------------------------------- 全局迷你播放条 */

/**
 * 壳层常驻迷你播放条：任何页面有播放中的歌曲时贴底展示（MusicLake 的底部播放器移植）。
 */
@Composable
fun MusicMiniBar(onOpenPlayer: () -> Unit, modifier: Modifier = Modifier) {
    val state by MusicPlayerCore.state.collectAsState()
    val song = state.song ?: return
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 3.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenPlayer)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArt(url = song.coverUrl, size = 40)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = song.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = song.artist,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = { MusicPlayerCore.toggle() }) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "暂停" else "播放",
                )
            }
            IconButton(onClick = { MusicPlayerCore.next() }) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "下一首")
            }
        }
    }
}
