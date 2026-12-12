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
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.model.hr.offboarding.*
import org.stuvvion.stuverp.core.model.hr.payroll.PayrollParam
import org.stuvvion.stuverp.core.model.hr.payroll.PayrollParameter
import org.stuvvion.stuverp.core.model.hr.payroll.TaxBracket
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.leave.LeaveService
import org.stuvvion.stuverp.core.service.hr.offboarding.OffboardingService
import org.stuvvion.stuverp.core.service.hr.offboarding.SeparationTypeCommand
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.*

class OffboardingServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val leave = InMemoryLeave(file)
    private val att = InMemoryAttendance()
    private val payroll = InMemoryPayroll()
    private val repo = InMemoryOffboarding()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val leaveService = LeaveService(access, file, leave, att, InMemoryDocuments(), audit, DirectUnitOfWork)
    private val service = OffboardingService(access, file, repo, payroll, leave, leaveService, att, audit, DirectUnitOfWork)
    private val today = LocalDate.now(ZoneId.of("America/Guayaquil"))
    private val emp = UUID.randomUUID()
    private val empUser = UUID.randomUUID()

    init {
        val ts = Instant.now()
        file.employees[emp] = EmployeeRecord(emp, tenant, IdType.CEDULA, "1710034065", "Ana", "Paz", null, null, null, null, null, null,
            LocalDate.of(2020, 1, 1), EmployeeStatus.ACTIVE, null, null, null, BigDecimal("1000"), 0, ts, ts)
        file.users[emp] = empUser
        mapOf(PayrollParam.SBU to "470", PayrollParam.MONTH_DAYS to "30", PayrollParam.MONTHLY_HOURS to "240",
            PayrollParam.IESS_PERSONAL_RATE to "0.0945", PayrollParam.IESS_EMPLOYER_RATE to "0.1115", PayrollParam.SUPPLEMENTARY_SURCHARGE to "0.5",
            PayrollParam.EXTRAORDINARY_SURCHARGE to "1", PayrollParam.THIRTEENTH_DIVISOR to "12", PayrollParam.FOURTEENTH_DIVISOR to "12",
            PayrollParam.RESERVE_FUND_RATE to "0.0833", PayrollParam.RESERVE_FUND_MIN_MONTHS to "12", PayrollParam.VACATION_PROVISION_DIVISOR to "24",
            PayrollParam.THIRTEENTH_CYCLE_START_MONTH to "12", PayrollParam.FOURTEENTH_CYCLE_START_MONTH to "8",
        ).forEach { (k, v) -> payroll.params += PayrollParameter(UUID.randomUUID(), tenant, k, LocalDate.of(2000, 1, 1), BigDecimal(v), null, owner, ts) }
        payroll.brackets += TaxBracket(UUID.randomUUID(), tenant, today.year, BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO, owner, ts)
        leave.policies += VacationPolicy(UUID.randomUUID(), tenant, LocalDate.of(2000, 1, 1), 15, 5, 1, 15, null, owner, ts)
    }

    private fun asUser(role: HrRole?, user: UUID = UUID.randomUUID()): UUID {
        role?.let { grants.grants += HrRoleGrant(tenant, user, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        return user
    }

    private fun typeCmd(code: String, self: Boolean, indemnity: Boolean) = SeparationTypeCommand(code, code, self, true,
        if (indemnity) BigDecimal("0.25") else null, indemnity, if (indemnity) 3 else null, if (indemnity) BigDecimal(3) else null,
        if (indemnity) BigDecimal.ONE else null, if (indemnity) BigDecimal(25) else null, true, "test")

    @Test
    fun `renuncia en autoservicio hasta el cierre del expediente`() = runTest {
        val resign = service.createType(typeCmd("RENUNCIA", self = true, indemnity = false))
        val fire = service.createType(typeCmd("DESPIDO", self = false, indemnity = true))
        assertThrows<HrValidationException> { service.createType(typeCmd("X", false, false).copy(indemnityEnabled = true)) }
        val ts = Instant.now()
        val vac = LeaveType(UUID.randomUUID(), tenant, "VAC", "Vacaciones", LeaveUnit.DAYS, CountMode.CALENDAR, true, true, false, true, 0, ts, ts)
        leave.types[vac.id] = vac
        val future = LeaveRequest(UUID.randomUUID(), tenant, emp, vac.id, today.plusDays(10), today.plusDays(12), null, null, BigDecimal("3"),
            LeaveUnit.DAYS, true, LeaveStatus.APPROVED, null, null, owner, owner, ts, null, 1, ts, ts)
        leave.requests[future.id] = future

        asUser(null, empUser)
        assertEquals(listOf("RENUNCIA"), service.listTypes(false).map { it.code })
        assertThrows<HrForbiddenException> { service.resign(fire.id, today, null) }
        val s = service.resign(resign.id, today, "Nuevo empleo")
        assertThrows<HrConflictException> { service.resign(resign.id, today, null) }
        assertThrows<HrForbiddenException> { service.approve(s.id, 0, null) }

        val admin1 = asUser(HrRole.HR_ADMIN)
        val approved = service.approve(s.id, 0, null)
        assertEquals(4, service.tasks(s.id).size)
        service.addAdjustment(s.id, AdjustmentKind.DEDUCTION, BigDecimal("100"), "Saldo de anticipo")
        val st = service.calculateSettlement(s.id)
        assertEquals(SettlementStatus.CALCULATED, st.status)
        assertTrue(st.entries.any { it.code == "FINAL_MONTH_SALARY" })
        assertTrue(st.entries.single { it.code == "VACATION_UNUSED" }.amount.signum() > 0)
        assertEquals("1000", st.inputs["lastSalary"])
        assertTrue(st.entries.none { it.code == "INDEMNITY" })
        assertThrows<HrForbiddenException> { service.approveSettlement(s.id, st.version) } // mismo que calculó

        asUser(HrRole.HR_MANAGER)
        assertThrows<HrForbiddenException> { service.approveSettlement(s.id, st.version) }
        asUser(HrRole.HR_ADMIN)
        assertThrows<HrConflictException> { service.close(s.id, approved.version) } // liquidación sin aprobar
        service.approveSettlement(s.id, st.version)
        assertThrows<HrConflictException> { service.calculateSettlement(s.id) }
        assertThrows<HrConflictException> { service.addAdjustment(s.id, AdjustmentKind.EARNING, BigDecimal.ONE, "x") }
        assertThrows<HrConflictException> { service.close(s.id, approved.version) } // checklist incompleto
        service.tasks(s.id).forEach { service.completeTask(s.id, it.id, it.version, if (it.kind == TaskKind.EXIT_INTERVIEW) "confidencial" else null) }
        assertTrue(audit.events.none { e -> e.after?.values?.any { it == "confidencial" } == true })
        val closed = service.close(s.id, approved.version)
        assertEquals(SeparationStatus.CLOSED, closed.status)
        assertEquals(EmployeeStatus.TERMINATED, file.employees[emp]!!.status)
        assertNull(file.users[emp])
        assertEquals(LeaveStatus.CANCELLED, leave.requests[future.id]!!.status)
        val month = service.turnover(today.year).last()
        assertEquals(1, month.separations)
        assertEquals(mapOf("RENUNCIA" to 1), month.byType)
        assertTrue(audit.events.any { it.action == "EMPLOYEE_SEPARATED" && it.actorId != admin1 })
    }

    @Test
    fun `segregacion, rechazo, cancelacion y aislamiento`() = runTest {
        val fire = service.createType(typeCmd("DESPIDO", self = false, indemnity = true))
        val hr = asUser(HrRole.HR_ADMIN)
        assertThrows<HrValidationException> { service.requestFor(emp, fire.id, today, today.minusDays(1), null) }
        val s = service.requestFor(emp, fire.id, today, today.plusDays(30), "Reestructuración")
        assertThrows<HrForbiddenException> { service.approve(s.id, 0, null) } // quien registró no aprueba
        asUser(HrRole.HR_ADMIN)
        assertThrows<HrValidationException> { service.reject(s.id, 0, " ") }
        val rejected = service.reject(s.id, 0, "Falta sustento")
        assertEquals(SeparationStatus.REJECTED, rejected.status)

        principal.principal = AuthenticatedPrincipal(hr, tenant, "MEMBER")
        val s2 = service.requestFor(emp, fire.id, today, today.plusDays(30), null)
        assertThrows<HrValidationException> { service.cancel(s2.id, 0, null) }
        assertEquals(SeparationStatus.CANCELLED, service.cancel(s2.id, 0, "Acuerdo con el colaborador").status)

        principal.principal = AuthenticatedPrincipal(UUID.randomUUID(), UUID.randomUUID(), "OWNER")
        assertThrows<HrNotFoundException> { service.get(s2.id) }
        assertTrue(service.list(null).isEmpty())
        asUser(HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { service.list(null) }
    }
}
