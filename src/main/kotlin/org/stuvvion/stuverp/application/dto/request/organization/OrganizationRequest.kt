package org.stuvvion.stuverp.application.dto.request.organization

import org.stuvvion.stuverp.core.enums.status.EntityStatus

data class OrganizationRequest(
    val name: String,
    val code: String,
    val address: String,
    val phone: String,
    val email: String,
    val country: String,
    val city: String,
    val metadata: String? = null,
    val status: EntityStatus = EntityStatus.ACTIVE
)
