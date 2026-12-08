package org.stuvvion.stuverp.application.dto.response.classification

data class ExpenseClassification(
    val description: String,
    val expenseType: String,
    val category: String,
    val deductible: Boolean,
    val taxDeductionRate: Double? = null,
    val requiredDocumentation: List<String> = emptyList(),
    val confidence: Double,
    val legalReferences: List<String> = emptyList()
)
