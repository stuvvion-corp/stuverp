package org.stuvvion.stuverp.application.dto.request.email

data class ResendCreateContactRequest(
    val email: String,
    val first_name: String? = null,
    val last_name: String? = null,
    val unsubscribed: Boolean = false,
)