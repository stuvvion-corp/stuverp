package org.stuvvion.stuverp

import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * Levanta el contexto completo con PostgreSQL real. Los servicios externos (Redis, Management, IA, correo) usan valores
 * ficticios: basta con que la configuración resuelva y los beans encajen. Se omite si no hay Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class StuverpApplicationTests {

    @Test
    fun contextLoads() {
    }

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:17-alpine")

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
            registry.add("REDIS_TIMEOUT") { "2s" }
            registry.add("REDIS_URL") { "redis://localhost:6379" }
            // Base64 de 32 bytes nulos: clave ficticia, válida solo en longitud.
            registry.add("APP_ENCRYPTION_KEY") { "A".repeat(43) + "=" }
            EXTERNAL_URLS.forEach { name -> registry.add(name) { "http://localhost:1" } }
            EXTERNAL_VALUES.forEach { name -> registry.add(name) { "test" } }
        }

        private val EXTERNAL_URLS = listOf(
            "CORS_ALLOWED_ORIGINS", "OPENAI_BASE_URL", "DEEPSEEK_BASE_URL",
            "MANAGEMENT_JWKS_URI", "MANAGEMENT_BASE_URL", "MANAGEMENT_TOKEN_URL",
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
