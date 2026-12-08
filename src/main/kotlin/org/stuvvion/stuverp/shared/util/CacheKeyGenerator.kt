package org.stuvvion.stuverp.shared.util

import tools.jackson.module.kotlin.jacksonObjectMapper
import java.security.MessageDigest

object CacheKeyGenerator {

    private val mapper = jacksonObjectMapper()

    fun generate(prefix: String, payload: Any): String {
        val json = mapper.writeValueAsString(payload)
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(json.toByteArray())
        val hex = hash.joinToString("") { "%02x".format(it) }
        return "$prefix:$hex"
    }
}