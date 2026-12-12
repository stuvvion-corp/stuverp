package org.stuvvion.stuverp.core.model.hr.employee

import java.time.Instant
import java.util.UUID

enum class DocumentCategory(val confidential: Boolean = false) {
    IDENTIFICATION, CONTRACT, ANNEX, CERTIFICATE, ACADEMIC_TITLE, PERSONAL, OTHER,
    /** Datos de salud: acceso solo con CONFIDENTIAL_DOCS. */
    MEDICAL(true),
    /** Actuaciones disciplinarias: acceso solo con CONFIDENTIAL_DOCS. */
    DISCIPLINARY(true),
}

data class EmployeeDocument(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val category: DocumentCategory,
    val title: String,
    val currentVersion: Int,
    val archived: Boolean,
    val createdBy: UUID,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class DocumentVersion(
    val id: UUID,
    val tenantId: UUID,
    val documentId: UUID,
    val version: Int,
    /** Interno: no se expone por API. */
    val storageKey: String,
    val fileName: String,
    val contentType: String,
    val sizeBytes: Long,
    val sha256: String,
    val note: String?,
    val uploadedBy: UUID,
    val uploadedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "documentId" to documentId.toString(), "version" to version, "fileName" to fileName, "contentType" to contentType,
        "sizeBytes" to sizeBytes, "sha256" to sha256, "note" to note,
    )
}

data class DocumentContent(val fileName: String, val contentType: String, val sha256: String, val bytes: ByteArray)
