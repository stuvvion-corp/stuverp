package org.stuvvion.stuverp.infrastructure.web.filter

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

/**
 * Guards all endpoints under /api/v1/admin (including sub-paths).
 * Requires a static Super Admin API Key passed as the header X-SuperAdmin-Key.
 * In production this should be stored as an environment secret, not hardcoded.
 *
 * For JWT-based Super Admin auth, replace this with a JWT claim validator.
 */
@Component
class SuperAdminGuardFilter(
    @Value("\${app.super-admin.api-key:super-secret-change-me}") private val apiKey: String
) : WebFilter {

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()

        // Only enforce on admin routes
        if (!path.startsWith("/api/v1/admin")) {
            return chain.filter(exchange)
        }

        val providedKey = exchange.request.headers.getFirst("X-SuperAdmin-Key")

        if (providedKey.isNullOrBlank() || providedKey != apiKey) {
            exchange.response.statusCode = HttpStatus.FORBIDDEN
            val buffer = exchange.response.bufferFactory()
                .wrap("{\"error\":\"Forbidden: Invalid or missing Super Admin API key\"}".toByteArray())
            return exchange.response.writeWith(Mono.just(buffer))
        }

        return chain.filter(exchange)
    }
}