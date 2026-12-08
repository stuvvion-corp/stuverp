package org.stuvvion.stuverp.application.dto.response.address

data class AddressData(
    val street: String? = null,
    val city: String? = null,
    val state: String? = null,
    val postalCode: String? = null,
    val country: String? = null
)