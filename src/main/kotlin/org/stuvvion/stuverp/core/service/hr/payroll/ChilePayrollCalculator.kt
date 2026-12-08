package org.stuvvion.stuverp.core.service.hr.payroll

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.enums.country.CountryCode
import org.stuvvion.stuverp.core.model.hr.PayrollBreakdown
import org.stuvvion.stuverp.core.model.hr.PayrollContext
import java.math.BigDecimal
import java.math.RoundingMode

@Component
class ChilePayrollCalculator : PayrollCalculator {

    companion object {
        // AFP (pension) personal contribution: ~10% base + comisión variable por AFP (no incluida aquí).
        private val AFP_RATE = BigDecimal("0.10")
        // Salud (Fonasa mínimo legal / Isapre puede variar): 7% mínimo legal.
        private val HEALTH_RATE = BigDecimal("0.07")
        // Seguro de cesantía (trabajador, contrato indefinido).
        private val UNEMPLOYMENT_EMPLOYEE_RATE = BigDecimal("0.006")
        private val UNEMPLOYMENT_EMPLOYER_RATE = BigDecimal("0.024")
        // TODO: Impuesto Único de Segunda Categoría (tabla progresiva mensual del SII) no implementado.
        // TODO: comisión AFP específica por administradora no incluida — solo el 10% obligatorio.
    }

    override fun country() = CountryCode.CL

    override fun calculate(baseSalary: BigDecimal, context: PayrollContext): PayrollBreakdown {
        val gross = baseSalary.add(context.bonuses).setScale(2, RoundingMode.HALF_UP)
        val afp = gross.multiply(AFP_RATE).setScale(2, RoundingMode.HALF_UP)
        val health = gross.multiply(HEALTH_RATE).setScale(2, RoundingMode.HALF_UP)
        val unemploymentEmployee = gross.multiply(UNEMPLOYMENT_EMPLOYEE_RATE).setScale(2, RoundingMode.HALF_UP)
        val unemploymentEmployer = gross.multiply(UNEMPLOYMENT_EMPLOYER_RATE).setScale(2, RoundingMode.HALF_UP)

        val totalDeductions = afp.add(health).add(unemploymentEmployee)
        val net = gross.subtract(totalDeductions).setScale(2, RoundingMode.HALF_UP)

        return PayrollBreakdown(
            grossSalary = gross,
            employeeDeductions = mapOf(
                "AFP" to afp,
                "SALUD" to health,
                "SEGURO_CESANTIA" to unemploymentEmployee
            ),
            employerContributions = mapOf("SEGURO_CESANTIA_EMPLEADOR" to unemploymentEmployer),
            netPay = net
        )
    }
}