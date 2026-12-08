package org.stuvvion.stuverp.application.dto.response.document

import org.stuvvion.stuverp.application.dto.response.invoice.InvoiceItemData
import org.stuvvion.stuverp.application.dto.response.tax.TaxDetail

data class DocumentData(
    val documentId: String? = null,
    val invoiceNumber: String? = null,
    val issueDate: String? = null,
    val currency: String? = null,
    val emitterRuc: String? = null,
    val emitterName: String? = null,
    val receiverRuc: String? = null,
    val receiverName: String? = null,
    val subtotal: Double? = null,
    val taxAmount: Double? = null,
    val total: Double? = null,
    val taxes: List<TaxDetail> = emptyList(),
    val items: List<InvoiceItemData> = emptyList(),
    val country: String? = null,
    val rawContent: String? = null,
)