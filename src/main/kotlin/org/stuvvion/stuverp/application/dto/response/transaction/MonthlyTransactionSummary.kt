package org.stuvvion.stuverp.application.dto.response.transaction

data class MonthlyTransactionSummary(
    val month: Int,
    val year: Int,
    val totalAmount: Double,
    val currency: String,
    val transactionCount: Int,
    val breakdownByType: Map<String, Double>,
    val topCounterparties: List<CounterpartyTotal>
)