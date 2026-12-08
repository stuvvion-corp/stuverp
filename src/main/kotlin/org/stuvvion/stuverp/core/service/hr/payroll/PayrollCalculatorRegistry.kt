package org.stuvvion.stuverp.core.service.hr.payroll

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.enums.country.CountryCode

@Component
class PayrollCalculatorRegistry(
    calculators: List<PayrollCalculator>
) {
    private val byCountry: Map<CountryCode, PayrollCalculator> =
        calculators.associateBy { it.country() }

    fun forCountry(country: CountryCode): PayrollCalculator =
        byCountry[country]
            ?: throw IllegalStateException("No payroll calculator registered for country: $country")
}