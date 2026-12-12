package org.stuvvion.stuverp.core.model.hr.payroll

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Parámetros legales que el tenant carga con su vigencia. Ninguno tiene valor por defecto en código. */
/** [requiredForPayroll] false: solo se exige al liquidar (desvinculación). */
enum class PayrollParam(val description: String, val requiredForPayroll: Boolean = true) {
    SBU("Salario básico unificado mensual"),
    MONTH_DAYS("Días del mes comercial para prorrateo"),
    MONTHLY_HOURS("Horas mensuales para valor hora"),
    IESS_PERSONAL_RATE("Aporte personal IESS (fracción)"),
    IESS_EMPLOYER_RATE("Aporte patronal IESS (fracción)"),
    SUPPLEMENTARY_SURCHARGE("Recargo horas suplementarias (fracción)"),
    EXTRAORDINARY_SURCHARGE("Recargo horas extraordinarias (fracción)"),
    THIRTEENTH_DIVISOR("Divisor décimo tercero sobre remuneración"),
    FOURTEENTH_DIVISOR("Divisor décimo cuarto sobre SBU"),
    RESERVE_FUND_RATE("Fondos de reserva (fracción de la remuneración)"),
    RESERVE_FUND_MIN_MONTHS("Meses de servicio para fondos de reserva"),
    VACATION_PROVISION_DIVISOR("Divisor de provisión de vacaciones"),
    THIRTEENTH_CYCLE_START_MONTH("Mes (1-12) en que inicia el período de cálculo del décimo tercero", false),
    FOURTEENTH_CYCLE_START_MONTH("Mes (1-12) en que inicia el período de cálculo del décimo cuarto (según régimen regional)", false),
}

data class PayrollParameter(
    val id: UUID,
    val tenantId: UUID,
    val key: PayrollParam,
    val effectiveFrom: LocalDate,
    val value: BigDecimal,
    val legalReference: String?,
    val createdBy: UUID,
    val createdAt: Instant,
)

data class TaxBracket(
    val id: UUID,
    val tenantId: UUID,
    val fiscalYear: Int,
    val lowerBound: BigDecimal,
    val upperBound: BigDecimal?,
    val baseTax: BigDecimal,
    val marginalRate: BigDecimal,
    val createdBy: UUID,
    val createdAt: Instant,
)

/** Sin fila: décimos acumulados (provisión), fondos de reserva mensualizados, sin rebaja de IR. */
data class EmployeePayrollSettings(
    val employeeId: UUID,
    val tenantId: UUID,
    val thirteenthMonthly: Boolean,
    val fourteenthMonthly: Boolean,
    val reserveFundMonthly: Boolean,
    val annualTaxRebate: BigDecimal,
    val version: Long,
    val updatedBy: UUID,
    val updatedAt: Instant,
)

enum class ItemKind { EARNING, DEDUCTION }

/**
 * Conceptos de novedad. [iessBase]: integra la base de aportación IESS y de impuesto a la renta.
 * [hours]: se registra cantidad de horas (el valor lo calcula el motor) en lugar de monto.
 */
enum class PayrollConcept(val kind: ItemKind, val iessBase: Boolean, val hours: Boolean) {
    COMMISSION(ItemKind.EARNING, true, false),
    BONUS(ItemKind.EARNING, true, false),
    /** Ingreso no salarial: no integra base IESS ni IR (clasificación responsabilidad de quien registra). */
    NON_SALARY_INCOME(ItemKind.EARNING, false, false),
    OVERTIME_SUPPLEMENTARY(ItemKind.EARNING, true, true),
    OVERTIME_EXTRAORDINARY(ItemKind.EARNING, true, true),
    ADVANCE(ItemKind.DEDUCTION, false, false),
    LOAN_INSTALLMENT(ItemKind.DEDUCTION, false, false),
    OTHER_DEDUCTION(ItemKind.DEDUCTION, false, false),
}

data class PayrollItem(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    /** Primer día del mes. */
    val period: LocalDate,
    val concept: PayrollConcept,
    val quantity: BigDecimal?,
    val amount: BigDecimal?,
    val description: String?,
    val createdBy: UUID,
    val createdAt: Instant,
)

enum class RunStatus { DRAFT, CALCULATED, APPROVED }

data class PayrollRun(
    val id: UUID,
    val tenantId: UUID,
    val period: LocalDate,
    val status: RunStatus,
    val employees: Int,
    val totalGross: BigDecimal,
    val totalNet: BigDecimal,
    val totalEmployer: BigDecimal,
    val calculatedBy: UUID?,
    val calculatedAt: Instant?,
    val approvedBy: UUID?,
    val approvedAt: Instant?,
    val version: Long,
    val createdAt: Instant,
)

enum class EntryKind { EARNING, DEDUCTION, EMPLOYER, PROVISION }

data class PayrollEntry(val code: String, val kind: EntryKind, val amount: BigDecimal, val quantity: BigDecimal? = null)

data class PayrollLine(
    val id: UUID,
    val tenantId: UUID,
    val runId: UUID,
    val employeeId: UUID,
    val daysPaid: BigDecimal,
    val gross: BigDecimal,
    val deductions: BigDecimal,
    val net: BigDecimal,
    val employerCost: BigDecimal,
    val entries: List<PayrollEntry>,
    /** Valores de parámetros aplicados (trazabilidad/reproducibilidad). */
    val parameters: Map<String, String>,
    val warnings: List<String>,
)
