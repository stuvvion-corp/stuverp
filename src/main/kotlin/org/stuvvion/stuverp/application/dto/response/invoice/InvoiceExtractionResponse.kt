package org.stuvvion.stuverp.application.dto.response.invoice

import org.stuvvion.stuverp.application.dto.response.accounting.AccountSuggestion

data class InvoiceExtractionResponse(
    val vendor: String,
    val invoiceNumber: String,
    val date: String,
    val totalAmount: Double,
    val currency: String,
    val lineItems: List<LineItem>,
    val suggestedAccounts: Map<String, AccountSuggestion>,
    val confidence: Double
)
