package com.spark.noticeflow.sdk

import com.spark.noticeflow.sdk.capability.SdkCapabilityRegistry
import com.spark.noticeflow.sdk.capability.SdkDegradationPlanner
import com.spark.noticeflow.sdk.capability.SdkProtocolNegotiator
import com.spark.noticeflow.sdk.reliability.SdkCooldownGate
import com.spark.noticeflow.sdk.reliability.SdkFailureClassifier
import com.spark.noticeflow.sdk.reliability.SdkIdempotencyStore
import com.spark.noticeflow.sdk.reliability.SdkOutbox
import com.spark.noticeflow.sdk.reliability.SdkRetryBudget
import com.spark.noticeflow.sdk.reliability.SdkRetryOrchestrator
import com.spark.noticeflow.sdk.session.SdkBulkDispatcher
import com.spark.noticeflow.sdk.session.SdkContentDeduplicator
import com.spark.noticeflow.sdk.session.SdkContentPipeline
import com.spark.noticeflow.sdk.session.SdkSessionLifecycle
import com.spark.noticeflow.sdk.session.SdkSessionPool
import com.spark.noticeflow.sdk.session.SdkSessionSnapshotStore
import com.spark.noticeflow.sdk.session.SdkTemplateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkCapabilityTest {

    @Test
    fun `capability registry sync and query`() {
        val registry = SdkCapabilityRegistry()
        registry.sync(
            listOf(
                SdkCapability(name = SdkConstants.CAP_POST_CUSTOM, supported = true),
                SdkCapability(name = SdkConstants.CAP_UPDATE, supported = false),
            ),
        )
        assertTrue(registry.isAvailable(SdkConstants.CAP_POST_CUSTOM))
        assertFalse(registry.isAvailable(SdkConstants.CAP_UPDATE))
        assertFalse(registry.isAvailable("missing"))
        assertTrue(registry.hasAny())
        registry.clear()
        assertFalse(registry.hasAny())
    }

    @Test
    fun `protocol negotiator computes intersection`() {
        val negotiator = SdkProtocolNegotiator()
        val result = negotiator.negotiate(
            hostVersion = 1,
            hostCapabilities = setOf(SdkConstants.CAP_POST_CUSTOM, SdkConstants.CAP_UPDATE),
            clientCapabilities = setOf(SdkConstants.CAP_POST_CUSTOM, SdkConstants.CAP_DISMISS),
        )
        assertTrue(result.compatible)
        assertEquals(1, result.maxSupportedVersion)
        assertEquals(setOf(SdkConstants.CAP_POST_CUSTOM), result.negotiatedCapabilities)
    }

    @Test
    fun `negotiator rejects out of range host version`() {
        val negotiator = SdkProtocolNegotiator()
        val result = negotiator.negotiate(hostVersion = 99, hostCapabilities = emptySet())
        assertFalse(result.compatible)
        assertNotNull(result.reason)
    }

    @Test
    fun `degradation planner picks levels`() {
        val planner = SdkDegradationPlanner()
        assertEquals(
            SdkDegradationPlanner.Level.DIRECT,
            planner.plan(SdkConstants.CAP_POST_CUSTOM, available = true).level,
        )
        assertEquals(
            SdkDegradationPlanner.Level.ABORT,
            planner.plan(SdkConstants.CAP_POST_CUSTOM, available = false, circuitOpen = true).level,
        )
        assertEquals(
            SdkDegradationPlanner.Level.DEFERRED,
            planner.plan(SdkConstants.CAP_POST_CUSTOM, available = true, rateLimited = true).level,
        )
        assertEquals(
            SdkDegradationPlanner.Level.NOTIFICATION,
            planner.plan(SdkConstants.CAP_POST_CUSTOM, available = false, hasNotificationFallback = true).level,
        )
    }
}

class SdkReliabilityCoreTest {

    @Test
    fun `failure classifier maps codes`() {
        assertEquals(SdkFailureClassifier.Category.TRANSIENT, SdkFailureClassifier.classify(SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE))
        assertEquals(SdkFailureClassifier.Category.TRANSIENT, SdkFailureClassifier.classify(SdkConstants.CODE_ERROR_RATE_LIMITED))
        assertEquals(SdkFailureClassifier.Category.PERMANENT, SdkFailureClassifier.classify(SdkConstants.CODE_ERROR_UNAUTHORIZED))
        assertEquals(SdkFailureClassifier.Category.BUSINESS_REJECT, SdkFailureClassifier.classify(SdkConstants.CODE_ERROR_QUOTA_EXCEEDED))
        assertTrue(SdkFailureClassifier.isRetryable(SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE))
        assertFalse(SdkFailureClassifier.isRetryable(SdkConstants.CODE_ERROR_UNSUPPORTED))
    }

    @Test
    fun `retry orchestrator budgets attempts`() {
        val orchestrator = SdkRetryOrchestrator(maxAttempts = 2)
        val first = orchestrator.next(attempt = 0, success = false, code = SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE)
        assertTrue(first.shouldRetry)
        assertEquals(1, first.attempt)
        val second = orchestrator.next(attempt = 1, success = false, code = SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE)
        assertTrue(second.shouldRetry)
        val third = orchestrator.next(attempt = 2, success = false, code = SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE)
        assertFalse(third.shouldRetry)
    }

    @Test
    fun `retry orchestrator stops on permanent error and circuit open`() {
        val orchestrator = SdkRetryOrchestrator(maxAttempts = 5)
        val permanent = orchestrator.next(0, false, SdkConstants.CODE_ERROR_UNAUTHORIZED)
        assertFalse(permanent.shouldRetry)
        val circuit = orchestrator.next(0, false, SdkConstants.CODE_ERROR_SERVICE_UNAVAILABLE, circuitOpen = true)
        assertFalse(circuit.shouldRetry)
    }

    @Test
    fun `idempotency store dedupes and releases`() {
        val store = SdkIdempotencyStore()
        assertTrue(store.tryAcquire("fp1"))
        assertFalse(store.tryAcquire("fp1"))
        store.release("fp1")
        assertTrue(store.tryAcquire("fp1"))
    }

    @Test
    fun `outbox enqueues polls and drops over capacity`() {
        val outbox = SdkOutbox(capacity = 2)
        outbox.enqueue(SdkOutbox.OutboxEntry("r1", "pkg", "update", null, 0))
        outbox.enqueue(SdkOutbox.OutboxEntry("r2", "pkg", "update", null, 0))
        outbox.enqueue(SdkOutbox.OutboxEntry("r3", "pkg", "update", null, 0))
        assertEquals(2, outbox.sizeNow)
        assertTrue(outbox.droppedCount > 0)
        assertNotNull(outbox.poll())
        assertEquals(1, outbox.sizeNow)
    }

    @Test
    fun `retry budget limits window`() {
        val budget = SdkRetryBudget(maxRetriesPerWindow = 2, windowMillis = 60_000)
        assertTrue(budget.tryConsume())
        assertTrue(budget.tryConsume())
        assertFalse(budget.tryConsume())
        assertEquals(2, budget.used())
        assertEquals(0, budget.remaining())
    }

    @Test
    fun `cooldown gate blocks repeat within window`() {
        val gate = SdkCooldownGate(defaultCooldownMillis = 5_000)
        assertTrue(gate.tryAllow("k"))
        assertFalse(gate.tryAllow("k"))
        assertTrue(gate.tryAllow("other"))
    }
}

class SdkSessionTest {

    @Test
    fun `content pipeline validates and normalizes`() {
        val pipeline = SdkContentPipeline()
        val valid = pipeline.process(
            SdkPostRequest(
                sessionId = "sdk-1",
                title = "  标题  ",
                text = "正文",
            ),
        )
        assertTrue(valid.valid)
        assertEquals("标题", valid.normalized?.title)

        val blank = pipeline.process(SdkPostRequest(sessionId = "", title = "", text = ""))
        assertFalse(blank.valid)
        assertTrue(blank.issues.contains(SdkContentPipeline.Issue.SESSION_ID_BLANK))
    }

    @Test
    fun `session pool put get remove`() {
        val pool = SdkSessionPool(capacity = 4)
        pool.put(SdkSessionPool.SessionSummary(sessionId = "s1", title = "t1"))
        assertTrue(pool.contains("s1"))
        assertNotNull(pool.get("s1"))
        pool.recordCall("s1")
        assertEquals(1, pool.get("s1")?.callCount)
        pool.remove("s1")
        assertFalse(pool.contains("s1"))
        assertEquals(0, pool.size())
    }

    @Test
    fun `session lifecycle transitions`() {
        val lifecycle = SdkSessionLifecycle()
        lifecycle.create("s1")
        assertEquals(SdkSessionLifecycle.State.CREATED, lifecycle.stateOf("s1"))
        lifecycle.activate("s1")
        lifecycle.update("s1")
        assertEquals(SdkSessionLifecycle.State.UPDATED, lifecycle.stateOf("s1"))
        lifecycle.close("s1")
        assertNull(lifecycle.stateOf("s1"))
        // create/activate/update/close 共 4 次迁移
        assertEquals(4, lifecycle.transitions("s1").size)
    }

    @Test
    fun `snapshot store roundtrips sessions`() {
        val pool = SdkSessionPool()
        pool.put(SdkSessionPool.SessionSummary(sessionId = "s1", title = "标题", callCount = 3))
        val store = SdkSessionSnapshotStore()
        val json = store.encodePool(pool)

        val restored = SdkSessionPool()
        store.restoreInto(restored, json)
        val session = restored.get("s1")
        assertNotNull(session)
        assertEquals("标题", session?.title)
        assertEquals(3, session?.callCount)
    }

    @Test
    fun `template manager dedupes identical fields`() {
        val manager = SdkTemplateManager()
        assertTrue(manager.checkAndRecord("s1", "music_progress", mapOf("p" to "30")))
        assertFalse(manager.checkAndRecord("s1", "music_progress", mapOf("p" to "30")))
        assertTrue(manager.checkAndRecord("s1", "music_progress", mapOf("p" to "31")))
    }

    @Test
    fun `content deduplicator normalizes fuzzy duplicates`() {
        val dedup = SdkContentDeduplicator()
        assertTrue(dedup.checkAndRecord("s1", "Hello   World!"))
        assertFalse(dedup.checkAndRecord("s1", "hello world"))
        assertTrue(dedup.checkAndRecord("s1", "different content"))
    }

    @Test
    fun `bulk dispatcher submits all when under throttle`() {
        val dispatcher = SdkBulkDispatcher(
            batchSize = 2,
            batchIntervalMillis = 0,
            maxPerWindow = 100,
            throttleWindowMillis = 60_000,
        )
        val items = listOf("a", "b", "c", "d")
        val submitted = mutableListOf<String>()
        val result = kotlinx.coroutines.runBlocking {
            dispatcher.dispatch(items) { submitted.add(it) }
        }
        assertEquals(4, result.succeeded.size)
        assertEquals(0, result.failed.size)
        assertEquals(0, result.skippedByThrottle)
        assertEquals(listOf("a", "b", "c", "d"), submitted)
    }
}
