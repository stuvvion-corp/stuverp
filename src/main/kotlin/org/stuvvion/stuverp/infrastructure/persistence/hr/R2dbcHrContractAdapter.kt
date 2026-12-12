package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.postgresql.codec.Json
import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.contract.*
import org.stuvvion.stuverp.core.port.output.hr.HrContractRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrContractAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrContractRepositoryPort {

    private val json = JsonMapper.builder().build()

    // ---------------- Plantillas ----------------

    override suspend fun findTemplate(tenantId: UUID, id: UUID): DocumentTemplate? =
        db.sql("SELECT * FROM hr_document_templates WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toTemplate).awaitOneOrNull()

    override suspend fun latestTemplate(tenantId: UUID, code: String): DocumentTemplate? =
        db.sql("SELECT * FROM hr_document_templates WHERE tenant_id = :t AND code = :c ORDER BY version DESC LIMIT 1")
            .bind("t", tenantId).bind("c", code).map(::toTemplate).awaitOneOrNull()

    /** Última versión de cada código. */
    override suspend fun listTemplates(tenantId: UUID, includeInactive: Boolean): List<DocumentTemplate> =
        db.sql(
            """SELECT DISTINCT ON (code) * FROM hr_document_templates WHERE tenant_id = :t
               ORDER BY code, version DESC"""
        ).bind("t", tenantId).map(::toTemplate).flow().toList().filter { includeInactive || it.active }

    override suspend fun insertTemplate(t: DocumentTemplate) {
        db.sql(
            """INSERT INTO hr_document_templates (id, tenant_id, code, version, name, kind, body, active, created_by, created_at)
               VALUES (:id, :t, :code, :v, :name, :kind, :body, :active, :by, :c)"""
        ).bind("id", t.id).bind("t", t.tenantId).bind("code", t.code).bind("v", t.version).bind("name", t.name).bind("kind", t.kind.name)
            .bind("body", t.body).bind("active", t.active).bind("by", t.createdBy).bind("c", t.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun setTemplateActive(tenantId: UUID, code: String, active: Boolean): Int =
        db.sql("UPDATE hr_document_templates SET active = :a WHERE tenant_id = :t AND code = :c")
            .bind("a", active).bind("t", tenantId).bind("c", code).fetch().awaitRowsUpdated().toInt()

    private fun toTemplate(r: Readable) = DocumentTemplate(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.int("version"), r.string("name"), TemplateKind.valueOf(r.string("kind")),
        r.string("body"), r.bool("active"), r.uuid("created_by"), r.instant("created_at"),
    )

    // ---------------- Contratos ----------------

    override suspend fun findContract(tenantId: UUID, id: UUID): Contract? =
        db.sql("SELECT * FROM hr_contracts WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toContract).awaitOneOrNull()

    override suspend fun contractsByEmployee(tenantId: UUID, employeeId: UUID): List<Contract> =
        db.sql("SELECT * FROM hr_contracts WHERE tenant_id = :t AND employee_id = :e ORDER BY start_date DESC, created_at DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toContract).flow().toList()

    override suspend fun contractsEndingBetween(tenantId: UUID, from: LocalDate, to: LocalDate): List<Contract> =
        db.sql("SELECT * FROM hr_contracts WHERE tenant_id = :t AND status = 'SIGNED' AND end_date BETWEEN :f AND :to ORDER BY end_date")
            .bind("t", tenantId).bind("f", from).bind("to", to).map(::toContract).flow().toList()

    override suspend fun insertContract(c: Contract) {
        bindContract(db.sql(
            """INSERT INTO hr_contracts (id, tenant_id, employee_id, parent_id, relation, contract_type, template_id, document_id, start_date, end_date,
                   status, status_reason, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :e, :p, :rel, :ct, :tpl, :doc, :sd, :ed, :st, :sr, :by, :v, :c, :u)"""
        ), c).bind("e", c.employeeId).bindOrNull("p", c.parentId, UUID::class.java).bind("rel", c.relation.name).bind("tpl", c.templateId)
            .bind("doc", c.documentId).bind("by", c.createdBy).bind("v", c.version).bind("c", c.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateContract(c: Contract, expectedVersion: Long): Contract? {
        val n = bindContract(db.sql(
            """UPDATE hr_contracts SET contract_type = :ct, start_date = :sd, end_date = :ed, status = :st, status_reason = :sr,
                   version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), c).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else c.copy(version = expectedVersion + 1)
    }

    private fun bindContract(spec: DatabaseClient.GenericExecuteSpec, c: Contract) =
        spec.bind("id", c.id).bind("t", c.tenantId).bind("ct", c.contractType).bind("sd", c.startDate)
            .bindOrNull("ed", c.endDate, LocalDate::class.java).bind("st", c.status.name).bindOrNull("sr", c.statusReason, String::class.java)
            .bind("u", c.updatedAt.toOffset())

    private fun toContract(r: Readable) = Contract(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuidOrNull("parent_id"), ContractRelation.valueOf(r.string("relation")),
        r.string("contract_type"), r.uuid("template_id"), r.uuid("document_id"), r.get("start_date", LocalDate::class.java)!!,
        r.get("end_date", LocalDate::class.java), ContractStatus.valueOf(r.string("status")), r.stringOrNull("status_reason"),
        r.uuid("created_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Solicitudes de firma ----------------

    override suspend fun findRequest(tenantId: UUID, id: UUID): SignatureRequest? =
        db.sql("SELECT * FROM hr_signature_requests WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toRequest).awaitOneOrNull()

    override suspend fun openRequestForDocument(tenantId: UUID, documentId: UUID): SignatureRequest? =
        db.sql("SELECT * FROM hr_signature_requests WHERE tenant_id = :t AND document_id = :d AND status = 'PENDING'")
            .bind("t", tenantId).bind("d", documentId).map(::toRequest).awaitOneOrNull()

    override suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID): List<SignatureRequest> =
        db.sql("SELECT * FROM hr_signature_requests WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toRequest).flow().toList()

    override suspend fun insertRequest(r: SignatureRequest) {
        bindRequest(db.sql(
            """INSERT INTO hr_signature_requests (id, tenant_id, employee_id, document_id, base_version, current_version, contract_id, provider,
                   sequential, status, expires_at, status_reason, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :e, :d, :bv, :cv, :ctr, :prov, :seq, :st, :exp, :sr, :by, :v, :c, :u)"""
        ), r).bind("e", r.employeeId).bind("d", r.documentId).bind("bv", r.baseVersion).bindOrNull("ctr", r.contractId, UUID::class.java)
            .bind("prov", r.provider.name).bind("seq", r.sequential).bind("exp", r.expiresAt.toOffset()).bind("by", r.createdBy)
            .bind("v", r.version).bind("c", r.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateRequest(r: SignatureRequest, expectedVersion: Long): SignatureRequest? {
        val n = bindRequest(db.sql(
            """UPDATE hr_signature_requests SET current_version = :cv, status = :st, status_reason = :sr, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), r).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else r.copy(version = expectedVersion + 1)
    }

    private fun bindRequest(spec: DatabaseClient.GenericExecuteSpec, r: SignatureRequest) =
        spec.bind("id", r.id).bind("t", r.tenantId).bind("cv", r.currentVersion).bind("st", r.status.name)
            .bindOrNull("sr", r.statusReason, String::class.java).bind("u", r.updatedAt.toOffset())

    private fun toRequest(r: Readable) = SignatureRequest(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuid("document_id"), r.int("base_version"), r.int("current_version"),
        r.uuidOrNull("contract_id"), SignatureProvider.valueOf(r.string("provider")), r.bool("sequential"), SignatureStatus.valueOf(r.string("status")),
        r.instant("expires_at"), r.stringOrNull("status_reason"), r.uuid("created_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Firmantes ----------------

    override suspend fun signers(tenantId: UUID, requestId: UUID): List<Signer> =
        db.sql("SELECT * FROM hr_signature_signers WHERE tenant_id = :t AND request_id = :r ORDER BY sign_order, full_name")
            .bind("t", tenantId).bind("r", requestId).map(::toSigner).flow().toList()

    override suspend fun insertSigner(s: Signer) {
        bindSigner(db.sql(
            """INSERT INTO hr_signature_signers (id, tenant_id, request_id, sign_order, role, full_name, id_number, email, status, signed_at,
                   signed_version, evidence, reason)
               VALUES (:id, :t, :r, :o, :role, :name, :idn, :email, :st, :sa, :sv, :ev, :reason)"""
        ), s).bind("r", s.requestId).bind("o", s.order).bind("role", s.role.name).bind("name", s.fullName).bind("idn", s.idNumber)
            .bindOrNull("email", s.email, String::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun updateSigner(s: Signer) {
        bindSigner(db.sql(
            """UPDATE hr_signature_signers SET status = :st, signed_at = :sa, signed_version = :sv, evidence = :ev, reason = :reason
               WHERE tenant_id = :t AND id = :id"""
        ), s).fetch().awaitRowsUpdated()
    }

    private fun bindSigner(spec: DatabaseClient.GenericExecuteSpec, s: Signer) =
        spec.bind("id", s.id).bind("t", s.tenantId).bind("st", s.status.name).bindOrNull("sa", s.signedAt?.toOffset(), OffsetDateTime::class.java)
            .bindOrNull("sv", s.signedVersion, Integer::class.java).bindOrNull("ev", s.evidence?.let { Json.of(json.writeValueAsString(it)) }, Json::class.java)
            .bindOrNull("reason", s.reason, String::class.java)

    @Suppress("UNCHECKED_CAST")
    private fun toSigner(r: Readable) = Signer(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("request_id"), r.int("sign_order"), SignerRole.valueOf(r.string("role")), r.string("full_name"),
        r.string("id_number"), r.stringOrNull("email"), SignerStatus.valueOf(r.string("status")),
        r.get("signed_at", OffsetDateTime::class.java)?.toInstant(), r.get("signed_version", Integer::class.java)?.toInt(),
        r.get("evidence", Json::class.java)?.let { json.readValue(it.asString(), Map::class.java) as Map<String, String?> },
        r.stringOrNull("reason"),
    )
}
