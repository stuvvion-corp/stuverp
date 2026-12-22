package org.stuvvion.stuverp

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Date
import java.util.UUID

/**
 * Levanta el contexto completo con PostgreSQL real. Los servicios externos (Redis, Management, IA, correo) usan valores
 * ficticios: basta con que la configuración resuelva y los beans encajen. Se omite si no hay Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StuverpApplicationTests {
    @LocalServerPort var port = 0
    private val http = HttpClient.newHttpClient()

    /** Token como los de Management: RS256 y `iss` en texto plano, no una URL. */
    private fun token(role: String = "OWNER", issuer: String = "stuvvion-management-tenant", org: UUID = UUID.randomUUID()): String =
        SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build(),
            JWTClaimsSet.Builder().issuer(issuer).audience("stuvvion-management").subject(UUID.randomUUID().toString())
                .claim("org_id", org.toString()).claim("role", role).expirationTime(Date(System.currentTimeMillis() + 300_000)).build(),
        ).apply { sign(RSASSASigner(key)) }.serialize()

    private fun get(path: String, token: String? = null): HttpResponse<String> =
        http.send(HttpRequest.newBuilder(URI("http://localhost:$port$path")).apply { token?.let { header("Authorization", "Bearer $it") } }.build(), HttpResponse.BodyHandlers.ofString())

    @Test
    fun `acepta los tokens de Management y rechaza los demas`() {
        assertEquals(200, get("/api/v1/erp/access/me", token()).statusCode())
        assertEquals(401, get("/api/v1/erp/access/me", token(issuer = "otro")).statusCode())
        assertEquals(401, get("/api/v1/erp/access/me").statusCode())
    }

    @Test
    fun `cada organizacion ve su propia actividad y solo su propietario`() {
        val org = UUID.randomUUID()
        val owner = token(org = org)
        val other = token()
        val id = UUID.randomUUID()
        assertTrue(get("/api/v1/hr/org/units", owner).headers().firstValue("X-Request-Id").isPresent)
        assertEquals(404, get("/api/v1/hr/org/units/$id", owner).statusCode())
        assertEquals(200, get("/api/v1/hr/org/units", other).statusCode())

        val base = "/api/v1/observability"
        var overview = ""
        for (i in 1..40) {
            overview = get("$base/overview?period=24h", owner).body()
            if ("\"requests\":2" in overview) break
            Thread.sleep(250)
        }
        // Dos peticiones de una persona: la de otra organización y las consultas de observabilidad no cuentan.
        assertTrue("\"totals\":{\"requests\":2,\"errors4xx\":1,\"errors5xx\":0,\"users\":1" in overview, overview)
        assertTrue("/api/v1/hr/org/units/{id}" in overview && id.toString() !in overview, overview)

        val errors = get("$base/requests?minStatus=400", owner).body()
        assertEquals(1, Regex("\"requestId\"").findAll(errors).count(), errors)
        assertTrue("\"nextBefore\":null" !in get("$base/requests?limit=1", owner).body())
        assertEquals(403, get("$base/overview", token(role = "MEMBER", org = org)).statusCode())
        assertEquals(422, get("$base/overview?period=1y", owner).statusCode())
    }

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:17-alpine")

        private val key = RSAKeyGenerator(2048).keyID("k1").generate()
        private val jwks = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/jwks") { ex ->
                val body = JWKSet(key.toPublicJWK()).toString().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }

        @JvmStatic
        @AfterAll
        fun stop() = jwks.stop(0)

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val r2dbcUrl = { "r2dbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/${postgres.databaseName}" }
            registry.add("R2DBC_URL", r2dbcUrl)
            registry.add("R2DBC_READ_URL", r2dbcUrl)
            registry.add("POSTGRES_HOST") { postgres.host }
            registry.add("app.db.port") { postgres.firstMappedPort }
            registry.add("POSTGRES_DB") { postgres.databaseName }
            registry.add("POSTGRES_USER") { postgres.username }
            registry.add("POSTGRES_PASSWORD") { postgres.password }
            registry.add("MANAGEMENT_JWKS_URI") { "http://127.0.0.1:${jwks.address.port}/jwks" }
            registry.add("REDIS_TIMEOUT") { "2s" }
            registry.add("REDIS_URL") { "redis://localhost:6379" }
            // Base64 de 32 bytes nulos: clave ficticia, válida solo en longitud.
            registry.add("APP_ENCRYPTION_KEY") { "A".repeat(43) + "=" }
            EXTERNAL_URLS.forEach { name -> registry.add(name) { "http://localhost:1" } }
            EXTERNAL_VALUES.forEach { name -> registry.add(name) { "test" } }
        }

        private val EXTERNAL_URLS = listOf(
            "CORS_ALLOWED_ORIGINS", "OPENAI_BASE_URL", "DEEPSEEK_BASE_URL",
            "MANAGEMENT_BASE_URL", "MANAGEMENT_TOKEN_URL",
        )
        private val EXTERNAL_VALUES = listOf(
            "REDIS_USERNAME", "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "DEEPSEEK_API_KEY",
            "GOOGLE_PROJECT_ID", "GOOGLE_APPLICATION_CREDENTIALS",
            "BREVO_API_KEY", "BREVO_TEMPLATE_EMAIL_VERIFICATION", "BREVO_TEMPLATE_PASSWORD_RESET", "BREVO_TEMPLATE_PASSWORD_RESET_SUCCESS",
            "RESEND_API_KEY", "RESEND_FROM_EMAIL", "RESEND_FROM_NAME", "RESEND_EMAIL_VERIFICATION_TEMPLATE_ID",
            "MANAGEMENT_CLIENT_ID", "MANAGEMENT_CLIENT_SECRET",
        )
    }
}
