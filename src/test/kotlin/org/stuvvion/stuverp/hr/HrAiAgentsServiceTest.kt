package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.ai.*
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.model.hr.recruitment.*
import org.stuvvion.stuverp.core.model.hr.relations.AudienceKind
import org.stuvvion.stuverp.core.model.hr.relations.PublicationType
import org.stuvvion.stuverp.core.port.output.hr.DocumentTextExtractorPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.ai.*
import org.stuvvion.stuverp.core.service.hr.analytics.HrDashboardService
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService
import org.stuvvion.stuverp.core.service.hr.contract.ContractService
import org.stuvvion.stuverp.core.service.hr.development.DevelopmentService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeFileService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeProfileService
import org.stuvvion.stuverp.core.service.hr.leave.LeaveService
import org.stuvvion.stuverp.core.service.hr.offboarding.OffboardingService
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingService
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollService
import org.stuvvion.stuverp.core.service.hr.recruitment.*
import org.stuvvion.stuverp.core.service.hr.relations.InstitutionalService
import org.stuvvion.stuverp.core.service.hr.relations.PublicationCommand
import org.stuvvion.stuverp.infrastructure.document.hr.OpenHtmlPdfRenderer
import org.stuvvion.stuverp.infrastructure.document.hr.PdfBoxSignatureVerifier
import org.stuvvion.stuverp.infrastructure.security.hr.AesGcmFieldCipher
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class HrAiAgentsServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val orgRepo = InMemoryOrgRepo()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val leave = InMemoryLeave(file)
    private val att = InMemoryAttendance()
    private val payRepo = InMemoryPayroll()
    private val storage = InMemoryStorage()
    private val docs = EmployeeDocumentService(access, file, InMemoryDocuments(), storage, audit, DirectUnitOfWork)
    private val leaveSvc = LeaveService(access, file, leave, att, InMemoryDocuments(), audit, DirectUnitOfWork)
    private val profile = InMemoryProfile()
    private val development = DevelopmentService(access, file, orgRepo, profile, InMemoryDevelopment(), audit, DirectUnitOfWork)
    private val recruitment = RecruitmentService(access, orgRepo, InMemoryRecruitment(), storage, EmployeeFileService(access, file, orgRepo, file, audit, DirectUnitOfWork), audit, DirectUnitOfWork)
    private val institutional = InstitutionalService(access, file, orgRepo, InMemoryRelations(), audit, DirectUnitOfWork)
    private val payroll = PayrollService(access, file, payRepo, leave, audit, DirectUnitOfWork)
    private val attendance = AttendanceService(access, file, att, leave, audit, DirectUnitOfWork)
    private val dashboard = HrDashboardService(access, file, OffboardingService(access, file, InMemoryOffboarding(), payRepo, leave, leaveSvc, att, audit, DirectUnitOfWork),
        payroll, development, recruitment, OnboardingService(access, file, orgRepo, InMemoryOnboarding(), audit, DirectUnitOfWork),
        ContractService(access, file, orgRepo, InMemoryContracts(), docs, OpenHtmlPdfRenderer(), PdfBoxSignatureVerifier(listOf(TestPki().ca)), audit, DirectUnitOfWork),
        EmployeeProfileService(access, file, profile, AesGcmFieldCipher(TEST_HR_KEY), audit, DirectUnitOfWork))
    private val llm = FakeLlm()
    private val repo = InMemoryAi()
    private val extractor = object : DocumentTextExtractorPort { override fun extract(contentType: String, bytes: ByteArray, maxChars: Int) = "" }
    private val ai = HrAiService(access, llm, repo, recruitment, institutional, development, extractor, audit, DirectUnitOfWork, 5)
    private val agents = HrAiAgentsService(access, ai, recruitment, payroll, attendance, dashboard, institutional, file)
    private val users = mutableMapOf<HrRole, MutableList<UUID>>()

    private fun actAs(role: HrRole, n: Int = 0) {
        val list = users.getOrPut(role) { mutableListOf() }
        while (list.size <= n) list += UUID.randomUUID().also { grants.grants += HrRoleGrant(tenant, it, role, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(list[n], tenant, "MEMBER")
    }
    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }
    private suspend fun enable(vararg f: AiFeature) = ai.savePolicy(AiPolicyCommand(true, f.toSet(), "m", 1_000_000, 100_000, BigDecimal("4"), BigDecimal("20")), null)

    private suspend fun openVacancy(): Vacancy {
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        val pos = org.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 3, null, null)).id
        actAs(HrRole.HR_MANAGER)
        val r = recruitment.createRequisition(RequisitionCommand(pos, 2, "Crecimiento del equipo", "indefinido", BigDecimal("1000"), BigDecimal("1500"),
            listOf(RequiredCompetency("Kotlin", 4), RequiredCompetency("SQL", 3))))
        recruitment.submitRequisition(r.id, 0)
        actAs(HrRole.HR_ADMIN, 0); recruitment.approveRequisition(r.id, 1, ApprovalStep.AREA, null)
        actAs(HrRole.HR_ADMIN, 1); recruitment.approveRequisition(r.id, 2, ApprovalStep.BUDGET, "ok")
        actAs(HrRole.HR_MANAGER)
        return recruitment.createVacancy(r.id, VacancyCommand("Desarrollador backend", "Kotlin y SQL. Contacto rrhh@acme.ec", "Experiencia en APIs", 2, null, true)).vacancy
    }

    @Test
    fun `entrevistas y seleccion usan datos minimos y no recomiendan y la revision es de reclutamiento`() = runTest {
        enable(AiFeature.INTERVIEW_GUIDE, AiFeature.SELECTION_SUMMARY)
        val v = openVacancy()
        llm.reply = { "Guía..." }
        val g = agents.interviewGuide(v.id)
        assertTrue(llm.requests.single().user.contains("Kotlin")); assertFalse(llm.requests.single().user.contains("rrhh@acme.ec"))
        assertEquals(g.id, agents.interviewGuide(v.id).id); assertEquals(1, llm.requests.size)
        val cand = recruitment.registerCandidate(CandidateCommand("Ana", "Paz", IdType.CEDULA, "1710034065", "ana@mail.ec", "0991234567",
            "web", "Backend con Kotlin", listOf(CandidateCompetency("Kotlin", 5))), ConsentCommand(true, "v1", 365))
        val app = recruitment.apply(v.id, cand.id, null)
        agents.selectionSummary(app.id)
        val sent = llm.requests.last().user
        assertTrue(sent.contains("SQL")); assertFalse(sent.contains("Ana")); assertFalse(sent.contains("1710034065")); assertFalse(sent.contains("ana@mail.ec"))
        assertTrue(HrPrompts.SELECTION_SUMMARY.system.contains("No recomiendes contratar"))
        actAs(HrRole.HR_ANALYST) // sin RECRUITMENT_WRITE
        assertThrows<HrForbiddenException> { agents.interviewGuide(v.id) }
        asOwner()
        assertEquals(SuggestionStatus.ACCEPTED, ai.review(g.id, 0, SuggestionStatus.ACCEPTED, null, null).status)
    }

    @Test
    fun `borrador documental, informe ejecutivo y asistente respetan politica, permisos y solo lectura`() = runTest {
        assertThrows<HrForbiddenException> { agents.assistant("¿Cuántos colaboradores hay?") } // IA deshabilitada
        enable(AiFeature.DOCUMENT_DRAFT, AiFeature.EXEC_REPORT, AiFeature.ASSISTANT)
        llm.reply = { "Borrador" }
        assertThrows<HrValidationException> { agents.draftDocument(DocumentKind.MEMO, " ") }
        val d = agents.draftDocument(DocumentKind.MEMO, "Avisar cierre el 24. Escribir a jefe@acme.ec")
        assertFalse(llm.requests.single().user.contains("jefe@acme.ec")); assertTrue(llm.requests.single().user.contains("[correo]"))
        actAs(HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { agents.draftDocument(DocumentKind.CIRCULAR, "x") } // sin INSTITUTIONAL_WRITE
        assertThrows<HrForbiddenException> { ai.review(d.id, 0, SuggestionStatus.ACCEPTED, null, null) } // solo quien lo pidió
        asOwner()
        // Informe: cifras del dashboard y nunca nombres.
        agents.executiveReport(2026)
        assertTrue(llm.requests.last().user.contains("plantilla"))
        // Asistente: sin publicaciones ni indicadores autorizados no responde; con ellos cita y no ejecuta nada.
        institutional.publish(institutional.createPublication(PublicationCommand(PublicationType.REGULATION, "RIT", "Reglamento", "Jornada de 8 horas.",
            AudienceKind.ALL, emptyList(), false, LocalDate.now())).id, 0)
        llm.reply = { "La jornada es de 8 horas [RIT v1]." }
        val a = agents.assistant("jornada")
        assertEquals(listOf("RIT"), a.sources.map { it.code })
        assertTrue(llm.requests.last().user.contains("indicadores"))
        assertTrue(HrPrompts.ASSISTANT.system.contains("no ejecutas operaciones"))
        actAs(HrRole.HR_AUDITOR)
        val b = agents.assistant("jornada")
        assertTrue(b.sources.isEmpty(), "sin vínculo de colaborador no se ven publicaciones")
    }

    @Test
    fun `explicacion de rol de pagos detecta descuadre, respeta quien lo ve y asistencia valida periodo y datos`() = runTest {
        enable(AiFeature.PAYROLL_EXPLAIN, AiFeature.ATTENDANCE_PATTERNS)
        val emp = UUID.randomUUID(); val empUser = UUID.randomUUID(); val other = UUID.randomUUID(); val otherUser = UUID.randomUUID()
        val ts = Instant.now()
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        listOf(emp to empUser, other to otherUser).forEachIndexed { i, (id, user) ->
            file.employees[id] = EmployeeRecord(id, tenant, IdType.CEDULA, if (i == 0) "1710034065" else "0912345675", "E$i", "X",
                null, null, null, null, null, null, LocalDate.of(2024, 1, 1), EmployeeStatus.ACTIVE, null, c.id, null, BigDecimal("900.00"), 0, ts, ts)
            file.users[id] = user
        }
        val run = PayrollRun(UUID.randomUUID(), tenant, LocalDate.of(2026, 10, 1), RunStatus.APPROVED,
            1, BigDecimal("1000"), BigDecimal("850"), BigDecimal("111.50"), null, null, null, null, 0, ts)
        payRepo.runs[run.id] = run
        payRepo.lines += PayrollLine(UUID.randomUUID(), tenant, run.id, emp, BigDecimal("30"), BigDecimal("1000"), BigDecimal("94.50"),
            BigDecimal("850"), BigDecimal("1111.50"), listOf(PayrollEntry("SALARY", EntryKind.EARNING, BigDecimal("1000")),
                PayrollEntry("IESS", EntryKind.DEDUCTION, BigDecimal("94.50"))), emptyMap(), emptyList())
        llm.reply = { "Su sueldo..." }
        principal.principal = AuthenticatedPrincipal(empUser, tenant, "MEMBER")
        val mine = agents.explainPayslip(null, run.id)
        assertTrue(llm.requests.single().user.contains("\"descuadre\":55.50"), "1000 - 94.50 != 850")
        assertFalse(llm.requests.single().user.contains("1710034065"))
        assertThrows<HrForbiddenException> { agents.explainPayslip(emp, run.id) } // ver el rol ajeno exige PAYROLL_READ
        principal.principal = AuthenticatedPrincipal(otherUser, tenant, "MEMBER")
        assertThrows<HrNotFoundException> { agents.explainPayslip(null, run.id) } // no tiene ese rol
        assertEquals(mine.id, run { principal.principal = AuthenticatedPrincipal(empUser, tenant, "MEMBER"); agents.explainPayslip(null, run.id) }.id) // idempotente
        assertEquals(1, llm.requests.size)
        // Asistencia.
        assertThrows<HrValidationException> { agents.attendancePatterns(null, LocalDate.now(), LocalDate.now().minusDays(1)) }
        assertThrows<HrValidationException> { agents.attendancePatterns(null, LocalDate.now().minusDays(200), LocalDate.now()) }
        assertThrows<HrConflictException> { agents.attendancePatterns(null, LocalDate.now().minusDays(7), LocalDate.now()) } // sin jornadas trabajadas
        assertEquals(1, llm.requests.size)
    }
}
