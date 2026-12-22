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
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.employee.IdType
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.model.hr.recruitment.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeFileService
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import org.stuvvion.stuverp.core.service.hr.recruitment.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class RecruitmentServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val orgRepo = InMemoryOrgRepo()
    private val file = InMemoryEmployeeFile()
    private val repo = InMemoryRecruitment()
    private val storage = InMemoryStorage()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val employees = EmployeeFileService(access, file, orgRepo, file, audit, DirectUnitOfWork)
    private val service = RecruitmentService(access, orgRepo, repo, storage, employees, audit, DirectUnitOfWork)
    private val users = mutableMapOf<HrRole, MutableList<UUID>>()

    private fun actAs(role: HrRole, n: Int = 0) {
        val list = users.getOrPut(role) { mutableListOf() }
        while (list.size <= n) list += UUID.randomUUID().also { grants.grants += HrRoleGrant(tenant, it, role, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(list[n], tenant, "MEMBER")
    }

    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    private suspend fun position(headcount: Int = 3): UUID {
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        return org.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, headcount, null, null)).id
    }

    private fun reqCmd(pos: UUID, openings: Int = 2) = RequisitionCommand(pos, openings, "Crecimiento del equipo", "indefinido", BigDecimal("1000"),
        BigDecimal("1500"), listOf(RequiredCompetency("Kotlin", 4), RequiredCompetency("SQL", 3)))

    private fun cand(id: String? = "1710034065", name: String = "Ana", comps: List<CandidateCompetency> = listOf(CandidateCompetency("kotlin", 5))) =
        CandidateCommand(name, "Paz", id?.let { IdType.CEDULA }, id, "$name@mail.ec", null, "linkedin", "Backend", comps)

    private val consent = ConsentCommand(true, "v1", 365)

    /** Solicitud aprobada (área por HR_ADMIN #0, presupuesto por HR_ADMIN #1) y vacante abierta. */
    private suspend fun openVacancy(): Vacancy {
        val pos = position()
        actAs(HrRole.HR_MANAGER)
        val r = service.createRequisition(reqCmd(pos))
        service.submitRequisition(r.id, 0)
        actAs(HrRole.HR_ADMIN, 0)
        service.approveRequisition(r.id, 1, ApprovalStep.AREA, null)
        actAs(HrRole.HR_ADMIN, 1)
        service.approveRequisition(r.id, 2, ApprovalStep.BUDGET, "ok")
        actAs(HrRole.HR_MANAGER)
        return service.createVacancy(r.id, VacancyCommand("Desarrollador backend", "Kotlin", null, 2, null, true)).vacancy
    }

    @Test
    fun `solicitud con doble aprobacion segregada`() = runTest {
        val pos = position()
        actAs(HrRole.HR_MANAGER)
        assertThrows<HrValidationException> { service.createRequisition(reqCmd(pos).copy(salaryMax = BigDecimal("900"))) }
        val r = service.createRequisition(reqCmd(pos))
        assertThrows<HrConflictException> { service.createVacancy(r.id, VacancyCommand("x", null, null, 1, null, false)) }
        val sub = service.submitRequisition(r.id, 0)
        assertThrows<HrForbiddenException> { service.approveRequisition(r.id, sub.version, ApprovalStep.AREA, null) } // sin RECRUITMENT_APPROVE
        actAs(HrRole.HR_ADMIN, 0)
        val a1 = service.approveRequisition(r.id, sub.version, ApprovalStep.AREA, null)
        assertEquals(RequisitionStatus.PENDING_APPROVAL, a1.status)
        assertThrows<HrForbiddenException> { service.approveRequisition(r.id, a1.version, ApprovalStep.BUDGET, null) } // misma persona
        actAs(HrRole.HR_ADMIN, 1)
        assertEquals(RequisitionStatus.APPROVED, service.approveRequisition(r.id, a1.version, ApprovalStep.BUDGET, null).status)
        actAs(HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { service.requisitions(null) } // remuneraciones
        assertEquals(0, service.vacancies(null).size)
        actAs(HrRole.HR_MANAGER)
        service.createVacancy(r.id, VacancyCommand("Dev", null, null, 2, null, true))
        assertThrows<HrValidationException> { service.createVacancy(r.id, VacancyCommand("Dev 2", null, null, 1, null, true)) }
        assertThrows<HrConflictException> { service.cancelRequisition(r.id, 3, "ya no") }
    }

    @Test
    fun `pipeline, evaluaciones, oferta aprobada y contratacion crea el expediente`() = runTest {
        val v = openVacancy()
        val stages = service.stages()
        assertEquals(RecruitmentService.DEFAULT_STAGES.size, stages.size)
        val ana = service.registerCandidate(cand(), consent)
        assertThrows<HrValidationException> { service.registerCandidate(cand("0912345675", "Luis"), consent.copy(accepted = false)) }
        assertThrows<HrConflictException> { service.registerCandidate(cand(), consent) }
        val luis = service.registerCandidate(cand(null, "Luis", listOf(CandidateCompetency("Kotlin", 4), CandidateCompetency("SQL", 3))), consent)
        val app = service.apply(v.id, ana.id, null)
        service.apply(v.id, luis.id, "REFERIDO")
        assertThrows<HrConflictException> { service.apply(v.id, ana.id, null) }
        val list = service.applications(v.id)
        assertEquals(listOf(100, 50), list.map { it.match.score }) // Luis cumple todo; Ana: Kotlin sí, SQL no
        val anaMatch = list.first { it.application.candidateId == ana.id }.match
        assertEquals(listOf("SQL"), anaMatch.gaps.map { it.name })

        assertThrows<HrValidationException> { service.evaluate(app.id, EvaluationCommand(EvaluationKind.PSYCHOMETRIC, BigDecimal("80"), emptyMap(), null, null)) }
        service.evaluate(app.id, EvaluationCommand(EvaluationKind.INTERVIEW, BigDecimal("85.5"), mapOf("Comunicación" to 4), "Buena", null))
        assertThrows<HrValidationException> { service.evaluate(app.id, EvaluationCommand(EvaluationKind.TECHNICAL, null, mapOf("x" to 6), null, null)) }

        val offerStage = stages.first { it.kind == StageKind.OFFER }
        assertThrows<HrValidationException> { service.moveStage(app.id, 0, stages.first { it.kind == StageKind.HIRED }.id, null) }
        assertThrows<HrConflictException> { service.createOffer(app.id, OfferCommand(BigDecimal("1200"), LocalDate.now().plusDays(10), null, null)) }
        val moved = service.moveStage(app.id, 0, offerStage.id, "Pasa a oferta")
        assertThrows<HrValidationException> { service.createOffer(app.id, OfferCommand(BigDecimal("1600"), LocalDate.now().plusDays(10), null, null)) }
        val offer = service.createOffer(app.id, OfferCommand(BigDecimal("1200"), LocalDate.now().plusDays(10), null, "Teletrabajo parcial"))
        assertThrows<HrForbiddenException> { service.decideOffer(offer.id, 0, true, null) } // HR_MANAGER no aprueba
        actAs(HrRole.HR_ADMIN, 0)
        val approved = service.decideOffer(offer.id, 0, true, null)
        actAs(HrRole.HR_MANAGER)
        assertThrows<HrConflictException> { service.hire(app.id, moved.version) } // sin aceptación
        service.respondOffer(offer.id, approved.version, true, "Acepta")
        val hired = service.hire(app.id, moved.version)
        assertEquals(ApplicationStatus.HIRED, hired.application.status)
        assertEquals(EmployeeStatus.ACTIVE, hired.employee.status)
        assertEquals(BigDecimal("1200.00"), file.employees[hired.employee.id]!!.baseSalary)
        assertEquals(1, repo.vacancies[v.id]!!.filled)
        val detail = service.application(app.id)
        assertEquals(listOf("APPLIED", "MOVED", "HIRED"), detail.events.map { it.action })
        assertNotNull(detail.offers)
        actAs(HrRole.HR_ANALYST)
        assertNull(service.application(app.id).offers)
    }

    @Test
    fun `candidato sin identificacion no se contrata y el descarte retira ofertas`() = runTest {
        val v = openVacancy()
        val luis = service.registerCandidate(cand(null, "Luis"), consent)
        val app = service.apply(v.id, luis.id, null)
        val offerStage = service.stages().first { it.kind == StageKind.OFFER }
        val moved = service.moveStage(app.id, 0, offerStage.id, null)
        val o = service.createOffer(app.id, OfferCommand(BigDecimal("1100"), LocalDate.now(), null, null))
        asOwner()
        service.respondOffer(o.id, service.decideOffer(o.id, 0, true, null).version, true, null)
        assertThrows<HrValidationException> { service.hire(app.id, moved.version) }
        val discarded = service.discard(app.id, moved.version, "No presentó documentos")
        assertEquals(ApplicationStatus.DISCARDED, discarded.status)
        assertEquals(OfferStatus.WITHDRAWN, repo.offers[o.id]!!.status)
        assertThrows<HrConflictException> { service.evaluate(app.id, EvaluationCommand(EvaluationKind.NOTE, null, emptyMap(), "x", null)) }
    }

    @Test
    fun `hoja de vida, importacion y anonimizacion por conservacion vencida`() = runTest {
        val v = openVacancy()
        val ana = service.registerCandidate(cand(), consent)
        val doc = service.uploadDocument(ana.id, CandidateDocumentKind.CV, UploadedFile("cv.pdf", "application/pdf", PDF_BYTES))
        assertContentEquals(PDF_BYTES, service.download(ana.id, doc.id).bytes)
        assertThrows<HrValidationException> { service.uploadDocument(ana.id, CandidateDocumentKind.CV, UploadedFile("cv.pdf", "application/pdf", "hola".toByteArray())) }
        storage.objects[doc.storageKey] = PDF_BYTES + 1
        assertThrows<HrConflictException> { service.download(ana.id, doc.id) }

        val res = service.importApplications(v.id, listOf(
            ImportRow(cand(), consent), // reutiliza a Ana por cédula
            ImportRow(cand("0912345675", "Luis"), consent),
            ImportRow(cand("1234567890", "Malo"), consent),
            ImportRow(cand(null, "Eva"), consent.copy(accepted = false)),
        ))
        assertEquals(ana.id, res[0].candidateId)
        assertNotNull(res[1].applicationId)
        assertNotNull(res[2].error)
        assertNotNull(res[3].error)

        assertThrows<HrConflictException> { service.anonymize(ana.id, "Solicitud del titular") } // postulación activa
        val app = repo.applications.values.first { it.candidateId == ana.id }
        service.withdraw(app.id, app.version, "Desiste")
        repo.candidates[ana.id] = repo.candidates[ana.id]!!.copy(retentionUntil = LocalDate.now(java.time.ZoneId.of("America/Guayaquil")).minusDays(2))
        assertEquals(1, service.purgeExpired())
        val anon = repo.candidates[ana.id]!!
        assertTrue(anon.anonymized && anon.idNumber == null && anon.email == null && anon.competencies.isEmpty())
        assertTrue(repo.docs.none { it.candidateId == ana.id })
        assertFalse(storage.objects.containsKey(doc.storageKey))
        assertTrue(service.searchCandidates(null, 50, 0).none { it.id == ana.id })
        assertTrue(audit.events.none { it.after.toString().contains("1710034065") && it.action == "CANDIDATE_ANONYMIZED" })
    }

    @Test
    fun `portal publico - solo vacantes publicadas, consentimiento, reutiliza candidato sin alterarlo y respuesta uniforme`() = runTest {
        val v = openVacancy()
        val listed = service.portalVacancies(tenant)
        assertEquals(listOf(v.id), listed.map { it.id })
        assertTrue(service.portalVacancies(UUID.randomUUID()).isEmpty())
        val cmd = cand("1710034065", "Ana")
        assertThrows<HrValidationException> { service.portalApply(tenant, v.id, cmd, consent.copy(accepted = false), null) }
        assertThrows<org.stuvvion.stuverp.core.model.hr.HrNotFoundException> { service.portalApply(UUID.randomUUID(), v.id, cmd, consent, null) }
        val r1 = service.portalApply(tenant, v.id, cmd, consent, UploadedFile("cv.pdf", "application/pdf", PDF_BYTES))
        assertEquals(v.title, r1.vacancyTitle)
        assertThrows<HrValidationException> { service.portalApply(tenant, v.id, cand("0912345675", "Luis"), consent, UploadedFile("x.exe", "application/x-msdownload", byteArrayOf(1))) }
        actAs(HrRole.HR_MANAGER)
        val ana = service.searchCandidates("Ana", 10, 0).single()
        assertEquals("PORTAL", ana.source)
        assertEquals(1, service.documents(ana.id).size)
        assertEquals(1, service.applications(v.id).size)
        // Repetir: respuesta uniforme, sin duplicar postulación, candidato ni archivos, y sin modificar los datos del existente.
        service.portalApply(tenant, v.id, cmd.copy(firstName = "Otro", summary = "cambio"), consent, UploadedFile("cv2.pdf", "application/pdf", PDF_BYTES))
        assertEquals(1, service.applications(v.id).size)
        assertEquals("Ana", service.candidate(ana.id).firstName)
        assertEquals(1, service.documents(ana.id).size)
        assertTrue(audit.events.any { it.action == "APPLICATION_CREATED" && it.actorId == RecruitmentService.PORTAL_USER })
        // Vacante cerrada o no publicada deja de ser visible y de aceptar postulaciones.
        service.vacancies(null).first().let { service.updateVacancy(it.id, it.version, VacancyCommand(it.title, it.description, it.requirements, it.openings, null, false), VacancyStatus.OPEN) }
        assertTrue(service.portalVacancies(tenant).isEmpty())
        assertThrows<org.stuvvion.stuverp.core.model.hr.HrNotFoundException> { service.portalApply(tenant, v.id, cand("0912345675", "Luis"), consent, null) }
    }
}
