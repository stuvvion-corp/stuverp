package org.stuvvion.stuverp.gl

import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.core.io.ClassPathResource
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator
import org.springframework.r2dbc.core.DatabaseClient
import org.stuvvion.stuverp.core.port.output.intake.*
import org.stuvvion.stuverp.infrastructure.persistence.intake.R2dbcInboxAdapter
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant
import java.util.UUID

/** Bandeja de documentos contra PostgreSQL real: índice parcial por hash y aislamiento por tenant. Se omite sin Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DocumentInboxPersistenceIntegrationTest {
    companion object { @Container @JvmStatic val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine") }
    private lateinit var repo: R2dbcInboxAdapter
    private val user = UUID.randomUUID()

    @BeforeAll
    fun setUp() {
        val cf = PostgresqlConnectionFactory(PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
            .database(postgres.databaseName).username(postgres.username).password(postgres.password).build())
        val populator = ResourceDatabasePopulator(ClassPathResource("db/migration/V1__core.sql"), ClassPathResource("db/migration/V2__hr.sql"), ClassPathResource("db/migration/V3__erp.sql"))
        populator.populate(cf).block(); populator.populate(cf).block()
        repo = R2dbcInboxAdapter(DatabaseClient.create(cf))
    }
    private fun e(t: UUID, sha: String, st: InboxStatus) = InboxEntry(UUID.randomUUID(), t, sha, "a.xml", InboxKind.SALES_INVOICE, st, null, user, Instant.now())

    @Test fun `un archivo importado no se duplica, los fallidos si se registran y los tenants no se ven`() = runBlocking {
        val t1 = UUID.randomUUID(); val t2 = UUID.randomUUID(); val sha = "a".repeat(64)
        repo.insert(e(t1, sha, InboxStatus.FAILED)); repo.insert(e(t1, sha, InboxStatus.FAILED)); assertNull(repo.importedBySha(t1, sha))
        repo.insert(e(t1, sha, InboxStatus.IMPORTED)); repo.insert(e(t1, sha, InboxStatus.IMPORTED))                         // el segundo choca con el índice y se ignora
        assertEquals(InboxStatus.IMPORTED, repo.importedBySha(t1, sha)!!.status)
        assertEquals(3, repo.recent(t1, null, 50).size); assertEquals(1, repo.recent(t1, InboxStatus.IMPORTED, 50).size)
        assertNull(repo.importedBySha(t2, sha)); assertTrue(repo.recent(t2, null, 50).isEmpty())
        Unit
    }
}
