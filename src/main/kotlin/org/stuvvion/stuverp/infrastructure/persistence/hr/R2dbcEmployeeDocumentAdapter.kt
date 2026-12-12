package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.employee.DocumentCategory
import org.stuvvion.stuverp.core.model.hr.employee.DocumentVersion
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeDocument
import org.stuvvion.stuverp.core.port.output.hr.EmployeeDocumentRepositoryPort
import java.time.Instant
import java.util.UUID

@Component
class R2dbcEmployeeDocumentAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : EmployeeDocumentRepositoryPort {

    override suspend fun find(tenantId: UUID, employeeId: UUID, documentId: UUID): EmployeeDocument? =
        db.sql("SELECT * FROM hr_employee_documents WHERE tenant_id = :t AND employee_id = :e AND id = :id")
            .bind("t", tenantId).bind("e", employeeId).bind("id", documentId).map(::toDoc).awaitOneOrNull()

    override suspend fun list(tenantId: UUID, employeeId: UUID, includeArchived: Boolean): List<EmployeeDocument> =
        db.sql("SELECT * FROM hr_employee_documents WHERE tenant_id = :t AND employee_id = :e ${if (includeArchived) "" else "AND NOT archived"} ORDER BY category, title")
            .bind("t", tenantId).bind("e", employeeId).map(::toDoc).flow().toList()

    override suspend fun insert(document: EmployeeDocument) {
        val d = document
        db.sql(
            """INSERT INTO hr_employee_documents (id, tenant_id, employee_id, category, title, current_version, archived, created_by, created_at, updated_at)
               VALUES (:id, :t, :e, :cat, :title, :v, :arch, :by, :at, :up)"""
        ).bind("id", d.id).bind("t", d.tenantId).bind("e", d.employeeId).bind("cat", d.category.name).bind("title", d.title)
            .bind("v", d.currentVersion).bind("arch", d.archived).bind("by", d.createdBy).bind("at", d.createdAt.toOffset())
            .bind("up", d.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun advanceVersion(tenantId: UUID, documentId: UUID, expectedVersion: Int, at: Instant): Boolean =
        db.sql("UPDATE hr_employee_documents SET current_version = current_version + 1, updated_at = :at WHERE tenant_id = :t AND id = :id AND current_version = :v AND NOT archived")
            .bind("at", at.toOffset()).bind("t", tenantId).bind("id", documentId).bind("v", expectedVersion)
            .fetch().awaitRowsUpdated() == 1L

    override suspend fun setArchived(tenantId: UUID, documentId: UUID, archived: Boolean, at: Instant) {
        db.sql("UPDATE hr_employee_documents SET archived = :a, updated_at = :at WHERE tenant_id = :t AND id = :id")
            .bind("a", archived).bind("at", at.toOffset()).bind("t", tenantId).bind("id", documentId).fetch().awaitRowsUpdated()
    }

    override suspend fun versions(tenantId: UUID, documentId: UUID): List<DocumentVersion> =
        db.sql("SELECT * FROM hr_employee_document_versions WHERE tenant_id = :t AND document_id = :d ORDER BY version DESC")
            .bind("t", tenantId).bind("d", documentId).map(::toVersion).flow().toList()

    override suspend fun version(tenantId: UUID, documentId: UUID, version: Int): DocumentVersion? =
        db.sql("SELECT * FROM hr_employee_document_versions WHERE tenant_id = :t AND document_id = :d AND version = :v")
            .bind("t", tenantId).bind("d", documentId).bind("v", version).map(::toVersion).awaitOneOrNull()

    override suspend fun insertVersion(version: DocumentVersion) {
        val v = version
        db.sql(
            """INSERT INTO hr_employee_document_versions (id, tenant_id, document_id, version, storage_key, file_name, content_type,
                   size_bytes, sha256, note, uploaded_by, uploaded_at)
               VALUES (:id, :t, :d, :v, :key, :name, :type, :size, :sha, :note, :by, :at)"""
        ).bind("id", v.id).bind("t", v.tenantId).bind("d", v.documentId).bind("v", v.version).bind("key", v.storageKey)
            .bind("name", v.fileName).bind("type", v.contentType).bind("size", v.sizeBytes).bind("sha", v.sha256)
            .bindOrNull("note", v.note, String::class.java).bind("by", v.uploadedBy).bind("at", v.uploadedAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    private fun toDoc(r: Readable) = EmployeeDocument(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), DocumentCategory.valueOf(r.string("category")), r.string("title"),
        r.int("current_version"), r.bool("archived"), r.uuid("created_by"), r.instant("created_at"), r.instant("updated_at"),
    )

    private fun toVersion(r: Readable) = DocumentVersion(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("document_id"), r.int("version"), r.string("storage_key"), r.string("file_name"),
        r.string("content_type"), r.long("size_bytes"), r.string("sha256"), r.stringOrNull("note"), r.uuid("uploaded_by"), r.instant("uploaded_at"),
    )
}
