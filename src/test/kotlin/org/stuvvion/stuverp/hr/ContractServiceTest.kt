package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.contract.*
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.employee.IdType
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.contract.ContractService
import org.stuvvion.stuverp.core.service.hr.contract.SignerCommand
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import org.stuvvion.stuverp.infrastructure.document.hr.OpenHtmlPdfRenderer
import org.stuvvion.stuverp.infrastructure.document.hr.PdfBoxSignatureVerifier
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class ContractServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val repo = InMemoryContracts()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val documents = EmployeeDocumentService(access, file, InMemoryDocuments(), InMemoryStorage(), audit, DirectUnitOfWork)
    private val pki = TestPki()
    private val service = ContractService(access, file, InMemoryOrgRepo(), repo, documents, OpenHtmlPdfRenderer(),
        PdfBoxSignatureVerifier(listOf(pki.ca)), audit, DirectUnitOfWork)
    private val employee = UUID.randomUUID()
    private val ana = pki.issue("Ana Paz", "1710034065")
    private val gerente = pki.issue("Luis Mora", "0912345675")

    init {
        val ts = Instant.now()
        file.employees[employee] = EmployeeRecord(employee, tenant, IdType.CEDULA, "1710034065", "Ana", "Paz", null, null, null, null,
            null, null, LocalDate.of(2026, 1, 5), EmployeeStatus.ACTIVE, null, null, null, BigDecimal("900.00"), 0, ts, ts)
    }

    private val signers = listOf(SignerCommand(SignerRole.EMPLOYEE, "Ana Paz", "1710034065", null),
        SignerCommand(SignerRole.EMPLOYER, "Luis Mora", "0912345675", "rrhh@example.com"))

    private suspend fun draft(): Contract {
        val t = service.saveTemplate("ctr-indef", "Contrato indefinido", TemplateKind.CONTRACT, SAMPLE_CONTRACT)
        return service.createContract(employee, t.id, "indefinido", LocalDate.of(2026, 1, 5), null, null, ContractRelation.ORIGINAL,
            mapOf("clausula" to "Teletrabajo <parcial> & flexible"))
    }

    private suspend fun bytes(docId: UUID, version: Int) = documents.download(employee, docId, version).bytes
    private fun pdf(b: ByteArray) = UploadedFile("firmado.pdf", "application/pdf", b)

    @Test
    fun `contrato desde plantilla vigente con firma secuencial verificada`() = runTest {
        val v1 = service.saveTemplate("ctr-indef", "Contrato indefinido", TemplateKind.CONTRACT, SAMPLE_CONTRACT)
        val v2 = service.saveTemplate("CTR-INDEF", "Contrato indefinido", TemplateKind.CONTRACT, SAMPLE_CONTRACT.replace("Contrato de trabajo", "Contrato"))
        assertEquals(2, v2.version)
        assertThrows<HrValidationException> { service.saveTemplate("CTR-INDEF", "x", TemplateKind.ADDENDUM, SAMPLE_CONTRACT) }
        assertThrows<HrValidationException> {
            service.createContract(employee, v1.id, "indefinido", LocalDate.of(2026, 1, 5), null, null, ContractRelation.ORIGINAL, mapOf("clausula" to "x"))
        }
        val c = service.createContract(employee, v2.id, "indefinido", LocalDate.of(2026, 1, 5), null, null, ContractRelation.ORIGINAL, mapOf("clausula" to "x"))
        assertEquals(ContractStatus.DRAFT, c.status)
        val base = bytes(c.documentId, 1)
        assertEquals("%PDF-", String(base, 0, 5))

        val req = service.requestSignatures(employee, c.documentId, c.id, signers, sequential = true, validDays = 10)
        assertEquals(ContractStatus.IN_SIGNATURE, repo.contracts[c.id]!!.status)
        assertThrows<HrConflictException> { service.requestSignatures(employee, c.documentId, null, signers, true, 10) }
        val (sEmp, sBoss) = req.signers

        // Turno secuencial, identidad del certificado y conservación del documento.
        assertThrows<HrConflictException> { service.submitSigned(req.request.id, sBoss.id, pdf(TestPki.sign(base, gerente))) }
        assertThrows<HrValidationException> { service.submitSigned(req.request.id, sEmp.id, pdf(TestPki.sign(base, gerente))) }
        val otherPdf = OpenHtmlPdfRenderer().render("<html><body><p>Otro</p></body></html>")
        assertThrows<HrValidationException> { service.submitSigned(req.request.id, sEmp.id, pdf(TestPki.sign(otherPdf, ana))) }
        assertThrows<HrValidationException> { service.submitSigned(req.request.id, sEmp.id, pdf(TestPki.sign(base, ana) + "\n%x".toByteArray())) }

        val afterEmp = service.submitSigned(req.request.id, sEmp.id, pdf(TestPki.sign(base, ana)))
        assertEquals(SignatureStatus.PENDING, afterEmp.request.status)
        assertEquals(2, afterEmp.request.currentVersion)
        val done = service.submitSigned(req.request.id, sBoss.id, pdf(TestPki.sign(bytes(c.documentId, 2), gerente)))
        assertEquals(SignatureStatus.COMPLETED, done.request.status)
        assertTrue(done.signers.all { it.status == SignerStatus.SIGNED })
        assertEquals("false", done.signers[1].evidence!!["revocationChecked"])
        assertTrue(done.signers[1].evidence!!["subject"]!!.contains("0912345675"))
        assertEquals(ContractStatus.SIGNED, repo.contracts[c.id]!!.status)
        assertTrue(audit.events.any { it.action == "CONTRACT_SIGNED" })

        // Adenda sobre contrato firmado.
        assertThrows<HrValidationException> {
            service.createContract(employee, v2.id, "indefinido", LocalDate.of(2026, 6, 1), null, c.id, ContractRelation.ADDENDUM, mapOf("clausula" to "x"))
        }
        val ad = service.saveTemplate("adenda", "Adenda", TemplateKind.ADDENDUM, "<html><body><p>Adenda de {{employee.fullName}}</p></body></html>")
        val addendum = service.createContract(employee, ad.id, "indefinido", LocalDate.of(2026, 6, 1), null, c.id, ContractRelation.ADDENDUM, emptyMap())
        assertEquals(c.id, addendum.parentId)
        assertEquals(2, service.contracts(employee).size)
    }

    @Test
    fun `rechazo y vencimiento devuelven el contrato a borrador`() = runTest {
        val c = draft()
        val req = service.requestSignatures(employee, c.documentId, c.id, signers, sequential = false, validDays = 5)
        val rejected = service.rejectSignature(req.request.id, req.signers[0].id, "No está de acuerdo con la cláusula")
        assertEquals(SignatureStatus.REJECTED, rejected.request.status)
        assertEquals(ContractStatus.DRAFT, repo.contracts[c.id]!!.status)

        val again = service.requestSignatures(employee, c.documentId, c.id, signers, sequential = false, validDays = 5)
        // Paralela: el empleador puede firmar primero.
        val partial = service.submitSigned(again.request.id, again.signers[1].id, pdf(TestPki.sign(bytes(c.documentId, 1), gerente)))
        assertEquals(SignatureStatus.PENDING, partial.request.status)
        repo.requests[again.request.id] = repo.requests[again.request.id]!!.copy(expiresAt = Instant.now().minusSeconds(1))
        assertEquals(SignatureStatus.EXPIRED, service.signatureRequest(again.request.id).request.status)
        assertEquals(ContractStatus.DRAFT, repo.contracts[c.id]!!.status)
        assertThrows<HrConflictException> { service.submitSigned(again.request.id, again.signers[0].id, pdf(ByteArray(10))) }
    }

    @Test
    fun `permisos y cancelacion`() = runTest {
        val c = draft()
        val user = UUID.randomUUID()
        grants.grants += HrRoleGrant(tenant, user, HrRole.HR_ANALYST, owner, Instant.now())
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        assertThrows<HrForbiddenException> { service.contracts(employee) }
        assertThrows<HrForbiddenException> { service.saveTemplate("x", "x", TemplateKind.ACT, "<p>x</p>") }
        principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER")
        assertThrows<HrValidationException> { service.changeStatus(c.id, c.version, ContractStatus.CANCELLED, " ") }
        val cancelled = service.changeStatus(c.id, c.version, ContractStatus.CANCELLED, "Error en la remuneración")
        assertEquals(ContractStatus.CANCELLED, cancelled.status)
        val gen = service.generate(employee, service.saveTemplate("acta", "Acta", TemplateKind.ACT, "<p>Acta de {{employee.fullName}}</p>").id, "Acta de entrega", emptyMap())
        assertEquals(1, gen.version)
    }
}
