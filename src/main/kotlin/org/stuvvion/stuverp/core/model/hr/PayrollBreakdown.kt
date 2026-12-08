package org.stuvvion.stuverp.core.model.hr

import java.math.BigDecimal

data class PayrollBreakdown(
    val grossSalary: BigDecimal,
    val employeeDeductions: Map<String, BigDecimal>,
    val employerContributions: Map<String, BigDecimal>,
    val netPay: BigDecimal
)