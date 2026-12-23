package org.stuvvion.stuverp.infrastructure.persistence.intake

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.intake.*
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcInboxAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : InboxRepositoryPort {
    private fun toEntry(r: Readable) = InboxEntry(r.get("id", UUID::class.java)!!, r.get("tenant_id", UUID::class.java)!!, r.get("sha256", String::class.java)!!, r.get("file_name", String::class.java)!!,
        InboxKind.valueOf(r.get("kind", String::class.java)!!), InboxStatus.valueOf(r.get("status", String::class.java)!!), r.get("detail", String::class.java),
        r.get("created_by", UUID::class.java)!!, r.get("created_at", OffsetDateTime::class.java)!!.toInstant())

    override suspend fun insert(e: InboxEntry) {
        db.sql("INSERT INTO doc_inbox (id, tenant_id, sha256, file_name, kind, status, detail, created_by, created_at) VALUES (:id, :t, :h, :f, :k, :s, :d, :c, :a) ON CONFLICT DO NOTHING")
            .bind("id", e.id).bind("t", e.tenantId).bind("h", e.sha256).bind("f", e.fileName).bind("k", e.kind.name).bind("s", e.status.name)
            .let { if (e.detail == null) it.bindNull("d", String::class.java) else it.bind("d", e.detail) }
            .bind("c", e.createdBy).bind("a", OffsetDateTime.ofInstant(e.createdAt, ZoneOffset.UTC)).fetch().awaitRowsUpdated()
    }
    override suspend fun importedBySha(tenantId: UUID, sha256: String) =
        db.sql("SELECT * FROM doc_inbox WHERE tenant_id = :t AND sha256 = :h AND status IN ('IMPORTED','ALREADY_IMPORTED') ORDER BY created_at LIMIT 1").bind("t", tenantId).bind("h", sha256).map(::toEntry).awaitOneOrNull()
    override suspend fun recent(tenantId: UUID, status: InboxStatus?, limit: Int) =
        db.sql("SELECT * FROM doc_inbox WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY created_at DESC LIMIT :l").bind("t", tenantId).bind("l", limit)
            .let { if (status == null) it.bindNull("s", String::class.java) else it.bind("s", status.name) }.map(::toEntry).flow().toList()
}
