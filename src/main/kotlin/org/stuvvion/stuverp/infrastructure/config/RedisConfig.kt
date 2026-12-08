package org.stuvvion.stuverp.infrastructure.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory
import org.springframework.data.redis.core.ReactiveRedisTemplate
import org.springframework.data.redis.serializer.RedisSerializationContext
import org.springframework.data.redis.serializer.StringRedisSerializer
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.jacksonObjectMapper

@Configuration
class RedisConfig {

    /**
     * Value type kept as String on purpose: values are JSON produced/consumed
     * explicitly by RedisCacheAdapter via ObjectMapper.readValue(json, targetClass).
     * This avoids Jackson polymorphic default-typing (a known deserialization-gadget
     * / RCE risk) while still giving RedisCacheAdapter full type safety per call.
     */
    @Bean
    fun reactiveRedisTemplate(factory: ReactiveRedisConnectionFactory): ReactiveRedisTemplate<String, String> {
        val serializer = StringRedisSerializer()
        val context = RedisSerializationContext.newSerializationContext<String, String>(serializer)
            .value(serializer)
            .hashValue(serializer)
            .build()
        return ReactiveRedisTemplate(factory, context)
    }

    @Bean
    fun cacheObjectMapper(): ObjectMapper = jacksonObjectMapper()
}