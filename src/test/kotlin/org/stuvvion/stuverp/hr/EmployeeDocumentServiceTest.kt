package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class EmployeeDocumentServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val docs = InMemoryDocuments()
    private val storage = InMemoryStorage()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private var uow: HrUnitOfWork = DirectUnitOfWork
    private val service get() = EmployeeDocumentService(access, file, docs, storage, audit, uow)
    private val employee = UUID.randomUUID()

    init {
        val ts = Instant.now()
        file.employees[employee] = EmployeeRecord(employee, tenant, IdType.CEDULA, "1710034065", "Ana", "Paz", null, null, null, null,
            null, null, LocalDate.of(2026, 1, 5), EmployeeStatus.ACTIVE, null, null, null, BigDecimal("900.00"), 0, ts, ts)
    }

    private fun pdf(name: String = "contrato.pdf", bytes: ByteArray = PDF_BYTES) = UploadedFile(name, "application/pdf", bytes)

    private fun actAs(role: HrRole) {
        val user = UUID.randomUUID()
        grants.grants += HrRoleGrant(tenant, user, role, owner, Instant.now())
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
    }

    @Test
    fun `sube, versiona y descarga con integridad`() = runTest {
        val (doc, v1) = service.upload(employee, DocumentCategory.CONTRACT, "Contrato indefinido", pdf("../../etc/contrato final.pdf"), "firmado")
        assertEquals("contrato final.pdf", v1.fileName)
        assertTrue(v1.storageKey.startsWith("hr/$tenant/$employee/${doc.id}/v1-"))
        assertEquals(EmployeeDocumentService.sha256Hex(PDF_BYTES), v1.sha256)
        val v2bytes = PDF_BYTES + "\n% adenda".toByteArray()
        val v2 = service.addVersion(employee, doc.id, 1, pdf(bytes = v2bytes), "adenda")
        assertEquals(2, v2.version)
        assertThrows<HrConflictException> { service.addVersion(employee, doc.id, 1, pdf(), null) }
        assertContentEquals(v2bytes, service.download(employee, doc.id, null).bytes)
        assertContentEquals(PDF_BYTES, service.download(employee, doc.id, 1).bytes)
        assertEquals(listOf(2, 1), service.versions(employee, doc.id).map { it.version })
        assertEquals(2, storage.objects.size) // el intento en conflicto no dejó huérfanos
    }

    @Test
    fun `detecta manipulacion del contenido almacenado`() = runTest {
        val (doc, v1) = service.upload(employee, DocumentCategory.IDENTIFICATION, "Cédula", pdf(), null)
        storage.objects[v1.storageKey] = PDF_BYTES + byteArrayOf(1)
        assertThrows<HrConflictException> { service.download(employee, doc.id, null) }
        assertEquals("DOCUMENT_INTEGRITY_FAILED", audit.events.last().action)
    }

    @Test
    fun `valida tipo real, tamano y nombre`() = runTest {
        assertThrows<HrValidationException> { service.upload(employee, DocumentCategory.OTHER, "x", UploadedFile("a.pdf", "application/pdf", "MZ".toByteArray()), null) }
        assertThrows<HrValidationException> { service.upload(employee, DocumentCategory.OTHER, "x", UploadedFile("a.exe", "application/x-msdownload", PDF_BYTES), null) }
        assertThrows<HrValidationException> { service.upload(employee, DocumentCategory.OTHER, "x", UploadedFile("a.pdf", "application/pdf", ByteArray(0)), null) }
        val big = PDF_BYTES + ByteArray(EmployeeDocumentService.MAX_BYTES)
        assertThrows<HrValidationException> { service.upload(employee, DocumentCategory.OTHER, "x", pdf(bytes = big), null) }
        assertThrows<HrValidationException> { service.upload(employee, DocumentCategory.OTHER, " ", pdf(), null) }
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0)
        assertEquals("image/png", service.upload(employee, DocumentCategory.PERSONAL, "Foto", UploadedFile("f.png", "image/png", png), null).second.contentType)
        assertTrue(storage.objects.size == 1)
    }

    @Test
    fun `documentos confidenciales solo con permiso propio`() = runTest {
        val (med, _) = service.upload(employee, DocumentCategory.MEDICAL, "Certificado médico", pdf(), null)
        service.upload(employee, DocumentCategory.CONTRACT, "Contrato", pdf(), null)
        actAs(HrRole.HR_MANAGER)
        assertEquals(listOf(DocumentCategory.CONTRACT), service.list(employee, false).map { it.category })
        assertThrows<HrForbiddenException> { service.download(employee, med.id, null) }
        assertThrows<HrForbiddenException> { service.upload(employee, DocumentCategory.DISCIPLINARY, "Acta", pdf(), null) }
        actAs(HrRole.HR_ADMIN)
        assertEquals(2, service.list(employee, false).size)
    }

    @Test
    fun `archivo en lugar de borrado`() = runTest {
        val (doc, _) = service.upload(employee, DocumentCategory.OTHER, "Varios", pdf(), null)
        service.setArchived(employee, doc.id, true)
        assertTrue(service.list(employee, false).isEmpty())
        assertEquals(1, service.list(employee, true).size)
        assertThrows<HrConflictException> { service.addVersion(employee, doc.id, 1, pdf(), null) }
        service.setArchived(employee, doc.id, false)
        assertEquals(1, service.list(employee, false).size)
    }

    @Test
    fun `fallos de almacenamiento y de transaccion no dejan inconsistencias`() = runTest {
        storage.failPut = true
        assertThrows<HrUnavailableException> { service.upload(employee, DocumentCategory.OTHER, "x", pdf(), null) }
        assertTrue(docs.docs.isEmpty())
        storage.failPut = false
        uow = object : HrUnitOfWork { override suspend fun <T> inTransaction(block: suspend () -> T): T = error("BD caída") }
        assertThrows<IllegalStateException> { service.upload(employee, DocumentCategory.OTHER, "x", pdf(), null) }
        assertTrue(storage.objects.isEmpty()) // compensación: objeto eliminado
    }
}
