package org.stuvvion.stuverp.hr

import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollEngine
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollInput
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollCalc
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Valores de parámetros de prueba (datos del test, no del motor). */
class PayrollEngineTest {
    private val tenant = UUID.randomUUID()
    private val emp = UUID.randomUUID()
    private val params = mapOf(
        PayrollParam.SBU to "470", PayrollParam.MONTH_DAYS to "30", PayrollParam.MONTHLY_HOURS to "240",
        PayrollParam.IESS_PERSONAL_RATE to "0.0945", PayrollParam.IESS_EMPLOYER_RATE to "0.1115",
        PayrollParam.SUPPLEMENTARY_SURCHARGE to "0.5", PayrollParam.EXTRAORDINARY_SURCHARGE to "1.0",
        PayrollParam.THIRTEENTH_DIVISOR to "12", PayrollParam.FOURTEENTH_DIVISOR to "12",
        PayrollParam.RESERVE_FUND_RATE to "0.0833", PayrollParam.RESERVE_FUND_MIN_MONTHS to "12",
        PayrollParam.VACATION_PROVISION_DIVISOR to "24",
    ).mapValues { BigDecimal(it.value) }
    private val brackets = listOf(
        TaxBracket(UUID.randomUUID(), tenant, 2026, BigDecimal("0"), BigDecimal("12000"), BigDecimal.ZERO, BigDecimal.ZERO, emp, Instant.EPOCH),
        TaxBracket(UUID.randomUUID(), tenant, 2026, BigDecimal("12000"), null, BigDecimal.ZERO, BigDecimal("0.05"), emp, Instant.EPOCH),
    )
    private val period = YearMonth.of(2026, 3)

    private fun item(c: PayrollConcept, q: String? = null, a: String? = null) =
        PayrollItem(UUID.randomUUID(), tenant, emp, period.atDay(1), c, q?.let(::BigDecimal), a?.let(::BigDecimal), null, emp, Instant.EPOCH)

    private fun input(salary: String = "1000", hire: LocalDate = LocalDate.of(2020, 1, 1), unpaidDays: String = "0", unpaidHours: String = "0",
                      items: List<PayrollItem> = emptyList(), settings: EmployeePayrollSettings? = null, p: Map<PayrollParam, BigDecimal> = params,
                      b: List<TaxBracket> = brackets) =
        PayrollInput(period, BigDecimal(salary), hire, BigDecimal(unpaidDays), BigDecimal(unpaidHours), items, settings, p, b)

    private fun PayrollCalc.amount(code: String) = entries.single { it.code == code }.amount

    private fun settings(d13: Boolean, d14: Boolean, fr: Boolean, rebate: String = "0") =
        EmployeePayrollSettings(emp, tenant, d13, d14, fr, BigDecimal(rebate), 0, emp, Instant.EPOCH)

    @Test
    fun `mes completo con horas suplementarias, comision, anticipo, IESS, decimos, fondos de reserva e IR`() {
        val c = PayrollEngine.calculate(input(items = listOf(
            item(PayrollConcept.OVERTIME_SUPPLEMENTARY, q = "10"), item(PayrollConcept.COMMISSION, a = "100"), item(PayrollConcept.ADVANCE, a = "50"))))
        assertEquals(BigDecimal("1000.00"), c.amount("SALARY"))
        assertEquals(BigDecimal("62.50"), c.amount("OVERTIME_SUPPLEMENTARY"))
        assertEquals(BigDecimal("109.86"), c.amount("IESS_PERSONAL"))
        assertEquals(BigDecimal("129.62"), c.amount("IESS_EMPLOYER"))
        assertEquals(BigDecimal("96.88"), c.amount("THIRTEENTH"))
        assertEquals(EntryKind.PROVISION, c.entries.single { it.code == "THIRTEENTH" }.kind)
        assertEquals(BigDecimal("39.17"), c.amount("FOURTEENTH"))
        assertEquals(BigDecimal("96.84"), c.amount("RESERVE_FUND"))
        assertEquals(EntryKind.EARNING, c.entries.single { it.code == "RESERVE_FUND" }.kind)
        assertEquals(BigDecimal("48.44"), c.amount("VACATION"))
        assertEquals(BigDecimal("2.63"), c.amount("INCOME_TAX"))
        assertEquals(BigDecimal("1259.34"), c.gross)
        assertEquals(BigDecimal("162.49"), c.deductions)
        assertEquals(BigDecimal("1096.85"), c.net)
        assertEquals(BigDecimal("1573.45"), c.employerCost)
        assertTrue(c.warnings.isEmpty())
    }

    @Test
    fun `ingreso a mitad de mes, licencia sin sueldo, decimos mensualizados y rebaja de IR`() {
        val c = PayrollEngine.calculate(input(hire = LocalDate.of(2026, 3, 16), unpaidDays = "2", unpaidHours = "4",
            settings = settings(d13 = true, d14 = true, fr = true, rebate = "100000")))
        assertEquals(BigDecimal("13.00"), c.daysPaid) // 30 − 15 previos al ingreso − 2 sin sueldo
        assertEquals(BigDecimal("433.33"), c.amount("SALARY"))
        assertEquals(BigDecimal("-16.67"), c.amount("UNPAID_HOURS"))
        assertTrue(c.entries.none { it.code == "RESERVE_FUND" }) // menos de 12 meses
        assertEquals(EntryKind.EARNING, c.entries.single { it.code == "FOURTEENTH" }.kind)
        assertEquals(BigDecimal("16.97"), c.amount("FOURTEENTH")) // 470/12 × 13/30
        assertEquals(BigDecimal("0.00"), c.amount("INCOME_TAX"))
    }

    @Test
    fun `fondos de reserva proporcionales en el mes del aniversario y NON_SALARY fuera de la base`() {
        val c = PayrollEngine.calculate(input(hire = LocalDate.of(2025, 3, 11), items = listOf(item(PayrollConcept.NON_SALARY_INCOME, a = "200"))))
        assertEquals(BigDecimal("55.53"), c.amount("RESERVE_FUND")) // 1000 × 0.0833 × 20/30
        assertEquals(BigDecimal("94.50"), c.amount("IESS_PERSONAL")) // el ingreso no salarial no aporta
        assertEquals(BigDecimal("1255.53"), c.gross)
    }

    @Test
    fun `sin parametros o sin tabla de IR falla cerrado y neto negativo se advierte`() {
        val e = assertThrows<HrConflictException> { PayrollEngine.calculate(input(p = params - PayrollParam.SBU)) }
        assertTrue(e.message!!.contains("SBU"))
        assertThrows<HrConflictException> { PayrollEngine.calculate(input(b = emptyList())) }
        val c = PayrollEngine.calculate(input(items = listOf(item(PayrollConcept.LOAN_INSTALLMENT, a = "5000"))))
        assertTrue(c.net.signum() < 0)
        assertTrue(c.warnings.isNotEmpty())
    }
}
