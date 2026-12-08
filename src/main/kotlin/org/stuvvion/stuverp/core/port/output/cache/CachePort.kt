package org.stuvvion.stuverp.core.port.output.cache

import java.time.Duration

interface CachePort {
    suspend fun <T : Any> get(key: String, clazz: Class<T>): T?
    suspend fun put(key: String, value: Any, ttl: Duration)
    suspend fun evict(key: String)
    suspend fun <T : Any> getList(key: String, clazz: Class<T>): List<T>?

    /** Atomic SADD-backed operations. Needed for structures like refresh-token
     *  families where a read-modify-write on a plain string key would lose
     *  updates under concurrent refresh calls (e.g. multiple browser tabs). */
    suspend fun addToSet(key: String, value: String, ttl: Duration)
    suspend fun getSet(key: String): Set<String>
}