package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.offboarding.Separation
import org.stuvvion.stuverp.core.model.hr.offboarding.SeparationStatus
import org.stuvvion.stuverp.core.model.hr.org.Position
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.payroll.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.test.*

/** Los formatos esperados son los de la página de formatos batch del IESS (ksempm1320b). */
class IessBatchServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val file = InMemoryEmployeeFile()
    private val payroll = InMemoryPayroll()
    private val offboarding = InMemoryOffboarding()
    private val org = InMemoryOrgRepo()
    private val audit = InMemoryAudit()
    private val service = IessBatchService(HrAccessService(principal, InMemoryGrants(), audit, DirectUnitOfWork), file, payroll, offboarding, org, audit)
    private val march = YearMonth.of(2026, 3)
    private val ts = Instant.now()
    private val cmd = IessBatchCommand("1090075744001")

    private fun employee(doc: String, hired: LocalDate, idType: IdType = IdType.CEDULA, position: UUID? = null) =
        EmployeeRecord(UUID.randomUUID(), tenant, idType, doc, "Ana", "Paz", null, null, null, null, null, null, hired, EmployeeStatus.ACTIVE, position, null, null,
            BigDecimal("500"), 0, ts, ts).also { file.employees[it.id] = it }

    private fun salary(e: EmployeeRecord, amount: String, from: LocalDate) {
        file.assignments += EmployeeAssignment(UUID.randomUUID(), tenant, e.id, null, null, null, BigDecimal(amount), from, null, AssignmentReason.OTHER, null, owner, ts)
    }

    private fun run(status: RunStatus, vararg lines: Pair<EmployeeRecord, List<PayrollEntry>>) {
        val id = UUID.randomUUID(); val z = BigDecimal.ZERO
        payroll.runs[id] = PayrollRun(id, tenant, march.atDay(1), status, lines.size, z, z, z, owner, ts, owner, ts, 0, ts)
        lines.forEach { (e, entries) -> payroll.lines += PayrollLine(UUID.randomUUID(), tenant, id, e.id, BigDecimal(30), z, z, z, z, entries, emptyMap(), emptyList()) }
    }

    @Test
    fun `aviso de entrada con cargo en ASCII y omitidos explicados`() = runTest {
        val p = Position(UUID.randomUUID(), tenant, UUID.randomUUID(), "D", "Diseñador; Gráfico", null, null, null, null, 1, null, null, true, 0, ts, ts)
        org.positions[p.id] = p
        val a = employee("1001915212", LocalDate.of(2026, 3, 2), position = p.id)
        val b = employee("1710034065", LocalDate.of(2026, 3, 5), position = p.id)
        employee("0926687856", LocalDate.of(2026, 2, 1), position = p.id)
        val f = service.generate(IessMovement.ENT, march, cmd.copy(entry = IessEntryCodes("1", "R", "2", "06", "P"), sectorCodes = mapOf(a.id to "1608551004148")))
        val today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
        assertEquals("1090075744001;0001;2026;03;ENT;1001915212;20260302;$today;1;R;2;06;Disenador  Grafico;1608551004148;500.00;P\r\n", f.content)
        assertEquals("ENT_1090075744001_202603.txt", f.fileName)
        assertEquals(b.id, f.omitted.single().employeeId)
    }

    @Test
    fun `aviso de salida exige la causa del tipo de salida`() = runTest {
        val e = employee("1001915212", LocalDate.of(2020, 1, 1)); val type = UUID.randomUUID()
        val s = Separation(UUID.randomUUID(), tenant, e.id, type, SeparationStatus.CLOSED, march.atDay(1), march.atDay(31), null, owner, owner, ts, null, owner, ts, 0, ts, ts)
        offboarding.separations[s.id] = s
        assertEquals(1, service.generate(IessMovement.SAL, march, cmd).omitted.size)
        assertEquals("1090075744001;0001;2026;03;SAL;1001915212;20260331;A;00000000\r\n",
            service.generate(IessMovement.SAL, march, cmd.copy(exitCauses = mapOf(type to "A"))).content)
        assertThrows<HrValidationException> { service.generate(IessMovement.SAL, march, cmd.copy(exitCauses = mapOf(type to "A;1"))) }
    }

    @Test
    fun `nuevo sueldo solo cuando cambia en el mes`() = runTest {
        val changed = employee("1001915212", LocalDate.of(2020, 1, 1)); salary(changed, "400", LocalDate.of(2020, 1, 1)); salary(changed, "500", march.atDay(1))
        val same = employee("1710034065", LocalDate.of(2020, 1, 1)); salary(same, "500", LocalDate.of(2020, 1, 1)); salary(same, "500.00", march.atDay(1))
        val hired = employee("0926687856", march.atDay(3)); salary(hired, "500", march.atDay(3))
        assertEquals("1090075744001;0001;2026;03;MSU;1001915212;500.00\r\n", service.generate(IessMovement.MSU, march, cmd).content)
    }

    @Test
    fun `extras y fondos de reserva salen del rol aprobado`() = runTest {
        fun entry(code: String, amount: String, kind: EntryKind = EntryKind.EARNING) = PayrollEntry(code, kind, BigDecimal(amount))
        val a = employee("1001915212", LocalDate.of(2020, 1, 1))
        val b = employee("1710034065", LocalDate.of(2020, 1, 1))
        val passport = employee("AB123", LocalDate.of(2020, 1, 1), IdType.PASSPORT)
        run(RunStatus.APPROVED,
            a to listOf(entry("SALARY", "500.00"), entry("COMMISSION", "10.10"), entry("OVERTIME_SUPPLEMENTARY", "2.24"), entry("NON_SALARY_INCOME", "9"),
                entry("RESERVE_FUND", "42.68", EntryKind.PROVISION)),
            b to listOf(entry("SALARY", "500.00"), entry("RESERVE_FUND", "41.65")),
            passport to listOf(entry("SALARY", "500.00"), entry("BONUS", "5")))
        val ins = service.generate(IessMovement.INS, march, cmd.copy(extraCause = "X"))
        assertEquals("1090075744001;0001;2026;03;INS;1001915212;12.34;X\r\n", ins.content)
        assertEquals(passport.id, ins.omitted.single().employeeId)
        val pfm = service.generate(IessMovement.PFM, march, cmd)
        assertEquals("1090075744001;0001;2026;03;PFM;1001915212;512.34;2026-03 A 2026-03;01;G\r\n", pfm.content)
        assertEquals(b.id, pfm.omitted.single().employeeId)
        assertTrue(audit.events.any { it.action == "IESS_BATCH_GENERATED" })
    }

    @Test
    fun `rol sin aprobar, RUC invalido y falta de permiso`() = runTest {
        run(RunStatus.CALCULATED)
        assertThrows<HrConflictException> { service.generate(IessMovement.PFM, march, cmd) }
        assertThrows<HrValidationException> { service.generate(IessMovement.MSU, march, IessBatchCommand("123")) }
        principal.principal = AuthenticatedPrincipal(UUID.randomUUID(), tenant, "MEMBER")
        assertThrows<HrForbiddenException> { service.generate(IessMovement.MSU, march, cmd) }
    }
}
