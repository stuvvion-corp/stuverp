package org.stuvvion.stuverp.core.service.hr.payroll

import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.payroll.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/** Entrada del cálculo de un colaborador en un período. */
data class PayrollInput(
    val period: YearMonth,
    val baseSalary: BigDecimal,
    val hireDate: LocalDate,
    /** Días no remunerados (licencias sin sueldo) dentro del período. */
    val unpaidDays: BigDecimal,
    /** Horas de permisos no remunerados dentro del período. */
    val unpaidHours: BigDecimal,
    val items: List<PayrollItem>,
    val settings: EmployeePayrollSettings?,
    val params: Map<PayrollParam, BigDecimal>,
    val brackets: List<TaxBracket>,
)

data class PayrollCalc(
    val daysPaid: BigDecimal,
    val gross: BigDecimal,
    val deductions: BigDecimal,
    val net: BigDecimal,
    val employerCost: BigDecimal,
    val entries: List<PayrollEntry>,
    val warnings: List<String>,
)

/**
 * Cálculo puro y determinista del rol mensual (Ecuador). Todas las tasas, divisores y montos legales vienen de [PayrollInput.params]
 * y de la tabla de IR del año; el motor no contiene cifras legales. Redondeo a 2 decimales HALF_UP por concepto.
 *
 * - Sueldo prorrateado por días (mes comercial), descontando días previos al ingreso y licencias no remuneradas.
 * - Horas suplementarias/extraordinarias: valor hora × (1 + recargo) × horas.
 * - IESS personal/patronal sobre la base de aportación.
 * - Décimo tercero (base/divisor) y décimo cuarto (SBU/divisor prorrateado): mensualizados o provisionados según el colaborador.
 * - Fondos de reserva desde que se cumplen los meses mínimos de servicio (prorrateado en el mes del aniversario).
 * - IR: proyección anual de (base − aporte personal) × 12 con la tabla del año, menos rebaja anual declarada, / 12.
 */
object PayrollEngine {

    private val ZERO = BigDecimal.ZERO.setScale(2)
    private val TWELVE = BigDecimal(12)

    fun missingParams(params: Map<PayrollParam, BigDecimal>) = PayrollParam.entries.filter { it.requiredForPayroll && it !in params }

    fun calculate(i: PayrollInput): PayrollCalc {
        val missing = missingParams(i.params)
        if (missing.isNotEmpty()) throw HrConflictException("Faltan parámetros de nómina vigentes: ${missing.joinToString()}")
        val p = i.params
        val entries = mutableListOf<PayrollEntry>()
        val warnings = mutableListOf<String>()
        val monthDays = p.getValue(PayrollParam.MONTH_DAYS)
        val periodStart = i.period.atDay(1)
        val periodEnd = i.period.atEndOfMonth()

        // Días remunerados.
        val beforeHire = if (i.hireDate.isAfter(periodStart)) BigDecimal(minOf(i.hireDate.dayOfMonth - 1, monthDays.toInt())) else BigDecimal.ZERO
        val daysPaid = (monthDays - beforeHire - i.unpaidDays).max(BigDecimal.ZERO).min(monthDays).setScale(2)
        val salary = money(i.baseSalary * daysPaid / monthDays)
        entries += PayrollEntry("SALARY", EntryKind.EARNING, salary, daysPaid)

        val hourly = i.baseSalary.divide(p.getValue(PayrollParam.MONTHLY_HOURS), 6, RoundingMode.HALF_UP)
        val unpaidHoursAmount = money(hourly * i.unpaidHours)
        if (unpaidHoursAmount.signum() > 0) entries += PayrollEntry("UNPAID_HOURS", EntryKind.EARNING, unpaidHoursAmount.negate(), i.unpaidHours)

        var iessBase = salary - unpaidHoursAmount
        var otherEarnings = ZERO
        var otherDeductions = ZERO
        i.items.groupBy { it.concept }.toSortedMap().forEach { (concept, list) ->
            when {
                concept.hours -> {
                    val hours = list.sumOf { it.quantity!! }
                    val surcharge = p.getValue(if (concept == PayrollConcept.OVERTIME_SUPPLEMENTARY) PayrollParam.SUPPLEMENTARY_SURCHARGE else PayrollParam.EXTRAORDINARY_SURCHARGE)
                    val amount = money(hourly * (BigDecimal.ONE + surcharge) * hours)
                    entries += PayrollEntry(concept.name, EntryKind.EARNING, amount, hours)
                    iessBase += amount
                }
                concept.kind == ItemKind.EARNING -> {
                    val amount = money(list.sumOf { it.amount!! })
                    entries += PayrollEntry(concept.name, EntryKind.EARNING, amount)
                    if (concept.iessBase) iessBase += amount else otherEarnings += amount
                }
                else -> {
                    val amount = money(list.sumOf { it.amount!! })
                    entries += PayrollEntry(concept.name, EntryKind.DEDUCTION, amount)
                    otherDeductions += amount
                }
            }
        }
        iessBase = iessBase.max(ZERO)

        val iessPersonal = money(iessBase * p.getValue(PayrollParam.IESS_PERSONAL_RATE))
        val iessEmployer = money(iessBase * p.getValue(PayrollParam.IESS_EMPLOYER_RATE))
        entries += PayrollEntry("IESS_PERSONAL", EntryKind.DEDUCTION, iessPersonal)
        entries += PayrollEntry("IESS_EMPLOYER", EntryKind.EMPLOYER, iessEmployer)

        val settings = i.settings
        val thirteenth = money(iessBase.divide(p.getValue(PayrollParam.THIRTEENTH_DIVISOR), 6, RoundingMode.HALF_UP))
        val fourteenth = money(p.getValue(PayrollParam.SBU).divide(p.getValue(PayrollParam.FOURTEENTH_DIVISOR), 6, RoundingMode.HALF_UP) * daysPaid / monthDays)
        val reserve = money(iessBase * p.getValue(PayrollParam.RESERVE_FUND_RATE) * reserveFraction(i.hireDate, periodStart, periodEnd, p))
        val vacation = money(iessBase.divide(p.getValue(PayrollParam.VACATION_PROVISION_DIVISOR), 6, RoundingMode.HALF_UP))

        var monthlyBenefits = ZERO
        var provisions = ZERO
        fun benefit(code: String, amount: BigDecimal, monthly: Boolean) {
            if (amount.signum() == 0) return
            if (monthly) { entries += PayrollEntry(code, EntryKind.EARNING, amount); monthlyBenefits += amount }
            else { entries += PayrollEntry(code, EntryKind.PROVISION, amount); provisions += amount }
        }
        benefit("THIRTEENTH", thirteenth, settings?.thirteenthMonthly ?: false)
        benefit("FOURTEENTH", fourteenth, settings?.fourteenthMonthly ?: false)
        benefit("RESERVE_FUND", reserve, settings?.reserveFundMonthly ?: true)
        entries += PayrollEntry("VACATION", EntryKind.PROVISION, vacation)
        provisions += vacation

        val incomeTax = incomeTax(iessBase - iessPersonal, settings?.annualTaxRebate ?: BigDecimal.ZERO, i.brackets, i.period.year)
        entries += PayrollEntry("INCOME_TAX", EntryKind.DEDUCTION, incomeTax)

        val gross = money(iessBase + otherEarnings + monthlyBenefits)
        val deductions = money(iessPersonal + incomeTax + otherDeductions)
        val net = money(gross - deductions)
        if (net.signum() < 0) warnings += "Neto negativo: revise descuentos"
        if (daysPaid.signum() == 0) warnings += "Sin días remunerados en el período"
        return PayrollCalc(daysPaid, gross, deductions, net, money(gross + iessEmployer + provisions), entries, warnings)
    }

    /** Fracción del mes con derecho a fondos de reserva (0, 1 o proporcional en el mes en que se cumple el mínimo). */
    private fun reserveFraction(hire: LocalDate, start: LocalDate, end: LocalDate, p: Map<PayrollParam, BigDecimal>): BigDecimal {
        val eligibleFrom = hire.plusMonths(p.getValue(PayrollParam.RESERVE_FUND_MIN_MONTHS).toLong())
        val monthDays = p.getValue(PayrollParam.MONTH_DAYS)
        return when {
            eligibleFrom.isAfter(end) -> BigDecimal.ZERO
            !eligibleFrom.isAfter(start) -> BigDecimal.ONE
            else -> (monthDays - BigDecimal(minOf(eligibleFrom.dayOfMonth - 1, monthDays.toInt()))).divide(monthDays, 6, RoundingMode.HALF_UP)
        }
    }

    fun incomeTax(monthlyTaxable: BigDecimal, annualRebate: BigDecimal, brackets: List<TaxBracket>, year: Int): BigDecimal {
        if (brackets.isEmpty()) throw HrConflictException("Falta la tabla de impuesto a la renta del año $year")
        val annual = monthlyTaxable.max(BigDecimal.ZERO) * TWELVE
        val b = brackets.sortedBy { it.lowerBound }.last { annual >= it.lowerBound }
        val tax = (b.baseTax + (annual - b.lowerBound) * b.marginalRate - annualRebate).max(BigDecimal.ZERO)
        return money(tax.divide(TWELVE, 6, RoundingMode.HALF_UP))
    }

    private fun money(v: BigDecimal) = v.setScale(2, RoundingMode.HALF_UP)
}
