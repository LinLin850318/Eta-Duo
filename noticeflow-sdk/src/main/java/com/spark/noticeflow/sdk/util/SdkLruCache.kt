package com.spark.noticeflow.sdk.util

/**
 * 轻量线程安全 LRU 缓存：用于内容模板、URI 解析结果、能力快照等热点小对象的缓存。
 * 超出容量时淘汰最久未使用条目。非 Android 依赖（纯 JVM）。
 */
class SdkLruCache<K : Any, V : Any>(private val maxSize: Int) {

    private class Node<K, V>(val key: K, var value: V) {
        var prev: Node<K, V>? = null
        var next: Node<K, V>? = null
    }

    private val map = HashMap<K, Node<K, V>>()
    private var head: Node<K, V>? = null
    private var tail: Node<K, V>? = null

    init {
        require(maxSize > 0) { "maxSize must be > 0" }
    }

    @Synchronized
    fun get(key: K): V? {
        val node = map[key] ?: return null
        moveToHead(node)
        return node.value
    }

    @Synchronized
    fun put(key: K, value: V): V? {
        val existing = map[key]
        if (existing != null) {
            existing.value = value
            moveToHead(existing)
            return existing.value
        }
        val node = Node(key, value)
        map[key] = node
        pushHead(node)
        if (map.size > maxSize) {
            evictTail()
        }
        return null
    }

    @Synchronized
    fun remove(key: K): V? {
        val node = map.remove(key) ?: return null
        unlink(node)
        return node.value
    }

    @Synchronized
    fun clear() {
        map.clear()
        head = null
        tail = null
    }

    val size: Int get() = map.size

    private fun moveToHead(node: Node<K, V>) {
        if (node === head) return
        unlink(node)
        pushHead(node)
    }

    private fun pushHead(node: Node<K, V>) {
        node.prev = null
        node.next = head
        head?.prev = node
        head = node
        if (tail == null) tail = node
    }

    private fun unlink(node: Node<K, V>) {
        val prev = node.prev
        val next = node.next
        prev?.next = next
        next?.prev = prev
        if (node === head) head = next
        if (node === tail) tail = prev
        node.prev = null
        node.next = null
    }

    private fun evictTail() {
        val last = tail ?: return
        map.remove(last.key)
        unlink(last)
    }
}
