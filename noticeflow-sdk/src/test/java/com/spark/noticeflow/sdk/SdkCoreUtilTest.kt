package com.spark.noticeflow.sdk

import com.spark.noticeflow.sdk.util.SdkJson
import com.spark.noticeflow.sdk.util.SdkLruCache
import com.spark.noticeflow.sdk.util.SdkRingBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkJsonTest {

    @Test
    fun `encode and decode roundtrip`() {
        val map = linkedMapOf(
            "name" to "sdk",
            "count" to 42,
            "ratio" to 0.5,
            "enabled" to true,
            "tags" to listOf("a", "b"),
            "nested" to linkedMapOf("k" to "v"),
            "nothing" to null,
        )
        val json = SdkJson.encode(map)
        val decoded = SdkJson.decode(json) as Map<*, *>
        assertEquals("sdk", decoded["name"])
        assertEquals(42L, decoded["count"])
        assertEquals(true, decoded["enabled"])
        assertEquals(listOf("a", "b"), decoded["tags"])
        @Suppress("UNCHECKED_CAST")
        assertEquals("v", (decoded["nested"] as Map<*, *>)["k"])
        assertNull(decoded["nothing"])
    }

    @Test
    fun `decode tolerates whitespace and unicode`() {
        val text = """  {"a" : "你好\n世界", "b": [1, 2.5, true, null]}  """
        val decoded = SdkJson.decode(text) as Map<*, *>
        assertEquals("你好\n世界", decoded["a"])
        assertEquals(listOf(1L, 2.5, true, null), decoded["b"])
    }

    @Test
    fun `quotes and backslashes are escaped`() {
        val json = SdkJson.encode(mapOf("s" to "a\"b\\c"))
        assertTrue(json.contains("\\\""))
        val decoded = SdkJson.decode(json) as Map<*, *>
        assertEquals("a\"b\\c", decoded["s"])
    }

    @Test
    fun `accessors return defaults on type mismatch`() {
        val map = mapOf("n" to "42", "b" to "true")
        assertEquals(42L, SdkJson.asLong(map["n"]))
        assertEquals(0L, SdkJson.asLong(map["missing"]))
        // asBoolean 兼容 "true"/"1" 等字符串表示
        assertTrue(SdkJson.asBoolean("true"))
        assertFalse(SdkJson.asBoolean("0"))
        // 无法解析的字符串 → 返回默认值
        assertFalse(SdkJson.asBoolean("maybe", default = false))
        assertTrue(SdkJson.asBoolean("maybe", default = true))
        assertEquals("default", SdkJson.asString(null, "default"))
    }
}

class SdkLruCacheTest {

    @Test
    fun `evicts least recently used when over capacity`() {
        val cache = SdkLruCache<String, Int>(2)
        cache.put("a", 1)
        cache.put("b", 2)
        cache.get("a") // 把 a 变最近使用
        cache.put("c", 3) // 应淘汰 b
        assertNull(cache.get("b"))
        assertEquals(1, cache.get("a"))
        assertEquals(3, cache.get("c"))
        assertEquals(2, cache.size)
    }

    @Test
    fun `update keeps same key`() {
        val cache = SdkLruCache<String, Int>(2)
        cache.put("a", 1)
        cache.put("a", 2)
        assertEquals(2, cache.get("a"))
        assertEquals(1, cache.size)
    }

    @Test
    fun `remove and clear`() {
        val cache = SdkLruCache<String, Int>(3)
        cache.put("a", 1)
        assertEquals(1, cache.remove("a"))
        assertNull(cache.get("a"))
        cache.put("b", 2)
        cache.clear()
        assertNull(cache.get("b"))
        assertEquals(0, cache.size)
    }
}

class SdkRingBufferTest {

    @Test
    fun `overwrites oldest when full`() {
        val buffer = SdkRingBuffer<Int>(3)
        buffer.add(1)
        buffer.add(2)
        buffer.add(3)
        assertEquals(listOf(1, 2, 3), buffer.snapshot())
        buffer.add(4)
        assertEquals(listOf(2, 3, 4), buffer.snapshot())
        assertTrue(buffer.isFull())
    }

    @Test
    fun `partial buffer snapshots in insertion order`() {
        val buffer = SdkRingBuffer<String>(5)
        buffer.add("x")
        buffer.add("y")
        assertEquals(listOf("x", "y"), buffer.snapshot())
        assertEquals(2, buffer.count())
    }

    @Test
    fun `clear resets state`() {
        val buffer = SdkRingBuffer<Int>(2)
        buffer.add(1)
        buffer.clear()
        assertEquals(0, buffer.count())
        assertEquals(emptyList<Int>(), buffer.snapshot())
        assertFalse(buffer.isFull())
    }
}
