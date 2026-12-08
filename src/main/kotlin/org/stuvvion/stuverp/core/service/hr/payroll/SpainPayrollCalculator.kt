package org.stuvvion.stuverp.core.service.hr.payroll

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.enums.country.CountryCode
import org.stuvvion.stuverp.core.model.hr.PayrollBreakdown
import org.stuvvion.stuverp.core.model.hr.PayrollContext
import java.math.BigDecimal
import java.math.RoundingMode

@Component
class SpainPayrollCalculator : PayrollCalculator {

    companion object {
        // Seguridad Social, cotización del trabajador (régimen general, contingencias comunes + desempleo + FP).
        private val SOCIAL_SECURITY_EMPLOYEE_RATE = BigDecimal("0.0635")
        // Seguridad Social, cotización del empleador (aprox., varía por tipo de contrato).
        private val SOCIAL_SECURITY_EMPLOYER_RATE = BigDecimal("0.302")
        // TODO: IRPF (retención de IRPF) depende de tramos progresivos, situación personal/familiar
        // y comunidad autónoma — no implementado, requiere tabla oficial de la Agencia Tributaria.
        // TODO: bases mínima/máxima de cotización (topes anuales) no aplicadas.
    }

    override fun country() = CountryCode.ES

    override fun calculate(baseSalary: BigDecimal, context: PayrollContext): PayrollBreakdown {
        val gross = baseSalary.add(context.bonuses).setScale(2, RoundingMode.HALF_UP)
        val ssEmployee = gross.multiply(SOCIAL_SECURITY_EMPLOYEE_RATE).setScale(2, RoundingMode.HALF_UP)
        val ssEmployer = gross.multiply(SOCIAL_SECURITY_EMPLOYER_RATE).setScale(2, RoundingMode.HALF_UP)
        val net = gross.subtract(ssEmployee).setScale(2, RoundingMode.HALF_UP)

        return PayrollBreakdown(
            grossSalary = gross,
            employeeDeductions = mapOf("SEGURIDAD_SOCIAL" to ssEmployee),
            employerContributions = mapOf("SEGURIDAD_SOCIAL_EMPRESA" to ssEmployer),
            netPay = net
        )
    }
}