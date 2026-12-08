package org.stuvvion.stuverp.application.dto.request.auth

import java.time.Instant

data class UserData(
    val id: String,
    val username: String? = null,
    val firstName: String,
    val lastName: String,
    val email: String,
    val emailVerified: Boolean,
    val enterpriseId: String? = null,
    val organizationIds: List<String> = emptyList(),
    val roleIds: List<String> = emptyList(),
    val isActive: Boolean = true,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant? = null,
    val lastLoginAt: Instant? = null,
)
