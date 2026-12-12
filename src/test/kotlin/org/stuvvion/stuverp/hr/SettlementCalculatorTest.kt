package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.offboarding.*
import org.stuvvion.stuverp.core.model.hr.payroll.EntryKind
import org.stuvvion.stuverp.core.model.hr.payroll.PayrollEntry
import org.stuvvion.stuverp.core.service.hr.offboarding.SettlementCalculator
import org.stuvvion.stuverp.core.service.hr.offboarding.SettlementInput
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollCalc
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reglas de tipo y cifras de prueba cargadas como datos del test (no del motor). */
class SettlementCalculatorTest {
    private val tenant = UUID.randomUUID()

    private fun type(severance: String? = null, indemnity: Boolean = false, roundUp: Boolean = false, vacation: Boolean = true) =
        SeparationType(UUID.randomUUID(), tenant, "T", "T", false, vacation, severance?.let(::BigDecimal), indemnity,
            if (indemnity) 3 else null, if (indemnity) BigDecimal(3) else null, if (indemnity) BigDecimal.ONE else null,
            if (indemnity) BigDecimal(25) else null, roundUp, null, true, 0, Instant.EPOCH, Instant.EPOCH)

    private val finalMonth = PayrollCalc(BigDecimal("15.00"), BigDecimal("500.00"), BigDecimal("47.25"), BigDecimal("452.75"), BigDecimal("600"), listOf(
        PayrollEntry("SALARY", EntryKind.EARNING, BigDecimal("500.00"), BigDecimal("15.00")),
        PayrollEntry("IESS_PERSONAL", EntryKind.DEDUCTION, BigDecimal("47.25")),
        PayrollEntry("IESS_EMPLOYER", EntryKind.EMPLOYER, BigDecimal("55.75")),
        PayrollEntry("THIRTEENTH", EntryKind.PROVISION, BigDecimal("41.67")),
        PayrollEntry("FOURTEENTH", EntryKind.PROVISION, BigDecimal("19.58")),
        PayrollEntry("VACATION", EntryKind.PROVISION, BigDecimal("20.83")),
        PayrollEntry("INCOME_TAX", EntryKind.DEDUCTION, BigDecimal("0.00")),
    ), emptyList())

    @Test
    fun `despido con bonificacion por años e indemnizacion con fraccion de año completa`() {
        val loan = SeparationAdjustment(UUID.randomUUID(), tenant, UUID.randomUUID(), AdjustmentKind.DEDUCTION, BigDecimal("200.00"), "Saldo préstamo", tenant, Instant.EPOCH)
        val c = SettlementCalculator.calculate(SettlementInput(LocalDate.of(2020, 3, 1), LocalDate.of(2026, 3, 15), BigDecimal("1000"), BigDecimal(30),
            finalMonth, BigDecimal("300"), BigDecimal("100"), BigDecimal("20"), type(severance = "0.25", indemnity = true, roundUp = true), listOf(loan)))
        fun amount(code: String) = c.entries.single { it.code == code }.amount
        assertEquals(BigDecimal("500.00"), amount("FINAL_MONTH_SALARY"))
        assertEquals(BigDecimal("47.25"), amount("FINAL_MONTH_IESS_PERSONAL"))
        assertTrue(c.entries.none { it.code == "FINAL_MONTH_INCOME_TAX" || it.code.contains("EMPLOYER") || it.code.endsWith("VACATION") })
        assertEquals(BigDecimal("341.67"), amount("THIRTEENTH_PROPORTIONAL"))
        assertEquals(BigDecimal("119.58"), amount("FOURTEENTH_PROPORTIONAL"))
        assertEquals(BigDecimal("666.67"), amount("VACATION_UNUSED"))
        assertEquals(BigDecimal("6.0438"), c.serviceYears)
        assertEquals(BigDecimal("1510.95"), amount("SEVERANCE_BONUS"))
        assertEquals(7, c.indemnityYears)
        assertEquals(BigDecimal("7000.00"), amount("INDEMNITY"))
        assertEquals(BigDecimal("10138.87"), c.totalEarnings)
        assertEquals(BigDecimal("247.25"), c.totalDeductions)
        assertEquals(BigDecimal("9891.62"), c.net)
    }

    @Test
    fun `renuncia sin indemnizacion, mes final ya pagado y minimo de indemnizacion bajo el umbral`() {
        val renuncia = SettlementCalculator.calculate(SettlementInput(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 12, 31), BigDecimal("900"),
            BigDecimal(30), null, BigDecimal("75"), BigDecimal.ZERO, BigDecimal.ZERO, type(), emptyList()))
        assertEquals(listOf("THIRTEENTH_PROPORTIONAL"), renuncia.entries.map { it.code })
        assertEquals(BigDecimal("75.00"), renuncia.net)

        val despido = SettlementCalculator.calculate(SettlementInput(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 12, 31), BigDecimal("900"),
            BigDecimal(30), null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("10"), type(indemnity = true, vacation = false), emptyList()))
        assertEquals(2, despido.indemnityYears)
        assertEquals(BigDecimal("2700.00"), despido.entries.single { it.code == "INDEMNITY" }.amount) // mínimo 3 meses
        assertTrue(despido.entries.none { it.code == "VACATION_UNUSED" })
    }
}
