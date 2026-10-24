package com.spark.noticeflow.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SdkSessionManager] 本地会话快照单测。
 */
class SdkSessionManagerTest {

    private fun request(sessionId: String, title: String = "t", text: String = "x") =
        SdkPostRequest(apiVersion = SdkConstants.API_VERSION, sessionId = sessionId, title = title, text = text)

    @Test
    fun `submit flow tracks state`() {
        val mgr = SdkSessionManager()
        mgr.onSubmitted(request("a:1"))
        assertEquals(SessionState.PENDING, mgr.get("a:1")!!.state)

        mgr.onPostedResult(SdkPostResult(SdkConstants.CODE_OK, "a:1", "ok"))
        assertEquals(SessionState.POSTED, mgr.get("a:1")!!.state)
        assertNull(mgr.get("a:1")!!.lastErrorCode)
    }

    @Test
    fun `failure records error details`() {
        val mgr = SdkSessionManager()
        mgr.onSubmitted(request("a:2"))
        mgr.onFailure("a:2", SdkConstants.CODE_ERROR_UNAUTHORIZED, "denied")
        val status = mgr.get("a:2")!!
        assertEquals(SessionState.FAILED, status.state)
        assertEquals(SdkConstants.CODE_ERROR_UNAUTHORIZED, status.lastErrorCode)
        assertEquals("denied", status.lastErrorMessage)
    }

    @Test
    fun `update and dismiss transition`() {
        val mgr = SdkSessionManager()
        mgr.onSubmitted(request("a:3", title = "old"))
        mgr.onPostedResult(SdkPostResult(SdkConstants.CODE_OK, "a:3", "ok"))
        mgr.onUpdateSubmitted(request("a:3", title = "new"))
        assertEquals(SessionState.UPDATED, mgr.get("a:3")!!.state)
        assertEquals("new", mgr.get("a:3")!!.title)

        mgr.onDismissed("a:3")
        assertEquals(SessionState.DISMISSED, mgr.get("a:3")!!.state)
        assertEquals(0, mgr.activeCount())
    }

    @Test
    fun `active only includes live sessions`() {
        val mgr = SdkSessionManager()
        mgr.onSubmitted(request("a:1"))
        mgr.onPostedResult(SdkPostResult(SdkConstants.CODE_OK, "a:1", "ok"))
        mgr.onSubmitted(request("a:2"))
        mgr.onFailure("a:2", SdkConstants.CODE_ERROR_RATE_LIMITED, "rl")
        assertEquals(1, mgr.activeCount())
    }

    @Test
    fun `dismissAllLocal marks everything dismissed`() {
        val mgr = SdkSessionManager()
        mgr.onSubmitted(request("a:1"))
        mgr.onPostedResult(SdkPostResult(SdkConstants.CODE_OK, "a:1", "ok"))
        mgr.onSubmitted(request("a:2"))
        mgr.onPostedResult(SdkPostResult(SdkConstants.CODE_OK, "a:2", "ok"))
        mgr.dismissAllLocal()
        assertEquals(0, mgr.activeCount())
        assertEquals(SessionState.DISMISSED, mgr.get("a:1")!!.state)
        assertEquals(SessionState.DISMISSED, mgr.get("a:2")!!.state)
    }

    @Test
    fun `pruneStale removes old entries`() {
        val mgr = SdkSessionManager()
        mgr.onSubmitted(request("a:1"))
        mgr.onPostedResult(SdkPostResult(SdkConstants.CODE_OK, "a:1", "ok"))
        Thread.sleep(5)
        val removed = mgr.pruneStale(maxAgeMillis = 1)
        assertEquals(1, removed)
        assertNull(mgr.get("a:1"))
        assertTrue(mgr.getAll().isEmpty())
    }

    @Test
    fun `listener receives lifecycle events`() {
        val mgr = SdkSessionManager()
        val events = mutableListOf<SessionState>()
        val remove = mgr.addListener { events.add(it.state) }
        mgr.onSubmitted(request("a:9"))
        mgr.onPostedResult(SdkPostResult(SdkConstants.CODE_OK, "a:9", "ok"))
        assertEquals(listOf(SessionState.PENDING, SessionState.POSTED), events)
        remove()
        mgr.onDismissed("a:9")
        assertEquals(2, events.size) // 注销后不再收到事件
    }

    @Test
    fun `unknown session ops are no-ops`() {
        val mgr = SdkSessionManager()
        mgr.onDismissed("nope")
        mgr.onFailure("nope", 1, "x")
        mgr.onUpdateSubmitted(request("nope"))
        assertNull(mgr.get("nope"))
        assertNotNull(mgr.getAll().isEmpty() == true)
    }
}
