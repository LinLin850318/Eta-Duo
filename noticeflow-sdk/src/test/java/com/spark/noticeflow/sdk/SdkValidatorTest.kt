package com.spark.noticeflow.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SdkValidator] 校验/裁剪规则单测。
 */
class SdkValidatorTest {

    @Test
    fun `valid sessionId passes`() {
        SdkValidator.validateSessionId("monitor:temperature_1")
        SdkValidator.validateSessionId("noticeflow-lyrics.v2")
    }

    @Test
    fun `blank sessionId rejected`() {
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateSessionId("")
        }
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateSessionId("   ")
        }
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateSessionId(null)
        }
    }

    @Test
    fun `illegal characters rejected`() {
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateSessionId("has space")
        }
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateSessionId("中文会话")
        }
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateSessionId("bad@chars")
        }
    }

    @Test
    fun `overlong sessionId rejected`() {
        val long = "a".repeat(SdkConstants.MAX_SESSION_ID_LENGTH + 1)
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateSessionId(long)
        }
    }

    @Test
    fun `title and text are trimmed and capped`() {
        val title = "  " + "长".repeat(SdkConstants.MAX_TITLE_LENGTH + 50) + "  "
        assertEquals(SdkConstants.MAX_TITLE_LENGTH, SdkValidator.sanitizeTitle(title).length)
        assertTrue(SdkValidator.sanitizeTitle("  hello  ") == "hello")

        val text = "x".repeat(SdkConstants.MAX_TEXT_LENGTH + 10)
        assertEquals(SdkConstants.MAX_TEXT_LENGTH, SdkValidator.sanitizeText(text).length)
    }

    @Test
    fun `fullText and capsule capped`() {
        val full = "f".repeat(SdkConstants.MAX_FULL_TEXT_LENGTH + 1)
        assertEquals(SdkConstants.MAX_FULL_TEXT_LENGTH, SdkValidator.sanitizeFullText(full)!!.length)
        assertNull(SdkValidator.sanitizeFullText("   "))
        assertNull(SdkValidator.sanitizeCapsule("  "))
    }

    @Test
    fun `uri validation`() {
        assertEquals("content://a/b", SdkValidator.validateUri("content://a/b", "iconUri"))
        assertNull(SdkValidator.validateUri("  ", "iconUri"))
        assertNull(SdkValidator.validateUri(null, "iconUri"))
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateUri("ftp://x", "iconUri")
        }
        val longUri = "content://" + "a".repeat(SdkConstants.MAX_URI_LENGTH)
        assertThrows(SdkValidator.SdkValidationException::class.java) {
            SdkValidator.validateUri(longUri, "iconUri")
        }
    }

    @Test
    fun `progress sanitized into range`() {
        assertEquals(50 to 100, SdkValidator.sanitizeProgress(50, 100))
        assertEquals(0 to 100, SdkValidator.sanitizeProgress(-5, 100))
        assertEquals(100 to 100, SdkValidator.sanitizeProgress(150, 100))
        assertEquals(3 to 10_000, SdkValidator.sanitizeProgress(3, 99_999))
        assertNull(SdkValidator.sanitizeProgress(null, 100).first)
        assertNull(SdkValidator.sanitizeProgress(5, null).second)
    }

    @Test
    fun `timeout capped`() {
        assertEquals(0, SdkValidator.sanitizeTimeoutSec(0))
        assertEquals(60, SdkValidator.sanitizeTimeoutSec(60))
        assertEquals(SdkConstants.MAX_TIMEOUT_SEC, SdkValidator.sanitizeTimeoutSec(Int.MAX_VALUE))
    }

    @Test
    fun `marquee threshold capped`() {
        assertEquals(0, SdkValidator.sanitizeMarqueeThreshold(-1))
        assertEquals(100, SdkValidator.sanitizeMarqueeThreshold(100))
        assertEquals(
            SdkConstants.MAX_FULL_TEXT_LENGTH,
            SdkValidator.sanitizeMarqueeThreshold(Int.MAX_VALUE),
        )
    }

    @Test
    fun `sanitizeRequest returns normalized copy`() {
        val req = SdkPostRequest(
            apiVersion = 0,
            sessionId = "demo:ok",
            title = "  标题  ",
            text = "正文",
            progress = 120,
            progressMax = 100,
            timeoutSec = -5,
        )
        val out = SdkValidator.sanitizeRequest(req)
        assertEquals(SdkConstants.API_VERSION, out.apiVersion)
        assertEquals("标题", out.title)
        assertEquals(100 to 100, out.progress to out.progressMax)
        assertEquals(0, out.timeoutSec)
        // 原对象不被修改（防御性复制）
        assertEquals(120, req.progress)
    }
}
