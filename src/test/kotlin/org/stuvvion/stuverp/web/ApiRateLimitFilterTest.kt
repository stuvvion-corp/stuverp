package org.stuvvion.stuverp.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.mock.http.server.reactive.MockServerHttpRequest
import org.springframework.mock.web.server.MockServerWebExchange
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.server.WebFilterChain
import org.stuvvion.stuverp.infrastructure.web.PortalRateLimiter
import org.stuvvion.stuverp.infrastructure.web.filter.ApiRateLimitFilter
import reactor.core.publisher.Mono

class ApiRateLimitFilterTest {
    private val filter = ApiRateLimitFilter(PortalRateLimiter(), 2)

    private fun call(user: String): HttpStatus {
        val exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/gl/accounts"))
        val jwt = Jwt.withTokenValue("t").header("alg", "none").subject(user).build()
        filter.filter(exchange, WebFilterChain { Mono.empty() }).contextWrite(ReactiveSecurityContextHolder.withAuthentication(JwtAuthenticationToken(jwt))).block()
        return (exchange.response.statusCode ?: HttpStatus.OK) as HttpStatus
    }

    @Test
    fun `cada persona tiene su propio limite`() {
        assertEquals(listOf(HttpStatus.OK, HttpStatus.OK, HttpStatus.TOO_MANY_REQUESTS), List(3) { call("a") })
        assertEquals(HttpStatus.OK, call("b"))
    }
}
