package org.stuvvion.stuverp.application.dto.response.invoice

data class InvoiceResult(
    val invoiceNumber: String,
    val date: String,
    val total: Double,
    val currency: String,
    val items: List<String>
)
