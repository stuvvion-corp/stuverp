package org.stuvvion.stuverp.core.service.hr.payroll

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.enums.country.CountryCode
import org.stuvvion.stuverp.core.model.hr.PayrollBreakdown
import org.stuvvion.stuverp.core.model.hr.PayrollContext
import java.math.BigDecimal
import java.math.RoundingMode

@Component
class EcuadorPayrollCalculator : PayrollCalculator {

    companion object {
        // IESS personal contribution, general regime (verified against public IESS rate as of last check).
        private val IESS_PERSONAL_RATE = BigDecimal("0.0945")
        // IESS employer contribution, general regime.
        private val IESS_EMPLOYER_RATE = BigDecimal("0.1215")
        // TODO: income tax withholding (tabla de Impuesto a la Renta) not implemented — depends on
        // annual projected income, personal deductions and brackets published yearly by the SRI.
    }

    override fun country() = CountryCode.EC

    override fun calculate(baseSalary: BigDecimal, context: PayrollContext): PayrollBreakdown {
        val gross = baseSalary.add(context.bonuses).setScale(2, RoundingMode.HALF_UP)
        val iessPersonal = gross.multiply(IESS_PERSONAL_RATE).setScale(2, RoundingMode.HALF_UP)
        val iessEmployer = gross.multiply(IESS_EMPLOYER_RATE).setScale(2, RoundingMode.HALF_UP)
        val net = gross.subtract(iessPersonal).setScale(2, RoundingMode.HALF_UP)

        return PayrollBreakdown(
            grossSalary = gross,
            employeeDeductions = mapOf("IESS_PERSONAL" to iessPersonal),
            employerContributions = mapOf("IESS_EMPLOYER" to iessEmployer),
            netPay = net
        )
    }
}