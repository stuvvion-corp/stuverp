package org.stuvvion.stuverp.core.model.provider

import java.util.UUID

data class Provider(
    val id: UUID,
    val name: String,
    val contactEmail: String,
    val taxId: String,
    val paymentTerms: String
)
