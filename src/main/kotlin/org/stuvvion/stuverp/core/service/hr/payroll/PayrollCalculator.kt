package org.stuvvion.stuverp.core.service.hr.payroll

import org.stuvvion.stuverp.core.enums.country.CountryCode
import org.stuvvion.stuverp.core.model.hr.PayrollBreakdown
import org.stuvvion.stuverp.core.model.hr.PayrollContext
import java.math.BigDecimal

interface PayrollCalculator {
    fun country(): CountryCode
    fun calculate(baseSalary: BigDecimal, context: PayrollContext): PayrollBreakdown
}