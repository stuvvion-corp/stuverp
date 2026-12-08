package org.stuvvion.stuverp.application.dto.response.invoice

import org.stuvvion.stuverp.core.enums.status.InvoiceStatus
import java.time.Instant

data class ElectronicInvoiceData(
    val invoiceId: InvoiceData,
    val accessKey: String,
    val xmlSigned: String,
    val authorizationDate: Instant? = null,
    val authorizationNumber: String? = null,
    val status: InvoiceStatus
)
