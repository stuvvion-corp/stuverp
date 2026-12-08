package org.stuvvion.stuverp.application.dto.response.invoice

import java.time.Instant

data class PartialInvoiceData(
    val number: String,
    val date: Instant,
    val currency: String,
    val subtotal: String,
    val tax: String,
    val total: String,
    val providerRuc: String?,
    val providerName: String?
)