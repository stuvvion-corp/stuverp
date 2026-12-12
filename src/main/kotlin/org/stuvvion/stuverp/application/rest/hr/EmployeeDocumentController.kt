package org.stuvvion.stuverp.application.rest.hr

import org.springframework.core.io.buffer.DataBufferLimitException
import org.springframework.core.io.buffer.DataBufferUtils
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.codec.multipart.FilePart
import org.springframework.web.bind.annotation.*
import kotlinx.coroutines.reactor.awaitSingle
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.employee.DocumentCategory
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Documentos del expediente: subida multipart (campo `file`), versiones, descarga verificada y archivo. */
@RestController
@RequestMapping("/api/v1/hr/employees/{employeeId}/documents")
class EmployeeDocumentController(private val service: EmployeeDocumentService) {

    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE]) @ResponseStatus(HttpStatus.CREATED)
    suspend fun upload(
        @PathVariable employeeId: UUID,
        @RequestParam category: DocumentCategory,
        @RequestParam title: String,
        @RequestParam(required = false) note: String?,
        @RequestPart("file") file: FilePart,
    ) = service.upload(employeeId, category, title, readUpload(file), note).let { (doc, version) -> mapOf("document" to doc, "version" to version.view()) }

    @PostMapping("/{documentId}/versions", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE]) @ResponseStatus(HttpStatus.CREATED)
    suspend fun addVersion(
        @PathVariable employeeId: UUID,
        @PathVariable documentId: UUID,
        @RequestParam expectedVersion: Int,
        @RequestParam(required = false) note: String?,
        @RequestPart("file") file: FilePart,
    ) = service.addVersion(employeeId, documentId, expectedVersion, readUpload(file), note).view()

    @GetMapping
    suspend fun list(@PathVariable employeeId: UUID, @RequestParam(defaultValue = "false") includeArchived: Boolean) =
        service.list(employeeId, includeArchived)

    @GetMapping("/{documentId}/versions")
    suspend fun versions(@PathVariable employeeId: UUID, @PathVariable documentId: UUID) =
        service.versions(employeeId, documentId).map { it.view() }

    @GetMapping("/{documentId}/content")
    suspend fun download(
        @PathVariable employeeId: UUID,
        @PathVariable documentId: UUID,
        @RequestParam(required = false) version: Int?,
    ): ResponseEntity<ByteArray> {
        val c = service.download(employeeId, documentId, version)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(c.contentType))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.fileName, StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options", "nosniff")
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("X-Checksum-SHA256", c.sha256)
            .body(c.bytes)
    }

    @PostMapping("/{documentId}/archive")
    suspend fun archive(@PathVariable employeeId: UUID, @PathVariable documentId: UUID) = service.setArchived(employeeId, documentId, true)

    @PostMapping("/{documentId}/restore")
    suspend fun restore(@PathVariable employeeId: UUID, @PathVariable documentId: UUID) = service.setArchived(employeeId, documentId, false)
}

/** Lee un multipart con límite de tamaño del expediente. */
internal suspend fun readUpload(file: FilePart): UploadedFile {
    val bytes = try {
        DataBufferUtils.join(file.content(), EmployeeDocumentService.MAX_BYTES + 1).awaitSingle().let { buf ->
            ByteArray(buf.readableByteCount()).also { buf.read(it); DataBufferUtils.release(buf) }
        }
    } catch (e: DataBufferLimitException) {
        throw HrValidationException("El archivo supera ${EmployeeDocumentService.MAX_BYTES / 1024 / 1024} MB")
    }
    return UploadedFile(file.filename(), file.headers().contentType?.toString(), bytes)
}

/** Vista pública de una versión: sin la clave interna de almacenamiento. */
data class DocumentVersionView(
    val id: UUID, val documentId: UUID, val version: Int, val fileName: String, val contentType: String,
    val sizeBytes: Long, val sha256: String, val note: String?, val uploadedBy: UUID, val uploadedAt: java.time.Instant,
)

fun org.stuvvion.stuverp.core.model.hr.employee.DocumentVersion.view() =
    DocumentVersionView(id, documentId, version, fileName, contentType, sizeBytes, sha256, note, uploadedBy, uploadedAt)
