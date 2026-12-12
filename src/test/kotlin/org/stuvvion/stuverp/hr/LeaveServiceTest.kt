package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.attendance.DayStatus
import org.stuvvion.stuverp.core.model.hr.attendance.EmployeeSchedule
import org.stuvvion.stuverp.core.model.hr.attendance.Holiday
import org.stuvvion.stuverp.core.model.hr.attendance.ScheduleDay
import org.stuvvion.stuverp.core.model.hr.attendance.WorkSchedule
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService
import org.stuvvion.stuverp.core.service.hr.leave.*
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlin.test.*

class LeaveServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val leave = InMemoryLeave(file)
    private val att = InMemoryAttendance()
    private val docs = InMemoryDocuments()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val service = LeaveService(access, file, leave, att, docs, audit, DirectUnitOfWork)
    private val today = LocalDate.now(ZoneId.of("America/Guayaquil"))

    private val boss = UUID.randomUUID()
    private val bossUser = UUID.randomUUID()
    private val emp = UUID.randomUUID()
    private val empUser = UUID.randomUUID()

    init {
        val ts = Instant.now()
        val base = EmployeeRecord(boss, tenant, IdType.CEDULA, "1710034065", "Jefa", "Ruiz", null, null, null, null, null, null,
            LocalDate.of(2015, 1, 1), EmployeeStatus.ACTIVE, null, null, null, BigDecimal("1500"), 0, ts, ts)
        file.employees[boss] = base
        file.employees[emp] = base.copy(id = emp, idNumber = "0926687856", firstName = "Ana", hireDate = today.minusYears(2).minusDays(3), managerId = boss)
        file.users[boss] = bossUser
        file.users[emp] = empUser
    }

    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }
    private fun asUser(user: UUID, role: HrRole? = null) {
        role?.let { grants.grants += HrRoleGrant(tenant, user, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
    }

    /** Parámetros de ejemplo (art. 69 CT) cargados como datos, como haría el tenant. */
    private suspend fun setup(): Pair<LeaveType, LeaveType> {
        asOwner()
        service.addPolicy(VacationPolicyCommand(LocalDate.of(2000, 1, 1), 15, 5, 1, 15, "CT art. 69"))
        val vac = service.createType(LeaveTypeCommand("VAC", "Vacaciones", LeaveUnit.DAYS, CountMode.CALENDAR, true, true, false))
        val perm = service.createType(LeaveTypeCommand("PERM", "Permiso personal", LeaveUnit.HOURS, CountMode.CALENDAR, true, false, false))
        return vac to perm
    }

    private fun days(type: LeaveType, from: LocalDate, to: LocalDate) = LeaveRequestCommand(type.id, from, to, null, null, null, null)

    @Test
    fun `acumulacion por años cumplidos con politica versionada y tope`() {
        fun pol(from: LocalDate, base: Int) = VacationPolicy(UUID.randomUUID(), tenant, from, base, 5, 1, 15, null, owner, Instant.EPOCH)
        val p1 = pol(LocalDate.of(2000, 1, 1), 15)
        val hire = LocalDate.of(2019, 3, 1)
        assertEquals(0, VacationAccrual.earned(hire, LocalDate.of(2020, 2, 29), listOf(p1)))
        assertEquals(15, VacationAccrual.earned(hire, LocalDate.of(2020, 3, 1), listOf(p1)))
        assertEquals(75 + 16 + 17, VacationAccrual.earned(hire, LocalDate.of(2026, 12, 12), listOf(p1)))
        // Nueva versión vigente desde 2026: rige el aniversario 7 (2026-03-01) y no altera los años anteriores.
        assertEquals(75 + 16 + 22, VacationAccrual.earned(hire, LocalDate.of(2026, 12, 12), listOf(p1, pol(LocalDate.of(2026, 1, 1), 20))))
        assertEquals(30, p1.daysForServiceYear(25)) // tope de días adicionales
    }

    @Test
    fun `solicitud de vacaciones con saldo, solape y aprobacion del jefe directo`() = runTest {
        val (vac, _) = setup()
        assertThrows<HrValidationException> { // solo por días puede descontar vacaciones
            service.createType(LeaveTypeCommand("X", "X", LeaveUnit.HOURS, CountMode.CALENDAR, true, true, false))
        }
        asUser(empUser)
        assertEquals(BigDecimal("30.00"), service.myBalance().available)
        assertThrows<HrConflictException> { service.request(days(vac, today.plusDays(10), today.plusDays(40))) } // 31 > 30
        val r = service.request(days(vac, today.plusDays(10), today.plusDays(19)))
        assertEquals(BigDecimal("10.00"), r.quantity)
        assertEquals(LeaveStatus.PENDING, r.status)
        assertEquals(BigDecimal("20.00"), service.myBalance().available)
        assertThrows<HrConflictException> { service.request(days(vac, today.plusDays(15), today.plusDays(16))) }
        assertThrows<HrForbiddenException> { service.approve(r.id, 0, null) } // autoaprobación

        val other = UUID.randomUUID()
        asUser(other) // sin rol ni reportes
        assertThrows<HrForbiddenException> { service.approve(r.id, 0, null) }
        assertThrows<HrForbiddenException> { service.pendingApprovals() }

        asUser(bossUser)
        assertEquals(listOf(r.id), service.pendingApprovals().map { it.id })
        assertThrows<HrValidationException> { service.reject(r.id, 0, " ") }
        val ok = service.approve(r.id, 0, "Buen viaje")
        assertEquals(LeaveStatus.APPROVED, ok.status)
        assertEquals(bossUser, ok.decidedBy)
        assertThrows<HrConflictException> { service.approve(r.id, 1, null) }

        asUser(empUser)
        val b = service.myBalance()
        assertEquals(BigDecimal("10.00"), b.taken); assertEquals(BigDecimal("0.00"), b.pending); assertEquals(BigDecimal("20.00"), b.available)
        // Aprobada y aún no iniciada: el colaborador puede cancelarla; el saldo se libera.
        service.cancel(r.id, 1, null)
        assertEquals(BigDecimal("30.00"), service.myBalance().available)
        assertEquals(listOf("LEAVE_REQUESTED", "LEAVE_APPROVED", "LEAVE_CANCELLED"), audit.events.filter { it.action.startsWith("LEAVE_") && it.entityType == "EMPLOYEE" }.map { it.action })
    }

    @Test
    fun `permisos por horas, documento obligatorio y cancelacion por RR HH`() = runTest {
        val (vac, perm) = setup()
        val med = service.createType(LeaveTypeCommand("MED", "Licencia médica", LeaveUnit.DAYS, CountMode.CALENDAR, true, false, true))
        asUser(empUser)
        val d = today.plusDays(3)
        val p1 = service.request(LeaveRequestCommand(perm.id, d, d, LocalTime.of(8, 0), LocalTime.of(10, 30), "Trámite", null))
        assertEquals(BigDecimal("2.50"), p1.quantity)
        service.request(LeaveRequestCommand(perm.id, d, d, LocalTime.of(15, 0), LocalTime.of(16, 0), null, null)) // franja distinta
        assertThrows<HrConflictException> { service.request(LeaveRequestCommand(perm.id, d, d, LocalTime.of(10, 0), LocalTime.of(11, 0), null, null)) }
        assertThrows<HrConflictException> { service.request(days(vac, d, d)) } // día completo choca con permiso por horas
        assertThrows<HrValidationException> { service.request(LeaveRequestCommand(perm.id, d, d.plusDays(1), LocalTime.of(8, 0), LocalTime.of(9, 0), null, null)) }
        assertThrows<HrValidationException> { service.request(days(med, d.plusDays(5), d.plusDays(6))) }
        assertThrows<HrValidationException> { service.request(days(vac, today.minusDays(40), today.minusDays(39))) }

        val ts = Instant.now()
        val doc = EmployeeDocument(UUID.randomUUID(), tenant, emp, DocumentCategory.MEDICAL, "Certificado", 1, false, owner, ts, ts)
        docs.docs[doc.id] = doc
        val m = service.request(days(med, d.plusDays(5), d.plusDays(6)).copy(documentId = doc.id))
        docs.docs[doc.id] = doc.copy(archived = true)
        assertThrows<HrValidationException> { service.request(days(med, d.plusDays(8), d.plusDays(8)).copy(documentId = doc.id)) }

        asUser(UUID.randomUUID(), HrRole.HR_MANAGER)
        service.approve(m.id, 0, null)
        assertThrows<HrValidationException> { service.cancel(m.id, 1, null) } // RR. HH. cancela con motivo
        assertEquals(LeaveStatus.CANCELLED, service.cancel(m.id, 1, "Reincorporación anticipada").status)
        asUser(UUID.randomUUID(), HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { service.createType(LeaveTypeCommand("Z", "Z", LeaveUnit.DAYS, CountMode.CALENDAR, true, false, false)) }
        assertEquals(3, service.employeeRequests(emp, null, null).size)
        assertThrows<HrForbiddenException> { service.cancel(p1.id, 0, "x") }
    }

    @Test
    fun `dias laborables segun jornada y feriados, e impacto en asistencia`() = runTest {
        setup()
        val work = service.createType(LeaveTypeCommand("CAL", "Calamidad doméstica", LeaveUnit.DAYS, CountMode.WORKING, true, false, false))
        val monday = today.plusDays(14).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        asUser(empUser)
        assertThrows<HrValidationException> { service.request(days(work, monday, monday.plusDays(6))) } // sin jornada asignada

        val ts = Instant.now()
        val s = WorkSchedule(UUID.randomUUID(), tenant, "OFI", "Oficina", ZoneId.of("America/Guayaquil"), 0,
            (1..5).map { ScheduleDay(DayOfWeek.of(it), LocalTime.of(8, 0), LocalTime.of(17, 0), 60) }, true, 0, ts, ts)
        att.schedules[s.id] = s
        att.assignments += EmployeeSchedule(UUID.randomUUID(), tenant, emp, s.id, LocalDate.of(2020, 1, 1), null, owner, ts)
        att.holidays += Holiday(UUID.randomUUID(), tenant, monday.plusDays(2), "Feriado", ts)
        val r = service.request(days(work, monday, monday.plusDays(6)))
        assertEquals(BigDecimal("4.00"), r.quantity) // L-V menos el feriado del miércoles

        asUser(bossUser)
        service.approve(r.id, 0, null)
        asOwner()
        val attendance = AttendanceService(access, file, att, leave, audit, DirectUnitOfWork)
        val report = attendance.daily(emp, monday, monday.plusDays(2))
        assertEquals(listOf(DayStatus.ON_LEAVE, DayStatus.ON_LEAVE, DayStatus.HOLIDAY), report.map { it.status })
        assertEquals(listOf("Calamidad doméstica"), report[0].leaves)
    }

    @Test
    fun `aislamiento por tenant y politica requerida`() = runTest {
        asUser(empUser)
        assertThrows<HrConflictException> { service.myBalance() } // sin política configurada
        val (vac, _) = setup()
        asUser(empUser)
        val r = service.request(days(vac, today.plusDays(5), today.plusDays(5)))
        principal.principal = AuthenticatedPrincipal(UUID.randomUUID(), UUID.randomUUID(), "OWNER")
        assertThrows<HrNotFoundException> { service.approve(r.id, 0, null) }
        assertThrows<HrNotFoundException> { service.balance(emp, null) }
        assertTrue(service.listTypes(true).isEmpty())
        assertTrue(service.pendingApprovals().isEmpty())
    }
}
