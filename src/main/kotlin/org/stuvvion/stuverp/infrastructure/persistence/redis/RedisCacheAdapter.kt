package org.stuvvion.stuverp.infrastructure.persistence.redis

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.data.redis.core.ReactiveRedisTemplate
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.cache.CachePort
import tools.jackson.databind.ObjectMapper
import java.time.Duration

@Component
class RedisCacheAdapter(
    @Qualifier("reactiveRedisTemplate")
    private val redisTemplate: ReactiveRedisTemplate<String, String>,
    private val objectMapper: ObjectMapper
) : CachePort {
    private val logger = LoggerFactory.getLogger(RedisCacheAdapter::class.java)

    override suspend fun <T : Any> get(key: String, clazz: Class<T>): T? {
        return try {
            val json = redisTemplate.opsForValue().get(key).awaitSingleOrNull()
            if (json == null) {
                logger.debug("[CACHE MISS] $key")
                return null
            }
            logger.debug("[CACHE HIT] $key")
            objectMapper.readValue(json, clazz)
        } catch (e: Exception) {
            logger.error("Redis GET error for key=$key: ${e.message}", e)
            null
        }
    }

    override suspend fun put(key: String, value: Any, ttl: Duration) {
        try {
            val json = objectMapper.writeValueAsString(value)
            redisTemplate.opsForValue().set(key, json, ttl).awaitSingleOrNull()
            logger.debug("[CACHE PUT] $key ttl=$ttl")
        } catch (e: Exception) {
            logger.error("Redis PUT error for key=$key: ${e.message}", e)
        }
    }

    override suspend fun evict(key: String) {
        try {
            redisTemplate.delete(key).awaitSingleOrNull()
            logger.debug("[CACHE EVICT] $key")
        } catch (e: Exception) {
            logger.error("Redis EVICT error for key=$key: ${e.message}", e)
        }
    }

    override suspend fun <T : Any> getList(key: String, clazz: Class<T>): List<T>? {
        return try {
            val json = redisTemplate.opsForValue().get(key).awaitSingleOrNull()
            if (json == null) {
                logger.debug("[CACHE MISS LIST] $key")
                return null
            }
            logger.debug("[CACHE HIT LIST] $key")
            val listType = objectMapper.typeFactory.constructCollectionType(List::class.java, clazz)
            objectMapper.readValue(json, listType)
        } catch (e: Exception) {
            logger.error("Redis GET LIST error for key=$key: ${e.message}", e)
            null
        }
    }

    override suspend fun addToSet(key: String, value: String, ttl: Duration) {
        try {
            redisTemplate.opsForSet().add(key, value).awaitSingleOrNull()
            redisTemplate.expire(key, ttl).awaitSingleOrNull()
            logger.debug("[CACHE SADD] $key -> $value")
        } catch (e: Exception) {
            logger.error("Redis SADD error for key=$key: ${e.message}", e)
        }
    }

    override suspend fun getSet(key: String): Set<String> {
        return try {
            redisTemplate.opsForSet().members(key).collectList().awaitSingleOrNull()?.toSet() ?: emptySet()
        } catch (e: Exception) {
            logger.error("Redis SMEMBERS error for key=$key: ${e.message}", e)
            emptySet()
        }
    }
}