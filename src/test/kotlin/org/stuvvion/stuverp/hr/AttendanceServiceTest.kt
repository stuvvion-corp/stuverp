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
import org.stuvvion.stuverp.core.model.hr.attendance.*
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService
import org.stuvvion.stuverp.core.service.hr.attendance.DevicePunch
import org.stuvvion.stuverp.core.service.hr.attendance.ScheduleCommand
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.test.*

class AttendanceServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val repo = InMemoryAttendance()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val service = AttendanceService(access, file, repo, InMemoryLeave(file), audit, DirectUnitOfWork)
    private val employee = UUID.randomUUID()
    private val employeeUser = UUID.randomUUID()

    init {
        val ts = Instant.now()
        file.employees[employee] = EmployeeRecord(employee, tenant, IdType.CEDULA, "1710034065", "Ana", "Paz", null, null, null, null,
            null, null, LocalDate.of(2026, 1, 5), EmployeeStatus.ACTIVE, null, null, null, BigDecimal("900.00"), 0, ts, ts)
    }

    private fun actAs(role: HrRole?, user: UUID = UUID.randomUUID()) {
        role?.let { grants.grants += HrRoleGrant(tenant, user, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
    }

    private fun office(code: String = "OFI") = ScheduleCommand(code, "Oficina", "America/Guayaquil", 5,
        (1..5).map { ScheduleDay(DayOfWeek.of(it), LocalTime.of(8, 0), LocalTime.of(17, 0), 60) })

    @Test
    fun `jornada valida, codigo unico y bloqueo optimista`() = runTest {
        val s = service.createSchedule(office(" ofi "))
        assertEquals("OFI", s.code)
        assertThrows<HrConflictException> { service.createSchedule(office()) }
        assertThrows<HrValidationException> { service.createSchedule(office("X").copy(timeZone = "Marte/Base")) }
        assertThrows<HrValidationException> { service.createSchedule(office("Y").copy(days = emptyList())) }
        assertThrows<HrValidationException> {
            service.createSchedule(office("Z").copy(days = listOf(ScheduleDay(DayOfWeek.MONDAY, LocalTime.of(8, 0), LocalTime.of(9, 0), 60))))
        }
        val u = service.updateSchedule(s.id, 0, office().copy(toleranceMinutes = 10))
        assertEquals(1, u.version)
        assertThrows<HrConflictException> { service.updateSchedule(s.id, 0, office()) }
        assertEquals(listOf("SCHEDULE_CREATED", "SCHEDULE_UPDATED"), audit.events.map { it.action })
    }

    @Test
    fun `asignacion cierra la vigencia anterior y bloquea desactivar jornada en uso`() = runTest {
        val a = service.createSchedule(office("A"))
        val b = service.createSchedule(office("B"))
        service.assignSchedule(employee, a.id, LocalDate.of(2026, 1, 5))
        assertThrows<HrValidationException> { service.assignSchedule(employee, b.id, LocalDate.of(2026, 1, 5)) }
        service.assignSchedule(employee, b.id, LocalDate.of(2026, 6, 1))
        val hist = service.employeeSchedules(employee)
        assertEquals(LocalDate.of(2026, 5, 31), hist.single { it.scheduleId == a.id }.effectiveTo)
        assertNull(hist.single { it.scheduleId == b.id }.effectiveTo)
        assertThrows<HrConflictException> { service.setScheduleActive(b.id, 0, false) }
        assertFalse(service.setScheduleActive(a.id, 0, false).active)
        assertThrows<HrValidationException> { service.assignSchedule(employee, a.id, LocalDate.of(2026, 9, 1)) }
    }

    @Test
    fun `autoservicio requiere usuario vinculado y valida la secuencia`() = runTest {
        actAs(null, employeeUser)
        assertThrows<HrForbiddenException> { service.selfPunch(PunchType.IN, null, null, null) }
        principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER")
        service.linkUser(employee, employeeUser)
        val other = UUID.randomUUID()
        file.employees[other] = file.employees[employee]!!.copy(id = other, idNumber = "0926687856")
        assertThrows<HrConflictException> { service.linkUser(other, employeeUser) }

        actAs(null, employeeUser) // sin rol de RR. HH.: solo autoservicio
        assertThrows<HrConflictException> { service.selfPunch(PunchType.OUT, null, null, null) }
        val p = service.selfPunch(PunchType.IN, -0.18, -78.47, "10.0.0.1")
        assertEquals(PunchSource.SELF, p.source)
        assertTrue(Duration.between(p.at, Instant.now()).abs().seconds < 5) // hora del servidor
        assertThrows<HrConflictException> { service.selfPunch(PunchType.OUT, null, null, null) } // rebote < 60 s
        assertThrows<HrValidationException> { service.selfPunch(PunchType.OUT, -0.18, null, null) }
        repo.punches[0] = p.copy(at = p.at.minus(Duration.ofHours(8)))
        assertThrows<HrConflictException> { service.selfPunch(PunchType.IN, null, null, null) }
        assertEquals(PunchType.OUT, service.selfPunch(PunchType.OUT, null, null, null).type)
        assertThrows<HrForbiddenException> { service.punches(employee, LocalDate.now(), LocalDate.now()) }
        assertEquals(2, service.myDaily(LocalDate.now().minusDays(1), LocalDate.now()).size)
    }

    @Test
    fun `marcacion manual exige motivo, no futura y se audita`() = runTest {
        val now = Instant.now()
        assertThrows<HrValidationException> { service.manualPunch(employee, now.minusSeconds(3600), PunchType.IN, " ") }
        assertThrows<HrValidationException> { service.manualPunch(employee, now.plusSeconds(3600), PunchType.IN, "olvido") }
        assertThrows<HrValidationException> { service.manualPunch(employee, now.minus(Duration.ofDays(120)), PunchType.IN, "olvido") }
        val p = service.manualPunch(employee, now.minusSeconds(3600), PunchType.IN, "Olvidó marcar")
        assertEquals(PunchSource.MANUAL, p.source)
        assertEquals("PUNCH_MANUAL", audit.events.last().action)
        actAs(HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { service.manualPunch(employee, now.minusSeconds(60), PunchType.OUT, "x") }
    }

    @Test
    fun `importacion de dispositivo idempotente y anulacion auditada`() = runTest {
        val t = Instant.now().minus(Duration.ofHours(3))
        val batch = listOf(
            DevicePunch(employee, t, PunchType.IN, "dev-1"),
            DevicePunch(employee, t.plusSeconds(7200), PunchType.OUT, "dev-2"),
            DevicePunch(UUID.randomUUID(), t, PunchType.IN, "dev-3"),
            DevicePunch(employee, Instant.now().plusSeconds(600), PunchType.IN, "dev-4"),
        )
        val r1 = service.importDevicePunches(batch)
        assertEquals(2, r1.created); assertEquals(0, r1.duplicates); assertEquals(2, r1.rejected.size)
        val r2 = service.importDevicePunches(batch.take(2))
        assertEquals(0, r2.created); assertEquals(2, r2.duplicates)
        assertEquals(2, repo.punches.size)
        assertThrows<HrValidationException> { service.importDevicePunches(emptyList()) }

        val id = repo.punches.first().id
        assertThrows<HrValidationException> { service.voidPunch(id, "") }
        service.voidPunch(id, "Error del reloj")
        assertTrue(repo.punches.first().voided)
        assertThrows<HrConflictException> { service.voidPunch(id, "otra vez") }
        assertEquals("PUNCH_VOIDED", audit.events.last().action)
    }

    @Test
    fun `aislamiento por tenant, feriados y rango de reportes`() = runTest {
        val h = service.addHoliday(LocalDate.of(2026, 12, 25), "Navidad")
        assertThrows<HrConflictException> { service.addHoliday(LocalDate.of(2026, 12, 25), "Dup") }
        assertThrows<HrValidationException> { service.daily(employee, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 1)) }
        val days = service.daily(employee, LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 25))
        assertEquals(DayStatus.HOLIDAY, days[1].status)

        principal.principal = AuthenticatedPrincipal(UUID.randomUUID(), UUID.randomUUID(), "OWNER")
        assertThrows<HrNotFoundException> { service.daily(employee, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)) }
        assertThrows<HrNotFoundException> { service.manualPunch(employee, Instant.now().minusSeconds(60), PunchType.IN, "x") }
        assertTrue(service.holidays(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)).isEmpty())
        assertThrows<HrNotFoundException> { service.removeHoliday(h.id) }
    }
}
