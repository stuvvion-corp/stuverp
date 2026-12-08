package org.stuvvion.stuverp.core.service.hr.payroll

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.enums.country.CountryCode
import org.stuvvion.stuverp.core.model.hr.PayrollBreakdown
import org.stuvvion.stuverp.core.model.hr.PayrollContext
import java.math.BigDecimal
import java.math.RoundingMode

@Component
class UsPayrollCalculator : PayrollCalculator {

    companion object {
        // FICA: Social Security (employee + employer, up to the annual wage base — not enforced here).
        private val SOCIAL_SECURITY_RATE = BigDecimal("0.062")
        // FICA: Medicare (employee + employer, no wage cap).
        private val MEDICARE_RATE = BigDecimal("0.0145")
        // TODO: Federal income tax withholding depends on W-4 elections and IRS Publication 15-T tables.
        // TODO: State income tax withholding varies by state (some states, e.g. TX/FL/WA, have none).
        // TODO: Social Security wage base cap (annual limit, changes yearly) not enforced.
    }

    override fun country() = CountryCode.US

    override fun calculate(baseSalary: BigDecimal, context: PayrollContext): PayrollBreakdown {
        val gross = baseSalary.add(context.bonuses).setScale(2, RoundingMode.HALF_UP)
        val socialSecurityEmployee = gross.multiply(SOCIAL_SECURITY_RATE).setScale(2, RoundingMode.HALF_UP)
        val medicareEmployee = gross.multiply(MEDICARE_RATE).setScale(2, RoundingMode.HALF_UP)
        val socialSecurityEmployer = socialSecurityEmployee
        val medicareEmployer = medicareEmployee

        val totalDeductions = socialSecurityEmployee.add(medicareEmployee)
        val net = gross.subtract(totalDeductions).setScale(2, RoundingMode.HALF_UP)

        return PayrollBreakdown(
            grossSalary = gross,
            employeeDeductions = mapOf(
                "SOCIAL_SECURITY" to socialSecurityEmployee,
                "MEDICARE" to medicareEmployee
            ),
            employerContributions = mapOf(
                "SOCIAL_SECURITY_EMPLOYER" to socialSecurityEmployer,
                "MEDICARE_EMPLOYER" to medicareEmployer
            ),
            netPay = net
        )
    }
}