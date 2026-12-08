package org.stuvvion.stuverp.core.model.company

import java.util.UUID

data class Company(
    val id: UUID? = null,
    val legalName: String,
    val taxId: String,
    val address: String?,
    val isActive: Boolean = true
)
