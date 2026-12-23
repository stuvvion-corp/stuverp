package org.stuvvion.stuverp.infrastructure.web.filter

import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

/**
 * API heredada, retirada: no comprobaba permisos, parte de ella leía o borraba datos de otras organizaciones y otra devolvía cifras fijas.
 * Responde 410 con el reemplazo para que un cliente antiguo falle de forma explícita.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 4)
class RetiredApiFilter : WebFilter {
    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()
        val target = RETIRED.firstOrNull { (prefix, _) -> path == prefix || path.startsWith("$prefix/") }?.second ?: return chain.filter(exchange)
        val body = """{"error":"Gone","message":"Endpoint retirado: $target"}""".toByteArray()
        return exchange.response.run {
            statusCode = HttpStatus.GONE
            headers.contentType = MediaType.APPLICATION_JSON
            writeWith(Mono.just(bufferFactory().wrap(body)))
        }
    }

    companion object {
        val RETIRED = listOf(
            "/api/v1/invoices" to "use /api/v1/receivables/invoices; la emisión electrónica es del producto de facturación",
            "/api/v1/customers" to "use /api/v1/receivables/customers",
            "/api/v1/products" to "use /api/v1/inventory/items",
            "/api/v1/providers" to "use /api/v1/purchasing/suppliers",
            "/api/v1/companies" to "use /api/v1/org/entities",
            "/api/v1/tenants" to "las organizaciones se crean en Management",
            "/api/v1/auth" to "usuarios en Management; roles del ERP en /api/v1/erp/access",
            "/api/v1/accounting" to "use /api/v1/gl y /api/v1/budgets",
            "/api/v1/banking" to "use /api/v1/bank",
            "/api/v1/collection" to "use /api/v1/receivables/aging",
            "/api/v1/finance" to "use /api/v1/fixed-assets y /api/v1/gl/reports",
            "/api/v1/operations" to "use /api/v1/manufacturing y /api/v1/purchasing",
            "/api/v1/management" to "use /api/v1/command-center y /api/v1/intake/bulk",
            "/api/v1/whatsapp" to "sin reemplazo",
            "/api/v1/ai/fiscal" to "use /api/v1/intake/inbox",
            "/api/v1/ai/models" to "sin reemplazo",
        )
    }
}
