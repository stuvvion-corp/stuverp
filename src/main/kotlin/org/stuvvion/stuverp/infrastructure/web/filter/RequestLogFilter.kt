package org.stuvvion.stuverp.infrastructure.web.filter

import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component
import org.springframework.web.ErrorResponse
import org.springframework.web.reactive.HandlerMapping
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import org.springframework.web.util.pattern.PathPattern
import org.stuvvion.stuverp.core.model.observability.RequestLog
import org.stuvvion.stuverp.core.saas.TenantContextHolder
import org.stuvvion.stuverp.core.service.observability.RequestLogBuffer
import reactor.core.publisher.Mono
import java.time.Instant
import java.util.Optional
import java.util.UUID

/** Registra cada petición de una organización y devuelve `X-Request-Id`. Va después de TenantResolverFilter, que fija el tenant. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 5)
class RequestLogFilter(private val buffer: RequestLogBuffer) : WebFilter {

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> = Mono.deferContextual { context ->
        val tenant = TenantContextHolder.getTenantId(context)
        if (tenant == null || exchange.request.path.value().startsWith("/api/v1/observability")) return@deferContextual chain.filter(exchange)
        val requestId = UUID.randomUUID()
        val start = System.nanoTime()
        exchange.response.headers.set("X-Request-Id", requestId.toString())
        ReactiveSecurityContextHolder.getContext()
            .map { Optional.ofNullable((it.authentication?.principal as? Jwt)?.subject?.let { s -> runCatching { UUID.fromString(s) }.getOrNull() }) }
            .defaultIfEmpty(Optional.empty())
            .flatMap { user ->
                var failure: Throwable? = null
                chain.filter(exchange).doOnError { failure = it }.doFinally {
                    runCatching {
                        buffer.record(RequestLog(tenant, requestId, exchange.request.method.name().take(8), route(exchange), status(exchange, failure),
                            ((System.nanoTime() - start) / 1_000_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), user.orElse(null), Instant.now()))
                    }
                }
            }
    }

    private fun route(ex: ServerWebExchange): String {
        val pattern = ex.getAttribute<PathPattern>(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)?.patternString
        return (pattern ?: if (ex.request.path.value() == "/graphql") "/graphql" else "(sin ruta)").take(200)
    }

    private fun status(ex: ServerWebExchange, failure: Throwable?): Int = when (failure) {
        null -> ex.response.statusCode?.value() ?: 200
        is ErrorResponse -> failure.statusCode.value()
        else -> 500
    }
}
