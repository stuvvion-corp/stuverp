package org.stuvvion.stuverp.application.mapper.transaction

import org.stuvvion.stuverp.application.dto.response.transaction.*
import org.stuvvion.stuverp.shared.exception.InvalidCurrencyException
import org.stuvvion.stuverp.shared.validation.CurrencyValidator

object TransactionMapper {

    fun sanitizeCurrency(currency: String): String {
        if (!CurrencyValidator.isValid(currency)) {
            throw InvalidCurrencyException(currency)
        }
        return currency.uppercase()
    }

    fun toMonthlySummary(
        transactions: List<TransactionData>,
        month: Int,
        year: Int
    ): MonthlyTransactionSummary {
        val total = transactions.sumOf { it.amount }
        val breakdown = transactions.groupBy { it.type.name }
            .mapValues { (_, list) -> list.sumOf { it.amount } }

        return MonthlyTransactionSummary(
            month = month,
            year = year,
            totalAmount = total,
            currency = transactions.firstOrNull()?.currency ?: "USD",
            transactionCount = transactions.size,
            breakdownByType = breakdown,
            topCounterparties = emptyList()
        )
    }
}
