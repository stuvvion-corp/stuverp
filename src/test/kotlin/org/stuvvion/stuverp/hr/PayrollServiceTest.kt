package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.payroll.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlin.test.*

class PayrollServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val leave = InMemoryLeave(file)
    private val repo = InMemoryPayroll()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val service = PayrollService(access, file, repo, leave, audit, DirectUnitOfWork)
    private val period = YearMonth.now(ZoneId.of("America/Guayaquil")).minusMonths(1)
    private val emp = UUID.randomUUID()
    private val empUser = UUID.randomUUID()

    init {
        val ts = Instant.now()
        val base = EmployeeRecord(emp, tenant, IdType.CEDULA, "1710034065", "Ana", "Paz", null, null, null, null, null, null,
            LocalDate.of(2020, 1, 1), EmployeeStatus.ACTIVE, null, null, null, BigDecimal("1000"), 0, ts, ts)
        file.employees[emp] = base
        file.employees[UUID.randomUUID()] = base.copy(id = UUID.randomUUID(), idNumber = "0926687856", status = EmployeeStatus.TERMINATED)
        file.users[emp] = empUser
    }

    private fun asUser(role: HrRole?, user: UUID = UUID.randomUUID()): UUID {
        role?.let { grants.grants += HrRoleGrant(tenant, user, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        return user
    }

    private suspend fun configure() {
        mapOf(
            PayrollParam.SBU to "470", PayrollParam.MONTH_DAYS to "30", PayrollParam.MONTHLY_HOURS to "240",
            PayrollParam.IESS_PERSONAL_RATE to "0.0945", PayrollParam.IESS_EMPLOYER_RATE to "0.1115",
            PayrollParam.SUPPLEMENTARY_SURCHARGE to "0.5", PayrollParam.EXTRAORDINARY_SURCHARGE to "1",
            PayrollParam.THIRTEENTH_DIVISOR to "12", PayrollParam.FOURTEENTH_DIVISOR to "12",
            PayrollParam.RESERVE_FUND_RATE to "0.0833", PayrollParam.RESERVE_FUND_MIN_MONTHS to "12",
            PayrollParam.VACATION_PROVISION_DIVISOR to "24",
        ).forEach { (k, v) -> service.addParameter(k, LocalDate.of(2000, 1, 1), BigDecimal(v), "test") }
        service.setTaxTable(period.year, listOf(
            TaxBracketCommand(BigDecimal.ZERO, BigDecimal("12000"), BigDecimal.ZERO, BigDecimal.ZERO),
            TaxBracketCommand(BigDecimal("12000"), null, BigDecimal.ZERO, BigDecimal("0.05")),
        ))
    }

    @Test
    fun `validacion de parametros y tabla de IR`() = runTest {
        assertThrows<HrValidationException> { service.addParameter(PayrollParam.SBU, LocalDate.of(2026, 1, 15), BigDecimal("470"), null) }
        assertThrows<HrValidationException> { service.addParameter(PayrollParam.IESS_PERSONAL_RATE, LocalDate.of(2026, 1, 1), BigDecimal("9.45"), null) }
        assertThrows<HrValidationException> { service.addParameter(PayrollParam.MONTH_DAYS, LocalDate.of(2026, 1, 1), BigDecimal.ZERO, null) }
        service.addParameter(PayrollParam.SBU, LocalDate.of(2025, 1, 1), BigDecimal("470"), null)
        service.addParameter(PayrollParam.SBU, LocalDate.of(2026, 1, 1), BigDecimal("482"), null)
        assertThrows<HrConflictException> { service.addParameter(PayrollParam.SBU, LocalDate.of(2026, 1, 1), BigDecimal("1"), null) }
        assertEquals(BigDecimal("470"), service.effectiveParameters(YearMonth.of(2025, 12))[PayrollParam.SBU])
        assertEquals(BigDecimal("482"), service.effectiveParameters(YearMonth.of(2026, 2))[PayrollParam.SBU])
        assertThrows<HrValidationException> { // no empieza en 0
            service.setTaxTable(2026, listOf(TaxBracketCommand(BigDecimal("1"), null, BigDecimal.ZERO, BigDecimal.ZERO)))
        }
        assertThrows<HrValidationException> { // no contigua
            service.setTaxTable(2026, listOf(TaxBracketCommand(BigDecimal.ZERO, BigDecimal("10"), BigDecimal.ZERO, BigDecimal.ZERO),
                TaxBracketCommand(BigDecimal("11"), null, BigDecimal.ZERO, BigDecimal("0.1"))))
        }
        assertThrows<HrValidationException> { // último tramo cerrado
            service.setTaxTable(2026, listOf(TaxBracketCommand(BigDecimal.ZERO, BigDecimal("10"), BigDecimal.ZERO, BigDecimal.ZERO)))
        }
        assertThrows<HrConflictException> { service.calculate(period) } // faltan parámetros
    }

    @Test
    fun `calculo, segregacion en la aprobacion, inmutabilidad y rol de pagos`() = runTest {
        configure()
        service.addItem(emp, period, PayrollItemCommand(PayrollConcept.COMMISSION, null, BigDecimal("100"), "Ventas"))
        assertThrows<HrValidationException> { service.addItem(emp, period, PayrollItemCommand(PayrollConcept.OVERTIME_SUPPLEMENTARY, null, BigDecimal("10"), null)) }
        assertThrows<HrValidationException> { service.addItem(emp, period, PayrollItemCommand(PayrollConcept.BONUS, BigDecimal("2"), null, null)) }

        val calculator = asUser(HrRole.HR_MANAGER)
        val run = service.calculate(period)
        assertEquals(RunStatus.CALCULATED, run.status)
        assertEquals(1, run.employees) // el desvinculado no entra
        val line = service.lines(run.id).single()
        assertEquals(BigDecimal("1100.00"), line.gross.subtract(line.entries.single { it.code == "RESERVE_FUND" }.amount))
        assertEquals("470", line.parameters["SBU"])
        assertThrows<HrForbiddenException> { service.approve(run.id, run.version) } // HR_MANAGER no aprueba

        grants.grants += HrRoleGrant(tenant, calculator, HrRole.HR_ADMIN, owner, Instant.now())
        assertThrows<HrForbiddenException> { service.approve(run.id, run.version) } // quien calculó no aprueba

        asUser(HrRole.HR_ADMIN)
        assertThrows<HrConflictException> { service.approve(run.id, run.version - 1) }
        val approved = service.approve(run.id, run.version)
        assertEquals(RunStatus.APPROVED, approved.status)
        assertThrows<HrConflictException> { service.calculate(period) }
        assertThrows<HrConflictException> { service.addItem(emp, period, PayrollItemCommand(PayrollConcept.BONUS, null, BigDecimal("1"), null)) }
        assertThrows<HrConflictException> { service.removeItem(repo.items.keys.first()) }
        assertThrows<HrConflictException> { service.addParameter(PayrollParam.SBU, period.atDay(1), BigDecimal("500"), null) }

        principal.principal = AuthenticatedPrincipal(empUser, tenant, "MEMBER")
        val slips = service.myPayslips()
        assertEquals(line.net, slips.single().line.net)
        assertThrows<HrForbiddenException> { service.lines(run.id) }
        asUser(HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { service.runs(period.year) }
        assertTrue(audit.events.map { it.action }.containsAll(listOf("PAYROLL_CALCULATED", "PAYROLL_APPROVED", "PAYROLL_ITEM_ADDED")))
    }

    @Test
    fun `licencia aprobada no remunerada descuenta dias y configuracion con bloqueo optimista`() = runTest {
        configure()
        val ts = Instant.now()
        val type = LeaveType(UUID.randomUUID(), tenant, "LSS", "Licencia sin sueldo", LeaveUnit.DAYS, CountMode.CALENDAR, false, false, false, true, 0, ts, ts)
        leave.types[type.id] = type
        val start = period.atDay(10)
        leave.requests[UUID.randomUUID()] = LeaveRequest(UUID.randomUUID(), tenant, emp, type.id, start, start.plusDays(2), null, null,
            BigDecimal("3"), LeaveUnit.DAYS, false, LeaveStatus.APPROVED, null, null, owner, owner, ts, null, 1, ts, ts)
        val s = service.updateSettings(emp, null, PayrollSettingsCommand(true, true, false, BigDecimal.ZERO))
        assertThrows<HrConflictException> { service.updateSettings(emp, null, PayrollSettingsCommand(true, true, false, BigDecimal.ZERO)) }
        service.updateSettings(emp, s.version, PayrollSettingsCommand(true, true, false, BigDecimal("50")))
        val run = service.calculate(period)
        val line = service.lines(run.id).single()
        assertEquals(BigDecimal("27.00"), line.daysPaid)
        assertEquals(EntryKind.EARNING, line.entries.single { it.code == "THIRTEENTH" }.kind)
        assertEquals(EntryKind.PROVISION, line.entries.single { it.code == "RESERVE_FUND" }.kind)
        // Recalcular reemplaza las líneas (no duplica).
        service.calculate(period)
        assertEquals(1, repo.lines.size)
        // Otro tenant no ve el rol.
        principal.principal = AuthenticatedPrincipal(UUID.randomUUID(), UUID.randomUUID(), "OWNER")
        assertTrue(service.runs(period.year).isEmpty())
    }
}
