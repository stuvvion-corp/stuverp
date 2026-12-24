package org.stuvvion.stuverp.infrastructure.web.filter

import kotlinx.coroutines.reactor.mono
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import org.stuvvion.stuverp.core.saas.EntitlementsPort
import org.stuvvion.stuverp.core.saas.ErpAccessLevel
import org.stuvvion.stuverp.core.saas.UpstreamUnavailableException
import reactor.core.publisher.Mono
import java.util.Optional
import java.util.UUID

/**
 * Solo usa el ERP una organización que lo tiene contratado en Management: tener cuenta STUVVION no basta.
 * Sin plan => 402; suscripción suspendida o cancelada => solo lectura; Management sin responder => 503.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 9) // después de TenantResolverFilter
class PlanAccessFilter(private val entitlements: EntitlementsPort) : WebFilter {

    private val exempt = listOf("/actuator", "/openapi", "/api/v1/public/jobs")
    private val reading = setOf(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS)

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()
        if (exempt.any { path.startsWith(it) }) return chain.filter(exchange)

        // Optional: un Mono<Void> vacío no debe confundirse con "sin sesión" y procesar la petición dos veces.
        return ReactiveSecurityContextHolder.getContext()
            .map { Optional.ofNullable(orgOf(it.authentication?.principal)) }
            .defaultIfEmpty(Optional.empty())
            .flatMap { org ->
                if (!org.isPresent) return@flatMap chain.filter(exchange) // sin sesión o sin organización: ya lo rechazan antes
                mono { entitlements.access(org.get()) }
                    .map { access ->
                        val allowed = access.level == ErpAccessLevel.FULL ||
                            (access.level == ErpAccessLevel.READ_ONLY && exchange.request.method in reading)
                        Optional.ofNullable(if (allowed) null else HttpStatus.PAYMENT_REQUIRED to (access.reason ?: "el plan no incluye el ERP"))
                    }
                    .onErrorResume(UpstreamUnavailableException::class.java) {
                        Mono.just(Optional.of(HttpStatus.SERVICE_UNAVAILABLE to "no se pudo verificar el plan; reintenta en un momento"))
                    }
                    .flatMap { denied -> if (denied.isPresent) reject(exchange, denied.get().first, denied.get().second) else chain.filter(exchange) }
            }
    }

    private fun orgOf(principal: Any?): UUID? =
        (principal as? Jwt)?.getClaimAsString("org_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun reject(exchange: ServerWebExchange, status: HttpStatus, reason: String): Mono<Void> {
        exchange.response.statusCode = status
        exchange.response.headers.contentType = MediaType.APPLICATION_PROBLEM_JSON
        val title = if (status == HttpStatus.PAYMENT_REQUIRED) "Producto no contratado" else "Plan no verificado"
        val detail = if (status == HttpStatus.PAYMENT_REQUIRED) "Tu organización no puede usar el ERP: $reason. Contrátalo o revisa tu suscripción en STUVVION." else reason
        val safe = detail.replace("\\", "").replace("\"", "'")
        val body = """{"status":${status.value()},"title":"$title","detail":"$safe"}""".toByteArray()
        return exchange.response.writeWith(Mono.just(exchange.response.bufferFactory().wrap(body)))
    }
}
