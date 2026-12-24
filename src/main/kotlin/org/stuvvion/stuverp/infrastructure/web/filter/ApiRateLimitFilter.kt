package org.stuvvion.stuverp.infrastructure.web.filter

import org.springframework.beans.factory.annotation.Value
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import org.stuvvion.stuverp.infrastructure.web.PortalRateLimiter
import reactor.core.publisher.Mono

/**
 * Límite de peticiones por persona y minuto, para que un cliente en bucle o un token robado no acapare el servicio.
 * En memoria (por instancia); con varios nodos el límite global corresponde al gateway. `app.ratelimit.per-minute=0` lo desactiva.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 9) // después de la autenticación
class ApiRateLimitFilter(
    private val limiter: PortalRateLimiter,
    @Value("\${app.ratelimit.per-minute:600}") private val perMinute: Int,
) : WebFilter {

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        if (perMinute <= 0) return chain.filter(exchange)
        return ReactiveSecurityContextHolder.getContext()
            .map { java.util.Optional.ofNullable((it.authentication?.principal as? Jwt)?.subject) }
            .defaultIfEmpty(java.util.Optional.empty())
            .flatMap { user ->
                if (user.isEmpty || limiter.tryAcquire("api:${user.get()}", perMinute, WINDOW_MILLIS)) chain.filter(exchange)
                else tooMany(exchange)
            }
    }

    private fun tooMany(exchange: ServerWebExchange): Mono<Void> = exchange.response.run {
        statusCode = HttpStatus.TOO_MANY_REQUESTS
        headers.contentType = MediaType.APPLICATION_JSON
        headers.add("Retry-After", (WINDOW_MILLIS / 1000).toString())
        writeWith(Mono.just(bufferFactory().wrap("""{"error":"Too Many Requests","message":"Demasiadas peticiones; espere un minuto"}""".toByteArray())))
    }

    private companion object { const val WINDOW_MILLIS = 60_000L }
}
