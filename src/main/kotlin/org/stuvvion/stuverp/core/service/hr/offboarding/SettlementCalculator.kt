package org.stuvvion.stuverp.core.service.hr.offboarding

import org.stuvvion.stuverp.core.model.hr.offboarding.AdjustmentKind
import org.stuvvion.stuverp.core.model.hr.offboarding.SeparationAdjustment
import org.stuvvion.stuverp.core.model.hr.offboarding.SeparationType
import org.stuvvion.stuverp.core.model.hr.offboarding.SettlementEntry
import org.stuvvion.stuverp.core.model.hr.payroll.EntryKind
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollCalc
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class SettlementInput(
    val hireDate: LocalDate,
    val lastWorkingDay: LocalDate,
    /** Última remuneración mensual de referencia para vacaciones, bonificación e indemnización. */
    val lastSalary: BigDecimal,
    val monthDays: BigDecimal,
    /** Cálculo del mes final hasta el último día; null si ya se pagó en un rol aprobado. */
    val finalMonth: PayrollCalc?,
    /** Provisiones de décimos acumuladas en roles aprobados del ciclo vigente (sin el mes final). */
    val accruedThirteenth: BigDecimal,
    val accruedFourteenth: BigDecimal,
    /** Días de vacaciones no gozadas (saldo + proporcional del año de servicio en curso). */
    val vacationDays: BigDecimal,
    val type: SeparationType,
    val adjustments: List<SeparationAdjustment>,
)

data class SettlementCalc(val entries: List<SettlementEntry>, val totalEarnings: BigDecimal, val totalDeductions: BigDecimal, val net: BigDecimal,
                          val serviceYears: BigDecimal, val indemnityYears: Int)

/** Liquidación pura y determinista: mismas entradas ⇒ mismo resultado. Reglas legales provienen del tipo y de los parámetros. */
object SettlementCalculator {

    fun serviceYears(hire: LocalDate, last: LocalDate): BigDecimal =
        BigDecimal(ChronoUnit.DAYS.between(hire, last) + 1).divide(BigDecimal(365), 4, RoundingMode.HALF_UP)

    fun indemnityYears(hire: LocalDate, last: LocalDate, roundUp: Boolean): Int {
        val completed = ChronoUnit.YEARS.between(hire, last.plusDays(1)).toInt()
        val partial = hire.plusYears(completed.toLong()).isBefore(last.plusDays(1))
        return if (roundUp && partial) completed + 1 else completed
    }

    fun calculate(i: SettlementInput): SettlementCalc {
        val entries = mutableListOf<SettlementEntry>()
        var thirteenth = i.accruedThirteenth
        var fourteenth = i.accruedFourteenth
        i.finalMonth?.entries?.forEach { e ->
            when (e.kind) {
                EntryKind.EARNING -> entries += SettlementEntry("FINAL_MONTH_${e.code}", if (e.amount.signum() >= 0) AdjustmentKind.EARNING else AdjustmentKind.DEDUCTION,
                    e.amount.abs(), e.quantity?.let { "cantidad ${it.toPlainString()}" })
                EntryKind.DEDUCTION -> if (e.amount.signum() > 0) entries += SettlementEntry("FINAL_MONTH_${e.code}", AdjustmentKind.DEDUCTION, e.amount)
                EntryKind.PROVISION -> when (e.code) {
                    "THIRTEENTH" -> thirteenth += e.amount
                    "FOURTEENTH" -> fourteenth += e.amount
                }
                EntryKind.EMPLOYER -> Unit
            }
        }
        if (thirteenth.signum() > 0) entries += SettlementEntry("THIRTEENTH_PROPORTIONAL", AdjustmentKind.EARNING, money(thirteenth), "provisiones del ciclo")
        if (fourteenth.signum() > 0) entries += SettlementEntry("FOURTEENTH_PROPORTIONAL", AdjustmentKind.EARNING, money(fourteenth), "provisiones del ciclo")

        val daily = i.lastSalary.divide(i.monthDays, 6, RoundingMode.HALF_UP)
        if (i.type.paysUnusedVacation && i.vacationDays.signum() > 0)
            entries += SettlementEntry("VACATION_UNUSED", AdjustmentKind.EARNING, money(daily * i.vacationDays), "${i.vacationDays.toPlainString()} días")

        val years = serviceYears(i.hireDate, i.lastWorkingDay)
        i.type.severanceRatePerYear?.takeIf { it.signum() > 0 }?.let { rate ->
            entries += SettlementEntry("SEVERANCE_BONUS", AdjustmentKind.EARNING, money(rate * i.lastSalary * years), "${years.toPlainString()} años × ${rate.toPlainString()}")
        }
        val indemnityYears = indemnityYears(i.hireDate, i.lastWorkingDay, i.type.roundUpPartialYears)
        if (i.type.indemnityEnabled) {
            val months = if (indemnityYears <= i.type.indemnityYearsThreshold!!) i.type.indemnityMinMonths!!
            else (BigDecimal(indemnityYears) * i.type.indemnityMonthsPerYear!!).min(i.type.indemnityMaxMonths!!)
            entries += SettlementEntry("INDEMNITY", AdjustmentKind.EARNING, money(months * i.lastSalary), "${months.toPlainString()} meses ($indemnityYears años)")
        }
        i.adjustments.sortedBy { it.createdAt }.forEach { entries += SettlementEntry("ADJUSTMENT", it.kind, money(it.amount), it.description) }

        val earnings = money(entries.filter { it.kind == AdjustmentKind.EARNING }.sumOf { it.amount })
        val deductions = money(entries.filter { it.kind == AdjustmentKind.DEDUCTION }.sumOf { it.amount })
        return SettlementCalc(entries, earnings, deductions, money(earnings - deductions), years, indemnityYears)
    }

    private fun money(v: BigDecimal) = v.setScale(2, RoundingMode.HALF_UP)
}
