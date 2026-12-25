package org.stuvvion.stuverp.infrastructure.persistence.intake

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingLink
import org.stuvvion.stuverp.core.port.output.intake.EinvoicingLinkRepositoryPort
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Component
class R2dbcEinvoicingLinkAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : EinvoicingLinkRepositoryPort {
    override suspend fun find(tenantId: UUID): EinvoicingLink? =
        db.sql("SELECT * FROM einvoicing_links WHERE tenant_id = :t").bind("t", tenantId).map { r, _ ->
            EinvoicingLink(
                r.get("tenant_id", UUID::class.java)!!, r.get("api_key", String::class.java)!!, r.get("connected_on", LocalDate::class.java)!!,
                r.get("synced_through", LocalDate::class.java), r.get("last_attempt", OffsetDateTime::class.java)?.toInstant(),
                r.get("last_error", String::class.java), r.get("connected_by", UUID::class.java)!!,
            )
        }.awaitOneOrNull()

    override suspend fun save(link: EinvoicingLink) {
        db.sql(
            """INSERT INTO einvoicing_links (tenant_id, api_key, connected_on, synced_through, last_attempt, last_error, connected_by)
               VALUES (:t, :k, :c, :s, :a, :e, :b)
               ON CONFLICT (tenant_id) DO UPDATE SET api_key = :k, connected_on = :c, synced_through = :s, last_attempt = :a, last_error = :e, connected_by = :b""",
        ).bind("t", link.tenantId).bind("k", link.encryptedKey).bind("c", link.connectedOn).bind("b", link.connectedBy)
            .let { if (link.syncedThrough == null) it.bindNull("s", LocalDate::class.java) else it.bind("s", link.syncedThrough) }
            .let { if (link.lastAttempt == null) it.bindNull("a", OffsetDateTime::class.java) else it.bind("a", link.lastAttempt.atOffset(ZoneOffset.UTC)) }
            .let { if (link.lastError == null) it.bindNull("e", String::class.java) else it.bind("e", link.lastError) }
            .fetch().awaitRowsUpdated()
    }

    override suspend fun delete(tenantId: UUID) {
        db.sql("DELETE FROM einvoicing_links WHERE tenant_id = :t").bind("t", tenantId).fetch().awaitRowsUpdated()
    }
}
