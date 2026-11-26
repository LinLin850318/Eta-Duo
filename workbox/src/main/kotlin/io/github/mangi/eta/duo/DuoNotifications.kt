package io.github.mangi.eta.duo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.mangi.eta.R

/**
 * Eta Duo · 多通道通知体系（移植自 MoYunLog 并扩展）。
 *
 * 通道：
 * - [CHANNEL_LIVE]    实时活动通知（Android 16+ Live Update 上岛卡片 + 自绘进度卡片）
 * - [CHANNEL_NORMAL]  普通常驻通知（模型下载进度条 / 服务运行）
 * - [CHANNEL_FOCUS]   焦点通知（高优先级，CATEGORY_REMINDERS，强调提醒）
 * - [CHANNEL_BUBBLE]  气泡通知（BubbleMetadata，可展开为悬浮对话）
 * - [CHANNEL_ALERT]   关键事件（错误 / 完成）
 */
object DuoNotifications {

    const val GROUP_ID = "eta_duo_group"

    const val CHANNEL_LIVE = "eta_duo_live_update"
    const val CHANNEL_NORMAL = "eta_duo_normal"
    const val CHANNEL_FOCUS = "eta_duo_focus"
    const val CHANNEL_BUBBLE = "eta_duo_bubble"
    const val CHANNEL_ALERT = "eta_duo_alerts"

    // 固定通知 ID
    const val ID_LIVE = 0x4D01
    const val ID_NORMAL = 0x4D02
    const val ID_FOCUS = 0x4D03
    const val ID_BUBBLE = 0x4D04
    const val ID_ALERT = 0x4D05

    /** Eta Duo：AI 思考/回复 实时活动通知（与下载实况分 ID，互不覆盖） */
    const val ID_AI_LIVE = 0x4D06
    const val ID_UPDATE_LIVE = 0x4D07

    /** 系统是否具备原生 Live Update（实时活动）能力 */
    val supportsNativeLiveUpdate: Boolean
        get() = Build.VERSION.SDK_INT >= 36

    fun ensure(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP_ID, "Eta Duo"))
        }

        // 实时活动通道（上岛）—— importance 必须 DEFAULT，否则不被判定为 Live Update 候选
        val live = NotificationChannel(CHANNEL_LIVE, "实时活动通知", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "以系统实时活动（上岛卡片）形态持续展示模型下载等实时进度"
            setShowBadge(false)
            enableVibration(false)
            enableLights(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            group = GROUP_ID
        }
        applyLiveUpdateHints(live)

        val normal = NotificationChannel(CHANNEL_NORMAL, "普通通知", NotificationManager.IMPORTANCE_LOW).apply {
            description = "下载/服务进行中的常驻进度通知"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
            group = GROUP_ID
        }

        val focus = NotificationChannel(CHANNEL_FOCUS, "焦点通知", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "高优先级焦点提醒（重要事件、关键节点）"
            enableVibration(true)
            enableLights(true)
            lightColor = Color.parseColor("#5B6BFF")
            group = GROUP_ID
        }

        val bubble = NotificationChannel(CHANNEL_BUBBLE, "气泡通知", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "可展开为悬浮气泡的对话式通知"
            enableVibration(false)
            // 允许该通道通知以气泡形态呈现（Android 11+）
            if (Build.VERSION.SDK_INT >= 30) {
                runCatching { setAllowBubbles(true) }
            }
            group = GROUP_ID
        }

        val alert = NotificationChannel(CHANNEL_ALERT, "关键事件提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "下载完成 / 错误 / 异常提醒"
            enableVibration(true)
            group = GROUP_ID
        }

        nm.createNotificationChannels(listOf(live, normal, focus, bubble, alert))
    }

    /** 写入 Android 16+ 的 Live Update / promoted 标记 */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun applyLiveUpdateHints(channel: NotificationChannel) {
        if (Build.VERSION.SDK_INT < 36) return
        runCatching {
            NotificationChannel::class.java
                .getMethod("setAllowPromotedNotifications", Boolean::class.javaPrimitiveType)
                .invoke(channel, true)
        }
        runCatching {
            NotificationChannel::class.java
                .getMethod("setPromotable", Boolean::class.javaPrimitiveType)
                .invoke(channel, true)
        }
    }

    /** 当前应用是否被允许发布上岛（promoted）通知 */
    fun canPostPromoted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching {
            NotificationManager::class.java.methods
                .filter { it.name == "canUsePromotedNotifications" || it.name == "canPostPromotedNotifications" }
                .any { m -> m.parameterTypes.isEmpty() && m.invoke(nm) == true }
        }.getOrDefault(false)
    }

    /** 当前是否允许发通知（POST_NOTIFICATIONS） */
    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    // ---------------------------------------------------------------- 构建器

    /**
     * 实时活动通知（上岛卡片 + 自绘进度卡片）。
     * - 上岛三要素：ongoing + setRequestPromotedOngoing + ProgressStyle；
     * - 同时绘制自绘 RemoteViews 卡片（custom content view），在通知栏顶部呈现
     *   一张带进度条、标题、百分比、应用图标的卡片。
     */
    fun buildLiveUpdate(
        context: Context,
        title: String,
        text: String,
        current: Long,
        total: Long,
        chronoBase: Long = 0L,
    ): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_LIVE)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(if (supportsNativeLiveUpdate) "实时活动" else "下载中")
            .setOngoing(true)
            .setRequestPromotedOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(chronoBase)
            .setUsesChronometer(chronoBase > 0)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        applyProgressStyle(builder, context, current, total)

        // 自绘卡片：上下双行文本 + 进度条 + 图标
        val card = RemoteViews(context.packageName, R.layout.duo_notification_card)
        val percent = if (total > 0) (current * 100 / total).toInt() else 0
        card.setTextViewText(R.id.duo_card_title, title)
        card.setTextViewText(R.id.duo_card_text, "$text · $percent%")
        card.setProgressBar(R.id.duo_card_progress, 100, percent, total <= 0)
        card.setImageViewResource(R.id.duo_card_icon, R.mipmap.ic_launcher)
        builder.setCustomContentView(card)
        val bigCard = RemoteViews(context.packageName, R.layout.duo_notification_card)
        bigCard.setTextViewText(R.id.duo_card_title, title)
        bigCard.setTextViewText(R.id.duo_card_text, "$text · $percent%  (${formatBytes(current)} / ${formatBytes(total)})")
        bigCard.setProgressBar(R.id.duo_card_progress, 100, percent, total <= 0)
        bigCard.setImageViewResource(R.id.duo_card_icon, R.mipmap.ic_launcher)
        builder.setCustomBigContentView(bigCard)

        return builder.build()
    }

    /** 普通常驻通知（完整进度信息） */
    fun buildNormal(
        context: Context,
        title: String,
        text: String,
        current: Long,
        total: Long,
        actions: List<Pair<String, PendingIntent>> = emptyList(),
    ): Notification {
        val percent = if (total > 0) (current * 100 / total).toInt() else 0
        val builder = NotificationCompat.Builder(context, CHANNEL_NORMAL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText("$text · $percent%")
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        actions.forEach { (label, pi) -> builder.addAction(0, label, pi) }
        return builder.build()
    }

    /** 焦点通知（高优先级提醒） */
    fun buildFocus(context: Context, title: String, text: String, pendingIntent: PendingIntent? = null): Notification {
        return NotificationCompat.Builder(context, CHANNEL_FOCUS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .apply { pendingIntent?.let { setContentIntent(it) } }
            .build()
    }

    /**
     * 气泡通知（BubbleMetadata）。
     * 需要一个 shortcutId 与 shortcut；这里使用调用方传入的目标页 PendingIntent 作为气泡展开意图。
     */
    fun buildBubble(
        context: Context,
        title: String,
        text: String,
        expandIntent: PendingIntent,
    ): Notification {
        val person = androidx.core.app.Person.Builder()
            .setName("Eta Duo")
            .setImportant(true)
            .build()
        val messagingStyle = NotificationCompat.MessagingStyle(person)
            .addMessage(text, System.currentTimeMillis(), person)
        val builder = NotificationCompat.Builder(context, CHANNEL_BUBBLE)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(messagingStyle)
            .setShortcutId("eta_duo_model_download")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        // BubbleMetadata：展开意图 + 自动展开
        if (Build.VERSION.SDK_INT >= 30) {
            val bubbleData = NotificationCompat.BubbleMetadata.Builder(
                expandIntent,
                IconCompat.createWithResource(context, R.mipmap.ic_launcher)
            )
                .setDesiredHeight(600)
                .setAutoExpandBubble(true)
                .setSuppressNotification(false)
                .build()
            builder.setBubbleMetadata(bubbleData)
        }
        return builder.build()
    }

    /** 关键事件通知（完成 / 错误） */
    fun buildAlert(context: Context, title: String, message: String): Notification {
        return NotificationCompat.Builder(context, CHANNEL_ALERT)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message.take(120))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.take(1500)))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .build()
    }

    // ---------------------------------------------------------------- ProgressStyle（上岛卡片三要素之三）

    /** androidx core 是否提供 ProgressStyle（core 1.16+） */
    private val progressStyleAvailable: Boolean = runCatching {
        Class.forName("androidx.core.app.NotificationCompat\$ProgressStyle")
        true
    }.getOrDefault(false)

    private fun applyProgressStyle(
        builder: NotificationCompat.Builder,
        context: Context,
        current: Long,
        total: Long,
    ) {
        if (!progressStyleAvailable) {
            runCatching { builder.setProgress(total.coerceAtLeast(1).toInt(), current.toInt(), total <= 0) }
            return
        }
        runCatching {
            val range = total.coerceAtLeast(1)
            val progress = current.coerceIn(0, range).toInt()
            val doneLen = if (total <= 0) range.toInt() / 2 else progress
            val restLen = (range.toInt() - doneLen).coerceAtLeast(0)
            val segments = buildList {
                if (doneLen > 0) add(NotificationCompat.ProgressStyle.Segment(doneLen).setColor(0xFF5B6BFF.toInt()))
                if (restLen > 0) add(NotificationCompat.ProgressStyle.Segment(restLen).setColor(0x33FFFFFF))
                if (isEmpty()) add(NotificationCompat.ProgressStyle.Segment(range.toInt()).setColor(0x33FFFFFF))
            }
            val style = NotificationCompat.ProgressStyle()
                .setStyledByProgress(true)
                .setProgress(if (total <= 0) range.toInt() / 2 else progress)
                .setProgressSegments(segments)
            val points = buildList {
                add(NotificationCompat.ProgressStyle.Point(0).setColor(0xFF5B6BFF.toInt()))
                if (total > 0 && progress > 0) {
                    add(NotificationCompat.ProgressStyle.Point(progress).setColor(0xFF5B6BFF.toInt()))
                }
                add(NotificationCompat.ProgressStyle.Point(range.toInt()).setColor(0x33FFFFFF))
            }
            style.setProgressPoints(points)
            runCatching {
                style.setProgressTrackerIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            }
            builder.setStyle(style)
        }.onFailure {
            runCatching { builder.setProgress(total.coerceAtLeast(1).toInt(), current.toInt(), total <= 0) }
        }
    }

    fun cancelAll(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancelAll()
    }

    fun cancel(context: Context, id: Int) {
        context.getSystemService(NotificationManager::class.java)?.cancel(id)
    }

    fun notify(context: Context, id: Int, notification: Notification) {
        context.getSystemService(NotificationManager::class.java)?.notify(id, notification)
    }

    /** AI 思考/回复 实时活动（上岛） */
    fun showAiLive(context: Context, title: String, text: String) {
        val n = buildLiveUpdate(context, title = title, text = text, current = 0, total = 0)
        notify(context, ID_AI_LIVE, n)
    }

    fun cancelAiLive(context: Context) {
        cancel(context, ID_AI_LIVE)
    }

    /**
     * 回复生成完成后的「等待查看」通知：收起 AI 思考上岛（ongoing）卡片，改发一条焦点通知提醒用户
     * 回来看回复（用户离开对话页 / 切到后台时尤其有用）。复用 [ID_AI_LIVE] 同一通知槽位，不新增常驻通知。
     */
    fun notifyReplyReady(context: Context, preview: String) {
        cancelAiLive(context)
        val n = buildFocus(context, "Eta Duo · 回复已生成", preview.take(120))
        notify(context, ID_AI_LIVE, n)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        val gb = mb / 1024.0
        return "%.2f GB".format(gb)
    }

    /** 给下载服务的广播 Action（通知按钮） */
    const val ACTION_PAUSE = "io.github.mangi.eta.duo.action.PAUSE_DOWNLOAD"
    const val ACTION_RESUME = "io.github.mangi.eta.duo.action.RESUME_DOWNLOAD"
    const val ACTION_CANCEL = "io.github.mangi.eta.duo.action.CANCEL_DOWNLOAD"
    const val EXTRA_DOWNLOAD_ID = "eta_duo_download_id"
}
