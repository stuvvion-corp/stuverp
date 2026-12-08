package org.stuvvion.stuverp.application.dto.response.invoice

import org.stuvvion.stuverp.application.dto.response.customer.CustomerData
import org.stuvvion.stuverp.application.dto.response.provider.ProviderData
import org.stuvvion.stuverp.core.enums.status.OperationStatus
import org.stuvvion.stuverp.core.enums.status.PaymentStatus
import java.time.Instant

data class InvoiceData(
    val id: String,
    val providerInfo: ProviderData,
    val customerInfo: CustomerData,
    val number: String,
    val date: Instant,
    val dueDate: Instant,
    val items: List<InvoiceItemData> = emptyList(),
    val subtotal: String,
    val taxes: List<InvoiceTax> = emptyList(),
    val tax: String,
    val total: String,
    val status: OperationStatus = OperationStatus.ISSUED,
    val paymentStatus: PaymentStatus = PaymentStatus.PENDING,
    val currency: String,
    val notes: String? = null,
    val metadata: Map<String, String> = emptyMap(),
    val createdAt: Instant = Instant.now(),
)
