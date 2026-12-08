package org.stuvvion.stuverp.shared.validation

object CurrencyValidator {
    private val VALID_CURRENCIES = setOf(
        "USD", "EUR", "GBP", "COP", "PEN", "CLP", "MXN", "BRL"
    )

    fun isValid(currency: String?): Boolean {
        if (currency.isNullOrBlank()) return false
        return VALID_CURRENCIES.contains(currency.uppercase())
    }

    fun getSupportedCurrencies(): List<String> = VALID_CURRENCIES.toList().sorted()
}
