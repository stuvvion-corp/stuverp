package org.stuvvion.stuverp.web

import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.mock.http.server.reactive.MockServerHttpRequest
import org.springframework.mock.web.server.MockServerWebExchange
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.server.WebFilterChain
import org.stuvvion.stuverp.core.saas.EntitlementsPort
import org.stuvvion.stuverp.core.saas.ErpAccess
import org.stuvvion.stuverp.core.saas.ErpAccessLevel
import org.stuvvion.stuverp.core.saas.UpstreamUnavailableException
import org.stuvvion.stuverp.infrastructure.web.filter.PlanAccessFilter
import reactor.core.publisher.Mono
import java.util.UUID
import kotlin.test.assertEquals

class PlanAccessFilterTest {

    /** Devuelve el estado de rechazo (o null) y cuántas veces llegó la petición a la aplicación. */
    private fun run(method: HttpMethod, path: String, access: () -> ErpAccess): Pair<HttpStatus?, Int> {
        val filter = PlanAccessFilter(object : EntitlementsPort {
            override suspend fun access(organizationId: UUID) = access()
        })
        var calls = 0
        val chain = WebFilterChain { Mono.fromRunnable { calls++ } }
        val jwt = Jwt.withTokenValue("t").header("alg", "RS256").claim("org_id", UUID.randomUUID().toString()).build()
        val exchange = MockServerWebExchange.from(MockServerHttpRequest.method(method, path).build())
        filter.filter(exchange, chain)
            .contextWrite(ReactiveSecurityContextHolder.withAuthentication(JwtAuthenticationToken(jwt)))
            .block()
        return exchange.response.statusCode?.let { HttpStatus.valueOf(it.value()) } to calls
    }

    private val path = "/api/v1/hr/employees"

    @Test
    fun `con el producto contratado la petición pasa una sola vez`() {
        assertEquals(null to 1, run(HttpMethod.POST, path) { ErpAccess(ErpAccessLevel.FULL) })
    }

    @Test
    fun `sin el producto no llega a la aplicación`() {
        assertEquals(HttpStatus.PAYMENT_REQUIRED to 0, run(HttpMethod.GET, path) { ErpAccess(ErpAccessLevel.NONE, "sin suscripción") })
    }

    @Test
    fun `con la suscripción suspendida solo se puede consultar`() {
        val lapsed = { ErpAccess(ErpAccessLevel.READ_ONLY) }
        assertEquals(null to 1, run(HttpMethod.GET, path, lapsed))
        assertEquals(HttpStatus.PAYMENT_REQUIRED to 0, run(HttpMethod.POST, path, lapsed))
    }

    @Test
    fun `si Management no responde se cierra`() {
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE to 0, run(HttpMethod.GET, path) { throw UpstreamUnavailableException("x") })
    }

    @Test
    fun `el portal público de empleo no pide plan`() {
        assertEquals(null to 1, run(HttpMethod.GET, "/api/v1/public/jobs") { error("no debe consultarse") })
    }
}
