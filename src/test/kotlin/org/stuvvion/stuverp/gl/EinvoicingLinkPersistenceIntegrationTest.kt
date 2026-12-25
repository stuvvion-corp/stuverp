package org.stuvvion.stuverp.gl

import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator
import org.springframework.r2dbc.core.DatabaseClient
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingLink
import org.stuvvion.stuverp.infrastructure.persistence.intake.R2dbcEinvoicingLinkAdapter
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** SQL de la conexión con Facturación contra PostgreSQL real. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
class EinvoicingLinkPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }

    @Test fun `guarda, actualiza y borra la conexion de cada organizacion`() = runBlocking {
        val cf = PostgresqlConnectionFactory(PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
            .database(postgres.databaseName).username(postgres.username).password(postgres.password).build())
        ResourceDatabasePopulator(ClassPathResource("db/migration/V4__einvoicing_link.sql")).populate(cf).block()
        val links = R2dbcEinvoicingLinkAdapter(DatabaseClient.create(cf))
        val link = EinvoicingLink(UUID.randomUUID(), "v1:cifrado", LocalDate.of(2026, 12, 1), null, null, null, UUID.randomUUID())
        links.save(link)
        assertEquals(link, links.find(link.tenantId))
        val later = link.copy(syncedThrough = LocalDate.of(2026, 12, 2), lastAttempt = Instant.parse("2026-12-02T10:00:00Z"), lastError = "x")
        links.save(later)
        assertEquals(later, links.find(link.tenantId))
        links.delete(link.tenantId)
        assertNull(links.find(link.tenantId))
    }
}
