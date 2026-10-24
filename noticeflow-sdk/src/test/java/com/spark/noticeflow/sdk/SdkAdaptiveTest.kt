package com.spark.noticeflow.sdk

import com.spark.noticeflow.sdk.adaptive.SdkAdaptiveConfig
import com.spark.noticeflow.sdk.adaptive.SdkAppClassifier
import com.spark.noticeflow.sdk.adaptive.SdkCaptureAuditLog
import com.spark.noticeflow.sdk.adaptive.SdkConfidenceScorer
import com.spark.noticeflow.sdk.adaptive.SdkContentMapper
import com.spark.noticeflow.sdk.adaptive.SdkPolicyController
import com.spark.noticeflow.sdk.adaptive.SdkRuleEvaluator
import com.spark.noticeflow.sdk.adaptive.SdkAutoSessionRouter
import com.spark.noticeflow.sdk.session.SdkNotificationMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkAdaptiveTest {

    @Test
    fun `app classifier classifies builtin and heuristic`() {
        val classifier = SdkAppClassifier()
        assertEquals(SdkAppClassifier.Category.MEDIA, classifier.classify("com.netease.cloudmusic"))
        assertEquals(SdkAppClassifier.Category.SOCIAL, classifier.classify("com.tencent.mm"))
        assertEquals(SdkAppClassifier.Category.MEDIA, classifier.classify("com.example.audio.player"))
        assertEquals(SdkAppClassifier.Category.UTILITY, classifier.classify("com.example.downloader"))
        // 动态覆盖
        classifier.setCategory("com.tencent.mm", SdkAppClassifier.Category.MEDIA)
        assertEquals(SdkAppClassifier.Category.MEDIA, classifier.classify("com.tencent.mm"))
    }

    @Test
    fun `policy controller whitelist and blacklist precedence`() {
        val policy = SdkPolicyController()
        policy.addBlacklist("com.blocked.app")
        policy.addWhitelist("com.blocked.app")
        // 加白后黑名单移除
        assertTrue(policy.isWhitelisted("com.blocked.app"))
        assertTrue(policy.decide("com.blocked.app", "MEDIA", true, 0).allow)

        policy.addBlacklist("com.blocked.app")
        assertFalse(policy.decide("com.blocked.app", "MEDIA", true, 0).allow)

        // 分类规则
        policy.setCategoryRule("SOCIAL", false)
        assertFalse(policy.decide("com.social.app", "SOCIAL", true, 0).allow)
        // 白名单优先于分类规则
        policy.addWhitelist("com.social.app")
        assertTrue(policy.decide("com.social.app", "SOCIAL", true, 0).allow)
    }

    @Test
    fun `policy foreground and capacity`() {
        val policy = SdkPolicyController()
        policy.setForegroundOnly(true)
        assertFalse(policy.decide("com.bg.app", "MEDIA", false, 0).allow)
        policy.setMaxIslands(2)
        assertFalse(policy.decide("com.fg.app", "MEDIA", true, 2).allow)
        assertTrue(policy.decide("com.fg.app", "MEDIA", true, 1).allow)
    }

    @Test
    fun `confidence scorer ranges and adapts to history`() {
        val scorer = SdkConfidenceScorer()
        val good = scorer.score(
            SdkConfidenceScorer.Input(
                titleLength = 10,
                textLength = 50,
                isOngoing = true,
                category = "MEDIA",
                progressExtracted = true,
            ),
        )
        assertTrue(good >= 0.7)

        val bad = scorer.score(
            SdkConfidenceScorer.Input(
                titleLength = 0,
                textLength = 0,
                isOngoing = false,
                category = "SOCIAL",
                progressExtracted = false,
            ),
        )
        assertTrue(bad < good)

        scorer.recordOutcome(true)
        scorer.recordOutcome(true)
        assertTrue(scorer.historySuccessRate() > 0.5)
    }

    @Test
    fun `content mapper cleans and extracts progress`() {
        val mapper = SdkContentMapper()
        assertEquals("hello world", mapper.clean("  [通知] hello   world  "))
        assertEquals(45, mapper.extractProgress("下载进度 45%"))
        assertEquals(null, mapper.extractProgress("没有进度"))

        val mapped = mapper.map("com.example.music", "正在播放", "歌曲名 50%", "media_play")
        assertTrue(mapped.isMediaLike)
        assertEquals(50, mapped.progress)
        assertNotNull(mapped.title)
    }

    @Test
    fun `notification mapper filters private and maps media`() {
        val mapper = SdkNotificationMapper()
        val system = mapper.map(
            SdkNotificationMapper.CapturedNotification(
                packageName = "android",
                title = "x",
                text = "y",
                category = null,
                isOngoing = true,
                postTimeMillis = 0,
            ),
        )
        assertFalse(system.applicable)

        val media = mapper.map(
            SdkNotificationMapper.CapturedNotification(
                packageName = "com.netease.cloudmusic",
                title = "正在播放",
                text = "周杰伦 - 晴天",
                category = "media_play",
                isOngoing = true,
                postTimeMillis = 0,
            ),
        )
        assertTrue(media.applicable)
        assertEquals(SdkNotificationMapper.ContentType.MEDIA, media.contentType)
    }

    @Test
    fun `auto session router routes create update ignore`() {
        val router = SdkAutoSessionRouter()
        var active: String? = null
        var lastCreated = 0L
        val lookup = object : SdkAutoSessionRouter.SessionLookup {
            override fun findActiveSession(packageName: String): String? = active
            override fun lastCreatedAt(packageName: String): Long = lastCreated
        }
        // 无活跃 → CREATE
        val create = router.route("com.example.music", SdkNotificationMapper.ContentType.MEDIA, lookup)
        assertEquals(SdkAutoSessionRouter.Action.CREATE, create.action)
        active = create.sessionId
        lastCreated = System.currentTimeMillis()
        // 有活跃 → UPDATE
        val update = router.route("com.example.music", SdkNotificationMapper.ContentType.MEDIA, lookup)
        assertEquals(SdkAutoSessionRouter.Action.UPDATE, update.action)
        assertEquals(active, update.sessionId)
        // 防抖：active=null 但刚创建 → IGNORE
        active = null
        val ignore = router.route("com.example.music", SdkNotificationMapper.ContentType.MEDIA, lookup, debounceMillis = 60_000)
        assertEquals(SdkAutoSessionRouter.Action.IGNORE, ignore.action)
    }

    @Test
    fun `rule evaluator enforces frequency cap`() {
        val evaluator = SdkRuleEvaluator()
        val rules = SdkRuleEvaluator.Rules(
            startHour = 0,
            endHour = 23,
            maxPerAppPerMinute = 2,
            maxGlobalPerMinute = 100,
        )
        assertTrue(evaluator.evaluate("com.a", rules))
        assertTrue(evaluator.evaluate("com.a", rules))
        assertFalse(evaluator.evaluate("com.a", rules)) // 单应用超限
        assertTrue(evaluator.evaluate("com.b", rules))
    }

    @Test
    fun `adaptive config snapshot and apply roundtrip`() {
        val config = SdkAdaptiveConfig()
        config.captureEnabled = false
        config.minConfidence = 0.7
        config.maxAutoIslands = 5
        val snapshot = config.snapshot()

        val restored = SdkAdaptiveConfig()
        restored.apply(snapshot)
        assertFalse(restored.captureEnabled)
        assertEquals(0.7, restored.minConfidence, 0.001)
        assertEquals(5, restored.maxAutoIslands)
    }

    @Test
    fun `audit log records and counts decisions`() {
        val log = SdkCaptureAuditLog(10)
        log.record("com.a", "t1", SdkCaptureAuditLog.Decision.ISLAND_CREATED, "ok", confidence = 0.8)
        log.record("com.a", "t2", SdkCaptureAuditLog.Decision.REJECTED_POLICY, "blocked")
        assertEquals(2, log.recent().size)
        val counts = log.decisionCounts()
        assertEquals(1, counts[SdkCaptureAuditLog.Decision.ISLAND_CREATED])
        assertEquals(1, counts[SdkCaptureAuditLog.Decision.REJECTED_POLICY])
    }
}
