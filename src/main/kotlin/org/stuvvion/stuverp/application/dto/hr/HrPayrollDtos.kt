package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.payroll.PayrollConcept
import org.stuvvion.stuverp.core.model.hr.payroll.PayrollParam
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollItemCommand
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollSettingsCommand
import org.stuvvion.stuverp.core.service.hr.payroll.TaxBracketCommand
import java.math.BigDecimal
import java.time.LocalDate

data class PayrollParameterRequest(val key: PayrollParam, val effectiveFrom: LocalDate, val value: BigDecimal, val legalReference: String? = null)

data class TaxBracketRequest(val lowerBound: BigDecimal, val upperBound: BigDecimal?, val baseTax: BigDecimal, val marginalRate: BigDecimal) {
    fun toCommand() = TaxBracketCommand(lowerBound, upperBound, baseTax, marginalRate)
}

data class PayrollSettingsRequest(
    val thirteenthMonthly: Boolean,
    val fourteenthMonthly: Boolean,
    val reserveFundMonthly: Boolean,
    val annualTaxRebate: BigDecimal = BigDecimal.ZERO,
    /** null en la primera configuración. */
    val version: Long? = null,
) {
    fun toCommand() = PayrollSettingsCommand(thirteenthMonthly, fourteenthMonthly, reserveFundMonthly, annualTaxRebate)
}

data class PayrollItemRequest(val period: String, val concept: PayrollConcept, val quantity: BigDecimal? = null, val amount: BigDecimal? = null,
                              val description: String? = null) {
    fun toCommand() = PayrollItemCommand(concept, quantity, amount, description)
}

data class PayrollApproveRequest(val version: Long)
