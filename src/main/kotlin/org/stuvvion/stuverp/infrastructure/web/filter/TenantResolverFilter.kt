package org.stuvvion.stuverp.infrastructure.web.filter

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
import org.stuvvion.stuverp.core.saas.TenantContextHolder
import reactor.core.publisher.Mono
import java.util.UUID

/**
 * Propaga el tenant al contexto de Reactor desde el claim `org_id` del token validado de Management.
 * Nunca se acepta una cabecera X-Tenant-ID del cliente (el TenantWebFilter anterior lo hacía y permitía
 * suplantar a otro tenant). Sin `org_id` válido => 403.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10) // después de la autenticación
class TenantResolverFilter : WebFilter {

    private val exempt = listOf("/actuator", "/openapi", "/api/v1/public/jobs")

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()
        if (exempt.any { path.startsWith(it) }) return chain.filter(exchange)

        // El cierre de períodos es de toda la organización: ignora la entidad elegida.
        val header = exchange.request.headers.getFirst(ENTITY_HEADER)?.takeUnless { "/periods" in path }
        val entity = header?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (header != null && entity == null) {
            exchange.response.statusCode = HttpStatus.BAD_REQUEST
            return exchange.response.setComplete()
        }

        // Optional evita que "sin tenant" (Mono vacío) dispare switchIfEmpty DESPUÉS de procesar la petición.
        return ReactiveSecurityContextHolder.getContext()
            .map { java.util.Optional.ofNullable(orgOf(it.authentication?.principal)) }
            .defaultIfEmpty(java.util.Optional.empty())
            .flatMap { org ->
                if (org.isPresent) chain.filter(exchange).contextWrite {
                    val scoped = it.put(TenantContextHolder.TENANT_ID_KEY, org.get().toString())
                    if (entity == null) scoped else scoped.put(TenantContextHolder.LEGAL_ENTITY_ID_KEY, entity.toString())
                }
                else forbidden(exchange)
            }
    }

    private companion object { const val ENTITY_HEADER = "X-Legal-Entity" }

    private fun orgOf(principal: Any?): UUID? =
        (principal as? Jwt)?.getClaimAsString("org_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun forbidden(exchange: ServerWebExchange): Mono<Void> {
        exchange.response.statusCode = HttpStatus.FORBIDDEN
        exchange.response.headers.contentType = MediaType.APPLICATION_JSON
        val body = """{"error":"token sin organización"}""".toByteArray()
        return exchange.response.writeWith(Mono.just(exchange.response.bufferFactory().wrap(body)))
    }
}
