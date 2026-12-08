package org.stuvvion.stuverp.core.ai.model

data class InvoiceExtractionResult(
    val supplierName: String,
    val supplierRuc: String,
    val totalAmount: Double,
    val taxAmount: Double,
    val currency: String,
    val issueDate: String,
    val documentNumber: String,
    val confidence: Double
)