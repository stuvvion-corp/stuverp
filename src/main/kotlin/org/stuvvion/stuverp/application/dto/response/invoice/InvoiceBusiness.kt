package org.stuvvion.stuverp.application.dto.response.invoice

data class InvoiceBusiness(
    val id: String,
    val name: String,
    val country: String,
    val region: String? = null,
    val city: String? = null,
    val address: String? = null,
    val taxId: String? = null
)
