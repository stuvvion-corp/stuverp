package org.stuvvion.stuverp.application.dto.request.organization

import org.stuvvion.stuverp.core.enums.status.EntityStatus
import java.time.Instant

data class OrganizationCreateData(
    val id: String,
    val userIds: List<String> = emptyList(),
    val name: String,
    val code: String,
    val address: String,
    val phone: String,
    val email: String,
    val country: String,
    val city: String,
    val metadata: String?,
    val status: EntityStatus = EntityStatus.ACTIVE,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant? = null,
)
