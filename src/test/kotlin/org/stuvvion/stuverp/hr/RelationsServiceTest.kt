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
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.relations.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.test.*

class RelationsServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val orgRepo = InMemoryOrgRepo()
    private val repo = InMemoryRelations()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val inst = InstitutionalService(access, file, orgRepo, repo, audit, DirectUnitOfWork)
    private val labor = LaborRelationsService(access, file, repo, audit, DirectUnitOfWork)
    private val engagement = EngagementService(access, file, orgRepo, repo, audit, DirectUnitOfWork)

    private val boss = UUID.randomUUID(); private val bossUser = UUID.randomUUID()
    private val ana = UUID.randomUUID(); private val anaUser = UUID.randomUUID()
    private val luis = UUID.randomUUID(); private val luisUser = UUID.randomUUID()
    private val eva = UUID.randomUUID(); private val evaUser = UUID.randomUUID()
    private val hrManager = UUID.randomUUID()
    private val admin1 = UUID.randomUUID()
    private val admin2 = UUID.randomUUID()
    private val ethics = UUID.randomUUID()
    private lateinit var company: UUID
    private lateinit var dept: UUID

    private suspend fun setup() {
        company = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null)).id
        dept = org.createUnit(OrgUnitCommand(company, OrgUnitType.DEPARTMENT, "TI", "Tecnología", null, null, null)).id
        val area = org.createUnit(OrgUnitCommand(dept, OrgUnitType.AREA, "DEV", "Desarrollo", null, null, null)).id
        val ts = Instant.now()
        fun emp(id: UUID, idn: String, name: String, manager: UUID?, user: UUID, unit: UUID) {
            file.employees[id] = EmployeeRecord(id, tenant, IdType.CEDULA, idn, name, "X", null, null, null, null, null, null, LocalDate.of(2024, 1, 1),
                EmployeeStatus.ACTIVE, null, unit, manager, BigDecimal("900.00"), 0, ts, ts)
            file.users[id] = user
        }
        emp(boss, "1710034065", "Jefe", null, bossUser, dept)
        emp(ana, "0912345675", "Ana", boss, anaUser, area)
        emp(luis, "0926687856", "Luis", boss, luisUser, area)
        emp(eva, "1710034073", "Eva", null, evaUser, company)
        grants.grants += HrRoleGrant(tenant, hrManager, HrRole.HR_MANAGER, owner, ts)
        grants.grants += HrRoleGrant(tenant, admin1, HrRole.HR_ADMIN, owner, ts)
        grants.grants += HrRoleGrant(tenant, admin2, HrRole.HR_ADMIN, owner, ts)
        grants.grants += HrRoleGrant(tenant, ethics, HrRole.ETHICS_OFFICER, owner, ts)
    }

    private fun actAs(userId: UUID) { principal.principal = AuthenticatedPrincipal(userId, tenant, "MEMBER") }
    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    private fun pub(type: PublicationType, code: String, body: String, kind: AudienceKind = AudienceKind.ALL, ids: List<UUID> = emptyList(), ack: Boolean = true) =
        PublicationCommand(type, code, "Título $code", body, kind, ids, ack, LocalDate.now())

    @Test
    fun `reglamento versionado, destinatarios por unidad, acuse y busqueda`() = runTest {
        setup()
        actAs(hrManager)
        val v1 = inst.publish(inst.createPublication(pub(PublicationType.REGULATION, "RIT", "Reglamento interno de trabajo: jornada y vacaciones")).id, 0)
        assertThrows<HrConflictException> { inst.createPublication(pub(PublicationType.CIRCULAR, "RIT", "x")) }
        val d2 = inst.createPublication(pub(PublicationType.REGULATION, "RIT", "Reglamento interno de trabajo v2: jornada, vacaciones y teletrabajo"))
        assertEquals(2, d2.versionNo)
        assertThrows<HrConflictException> { inst.createPublication(pub(PublicationType.REGULATION, "RIT", "otro borrador")) }
        inst.publish(d2.id, 0)
        assertEquals(PublicationStatus.ARCHIVED, repo.pubs[v1.id]!!.status)
        val circ = inst.publish(inst.createPublication(pub(PublicationType.CIRCULAR, "C-001", "Circular para TI sobre teletrabajo", AudienceKind.ORG_UNITS, listOf(dept))).id, 0)
        val memo = inst.publish(inst.createPublication(pub(PublicationType.MEMO, "M-001", "Memorando personal", AudienceKind.EMPLOYEES, listOf(luis))).id, 0)
        actAs(anaUser)
        val inbox = inst.inbox()
        assertEquals(setOf(d2.id, circ.id), inbox.map { it.publication.id }.toSet()) // hereda la unidad padre; no ve el memo de Luis
        assertThrows<HrForbiddenException> { inst.publication(memo.id) }
        assertThrows<HrForbiddenException> { inst.publications(null, null) }
        inst.acknowledge(circ.id)
        assertThrows<HrConflictException> { inst.acknowledge(circ.id) }
        assertTrue(inst.inbox().first { it.publication.id == circ.id }.acknowledged)
        assertEquals(setOf(d2.id, circ.id), inst.search("teletrabajo").map { it.id }.toSet())
        actAs(evaUser)
        assertEquals(listOf(d2.id), inst.search("teletrabajo").map { it.id }) // Eva no pertenece a TI
        assertThrows<HrForbiddenException> { inst.acknowledge(circ.id) }
        actAs(hrManager)
        val rep = inst.ackReport(circ.id)
        assertEquals(3, rep.targeted)
        assertEquals(1, rep.acknowledged)
        assertEquals(setOf(boss, luis), rep.pending.toSet())
        assertThrows<HrConflictException> { inst.updateDraft(d2.id, 1, pub(PublicationType.REGULATION, "RIT", "cambio")) }
    }

    @Test
    fun `actas aprobadas por el presidente distinto del redactor e inmutables`() = runTest {
        setup()
        actAs(hrManager)
        assertThrows<HrValidationException> { inst.createCommittee(CommitteeCommand("Comité", null, listOf(CommitteeMember(ana, CommitteeRole.MEMBER)))) }
        val c = inst.createCommittee(CommitteeCommand("Comité paritario", "Seguridad y salud", listOf(CommitteeMember(boss, CommitteeRole.CHAIR),
            CommitteeMember(ana, CommitteeRole.SECRETARY), CommitteeMember(luis, CommitteeRole.MEMBER))))
        val cmd = MinutesCommand(c.id, "Sesión 1", LocalDate.now(), listOf(boss, ana, luis), "1. Riesgos", "Se revisan riesgos", listOf(Agreement("Señalética", luis, LocalDate.now().plusDays(30))))
        actAs(luisUser)
        assertThrows<HrForbiddenException> { inst.draftMinutes(cmd) }
        actAs(anaUser)
        val m = inst.draftMinutes(cmd)
        assertThrows<HrForbiddenException> { inst.approveMinutes(m.id, 0) } // la secretaria no aprueba
        actAs(bossUser)
        val ok = inst.approveMinutes(m.id, 0)
        assertEquals(MinutesStatus.APPROVED, ok.status)
        actAs(anaUser)
        assertThrows<HrConflictException> { inst.updateMinutes(m.id, 1, cmd) }
        actAs(luisUser)
        assertEquals(1, inst.minutes(null).size)
        actAs(evaUser)
        assertTrue(inst.minutes(null).isEmpty())
    }

    @Test
    fun `solicitud institucional con flujo jefe y RRHH`() = runTest {
        setup()
        actAs(hrManager)
        val type = inst.createRequestType(RequestTypeCommand("CERT", "Certificado laboral", null, listOf(ApproverKind.DIRECT_MANAGER, ApproverKind.HR)))
        actAs(evaUser)
        assertThrows<HrConflictException> { inst.submitRequest(type.id, "Certificado", "Para banco") } // sin jefe
        actAs(anaUser)
        val r = inst.submitRequest(type.id, "Certificado", "Para banco")
        assertThrows<HrForbiddenException> { inst.decideRequest(r.id, 0, true, null) }
        actAs(luisUser)
        assertTrue(inst.pendingForMe().isEmpty())
        actAs(hrManager)
        assertThrows<HrForbiddenException> { inst.decideRequest(r.id, 0, true, null) } // primero el jefe
        actAs(bossUser)
        assertEquals(1, inst.pendingForMe().size)
        val s1 = inst.decideRequest(r.id, 0, true, null)
        assertEquals(1, s1.currentStep)
        assertThrows<HrForbiddenException> { inst.decideRequest(r.id, 1, true, null) }
        actAs(hrManager)
        assertThrows<HrValidationException> { inst.decideRequest(r.id, 1, false, null) }
        val done = inst.decideRequest(r.id, 1, true, "Emitido")
        assertEquals(RequestStatus.APPROVED, done.status)
        assertEquals(2, done.decisions.size)
    }

    @Test
    fun `denuncia anonima sin identidad, seguimiento con clave e investigacion sin conflicto de interes`() = runTest {
        setup()
        actAs(luisUser)
        val receipt = labor.report(ReportCommand(ReportCategory.HARASSMENT, "Hechos", true, listOf(ana)))
        val case = repo.cases.values.single()
        assertNull(case.reporterEmployeeId)
        assertNotEquals(receipt.accessKey, case.accessKeyHash)
        val ev = audit.events.single { it.entityType == LaborRelationsService.ENTITY_CASE }
        assertEquals(LaborRelationsService.ANONYMOUS, ev.actorId)
        assertFalse(ev.after.toString().contains("Hechos"))
        assertThrows<HrNotFoundException> { labor.followUp(receipt.trackingCode, "clave-incorrecta") }
        assertThrows<HrForbiddenException> { labor.cases(null) }
        actAs(ethics)
        assertEquals(1, labor.cases(null).size)
        assertThrows<HrValidationException> { labor.assignInvestigators(case.id, 0, listOf(anaUser)) } // involucrada
        val assigned = labor.assignInvestigators(case.id, 0, listOf(admin1))
        assertEquals(CaseStatus.INVESTIGATING, assigned.status)
        actAs(admin1)
        assertEquals(1, labor.assignedToMe().size)
        labor.addEntry(case.id, EntryKind.INTERVIEW, "Entrevista a testigo")
        labor.addEntry(case.id, EntryKind.MESSAGE_TO_REPORTER, "¿Puede aportar fechas?")
        assertThrows<HrValidationException> { labor.addEntry(case.id, EntryKind.RESOLUTION, "x") }
        actAs(evaUser) // cualquiera con código y clave hace el seguimiento
        val fu = labor.followUp(receipt.trackingCode, receipt.accessKey)
        assertEquals(listOf(EntryKind.STATUS_CHANGE, EntryKind.MESSAGE_TO_REPORTER), fu.messages.map { it.kind })
        labor.reporterMessage(receipt.trackingCode, receipt.accessKey, "Fue en marzo")
        assertNull(repo.entries.last().authorId)
        assertThrows<HrForbiddenException> { labor.caseDetail(case.id) }
        actAs(anaUser)
        assertThrows<HrForbiddenException> { labor.caseDetail(case.id) }
        asOwner()
        file.users[eva] = owner // el OWNER involucrado tampoco accede
        val other = repo.cases.values.single().copy(involvedEmployeeIds = listOf(eva)); repo.cases[other.id] = other
        assertThrows<HrForbiddenException> { labor.caseDetail(case.id) }
        file.users[eva] = evaUser
        repo.cases[other.id] = other.copy(involvedEmployeeIds = listOf(ana))
        val closed = labor.resolveCase(case.id, 1, CaseStatus.RESOLVED, "Se aplicaron medidas", null)
        assertEquals(CaseStatus.RESOLVED, closed.status)
        assertThrows<HrConflictException> { labor.reporterMessage(receipt.trackingCode, receipt.accessKey, "más") }
    }

    @Test
    fun `proceso disciplinario con descargo, resolucion segregada y apelacion por tercera persona`() = runTest {
        setup()
        actAs(hrManager)
        val reg = inst.publish(inst.createPublication(pub(PublicationType.REGULATION, "RIT", "Reglamento")).id, 0)
        val circ = inst.publish(inst.createPublication(pub(PublicationType.CIRCULAR, "C1", "Circular")).id, 0)
        assertThrows<HrValidationException> { labor.openDisciplinary(DisciplinaryCommand(ana, "Atrasos", FaultSeverity.MINOR, circ.id, null)) }
        val d = labor.openDisciplinary(DisciplinaryCommand(ana, "Atrasos reiterados", FaultSeverity.MINOR, reg.id, null))
        actAs(anaUser)
        assertTrue(labor.myDisciplinary().isEmpty()) // aún no notificado
        assertThrows<HrNotFoundException> { labor.disciplinaryDetail(d.id) }
        actAs(hrManager)
        assertThrows<HrForbiddenException> { labor.resolveDisciplinary(d.id, 0, Sanction.WRITTEN_WARNING, "x", 5) }
        val n = labor.notify(d.id, 0, 5)
        actAs(admin1)
        assertThrows<HrConflictException> { labor.resolveDisciplinary(d.id, n.version, Sanction.WRITTEN_WARNING, "x", 5) } // sin descargo ni plazo vencido
        actAs(anaUser)
        assertEquals(1, labor.myDisciplinary().single().entries.size)
        val def = labor.submitDefense(d.id, n.version, "Problemas de transporte")
        actAs(admin1)
        val res = labor.resolveDisciplinary(d.id, def.version, Sanction.WRITTEN_WARNING, "Reincidencia acreditada", 3)
        assertEquals(LocalDate.now().plusDays(3), res.appealDeadline)
        actAs(hrManager)
        assertThrows<HrConflictException> { labor.closeDisciplinary(d.id, res.version) } // plazo de apelación vigente
        actAs(luisUser)
        assertThrows<HrForbiddenException> { labor.appeal(d.id, res.version, "x") }
        actAs(anaUser)
        val ap = labor.appeal(d.id, res.version, "Presento certificados")
        actAs(admin1)
        assertThrows<HrForbiddenException> { labor.decideAppeal(d.id, ap.version, true, "x") }
        actAs(admin2)
        val closed = labor.decideAppeal(d.id, ap.version, false, "Se acepta la justificación")
        assertEquals(DisciplinaryStatus.CLOSED, closed.status)
        assertEquals(false, closed.appealUpheld)
        actAs(anaUser)
        assertEquals(listOf(EntryKind.NOTIFICATION, EntryKind.DEFENSE, EntryKind.RESOLUTION, EntryKind.APPEAL, EntryKind.APPEAL_DECISION),
            labor.disciplinaryDetail(d.id).entries.map { it.kind })
        // Plazo vencido sin descargo: se puede resolver.
        actAs(hrManager)
        val d2 = labor.openDisciplinary(DisciplinaryCommand(luis, "Falta", FaultSeverity.SERIOUS, null, null))
        val n2 = labor.notify(d2.id, 0, 1)
        repo.disc[d2.id] = n2.copy(defenseDeadline = LocalDate.now().minusDays(1))
        actAs(admin1)
        assertEquals(Sanction.TERMINATION_REQUEST, labor.resolveDisciplinary(d2.id, n2.version, Sanction.TERMINATION_REQUEST, "Falta grave", 3).sanction)
        assertEquals(EmployeeStatus.ACTIVE, file.employees[luis]!!.status) // no desvincula
    }

    @Test
    fun `encuesta de clima anonima con grupo minimo`() = runTest {
        setup()
        actAs(hrManager)
        val s = engagement.createSurvey(SurveyCommand("Clima 2026", null, listOf(SurveyQuestion("q1", "Me siento valorado", QuestionType.LIKERT_5),
            SurveyQuestion("q2", "Comentarios", QuestionType.TEXT)), listOf(dept), 3))
        engagement.openSurvey(s.id, 0)
        actAs(evaUser)
        assertTrue(engagement.myOpenSurveys().isEmpty())
        assertThrows<HrForbiddenException> { engagement.answer(s.id, mapOf("q1" to "4")) }
        actAs(anaUser)
        assertThrows<HrValidationException> { engagement.answer(s.id, mapOf("q2" to "x")) }
        assertThrows<HrValidationException> { engagement.answer(s.id, mapOf("q1" to "7")) }
        engagement.answer(s.id, mapOf("q1" to "4", "q2" to "Buen equipo"))
        assertThrows<HrConflictException> { engagement.answer(s.id, mapOf("q1" to "4")) }
        actAs(luisUser); engagement.answer(s.id, mapOf("q1" to "2"))
        actAs(hrManager)
        assertFalse(engagement.results(s.id).visible)
        actAs(bossUser); engagement.answer(s.id, mapOf("q1" to "3", "q2" to "Más capacitación"))
        actAs(hrManager)
        val r = engagement.results(s.id)
        assertTrue(r.visible)
        assertEquals(BigDecimal("3.00"), r.questions[0].average)
        assertEquals(listOf("Buen equipo", "Más capacitación"), r.questions[1].comments)
        assertTrue(r.byUnit.isEmpty()) // área (2) y departamento (1) no alcanzan el grupo mínimo
        assertFalse(repo.answers.any { it.answers.values.any { v -> v.contains(ana.toString()) } })
    }

    @Test
    fun `reconocimientos y eventos con cupo`() = runTest {
        setup()
        actAs(anaUser)
        assertThrows<HrValidationException> { engagement.recognize(ana, "Colaboración", "x", true) }
        engagement.recognize(luis, "Colaboración", "Gracias por la ayuda", true)
        engagement.recognize(luis, "Feedback", "Privado", false)
        assertEquals(1, engagement.recognitionWall(10).size)
        actAs(luisUser)
        assertEquals(2, engagement.recognitionsOf(null).size)
        actAs(evaUser)
        assertEquals(1, engagement.recognitionsOf(luis).size)
        actAs(hrManager)
        val start = Instant.now().plus(2, ChronoUnit.DAYS)
        val e = engagement.createEvent(EventCommand(EventKind.WELLBEING, "Pausa activa", null, start, start.plus(1, ChronoUnit.HOURS), "Patio", 1))
        actAs(anaUser); engagement.register(e.id)
        assertThrows<HrConflictException> { engagement.register(e.id) }
        actAs(luisUser); assertThrows<HrConflictException> { engagement.register(e.id) } // cupo
        actAs(anaUser); engagement.unregister(e.id)
        actAs(luisUser); engagement.register(e.id)
        actAs(hrManager)
        assertEquals(listOf(luis), engagement.registrations(e.id))
    }
}
