package org.stuvvion.stuverp.core.service.hr.employee

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.port.output.hr.DocumentStoragePort
import org.stuvvion.stuverp.core.port.output.hr.EmployeeDocumentRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import java.security.MessageDigest
import java.util.UUID

data class UploadedFile(val fileName: String, val contentType: String?, val bytes: ByteArray)

/**
 * Documentos del expediente (sección 4.3): versiones inmutables, SHA-256 verificado en cada descarga, archivo en vez de borrado,
 * categorías confidenciales (médico, disciplinario) con permiso propio y auditoría de subidas y descargas.
 */
@Service
class EmployeeDocumentService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val repo: EmployeeDocumentRepositoryPort,
    private val storage: DocumentStoragePort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    suspend fun upload(employeeId: UUID, category: DocumentCategory, title: String, file: UploadedFile, note: String?): Pair<EmployeeDocument, DocumentVersion> {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        requireCategoryAccess(actor, category)
        val cleanTitle = title.trim().also { if (it.isEmpty() || it.length > 200) throw HrValidationException("title es obligatorio (máx. 200 caracteres)") }
        val checked = validateFile(file)
        val cleanNote = optionalText(note, "note", 1000)
        loadEmployee(actor, employeeId)
        val ts = now()
        val doc = EmployeeDocument(UUID.randomUUID(), actor.tenantId, employeeId, category, cleanTitle, 1, false, actor.userId, ts, ts)
        val version = newVersion(actor, doc, 1, checked, cleanNote)
        storeThen(version, checked) {
            uow.inTransaction {
                repo.insert(doc)
                repo.insertVersion(version)
                audit.record(event(actor, "DOCUMENT_UPLOADED", employeeId, null,
                    version.auditSnapshot() + mapOf("category" to category.name, "title" to cleanTitle), EmployeeFileService.ENTITY))
            }
        }
        return doc to version
    }

    suspend fun addVersion(employeeId: UUID, documentId: UUID, expectedVersion: Int, file: UploadedFile, note: String?): DocumentVersion {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val doc = loadDocument(actor, employeeId, documentId)
        if (doc.archived) throw HrConflictException("El documento está archivado")
        val checked = validateFile(file)
        val version = newVersion(actor, doc, expectedVersion + 1, checked, optionalText(note, "note", 1000))
        storeThen(version, checked) {
            uow.inTransaction {
                if (!repo.advanceVersion(actor.tenantId, documentId, expectedVersion, version.uploadedAt)) {
                    throw HrConflictException("El documento cambió de versión; recargue y reintente")
                }
                repo.insertVersion(version)
                audit.record(event(actor, "DOCUMENT_VERSION_ADDED", employeeId, null, version.auditSnapshot(), EmployeeFileService.ENTITY))
            }
        }
        return version
    }

    suspend fun list(employeeId: UUID, includeArchived: Boolean): List<EmployeeDocument> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        loadEmployee(actor, employeeId)
        val confidential = actor.can(HrPermission.CONFIDENTIAL_DOCS)
        return repo.list(actor.tenantId, employeeId, includeArchived).filter { confidential || !it.category.confidential }
    }

    suspend fun versions(employeeId: UUID, documentId: UUID): List<DocumentVersion> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        loadDocument(actor, employeeId, documentId)
        return repo.versions(actor.tenantId, documentId)
    }

    /** Descarga con verificación de integridad; si el hash no coincide, se audita y se rechaza. */
    suspend fun download(employeeId: UUID, documentId: UUID, version: Int?): DocumentContent {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        val doc = loadDocument(actor, employeeId, documentId)
        val v = repo.version(actor.tenantId, documentId, version ?: doc.currentVersion)
            ?: throw HrNotFoundException("Versión ${version ?: doc.currentVersion} no existe")
        val bytes = try { storage.get(v.storageKey) } catch (e: HrUnavailableException) { throw e } catch (e: Exception) {
            throw HrUnavailableException("Almacenamiento de documentos no disponible", e)
        }
        val ok = sha256Hex(bytes) == v.sha256
        audit.record(event(actor, if (ok) "DOCUMENT_DOWNLOADED" else "DOCUMENT_INTEGRITY_FAILED", employeeId, null,
            mapOf("documentId" to documentId.toString(), "version" to v.version), EmployeeFileService.ENTITY))
        if (!ok) throw HrConflictException("Integridad del documento comprometida: el contenido no coincide con su SHA-256 registrado")
        return DocumentContent(v.fileName, v.contentType, v.sha256, bytes)
    }

    suspend fun setArchived(employeeId: UUID, documentId: UUID, archived: Boolean): EmployeeDocument {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        return uow.inTransaction {
            val doc = loadDocument(actor, employeeId, documentId)
            if (doc.archived == archived) return@inTransaction doc
            val ts = now()
            repo.setArchived(actor.tenantId, documentId, archived, ts)
            audit.record(event(actor, if (archived) "DOCUMENT_ARCHIVED" else "DOCUMENT_RESTORED", employeeId, null,
                mapOf("documentId" to documentId.toString()), EmployeeFileService.ENTITY))
            doc.copy(archived = archived, updatedAt = ts)
        }
    }

    // ---------------- Reglas ----------------

    /** Sube primero el objeto; si la transacción falla, lo elimina (compensación) para no dejar huérfanos. */
    private suspend fun storeThen(version: DocumentVersion, file: CheckedFile, tx: suspend () -> Unit) {
        try {
            storage.put(version.storageKey, file.contentType, file.bytes, version.sha256)
        } catch (e: HrUnavailableException) { throw e } catch (e: Exception) {
            throw HrUnavailableException("Almacenamiento de documentos no disponible", e)
        }
        try {
            tx()
        } catch (e: Throwable) {
            runCatching { storage.delete(version.storageKey) }
            throw e
        }
    }

    private fun newVersion(actor: HrActor, doc: EmployeeDocument, n: Int, f: CheckedFile, note: String?) = DocumentVersion(
        UUID.randomUUID(), actor.tenantId, doc.id, n, "hr/${actor.tenantId}/${doc.employeeId}/${doc.id}/v$n-${UUID.randomUUID()}",
        f.fileName, f.contentType, f.bytes.size.toLong(), sha256Hex(f.bytes), note, actor.userId, now(),
    )

    private suspend fun loadEmployee(actor: HrActor, employeeId: UUID) =
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")

    private suspend fun loadDocument(actor: HrActor, employeeId: UUID, documentId: UUID): EmployeeDocument {
        val doc = repo.find(actor.tenantId, employeeId, documentId) ?: throw HrNotFoundException("Documento $documentId no existe")
        requireCategoryAccess(actor, doc.category)
        return doc
    }

    private fun requireCategoryAccess(actor: HrActor, category: DocumentCategory) {
        if (category.confidential && !actor.can(HrPermission.CONFIDENTIAL_DOCS)) {
            throw HrForbiddenException("Permiso requerido: ${HrPermission.CONFIDENTIAL_DOCS}")
        }
    }

    internal class CheckedFile(val fileName: String, val contentType: String, val bytes: ByteArray)

    companion object {
        const val MAX_BYTES = 10 * 1024 * 1024
        private val SAFE_NAME = Regex("[^A-Za-z0-9._ ()-]")

        /** Tipo declarado = tipo real (firma de bytes). Solo PDF, PNG y JPEG. */
        private val SIGNATURES = mapOf(
            "application/pdf" to byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D),
            "image/png" to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            "image/jpeg" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
        )

        internal fun validateFile(f: UploadedFile): CheckedFile {
            if (f.bytes.isEmpty()) throw HrValidationException("El archivo está vacío")
            if (f.bytes.size > MAX_BYTES) throw HrValidationException("El archivo supera ${MAX_BYTES / 1024 / 1024} MB")
            val type = f.contentType?.substringBefore(';')?.trim()?.lowercase()
            val signature = SIGNATURES[type] ?: throw HrValidationException("Tipo no permitido: use PDF, PNG o JPEG")
            if (f.bytes.size < signature.size || !f.bytes.copyOfRange(0, signature.size).contentEquals(signature)) {
                throw HrValidationException("El contenido no corresponde al tipo declarado ($type)")
            }
            val base = f.fileName.substringAfterLast('/').substringAfterLast('\\').replace(SAFE_NAME, "_").trim().take(255)
            if (base.isEmpty() || base.all { it == '.' || it == '_' }) throw HrValidationException("Nombre de archivo inválido")
            return CheckedFile(base, type!!, f.bytes)
        }

        fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
