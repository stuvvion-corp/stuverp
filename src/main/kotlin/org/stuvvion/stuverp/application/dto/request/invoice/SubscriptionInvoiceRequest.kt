package org.stuvvion.stuverp.application.dto.request.invoice

import java.math.BigDecimal
import java.util.UUID

data class SubscriptionInvoiceRequest(
    val customerId                 : UUID,
    val customerIdentificationType : String,
    val customerTaxId              : String,
    val customerName               : String,
    val customerEmail              : String? = null,
    val planName                   : String,
    val planPrice                  : BigDecimal
)