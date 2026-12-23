package org.stuvvion.stuverp.infrastructure.persistence.org

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.org.Branch
import org.stuvvion.stuverp.core.model.org.LegalEntity
import org.stuvvion.stuverp.core.port.output.org.OrgRepositoryPort
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcOrgAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : OrgRepositoryPort {
    private fun toEntity(r: Readable) = LegalEntity(r.get("id", UUID::class.java)!!, r.get("tenant_id", UUID::class.java)!!, r.get("code", String::class.java)!!,
        r.get("legal_name", String::class.java)!!, r.get("tax_id", String::class.java)!!, r.get("country_code", String::class.java)!!, r.get("currency", String::class.java)!!,
        r.get("parent_id", UUID::class.java), r.get("active", java.lang.Boolean::class.java)!!.booleanValue())
    private fun toBranch(r: Readable) = Branch(r.get("id", UUID::class.java)!!, r.get("tenant_id", UUID::class.java)!!, r.get("legal_entity_id", UUID::class.java)!!,
        r.get("code", String::class.java)!!, r.get("name", String::class.java)!!, r.get("active", java.lang.Boolean::class.java)!!.booleanValue())

    override suspend fun insertEntity(e: LegalEntity) =
        db.sql("INSERT INTO org_legal_entities (id, tenant_id, code, legal_name, tax_id, country_code, currency, parent_id, active) VALUES (:id, :t, :c, :n, :x, :co, :cu, :p, TRUE) ON CONFLICT DO NOTHING")
            .bind("id", e.id).bind("t", e.tenantId).bind("c", e.code).bind("n", e.legalName).bind("x", e.taxId).bind("co", e.countryCode).bind("cu", e.currency)
            .let { if (e.parentId == null) it.bindNull("p", UUID::class.java) else it.bind("p", e.parentId) }.fetch().awaitRowsUpdated() > 0
    override suspend fun entity(tenantId: UUID, id: UUID) =
        db.sql("SELECT * FROM org_legal_entities WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toEntity).awaitOneOrNull()
    override suspend fun entities(tenantId: UUID) =
        db.sql("SELECT * FROM org_legal_entities WHERE tenant_id = :t ORDER BY code").bind("t", tenantId).map(::toEntity).flow().toList()
    override suspend fun setEntityActive(tenantId: UUID, id: UUID, active: Boolean) {
        db.sql("UPDATE org_legal_entities SET active = :a WHERE tenant_id = :t AND id = :id").bind("a", active).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
    override suspend fun insertBranch(b: Branch) =
        db.sql("INSERT INTO org_branches (id, tenant_id, legal_entity_id, code, name, active) VALUES (:id, :t, :e, :c, :n, TRUE) ON CONFLICT DO NOTHING")
            .bind("id", b.id).bind("t", b.tenantId).bind("e", b.legalEntityId).bind("c", b.code).bind("n", b.name).fetch().awaitRowsUpdated() > 0
    override suspend fun branches(tenantId: UUID, legalEntityId: UUID) =
        db.sql("SELECT * FROM org_branches WHERE tenant_id = :t AND legal_entity_id = :e ORDER BY code").bind("t", tenantId).bind("e", legalEntityId).map(::toBranch).flow().toList()
}
